package com.geekplay.protocol.carlife

internal data class CarLifeHandshakeConfig(
    val receiverIdentifier: String,
    val deviceInfo: CarLifeDeviceInfo,
    val videoEncoderInfo: CarLifeVideoEncoderInfo,
    val featureConfig: CarLifeFeatureConfigList,
    val vehicleInfo: CarLifeVehicleInfoList,
    val featureConfigProvider: (() -> CarLifeFeatureConfigList)? = null,
    val statistics: CarLifeStatisticsInfo = CarLifeStatisticsInfo(),
)

internal enum class CarLifeHandshakeState {
    NEW,
    WAITING_FOR_VERSION_MATCH,
    WAITING_FOR_AUTHENTICATION,
    WAITING_FOR_PHONE_ELIGIBILITY,
    WAITING_FOR_FEATURE_CONFIG,
    WAITING_FOR_CONTENT_ENCRYPTION,
    WAITING_FOR_VIDEO_INITIALIZATION,
    WAITING_FOR_VIDEO,
    STREAMING,
    FAILED,
}

internal sealed interface CarLifeHandshakeEvent {
    data class Progress(val percent: Int) : CarLifeHandshakeEvent
    data class VideoInitialized(val videoInfo: CarLifeVideoEncoderInfo) : CarLifeHandshakeEvent
    data object Established : CarLifeHandshakeEvent
    data object FirstVideoPacket : CarLifeHandshakeEvent
    data object HostUiRequested : CarLifeHandshakeEvent
    data class GpsReportingChanged(val enabled: Boolean) : CarLifeHandshakeEvent
    data object VersionUnsupported : CarLifeHandshakeEvent
    data class AuthenticationFailed(val detail: String) : CarLifeHandshakeEvent
}

internal data class CarLifeHandshakeOutput(
    val frames: List<CarLifeFrame> = emptyList(),
    val events: List<CarLifeHandshakeEvent> = emptyList(),
) {
    companion object {
        val EMPTY = CarLifeHandshakeOutput()
    }
}

