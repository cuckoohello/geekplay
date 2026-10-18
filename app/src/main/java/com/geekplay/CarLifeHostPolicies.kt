package com.geekplay

import com.geekplay.vehicle.DisplaySize

internal fun shouldReconnectCarLifeForDisplayChange(
    active: DisplaySize?,
    measured: DisplaySize,
): Boolean =
    active != null &&
        (active.widthPixels < active.heightPixels) !=
        (measured.widthPixels < measured.heightPixels)
