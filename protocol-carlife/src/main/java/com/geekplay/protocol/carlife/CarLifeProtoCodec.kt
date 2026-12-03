package com.geekplay.protocol.carlife

import java.io.ByteArrayOutputStream

internal data class CarLifeProtocolVersion(
    val majorVersion: Int,
    val minorVersion: Int,
)

internal data class CarLifeProtocolVersionMatchStatus(
    val matchStatus: Int,
)

internal data class CarLifeStatisticsInfo(
    val cuid: String = "12345678",
    val versionName: String = "4.0.0",
    val versionCode: Int = 16,
    val channel: String = "20352101",
    val connectCount: Int = 0,
    val connectSuccessCount: Int = 0,
    val connectTimeMillis: Int = 0,
)

internal data class CarLifeDeviceInfo(
    val os: String? = null,
    val board: String? = null,
    val bootloader: String? = null,
    val brand: String? = null,
    val cpuAbi: String? = null,
    val cpuAbi2: String? = null,
    val device: String? = null,
    val display: String? = null,
    val fingerprint: String? = null,
    val hardware: String? = null,
    val host: String? = null,
    val cid: String? = null,
    val manufacturer: String? = null,
    val model: String? = null,
    val product: String? = null,
    val serial: String? = null,
    val codename: String? = null,
    val incremental: String? = null,
    val release: String? = null,
    val sdk: String? = null,
    val sdkInt: Int? = null,
    val token: String? = null,
    val bluetoothAddress: String? = null,
    val carlifeVersion: String? = null,
)

internal data class CarLifePhoneEligibility(
    val eligible: Boolean,
)

internal data class CarLifeVideoEncoderInfo(
    val width: Int,
    val height: Int,
    val frameRate: Int,
)

internal data class CarLifeFeatureConfig(
    val key: String,
    val value: Int,
)

internal data class CarLifeFeatureConfigList(
    val features: List<CarLifeFeatureConfig>,
    val huBtAudioSupport: Boolean? = null,
    val huBtName: String? = null,
    val huBtMac: String? = null,
)

internal data class CarLifeVehicleInfo(
    val moduleId: Int,
    val supportFlag: Int? = null,
    val frequency: Int? = null,
)

internal data class CarLifeVehicleInfoList(
    val modules: List<CarLifeVehicleInfo>,
)

internal data class CarLifeTouchAction(
    val action: Int,
    val x: Int,
    val y: Int,
)

internal data class CarLifeHardKey(
    val keyCode: Int,
)

internal data class CarLifeMediaInfo(
    val source: String,
    val song: String,
    val artist: String,
    val album: String,
    val artwork: ByteArray,
    val durationMillis: Int,
    val playlistCount: Int,
    val songId: String,
    val mode: Int,
)

internal data class CarLifeSubscriptionModule(
    val moduleId: Int,
    val supported: Boolean? = null,
    val frequency: Int? = null,
)

internal data class CarLifeSubscriptionList(
    val modules: List<CarLifeSubscriptionModule>,
)

internal data class CarLifeModuleStatus(
    val moduleId: Int,
    val statusId: Int,
)

internal data class CarLifeModuleStatusList(
    val statuses: List<CarLifeModuleStatus>,
)

internal data class CarLifeNavigationInfo(
    val action: Int,
    val nextTurn: Int,
    val roadName: String,
    val totalDistanceMeters: Int,
    val remainDistanceMeters: Int,
    val remainingTimeSeconds: Int,
)

internal data class CarLifeCarGps(
    val antennaState: Int,
    val signalQuality: Int,
    val latitude: Int,
    val longitude: Int,
    val height: Int,
    val speed: Int,
    val heading: Int,
    val year: Int,
    val month: Int,
    val day: Int,
    val hours: Int,
    val minutes: Int,
    val seconds: Int,
    val fix: Int,
    val hdop: Int,
    val pdop: Int,
    val vdop: Int,
    val satellitesUsed: Int,
    val satellitesVisible: Int,
    val horizontalPositionError: Int,
    val verticalPositionError: Int,
    val northSpeed: Int,
    val eastSpeed: Int,
    val verticalSpeed: Int,
    val timestampMillis: Long,
)

