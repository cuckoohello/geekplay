package com.shilapi.xcertplay.carlife

import android.content.Context
import android.graphics.Color
import android.view.View

internal object TestCarLifeProjectionFactory : CarLifeProjectionFactory {
    override fun create(
        context: Context,
        videoInfo: CarLifeVideoEncoderInfo,
        sender: CarLifeFrameSender,
    ): CarLifeProjection = object : CarLifeProjection {
        override val view: View = View(context).apply {
            setBackgroundColor(Color.BLACK)
        }

        override fun accept(frame: CarLifeFrame) = Unit

        override fun onVideoInitialized(videoInfo: CarLifeVideoEncoderInfo) {
            sender.send(
                CarLifeFrame(
                    channel = CarLifeChannel.COMMAND,
                    serviceType = CarLifeService.VIDEO_ENCODER_START,
                ),
            )
        }

        override fun sendHardKey(keyCode: Int): Boolean =
            sender.send(
                CarLifeFrame(
                    channel = CarLifeChannel.TOUCH,
                    serviceType = CarLifeService.TOUCH_HARD_KEY,
                    payload = CarLifeProtoCodec.encode(CarLifeHardKey(keyCode)),
                ),
            )

        override fun close() = Unit
    }
}
