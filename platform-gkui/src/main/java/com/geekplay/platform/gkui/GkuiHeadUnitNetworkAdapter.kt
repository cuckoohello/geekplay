package com.geekplay.platform.gkui

import android.content.Context
import com.geekplay.platform.android.network.AndroidHeadUnitNetworkAdapterFactory
import com.geekplay.platform.android.network.HeadUnitNetworkAdapter
import com.geekplay.platform.android.network.HeadUnitNetworkAdapterFactory
import com.geekplay.platform.android.network.HeadUnitNetworkBackend
import com.geekplay.platform.android.network.HeadUnitNetworkDeadline
import com.geekplay.platform.android.network.HeadUnitNetworkException
import com.geekplay.platform.android.network.HeadUnitNetworkFailureReason
import com.geekplay.platform.android.network.HeadUnitNetworkLease
import com.geekplay.platform.android.network.HeadUnitNetworkMode
import com.geekplay.platform.android.network.HeadUnitNetworkReadiness
import com.geekplay.platform.android.network.HeadUnitNetworkRequest
import com.geekplay.platform.android.network.HeadUnitNetworkResource
import com.geekplay.platform.android.network.HeadUnitNetworkRestoreFailure
import com.geekplay.platform.android.network.HeadUnitNetworkRestoreOutcome

object GkuiHeadUnitNetworkAdapterFactory : HeadUnitNetworkAdapterFactory {
    override fun create(context: Context): HeadUnitNetworkAdapter =
        GkuiHeadUnitNetworkAdapter(
            delegate = AndroidHeadUnitNetworkAdapterFactory.create(context),
            radio = ReflectiveGkuiRadioControl(context),
        )
}

internal class GkuiHeadUnitNetworkAdapter(
    private val delegate: HeadUnitNetworkAdapter,
    private val radio: GkuiRadioControl,
) : HeadUnitNetworkAdapter {
    override val label = "GKUI radio automation"

    private var leaseActive = false

    override fun readiness(mode: HeadUnitNetworkMode): HeadUnitNetworkReadiness =
        when (mode) {
            HeadUnitNetworkMode.WIFI_DIRECT,
            HeadUnitNetworkMode.SYSTEM_HOTSPOT,
            -> HeadUnitNetworkReadiness.READY
            HeadUnitNetworkMode.LOCAL_ONLY_HOTSPOT,
            HeadUnitNetworkMode.MANUAL_HOTSPOT,
            -> delegate.readiness(mode)
        }

    @Synchronized
    override fun acquire(
        request: HeadUnitNetworkRequest,
        deadline: HeadUnitNetworkDeadline,
    ): HeadUnitNetworkLease {
        check(!leaseActive) { "A GKUI head-unit network lease is already active" }
        val journal = GkuiRadioMutationJournal(radio)
        var delegateLease: HeadUnitNetworkLease? = null
        try {
            val effectiveRequest = when (request.mode) {
                HeadUnitNetworkMode.WIFI_DIRECT -> {
                    requireKnownRadioState()
                    if (radio.softApState() == GkuiRadioState.ENABLED) {
                        journal.changeSoftAp(enabled = false, deadline)
                    }
                    if (radio.wifiState() == GkuiRadioState.DISABLED) {
                        journal.changeWifi(enabled = true, deadline)
                    }
                    request
                }
                HeadUnitNetworkMode.SYSTEM_HOTSPOT -> {
                    requireKnownRadioState()
                    if (radio.wifiState() == GkuiRadioState.ENABLED) {
                        journal.changeWifi(enabled = false, deadline)
                    }
                    if (radio.softApState() == GkuiRadioState.DISABLED) {
                        journal.changeSoftAp(enabled = true, deadline)
                    }
                    val credentials = radio.readSoftApCredentials()
                        ?: throw HeadUnitNetworkException(
                            HeadUnitNetworkFailureReason.CONFIGURATION,
                            "GKUI SoftAP configuration could not be read",
                        )
                    // The OEM owns this hotspot; no live band or channel has been observed.
                    HeadUnitNetworkRequest(
                        mode = HeadUnitNetworkMode.MANUAL_HOTSPOT,
                        credentials = credentials,
                    )
                }
                HeadUnitNetworkMode.LOCAL_ONLY_HOTSPOT, HeadUnitNetworkMode.MANUAL_HOTSPOT -> request
            }
            val acquiredLease = delegate.acquire(effectiveRequest, deadline)
            delegateLease = acquiredLease
            val endpoint =
                if (request.mode == HeadUnitNetworkMode.SYSTEM_HOTSPOT) {
                    acquiredLease.endpoint.copy(
                        backend = HeadUnitNetworkBackend.OEM_PRIVATE_SOFT_AP,
                    )
                } else {
                    acquiredLease.endpoint
                }
            leaseActive = true
            return GkuiHeadUnitNetworkLease(
                delegate = acquiredLease,
                endpoint = endpoint,
                journal = journal,
                radioMatches = {
                    request.mode != HeadUnitNetworkMode.SYSTEM_HOTSPOT ||
                        radio.softApState() == GkuiRadioState.ENABLED && radio.readSoftApCredentials() == endpoint.credentials
                },
                onClosed = {
                    synchronized(this) {
                        leaseActive = false
                    }
                },
            )
        } catch (error: Throwable) {
            delegateLease?.let { lease ->
                runCatching { lease.close() }.exceptionOrNull()?.let(error::addSuppressed)
            }
            val restore = journal.restore()
            if (!restore.completed) {
                error.addSuppressed(
                    IllegalStateException(
                        restore.failures.joinToString(
                            prefix = "GKUI radio rollback incomplete: ",
                        ) { "${it.resource}=${it.detail}" },
                    ),
                )
            }
            throw error
        }
    }

    private fun requireKnownRadioState() {
        if (
            radio.wifiState() == GkuiRadioState.UNKNOWN ||
            radio.softApState() == GkuiRadioState.UNKNOWN
        ) {
            throw HeadUnitNetworkException(
                HeadUnitNetworkFailureReason.HOTSPOT_UNAVAILABLE,
                "GKUI Wi-Fi or SoftAP state is not stable enough for automatic switching",
            )
        }
    }
}