internal data class CarLifeThemeChange(
    val state: CarLifeThemeState,
)

internal object CarLifeProtoCodec {
    fun encode(message: CarLifeProtocolVersion): ByteArray =
        ProtoWriter()
            .int32(1, message.majorVersion)
            .int32(2, message.minorVersion)
            .toByteArray()

    fun decodeProtocolVersionMatchStatus(
        payload: ByteArray,
    ): CarLifeProtocolVersionMatchStatus {
        val fields = ProtoFields.parse(payload)
        return CarLifeProtocolVersionMatchStatus(fields.requiredInt32(1))
    }

    fun encode(message: CarLifeDeviceInfo): ByteArray =
        ProtoWriter()
            .optionalString(1, message.os)
            .optionalString(2, message.board)
            .optionalString(3, message.bootloader)
            .optionalString(4, message.brand)
            .optionalString(5, message.cpuAbi)
            .optionalString(6, message.cpuAbi2)
            .optionalString(7, message.device)
            .optionalString(8, message.display)
            .optionalString(9, message.fingerprint)
            .optionalString(10, message.hardware)
            .optionalString(11, message.host)
            .optionalString(12, message.cid)
            .optionalString(13, message.manufacturer)
            .optionalString(14, message.model)
            .optionalString(15, message.product)
            .optionalString(16, message.serial)
            .optionalString(17, message.codename)
            .optionalString(18, message.incremental)
            .optionalString(19, message.release)
            .optionalString(20, message.sdk)
            .apply { message.sdkInt?.let { int32(21, it) } }
            .optionalString(22, message.token)
            .optionalString(23, message.bluetoothAddress)
            .optionalString(24, message.carlifeVersion)
            .toByteArray()

    fun decodeDeviceInfo(payload: ByteArray): CarLifeDeviceInfo {
        val fields = ProtoFields.parse(payload)
        return CarLifeDeviceInfo(
            os = fields.optionalString(1),
            board = fields.optionalString(2),
            bootloader = fields.optionalString(3),
            brand = fields.optionalString(4),
            cpuAbi = fields.optionalString(5),
            cpuAbi2 = fields.optionalString(6),
            device = fields.optionalString(7),
            display = fields.optionalString(8),
            fingerprint = fields.optionalString(9),
            hardware = fields.optionalString(10),
            host = fields.optionalString(11),
            cid = fields.optionalString(12),
            manufacturer = fields.optionalString(13),
            model = fields.optionalString(14),
            product = fields.optionalString(15),
            serial = fields.optionalString(16),
            codename = fields.optionalString(17),
            incremental = fields.optionalString(18),
            release = fields.optionalString(19),
            sdk = fields.optionalString(20),
            sdkInt = fields.optionalInt32(21),
            token = fields.optionalString(22),
            bluetoothAddress = fields.optionalString(23),
            carlifeVersion = fields.optionalString(24),
        )
    }

    fun decodePhoneEligibility(payload: ByteArray): CarLifePhoneEligibility {
        val fields = ProtoFields.parse(payload)
        return CarLifePhoneEligibility(fields.requiredInt32(1) != 0)
    }

    fun encodePhoneVerificationResult(verified: Boolean): ByteArray =
        ProtoWriter().int32(1, if (verified) 1 else 0).toByteArray()

    fun encode(message: CarLifeStatisticsInfo): ByteArray = ProtoWriter()
        .string(1, message.cuid)
        .string(2, message.versionName)
        .int32(3, message.versionCode)
        .string(4, message.channel)
        .int32(5, message.connectCount)
        .int32(6, message.connectSuccessCount)
        .int32(7, message.connectTimeMillis)
        .toByteArray()

    fun encodeAuthenticationText(value: String): ByteArray = ProtoWriter().string(1, value).toByteArray()

    fun decodeAuthenticationText(payload: ByteArray): String = ProtoFields.parse(payload).requiredString(1)

