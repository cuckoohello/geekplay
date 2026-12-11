package com.geekplay.protocol.carlife

internal data class CarLifeHandshakeConfig(
    val deviceInfo: CarLifeDeviceInfo,
    val videoEncoderInfo: CarLifeVideoEncoderInfo,
    val featureConfig: CarLifeFeatureConfigList,
    val vehicleInfo: CarLifeVehicleInfoList,
    val featureConfigProvider: (() -> CarLifeFeatureConfigList)? = null,
    val statistics: CarLifeStatisticsInfo = CarLifeStatisticsInfo(),
)

internal data class CarLifeHandshakeExpectation(
    val state: CarLifeHandshakeState,
    val expectedServices: List<Int>,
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
) : java.io.Closeable {
    val videoEncoderInfo: CarLifeVideoEncoderInfo
        get() = config.videoEncoderInfo

    @Volatile
    var state: CarLifeHandshakeState = CarLifeHandshakeState.NEW
        private set

    private var phoneInfo: CarLifeDeviceInfo? = null
    private var deviceInfoSent = false
    private var firstVideoReported = false

    val established: Boolean get() = when (state) {
        CarLifeHandshakeState.WAITING_FOR_VIDEO_INITIALIZATION,
        CarLifeHandshakeState.WAITING_FOR_VIDEO,
        CarLifeHandshakeState.STREAMING -> true
        else -> false
    }

    fun expectation(): CarLifeHandshakeExpectation = when (state) {
        CarLifeHandshakeState.WAITING_FOR_VERSION_MATCH ->
            CarLifeHandshakeExpectation(state, listOf(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS))
        CarLifeHandshakeState.WAITING_FOR_AUTHENTICATION ->
            CarLifeHandshakeExpectation(state, listOf(CarLifeService.MOBILE_AUTHENTICATION_RESULT))
        CarLifeHandshakeState.WAITING_FOR_VIDEO_INITIALIZATION ->
            CarLifeHandshakeExpectation(state, listOf(CarLifeService.VIDEO_ENCODER_INIT_DONE))
        CarLifeHandshakeState.WAITING_FOR_VIDEO ->
            CarLifeHandshakeExpectation(state, listOf(CarLifeService.VIDEO_DATA))
        CarLifeHandshakeState.NEW,
        CarLifeHandshakeState.STREAMING,
        CarLifeHandshakeState.FAILED -> CarLifeHandshakeExpectation(state, emptyList())
    }

    fun phoneSummary(): String? = phoneInfo?.let { info ->
        "brand=${info.brand.orEmpty()} model=${info.model.orEmpty()} " +
            "sdk=${info.sdk.orEmpty()} carlife=${info.carlifeVersion.orEmpty()}"
    }

    override fun close() {
        state = CarLifeHandshakeState.FAILED
        phoneInfo = null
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
            CarLifeService.MOBILE_FEATURE_CONFIG_REQUEST -> acceptFeatureConfig()
            CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_REQUEST ->
                acceptCarDataSubscribeRequest()
            CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_START ->
                acceptCarDataSubscription(frame.payload, enabled = true)
            CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_STOP ->
                acceptCarDataSubscription(frame.payload, enabled = false)
            CarLifeService.MOBILE_AUTHENTICATION_RESULT ->
                acceptAuthentication(frame.payload)
            CarLifeService.MOBILE_SCREEN_ON,
            CarLifeService.MOBILE_FOREGROUND -> CarLifeHandshakeOutput.EMPTY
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
        val deviceInfo = if (phoneInfo != null && !deviceInfoSent) {
            deviceInfoSent = true
            listOf(
                command(
                    CarLifeService.HU_DEVICE_INFO,
                    CarLifeProtoCodec.encode(config.deviceInfo),
                ),
            )
        } else {
            emptyList()
        }
        return CarLifeHandshakeOutput(
            frames = listOf(
                command(
                    CarLifeService.HU_STATISTICS,
                    CarLifeProtoCodec.encode(config.statistics),
                ),
            ) + deviceInfo,
            events = listOf(CarLifeHandshakeEvent.Progress(30)),
        )
    }

    private fun acceptDeviceInfo(payload: ByteArray): CarLifeHandshakeOutput {
        if (state == CarLifeHandshakeState.FAILED ||
            state == CarLifeHandshakeState.NEW ||
            deviceInfoSent ||
            phoneInfo != null
        ) {
            return CarLifeHandshakeOutput.EMPTY
        }
        phoneInfo = try {
            CarLifeProtoCodec.decodeDeviceInfo(payload)
        } catch (error: CarLifeProtocolException) {
            throw CarLifeConnectionException(
                CarLifeFailureKind.AUTHENTICATION_FAILED,
                "Malformed CarLife device information",
                error,
            )
        }
        if (state == CarLifeHandshakeState.WAITING_FOR_VERSION_MATCH) {
            return CarLifeHandshakeOutput.EMPTY
        }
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

    private fun acceptFeatureConfig(): CarLifeHandshakeOutput =
        CarLifeHandshakeOutput(
            frames = listOf(
                command(
                    CarLifeService.HU_FEATURE_CONFIG_RESPONSE,
                    CarLifeProtoCodec.encode(currentFeatureConfig()),
                ),
            ),
        )

    private fun currentFeatureConfig(): CarLifeFeatureConfigList =
        config.featureConfigProvider?.invoke() ?: config.featureConfig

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
        val result = try {
            CarLifeProtoCodec.decodeAuthenticationResult(payload)
        } catch (error: CarLifeProtocolException) {
            throw CarLifeConnectionException(
                CarLifeFailureKind.AUTHENTICATION_FAILED,
                "Malformed CarLife authentication result",
                error,
            )
        }
        val acknowledgement = command(CarLifeService.HU_AUTHENTICATION_RESULT_ACK)
        if (!result.authenticated) {
            state = CarLifeHandshakeState.FAILED
            return CarLifeHandshakeOutput(
                frames = listOf(acknowledgement),
                events = listOf(
                    CarLifeHandshakeEvent.AuthenticationFailed(
                        "Phone rejected CarLife authentication",
                    ),
                ),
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
        val videoInfo = try {
            CarLifeProtoCodec.decodeVideoEncoderInfo(payload)
        } catch (error: CarLifeProtocolException) {
            throw CarLifeConnectionException(
                CarLifeFailureKind.MEDIA_START_FAILED,
                "Malformed CarLife video initialization",
                error,
            )
        }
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
    const val MOBILE_SCREEN_ON = 0x00010018
    const val MOBILE_FOREGROUND = 0x0001001b
    const val MOBILE_GO_TO_DESKTOP = 0x00010021
    const val MIC_RECORD_WAKEUP_START = 0x00010022
    const val MIC_RECORD_END = 0x00010023
    const val MIC_RECORD_RECOGNITION_START = 0x00010024
    const val MODULE_STATUS = 0x00010026
    const val MEDIA_INFO = 0x00010035
    const val MEDIA_PROGRESS = 0x00010036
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

    fun nameOf(serviceType: Int): String = when (serviceType) {
        HU_PROTOCOL_VERSION -> "HU_PROTOCOL_VERSION"
        PROTOCOL_VERSION_MATCH_STATUS -> "PROTOCOL_VERSION_MATCH_STATUS"
        HU_DEVICE_INFO -> "HU_DEVICE_INFO"
        MOBILE_DEVICE_INFO -> "MOBILE_DEVICE_INFO"
        HU_STATISTICS -> "HU_STATISTICS"
        MOBILE_AUTHENTICATION_RESULT -> "MOBILE_AUTHENTICATION_RESULT"
        HU_AUTHENTICATION_RESULT_ACK -> "HU_AUTHENTICATION_RESULT_ACK"
        MOBILE_FEATURE_CONFIG_REQUEST -> "MOBILE_FEATURE_CONFIG_REQUEST"
        HU_FEATURE_CONFIG_RESPONSE -> "HU_FEATURE_CONFIG_RESPONSE"
        VIDEO_ENCODER_INIT -> "VIDEO_ENCODER_INIT"
        VIDEO_ENCODER_INIT_DONE -> "VIDEO_ENCODER_INIT_DONE"
        VIDEO_DATA -> "VIDEO_DATA"
        VIDEO_HEARTBEAT -> "VIDEO_HEARTBEAT"
        MEDIA_INIT -> "MEDIA_INIT"
        MEDIA_STOP -> "MEDIA_STOP"
        MEDIA_PAUSE -> "MEDIA_PAUSE"
        MEDIA_RESUME -> "MEDIA_RESUME"
        MEDIA_DATA -> "MEDIA_DATA"
        TTS_INIT -> "TTS_INIT"
        TTS_STOP -> "TTS_STOP"
        TTS_DATA -> "TTS_DATA"
        VR_INIT -> "VR_INIT"
        VR_DATA -> "VR_DATA"
        VR_STOP -> "VR_STOP"
        VR_MIC_DATA -> "VR_MIC_DATA"
        TOUCH_ACTION -> "TOUCH_ACTION"
        TOUCH_HARD_KEY -> "TOUCH_HARD_KEY"
        CAR_GPS -> "CAR_GPS"
        NAVI_NEXT_TURN_INFO -> "NAVI_NEXT_TURN_INFO"
        MOBILE_CAR_DATA_SUBSCRIBE_REQUEST -> "MOBILE_CAR_DATA_SUBSCRIBE_REQUEST"
        HU_CAR_DATA_SUBSCRIBE_RESPONSE -> "HU_CAR_DATA_SUBSCRIBE_RESPONSE"
        MOBILE_CAR_DATA_SUBSCRIBE_START -> "MOBILE_CAR_DATA_SUBSCRIBE_START"
        MOBILE_CAR_DATA_SUBSCRIBE_STOP -> "MOBILE_CAR_DATA_SUBSCRIBE_STOP"
        CARLIFE_DATA_SUBSCRIBE -> "CARLIFE_DATA_SUBSCRIBE"
        CARLIFE_DATA_SUBSCRIBE_DONE -> "CARLIFE_DATA_SUBSCRIBE_DONE"
        CARLIFE_DATA_SUBSCRIBE_START -> "CARLIFE_DATA_SUBSCRIBE_START"
        CARLIFE_DATA_SUBSCRIBE_STOP -> "CARLIFE_DATA_SUBSCRIBE_STOP"
        MOBILE_SCREEN_ON -> "MOBILE_SCREEN_ON"
        MOBILE_FOREGROUND -> "MOBILE_FOREGROUND"
        MOBILE_GO_TO_DESKTOP -> "MOBILE_GO_TO_DESKTOP"
        MODULE_STATUS -> "MODULE_STATUS"
        MEDIA_INFO -> "MEDIA_INFO"
        MEDIA_PROGRESS -> "MEDIA_PROGRESS"
        MIC_RECORD_WAKEUP_START -> "MIC_RECORD_WAKEUP_START"
        MIC_RECORD_END -> "MIC_RECORD_END"
        MIC_RECORD_RECOGNITION_START -> "MIC_RECORD_RECOGNITION_START"
        MIC_RECORD_PREPARE_START -> "MIC_RECORD_PREPARE_START"
        MIC_RECORD_PREPARE_DONE -> "MIC_RECORD_PREPARE_DONE"
        VIDEO_ENCODER_START -> "VIDEO_ENCODER_START"
        VIDEO_ENCODER_STOP -> "VIDEO_ENCODER_STOP"
        HU_THEME_CHANGE -> "HU_THEME_CHANGE"
        else -> "UNKNOWN_0x${serviceType.toString(16)}"
    }
}