private class GkuiHeadUnitNetworkLease(
    private val delegate: HeadUnitNetworkLease,
    override val endpoint: com.geekplay.platform.android.network.HeadUnitNetworkEndpoint,
    private val journal: GkuiRadioMutationJournal,
    private val radioMatches: () -> Boolean,
    private val onClosed: () -> Unit,
) : HeadUnitNetworkLease {
    private var outcome: HeadUnitNetworkRestoreOutcome? = null

    @Synchronized
    override fun isValidForReuse(deadline: HeadUnitNetworkDeadline): Boolean =
        outcome == null && radioMatches() && delegate.isValidForReuse(deadline)

    @Synchronized
    override fun hasConnectedPeer(deadline: HeadUnitNetworkDeadline): Boolean =
        outcome == null && delegate.hasConnectedPeer(deadline)

    @Synchronized
    override fun close(): HeadUnitNetworkRestoreOutcome {
        outcome?.let { return it }
        return try {
            val delegateOutcome = try {
                delegate.close()
            } catch (error: Throwable) {
                HeadUnitNetworkRestoreOutcome(
                    failures = listOf(
                        HeadUnitNetworkRestoreFailure(
                            HeadUnitNetworkResource.NETWORK_BACKEND,
                            error.message ?: error.javaClass.simpleName,
                        ),
                    ),
                )
            }
            val radioOutcome = journal.restore()
            HeadUnitNetworkRestoreOutcome(
                releasedResources =
                    delegateOutcome.releasedResources + radioOutcome.releasedResources,
                failures = delegateOutcome.failures + radioOutcome.failures,
            ).also { outcome = it }
        } finally {
            onClosed()
        }
    }
}

internal class GkuiRadioMutationJournal(
    private val radio: GkuiRadioControl,
) {
    private data class Mutation(
        val resource: HeadUnitNetworkResource,
        val restore: (HeadUnitNetworkDeadline) -> Boolean,
    )

    private val mutations = mutableListOf<Mutation>()
    private var restored: HeadUnitNetworkRestoreOutcome? = null

    fun changeWifi(enabled: Boolean, deadline: HeadUnitNetworkDeadline) {
        val original = radio.wifiState()
        val target = if (enabled) GkuiRadioState.ENABLED else GkuiRadioState.DISABLED
        if (original == target) return
        check(original != GkuiRadioState.UNKNOWN)
        if (!radio.setWifiEnabled(enabled, deadline)) {
            throw transitionFailure(HeadUnitNetworkResource.WIFI_STATION, enabled)
        }
        mutations += Mutation(HeadUnitNetworkResource.WIFI_STATION) { restoreDeadline ->
            radio.setWifiEnabled(original == GkuiRadioState.ENABLED, restoreDeadline)
        }
    }

    fun changeSoftAp(enabled: Boolean, deadline: HeadUnitNetworkDeadline) {
        val original = radio.softApState()
        val target = if (enabled) GkuiRadioState.ENABLED else GkuiRadioState.DISABLED
        if (original == target) return
        check(original != GkuiRadioState.UNKNOWN)
        if (!radio.setSoftApEnabled(enabled, deadline)) {
            throw transitionFailure(HeadUnitNetworkResource.OEM_PRIVATE_SOFT_AP, enabled)
        }
        mutations += Mutation(HeadUnitNetworkResource.OEM_PRIVATE_SOFT_AP) { restoreDeadline ->
            radio.setSoftApEnabled(original == GkuiRadioState.ENABLED, restoreDeadline)
        }
    }

    @Synchronized
    fun restore(): HeadUnitNetworkRestoreOutcome {
        restored?.let { return it }
        val released = linkedSetOf<HeadUnitNetworkResource>()
        val failures = mutableListOf<HeadUnitNetworkRestoreFailure>()
        mutations.asReversed().forEach { mutation ->
            val restoredState = runCatching {
                mutation.restore(
                    HeadUnitNetworkDeadline.afterMillis(RADIO_RESTORE_TIMEOUT_MILLIS),
                )
            }.getOrDefault(false)
            if (restoredState) {
                released += mutation.resource
            } else {
                failures += HeadUnitNetworkRestoreFailure(
                    mutation.resource,
                    "original state was not restored",
                )
            }
        }
        return HeadUnitNetworkRestoreOutcome(released, failures).also { restored = it }
    }

    private fun transitionFailure(
        resource: HeadUnitNetworkResource,
        enabled: Boolean,
    ) = HeadUnitNetworkException(
        HeadUnitNetworkFailureReason.HOTSPOT_UNAVAILABLE,
        "$resource did not reach ${if (enabled) "enabled" else "disabled"} state",
    )

    private companion object {
        const val RADIO_RESTORE_TIMEOUT_MILLIS = 15_000L
    }
}