    /** The newer HU authentication record has a different layout from ordinary device information. */
    fun encodeAuthenticationReceiverInfo(info: CarLifeDeviceInfo): ByteArray = ProtoWriter()
        .string(1, info.os ?: "Android")
        .string(2, info.manufacturer ?: info.brand.orEmpty())
        .string(3, info.model.orEmpty())
        .string(4, info.sdk.orEmpty())
        .string(5, "CarLife")
        .toByteArray()

    fun encode(message: CarLifeVideoEncoderInfo): ByteArray =
        ProtoWriter()
            .int32(1, message.width)
            .int32(2, message.height)
            .int32(3, message.frameRate)
            .toByteArray()

    fun decodeVideoEncoderInfo(payload: ByteArray): CarLifeVideoEncoderInfo {
        val fields = ProtoFields.parse(payload)
        return CarLifeVideoEncoderInfo(
            width = fields.requiredInt32(1),
            height = fields.requiredInt32(2),
            frameRate = fields.requiredInt32(3),
        )
    }

    fun encode(message: CarLifeFeatureConfigList): ByteArray =
        ProtoWriter()
            .int32(1, message.features.size)
            .apply {
                message.features.forEach { feature ->
                    bytes(2, encodeFeatureConfig(feature))
                }
                message.huBtAudioSupport?.let { int32(3, if (it) 1 else 0) }
                message.huBtName?.let { string(4, it) }
                message.huBtMac?.let { string(5, it) }
            }
            .toByteArray()

    fun decodeFeatureConfigList(payload: ByteArray): CarLifeFeatureConfigList {
        val fields = ProtoFields.parse(payload)
        val expectedCount = fields.requiredInt32(1)
        val features = fields.repeatedBytes(2).map { encoded ->
            val featureFields = ProtoFields.parse(encoded)
            CarLifeFeatureConfig(
                key = featureFields.requiredString(1),
                value = featureFields.requiredInt32(2),
            )
        }
        if (expectedCount != features.size) {
            throw CarLifeProtocolException(
                "Feature count $expectedCount does not match ${features.size} entries",
            )
        }
        return CarLifeFeatureConfigList(
            features = features,
            huBtAudioSupport = fields.optionalInt32(3)?.let { it != 0 },
            huBtName = fields.optionalString(4),
            huBtMac = fields.optionalString(5),
        )
    }

    fun encode(message: CarLifeVehicleInfoList): ByteArray =
        ProtoWriter()
            .int32(1, message.modules.size)
            .apply {
                message.modules.forEach { module ->
                    bytes(2, encodeVehicleInfo(module))
                }
            }
            .toByteArray()

    fun decodeVehicleInfo(payload: ByteArray): CarLifeVehicleInfo {
        val fields = ProtoFields.parse(payload)
        return CarLifeVehicleInfo(
            moduleId = fields.requiredInt32(1),
            supportFlag = fields.optionalInt32(2),
            frequency = fields.optionalInt32(3),
        )
    }

    fun decodeVehicleInfoList(payload: ByteArray): CarLifeVehicleInfoList {
        val fields = ProtoFields.parse(payload)
        val expectedCount = fields.requiredInt32(1)
        val modules = fields.repeatedBytes(2).map(::decodeVehicleInfo)
        if (expectedCount != modules.size) {
            throw CarLifeProtocolException(
                "Vehicle info count $expectedCount does not match ${modules.size} entries",
            )
        }
        return CarLifeVehicleInfoList(modules)
    }

    fun decodeAudioConfig(payload: ByteArray): CarLifeAudioConfig {
        val fields = ProtoFields.parse(payload)
        return CarLifeAudioConfig(
            sampleRate = fields.requiredInt32(1),
            channelConfig = fields.requiredInt32(2),
            sampleFormat = fields.requiredInt32(3),
        )
    }

    fun encode(message: CarLifeTouchAction): ByteArray =
        ProtoWriter()
            .int32(1, message.action)
            .int32(2, message.x)
            .int32(3, message.y)
            .toByteArray()

    fun encode(message: CarLifeHardKey): ByteArray =
        ProtoWriter()
            .int32(1, message.keyCode)
            .toByteArray()

