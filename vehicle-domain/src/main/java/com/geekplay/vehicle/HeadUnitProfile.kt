package com.geekplay.vehicle

@JvmInline
value class HeadUnitProfileId(val value: String) {
    init {
        require(value.isNotBlank() && value == value.trim()) {
            "Head-unit profile ID must be a non-blank trimmed value"
        }
    }
}

@JvmInline
value class HeadUnitManufacturerId(val value: String) {
    init {
        require(value.isNotBlank() && value == value.trim()) {
            "Head-unit manufacturer ID must be a non-blank trimmed value"
        }
    }
}

@JvmInline
value class HeadUnitPlatformArchitectureId(val value: String) {
    init {
        require(value.isNotBlank() && value == value.trim()) {
            "Head-unit platform architecture ID must be a non-blank trimmed value"
        }
    }
}

@JvmInline
value class HeadUnitModelId(val value: String) {
    init {
        require(value.isNotBlank() && value == value.trim()) {
            "Head-unit model ID must be a non-blank trimmed value"
        }
    }
}

@JvmInline
value class HeadUnitSystemFamilyId(val value: String) {
    init {
        require(value.isNotBlank() && value == value.trim()) {
            "Head-unit system family ID must be a non-blank trimmed value"
        }
    }
}

@JvmInline
value class HeadUnitVariantId(val value: String) {
    init {
        require(value.isNotBlank() && value == value.trim()) {
            "Head-unit variant ID must be a non-blank trimmed value"
        }
    }

    companion object {
        val DEFAULT = HeadUnitVariantId("default")
    }
}

data class HeadUnitIdentity(
    val manufacturer: HeadUnitManufacturerId,
    val platformArchitecture: HeadUnitPlatformArchitectureId,
    val model: HeadUnitModelId,
    val systemFamily: HeadUnitSystemFamilyId,
    val variant: HeadUnitVariantId = HeadUnitVariantId.DEFAULT,
)

enum class HeadUnitOrientation {
    ADAPTIVE,
    FIXED_LANDSCAPE,
    FIXED_PORTRAIT,
}

data class HeadUnitDisplayProfile(
    /** Optional UI regression-test size; runtime geometry always comes from the actual window. */
    val referenceSize: DisplaySize? = null,
    val orientation: HeadUnitOrientation = HeadUnitOrientation.ADAPTIVE,
)

data class HeadUnitVideoProfile(
    /** Initial preference only; null retains the protocol default and never restricts user edits. */
    val hevcEnabledByDefault: Boolean? = null,
)

data class HeadUnitMicrophoneProfile(
    /** Initial preference only; null retains the protocol default and users may override it. */
    val wirelessPcmOnlyByDefault: Boolean? = null,
)

data class HeadUnitPresentationProfile(
    val defaultVehicleName: String? = null,
    val defaultDarkAppearance: Boolean = false,
) {
    init {
        require(
            defaultVehicleName == null ||
                defaultVehicleName.isNotBlank() &&
                defaultVehicleName == defaultVehicleName.trim(),
        ) {
            "Default vehicle name must be null or a non-blank trimmed value"
        }
    }
}

data class HeadUnitPerformanceProfile(
    val mainMediaAudioBufferDurationMs: Int = 300,
    val targetVideoFrameRate: Int = 30,
) {
    init {
        require(mainMediaAudioBufferDurationMs > 0)
        require(targetVideoFrameRate > 0)
    }
}

/**
 * A semantic head-unit capability. These keys describe facts, never implementation classes.
 *
 * Runtime-gated capabilities require both a static declaration and trusted live evidence.
 */
enum class HeadUnitCapability(val runtimeGated: Boolean) {
    PLATFORM_VOICE_INPUT_SOURCE(false),
    EXTERNAL_WIRELESS_BLUETOOTH(true),
    OEM_PRIVATE_SOFT_AP_CONTROL(true),
    OEM_NAVIGATION_MIXING(true),
    HUD_NAVIGATION(false),
    PLATFORM_MEDIA_INPUT_SOURCE(false),
    VEHICLE_STATUS(true),
    DAYTIME_RUNNING_LIGHT_CONTROL(true),
    EXTERNAL_PROJECTION_CONTROLLER_RECOVERY(true),
}

