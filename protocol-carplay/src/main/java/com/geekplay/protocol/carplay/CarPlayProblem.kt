package com.geekplay.protocol.carplay

import com.geekplay.orchestration.CarPlayFailure
import com.geekplay.orchestration.CarPlayFailureKind
import com.geekplay.orchestration.CarPlayFailureStage
import com.geekplay.platform.android.network.HeadUnitNetworkFailureReason
import com.geekplay.projection.ProjectionProblem
import com.geekplay.projection.ProjectionProblemCategory
import com.geekplay.projection.RequiredUserAction

fun CarPlayFailure.toProjectionProblem(): ProjectionProblem =
    when {
        stage == CarPlayFailureStage.VIDEO_STARTUP ->
            ProjectionProblem(
                CARPLAY_PROTOCOL_ID, ProjectionProblemCategory.MEDIA,
                if (kind == CarPlayFailureKind.VIDEO_FRAME_TIMEOUT) "media.first-frame-timeout" else "media.decoder-startup",
                RequiredUserAction.RETRY, retryable = true,
            )
        kind == CarPlayFailureKind.PERMISSION_DENIED ||
            kind == CarPlayFailureKind.PERMISSION_TIMEOUT ->
            ProjectionProblem(
                CARPLAY_PROTOCOL_ID,
                ProjectionProblemCategory.PERMISSION,
                "permission.${kind.name.lowercase().replace('_', '-')}",
                RequiredUserAction.GRANT_PERMISSION,
                retryable = true,
            )
        kind == CarPlayFailureKind.DEVICE_DISCOVERY ->
            ProjectionProblem(
                CARPLAY_PROTOCOL_ID,
                ProjectionProblemCategory.DEVICE,
                "device.not-found",
                RequiredUserAction.SELECT_DEVICE,
                retryable = true,
            )
        kind == CarPlayFailureKind.BACKEND_UNAVAILABLE ->
            ProjectionProblem(
                CARPLAY_PROTOCOL_ID,
                ProjectionProblemCategory.PLATFORM,
                "bluetooth.unavailable",
                RequiredUserAction.ENABLE_BLUETOOTH,
                retryable = true,
            )
        kind == CarPlayFailureKind.NETWORK_SETUP ->
            ProjectionProblem(
                CARPLAY_PROTOCOL_ID,
                ProjectionProblemCategory.NETWORK,
                when {
                    stage != CarPlayFailureStage.WIRELESS_NETWORK -> "network.setup"
                    networkReason == HeadUnitNetworkFailureReason.TIMED_OUT -> "network.prepare-timeout"
                    else -> "network.prepare"
                },
                RequiredUserAction.ENABLE_WIFI,
                retryable = true,
            )
        kind == CarPlayFailureKind.IAP2_READY ->
            ProjectionProblem(
                CARPLAY_PROTOCOL_ID,
                ProjectionProblemCategory.PROTOCOL,
                "protocol.iap2-ready",
                RequiredUserAction.RETRY,
                retryable = true,
            )
        kind == CarPlayFailureKind.NETWORK_RELEASE ->
            ProjectionProblem(
                CARPLAY_PROTOCOL_ID,
                ProjectionProblemCategory.NETWORK,
                "network.release-failed",
                RequiredUserAction.RESTART_APP,
                retryable = false,
            )
        kind == CarPlayFailureKind.AIRPLAY_START_TIMEOUT || kind == CarPlayFailureKind.AIRPLAY_IPV4_FAILED ->
            ProjectionProblem(
                CARPLAY_PROTOCOL_ID,
                ProjectionProblemCategory.NETWORK,
                if (kind == CarPlayFailureKind.AIRPLAY_IPV4_FAILED) "network.airplay-ipv4-failed" else "network.airplay-timeout",
                RequiredUserAction.RETRY,
                retryable = true,
            )
        stage == CarPlayFailureStage.MFI_AUTHENTICATION ->
            ProjectionProblem(
                CARPLAY_PROTOCOL_ID,
                ProjectionProblemCategory.AUTHENTICATION,
                "authentication.mfi",
                RequiredUserAction.RETRY,
                retryable = requiresUserAction,
            )
        stage == CarPlayFailureStage.WIRED_USB_PERMISSION ||
            stage == CarPlayFailureStage.WIRED_USB_TRANSPORT ->
            ProjectionProblem(
                CARPLAY_PROTOCOL_ID,
                ProjectionProblemCategory.DEVICE,
                "usb.${kind.name.lowercase().replace('_', '-')}",
                RequiredUserAction.CONNECT_CABLE,
                retryable = true,
            )
        else ->
            ProjectionProblem(
                CARPLAY_PROTOCOL_ID,
                ProjectionProblemCategory.PROTOCOL,
                "protocol.${kind.name.lowercase().replace('_', '-')}",
                RequiredUserAction.RETRY.takeIf { requiresUserAction },
                retryable = requiresUserAction,
            )
    }
