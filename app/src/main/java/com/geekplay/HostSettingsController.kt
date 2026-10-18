package com.geekplay

import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.SettingsChangeImpact
import com.geekplay.configuration.evaluateSettingsChange
import com.geekplay.projection.ProtocolSettingsSnapshot

internal interface ProductSettingsPersistence {
    fun load(): ProductSettings
    fun save(settings: ProductSettings)
}

/**
 * Single owner for current and draft settings across protocol remounts.
 *
 * Coordinators project typed convenience properties over this controller. They cannot create a
 * second product/protocol snapshot. Normal edits persist the pair together; a protocol-only
 * correction is exposed separately for asynchronous validation such as permission denial.
 */
internal class HostSettingsController(
    private val productPersistence: ProductSettingsPersistence,
    private val protocolPersistence: ProtocolSettingsPersistence,
    protocolDefaults: ProtocolSettingsSnapshot,
) {
    private var current = HostSettingsSnapshot(
        product = productPersistence.load(),
        protocol = protocolPersistence.load(protocolDefaults),
    )

    private var draft = current
    private var baseline: HostSettingsSnapshot? = null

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
        draft = HostSettingsSnapshot(product, protocol)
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
        draft = HostSettingsSnapshot(product, protocol)
        val commit = HostSettingsCommit(
            previous = previous.product,
            current = product,
            impact = evaluateSettingsChange(
                previous = previous.product,
                next = product,
                changedProtocolSettings =
                    previous.protocol.changedProtocolIds(protocol),
            ),
        )
        baseline = null
        persist(product, protocol)
        return commit
    }

    /**
     * Persists a valid draft while keeping the edit transaction open.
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
        draft = HostSettingsSnapshot(product, protocol)
        persist(product, protocol, updateDraft = false)
    }

    fun persistProtocolDraft(protocol: ProtocolSettingsSnapshot = draftProtocol) {
        requireBaseline()
        protocolPersistence.save(protocol)
        current = current.copy(protocol = protocol)
        draft = draft.copy(protocol = protocol)
    }

    fun cancelDraft(): HostSettingsSnapshot {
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
        productPersistence.save(product)
        current = current.copy(product = product)
        draft = current
        return product
    }

    fun commitProtocol(protocol: ProtocolSettingsSnapshot): ProtocolSettingsSnapshot {
        check(!isEditing) { "Protocol settings cannot be committed during an edit transaction" }
        protocolPersistence.save(protocol)
        current = current.copy(protocol = protocol)
        draft = current
        return protocol
    }

    private fun persist(
        product: ProductSettings,
        protocol: ProtocolSettingsSnapshot,
        updateDraft: Boolean = true,
    ) {
        productPersistence.save(product)
        protocolPersistence.save(protocol)
        current = HostSettingsSnapshot(product, protocol)
        if (updateDraft) draft = current
    }

    private fun requireBaseline(): HostSettingsSnapshot =
        checkNotNull(baseline) { "Host settings transaction is not open" }
}

internal data class HostSettingsSnapshot(
    val product: ProductSettings,
    val protocol: ProtocolSettingsSnapshot,
)

internal data class HostSettingsCommit(
    val previous: ProductSettings,
    val current: ProductSettings,
    val impact: SettingsChangeImpact,
)