/**
 * Static capabilities are composed by ownership scope so a future model can inherit only the
 * manufacturer and platform facts that are actually shared.
 */
data class HeadUnitCapabilityProfile(
    val manufacturer: Set<HeadUnitCapability> = emptySet(),
    val systemFamily: Set<HeadUnitCapability> = emptySet(),
    val platform: Set<HeadUnitCapability> = emptySet(),
    val model: Set<HeadUnitCapability> = emptySet(),
    val variant: Set<HeadUnitCapability> = emptySet(),
) {
    val declared: Set<HeadUnitCapability>
        get() = manufacturer + systemFamily + platform + model + variant

    init {
        val ownershipLayers = listOf(manufacturer, systemFamily, platform, model, variant)
        require(
            ownershipLayers
                .flatMap { it }
                .groupingBy { it }
                .eachCount()
                .none { (_, owners) -> owners > 1 },
        ) {
            "A head-unit capability must have one static ownership layer"
        }
    }
}

data class HeadUnitRuntimeEvidence(
    val availableCapabilities: Set<HeadUnitCapability> = emptySet(),
)

/**
 * Static head-unit facts. Runtime availability and implementation selection do not belong here.
 */
data class HeadUnitProfile(
    val id: HeadUnitProfileId,
    val identity: HeadUnitIdentity,
    val display: HeadUnitDisplayProfile = HeadUnitDisplayProfile(),
    val presentation: HeadUnitPresentationProfile = HeadUnitPresentationProfile(),
    val performance: HeadUnitPerformanceProfile = HeadUnitPerformanceProfile(),
    val capabilities: HeadUnitCapabilityProfile = HeadUnitCapabilityProfile(),
    val vehicle: VehicleProfile? = null,
    val audio: com.geekplay.vehicle.audio.AudioOutputSettings = com.geekplay.vehicle.audio.AudioOutputSettings(),
    val video: HeadUnitVideoProfile = HeadUnitVideoProfile(),
    val microphone: HeadUnitMicrophoneProfile = HeadUnitMicrophoneProfile(),
) {
    val declaredCapabilities: Set<HeadUnitCapability>
        get() = capabilities.declared
}

data class HeadUnitRuntimeCapabilities(
    val evidence: HeadUnitRuntimeEvidence = HeadUnitRuntimeEvidence(),
) {
    val availableCapabilities: Set<HeadUnitCapability>
        get() = evidence.availableCapabilities
}

data class ResolvedHeadUnitProfile(
    val profile: HeadUnitProfile,
    val runtime: HeadUnitRuntimeCapabilities = HeadUnitRuntimeCapabilities(),
) {
    fun requireRuntimeEvidenceDeclared() {
        val undeclared = runtime.availableCapabilities - profile.declaredCapabilities
        require(undeclared.isEmpty()) {
            "Runtime evidence cannot enable undeclared capabilities: $undeclared"
        }
    }

    fun declares(capability: HeadUnitCapability): Boolean =
        capability in profile.declaredCapabilities

    fun isAvailable(capability: HeadUnitCapability): Boolean =
        declares(capability) &&
            (!capability.runtimeGated || capability in runtime.availableCapabilities)
}

object HeadUnitProfiles {
    val STANDARD_ANDROID = HeadUnitProfile(
        id = HeadUnitProfileId("android.standard"),
        identity = HeadUnitIdentity(
            manufacturer = HeadUnitManufacturerId("unknown"),
            platformArchitecture = HeadUnitPlatformArchitectureId("android-public"),
            model = HeadUnitModelId("generic"),
            systemFamily = HeadUnitSystemFamilyId("android"),
        ),
    )
}
