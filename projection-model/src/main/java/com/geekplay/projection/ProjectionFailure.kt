package com.geekplay.projection

/**
 * Open identifier for runtime evidence that contributed to a projection failure.
 *
 * Platform modules own concrete identifiers. The projection model only carries the evidence
 * across protocol and application boundaries.
 */
@JvmInline
value class ProjectionRuntimeBackendId(val value: String) {
    init {
        require(value.isNotBlank()) { "Projection runtime backend id must not be blank" }
    }
}
