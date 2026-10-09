package com.shilapi.xcertplay.carlife

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import com.shilapi.xcertplay.AirPlayPersistence
import com.shilapi.xcertplay.NavigationAudioDuckingSettings
import com.shilapi.xcertplay.airplay.VideoCodec
import com.shilapi.xcertplay.media.AndroidMediaSink
import com.shilapi.xcertplay.media.MediaCodecSupport
import com.shilapi.xcertplay.system.HeadUnitCapabilityResolver
import java.io.Closeable

internal fun interface CarLifeFrameSender {
    fun send(frame: CarLifeFrame): Boolean
}

internal interface CarLifeProjection : Closeable {
    val view: View
    fun accept(frame: CarLifeFrame)
    fun onVideoInitialized(videoInfo: CarLifeVideoEncoderInfo)
    fun sendHardKey(keyCode: Int): Boolean
}

internal fun interface CarLifeProjectionFactory {
    fun create(
        context: Context,
        videoInfo: CarLifeVideoEncoderInfo,
        sender: CarLifeFrameSender,
    ): CarLifeProjection
}

internal object AndroidCarLifeProjectionFactory : CarLifeProjectionFactory {
    override fun create(
        context: Context,
        videoInfo: CarLifeVideoEncoderInfo,
        sender: CarLifeFrameSender,
    ): CarLifeProjection = AndroidCarLifeProjection(context, videoInfo, sender)
}

internal interface CarLifeVideoRenderer : Closeable {
    fun configureH264(codecData: ByteArray)
    fun submitH264(accessUnit: ByteArray)
}

internal class CarLifeProjectionProtocol(
    videoInfo: CarLifeVideoEncoderInfo,
    private val sender: CarLifeFrameSender,
    private val videoRenderer: CarLifeVideoRenderer,
    private val audioRenderer: CarLifeAudioRenderer = NoOpCarLifeAudioRenderer,
    private val microphone: CarLifeMicrophone = NoOpCarLifeMicrophone,
) : Closeable {
    @Volatile
    private var videoInfo = videoInfo
    private var videoConfigured = false
    private var pendingCodecData = ByteArray(0)

    fun updateVideoInfo(videoInfo: CarLifeVideoEncoderInfo) {
        this.videoInfo = videoInfo
    }

    fun accept(frame: CarLifeFrame) {
        when (frame.channel) {
            CarLifeChannel.COMMAND -> acceptCommand(frame)
            CarLifeChannel.VIDEO -> acceptVideo(frame)
            else -> acceptAudio(frame)
        }
    }

    private fun acceptCommand(frame: CarLifeFrame) {
        when (frame.serviceType) {
            CarLifeService.MIC_RECORD_PREPARE_START -> {
                microphone.prepare()
                sender.send(
                    CarLifeFrame(
                        channel = CarLifeChannel.COMMAND,
                        serviceType = CarLifeService.MIC_RECORD_PREPARE_DONE,
                    ),
                )
            }
            CarLifeService.MIC_RECORD_WAKEUP_START,
            CarLifeService.MIC_RECORD_RECOGNITION_START -> microphone.start()
            CarLifeService.MIC_RECORD_END -> microphone.stop()
        }
    }

    private fun acceptVideo(frame: CarLifeFrame) {
        if (frame.serviceType != CarLifeService.VIDEO_DATA || frame.payload.isEmpty()) return
        if (!videoConfigured) {
            if (pendingCodecData.size + frame.payload.size <= MAX_CODEC_DATA_BYTES) {
                pendingCodecData += frame.payload
            } else {
                pendingCodecData = frame.payload
            }
            val (sps, pps) = MediaCodecSupport.avcParameterSets(pendingCodecData)
            if (sps.isEmpty() || pps.isEmpty()) return
            videoRenderer.configureH264(pendingCodecData)
            pendingCodecData = ByteArray(0)
            videoConfigured = true
        }
        val annexB = MediaCodecSupport.toAnnexB(frame.payload)
        if (annexB.isNotEmpty()) videoRenderer.submitH264(annexB)
    }

    private fun acceptAudio(frame: CarLifeFrame) {
        val stream = CarLifeAudioStream.fromChannel(frame.channel) ?: return
        when (frame.serviceType) {
            CarLifeService.MEDIA_INIT,
            CarLifeService.TTS_INIT,
            CarLifeService.VR_INIT ->
                audioRenderer.configure(stream, CarLifeProtoCodec.decodeAudioConfig(frame.payload))
            CarLifeService.MEDIA_DATA,
            CarLifeService.TTS_DATA,
            CarLifeService.VR_DATA -> audioRenderer.write(stream, frame.payload)
            CarLifeService.MEDIA_PAUSE -> audioRenderer.pause(stream)
            CarLifeService.MEDIA_RESUME -> audioRenderer.resume(stream)
            CarLifeService.MEDIA_STOP,
            CarLifeService.TTS_STOP,
            CarLifeService.VR_STOP -> audioRenderer.stop(stream)
        }
    }

    fun sendTouch(
        action: Int,
        viewX: Float,
        viewY: Float,
        viewWidth: Int,
        viewHeight: Int,
    ): Boolean {
        if (viewWidth <= 0 || viewHeight <= 0) return false
        val protocolAction = when (action) {
            MotionEvent.ACTION_DOWN -> CarLifeTouchActionCode.DOWN
            MotionEvent.ACTION_MOVE -> CarLifeTouchActionCode.MOVE
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> CarLifeTouchActionCode.UP
            else -> return false
        }
        val x = scaleCoordinate(viewX, viewWidth, videoInfo.width)
        val y = scaleCoordinate(viewY, viewHeight, videoInfo.height)
        return sender.send(
            CarLifeFrame(
                channel = CarLifeChannel.TOUCH,
                serviceType = CarLifeService.TOUCH_ACTION,
                payload = CarLifeProtoCodec.encode(
                    CarLifeTouchAction(protocolAction, x, y),
                ),
            ),
        )
    }

    fun sendHardKey(keyCode: Int): Boolean =
        sender.send(
            CarLifeFrame(
                channel = CarLifeChannel.TOUCH,
                serviceType = CarLifeService.TOUCH_HARD_KEY,
                payload = CarLifeProtoCodec.encode(CarLifeHardKey(keyCode)),
            ),
        )

    override fun close() {
        microphone.close()
        videoRenderer.close()
        audioRenderer.close()
    }

    private fun scaleCoordinate(value: Float, sourceSize: Int, targetSize: Int): Int {
        if (targetSize <= 1) return 0
        val normalized = value.coerceIn(0f, sourceSize.toFloat()) / sourceSize
        return (normalized * targetSize).toInt().coerceIn(0, targetSize - 1)
    }

    private companion object {
        const val MAX_CODEC_DATA_BYTES = 256 * 1024
    }
}

