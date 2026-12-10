package com.geekplay.protocol.carlife

/** Independent phone-side wire peer for the legacy CarLife authentication result exchange. */
internal class CarLifeTestPhone(
    val reportsFeatures: Boolean = true,
    val sendsDeviceInfo: Boolean = true,
) {
    val info = CarLifeDeviceInfo(brand = "OPPO", model = "PHB110", sdk = "36")
    var videoRequested = false
        private set

    fun respond(wire: CarLifeFrame): List<CarLifeFrame> {
        val plain = when (wire.serviceType) {
            CarLifeService.HU_PROTOCOL_VERSION -> listOf(
                command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, byteArrayOf(8, 1)),
            ) + if (sendsDeviceInfo) {
                listOf(command(CarLifeService.MOBILE_DEVICE_INFO, CarLifeProtoCodec.encode(info)))
            } else {
                emptyList()
            }
            CarLifeService.HU_DEVICE_INFO -> buildList {
                if (reportsFeatures) {
                    add(
                        command(
                            CarLifeService.MOBILE_FEATURE_CONFIG_REQUEST,
                            CarLifeProtoCodec.encode(
                                CarLifeFeatureConfigList(
                                    listOf(CarLifeFeatureConfig("CONNECT_TYPE", 2)),
                                ),
                            ),
                        ),
                    )
                }
                add(
                    command(
                        CarLifeService.MOBILE_AUTHENTICATION_RESULT,
                        byteArrayOf(8, 1),
                    ),
                )
            }
            CarLifeService.VIDEO_ENCODER_INIT -> {
                videoRequested = true
                emptyList()
            }
            else -> emptyList()
        }
        return plain
    }

    companion object {
        fun command(serviceType: Int, payload: ByteArray = ByteArray(0)): CarLifeFrame =
            CarLifeFrame(
                channel = CarLifeChannel.COMMAND,
                serviceType = serviceType,
                payload = payload,
            )
    }
}
