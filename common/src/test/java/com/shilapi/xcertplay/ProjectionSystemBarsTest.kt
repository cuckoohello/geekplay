package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Test

class ProjectionSystemBarsTest {
    @Test
    fun allTopAndBottomVisibilityCombinationsMatchCarPlayPolicy() {
        assertEquals(
            ProjectionSystemBarPolicy(false, false, true),
            projectionSystemBarPolicy(hideTopBar = false, hideBottomBar = false),
        )
        assertEquals(
            ProjectionSystemBarPolicy(true, false, true),
            projectionSystemBarPolicy(hideTopBar = true, hideBottomBar = false),
        )
        assertEquals(
            ProjectionSystemBarPolicy(false, true, true),
            projectionSystemBarPolicy(hideTopBar = false, hideBottomBar = true),
        )
        assertEquals(
            ProjectionSystemBarPolicy(true, true, false),
            projectionSystemBarPolicy(hideTopBar = true, hideBottomBar = true),
        )
    }
}
