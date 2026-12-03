package com.geekplay.protocol.carlife

import android.hardware.usb.UsbDevice
import com.geekplay.transport.BlockingDuplexByteStream
import com.geekplay.vehicle.DisplaySize
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarLifeSessionCryptoDispatchTest {
    @Test
    fun usbAndWifiSessionsFollowPlaintextAndEncryptedNegotiationForMediaAndReturnCommands() {
        for (usb in listOf(true, false)) {
          for (phone in listOf(
              CarLifeTestPhone(contentEncryption = 0),
              CarLifeTestPhone(contentEncryption = 1),
              CarLifeTestPhone(contentEncryption = 1, sealsKeyConfirmation = true),
              CarLifeTestPhone(contentEncryption = 0, usesPhoneProof = false),
              CarLifeTestPhone(contentEncryption = 1, usesPhoneProof = false),
              CarLifeTestPhone(contentEncryption = null, usesPhoneProof = false),
              CarLifeTestPhone(contentEncryption = null, usesPhoneProof = false, sendsDeviceInfo = false),
          )) {
            val peer = PeerTransport(usb, phone = phone)
            val media = Media()
            val handshake = CarLifeHandshake(config())
            lateinit var sender: CarLifeFrameSender
            val session = session(usb, peer, handshake) { port, _ -> sender = port; media }
            try {
                assertFalse(sender.send(CarLifeTestPhone.command(CarLifeService.TOUCH_HARD_KEY, byteArrayOf(8, 1))))
                session.start()
                assertTrue(media.video.await(3, TimeUnit.SECONDS))
                assertArrayEquals(VIDEO, media.frames.single { it.channel == CarLifeChannel.VIDEO }.payload)
                assertFalse(media.frames.any { it.serviceType == CarLifeService.MEDIA_INIT })
                val button = CarLifeTestPhone.command(CarLifeService.TOUCH_HARD_KEY, byteArrayOf(8, 16))
                assertTrue(sender.send(button))
                assertTrue(peer.button.await(2, TimeUnit.SECONDS))
                assertArrayEquals(button.payload, peer.plainSent.last { it.serviceType == button.serviceType }.payload)
                val wire = peer.wireSent.last { it.serviceType == button.serviceType }
                if (phone.encrypted) {
                    assertEquals(16, wire.payload.size)
                    assertFalse(wire.payload.contentEquals(button.payload))
                    val ack = peer.wireSent.single { it.serviceType == CarLifeService.HU_CONTENT_KEY_ACK }
                    assertEquals(0, ack.payload.size)
                    assertEquals(0, peer.wireSent.single { it.serviceType == CarLifeService.HU_CONTENT_ENCRYPTION_READY }.payload.size)
                } else {
                    assertArrayEquals(button.payload, wire.payload)
                    assertTrue(peer.wireSent.none { it.serviceType == CarLifeService.HU_CONTENT_PUBLIC_KEY ||
                        it.serviceType == CarLifeService.HU_CONTENT_KEY_ACK ||
                        it.serviceType == CarLifeService.HU_CONTENT_ENCRYPTION_READY })
                }
            } finally {
                assertTrue(session.closeAndAwait(2000).completed)
                assertThrows(CarLifeConnectionException::class.java) { handshake.encodeFrame(CarLifeTestPhone.command(1)) }
            }
          }
        }
    }

    @Test
    fun invalidPhoneProofIsRepliedToBeforeClosingWithoutStartingMedia() {
        val peer = PeerTransport(usb = true, badProof = true)
        val media = Media()
        val failed = CountDownLatch(1)
        val failures = CopyOnWriteArrayList<CarLifeFailure>()
        val session = session(true, peer, CarLifeHandshake(config())) { _, _ -> media }
        session.attachPresentation(object : CarLifeSessionObserver {
            override fun onTransportError(error: CarLifeFailure) { failures += error; failed.countDown() }
        })
        try {
            session.start()
            assertTrue(failed.await(3, TimeUnit.SECONDS))
            assertEquals(CarLifeFailureKind.AUTHENTICATION_FAILED, failures.single().kind)
            assertArrayEquals(byteArrayOf(8, 0), peer.plainSent.single {
                it.serviceType == CarLifeService.HU_VERIFIED_PHONE_RESULT
            }.payload)
            assertTrue(media.frames.isEmpty())
            assertFalse(peer.phone.encrypted)
        } finally { assertTrue(session.closeAndAwait(2000).completed) }
    }

    @Test
    fun corruptedEncryptedVideoFailsAsCryptoAndNeverReachesMedia() {
        val peer = PeerTransport(usb = false, corruptVideo = true)
        val media = Media()
        val failed = CountDownLatch(1)
        val failures = CopyOnWriteArrayList<CarLifeFailure>()
        val session = session(false, peer, CarLifeHandshake(config())) { _, _ -> media }
        session.attachPresentation(object : CarLifeSessionObserver {
            override fun onTransportError(error: CarLifeFailure) { failures += error; failed.countDown() }
        })
        try {
            session.start()
            assertTrue(failed.await(3, TimeUnit.SECONDS))
            assertEquals(CarLifeFailureKind.CONTENT_ENCRYPTION_FAILED, failures.single().kind)
            assertTrue(media.frames.none { it.channel == CarLifeChannel.VIDEO })
        } finally { assertTrue(session.closeAndAwait(2000).completed) }
    }

    private fun session(
        usb: Boolean,
        peer: CarLifeFrameTransport,
        handshake: CarLifeHandshake,
        media: (CarLifeFrameSender, CarLifeVideoEncoderInfo) -> CarLifeSessionMedia,
    ) = DefaultCarLifeSession(context = org.robolectric.RuntimeEnvironment.getApplication(),
        request = CarLifeLaunchRequest(
            usbDevice = if (usb) Shadow.newInstanceOf(UsbDevice::class.java) else null,
            connectionMethod = if (usb) CarLifeConnectionMethods.USB else CarLifeConnectionMethods.HOTSPOT,
            displaySize = DisplaySize(1920, 720), microphoneEnabled = false,
            wirelessEndpointProvider = if (usb) null else object : CarLifeWirelessEndpointProvider {
                override fun awaitPhoneAddress(onStatus: (CarLifeStatus) -> Unit) = "127.0.0.1"
                override fun close() = Unit
            },
        ),
        handshake = handshake,
        openStream = { error("Uses the explicit test transport") },
        openTransport = { peer },
        createMedia = media,
        frameReadTimeoutMillis = 10,
    )

    private class PeerTransport(
        val usb: Boolean,
        val badProof: Boolean = false,
        val corruptVideo: Boolean = false,
        val phone: CarLifeTestPhone = CarLifeTestPhone(),
    ) : CarLifeFrameTransport {
        override val label = if (usb) "USB" else "Wi-Fi"
        private val incoming = LinkedBlockingQueue<CarLifeFrame>()
        val plainSent = CopyOnWriteArrayList<CarLifeFrame>()
        val wireSent = CopyOnWriteArrayList<CarLifeFrame>()
        val button = CountDownLatch(1)
        private var sentVideo = false
        private val streams = (1..7).associateWith { channel -> object : BlockingDuplexByteStream {
            override fun send(data: ByteArray) = synchronized(this@PeerTransport) {
                val wire = if (usb) CarLifeFrameCodec.decode(data) else CarLifeFrameCodec.decodeBody(channel, data)
                wireSent += wire
                plainSent += phone.decodeHu(wire)
                var replies = phone.respond(wire)
                if (badProof && wire.serviceType == CarLifeService.HU_PHONE_CHALLENGE) {
                    replies = listOf(CarLifeTestPhone.command(CarLifeService.MOBILE_AUTHENTICATION_RESPONSE,
                        CarLifeProtoCodec.encodeAuthenticationText("0".repeat(32))))
                }
                incoming.addAll(replies)
                    if (wire.serviceType == CarLifeService.HU_PROTOCOL_VERSION) {
                    incoming.add(CarLifeFrame(CarLifeChannel.MEDIA, CarLifeService.MEDIA_INIT,
                        byteArrayOf(8, 0x44, 16, 2, 24, 16)))
                }
                if (phone.videoRequested && !sentVideo) {
                    sentVideo = true
                    incoming.add(phone.toWire(CarLifeTestPhone.command(CarLifeService.VIDEO_ENCODER_INIT_DONE,
                        CarLifeProtoCodec.encode(CarLifeVideoEncoderInfo(1920, 720, 30)))))
                    val video = CarLifeFrame(CarLifeChannel.VIDEO, CarLifeService.VIDEO_DATA, VIDEO)
                    incoming.add(if (corruptVideo) video.copy(payload = ByteArray(15)) else phone.toWire(video))
                }
                if (wire.serviceType == CarLifeService.TOUCH_HARD_KEY) button.countDown()
                Unit
            }
            override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? = error("Uses frame queue")
            override fun close() = Unit
        } }
        override fun read(timeoutMillis: Long): CarLifeFrame = incoming.poll(timeoutMillis, TimeUnit.MILLISECONDS)
            ?: throw SocketTimeoutException()
        override fun pendingWrite(frame: CarLifeFrame) = CarLifePendingWrite(
            streams.getValue(if (usb) CarLifeChannel.COMMAND else frame.channel),
            if (usb) CarLifeFrameCodec.encode(frame) else CarLifeFrameCodec.encodeBody(frame),
        )
        override fun close() = Unit
    }

    private class Media : CarLifeSessionMedia {
        override fun setMediaMetricsMonitor(monitor: com.geekplay.media.MediaMetricsMonitor?) = Unit
        val frames = CopyOnWriteArrayList<CarLifeFrame>()
        val video = CountDownLatch(1)
        override fun accept(frame: CarLifeFrame) {
            frames += frame
            if (frame.channel == CarLifeChannel.VIDEO) video.countDown()
        }
        override fun onVideoInitialized(videoInfo: CarLifeVideoEncoderInfo) = Unit
        override fun attachSurface(surface: android.view.Surface) = Unit
        override fun detachSurface(surface: android.view.Surface) = Unit
        override fun sendTouch(action: Int, viewX: Float, viewY: Float, viewWidth: Int, viewHeight: Int) = false
        override fun sendHardKey(keyCode: Int) = false
        override fun close() = Unit
    }

    private fun config() = CarLifeHandshakeConfig("test-receiver", CarLifeDeviceInfo(os = "Android", sdk = "22"),
        CarLifeVideoEncoderInfo(1920, 720, 30), CarLifeFeatureConfigList(emptyList()), CarLifeVehicleInfoList(emptyList()))
    private companion object { val VIDEO = byteArrayOf(0, 0, 0, 1, 0x65, 1) }
}
