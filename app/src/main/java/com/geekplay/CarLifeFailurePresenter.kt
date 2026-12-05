package com.geekplay

import android.content.Context
import com.geekplay.projection.ProjectionProblem
import com.geekplay.protocol.carlife.CarLifeConnectionException
import com.geekplay.protocol.carlife.CarLifeFailure
import com.geekplay.protocol.carlife.CarLifeFailureKind
import com.geekplay.protocol.carlife.toProjectionProblem

internal data class CarLifeFailurePresentation(
    val failure: CarLifeFailure,
    val stage: String,
    val logMessage: String,
    val problem: ProjectionProblem,
    val clearUsbTransitionTimeout: Boolean,
)

/**
 * Normalizes CarLife failures into stable user and diagnostic presentation facts.
 *
 * Session and USB controllers still own their resources. The host coordinator consumes this typed
 * result and performs the one required USB timeout cleanup without duplicating failure formatting.
 */
internal class CarLifeFailurePresenter(
    private val context: Context,
) {
    fun present(error: Throwable): CarLifeFailurePresentation =
        present(error.toCarLifeFailure())

    fun present(failure: CarLifeFailure): CarLifeFailurePresentation {
        val detail = failure.detail
            ?.replace(WHITESPACE, " ")
            ?.trim()
            ?.take(MAX_DETAIL_LENGTH)
            ?.takeIf(String::isNotEmpty)
            ?: context.getString(R.string.carlife_failure_unknown)
        return CarLifeFailurePresentation(
            failure = failure,
            stage = if (failure.kind == CarLifeFailureKind.NETWORK_RELEASE_FAILED) {
                context.getString(R.string.projection_failure_network_release)
            } else {
                context.getString(R.string.carlife_status_failed, failure.code)
            },
            logMessage = "CarLife failure ${failure.code}: $detail",
            problem = failure.toProjectionProblem(),
            clearUsbTransitionTimeout =
                failure.kind == CarLifeFailureKind.AOA_SWITCH_TIMEOUT,
        )
    }

    private fun Throwable.toCarLifeFailure(): CarLifeFailure =
        if (this is CarLifeConnectionException) {
            CarLifeFailure(
                kind = failureKind,
                detail = message,
                wirelessBackend = wirelessBackend,
                networkReason = (cause as? com.geekplay.platform.android.network.HeadUnitNetworkException)?.reason,
            )
        } else {
            CarLifeFailure(
                kind = CarLifeFailureKind.INTERNAL,
                detail = message,
            )
        }

    private companion object {
        val WHITESPACE = Regex("\\s+")
        const val MAX_DETAIL_LENGTH = 160
    }
}
