package com.geekplay.protocol.carlife

import android.view.MotionEvent
import com.geekplay.media.MediaCodecSupport
import java.io.Closeable

internal fun interface CarLifeFrameSender {
    fun send(frame: CarLifeFrame): Boolean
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
            CarLifeService.MOBILE_SCREEN_ON,
            CarLifeService.MOBILE_FOREGROUND -> Unit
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
    ): Boolean = sendTouch(
        action = action,
        viewX = viewX,
        viewY = viewY,
        pointerX = null,
        pointerY = null,
        viewWidth = viewWidth,
        viewHeight = viewHeight,
    )

    fun sendTouch(
        action: Int,
        viewX: Float,
        viewY: Float,
        pointerX: Float?,
        pointerY: Float?,
        viewWidth: Int,
        viewHeight: Int,
    ): Boolean {
        if (viewWidth <= 0 || viewHeight <= 0) return false
        if ((pointerX == null) != (pointerY == null)) return false
        val protocolAction = when (action and MotionEvent.ACTION_MASK) {
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_MOVE,
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_POINTER_UP -> action
            MotionEvent.ACTION_CANCEL -> CarLifeTouchActionCode.UP
            else -> return false
        }
        val x = scaleCoordinate(viewX, viewWidth, videoInfo.width)
        val y = scaleCoordinate(viewY, viewHeight, videoInfo.height)
        val scaledPointerX = pointerX?.let {
            scaleCoordinate(it, viewWidth, videoInfo.width)
        }
        val scaledPointerY = pointerY?.let {
            scaleCoordinate(it, viewHeight, videoInfo.height)
        }
        return sender.send(
            CarLifeFrame(
                channel = CarLifeChannel.TOUCH,
                serviceType = CarLifeService.TOUCH_ACTION,
                payload = CarLifeProtoCodec.encode(
                    CarLifeTouchAction(
                        action = protocolAction,
                        x = x,
                        y = y,
                        pointerX = scaledPointerX,
                        pointerY = scaledPointerY,
                    ),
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
