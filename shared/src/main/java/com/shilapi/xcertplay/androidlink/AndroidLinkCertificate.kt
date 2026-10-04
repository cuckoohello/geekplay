package com.shilapi.xcertplay.androidlink

import android.content.Context
import android.util.Base64
import org.json.JSONObject

data class AndroidLinkCertificate(
    val encoded: String,
    val modelId: String,
    val shortName: String,
    val productName: String,
) {
    companion object {
        const val ASSET_NAME = "ccd.data"

        @Throws(IllegalArgumentException::class)
        fun load(context: Context): AndroidLinkCertificate {
            val encoded = context.assets.open(ASSET_NAME).bufferedReader(Charsets.UTF_8).use {
                it.readText().trim()
            }
            require(encoded.isNotEmpty()) { "ICCOA certificate asset is empty" }
            val envelope = JSONObject(
                Base64.decode(encoded, Base64.DEFAULT).toString(Charsets.UTF_8),
            )
            require(envelope.optInt("version", 0) > 0) {
                "ICCOA certificate has no supported version"
            }
            require(envelope.optJSONArray("signature")?.length() ?: 0 > 0) {
                "ICCOA certificate has no signature"
            }
            require(envelope.optString("cryptoConfigIndex").isNotBlank()) {
                "ICCOA certificate has no crypto configuration"
            }
            val contentArray = requireNotNull(envelope.optJSONArray("content")) {
                "ICCOA certificate has no content"
            }
            val contentBytes = ByteArray(contentArray.length()) { index ->
                contentArray.getInt(index).toByte()
            }
            val content = JSONObject(contentBytes.toString(Charsets.UTF_8))
            val vendorId = content.requireText("vendor_id")
            val productId = content.requireText("product_id")
            return AndroidLinkCertificate(
                encoded = encoded,
                modelId = (vendorId + productId).take(8),
                shortName = content.requireText("short_name"),
                productName = content.requireText("product_name"),
            )
        }

        private fun JSONObject.requireText(key: String): String =
            getString(key).also { require(it.isNotBlank()) { "ICCOA certificate $key is empty" } }
    }
}
