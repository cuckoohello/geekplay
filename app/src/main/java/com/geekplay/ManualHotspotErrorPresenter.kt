package com.geekplay

import android.content.Context
import com.geekplay.configuration.ManualHotspotValidationError
import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.configuration.manualHotspotValidationError
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolCatalog

/**
 * Shared product-settings validation presentation.
 *
 * Unlike protocol status presenters, these errors describe the same product-owned network model
 * for every protocol. Keeping the mapping here removes duplicated protocol branches without
 * introducing a protocol base class.
 */
internal class ManualHotspotErrorPresenter(
    private val context: Context,
) {
    fun present(
        method: ConnectionMethodKey,
        product: ProductSettings,
        catalog: ProtocolCatalog,
    ): String? {
        val descriptor = catalog.method(method) ?: return null
        val settings = product.networkFor(method)
        if (
            descriptor.kind != ConnectionMethodKind.WIRELESS ||
            settings.wirelessHotspotMode != WirelessHotspotMode.MANUAL
        ) {
            return null
        }
        return settings.manualHotspotValidationError()?.let(::present)
    }

    fun present(
        product: ProductSettings,
        catalog: ProtocolCatalog,
    ): String? =
        catalog.protocols
            .asSequence()
            .flatMap { protocol ->
                protocol.methods.asSequence().map { method ->
                    ConnectionMethodKey(protocol.id, method.id)
                }
            }
            .filter(product.projection::isMethodEnabled)
            .mapNotNull { method -> present(method, product, catalog) }
            .firstOrNull()

    fun present(error: ManualHotspotValidationError): String =
        context.getString(
            when (error) {
                ManualHotspotValidationError.SSID_REQUIRED ->
                    R.string.projection_settings_error_ssid_required
                ManualHotspotValidationError.SSID_TOO_LONG ->
                    R.string.projection_settings_error_ssid_too_long
                ManualHotspotValidationError.SSID_CONTAINS_NUL ->
                    R.string.projection_settings_error_ssid_nul
                ManualHotspotValidationError.CHANNEL_OUT_OF_RANGE ->
                    R.string.projection_settings_error_channel_range
                ManualHotspotValidationError.CHANNEL_INCOMPATIBLE_WITH_BAND ->
                    R.string.projection_settings_error_channel_band
                ManualHotspotValidationError.PASSPHRASE_CONTAINS_NUL ->
                    R.string.projection_settings_error_password_nul
                ManualHotspotValidationError.OPEN_NETWORK_HAS_PASSPHRASE ->
                    R.string.projection_settings_error_open_password
                ManualHotspotValidationError.SECURE_PASSPHRASE_LENGTH ->
                    R.string.projection_settings_error_secure_password
            },
        )
}