    fun encode(message: CarLifeCarGps): ByteArray =
        ProtoWriter()
            .int32(1, message.antennaState)
            .int32(2, message.signalQuality)
            .signedInt32(3, message.latitude)
            .signedInt32(4, message.longitude)
            .signedInt32(5, message.height)
            .int32(6, message.speed)
            .int32(7, message.heading)
            .int32(8, message.year)
            .int32(9, message.month)
            .int32(10, message.day)
            .int32(11, message.hours)
            .int32(12, message.minutes)
            .int32(13, message.seconds)
            .int32(14, message.fix)
            .int32(15, message.hdop)
            .int32(16, message.pdop)
            .int32(17, message.vdop)
            .int32(18, message.satellitesUsed)
            .int32(19, message.satellitesVisible)
            .int32(20, message.horizontalPositionError)
            .int32(21, message.verticalPositionError)
            .signedInt32(22, message.northSpeed)
            .signedInt32(23, message.eastSpeed)
            .signedInt32(24, message.verticalSpeed)
            .uint64(25, message.timestampMillis)
            .toByteArray()

    fun encode(message: CarLifeThemeChange): ByteArray =
        ProtoWriter()
            .int32(1, message.state.protocolValue)
            .toByteArray()

    fun encode(message: CarLifeSubscriptionList): ByteArray =
        ProtoWriter()
            .int32(1, message.modules.size)
            .apply {
                message.modules.forEach { module ->
                    bytes(2, encodeSubscriptionModule(module))
                }
            }
            .toByteArray()

    fun decodeSubscriptionList(payload: ByteArray): CarLifeSubscriptionList {
        val fields = ProtoFields.parse(payload)
        val expectedCount = fields.requiredInt32(1)
        val modules = fields.repeatedBytes(2).map { encoded ->
            val moduleFields = ProtoFields.parse(encoded)
            CarLifeSubscriptionModule(
                moduleId = moduleFields.requiredInt32(1),
                supported = moduleFields.optionalInt32(2)?.let { it != 0 },
                frequency = moduleFields.optionalInt32(3),
            )
        }
        if (expectedCount != modules.size) {
            throw CarLifeProtocolException(
                "Subscription count $expectedCount does not match ${modules.size} modules",
            )
        }
        return CarLifeSubscriptionList(modules)
    }

    fun decodeMediaInfo(payload: ByteArray): CarLifeMediaInfo {
        val fields = ProtoFields.parse(payload)
        return CarLifeMediaInfo(
            source = fields.requiredString(1),
            song = fields.requiredString(2),
            artist = fields.requiredString(3),
            album = fields.requiredString(4),
            artwork = fields.repeatedBytes(5).lastOrNull()
                ?: throw CarLifeProtocolException("Missing CarLife media artwork field"),
            durationMillis = fields.requiredInt32(6),
            playlistCount = fields.requiredInt32(7),
            songId = fields.requiredString(8),
            mode = fields.requiredInt32(9),
        )
    }

    fun decodeMediaProgress(payload: ByteArray): Int = ProtoFields.parse(payload).requiredInt32(1)

    fun decodeModuleStatusList(payload: ByteArray): CarLifeModuleStatusList {
        val fields = ProtoFields.parse(payload)
        val expectedCount = fields.requiredInt32(1)
        val statuses = fields.repeatedBytes(2).map { encoded ->
            val statusFields = ProtoFields.parse(encoded)
            CarLifeModuleStatus(
                moduleId = statusFields.requiredInt32(1),
                statusId = statusFields.requiredInt32(2),
            )
        }
        if (expectedCount != statuses.size) {
            throw CarLifeProtocolException(
                "Module status count $expectedCount does not match ${statuses.size} entries",
            )
        }
        return CarLifeModuleStatusList(statuses)
    }

    fun decodeNavigationInfo(payload: ByteArray): CarLifeNavigationInfo {
        val fields = ProtoFields.parse(payload)
        return CarLifeNavigationInfo(
            action = fields.requiredInt32(1),
            nextTurn = fields.requiredInt32(2),
            roadName = fields.requiredString(3),
            totalDistanceMeters = fields.requiredInt32(4),
            remainDistanceMeters = fields.requiredInt32(5),
            remainingTimeSeconds = fields.optionalInt32IfVarint(6) ?: 0,
        )
    }

