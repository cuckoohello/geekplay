package com.geekplay.protocol.carlife

internal data class CarLifeHandshakeConfig(
    val statistics: CarLifeStatisticsInfo,
    val deviceInfo: CarLifeDeviceInfo,
    val videoEncoderInfo: CarLifeVideoEncoderInfo,
    val featureConfig: CarLifeFeatureConfigList,
    val vehicleInfo: CarLifeVehicleInfoList,
    val featureConfigProvider: () -> CarLifeFeatureConfigList = { featureConfig },
)

internal enum class CarLifeHandshakeState {
    NEW,
    WAITING_FOR_VERSION_MATCH,
    WAITING_FOR_AUTHENTICATION,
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
    data class GpsReportingChanged(val enabled: Boolean) : CarLifeHandshakeEvent
    data object VersionUnsupported : CarLifeHandshakeEvent
    data object AuthenticationFailed : CarLifeHandshakeEvent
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
) {
    val videoEncoderInfo: CarLifeVideoEncoderInfo
        get() = config.videoEncoderInfo

    @Volatile
    var state: CarLifeHandshakeState = CarLifeHandshakeState.NEW
        private set

    private var deviceInfoSent = false
    private var firstVideoReported = false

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
            CarLifeService.MOBILE_FEATURE_CONFIG_REQUEST -> acceptFeatureConfigRequest()
            CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_REQUEST ->
                acceptCarDataSubscribeRequest()
            CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_START ->
                acceptCarDataSubscription(frame.payload, enabled = true)
            CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_STOP ->
                acceptCarDataSubscription(frame.payload, enabled = false)
            CarLifeService.MOBILE_AUTHENTICATION_RESULT ->
                acceptAuthentication(frame.payload)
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
            frames = listOf(
                command(
                    CarLifeService.HU_STATISTICS,
                    CarLifeProtoCodec.encode(config.statistics),
                ),
            ),
            events = listOf(CarLifeHandshakeEvent.Progress(30)),
        )
    }

    private fun acceptDeviceInfo(payload: ByteArray): CarLifeHandshakeOutput {
        if (!canExchangeDeviceInfo() || deviceInfoSent) {
            return CarLifeHandshakeOutput.EMPTY
        }
        CarLifeProtoCodec.decodeDeviceInfo(payload)
        deviceInfoSent = true
        return CarLifeHandshakeOutput(
            frames = listOf(
                command(
                    CarLifeService.HU_DEVICE_INFO,
                    CarLifeProtoCodec.encode(config.deviceInfo),
                ),
            ),
        )
    }

    private fun acceptFeatureConfigRequest(): CarLifeHandshakeOutput =
        CarLifeHandshakeOutput(
            frames = listOf(
                command(
                    CarLifeService.HU_FEATURE_CONFIG_RESPONSE,
                    CarLifeProtoCodec.encode(config.featureConfigProvider()),
                ),
            ),
        )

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

    private fun acceptAuthentication(payload: ByteArray): CarLifeHandshakeOutput {
        if (state != CarLifeHandshakeState.WAITING_FOR_AUTHENTICATION) {
            return CarLifeHandshakeOutput.EMPTY
        }
        val result = CarLifeProtoCodec.decodeAuthenticationResult(payload)
        val acknowledgement = command(CarLifeService.HU_AUTHENTICATION_RESULT_ACK)
        if (!result.authenticated) {
            state = CarLifeHandshakeState.FAILED
            return CarLifeHandshakeOutput(
                frames = listOf(acknowledgement),
                events = listOf(CarLifeHandshakeEvent.AuthenticationFailed),
            )
        }
        state = CarLifeHandshakeState.WAITING_FOR_VIDEO_INITIALIZATION
        return CarLifeHandshakeOutput(
            frames = listOf(
                acknowledgement,
                command(
                    CarLifeService.VIDEO_ENCODER_INIT,
                    CarLifeProtoCodec.encode(config.videoEncoderInfo),
                ),
            ),
            events = listOf(
                CarLifeHandshakeEvent.Progress(70),
                CarLifeHandshakeEvent.Established,
            ),
        )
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

    private fun canExchangeDeviceInfo(): Boolean =
        state != CarLifeHandshakeState.NEW &&
            state != CarLifeHandshakeState.WAITING_FOR_VERSION_MATCH &&
            state != CarLifeHandshakeState.FAILED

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
    const val MIC_RECORD_WAKEUP_START = 0x00010022
    const val MIC_RECORD_END = 0x00010023
    const val MIC_RECORD_RECOGNITION_START = 0x00010024
    const val MODULE_STATUS = 0x00010026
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
    const val MOBILE_AUTHENTICATION_RESULT = 0x0001004b
    const val HU_AUTHENTICATION_RESULT_ACK = 0x0001804c
    const val MOBILE_FEATURE_CONFIG_REQUEST = 0x00010051
    const val HU_FEATURE_CONFIG_RESPONSE = 0x00018052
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