internal class CarLifeHandshake(
    private val config: CarLifeHandshakeConfig,
    private val createChallenge: () -> String = CarLifePhoneProof::challenge,
) : java.io.Closeable {
    val videoEncoderInfo: CarLifeVideoEncoderInfo
        get() = config.videoEncoderInfo

    @Volatile
    var state: CarLifeHandshakeState = CarLifeHandshakeState.NEW
        private set

    private var phoneInfo: CarLifeDeviceInfo? = null
    private var challenge: String? = null
    private var firstVideoReported = false
    private val contentEncryption = CarLifeContentEncryption()
    private var negotiatedEncryption: Boolean? = null

    val contentEncryptionEnabled: Boolean get() = contentEncryption.enabled

    val established: Boolean get() = when (state) {
        CarLifeHandshakeState.WAITING_FOR_VIDEO_INITIALIZATION,
        CarLifeHandshakeState.WAITING_FOR_VIDEO,
        CarLifeHandshakeState.STREAMING -> true
        else -> false
    }

    fun encodeFrame(frame: CarLifeFrame): CarLifeFrame = contentEncryption.encode(frame)
    fun decodeFrame(frame: CarLifeFrame): CarLifeFrame =
        if (state == CarLifeHandshakeState.WAITING_FOR_CONTENT_ENCRYPTION &&
            frame.channel == CarLifeChannel.COMMAND &&
            frame.serviceType == CarLifeService.MOBILE_CONTENT_ENCRYPTION_READY &&
            frame.payload.isNotEmpty()
        ) contentEncryption.decodeKeyConfirmation(frame) else contentEncryption.decode(frame)

    override fun close() {
        state = CarLifeHandshakeState.FAILED
        phoneInfo = null
        challenge = null
        contentEncryption.close()
    }

    fun start(): CarLifeHandshakeOutput {
        check(state == CarLifeHandshakeState.NEW) {
            "CarLife handshake has already started"
        }
        state = CarLifeHandshakeState.WAITING_FOR_VERSION_MATCH
        return CarLifeHandshakeOutput(
            frames = listOf(
                command(
                    CarLifeService.HU_PROTOCOL_VERSION,
                    CarLifeProtoCodec.encode(
                        CarLifeProtocolVersion(
                            majorVersion = PROTOCOL_MAJOR_VERSION,
                            minorVersion = PROTOCOL_MINOR_VERSION,
                        ),
                    ),
                ),
            ),
            events = listOf(CarLifeHandshakeEvent.Progress(0)),
        )
    }

    fun accept(frame: CarLifeFrame): CarLifeHandshakeOutput {
        if (state == CarLifeHandshakeState.FAILED) return CarLifeHandshakeOutput.EMPTY
        return when {
            frame.channel == CarLifeChannel.COMMAND -> acceptCommand(frame)
            frame.channel == CarLifeChannel.VIDEO &&
                frame.serviceType == CarLifeService.VIDEO_DATA -> acceptVideo()
            else -> CarLifeHandshakeOutput.EMPTY
        }
    }

    fun heartbeat(timestamp: Int): CarLifeFrame =
        CarLifeFrame(
            channel = CarLifeChannel.VIDEO,
            serviceType = CarLifeService.VIDEO_HEARTBEAT,
            timestamp = timestamp,
        )

    private fun acceptCommand(frame: CarLifeFrame): CarLifeHandshakeOutput =
        when (frame.serviceType) {
            CarLifeService.PROTOCOL_VERSION_MATCH_STATUS -> acceptVersionMatch(frame.payload)
            CarLifeService.MOBILE_DEVICE_INFO -> acceptDeviceInfo(frame.payload)
            CarLifeService.MOBILE_FEATURE_CONFIG_REQUEST -> acceptFeatureConfig(frame.payload)
            CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_REQUEST ->
                acceptCarDataSubscribeRequest()
            CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_START ->
                acceptCarDataSubscription(frame.payload, enabled = true)
            CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_STOP ->
                acceptCarDataSubscription(frame.payload, enabled = false)
            CarLifeService.MOBILE_AUTHENTICATION_RESPONSE -> acceptPhoneProof(frame.payload)
            CarLifeService.MOBILE_PHONE_ELIGIBILITY -> acceptEligibility(frame.payload)
            CarLifeService.MOBILE_START_CONTENT_ENCRYPTION -> requestPublicKey(frame.payload)
            CarLifeService.MOBILE_CONTENT_KEY -> installContentKey(frame.payload)
            CarLifeService.MOBILE_CONTENT_ENCRYPTION_READY -> acceptEncryptionReady(frame.payload)
            CarLifeService.MOBILE_GO_TO_DESKTOP ->
                CarLifeHandshakeOutput(
                    events = listOf(CarLifeHandshakeEvent.HostUiRequested),
                )
            CarLifeService.VIDEO_ENCODER_INIT_DONE ->
                acceptVideoInitialization(frame.payload)
            else -> CarLifeHandshakeOutput.EMPTY
        }

    private fun acceptVersionMatch(payload: ByteArray): CarLifeHandshakeOutput {
        if (state != CarLifeHandshakeState.WAITING_FOR_VERSION_MATCH) {
            return CarLifeHandshakeOutput.EMPTY
        }
        val match = CarLifeProtoCodec.decodeProtocolVersionMatchStatus(payload)
        if (match.matchStatus != PROTOCOL_VERSION_MATCH) {
            state = CarLifeHandshakeState.FAILED
            return CarLifeHandshakeOutput(
                events = listOf(CarLifeHandshakeEvent.VersionUnsupported),
            )
        }
        state = CarLifeHandshakeState.WAITING_FOR_AUTHENTICATION
        return CarLifeHandshakeOutput(
            frames = listOf(command(CarLifeService.HU_STATISTICS, CarLifeProtoCodec.encode(config.statistics))) +
                if (phoneInfo == null) emptyList() else deviceInfoAndChallenge(),
            events = listOf(CarLifeHandshakeEvent.Progress(30)),
        )
    }

    private fun acceptDeviceInfo(payload: ByteArray): CarLifeHandshakeOutput {
        if (state == CarLifeHandshakeState.NEW || phoneInfo != null) {
            return CarLifeHandshakeOutput.EMPTY
        }
        phoneInfo = CarLifeProtoCodec.decodeDeviceInfo(payload)
        return CarLifeHandshakeOutput(frames = if (state == CarLifeHandshakeState.WAITING_FOR_VERSION_MATCH) {
            emptyList()
        } else {
            deviceInfoAndChallenge()
        })
    }

    private fun deviceInfoAndChallenge(): List<CarLifeFrame> =
        listOf(command(CarLifeService.HU_DEVICE_INFO, CarLifeProtoCodec.encode(config.deviceInfo))) + challengeFrames()

    private fun challengeFrames(): List<CarLifeFrame> {
        if (state != CarLifeHandshakeState.WAITING_FOR_AUTHENTICATION || phoneInfo == null || challenge != null) {
            return emptyList()
        }
        val value = createChallenge().also { challenge = it }
        return listOf(command(CarLifeService.HU_PHONE_CHALLENGE,
            CarLifeProtoCodec.encodeAuthenticationText("2.0;$value")))
    }

    private fun contentFlag(features: CarLifeFeatureConfigList): Boolean? {
        val declarations = features.features.filter { it.key == CONTENT_ENCRYPTION }
        if (declarations.size > 1 || declarations.any { it.value !in 0..1 }) {
            throw CarLifeConnectionException(CarLifeFailureKind.CONTENT_ENCRYPTION_FAILED,
                "Invalid CarLife CONTENT_ENCRYPTION declaration")
        }
        return declarations.singleOrNull()?.value?.let { it == 1 }
    }

    private fun currentFeatureConfig(): CarLifeFeatureConfigList =
        config.featureConfigProvider?.invoke() ?: config.featureConfig

    private fun featureResponse(encrypted: Boolean): CarLifeFrame {
        val current = currentFeatureConfig()
        val features = current.features.filterNot { it.key == CONTENT_ENCRYPTION } +
            CarLifeFeatureConfig(CONTENT_ENCRYPTION, if (encrypted) 1 else 0)
        return command(CarLifeService.HU_FEATURE_CONFIG_RESPONSE,
            CarLifeProtoCodec.encode(current.copy(features = features)))
    }

    private fun acceptFeatureConfig(payload: ByteArray): CarLifeHandshakeOutput {
        if (state == CarLifeHandshakeState.NEW || state == CarLifeHandshakeState.WAITING_FOR_VERSION_MATCH) {
            return CarLifeHandshakeOutput.EMPTY
        }
        val requested = if (payload.isEmpty()) null else try {
            contentFlag(CarLifeProtoCodec.decodeFeatureConfigList(payload))
        } catch (error: CarLifeProtocolException) {
            throw CarLifeConnectionException(CarLifeFailureKind.CONTENT_ENCRYPTION_FAILED,
                "Malformed CarLife feature negotiation", error)
        }
        val selected = requested?.let { it && (contentFlag(currentFeatureConfig()) ?: true) }
        if (selected != null) {
            if (negotiatedEncryption != null && negotiatedEncryption != selected) {
                throw CarLifeConnectionException(CarLifeFailureKind.CONTENT_ENCRYPTION_FAILED,
                    "CarLife CONTENT_ENCRYPTION changed after negotiation")
            }
            negotiatedEncryption = selected
        }
        if (state == CarLifeHandshakeState.WAITING_FOR_FEATURE_CONFIG) {
            negotiatedEncryption = selected ?: false
            return afterNegotiation(listOf(featureResponse(negotiatedEncryption == true)))
        }
        return CarLifeHandshakeOutput(frames = listOf(featureResponse(negotiatedEncryption == true)))
    }

    private fun acceptCarDataSubscribeRequest(): CarLifeHandshakeOutput =
        CarLifeHandshakeOutput(
            frames = listOf(
                command(
                    CarLifeService.HU_CAR_DATA_SUBSCRIBE_RESPONSE,
                    CarLifeProtoCodec.encode(config.vehicleInfo),
                ),
            ),
        )

    private fun acceptCarDataSubscription(
        payload: ByteArray,
        enabled: Boolean,
    ): CarLifeHandshakeOutput {
        val gpsSupported = config.vehicleInfo.modules.any { module ->
            module.moduleId == CarLifeVehicleModule.GPS &&
                (module.supportFlag ?: 0) > 0
        }
        if (!gpsSupported) return CarLifeHandshakeOutput.EMPTY
        val requested = try {
            CarLifeProtoCodec.decodeVehicleInfo(payload)
        } catch (_: CarLifeProtocolException) {
            return CarLifeHandshakeOutput.EMPTY
        }
        if (requested.moduleId != CarLifeVehicleModule.GPS) {
            return CarLifeHandshakeOutput.EMPTY
        }
        return CarLifeHandshakeOutput(
            events = listOf(CarLifeHandshakeEvent.GpsReportingChanged(enabled)),
        )
    }

    private fun acceptPhoneProof(payload: ByteArray): CarLifeHandshakeOutput {
        if (challenge == null || phoneInfo == null) {
            throw CarLifeConnectionException(CarLifeFailureKind.AUTHENTICATION_FAILED, "Unexpected CarLife phone proof")
        }
        val proof = authenticationText(payload, CarLifeFailureKind.AUTHENTICATION_FAILED)
        val proofVerified = CarLifePhoneProof.matches(requireNotNull(phoneInfo), requireNotNull(challenge), proof)
        val result = command(CarLifeService.HU_VERIFIED_PHONE_RESULT,
            CarLifeProtoCodec.encodePhoneVerificationResult(proofVerified))
        if (!proofVerified) {
            state = CarLifeHandshakeState.FAILED
            return CarLifeHandshakeOutput(frames = listOf(result),
                events = listOf(CarLifeHandshakeEvent.AuthenticationFailed("CarLife phone proof verification failed")),
            )
        }
        if (state != CarLifeHandshakeState.WAITING_FOR_AUTHENTICATION) {
            // Some senders report eligibility before their proof response. The session has
            // already advanced; acknowledge the late proof without rewinding negotiation.
            return CarLifeHandshakeOutput(frames = listOf(result))
        }
        state = CarLifeHandshakeState.WAITING_FOR_PHONE_ELIGIBILITY
        return CarLifeHandshakeOutput(
            frames = listOf(result,
                command(CarLifeService.HU_DEVICE_INFO,
                    CarLifeProtoCodec.encodeAuthenticationReceiverInfo(config.deviceInfo)),
                command(CarLifeService.HU_RECEIVER_IDENTIFIER,
                    CarLifeProtoCodec.encodeAuthenticationText(config.receiverIdentifier))),
            events = listOf(CarLifeHandshakeEvent.Progress(50)),
        )
    }

    private fun acceptEligibility(payload: ByteArray): CarLifeHandshakeOutput {
        val legacyResult = state == CarLifeHandshakeState.WAITING_FOR_AUTHENTICATION
        if (!legacyResult && state != CarLifeHandshakeState.WAITING_FOR_PHONE_ELIGIBILITY) {
            // A duplicate or late eligibility after negotiation is harmless.
            return CarLifeHandshakeOutput.EMPTY
        }
        if (!CarLifeProtoCodec.decodePhoneEligibility(payload).eligible) {
            state = CarLifeHandshakeState.FAILED
            return CarLifeHandshakeOutput(frames = listOf(command(CarLifeService.HU_AUTHENTICATION_RESULT_ACK)),
                events = listOf(
                CarLifeHandshakeEvent.AuthenticationFailed("Phone rejected CarLife receiver eligibility")))
        }
        val ack = command(CarLifeService.HU_AUTHENTICATION_RESULT_ACK)
        if (legacyResult) {
            negotiatedEncryption = negotiatedEncryption ?: false
            return afterNegotiation(listOf(ack))
        }
        if (negotiatedEncryption == null && contentFlag(currentFeatureConfig()) != false) {
            state = CarLifeHandshakeState.WAITING_FOR_FEATURE_CONFIG
            return CarLifeHandshakeOutput(frames = listOf(ack))
        }
        negotiatedEncryption = negotiatedEncryption ?: false
        return afterNegotiation(listOf(ack, featureResponse(negotiatedEncryption == true)))
    }

    private fun afterNegotiation(frames: List<CarLifeFrame>): CarLifeHandshakeOutput {
        if (negotiatedEncryption == true) {
            state = CarLifeHandshakeState.WAITING_FOR_CONTENT_ENCRYPTION
            return CarLifeHandshakeOutput(frames = frames)
        }
        return startVideo(frames)
    }

    private fun startVideo(frames: List<CarLifeFrame>): CarLifeHandshakeOutput {
        state = CarLifeHandshakeState.WAITING_FOR_VIDEO_INITIALIZATION
        return CarLifeHandshakeOutput(
            frames = frames + command(CarLifeService.VIDEO_ENCODER_INIT, CarLifeProtoCodec.encode(config.videoEncoderInfo)),
            events = listOf(CarLifeHandshakeEvent.Progress(70), CarLifeHandshakeEvent.Established),
        )
    }

    private fun requestPublicKey(payload: ByteArray): CarLifeHandshakeOutput {
        if (payload.isNotEmpty()) throw CarLifeConnectionException(CarLifeFailureKind.CONTENT_ENCRYPTION_FAILED,
            "Nonempty CarLife content-encryption request")
        requireContentNegotiation()
        return CarLifeHandshakeOutput(frames = listOf(command(CarLifeService.HU_CONTENT_PUBLIC_KEY,
            CarLifeProtoCodec.encodeAuthenticationText(contentEncryption.publicKey()))))
    }

    private fun installContentKey(payload: ByteArray): CarLifeHandshakeOutput {
        requireContentNegotiation()
        contentEncryption.installWrappedKey(authenticationText(payload, CarLifeFailureKind.CONTENT_ENCRYPTION_FAILED))
        // Installing a key does not enable it. Empty exchange ACKs stay unencrypted.
        return CarLifeHandshakeOutput(frames = listOf(command(CarLifeService.HU_CONTENT_KEY_ACK)))
    }

    private fun acceptEncryptionReady(payload: ByteArray): CarLifeHandshakeOutput {
        requireContentNegotiation()
        if (payload.isNotEmpty()) throw CarLifeConnectionException(
            CarLifeFailureKind.CONTENT_ENCRYPTION_FAILED, "Nonempty CarLife encryption-ready message")
        if (!contentEncryption.keyInstalled) throw CarLifeConnectionException(
            CarLifeFailureKind.CONTENT_ENCRYPTION_FAILED, "CarLife encryption-ready arrived without a content key")
        contentEncryption.activate()
        return startVideo(listOf(command(CarLifeService.HU_CONTENT_ENCRYPTION_READY)))
    }

    private fun acceptVideoInitialization(payload: ByteArray): CarLifeHandshakeOutput {
        if (state != CarLifeHandshakeState.WAITING_FOR_VIDEO_INITIALIZATION) {
            return CarLifeHandshakeOutput.EMPTY
        }
        val videoInfo = CarLifeProtoCodec.decodeVideoEncoderInfo(payload)
        if (videoInfo.width <= 0 || videoInfo.height <= 0) {
            throw CarLifeProtocolException(
                "Phone returned invalid video dimensions " +
                    "${videoInfo.width}x${videoInfo.height}",
            )
        }
        state = CarLifeHandshakeState.WAITING_FOR_VIDEO
        return CarLifeHandshakeOutput(
            events = listOf(CarLifeHandshakeEvent.VideoInitialized(videoInfo)),
        )
    }

    private fun acceptVideo(): CarLifeHandshakeOutput {
        if (
            state != CarLifeHandshakeState.WAITING_FOR_VIDEO &&
            state != CarLifeHandshakeState.STREAMING
        ) {
            return CarLifeHandshakeOutput.EMPTY
        }
        if (firstVideoReported) return CarLifeHandshakeOutput.EMPTY
        firstVideoReported = true
        state = CarLifeHandshakeState.STREAMING
        return CarLifeHandshakeOutput(
            events = listOf(CarLifeHandshakeEvent.FirstVideoPacket),
        )
    }

    private fun requireContentNegotiation() {
        if (state != CarLifeHandshakeState.WAITING_FOR_CONTENT_ENCRYPTION) throw CarLifeConnectionException(
            CarLifeFailureKind.CONTENT_ENCRYPTION_FAILED, "Unexpected CarLife content negotiation message")
    }

    private fun authenticationText(payload: ByteArray, kind: CarLifeFailureKind): String = try {
        CarLifeProtoCodec.decodeAuthenticationText(payload)
    } catch (error: CarLifeProtocolException) {
        throw CarLifeConnectionException(kind, "Malformed CarLife authentication payload", error)
    }

    private fun command(serviceType: Int, payload: ByteArray = ByteArray(0)): CarLifeFrame =
        CarLifeFrame(
            channel = CarLifeChannel.COMMAND,
            serviceType = serviceType,
            payload = payload,
        )

    companion object {
        const val PROTOCOL_MAJOR_VERSION = 4
        const val PROTOCOL_MINOR_VERSION = 0
        private const val PROTOCOL_VERSION_MATCH = 1
        private const val CONTENT_ENCRYPTION = "CONTENT_ENCRYPTION"
    }
}