    private fun encodeSubscriptionModule(module: CarLifeSubscriptionModule): ByteArray =
        ProtoWriter()
            .int32(1, module.moduleId)
            .apply {
                module.supported?.let { int32(2, if (it) 1 else 0) }
                module.frequency?.let { int32(3, it) }
            }
            .toByteArray()

    private fun encodeFeatureConfig(feature: CarLifeFeatureConfig): ByteArray =
        ProtoWriter()
            .string(1, feature.key)
            .int32(2, feature.value)
            .toByteArray()

    private fun encodeVehicleInfo(module: CarLifeVehicleInfo): ByteArray =
        ProtoWriter()
            .int32(1, module.moduleId)
            .apply {
                module.supportFlag?.let { int32(2, it) }
                module.frequency?.let { int32(3, it) }
            }
            .toByteArray()

    private class ProtoWriter {
        private val output = ByteArrayOutputStream()

        fun int32(fieldNumber: Int, value: Int): ProtoWriter {
            require(value >= 0) { "Negative protobuf int32 values are not supported" }
            tag(fieldNumber, WIRE_VARINT)
            varint(value.toLong())
            return this
        }

        fun signedInt32(fieldNumber: Int, value: Int): ProtoWriter {
            tag(fieldNumber, WIRE_VARINT)
            varint(value.toLong())
            return this
        }

        fun uint64(fieldNumber: Int, value: Long): ProtoWriter {
            require(value >= 0) { "Negative protobuf uint64 values are not supported" }
            tag(fieldNumber, WIRE_VARINT)
            varint(value)
            return this
        }

        fun string(fieldNumber: Int, value: String): ProtoWriter {
            val bytes = value.toByteArray(Charsets.UTF_8)
            tag(fieldNumber, WIRE_LENGTH_DELIMITED)
            varint(bytes.size.toLong())
            output.write(bytes)
            return this
        }

        fun optionalString(fieldNumber: Int, value: String?): ProtoWriter {
            if (value != null) string(fieldNumber, value)
            return this
        }

        fun bytes(fieldNumber: Int, value: ByteArray): ProtoWriter {
            tag(fieldNumber, WIRE_LENGTH_DELIMITED)
            varint(value.size.toLong())
            output.write(value)
            return this
        }

        fun toByteArray(): ByteArray = output.toByteArray()

        private fun tag(fieldNumber: Int, wireType: Int) {
            require(fieldNumber > 0) { "Protobuf field numbers must be positive" }
            varint(((fieldNumber shl 3) or wireType).toLong())
        }

        private fun varint(value: Long) {
            var remaining = value
            while (remaining and -0x80L != 0L) {
                output.write(((remaining and 0x7f) or 0x80).toInt())
                remaining = remaining ushr 7
            }
            output.write(remaining.toInt())
        }
    }

