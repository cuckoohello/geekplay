package com.geekplay.protocol.carlife

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CarLifeAoaNegotiatorTest {
    @Test
    fun negotiationSendsTheOfficialAoaRequestSequenceAndTerminatedIdentities() {
        val calls = mutableListOf<ControlCall>()
        val negotiator = CarLifeAoaNegotiator { requestType, request, value, index, data, length ->
            calls += ControlCall(requestType, request, value, index, data?.copyOf(), length)
            when (request) {
                51 -> {
                    data?.set(0, 2)
                    data?.set(1, 0)
                    2
                }
                else -> length
            }
        }

        negotiator.switchToAccessory()

        assertEquals(8, calls.size)
        assertEquals(ControlCall(0xc0, 51, 0, 0, byteArrayOf(0, 0), 2), calls.first())
        listOf(
            "Baidu",
            "CarLife",
            "Baidu CarLife",
            "1.0.0",
            "http://carlife.baidu.com/",
            "0720SerialNo.",
        ).forEachIndexed { index, identity ->
            val call = calls[index + 1]
            assertEquals(0x40, call.requestType)
            assertEquals(52, call.request)
            assertEquals(0, call.value)
            assertEquals(index, call.index)
            assertArrayEquals(
                identity.toByteArray(Charsets.UTF_8) + byteArrayOf(0),
                call.data,
            )
            assertEquals(call.data?.size, call.length)
        }
        assertEquals(ControlCall(0x40, 53, 0, 0, null, 0), calls.last())
    }

    @Test
    fun negotiationRejectsMissingAndUnsupportedProtocolVersions() {
        val missing = CarLifeAoaNegotiator { _, request, _, _, _, _ ->
            if (request == 51) 1 else 0
        }
        val unsupported = CarLifeAoaNegotiator { _, request, _, _, data, length ->
            if (request == 51) {
                data?.set(0, 3)
                data?.set(1, 0)
            }
            length
        }

        val missingError = assertThrows(CarLifeConnectionException::class.java) {
            missing.switchToAccessory()
        }
        val unsupportedError = assertThrows(CarLifeConnectionException::class.java) {
            unsupported.switchToAccessory()
        }

        assertEquals(CarLifeFailureKind.AOA_UNSUPPORTED, missingError.failureKind)
        assertEquals(CarLifeFailureKind.AOA_UNSUPPORTED, unsupportedError.failureKind)
    }

    private data class ControlCall(
        val requestType: Int,
        val request: Int,
        val value: Int,
        val index: Int,
        val data: ByteArray?,
        val length: Int,
    ) {
        override fun equals(other: Any?): Boolean =
            other is ControlCall &&
                requestType == other.requestType &&
                request == other.request &&
                value == other.value &&
                index == other.index &&
                (
                    data == null && other.data == null ||
                        data != null && other.data != null && data.contentEquals(other.data)
                    ) &&
                length == other.length

        override fun hashCode(): Int {
            var result = requestType
            result = 31 * result + request
            result = 31 * result + value
            result = 31 * result + index
            result = 31 * result + (data?.contentHashCode() ?: 0)
            return 31 * result + length
        }
    }
}
