package com.shilapi.xcertplay

import android.content.Context
import com.shilapi.xcertplay.airplay.AirPlayAudioAdvertisement
import com.shilapi.xcertplay.airplay.AudioTransportMode
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.iap2.message.Iap2CallState
import com.shilapi.xcertplay.iap2.message.Iap2PhoneDiagnosticEvent
import com.shilapi.xcertplay.iap2.message.Iap2PhoneDiagnosticKind
import com.shilapi.xcertplay.media.AudioRouteDiagnosticEvent
import com.shilapi.xcertplay.network.BluetoothAudioTransportResolution
import androidx.core.content.edit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Latest privacy-safe phone and audio observations from one CarPlay connection attempt. */
internal object CarPlayRuntimeDiagnosticSnapshot {
    private const val PREFS = "geekplay_runtime_diagnostics"
    private const val KEY_ATTEMPT = "attempt"
    private const val KEY_STARTED_AT = "started_at"
    private const val KEY_TRANSPORT = "transport"
    private const val KEY_CALL_STATE_COUNT = "phone_call_state_count"
    private const val KEY_COMMUNICATIONS_COUNT = "phone_communications_count"
    private const val KEY_MALFORMED_COUNT = "phone_malformed_count"
    private const val KEY_PHONE_UPDATED_AT = "phone_updated_at"
    private const val KEY_PHONE_KIND = "phone_kind"
    private const val KEY_PHONE_STATUS = "phone_status"
    private const val KEY_PHONE_STATUS_RAW = "phone_status_raw"
    private const val KEY_PHONE_DIRECTION_RAW = "phone_direction_raw"
    private const val KEY_PHONE_REMOTE_ID_PRESENT = "phone_remote_id_present"
    private const val KEY_PHONE_DISPLAY_NAME_PRESENT = "phone_display_name_present"
    private const val KEY_PHONE_PAYLOAD_BYTES = "phone_payload_bytes"
    private const val KEY_PHONE_PARAMETER_SHAPE = "phone_parameter_shape"
    private const val KEY_AUDIO_REQUESTED_MEDIA = "audio_requested_media"
    private const val KEY_AUDIO_REQUESTED_PHONE = "audio_requested_phone"
    private const val KEY_AUDIO_EFFECTIVE_MEDIA = "audio_effective_media"
    private const val KEY_AUDIO_EFFECTIVE_PHONE = "audio_effective_phone"
    private const val KEY_AUDIO_BACKEND = "audio_backend"
    private const val KEY_AUDIO_TARGET_SELECTION = "audio_target_selection"
    private const val KEY_AUDIO_MEDIA_PROFILE = "audio_media_profile"
    private const val KEY_AUDIO_PHONE_PROFILE = "audio_phone_profile"
    private const val KEY_AUDIO_MEDIA_FALLBACK = "audio_media_fallback"
    private const val KEY_AUDIO_PHONE_FALLBACK = "audio_phone_fallback"
    private const val KEY_AUDIO_PROFILE_FAILURE = "audio_profile_failure"
    private const val KEY_AUDIO_MAPPING = "audio_mapping"
    private const val KEY_AUDIO_STREAM_TYPES = "audio_stream_types"
    private const val KEY_AUDIO_INFO_AT = "audio_info_at"
    private const val KEY_AUDIO_INFO_OUTPUT = "audio_info_output"
    private const val KEY_AUDIO_INFO_INPUT = "audio_info_input"
    private const val KEY_AUDIO_INFO_COUNTS = "audio_info_counts"
    private const val KEY_AUDIO_STREAM_PREFIX = "audio_stream_"
    private const val NONE = Int.MIN_VALUE

    private val audioStreamCategories = listOf("media", "phone", "assistant", "navigation", "other")

