package com.geekplay.application

import com.geekplay.projection.runtime.ProjectionSessionHandle

/**
 * Value prepared after exclusive ownership is reserved but before a projection session starts.
 *
 * The protocol facade owns the concrete value and supplies the exact rollback needed when startup
 * fails. Application orchestration never inspects protocol presentation or observer types.
 */
class ProjectionSessionPreparation<out Value>(
    val value: Value,
    private val discardOnFailure: () -> Unit = {},
) {
    internal fun discard() = discardOnFailure()
}

sealed interface PreparedProjectionStartResult<out Value> {
    data class Started<Value>(
        val handle: ProjectionSessionHandle,
        val value: Value,
    ) : PreparedProjectionStartResult<Value>

    data object Busy : PreparedProjectionStartResult<Nothing>

    data class Failed(
        val error: Throwable,
    ) : PreparedProjectionStartResult<Nothing>
}

sealed interface ProjectionSessionAccessResult<out Value> {
    data class Accessed<Value>(
        val value: Value,
    ) : ProjectionSessionAccessResult<Value>

    data object NoSession : ProjectionSessionAccessResult<Nothing>
    data object NotOwner : ProjectionSessionAccessResult<Nothing>
}
