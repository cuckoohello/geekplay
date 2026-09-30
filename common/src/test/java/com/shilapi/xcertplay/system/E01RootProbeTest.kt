package com.shilapi.xcertplay.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class E01RootProbeTest {
    @Test
    fun rootAvailableWhenIdReportsUidZero() {
        val result = E01RootProbe.classify(
            "uid=0(root) gid=0(root) context=u:r:kernel:s0\n__GEEKPLAY_ROOT_RC:0",
        )
        assertTrue("Expected root, got $result", result is E01RootProbe.Result.RootAvailable)
    }

    @Test
    fun regularUidIsSurfacedAsNotRoot() {
        val result = E01RootProbe.classify(
            "uid=10123(u0_a123) gid=10123 context=u:r:untrusted_app:s0\n__GEEKPLAY_ROOT_RC:0",
        )
        assertTrue(result is E01RootProbe.Result.NotRoot)
        assertEquals(10123, (result as E01RootProbe.Result.NotRoot).uid)
    }

    @Test
    fun missingRcMarkerBecomesCommandFailed() {
        val result = E01RootProbe.classify("bad output")
        assertTrue(result is E01RootProbe.Result.CommandFailed)
    }

    @Test
    fun nonZeroRcBecomesCommandFailed() {
        val result = E01RootProbe.classify(
            "id: not found\n__GEEKPLAY_ROOT_RC:127",
        )
        assertTrue(result is E01RootProbe.Result.CommandFailed)
    }

    @Test
    fun garbledIdOutputBecomesCommandFailed() {
        val result = E01RootProbe.classify("just some text\n__GEEKPLAY_RC:0")
        assertTrue(result is E01RootProbe.Result.CommandFailed)
    }
}
