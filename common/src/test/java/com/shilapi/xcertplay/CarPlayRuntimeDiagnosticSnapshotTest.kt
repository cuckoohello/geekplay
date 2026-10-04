package com.shilapi.xcertplay

import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioTrack
import com.shilapi.xcertplay.airplay.AirPlayAudioAdvertisement
import com.shilapi.xcertplay.airplay.AudioCodecKind
import com.shilapi.xcertplay.airplay.AudioTransportMode
import com.shilapi.xcertplay.iap2.message.Iap2CallState
import com.shilapi.xcertplay.iap2.message.Iap2PhoneDiagnosticEvent
import com.shilapi.xcertplay.iap2.message.Iap2PhoneDiagnosticKind
import com.shilapi.xcertplay.media.AudioRouteDiagnosticEvent
import com.shilapi.xcertplay.media.AudioRouteDiagnosticState
import com.shilapi.xcertplay.network.BluetoothAudioTargetSelection
import com.shilapi.xcertplay.network.BluetoothAudioTransportResolution
import com.shilapi.xcertplay.network.WirelessBluetoothBackendType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class CarPlayRuntimeDiagnosticSnapshotTest {
    private val context get() = AppLanguage.ENGLISH.wrap(RuntimeEnvironment.getApplication())

    @Before
    fun clearSnapshot() {
        RuntimeEnvironment.getApplication()
            .getSharedPreferences("geekplay_runtime_diagnostics", 0)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun recordsPhoneAndAudioEvidenceWithoutIdentifiers() {
        val attempt = begin()
        CarPlayRuntimeDiagnosticSnapshot.recordPhone(
            context,
            attempt,
            Iap2PhoneDiagnosticEvent(
                kind = Iap2PhoneDiagnosticKind.CALL_STATE,
                messageId = 0x4155,
                payloadBytes = 48,
                parameterShape = "0:15B,1:13B,2:1B,3:1B",
                callState = Iap2CallState.INCOMING,
                callStateRaw = 2,
                directionRaw = 1,
                remoteIdentifierPresent = true,
                displayNamePresent = true,
            ),
        )
        CarPlayRuntimeDiagnosticSnapshot.recordPhone(
            context,
            attempt,
            Iap2PhoneDiagnosticEvent(
                kind = Iap2PhoneDiagnosticKind.CALL_STATE,
                messageId = 0x4155,
                payloadBytes = 3,
                parameterShape = "malformed",
                malformed = true,
            ),
        )
        CarPlayRuntimeDiagnosticSnapshot.recordPhone(
            context,
            attempt,
            Iap2PhoneDiagnosticEvent(
                kind = Iap2PhoneDiagnosticKind.COMMUNICATIONS,
                messageId = 0x4158,
                payloadBytes = 9,
                parameterShape = "0:1B,4:0B",
            ),
        )
        CarPlayRuntimeDiagnosticSnapshot.recordAudioAdvertisement(
            context,
            attempt,
            AirPlayAudioAdvertisement(
                formatCount = 2,
                latencyCount = 2,
                outputAudioTypes = listOf("telephony", "speechRecognition"),
                inputAudioTypes = listOf("telephony", "speechRecognition"),
            ),
        )
        CarPlayRuntimeDiagnosticSnapshot.recordAudioRoute(
            context,
            attempt,
            audioEvent("telephony"),
        )

        val report = CarPlayRuntimeDiagnosticSnapshot.report(context)

        assertTrue(report.contains("Incoming"))
        assertTrue(report.contains("raw=2"))
        assertTrue(report.contains("direction"))
        assertTrue(report.contains("Call state=2"))
        assertTrue(report.contains("communications=1"))
        assertTrue(report.contains("malformed=1"))
        assertTrue(report.contains("telephony, speechRecognition"))
        assertTrue(report.contains("state=playing"))
        assertFalse(report.contains(DRIVER_ADDRESS))
        assertFalse(report.contains("Private Caller"))
    }

    @Test
    fun rejectsLateEventsFromAnOlderConnectionAttempt() {
        val oldAttempt = begin()
        val currentAttempt = begin()

        CarPlayRuntimeDiagnosticSnapshot.recordPhone(
            context,
            oldAttempt,
            Iap2PhoneDiagnosticEvent(
                kind = Iap2PhoneDiagnosticKind.CALL_STATE,
                messageId = 0x4155,
                payloadBytes = 1,
                parameterShape = "2:1B",
                callState = Iap2CallState.ACTIVE,
                callStateRaw = 4,
            ),
        )
        CarPlayRuntimeDiagnosticSnapshot.recordAudioRoute(
            context,
            oldAttempt,
            audioEvent("media"),
        )

        val report = CarPlayRuntimeDiagnosticSnapshot.report(context)
        assertTrue(report.contains("Call state=0"))
        assertTrue(report.contains("No phone-status event observed yet"))
        assertFalse(report.contains("state=playing"))
        assertTrue(currentAttempt.isNotBlank())
    }

    private fun begin(): String = CarPlayRuntimeDiagnosticSnapshot.begin(
        context = context,
        transport = "wireless",
        resolution = BluetoothAudioTransportResolution(
            requestedMedia = AudioTransportMode.BLUETOOTH,
            requestedPhone = AudioTransportMode.CARPLAY,
            effectiveMedia = AudioTransportMode.BLUETOOTH,
            effectivePhone = AudioTransportMode.CARPLAY,
            backend = WirelessBluetoothBackendType.GOC,
            targetAddress = DRIVER_ADDRESS,
            targetSelection = BluetoothAudioTargetSelection.PREFERRED,
            mediaProfileConnected = true,
            phoneProfileConnected = false,
        ),
        advancedAudioMapping = true,
        mediaStreamType = AudioManager.STREAM_MUSIC,
        phoneStreamType = AudioManager.STREAM_VOICE_CALL,
        assistantStreamType = AudioManager.STREAM_VOICE_CALL,
        navigationStreamType = AudioManager.STREAM_MUSIC,
    )

    private fun audioEvent(audioType: String) = AudioRouteDiagnosticEvent(
        state = AudioRouteDiagnosticState.PLAYING,
        payloadType = 100,
        audioType = audioType,
        codec = AudioCodecKind.LPCM,
        sampleRate = 16_000,
        channels = 1,
        channel = "PHONE",
        usage = AudioAttributes.USAGE_VOICE_COMMUNICATION,
        contentType = AudioAttributes.CONTENT_TYPE_SPEECH,
        configuredStreamType = AudioManager.STREAM_VOICE_CALL,
        focusStreamType = AudioManager.STREAM_VOICE_CALL,
        usageFallback = false,
        audioTrackState = AudioTrack.STATE_INITIALIZED,
        playState = AudioTrack.PLAYSTATE_PLAYING,
        routedDeviceType = 7,
    )

    private companion object {
        const val DRIVER_ADDRESS = "AA:BB:CC:DD:EE:01"
    }
}
