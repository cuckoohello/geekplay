package com.geekplay.protocol.carlife

import com.geekplay.platform.android.network.HeadUnitNetworkFailureReason
import com.geekplay.projection.ProjectionProblem
import com.geekplay.projection.ProjectionProblemCategory
import com.geekplay.projection.RequiredUserAction

fun CarLifeFailure.toProjectionProblem(): ProjectionProblem =
    when (kind) {
        CarLifeFailureKind.USB_PERMISSION_DENIED ->
            ProjectionProblem(
                CARLIFE_PROTOCOL_ID,
                ProjectionProblemCategory.PERMISSION,
                "usb.permission-denied",
                RequiredUserAction.GRANT_PERMISSION,
                retryable,
            )
        CarLifeFailureKind.AOA_SWITCH_TIMEOUT,
        CarLifeFailureKind.DEVICE_DETACHED,
        -> ProjectionProblem(
            CARLIFE_PROTOCOL_ID,
            ProjectionProblemCategory.DEVICE,
            "device.${kind.code.lowercase()}",
            RequiredUserAction.CONNECT_CABLE,
            retryable,
        )
        CarLifeFailureKind.WIRELESS_NETWORK_UNAVAILABLE ->
            ProjectionProblem(
                CARLIFE_PROTOCOL_ID,
                ProjectionProblemCategory.NETWORK,
                if (networkReason == HeadUnitNetworkFailureReason.TIMED_OUT) "network.prepare-timeout" else "network.prepare",
                RequiredUserAction.ENABLE_WIFI,
                retryable,
            )
        CarLifeFailureKind.NETWORK_RELEASE_FAILED ->
            ProjectionProblem(
                CARLIFE_PROTOCOL_ID,
                ProjectionProblemCategory.NETWORK,
                "network.release-failed",
                RequiredUserAction.RESTART_APP,
                retryable,
            )
        CarLifeFailureKind.WIRELESS_DEVICE_REQUIRED ->
            ProjectionProblem(
                CARLIFE_PROTOCOL_ID,
                ProjectionProblemCategory.DEVICE,
                "device.required",
                RequiredUserAction.SELECT_DEVICE,
                retryable,
            )
        CarLifeFailureKind.WIRELESS_BOOTSTRAP_FAILED,
        CarLifeFailureKind.WIRELESS_BOOTSTRAP_TIMEOUT,
        CarLifeFailureKind.WIRELESS_DISCOVERY_TIMEOUT,
        CarLifeFailureKind.WIRELESS_CHANNEL_UNAVAILABLE,
        -> ProjectionProblem(
            CARLIFE_PROTOCOL_ID,
            ProjectionProblemCategory.NETWORK,
            "network.${kind.code.lowercase()}",
            RequiredUserAction.RETRY,
            retryable,
        )
        CarLifeFailureKind.MICROPHONE_PERMISSION_REQUIRED ->
            ProjectionProblem(
                CARLIFE_PROTOCOL_ID,
                ProjectionProblemCategory.PERMISSION,
                "microphone.permission-required",
                RequiredUserAction.GRANT_PERMISSION,
                retryable,
            )
        CarLifeFailureKind.AUTHENTICATION_FAILED ->
            ProjectionProblem(
                CARLIFE_PROTOCOL_ID,
                ProjectionProblemCategory.AUTHENTICATION,
                "authentication.failed",
                RequiredUserAction.ACCEPT_ON_PHONE,
                retryable,
            )
        CarLifeFailureKind.PHONE_UNSUPPORTED,
        CarLifeFailureKind.CONTENT_ENCRYPTION_FAILED,
        CarLifeFailureKind.VERSION_UNSUPPORTED,
        CarLifeFailureKind.PROTOCOL_INITIALIZATION,
        CarLifeFailureKind.PROTOCOL_TIMEOUT,
        CarLifeFailureKind.HEARTBEAT_TIMEOUT,
        CarLifeFailureKind.MEDIA_START_FAILED,
        CarLifeFailureKind.AOA_UNSUPPORTED,
        CarLifeFailureKind.INTERNAL,
        -> ProjectionProblem(
            CARLIFE_PROTOCOL_ID,
            ProjectionProblemCategory.PROTOCOL,
            "protocol.${kind.code.lowercase()}",
            RequiredUserAction.RETRY.takeIf { retryable },
            retryable,
        )
    }
