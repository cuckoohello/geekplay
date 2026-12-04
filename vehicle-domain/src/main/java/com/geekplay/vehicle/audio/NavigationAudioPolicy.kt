package com.geekplay.vehicle.audio

/**
 * How navigation guidance makes room for the current media source.
 *
 * [MIX] keeps media at full volume, [SOFTWARE] lowers it in GeekPlay, and [HARDWARE] asks the
 * head unit's own mixer/DSP to lower it. Platform adapters report only [MIX] or [HARDWARE] when
 * reading the system state; [SOFTWARE] is a GeekPlay-side implementation.
 */
enum class NavigationAudioPolicy {
    MIX,
    SOFTWARE,
    HARDWARE,
}