    @Synchronized
    fun begin(
        context: Context,
        transport: String,
        resolution: BluetoothAudioTransportResolution,
        advancedAudioMapping: Boolean,
        mediaStreamType: Int,
        phoneStreamType: Int,
        assistantStreamType: Int,
        navigationStreamType: Int,
        profileFailure: String? = null,
    ): String {
        val attempt = UUID.randomUUID().toString()
        prefs(context).edit {
            clear()
            putString(KEY_ATTEMPT, attempt)
            putString(KEY_STARTED_AT, stamp())
            putString(KEY_TRANSPORT, transport)
            putInt(KEY_CALL_STATE_COUNT, 0)
            putInt(KEY_COMMUNICATIONS_COUNT, 0)
            putInt(KEY_MALFORMED_COUNT, 0)
            putString(KEY_AUDIO_REQUESTED_MEDIA, resolution.requestedMedia.name)
            putString(KEY_AUDIO_REQUESTED_PHONE, resolution.requestedPhone.name)
            putString(KEY_AUDIO_EFFECTIVE_MEDIA, resolution.effectiveMedia.name)
            putString(KEY_AUDIO_EFFECTIVE_PHONE, resolution.effectivePhone.name)
            putString(KEY_AUDIO_BACKEND, resolution.backend.label)
            putString(KEY_AUDIO_TARGET_SELECTION, resolution.targetSelection.name)
            putBoolean(KEY_AUDIO_MEDIA_PROFILE, resolution.mediaProfileConnected)
            putBoolean(KEY_AUDIO_PHONE_PROFILE, resolution.phoneProfileConnected)
            putBoolean(KEY_AUDIO_MEDIA_FALLBACK, resolution.mediaFellBack)
            putBoolean(KEY_AUDIO_PHONE_FALLBACK, resolution.phoneFellBack)
            putString(
                KEY_AUDIO_MAPPING,
                if (advancedAudioMapping) "AUTOMOTIVE_BUS" else "MOBILE_COMPATIBLE",
            )
            putString(
                KEY_AUDIO_STREAM_TYPES,
                "media=$mediaStreamType phone=$phoneStreamType " +
                    "assistant=$assistantStreamType navigation=$navigationStreamType",
            )
            profileFailure?.takeIf { it.isNotBlank() }?.let {
                putString(KEY_AUDIO_PROFILE_FAILURE, it.take(120))
            }
        }
        return attempt
    }

    @Synchronized
    fun recordPhone(
        context: Context,
        attempt: String?,
        event: Iap2PhoneDiagnosticEvent,
    ) {
        val prefs = prefs(context)
        if (attempt == null || prefs.getString(KEY_ATTEMPT, null) != attempt) return
        val countKey = when (event.kind) {
            Iap2PhoneDiagnosticKind.CALL_STATE -> KEY_CALL_STATE_COUNT
            Iap2PhoneDiagnosticKind.COMMUNICATIONS -> KEY_COMMUNICATIONS_COUNT
        }
        prefs.edit {
            putInt(countKey, prefs.getInt(countKey, 0) + 1)
            putString(KEY_PHONE_UPDATED_AT, stamp())
            putString(KEY_PHONE_KIND, event.kind.name)
            putInt(KEY_PHONE_PAYLOAD_BYTES, event.payloadBytes)
            putString(KEY_PHONE_PARAMETER_SHAPE, event.parameterShape.take(240))
            if (event.malformed) {
                putInt(KEY_MALFORMED_COUNT, prefs.getInt(KEY_MALFORMED_COUNT, 0) + 1)
            }
            if (
                event.kind == Iap2PhoneDiagnosticKind.CALL_STATE &&
                !event.malformed &&
                event.callStateRaw != null
            ) {
                putString(KEY_PHONE_STATUS, event.callState?.name)
                putInt(KEY_PHONE_STATUS_RAW, event.callStateRaw ?: NONE)
                putInt(KEY_PHONE_DIRECTION_RAW, event.directionRaw ?: NONE)
                putBoolean(KEY_PHONE_REMOTE_ID_PRESENT, event.remoteIdentifierPresent)
                putBoolean(KEY_PHONE_DISPLAY_NAME_PRESENT, event.displayNamePresent)
            }
        }
    }

    @Synchronized
    fun recordAudioAdvertisement(
        context: Context,
        attempt: String?,
        advertisement: AirPlayAudioAdvertisement,
    ) {
        val prefs = prefs(context)
        if (attempt == null || prefs.getString(KEY_ATTEMPT, null) != attempt) return
        prefs.edit {
            putString(KEY_AUDIO_INFO_AT, stamp())
            putString(KEY_AUDIO_INFO_OUTPUT, advertisement.outputAudioTypes.joinToString(", "))
            putString(KEY_AUDIO_INFO_INPUT, advertisement.inputAudioTypes.joinToString(", "))
            putString(
                KEY_AUDIO_INFO_COUNTS,
                "formats=${advertisement.formatCount} latencies=${advertisement.latencyCount}",
            )
        }
    }

