package com.geekplay

import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.HostSettings
import com.geekplay.configuration.HostAppearance
import com.geekplay.configuration.ProjectionPerformanceSettings
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.vehicle.HeadUnitCapability
import com.geekplay.vehicle.HeadUnitProfile
import com.geekplay.vehicle.audio.NavigationAudioPolicy

internal fun compileHeadUnitProductSettingsDefaults(
    profile: HeadUnitProfile,
    projection: ProjectionSettings,
): ProductSettings =
    ProductSettings(
        projection = projection,
        audio = com.geekplay.configuration.ProjectionAudioSettings(
            navigationAudioPolicy =
                if (HeadUnitCapability.OEM_NAVIGATION_MIXING in profile.declaredCapabilities) {
                    NavigationAudioPolicy.HARDWARE
                } else {
                    NavigationAudioPolicy.MIX
                },
            outputs = profile.audio,
        ),
        host = HostSettings(
            appearance =
                if (profile.presentation.defaultDarkAppearance) {
                    HostAppearance.DARK
                } else {
                    HostAppearance.AUTO
                },
        ),
        performance = ProjectionPerformanceSettings(
            mainMediaAudioBufferDurationMs =
                profile.performance.mainMediaAudioBufferDurationMs,
            targetVideoFrameRate = profile.performance.targetVideoFrameRate,
        ),
    )
