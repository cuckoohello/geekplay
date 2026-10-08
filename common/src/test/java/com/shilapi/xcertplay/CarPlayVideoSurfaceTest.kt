package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class CarPlayVideoSurfaceTest {
    @Test fun smoothVideoSelectsSurfaceOutput() {
        assertEquals(CarPlayVideoSurfaceMode.TEXTURE, carPlayVideoSurfaceMode(false))
        assertEquals(CarPlayVideoSurfaceMode.SURFACE, carPlayVideoSurfaceMode(true))
    }

    @Test fun initialDelayTracksTheConfiguredFrameRate() {
        assertEquals(140, smoothVideoDelayMillis(30))
        assertEquals(90, smoothVideoDelayMillis(60))
        assertEquals(140, smoothVideoDelayMillis(1))
        assertEquals(90, smoothVideoDelayMillis(120))
    }

    @Test fun ownerDetachesBeforeReleasingOnlyApplicationOwnedSurfaces() {
        val events = mutableListOf<String>()
        val owner = CarPlayVideoSurfaceOwner<Any>(
            detach = { events += "detach-$it" },
            release = { events += "release-$it" },
        )
        val textureSurface = Any()
        val holderSurface = Any()

        owner.replace(textureSurface, ownedByApplication = true)
        owner.replace(holderSurface, ownedByApplication = false)
        assertEquals(
            listOf("detach-$textureSurface", "release-$textureSurface"),
            events,
        )
        assertSame(holderSurface, owner.current)

        owner.clear(holderSurface)
        assertEquals("detach-$holderSurface", events.last())
        assertNull(owner.current)
        assertEquals(3, events.size)
    }

    @Test fun staleDestroyCallbackDoesNotClearReplacement() {
        val detached = mutableListOf<Any>()
        val owner = CarPlayVideoSurfaceOwner<Any>(detached::add) {}
        val old = Any()
        val current = Any()
        owner.replace(old, ownedByApplication = false)
        owner.replace(current, ownedByApplication = false)

        owner.clear(old)

        assertSame(current, owner.current)
        assertEquals(listOf(old), detached)
    }
}
