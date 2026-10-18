package com.geekplay.configuration

data class ProductIdentity(
    val displayName: String,
    val hostName: String,
) {
    init {
        require(displayName.isNotBlank() && displayName == displayName.trim()) {
            "Product display name must be nonblank and trimmed"
        }
        require(hostName.matches(Regex("[a-z][a-z0-9-]*"))) {
            "Product host name must be a lowercase DNS label"
        }
    }
}
