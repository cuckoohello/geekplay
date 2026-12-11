package com.geekplay.protocol.carlife

import android.content.Context
import android.view.Surface
import com.geekplay.media.VideoCodec
import com.geekplay.media.AndroidMediaSink
import com.geekplay.media.VideoPayload
import com.geekplay.media.MetadataMediaStreamRoles
import com.geekplay.platform.android.audio.NavigationAudioOutputPlan
import java.util.concurrent.atomic.AtomicBoolean

internal class AndroidCarLifeSessionMedia(
    context: Context,
    initialVideoInfo: CarLifeVideoEncoderInfo,
    private val sender: CarLifeFrameSender,
    microphoneEnabled: Boolean,
    microphoneGainPercent: Int = com.geekplay.configuration.ProjectionAudioSettings.DEFAULT_MICROPHONE_GAIN_PERCENT,
    mainMediaAudioBufferDurationMs: Int,
    navigationAudioOutputPlan: NavigationAudioOutputPlan,
    audioOutputs: com.geekplay.vehicle.audio.AudioOutputSettings = com.geekplay.vehicle.audio.AudioOutputSettings(),
    carBluetoothAudioEnabled: Boolean = false,
    videoTrial: CarLifeVideoTrial? = null,
    diagnostics: (String) -> Unit = {},
) : CarLifeSessionMedia {
    private val surfaceLock = Any()
    private val closed = AtomicBoolean(false)
    private val sink = AndroidMediaSink(
        context = context.applicationContext,
        surface = null,
        videoWidth = initialVideoInfo.width,
        videoHeight = initialVideoInfo.height,
        videoFrameRate = initialVideoInfo.frameRate,
        streamRoles = MetadataMediaStreamRoles,
        videoSmoothnessProbe = videoTrial?.video,
    )
    private val videoLifecycle = CarLifeVideoLifecycle()
    private val videoRenderer = object : CarLifeVideoRenderer {
        override fun configureH264(codecData: ByteArray) {
            sink.onVideoCodec(SCREEN_TYPE, VideoCodec.H264)
            sink.onVideoConfig(SCREEN_TYPE, codecData)
        }

        override fun submitH264(accessUnit: ByteArray) {
            sink.onVideoFrame(SCREEN_TYPE, VideoPayload.owned(accessUnit))
        }

        override fun close() = Unit
    }
    private val audioRenderer = AndroidCarLifeAudioRenderer(
        context = context.applicationContext,
        mainMediaAudioBufferDurationMs = mainMediaAudioBufferDurationMs,
        navigationAudioOutputPlan = navigationAudioOutputPlan,
        audioOutputs = audioOutputs,
        diagnostics = diagnostics,
    )
    private val protocolAudioRenderer: CarLifeAudioRenderer =
        if (carBluetoothAudioEnabled) {
            diagnostics("[CL] [AUDIO] mode=bluetooth pcm_output=disabled")
            NoOpCarLifeAudioRenderer
        } else {
            audioRenderer
        }
    private val microphone = if (microphoneEnabled) {
        AndroidCarLifeMicrophone(context.applicationContext, sender, microphoneGainPercent = microphoneGainPercent)
    } else null
    private val protocol = CarLifeProjectionProtocol(
        videoInfo = initialVideoInfo,
        sender = sender,
        videoRenderer = videoRenderer,
        audioRenderer = protocolAudioRenderer,
        microphone = microphone ?: NoOpCarLifeMicrophone,
    )
    private var surface: Surface? = null

    override fun mediaEvidence() = audioRenderer.diagnostics(sink.diagnostics()).copy(
        microphoneStarted = microphone?.isCapturing == true,
    )

    init {
        sink.onScreenStreamActive(SCREEN_TYPE, true)
        sink.onVideoRecoveryHandler(SCREEN_TYPE) {
            sendVideoCommands(videoLifecycle.onRecoveryRequested())
        }
    }

    override fun accept(frame: CarLifeFrame) {
        if (!closed.get()) protocol.accept(frame)
    }

    override fun setMediaMetricsMonitor(monitor: com.geekplay.media.MediaMetricsMonitor?) {
        if (closed.get()) return
        sink.setMediaMetricsMonitor(monitor)
        audioRenderer.setMediaMetricsMonitor(monitor)
    }

    override fun updateNavigationAudioOutputPlan(plan: NavigationAudioOutputPlan): Boolean {
        if (closed.get()) return false
        audioRenderer.updateNavigationAudioOutputPlan(plan)
        return true
    }

    override fun updateAudioOutputs(settings: com.geekplay.vehicle.audio.AudioOutputSettings): Boolean {
        if (closed.get()) return false
        audioRenderer.updateAudioOutputs(settings)
        return true
    }

    override fun onVideoInitialized(videoInfo: CarLifeVideoEncoderInfo) {
        if (closed.get()) return
        protocol.updateVideoInfo(videoInfo)
        sendVideoCommands(videoLifecycle.onVideoInitialized())
    }

    override fun onVideoBacklogDropped(): Boolean {
        if (closed.get()) return false
        return sendVideoCommands(videoLifecycle.onRecoveryRequested())
    }

    override fun attachSurface(surface: Surface) {
        synchronized(surfaceLock) {
            if (closed.get() || this.surface === surface) return
            this.surface?.let { previous ->
                sendVideoCommands(videoLifecycle.onSurfaceUnavailable())
                sink.clearSurface(SCREEN_TYPE, previous)
            }
            this.surface = surface
            sink.setSurface(SCREEN_TYPE, surface)
            sendVideoCommands(videoLifecycle.onSurfaceAvailable())
        }
    }

    override fun detachSurface(surface: Surface) {
        synchronized(surfaceLock) {
            if (this.surface !== surface) return
            sendVideoCommands(videoLifecycle.onSurfaceUnavailable())
            sink.clearSurface(SCREEN_TYPE, surface)
            this.surface = null
        }
    }

    override fun sendTouch(
        action: Int,
        viewX: Float,
        viewY: Float,
        viewWidth: Int,
        viewHeight: Int,
    ): Boolean =
        sendTouch(
            action = action,
            viewX = viewX,
            viewY = viewY,
            pointerX = null,
            pointerY = null,
            viewWidth = viewWidth,
            viewHeight = viewHeight,
        )

    override fun sendTouch(
        action: Int,
        viewX: Float,
        viewY: Float,
        pointerX: Float?,
        pointerY: Float?,
        viewWidth: Int,
        viewHeight: Int,
    ): Boolean =
        !closed.get() &&
            protocol.sendTouch(
                action,
                viewX,
                viewY,
                pointerX,
                pointerY,
                viewWidth,
                viewHeight,
            )

    override fun sendHardKey(keyCode: Int): Boolean =
        !closed.get() && protocol.sendHardKey(keyCode)

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        sink.setMediaMetricsMonitor(null)
        audioRenderer.setMediaMetricsMonitor(null)
        synchronized(surfaceLock) {
            surface?.let { attached ->
                sendVideoCommands(videoLifecycle.onSurfaceUnavailable())
                sink.clearSurface(SCREEN_TYPE, attached)
            }
            surface = null
        }
        sink.onVideoRecoveryHandler(SCREEN_TYPE, null)
        protocol.close()
        sink.onScreenStreamActive(SCREEN_TYPE, false)
        sink.close()
    }

    private fun sendVideoCommands(serviceTypes: List<Int>): Boolean {
        var sent = true
        serviceTypes.forEach { serviceType ->
            sent = sender.send(
                CarLifeFrame(
                    channel = CarLifeChannel.COMMAND,
                    serviceType = serviceType,
                ),
            ) && sent
        }
        return sent
    }

    private companion object {
        const val SCREEN_TYPE = 110
    }
}
