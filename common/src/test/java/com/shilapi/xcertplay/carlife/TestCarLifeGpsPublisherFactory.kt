package com.shilapi.xcertplay.carlife

import android.content.Context

internal class TestCarLifeGpsPublisherFactory : CarLifeGpsPublisherFactory {
    lateinit var publisher: TestCarLifeGpsPublisher

    override fun create(
        context: Context,
        sender: CarLifeFrameSender,
    ): CarLifeGpsPublisher = TestCarLifeGpsPublisher(sender).also {
        publisher = it
    }
}

internal class TestCarLifeGpsPublisher(
    private val sender: CarLifeFrameSender,
) : CarLifeGpsPublisher {
    var startCount = 0
    var closeCount = 0

    override fun start() {
        startCount++
        sender.send(
            CarLifeFrame(
                channel = CarLifeChannel.COMMAND,
                serviceType = CarLifeService.CAR_GPS,
                payload = byteArrayOf(0x08, 0x00),
            ),
        )
    }

    override fun close() {
        closeCount++
    }
}
