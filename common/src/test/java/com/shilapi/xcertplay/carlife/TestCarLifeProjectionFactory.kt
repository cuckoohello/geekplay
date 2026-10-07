package com.shilapi.xcertplay.carlife

import android.app.Activity
import android.graphics.Color
import android.view.View

internal object TestCarLifeProjectionFactory : CarLifeProjectionFactory {
    override fun create(
        activity: Activity,
        videoInfo: CarLifeVideoEncoderInfo,
        sender: CarLifeFrameSender,
    ): CarLifeProjection = object : CarLifeProjection {
        override val view: View = View(activity).apply {
            setBackgroundColor(Color.BLACK)
        }

        override fun accept(frame: CarLifeFrame) = Unit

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
