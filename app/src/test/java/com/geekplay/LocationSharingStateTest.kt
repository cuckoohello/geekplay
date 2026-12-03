package com.geekplay

import org.junit.Assert.*
import org.junit.Test

class LocationSharingStateTest {
    @Test fun prewarmDoesNotMeanThatThePhoneRequestedOrReceivedLocation() {
        val state = LocationSharingState { 42L }
        val observer = state.newObserver()
        observer.onLocationSent()
        assertFalse(state.requested)
        assertNull(state.lastSentAt)
        observer.onReportingRequested(true)
        assertTrue(state.requested)
        assertNull(state.lastSentAt)
        observer.onLocationSent()
        assertEquals(42L, state.lastSentAt)
        observer.onReportingRequested(false)
        assertFalse(state.requested)
        assertNull(state.lastSentAt)
    }
    @Test fun aReleasedRuntimeCannotClearTheReplacementRuntimeStatus() {
        val state = LocationSharingState { 100L }
        val old = state.newObserver()
        val current = state.newObserver()
        current.onReportingRequested(true); current.onLocationSent()
        old.onReportingRequested(false); old.onLocationSent()
        assertTrue(state.requested)
        assertEquals(100L, state.lastSentAt)
    }
}