    @Synchronized
    fun recordAudioRoute(
        context: Context,
        attempt: String?,
        event: AudioRouteDiagnosticEvent,
    ) {
        val prefs = prefs(context)
        if (attempt == null || prefs.getString(KEY_ATTEMPT, null) != attempt) return
        val category = audioStreamCategory(event)
        val summary = buildString {
            append(stamp())
            append(" state=")
            append(event.state.name.lowercase(Locale.ROOT))
            append(" audioType=")
            append(event.audioType.take(48))
            append(" payloadType=")
            append(event.payloadType)
            append(" codec=")
            append(event.codec.name.lowercase(Locale.ROOT))
            append(" format=")
            append(event.sampleRate)
            append("Hz/")
            append(event.channels)
            append("ch channel=")
            append(event.channel.lowercase(Locale.ROOT))
            append(" usage=")
            append(event.usage)
            append(" content=")
            append(event.contentType)
            append(" stream=")
            append(event.configuredStreamType)
            append(" focusStream=")
            append(event.focusStreamType)
            append(" usageFallback=")
            append(event.usageFallback)
            append(" trackState=")
            append(event.audioTrackState ?: -1)
            append(" playState=")
            append(event.playState ?: -1)
            append(" routeType=")
            append(event.routedDeviceType ?: -1)
            event.failure?.let {
                append(" failure=")
                append(it.take(80))
            }
        }
        prefs.edit {
            putString(KEY_AUDIO_STREAM_PREFIX + category, summary.take(700))
        }
    }

    fun phoneRows(context: Context): List<HeadUnitInfoRow> {
        val prefs = prefs(context)
        val attempt = prefs.getString(KEY_ATTEMPT, null)
            ?: return listOf(
                HeadUnitInfoRow(
                    R.string.phone_diagnostics_status,
                    context.getString(R.string.runtime_diagnostics_not_recorded),
                ),
            )
        val state = prefs.getString(KEY_PHONE_STATUS, null)
            ?.let { runCatching { Iap2CallState.valueOf(it) }.getOrNull() }
        val rawState = prefs.getInt(KEY_PHONE_STATUS_RAW, NONE).takeUnless { it == NONE }
        val direction = prefs.getInt(KEY_PHONE_DIRECTION_RAW, NONE).takeUnless { it == NONE }
        val updatedAt = prefs.getString(KEY_PHONE_UPDATED_AT, null)
        return buildList {
            add(
                HeadUnitInfoRow(
                    R.string.runtime_diagnostics_session,
                    "${prefs.getString(KEY_TRANSPORT, "unknown")} · " +
                        "${prefs.getString(KEY_STARTED_AT, "unknown")} · " +
                        "attempt=${attempt.take(8)}",
                ),
            )
            add(
                HeadUnitInfoRow(
                    R.string.phone_diagnostics_subscription,
                    context.getString(R.string.phone_diagnostics_subscription_value),
                ),
            )
            add(
                HeadUnitInfoRow(
                    R.string.phone_diagnostics_status,
                    if (state == null && rawState == null) {
                        context.getString(R.string.phone_diagnostics_no_state)
                    } else {
                        context.getString(
                            R.string.phone_diagnostics_state_value,
                            context.getString((state ?: Iap2CallState.UNKNOWN).text),
                            rawState ?: -1,
                        )
                    },
                ),
            )
            add(
                HeadUnitInfoRow(
                    R.string.phone_diagnostics_direction,
                    direction?.toString()
                        ?: context.getString(R.string.phone_diagnostics_direction_unknown),
                ),
            )
            add(
                HeadUnitInfoRow(
                    R.string.phone_diagnostics_event_counts,
                    context.getString(
                        R.string.phone_diagnostics_event_counts_value,
                        prefs.getInt(KEY_CALL_STATE_COUNT, 0),
                        prefs.getInt(KEY_COMMUNICATIONS_COUNT, 0),
                        prefs.getInt(KEY_MALFORMED_COUNT, 0),
                    ),
                ),
            )
            add(
                HeadUnitInfoRow(
                    R.string.phone_diagnostics_last_event,
                    if (updatedAt == null) {
                        context.getString(R.string.phone_diagnostics_no_event)
                    } else {
                        "${prefs.getString(KEY_PHONE_KIND, "unknown")} · $updatedAt · " +
                            "${prefs.getInt(KEY_PHONE_PAYLOAD_BYTES, 0)} B · " +
                            prefs.getString(KEY_PHONE_PARAMETER_SHAPE, "empty")
                    },
                ),
            )
            if (prefs.getInt(KEY_CALL_STATE_COUNT, 0) > 0) {
                add(
                    HeadUnitInfoRow(
                        R.string.phone_diagnostics_private_fields,
                        context.getString(
                            R.string.phone_diagnostics_private_fields_value,
                            yesNo(
                                context,
                                prefs.getBoolean(KEY_PHONE_REMOTE_ID_PRESENT, false),
                            ),
                            yesNo(
                                context,
                                prefs.getBoolean(KEY_PHONE_DISPLAY_NAME_PRESENT, false),
                            ),
                        ),
                    ),
                )
            }
        }
    }