internal object CarLifeVehicleModule {
    const val GPS = 0
}

internal object CarLifeService {
    const val HU_PROTOCOL_VERSION = 0x00018001
    const val PROTOCOL_VERSION_MATCH_STATUS = 0x00010002
    const val HU_DEVICE_INFO = 0x00018003
    const val MOBILE_DEVICE_INFO = 0x00010004
    const val VIDEO_ENCODER_INIT = 0x00018007
    const val VIDEO_ENCODER_INIT_DONE = 0x00010008
    const val VIDEO_ENCODER_START = 0x00018009
    const val VIDEO_ENCODER_STOP = 0x0001800a
    const val CAR_GPS = 0x00018010
    const val MOBILE_GO_TO_DESKTOP = 0x00010021
    const val MIC_RECORD_WAKEUP_START = 0x00010022
    const val MIC_RECORD_END = 0x00010023
    const val MIC_RECORD_RECOGNITION_START = 0x00010024
    const val MODULE_STATUS = 0x00010026
    const val MEDIA_INFO = 0x00010035
    const val MEDIA_PROGRESS = 0x00010036
    const val HU_RECEIVER_IDENTIFIER = 0x00018027
    const val HU_STATISTICS = 0x00018027
    const val NAVI_NEXT_TURN_INFO = 0x00010030
    const val MOBILE_CAR_DATA_SUBSCRIBE_REQUEST = 0x00010031
    const val HU_CAR_DATA_SUBSCRIBE_RESPONSE = 0x00018032
    const val MOBILE_CAR_DATA_SUBSCRIBE_START = 0x00010033
    const val MOBILE_CAR_DATA_SUBSCRIBE_STOP = 0x00010034
    const val CARLIFE_DATA_SUBSCRIBE = 0x00018043
    const val CARLIFE_DATA_SUBSCRIBE_DONE = 0x00010044
    const val CARLIFE_DATA_SUBSCRIBE_START = 0x00018045
    const val CARLIFE_DATA_SUBSCRIBE_STOP = 0x00018046
    const val HU_PHONE_CHALLENGE = 0x00018048
    const val MOBILE_AUTHENTICATION_RESPONSE = 0x00010049
    const val HU_VERIFIED_PHONE_RESULT = 0x0001804a
    const val MOBILE_PHONE_ELIGIBILITY = 0x0001004b
    const val HU_AUTHENTICATION_RESULT_ACK = 0x0001804c
    const val MOBILE_FEATURE_CONFIG_REQUEST = 0x00010051
    const val HU_FEATURE_CONFIG_RESPONSE = 0x00018052
    const val MOBILE_START_CONTENT_ENCRYPTION = 0x0001006a
    const val HU_CONTENT_PUBLIC_KEY = 0x0001806b
    const val MOBILE_CONTENT_KEY = 0x0001006c
    const val HU_CONTENT_KEY_ACK = 0x0001806d
    const val MOBILE_CONTENT_ENCRYPTION_READY = 0x0001006e
    const val HU_CONTENT_ENCRYPTION_READY = 0x0001806f
    const val MIC_RECORD_PREPARE_START = 0x00010071
    const val MIC_RECORD_PREPARE_DONE = 0x00018072
    const val HU_THEME_CHANGE = 0x00018078
    const val VIDEO_DATA = 0x00020001
    const val VIDEO_HEARTBEAT = 0x00020002
    const val MEDIA_INIT = 0x00030001
    const val MEDIA_STOP = 0x00030002
    const val MEDIA_PAUSE = 0x00030003
    const val MEDIA_RESUME = 0x00030004
    const val MEDIA_DATA = 0x00030006
    const val TTS_INIT = 0x00040001
    const val TTS_STOP = 0x00040002
    const val TTS_DATA = 0x00040003
    const val VR_INIT = 0x00050002
    const val VR_DATA = 0x00050003
    const val VR_STOP = 0x00050004
    const val VR_MIC_DATA = 0x00058001
    const val TOUCH_ACTION = 0x00068001
    const val TOUCH_HARD_KEY = 0x00068008
}
