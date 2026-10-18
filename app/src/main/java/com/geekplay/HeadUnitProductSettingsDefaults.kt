package com.geekplay

import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.HostSettings
import com.geekplay.configuration.HostUiId
import com.geekplay.configuration.ProjectionPerformanceSettings
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.vehicle.HeadUnitProfile

internal fun compileHeadUnitProductSettingsDefaults(
    profile: HeadUnitProfile,
    projection: ProjectionSettings,
    hostUi: HostUiId,
): ProductSettings =
    ProductSettings(
        projection = projection,
        host = HostSettings(uiMode = hostUi),
        performance = ProjectionPerformanceSettings(
            mainMediaAudioBufferDurationMs =
                profile.performance.mainMediaAudioBufferDurationMs,
            targetVideoFrameRate = profile.performance.targetVideoFrameRate,
        ),
    )