internal class CarLifeVideoLifecycle {
    private var initialized = false
    private var surfaceAvailable = false
    private var encoderRunning = false

    @Synchronized
    fun onVideoInitialized(): List<Int> {
        initialized = true
        return startIfReady()
    }

    @Synchronized
    fun onSurfaceAvailable(): List<Int> {
        surfaceAvailable = true
        return startIfReady()
    }

    @Synchronized
    fun onSurfaceUnavailable(): List<Int> {
        surfaceAvailable = false
        if (!encoderRunning) return emptyList()
        encoderRunning = false
        return listOf(CarLifeService.VIDEO_ENCODER_STOP)
    }

    @Synchronized
    fun onRecoveryRequested(): List<Int> =
        if (initialized && surfaceAvailable && encoderRunning) {
            listOf(
                CarLifeService.VIDEO_ENCODER_STOP,
                CarLifeService.VIDEO_ENCODER_START,
            )
        } else {
            emptyList()
        }

    private fun startIfReady(): List<Int> {
        if (!initialized || !surfaceAvailable || encoderRunning) return emptyList()
        encoderRunning = true
        return listOf(CarLifeService.VIDEO_ENCODER_START)
    }
}

private class AndroidCarLifeProjection(
    context: Context,
    videoInfo: CarLifeVideoEncoderInfo,
    private val sender: CarLifeFrameSender,
) : CarLifeProjection {
    private val appContext = context.applicationContext
    private val isGkui = HeadUnitCapabilityResolver.read(appContext).isGkui
    private val videoLifecycle = CarLifeVideoLifecycle()
    private val mediaSink = AndroidMediaSink(
        videoWidth = videoInfo.width,
        videoHeight = videoInfo.height,
        appContext = appContext,
    )
    private val renderer = object : CarLifeVideoRenderer {
        override fun configureH264(codecData: ByteArray) {
            mediaSink.onVideoCodec(SCREEN_TYPE, VideoCodec.H264)
            mediaSink.onVideoConfig(SCREEN_TYPE, codecData)
        }

        override fun submitH264(accessUnit: ByteArray) {
            mediaSink.onVideoFrame(SCREEN_TYPE, accessUnit)
        }

        override fun close() {
            mediaSink.onScreenStreamActive(SCREEN_TYPE, false)
            mediaSink.close()
        }
    }
    private val audioRenderer = AndroidCarLifeAudioRenderer(
        context = appContext,
        mediaStreamType = AirPlayPersistence.loadMediaAudioStreamType(appContext),
        navigationStreamType = AirPlayPersistence.loadNavigationAudioStreamType(appContext),
        assistantStreamType = AirPlayPersistence.loadAssistantAudioStreamType(appContext),
        isGkui = isGkui,
        navigationDuckingEnabled = NavigationAudioDuckingSettings.load(
            appContext,
            isGkui,
        ),
    )
    private val microphone = AndroidCarLifeMicrophone(appContext, sender)
    private val protocol = CarLifeProjectionProtocol(
        videoInfo = videoInfo,
        sender = sender,
        videoRenderer = renderer,
        audioRenderer = audioRenderer,
        microphone = microphone,
    )
    private var surface: Surface? = null

    override val view: TextureView = TextureView(appContext).apply {
        isFocusable = true
        isFocusableInTouchMode = true
        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(
                surfaceTexture: SurfaceTexture,
                width: Int,
                height: Int,
            ) {
                val next = Surface(surfaceTexture)
                surface = next
                mediaSink.setSurface(SCREEN_TYPE, next)
                sendVideoCommands(videoLifecycle.onSurfaceAvailable())
            }

            override fun onSurfaceTextureSizeChanged(
                surfaceTexture: SurfaceTexture,
                width: Int,
                height: Int,
            ) = Unit

            override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                sendVideoCommands(videoLifecycle.onSurfaceUnavailable())
                surface?.let { mediaSink.clearSurface(SCREEN_TYPE, it) }
                surface?.release()
                surface = null
                return true
            }

            override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit
        }
        setOnTouchListener { touchedView, event ->
            protocol.sendTouch(
                action = event.actionMasked,
                viewX = event.x,
                viewY = event.y,
                viewWidth = touchedView.width,
                viewHeight = touchedView.height,
            )
            true
        }
    }

    init {
        mediaSink.onScreenStreamActive(SCREEN_TYPE, true)
        mediaSink.setVideoRecoveryHandler(SCREEN_TYPE) {
            sendVideoCommands(videoLifecycle.onRecoveryRequested())
        }
    }

    override fun accept(frame: CarLifeFrame) {
        protocol.accept(frame)
    }

    override fun onVideoInitialized(videoInfo: CarLifeVideoEncoderInfo) {
        protocol.updateVideoInfo(videoInfo)
        mediaSink.setVideoDimensions(videoInfo.width, videoInfo.height)
        sendVideoCommands(videoLifecycle.onVideoInitialized())
    }

    override fun sendHardKey(keyCode: Int): Boolean = protocol.sendHardKey(keyCode)

    override fun close() {
        view.setOnTouchListener(null)
        sendVideoCommands(videoLifecycle.onSurfaceUnavailable())
        surface?.let { mediaSink.clearSurface(SCREEN_TYPE, it) }
        surface?.release()
        surface = null
        protocol.close()
    }

    private fun sendVideoCommands(serviceTypes: List<Int>) {
        serviceTypes.forEach { serviceType ->
            sender.send(
                CarLifeFrame(
                    channel = CarLifeChannel.COMMAND,
                    serviceType = serviceType,
                ),
            )
        }
    }

    private companion object {
        const val SCREEN_TYPE = 110
    }
}

internal object CarLifeTouchActionCode {
    const val DOWN = 0
    const val UP = 1
    const val MOVE = 2
}

internal object CarLifeHardKeyCode {
    const val PHONE_CALL = 2
    const val PHONE_END = 3
    const val BACK = 14
    const val PREVIOUS_TRACK = 15
    const val NEXT_TRACK = 16
    const val MEDIA_START = 31
    const val MEDIA_STOP = 32
    const val VOICE_START = 33
    const val VOICE_STOP = 34
}
