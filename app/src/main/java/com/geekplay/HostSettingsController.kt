package com.geekplay

import com.geekplay.configuration.SettingsDocument
import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.SettingsChangeImpact
import com.geekplay.configuration.evaluateSettingsChange
import com.geekplay.configuration.validationError
import com.geekplay.projection.ProtocolSettingsSnapshot

/**
 * Single owner for current and draft settings across protocol remounts.
 *
 * Coordinators project typed convenience properties over this controller. They cannot create a
 * second product/protocol snapshot. Normal edits persist the pair together; a protocol-only
 * correction is exposed separately for asynchronous validation such as permission denial.
 */
internal class HostSettingsController(
    private val persistence: SettingsPersistence,
) {
    private var current = persistence.load()

    private var draft = current
    private var baseline: SettingsDocument? = null

    val currentProduct: ProductSettings
        get() = current.product
    val currentProtocol: ProtocolSettingsSnapshot
        get() = current.protocol
    val draftProduct: ProductSettings
        get() = draft.product
    val draftProtocol: ProtocolSettingsSnapshot
        get() = draft.protocol

    val isEditing: Boolean
        get() = baseline != null

    fun editProduct(
        transform: (ProductSettings) -> ProductSettings,
    ): ProductSettings {
        val next = transform(draft.product)
        draft = draft.copy(product = next)
        return next
    }

    fun editProtocol(
        transform: (ProtocolSettingsSnapshot) -> ProtocolSettingsSnapshot,
    ): ProtocolSettingsSnapshot {
        val next = transform(draft.protocol)
        draft = draft.copy(protocol = next)
        return next
    }

    fun setDraft(
        product: ProductSettings = draftProduct,
        protocol: ProtocolSettingsSnapshot = draftProtocol,
    ) {
        draft = SettingsDocument(product, protocol)
    }

    fun beginEdit() {
        check(baseline == null) { "Host settings transaction is already open" }
        baseline = current
        draft = current
    }

    fun saveDraft(
        product: ProductSettings = draftProduct,
        protocol: ProtocolSettingsSnapshot = draftProtocol,
    ): HostSettingsCommit {
        val previous = requireBaseline()
        val saved = productForStorage(product)
        val commit = HostSettingsCommit(
            previous = previous.product,
            current = saved,
            impact = evaluateSettingsChange(
                previous = previous.product,
                next = saved,
                changedProtocolSettings =
                    previous.protocol.changedProtocolIds(protocol),
            ),
        )
        persistIfChanged(SettingsDocument(saved, protocol))
        draft = current
        baseline = null
        return commit
    }

    /**
     * Persists valid changes but keeps incomplete hotspot input in the open draft.
     *
     * The original baseline is intentionally retained so the final Save can evaluate every
     * runtime-relevant change made while the settings surface was open. Cancel only closes an
     * immediate-save transaction; it cannot roll persisted values back.
     */
    fun persistDraft(
        product: ProductSettings = draftProduct,
        protocol: ProtocolSettingsSnapshot = draftProtocol,
    ) {
        requireBaseline()
        draft = SettingsDocument(product, protocol)
        persistIfChanged(SettingsDocument(productForStorage(product), protocol))
    }

    fun persistProtocolDraft(protocol: ProtocolSettingsSnapshot = draftProtocol) {
        requireBaseline()
        persistIfChanged(current.copy(protocol = protocol))
        draft = draft.copy(protocol = protocol)
    }

    fun cancelDraft(): SettingsDocument {
        requireBaseline()
        baseline = null
        draft = current
        return current
    }

    fun discardDraftIfEditing(): Boolean {
        if (baseline == null) return false
        cancelDraft()
        return true
    }

    fun commitProduct(product: ProductSettings): ProductSettings {
        check(!isEditing) { "Product settings cannot be committed during an edit transaction" }
        persistIfChanged(current.copy(product = product))
        draft = current
        return product
    }

    fun commitProtocol(protocol: ProtocolSettingsSnapshot): ProtocolSettingsSnapshot {
        check(!isEditing) { "Protocol settings cannot be committed during an edit transaction" }
        persistIfChanged(current.copy(protocol = protocol))
        draft = current
        return protocol
    }

    fun applySetup(
        product: (ProductSettings) -> ProductSettings,
        protocol: (ProtocolSettingsSnapshot) -> ProtocolSettingsSnapshot,
    ) {
        val updatedDraft = draft.copy(product = product(draft.product), protocol = protocol(draft.protocol))
        persistIfChanged(current.copy(product = productForStorage(product(current.product)), protocol = protocol(current.protocol)))
        draft = if (isEditing) updatedDraft else current
    }

    fun persistAppliedProtocolSetting(transform: (ProtocolSettingsSnapshot) -> ProtocolSettingsSnapshot) {
        val updatedDraft = transform(draft.protocol)
        persistIfChanged(current.copy(protocol = transform(current.protocol)))
        // The session already uses this value; closing settings must not apply it again.
        baseline = baseline?.let { it.copy(protocol = transform(it.protocol)) }
        draft = if (isEditing) draft.copy(protocol = updatedDraft) else current
    }

    private fun productForStorage(product: ProductSettings): ProductSettings =
        if (product.manualHotspot.validationError() == null) product.normalized()
        else product.copy(manualHotspot = current.product.manualHotspot).normalized()

    private fun persistIfChanged(next: SettingsDocument) {
        if (next == current) return
        // Session enrollment is not part of the UI draft and may change while settings are open.
        current = persistence.update { latest ->
            next.copy(wirelessAutoConnectDevices = latest.wirelessAutoConnectDevices)
        }
    }

    private fun requireBaseline(): SettingsDocument =
        checkNotNull(baseline) { "Host settings transaction is not open" }
}

internal data class HostSettingsCommit(
    val previous: ProductSettings,
    val current: ProductSettings,
    val impact: SettingsChangeImpact,
)
