package com.geekplay.ui.host

enum class HostAppUpdateStatus {
    NOT_CHECKED, CHECKING, UP_TO_DATE, AVAILABLE, UNSUPPORTED, SOURCE_MISMATCH,
    DOWNLOADING, READY_TO_INSTALL, INSTALL_PERMISSION_REQUIRED, FAILED,
}

enum class HostAppUpdateFailure { NETWORK, INVALID_RESPONSE, INVALID_APK, INSTALLATION }

data class HostAppUpdateRelease(
    val versionName: String,
    val sizeBytes: Long,
    val publishedAt: String,
    val releaseNotes: String,
)

data class HostAppUpdateUiState(
    val status: HostAppUpdateStatus = HostAppUpdateStatus.NOT_CHECKED,
    val release: HostAppUpdateRelease? = null,
    val checkedAtMillis: Long = 0,
    val downloadPercent: Int = 0,
    val failure: HostAppUpdateFailure? = null,
    val failureDetail: String? = null,
    val canInstall: Boolean = false,
) {
    val busy: Boolean get() = status == HostAppUpdateStatus.CHECKING || status == HostAppUpdateStatus.DOWNLOADING
    val hasUpdate: Boolean get() = release != null && status in setOf(
        HostAppUpdateStatus.AVAILABLE, HostAppUpdateStatus.DOWNLOADING,
        HostAppUpdateStatus.READY_TO_INSTALL, HostAppUpdateStatus.INSTALL_PERMISSION_REQUIRED,
    )
}