    fun audioRows(context: Context): List<HeadUnitInfoRow> {
        val prefs = prefs(context)
        val attempt = prefs.getString(KEY_ATTEMPT, null)
            ?: return listOf(
                HeadUnitInfoRow(
                    R.string.audio_route_diagnostics_resolution,
                    context.getString(R.string.runtime_diagnostics_not_recorded),
                ),
            )
        val requestedMedia = mode(prefs.getString(KEY_AUDIO_REQUESTED_MEDIA, null))
        val requestedPhone = mode(prefs.getString(KEY_AUDIO_REQUESTED_PHONE, null))
        val effectiveMedia = mode(prefs.getString(KEY_AUDIO_EFFECTIVE_MEDIA, null))
        val effectivePhone = mode(prefs.getString(KEY_AUDIO_EFFECTIVE_PHONE, null))
        return buildList {
            add(
                HeadUnitInfoRow(
                    R.string.runtime_diagnostics_session,
                    "${prefs.getString(KEY_TRANSPORT, "unknown")} · " +
                        "${prefs.getString(KEY_STARTED_AT, "unknown")} · " +
                        "attempt=${attempt.take(8)}",
                ),
            )
            add(
                HeadUnitInfoRow(
                    R.string.audio_route_diagnostics_resolution,
                    context.getString(
                        R.string.audio_route_diagnostics_resolution_value,
                        transportLabel(context, requestedMedia),
                        transportLabel(context, effectiveMedia),
                        transportLabel(context, requestedPhone),
                        transportLabel(context, effectivePhone),
                    ),
                ),
            )
            add(
                HeadUnitInfoRow(
                    R.string.audio_route_diagnostics_bluetooth,
                    buildString {
                        append(prefs.getString(KEY_AUDIO_BACKEND, "unknown"))
                        append(" · target=")
                        append(prefs.getString(KEY_AUDIO_TARGET_SELECTION, "unknown"))
                        append(" · A2DP=")
                        append(yesNo(context, prefs.getBoolean(KEY_AUDIO_MEDIA_PROFILE, false)))
                        append(" · HFP=")
                        append(yesNo(context, prefs.getBoolean(KEY_AUDIO_PHONE_PROFILE, false)))
                        append(" · fallback(media=")
                        append(yesNo(context, prefs.getBoolean(KEY_AUDIO_MEDIA_FALLBACK, false)))
                        append(", phone=")
                        append(yesNo(context, prefs.getBoolean(KEY_AUDIO_PHONE_FALLBACK, false)))
                        append(")")
                        prefs.getString(KEY_AUDIO_PROFILE_FAILURE, null)?.let {
                            append(" · probe=")
                            append(it)
                        }
                    },
                ),
            )
            add(
                HeadUnitInfoRow(
                    R.string.audio_route_diagnostics_android_mapping,
                    "${prefs.getString(KEY_AUDIO_MAPPING, "unknown")} · " +
                        prefs.getString(KEY_AUDIO_STREAM_TYPES, "unknown"),
                ),
            )
            add(
                HeadUnitInfoRow(
                    R.string.audio_route_diagnostics_info_output,
                    infoValue(
                        context,
                        prefs.getString(KEY_AUDIO_INFO_AT, null),
                        prefs.getString(KEY_AUDIO_INFO_OUTPUT, null),
                        prefs.getString(KEY_AUDIO_INFO_COUNTS, null),
                    ),
                ),
            )
            add(
                HeadUnitInfoRow(
                    R.string.audio_route_diagnostics_info_input,
                    infoValue(
                        context,
                        prefs.getString(KEY_AUDIO_INFO_AT, null),
                        prefs.getString(KEY_AUDIO_INFO_INPUT, null),
                        null,
                    ),
                ),
            )
            audioStreamCategories.forEach { category ->
                prefs.getString(KEY_AUDIO_STREAM_PREFIX + category, null)?.let { value ->
                    add(
                        HeadUnitInfoRow(
                            when (category) {
                                "media" -> R.string.audio_route_diagnostics_media
                                "phone" -> R.string.audio_route_diagnostics_phone
                                "assistant" -> R.string.audio_route_diagnostics_assistant
                                "navigation" -> R.string.audio_route_diagnostics_navigation
                                else -> R.string.audio_route_diagnostics_other
                            },
                            value,
                        ),
                    )
                }
            }
        }
    }

