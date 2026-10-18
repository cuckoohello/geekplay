package com.geekplay.ui.host

import android.content.Context
import com.geekplay.configuration.HostUiId

/**
 * Owns exactly one mounted UI provider shell for an Android host lifecycle.
 *
 * Protocol presenters may configure the returned shell's Surface/input ports, but they do not
 * create, replace or close provider instances themselves.
 */
class HostUiMountController(
    private val context: Context,
    private val catalog: HostUiCatalog,
) : AutoCloseable {
    var current: HostUiShell? = null
        private set

    val mountedProviderId: HostUiId?
        get() = currentProviderId

    private var currentProviderId: HostUiId? = null

    fun mount(
        providerId: HostUiId,
        settingsState: HostSettingsUiState,
        videoOutput: HostVideoOutput,
        callbacks: HostUiCallbacks,
        preserveSettingsNavigation: Boolean = false,
        settingsNavigationDestination: String? = null,
    ): HostUiShell {
        val destination =
            if (settingsNavigationDestination != null) {
                settingsNavigationDestination
            } else if (preserveSettingsNavigation) {
                current?.settingsNavigationDestination()
            } else {
                null
            }
        val previous = current
        val next = HostUiShellFactory.create(
            catalog = catalog,
            context = context,
            mode = providerId,
            settingsState = settingsState,
            settingsNavigationDestination = destination,
            videoOutput = videoOutput,
            callbacks = callbacks,
        )
        current = next
        currentProviderId = catalog.require(providerId).id
        previous?.close()
        return next
    }

    override fun close() {
        current?.close()
        current = null
        currentProviderId = null
    }
}
