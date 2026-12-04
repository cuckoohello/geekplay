package com.geekplay.airplay

import com.geekplay.vehicle.DisplayArea
import com.geekplay.vehicle.DisplaySize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AirPlayInfoPlistTest {
    @Test
    fun pcmOnlyRemovesOpusFromWirelessMicrophoneInputsButNotAudioOutputs() {
        val base = AirPlayConfig("test", "02:00:00:00:00:02", "02:00:00:00:00:01", "950.7.1",
            AirPlayDisplayConfig(1920, 720), microphone = true)
        fun formats(config: AirPlayConfig) = (AirPlayInfoPlist.build(config)["audioFormats"] as List<*>)
            .map { it as Map<*, *> }
        val opusMask = 0x70000000
        for (wireless in listOf(false, true)) {
            val automatic = formats(base.copy(wirelessAudio = wireless))
            val pcm = formats(base.copy(wirelessAudio = wireless, microphoneOpusEnabled = false))
            assertEquals(automatic.size, pcm.size)
            for ((before, after) in automatic.zip(pcm)) {
                assertEquals(before.filterKeys { it != "audioInputFormats" },
                    after.filterKeys { it != "audioInputFormats" })
                val input = before["audioInputFormats"] as? Int
                assertEquals(input?.and(opusMask.inv()), after["audioInputFormats"])
            }
            if (!wireless) assertEquals(automatic, pcm)
            val withoutMicrophone = formats(base.copy(wirelessAudio = wireless, microphone = false,
                microphoneOpusEnabled = false))
            assertTrue(withoutMicrophone.none { it.containsKey("audioInputFormats") })
        }
        val wirelessInputs = formats(base.copy(wirelessAudio = true))
            .mapNotNull { it["audioInputFormats"] as? Int }
        assertTrue(wirelessInputs.any { it and opusMask != 0 })
    }

    @Test
    fun displayOnlyModeRemovesAudioFeatureBitsWithoutChangingInputOrDisplayResources() {
        val config = AirPlayConfig(
            deviceName = "test",
            deviceId = "02:00:00:00:00:02",
            btMac = "02:00:00:00:00:02",
            sourceVersion = "950.7.1",
            main = AirPlayDisplayConfig(1920, 720),
            microphone = true,
        )
        val normal = AirPlayInfoPlist.build(config)
        val bluetooth = AirPlayInfoPlist.build(config.copy(disableAudioOutput = true))
        assertEquals(0x615653aee2L and 0x10004540a00L.inv(), bluetooth["features"])
        assertFalse(normal["features"] == bluetooth["features"])
        assertFalse(bluetooth.containsKey("audioFormats"))
        assertFalse(bluetooth.containsKey("audioLatencies"))
        assertEquals(normal["modes"], bluetooth["modes"])
        assertEquals(normal["displays"], bluetooth["displays"])
        val normalInputs = normal["hidDevices"] as List<*>
        val bluetoothInputs = bluetooth["hidDevices"] as List<*>
        assertEquals(normalInputs.size, bluetoothInputs.size)
        normalInputs.zip(bluetoothInputs).forEach { (before, after) ->
            val original = before as Map<*, *>
            val retained = after as Map<*, *>
            assertEquals(original.keys, retained.keys)
            original.forEach { (key, value) ->
                if (value is ByteArray) {
                    org.junit.Assert.assertArrayEquals(value, retained[key] as ByteArray)
                } else {
                    assertEquals(value, retained[key])
                }
            }
        }
    }

    @Test
    fun defaultDisplayIncludesFullViewAndSafeAreas() {
        val info = AirPlayInfoPlist.build(
            AirPlayConfig(
                deviceName = "test",
                deviceId = "02:00:00:00:00:02",
                btMac = "02:00:00:00:00:02",
                sourceVersion = "366.0",
                main = AirPlayDisplayConfig(widthPixels = 1280, heightPixels = 720),
            ),
        )

        val display = (info["displays"] as List<*>).single() as Map<*, *>
        val view = (display["viewAreas"] as List<*>).single() as Map<*, *>
        val safe = view["safeArea"] as Map<*, *>
        assertEquals(0, display["initialViewArea"])
        assertEquals(1280, view["widthPixels"])
        assertEquals(720, view["heightPixels"])
        assertEquals(0, view["originXPixels"])
        assertEquals(0, view["originYPixels"])
        assertEquals(1, display["primaryInputDevice"])
        assertNotNull(safe)
        assertEquals(1280, safe["widthPixels"])
        assertEquals(720, safe["heightPixels"])
        assertEquals(true, safe["drawUIOutsideSafeArea"])
    }

    @Test
    fun dockAreasAdvertiseTheirEdgesAndInitialSelection() {
        val info = AirPlayInfoPlist.build(
            AirPlayConfig(
                deviceName = "test",
                deviceId = "02:00:00:00:00:02",
                btMac = "02:00:00:00:00:02",
                sourceVersion = "366.0",
                main = AirPlayDisplayConfig(
                    widthPixels = 1280,
                    heightPixels = 720,
                    viewAreas = listOf(
                        AirPlayViewArea(
                            width = 1280,
                            height = 720,
                            dockEdge = AirPlayInfoPlist.DOCK_EDGE_DRIVER_SIDE,
                        ),
                        AirPlayViewArea(
                            width = 1280,
                            height = 720,
                            dockEdge = AirPlayInfoPlist.DOCK_EDGE_BOTTOM,
                        ),
                    ),
                    initialViewArea = 1,
                ),
            ),
        )

        val display = (info["displays"] as List<*>).single() as Map<*, *>
        val areas = display["viewAreas"] as List<*>
        assertEquals(2, areas.size)
        assertEquals(1, display["initialViewArea"])
        assertEquals(true, display["viewAreaTransitionControl"])
        assertEquals(
            AirPlayInfoPlist.DOCK_EDGE_DRIVER_SIDE,
            (areas[0] as Map<*, *>)["viewAreaStatusBarEdge"],
        )
        assertEquals(
            AirPlayInfoPlist.DOCK_EDGE_BOTTOM,
            (areas[1] as Map<*, *>)["viewAreaStatusBarEdge"],
        )
    }

    @Test
    fun viewAreaCommandCarriesTargetAnimationAndAdjacentAreas() {
        val command = AirPlayInfoPlist.viewAreaCommand(index = 1, areaCount = 2)
        val params = command["params"] as Map<*, *>

        assertEquals("updateViewArea", command["type"])
        assertEquals(AirPlayInfoPlist.MAIN_UUID, params["uuid"])
        assertEquals(1, params["viewAreaIndex"])
        assertEquals(0, params["animationDurationMillis"])
        assertEquals(listOf(0), params["adjacentViewAreas"])
    }

    @Test
    fun hidDeviceNamesUseTheConfiguredProductName() {
        val info = AirPlayInfoPlist.build(
            AirPlayConfig(
                deviceName = "GeekPlay",
                deviceId = "02:00:00:00:00:02",
                btMac = "02:00:00:00:00:02",
                sourceVersion = "366.0",
                main = AirPlayDisplayConfig(widthPixels = 1280, heightPixels = 720),
            ),
        )

        val devices = info["hidDevices"] as List<*>
        val names = devices.map { (it as Map<*, *>)["name"] }
        assertEquals(
            listOf(
                "GeekPlay Touchscreen",
                "GeekPlay Knob",
                "GeekPlay Media",
                "GeekPlay Telephony",
            ),
            names,
        )
    }

    @Test
    fun hevcCapabilityIsAdvertisedOnlyWhenEnabled() {
        val base = AirPlayConfig(
            deviceName = "test",
            deviceId = "02:00:00:00:00:02",
            btMac = "02:00:00:00:00:02",
            sourceVersion = "366.0",
            main = AirPlayDisplayConfig(widthPixels = 1280, heightPixels = 720),
        )

        assertFalse(AirPlayInfoPlist.build(base).containsKey("hevcInfo"))
        assertTrue(AirPlayInfoPlist.build(base.copy(hevc = true)).containsKey("hevcInfo"))
    }

    @Test
    fun drivingSideAndDisplayValuesAreAdvertised() {
        val info = AirPlayInfoPlist.build(
            AirPlayConfig(
                deviceName = "test",
                deviceId = "02:00:00:00:00:02",
                btMac = "02:00:00:00:00:02",
                sourceVersion = "366.0",
                main = AirPlayDisplayConfig(
                    widthPixels = 1280,
                    heightPixels = 720,
                    fps = 37,
                    widthPhysicalMm = 125,
                ),
                rightHandDrive = true,
                manufacturer = "Example",
                model = "HeadUnit",
            ),
        )

        val display = (info["displays"] as List<*>).single() as Map<*, *>
        assertEquals(true, info["rightHandDrive"])
        assertEquals("Example", info["manufacturer"])
        assertEquals("HeadUnit", info["model"])
        assertEquals(35, display["maxFPS"])
        assertEquals(125, display["widthPhysical"])
        assertEquals(70, display["heightPhysical"])
    }

    @Test
    fun squareOemIconIsAdvertisedWithItsOriginalBytes() {
        val iconBytes = byteArrayOf(0x01, 0x02, 0x03, 0x04)
        val info = AirPlayInfoPlist.build(
            AirPlayConfig(
                deviceName = "test",
                deviceId = "02:00:00:00:00:02",
                btMac = "02:00:00:00:00:02",
                sourceVersion = "366.0",
                main = AirPlayDisplayConfig(widthPixels = 1280, heightPixels = 720),
                icons = listOf(AirPlayIcon(1, 1, iconBytes)),
                oemLabel = "geekplay",
            ),
        )

        val icon = (info["oemIcons"] as List<*>).single() as Map<*, *>
        assertEquals(true, info["oemIconVisible"])
        assertEquals("geekplay", info["oemIconLabel"])
        assertEquals(1, icon["widthPixels"])
        assertEquals(1, icon["heightPixels"])
        assertTrue((icon["imageData"] as ByteArray).contentEquals(iconBytes))
    }

    @Test
    fun safeAreaInsetsReachTheAirPlayViewArea() {
        val info = AirPlayInfoPlist.build(
            AirPlayConfig(
                deviceName = "test",
                deviceId = "02:00:00:00:00:02",
                btMac = "02:00:00:00:00:02",
                sourceVersion = "366.0",
                main = AirPlayDisplayConfig(
                    widthPixels = 960,
                    heightPixels = 540,
                    safeArea = AirPlayInsets(top = 10, bottom = 15, left = 20, right = 25),
                    safeAreaDrawOutside = false,
                ),
            ),
        )

        val display = (info["displays"] as List<*>).single() as Map<*, *>
        val view = (display["viewAreas"] as List<*>).single() as Map<*, *>
        val safe = view["safeArea"] as Map<*, *>
        assertEquals(915, safe["widthPixels"])
        assertEquals(515, safe["heightPixels"])
        assertEquals(20, safe["originXPixels"])
        assertEquals(10, safe["originYPixels"])
        assertEquals(false, safe["drawUIOutsideSafeArea"])
    }

    @Test
    fun reportedSafeAreaUsesActivityMappingAndEvenAlignment() {
        val fullHdInsets = AirPlaySafeArea.toInsets(
            mapping = DisplayArea(left = 0, top = 0, right = 1920, bottom = 975),
            activitySize = DisplaySize(1920, 1080),
            displaySize = DisplaySize(1920, 1080),
        )
        val compactInsets = AirPlaySafeArea.toInsets(
            mapping = DisplayArea(left = 34, top = 75, right = 734, bottom = 725),
            activitySize = DisplaySize(768, 800),
            displaySize = DisplaySize(768, 800),
        )

        fun safeArea(
            widthPixels: Int,
            heightPixels: Int,
            insets: AirPlayInsets,
        ): Map<*, *> {
            val info = AirPlayInfoPlist.build(
                AirPlayConfig(
                    deviceName = "test",
                    deviceId = "02:00:00:00:00:02",
                    btMac = "02:00:00:00:00:02",
                    sourceVersion = "366.0",
                    main = AirPlayDisplayConfig(
                        widthPixels = widthPixels,
                        heightPixels = heightPixels,
                        safeArea = insets,
                    ),
                ),
            )
            val display = (info["displays"] as List<*>).single() as Map<*, *>
            val view = (display["viewAreas"] as List<*>).single() as Map<*, *>
            return view["safeArea"] as Map<*, *>
        }

        val fullHd = safeArea(1920, 1080, fullHdInsets)
        val compact = safeArea(768, 800, compactInsets)

        assertEquals(1920, fullHd["widthPixels"])
        assertEquals(976, fullHd["heightPixels"])
        assertEquals(700, compact["widthPixels"])
        assertEquals(650, compact["heightPixels"])
        assertEquals(34, compact["originXPixels"])
        assertEquals(75, compact["originYPixels"])
    }

    @Test
    fun microphoneInputsAreAdvertisedOnlyWhenEnabled() {
        val base = AirPlayConfig(
            deviceName = "test",
            deviceId = "02:00:00:00:00:02",
            btMac = "02:00:00:00:00:02",
            sourceVersion = "366.0",
            main = AirPlayDisplayConfig(widthPixels = 1280, heightPixels = 720),
        )

        fun telephony(info: Map<String, Any?>): Map<*, *> =
            (info["audioFormats"] as List<*>)
                .map { it as Map<*, *> }
                .single { it["audioType"] == "telephony" }

        fun defaultAudio(info: Map<String, Any?>): Map<*, *> =
            (info["audioFormats"] as List<*>)
                .map { it as Map<*, *> }
                .single { it["type"] == 100 && it["audioType"] == "default" }

        assertFalse(telephony(AirPlayInfoPlist.build(base)).containsKey("audioInputFormats"))
        assertTrue(
            telephony(AirPlayInfoPlist.build(base.copy(microphone = true)))
                .containsKey("audioInputFormats"),
        )
        assertEquals(
            0x4154,
            defaultAudio(AirPlayInfoPlist.build(base.copy(microphone = true)))["audioInputFormats"],
        )
        assertEquals(
            0x4154,
            telephony(AirPlayInfoPlist.build(base.copy(microphone = true)))["audioInputFormats"],
        )
        assertEquals(
            0x70004154,
            defaultAudio(AirPlayInfoPlist.build(base.copy(microphone = true, wirelessAudio = true)))["audioInputFormats"],
        )
    }

    @Test
    fun wiredMainAudioAdvertisesOnlyPcmAndWirelessKeepsOpus() {
        val base = AirPlayConfig(
            deviceName = "test",
            deviceId = "02:00:00:00:00:02",
            btMac = "02:00:00:00:00:02",
            sourceVersion = "366.0",
            main = AirPlayDisplayConfig(widthPixels = 1280, heightPixels = 720),
        )
        fun defaultOutput(config: AirPlayConfig): Int =
            (AirPlayInfoPlist.build(config)["audioFormats"] as List<*>)
                .map { it as Map<*, *> }
                .single { it["type"] == 100 && it["audioType"] == "default" }["audioOutputFormats"] as Int

        assertEquals(0xc3fc, defaultOutput(base))
        assertEquals(0x7000c3fc, defaultOutput(base.copy(wirelessAudio = true)))
    }

    @Test
    fun mainAltAndHighAudioStreamsAreDeclared() {
        val info = AirPlayInfoPlist.build(
            AirPlayConfig(
                deviceName = "test",
                deviceId = "02:00:00:00:00:02",
                btMac = "02:00:00:00:00:02",
                sourceVersion = "366.0",
                main = AirPlayDisplayConfig(widthPixels = 1280, heightPixels = 720),
            ),
        )

        val types = (info["audioFormats"] as List<*>)
            .map { (it as Map<*, *>)["type"] }
            .toSet()
        assertEquals(setOf(100, 101, 102), types)
    }
}