    private class ProtoFields private constructor(
        private val values: Map<Int, List<ProtoValue>>,
    ) {
        fun requiredInt32(fieldNumber: Int): Int =
            optionalInt32(fieldNumber)
                ?: throw CarLifeProtocolException(
                    "Missing required protobuf varint field $fieldNumber",
                )

        fun requiredString(fieldNumber: Int): String =
            optionalString(fieldNumber)
                ?: throw CarLifeProtocolException(
                    "Missing required protobuf string field $fieldNumber",
                )

        fun optionalInt32(fieldNumber: Int): Int? {
            val value = values[fieldNumber]?.lastOrNull() ?: return null
            val number = (value as? ProtoValue.Varint)?.value
                ?: throw CarLifeProtocolException(
                    "Protobuf field $fieldNumber has the wrong wire type",
                )
            if (number !in 0..Int.MAX_VALUE.toLong()) {
                throw CarLifeProtocolException(
                    "Protobuf field $fieldNumber is outside the supported int32 range",
                )
            }
            return number.toInt()
        }

        fun optionalInt32IfVarint(fieldNumber: Int): Int? {
            val number = (values[fieldNumber]?.lastOrNull() as? ProtoValue.Varint)?.value
                ?: return null
            if (number !in 0..Int.MAX_VALUE.toLong()) {
                throw CarLifeProtocolException(
                    "Protobuf field $fieldNumber is outside the supported int32 range",
                )
            }
            return number.toInt()
        }

        fun optionalString(fieldNumber: Int): String? {
            val value = values[fieldNumber]?.lastOrNull() ?: return null
            val bytes = (value as? ProtoValue.Bytes)?.value
                ?: throw CarLifeProtocolException(
                    "Protobuf field $fieldNumber has the wrong wire type",
                )
            return bytes.toString(Charsets.UTF_8)
        }

        fun repeatedBytes(fieldNumber: Int): List<ByteArray> =
            values[fieldNumber].orEmpty().map { value ->
                (value as? ProtoValue.Bytes)?.value
                    ?: throw CarLifeProtocolException(
                        "Protobuf field $fieldNumber has the wrong wire type",
                    )
            }

        companion object {
            fun parse(payload: ByteArray): ProtoFields {
                val values = linkedMapOf<Int, MutableList<ProtoValue>>()
                var offset = 0
                while (offset < payload.size) {
                    val tag = readVarint(payload, offset)
                    offset = tag.nextOffset
                    val fieldNumber = (tag.value ushr 3).toInt()
                    val wireType = (tag.value and 0x07).toInt()
                    if (fieldNumber <= 0) {
                        throw CarLifeProtocolException("Invalid protobuf field number")
                    }
                    val value = when (wireType) {
                        WIRE_VARINT -> {
                            val decoded = readVarint(payload, offset)
                            offset = decoded.nextOffset
                            ProtoValue.Varint(decoded.value)
                        }
                        WIRE_FIXED_64 -> {
                            requireRemaining(payload, offset, 8)
                            offset += 8
                            ProtoValue.Ignored
                        }
                        WIRE_LENGTH_DELIMITED -> {
                            val length = readVarint(payload, offset)
                            offset = length.nextOffset
                            if (length.value !in 0..Int.MAX_VALUE.toLong()) {
                                throw CarLifeProtocolException(
                                    "Invalid protobuf length ${length.value}",
                                )
                            }
                            val byteCount = length.value.toInt()
                            requireRemaining(payload, offset, byteCount)
                            val bytes = payload.copyOfRange(offset, offset + byteCount)
                            offset += byteCount
                            ProtoValue.Bytes(bytes)
                        }
                        WIRE_FIXED_32 -> {
                            requireRemaining(payload, offset, 4)
                            offset += 4
                            ProtoValue.Ignored
                        }
                        else -> throw CarLifeProtocolException(
                            "Unsupported protobuf wire type $wireType",
                        )
                    }
                    values.getOrPut(fieldNumber, ::mutableListOf).add(value)
                }
                return ProtoFields(values)
            }

            private fun readVarint(payload: ByteArray, startOffset: Int): VarintResult {
                var value = 0L
                var offset = startOffset
                var shift = 0
                while (offset < payload.size && shift < 64) {
                    val next = payload[offset++].toInt() and 0xff
                    value = value or ((next and 0x7f).toLong() shl shift)
                    if (next and 0x80 == 0) return VarintResult(value, offset)
                    shift += 7
                }
                throw CarLifeProtocolException("Malformed protobuf varint")
            }

            private fun requireRemaining(payload: ByteArray, offset: Int, byteCount: Int) {
                if (byteCount < 0 || offset > payload.size - byteCount) {
                    throw CarLifeProtocolException("Truncated protobuf field")
                }
            }
        }
    }

    private sealed interface ProtoValue {
        data class Varint(val value: Long) : ProtoValue
        data class Bytes(val value: ByteArray) : ProtoValue
        data object Ignored : ProtoValue
    }

    private data class VarintResult(
        val value: Long,
        val nextOffset: Int,
    )

    private const val WIRE_VARINT = 0
    private const val WIRE_FIXED_64 = 1
    private const val WIRE_LENGTH_DELIMITED = 2
    private const val WIRE_FIXED_32 = 5
}
