package com.geekplay

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BluetoothAutoStartManifestTest {
    @Test
    fun staticReceiverListensOnlyToPublicConnectionSignals() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val receiver = manifest.substringAfter(
            "android:name=\"com.geekplay.AndroidBluetoothAutoStartReceiver\"",
        ).substringBefore("</receiver>")

        assertTrue(receiver.contains("android.bluetooth.device.action.ACL_CONNECTED"))
        assertTrue(
            receiver.contains(
                "android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED",
            ),
        )
        assertTrue(
            receiver.contains(
                "android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED",
            ),
        )
        assertFalse(receiver.contains("BOND_STATE_CHANGED"))
        assertTrue(receiver.contains("android.bluetooth.device.action.ACL_DISCONNECTED"))
        assertFalse(
            receiver.contains(
                Regex("""[a-z]+[.][a-z]+[.]service"""),
            ),
        )
    }

    @Test
    fun backgroundProjectionUsesANonExportedForegroundService() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val service = manifest.substringAfter(
            "android:name=\"com.geekplay.ProjectionSessionService\"",
        ).substringBefore("/>")

        assertTrue(manifest.contains("android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE"))
        assertTrue(manifest.contains("android.permission.FOREGROUND_SERVICE_MICROPHONE"))
        assertTrue(service.contains("android:exported=\"false\""))
        assertTrue(service.contains("connectedDevice|microphone"))
    }
}
