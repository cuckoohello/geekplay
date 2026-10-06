package com.shilapi.xcertplay

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.MediaRecorder
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import com.shilapi.xcertplay.airplay.AirPlayAudioAdvertisement
import com.shilapi.xcertplay.airplay.AudioCodecKind
import com.shilapi.xcertplay.airplay.AudioTransportMode
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.iap2.message.Iap2CallState
import com.shilapi.xcertplay.iap2.message.Iap2PhoneDiagnosticEvent
import com.shilapi.xcertplay.iap2.message.Iap2PhoneDiagnosticKind
import com.shilapi.xcertplay.media.AudioRouteDiagnosticEvent
import com.shilapi.xcertplay.media.AudioRouteDiagnosticState
import com.shilapi.xcertplay.network.BluetoothAudioTargetSelection
import com.shilapi.xcertplay.network.BluetoothAudioTransportResolution
import com.shilapi.xcertplay.network.WirelessBluetoothBackendType
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBuild
import org.robolectric.shadows.ShadowSystemProperties
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HeadUnitInfoScreenTest {
    @Before
    fun setUpGkuiPlatform() {
        installGkuiSystemApp(RuntimeEnvironment.getApplication())
        RuntimeEnvironment.getApplication()
            .getSharedPreferences("geekplay_runtime_diagnostics", 0)
            .edit()
            .clear()
            .commit()
    }

    @After
    fun tearDownGkuiPlatform() {
        removeGkuiSystemApp(RuntimeEnvironment.getApplication())
    }

    @Test
    fun opensRefreshesAndReturnsFromSystemInBothLanguages() {
        for (language in listOf(AppLanguage.SIMPLIFIED_CHINESE, AppLanguage.ENGLISH)) {
            val application = RuntimeEnvironment.getApplication()
            AirPlayPersistence.saveAppLanguage(application, language)
            ShadowBuild.setProduct("GKUI")
            ShadowBuild.setModel("E01")
            ShadowBuild.setDevice("GE13QJ")
            ShadowSystemProperties.override("init.svc.gocsdk", "running")
            shadowOf(BluetoothAdapter.getDefaultAdapter()).setState(BluetoothAdapter.STATE_OFF)
            val controller = Robolectric.buildActivity(
                GeekPlayActivity::class.java,
                Intent().putExtra("page", "settings"),
            ).setup()
            val activity = controller.get()
            click(activity, R.string.settings_category_diagnostics)
            click(activity, R.string.head_info_title)
            assertFalse(find(activity, R.string.head_info_refresh).isEnabled)
            awaitIdle { find(activity, R.string.head_info_refresh).isEnabled }
            assertFalse(allText(activity).contains(activity.getString(R.string.head_info_read_failed)))
            listOf(
                R.string.head_info_android, R.string.head_info_gkui, R.string.head_info_usb_devices,
                R.string.head_info_bt_vendor, R.string.head_info_spp_listener, R.string.head_info_wifi_5ghz,
                R.string.head_info_wifi_direct, R.string.head_info_hotspot_band, R.string.head_info_fingerprint,
                R.string.head_info_screen, R.string.microphone_health_title,
                R.string.microphone_health_run, R.string.microphone_health_not_run,
                R.string.microphone_health_limits, R.string.phone_diagnostics_title,
                R.string.audio_route_diagnostics_title, R.string.runtime_diagnostics_not_recorded,
                R.string.gps_receiver_status, R.string.gps_status_description,
            ).forEach { assertTrue("Missing $it", allText(activity).contains(activity.getString(it))) }

            val root = layout(activity)
            allViews(root).filterIsInstance<TextView>().forEach { view ->
                assertTrue("Zero text width: ${view.text}", view.width > 0)
                view.layout?.let { textLayout ->
                    for (line in 0 until textLayout.lineCount) {
                        assertEquals("Truncated: ${view.text}", 0, textLayout.getEllipsisCount(line))
                    }
                }
            }
            val suffix = if (language == AppLanguage.ENGLISH) "en" else "zh"
            saveScreenshot(root, "head-unit-info-$suffix-top")
            val scroll = allViews(root).filterIsInstance<ScrollView>().single()
            listOf(
                R.string.head_info_bluetooth to "bluetooth",
                R.string.head_info_wifi to "wifi",
                R.string.head_info_build to "build",
            ).forEach { (id, name) ->
                scroll.scrollTo(0, find(activity, id).top)
                saveScreenshot(root, "head-unit-info-$suffix-$name")
            }
            ShadowSystemProperties.override("init.svc.gocsdk", "stopped")
            click(activity, R.string.head_info_refresh)
            assertFalse(find(activity, R.string.head_info_refresh).isEnabled)
            awaitIdle { find(activity, R.string.head_info_refresh).isEnabled }
            assertTrue(allText(activity).contains(activity.getString(R.string.head_info_bt_unknown)))

            activity.onBackPressedDispatcher.onBackPressed()
            assertTrue(allText(activity).contains(activity.getString(R.string.carplay_identity)))
            click(activity, R.string.head_info_title)
            awaitIdle { find(activity, R.string.head_info_refresh).isEnabled }
            click(activity, R.string.back)
            assertTrue(allText(activity).contains(activity.getString(R.string.carplay_identity)))
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun backgroundCompletionDoesNotReopenThePageAfterSidebarNavigation() {
        val controller = Robolectric.buildActivity(
            GeekPlayActivity::class.java,
            Intent().putExtra("page", "head_unit_info"),
        ).setup()
        val activity = controller.get()
        click(activity, R.string.settings_category_carplay)
        awaitIdle { !ReflectionHelpers.getField<Boolean>(activity, "headUnitInfoLoading") }
        assertTrue(allText(activity).contains(activity.getString(R.string.wired_projection_title)))
        assertFalse(allText(activity).contains(activity.getString(R.string.head_info_refresh)))
        controller.pause().stop().destroy()
    }

    @Test
    fun microphoneResultFitsWithoutTruncation() {
        AirPlayPersistence.saveAppLanguage(
            RuntimeEnvironment.getApplication(),
            AppLanguage.ENGLISH,
        )
        val controller = Robolectric.buildActivity(
            GeekPlayActivity::class.java,
            Intent().putExtra("page", "head_unit_info"),
        ).setup()
        val activity = controller.get()
        awaitIdle { find(activity, R.string.head_info_refresh).isEnabled }
        ReflectionHelpers.setField(
            activity,
            "microphoneHealthSnapshot",
            MicrophoneHealthSnapshot(
                collectedAt = "2026-10-04 21:30:00 +0800",
                status = MicrophoneHealthStatus.SIGNAL_DETECTED,
                permissionGranted = true,
                sampleRates = listOf(
                    MicrophoneSampleRateCheck(16_000, 640),
                    MicrophoneSampleRateCheck(24_000, 960),
                    MicrophoneSampleRateCheck(48_000, 1_920),
                    MicrophoneSampleRateCheck(44_100, 1_764),
                ),
                selectedConfiguration = MicrophoneCaptureConfiguration(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    16_000,
                ),
                metrics = MicrophoneSignalMetrics(
                    sampleCount = 12_000,
                    durationMillis = 750,
                    rmsDbfs = -23.4,
                    peakPercent = 42.7,
                    clippingPercent = 0.02,
                ),
                effects = MicrophoneEffectAvailability(true, false, null),
            ),
        )
        ReflectionHelpers.callInstanceMethod<Void>(activity, "render")

        val root = layout(activity)
        listOf(
            R.string.microphone_health_result,
            R.string.microphone_health_capture_path,
            R.string.microphone_health_signal_level,
            R.string.microphone_health_clipping,
            R.string.microphone_health_effects,
        ).forEach { assertTrue(allText(activity).contains(activity.getString(it))) }
        allViews(root).filterIsInstance<TextView>().forEach { view ->
            view.layout?.let { textLayout ->
                for (line in 0 until textLayout.lineCount) {
                    assertEquals("Truncated: ${view.text}", 0, textLayout.getEllipsisCount(line))
                }
            }
        }
        saveScreenshot(root, "head-unit-info-microphone-result")
        controller.pause().stop().destroy()
    }

    @Test
    fun phoneAndAudioDiagnosticsFitWithoutTruncation() {
        val application = RuntimeEnvironment.getApplication()
        AirPlayPersistence.saveAppLanguage(application, AppLanguage.ENGLISH)
        val attempt = CarPlayRuntimeDiagnosticSnapshot.begin(
            context = application,
            transport = "wireless",
            resolution = BluetoothAudioTransportResolution(
                requestedMedia = AudioTransportMode.BLUETOOTH,
                requestedPhone = AudioTransportMode.CARPLAY,
                effectiveMedia = AudioTransportMode.BLUETOOTH,
                effectivePhone = AudioTransportMode.CARPLAY,
                backend = WirelessBluetoothBackendType.GOC,
                targetAddress = "AA:BB:CC:DD:EE:01",
                targetSelection = BluetoothAudioTargetSelection.PREFERRED,
                mediaProfileConnected = true,
                phoneProfileConnected = false,
            ),
            advancedAudioMapping = true,
            mediaStreamType = 3,
            phoneStreamType = 0,
            assistantStreamType = 0,
            navigationStreamType = 3,
        )
        CarPlayRuntimeDiagnosticSnapshot.recordPhone(
            application,
            attempt,
            Iap2PhoneDiagnosticEvent(
                kind = Iap2PhoneDiagnosticKind.CALL_STATE,
                messageId = 0x4155,
                payloadBytes = 40,
                parameterShape = "0:13B,1:15B,2:1B,3:1B",
                callState = Iap2CallState.INCOMING,
                callStateRaw = 2,
                directionRaw = 1,
                remoteIdentifierPresent = true,
                displayNamePresent = true,
            ),
        )
        CarPlayRuntimeDiagnosticSnapshot.recordAudioAdvertisement(
            application,
            attempt,
            AirPlayAudioAdvertisement(
                formatCount = 2,
                latencyCount = 2,
                outputAudioTypes = listOf("telephony", "speechRecognition"),
                inputAudioTypes = listOf("telephony", "speechRecognition"),
            ),
        )
        CarPlayRuntimeDiagnosticSnapshot.recordAudioRoute(
            application,
            attempt,
            AudioRouteDiagnosticEvent(
                state = AudioRouteDiagnosticState.PLAYING,
                payloadType = 100,
                audioType = "telephony",
                codec = AudioCodecKind.LPCM,
                sampleRate = 16_000,
                channels = 1,
                channel = "PHONE",
                usage = 2,
                contentType = 1,
                configuredStreamType = 0,
                focusStreamType = 0,
                usageFallback = false,
                audioTrackState = 1,
                playState = 3,
                routedDeviceType = 7,
            ),
        )
        val controller = Robolectric.buildActivity(
            GeekPlayActivity::class.java,
            Intent().putExtra("page", "head_unit_info"),
        ).setup()
        val activity = controller.get()
        awaitIdle { find(activity, R.string.head_info_refresh).isEnabled }
        val root = layout(activity)
        val text = allText(activity)

        listOf(
            R.string.phone_diagnostics_status,
            R.string.phone_diagnostics_event_counts,
            R.string.phone_diagnostics_private_fields,
            R.string.audio_route_diagnostics_resolution,
            R.string.audio_route_diagnostics_info_output,
            R.string.audio_route_diagnostics_phone,
        ).forEach { assertTrue("Missing $it", text.contains(activity.getString(it))) }
        allViews(root).filterIsInstance<TextView>().forEach { view ->
            view.layout?.let { textLayout ->
                for (line in 0 until textLayout.lineCount) {
                    assertEquals("Truncated: ${view.text}", 0, textLayout.getEllipsisCount(line))
                }
            }
        }
        val scroll = allViews(root).filterIsInstance<ScrollView>().single()
        scroll.scrollTo(0, find(activity, R.string.phone_diagnostics_title).top)
        saveScreenshot(root, "head-unit-info-phone-diagnostics")
        scroll.scrollTo(0, find(activity, R.string.audio_route_diagnostics_title).top)
        saveScreenshot(root, "head-unit-info-audio-route-diagnostics")
        controller.pause().stop().destroy()
    }

    @Test
    fun diagnosticExportIncludesTheReadOnlySnapshot() {
        val controller = Robolectric.buildActivity(
            GeekPlayActivity::class.java,
            Intent().putExtra("page", "settings"),
        ).setup()
        val activity = controller.get()
        val uri = Uri.parse("content://head-unit-test/report")
        val output = ByteArrayOutputStream()
        shadowOf(activity.contentResolver).registerOutputStream(uri, output)
        ReflectionHelpers.callInstanceMethod<Void>(
            activity, "exportDiagnostics", ClassParameter.from(Uri::class.java, uri),
        )
        awaitIdle { !ReflectionHelpers.getField<Boolean>(activity, "exportInProgress") }
        val report = output.toString("UTF-8")
        assertTrue(report.contains("--- Read-only head-unit capabilities ---"))
        listOf(
            R.string.head_info_android, R.string.head_info_bt_mode, R.string.head_info_wifi_5ghz,
            R.string.head_info_usb_host, R.string.head_info_screen,
        ).forEach { assertTrue(report.contains(activity.getString(it))) }
        assertTrue(report.contains("--- Last microphone health check ---"))
        assertTrue(report.contains(activity.getString(R.string.microphone_health_not_run)))
        assertTrue(report.contains("--- Last display negotiation"))
        controller.pause().stop().destroy()
    }

    private fun awaitIdle(done: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        do {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        } while (System.nanoTime() < deadline)
        fail("Background operation did not complete")
    }

    private fun allViews(view: View): List<View> = buildList {
        add(view)
        if (view is ViewGroup) repeat(view.childCount) { addAll(allViews(view.getChildAt(it))) }
    }

    private fun allText(activity: GeekPlayActivity) =
        allViews(activity.findViewById(android.R.id.content))
            .filterIsInstance<TextView>().map { it.text.toString() }

    private fun find(activity: GeekPlayActivity, id: Int): TextView =
        allViews(activity.findViewById(android.R.id.content)).filterIsInstance<TextView>()
            .first { it.text.toString() == activity.getString(id) }

    private fun click(activity: GeekPlayActivity, id: Int) { find(activity, id).performClick() }

    private fun layout(activity: GeekPlayActivity): View =
        activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0).also {
            it.measure(
                View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
            )
            it.layout(0, 0, 1920, 720)
        }

    private fun saveScreenshot(root: View, name: String) {
        val bitmap = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val file = File("build/reports/$name.png")
        requireNotNull(file.parentFile).mkdirs()
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
    }
}