    fun report(context: Context): String = buildString {
        appendLine("[${context.getString(R.string.phone_diagnostics_title)}]")
        phoneRows(context).forEach { appendLine("${context.getString(it.label)}: ${it.value}") }
        appendLine(context.getString(R.string.phone_diagnostics_privacy))
        appendLine()
        appendLine("[${context.getString(R.string.audio_route_diagnostics_title)}]")
        audioRows(context).forEach { appendLine("${context.getString(it.label)}: ${it.value}") }
        appendLine(context.getString(R.string.audio_route_diagnostics_limits))
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun stamp() =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.ROOT).format(Date())

    private fun mode(value: String?): AudioTransportMode? =
        value?.let { runCatching { AudioTransportMode.valueOf(it) }.getOrNull() }

    private fun transportLabel(context: Context, mode: AudioTransportMode?): String =
        context.getString(
            when (mode) {
                AudioTransportMode.CARPLAY -> R.string.audio_transport_carplay
                AudioTransportMode.BLUETOOTH -> R.string.audio_transport_bluetooth
                null -> R.string.head_info_unknown
            },
        )

    private fun yesNo(context: Context, value: Boolean): String =
        context.getString(
            if (value) R.string.runtime_diagnostics_yes else R.string.runtime_diagnostics_no,
        )

    private fun infoValue(
        context: Context,
        timestamp: String?,
        types: String?,
        counts: String?,
    ): String {
        if (timestamp == null) return context.getString(R.string.audio_route_diagnostics_info_pending)
        return listOfNotNull(
            types?.ifBlank { context.getString(R.string.audio_route_diagnostics_none) },
            counts,
            timestamp,
        ).joinToString(" · ")
    }

    private fun audioStreamCategory(event: AudioRouteDiagnosticEvent): String =
        when (event.audioType.lowercase(Locale.ROOT)) {
            "media", "compatibility" -> "media"
            "telephony" -> "phone"
            "speechrecognition" -> "assistant"
            "default", "alert" -> "navigation"
            else -> "other"
        }
}

private val Iap2CallState.text: Int
    get() = when (this) {
        Iap2CallState.DISCONNECTED -> R.string.phone_call_state_disconnected
        Iap2CallState.DIALING -> R.string.phone_call_state_dialing
        Iap2CallState.INCOMING -> R.string.phone_call_state_incoming
        Iap2CallState.DISCONNECTING -> R.string.phone_call_state_disconnecting
        Iap2CallState.ACTIVE -> R.string.phone_call_state_active
        Iap2CallState.HELD -> R.string.phone_call_state_held
        Iap2CallState.ENDED -> R.string.phone_call_state_ended
        Iap2CallState.UNKNOWN -> R.string.head_info_unknown
    }
