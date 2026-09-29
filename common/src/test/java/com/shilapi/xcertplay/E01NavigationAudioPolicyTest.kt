package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class E01NavigationAudioPolicyTest {
    @Test
    fun disabledDuckingWritesAndVerifiesOemMixOff() {
        var setting = E01NavigationAudioPolicy.MIX_ENABLED
        val writes = mutableListOf<Int>()
        val policy = E01NavigationAudioPolicy(
            isAlfusAvailable = { true },
            readMixSetting = { setting },
            writeMixSetting = { value ->
                writes.add(value)
                setting = value
                true
            },
        )

        val result = policy.apply(duckingEnabled = false)

        assertEquals(E01NavigationMixStatus.APPLIED, result.status)
        assertEquals(E01NavigationAudioPolicy.MIX_DISABLED, result.requestedValue)
        assertEquals(E01NavigationAudioPolicy.MIX_DISABLED, result.actualValue)
        assertEquals(listOf(E01NavigationAudioPolicy.MIX_DISABLED), writes)
        assertTrue(result.suppressesDucking)
    }

    @Test
    fun enabledDuckingWritesAndVerifiesOemMixOn() {
        var setting = E01NavigationAudioPolicy.MIX_DISABLED
        val policy = E01NavigationAudioPolicy(
            isAlfusAvailable = { true },
            readMixSetting = { setting },
            writeMixSetting = { value ->
                setting = value
                true
            },
        )

        val result = policy.apply(duckingEnabled = true)

        assertEquals(E01NavigationMixStatus.APPLIED, result.status)
        assertEquals(E01NavigationAudioPolicy.MIX_ENABLED, result.actualValue)
        assertFalse(result.suppressesDucking)
    }

    @Test
    fun existingTargetValueAvoidsRedundantWrite() {
        var writeCount = 0
        val policy = E01NavigationAudioPolicy(
            isAlfusAvailable = { true },
            readMixSetting = { E01NavigationAudioPolicy.MIX_DISABLED },
            writeMixSetting = {
                writeCount += 1
                true
            },
        )

        val result = policy.apply(duckingEnabled = false)

        assertEquals(E01NavigationMixStatus.APPLIED, result.status)
        assertEquals(0, writeCount)
    }

    @Test
    fun unsupportedSystemDoesNotReadOrWriteVendorSetting() {
        var accessedSetting = false
        val policy = E01NavigationAudioPolicy(
            isAlfusAvailable = { false },
            readMixSetting = {
                accessedSetting = true
                E01NavigationAudioPolicy.MIX_UNKNOWN
            },
            writeMixSetting = {
                accessedSetting = true
                false
            },
        )

        val result = policy.apply(duckingEnabled = false)

        assertEquals(E01NavigationMixStatus.UNSUPPORTED, result.status)
        assertFalse(accessedSetting)
        assertFalse(result.suppressesDucking)
    }

    @Test
    fun failedWriteCannotEnableRoutingFocusWithoutDucking() {
        val policy = E01NavigationAudioPolicy(
            isAlfusAvailable = { true },
            readMixSetting = { E01NavigationAudioPolicy.MIX_ENABLED },
            writeMixSetting = { false },
        )

        val result = policy.apply(duckingEnabled = false)

        assertEquals(E01NavigationMixStatus.FAILED, result.status)
        assertEquals(E01NavigationAudioPolicy.MIX_ENABLED, result.actualValue)
        assertFalse(result.suppressesDucking)
    }
}
