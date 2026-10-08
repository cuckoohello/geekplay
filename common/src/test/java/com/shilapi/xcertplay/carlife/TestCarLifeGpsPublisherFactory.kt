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
    val reportingChanges = mutableListOf<Boolean>()
    private var started = false
    private var reportingEnabled = false

    override fun start() {
        startCount++
        started = true
        sendGpsIfReady()
    }

    override fun setReportingEnabled(enabled: Boolean) {
        if (reportingEnabled == enabled) return
        reportingEnabled = enabled
        reportingChanges += enabled
        sendGpsIfReady()
    }

    private fun sendGpsIfReady() {
        if (!started || !reportingEnabled) return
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
        started = false
        reportingEnabled = false
    }
}
