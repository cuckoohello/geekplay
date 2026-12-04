package com.geekplay

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.View
import android.widget.RemoteViews
import com.geekplay.application.ProjectionApplication
import com.geekplay.application.ProjectionPhase
import com.geekplay.media.ProjectionNowPlaying
import com.geekplay.media.ProjectionPlaybackStatus
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.ui.host.HostConnectionPhase
import com.geekplay.ui.host.HostConnectionStep
import com.geekplay.ui.host.HostUiState
import com.geekplay.vehicle.navigation.NavigationGuidance
import com.geekplay.vehicle.navigation.NavigationGuidanceSink
import com.geekplay.vehicle.navigation.NavigationManeuver

internal data class ProjectionWidgetState(
    val phase: HostConnectionPhase? = null,
    val identity: String = "",
    val methodKind: ConnectionMethodKind? = null,
    val detail: String = "",
    val canReturn: Boolean = false,
    val canDisconnect: Boolean = false,
    val step: HostConnectionStep? = null,
    val navigation: NavigationGuidance? = null,
    val arrived: Boolean = false,
    val songTitle: String = "",
    val songArtist: String = "",
    val artwork: ProjectionWidgetArtwork? = null,
)

internal fun projectionWidgetState(ui: HostUiState): ProjectionWidgetState {
    val connection = ui.connection
    val method = connection.activeMethod
        ?: ui.projection.methodKeyOrNull(ui.projection.selectedProtocol)
    val capability = method?.let(connection::capability)
    return ProjectionWidgetState(
        phase = connection.phase,
        identity = capability?.let { "${it.protocolDisplayName} · ${it.methodDisplayName}" }.orEmpty(),
        methodKind = capability?.kind,
        detail = if (connection.phase == HostConnectionPhase.FAILED) {
            connection.status
        } else "",
        canReturn = connection.phase == HostConnectionPhase.CONNECTED && connection.returnToProjectionEnabled,
        canDisconnect = connection.disconnectEnabled && connection.phase in setOf(
            HostConnectionPhase.CONNECTING, HostConnectionPhase.CONNECTED,
        ),
        step = connection.step,
    )
}

/** A small, process-local view of the existing connection summary, not a second session owner. */
class ProjectionWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, views(context, currentState ?: ProjectionWidgetState()))
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_DISCONNECT) {
            super.onReceive(context, intent)
            return
        }
        val state = currentState ?: run {
            publishState(context, ProjectionWidgetState())
            return
        }
        if (!state.canDisconnect) return
        val app = context.applicationContext as ProjectionHostApplication
        val owner = app.projectionApplication
        if (!canDisconnect(state, owner.phase, owner.userDisconnected, owner.userDisconnectInProgress)) {
            refreshFromOwner(context, owner, observedOwnership = true)
            return
        }
        owner.disconnectByUser()
        refreshFromOwner(context, owner)
    }

    companion object {
        private const val ACTION_DISCONNECT = "com.geekplay.widget.DISCONNECT"
        private var currentState: ProjectionWidgetState? = null

        internal fun publish(context: Context, ui: HostUiState) {
            val presentation = currentState
            publishState(context, projectionWidgetState(ui).copy(
                navigation = presentation?.navigation,
                arrived = presentation?.arrived == true,
                songTitle = presentation?.songTitle.orEmpty(),
                songArtist = presentation?.songArtist.orEmpty(),
                artwork = presentation?.artwork,
            ))
        }

        internal fun publishMedia(context: Context, nowPlaying: ProjectionNowPlaying?) {
            val song = nowPlaying?.takeIf { it.status != ProjectionPlaybackStatus.STOPPED }
            val previous = currentState ?: ProjectionWidgetState()
            val encoded = song?.artwork?.takeIf { song.title.orEmpty().isNotBlank() }
            val artwork = when {
                encoded == null -> null
                previous.artwork?.encoded === encoded -> previous.artwork
                else -> decodeProjectionWidgetArtwork(encoded)
            }
            publishState(context, previous.copy(
                songTitle = song?.title.orEmpty().trim(),
                songArtist = song?.artist.orEmpty().trim(),
                artwork = artwork,
            ))
        }

        internal fun navigationSink(context: Context, vehicleSink: NavigationGuidanceSink?): NavigationGuidanceSink? {
            if (AppWidgetManager.getInstance(context)?.widgetIds(context)?.isNotEmpty() != true) return vehicleSink
            val handler = Handler(Looper.getMainLooper())
            fun publish(guidance: NavigationGuidance?, arrived: Boolean = false) {
                handler.post {
                    publishState(context, (currentState ?: ProjectionWidgetState()).copy(
                        navigation = guidance, arrived = arrived,
                    ))
                }
            }
            return object : NavigationGuidanceSink {
                override fun showGuidance(guidance: NavigationGuidance) {
                    publish(guidance)
                    vehicleSink?.showGuidance(guidance)
                }
                override fun showArrival() {
                    publish(null, arrived = true)
                    vehicleSink?.showArrival()
                }
                override fun clear() {
                    publish(null)
                    vehicleSink?.clear()
                }
            }
        }

        internal fun refreshFromOwner(
            context: Context,
            owner: ProjectionApplication,
            observedOwnership: Boolean = false,
        ) {
            val state = currentState ?: return
            val next = when {
                owner.userDisconnectInProgress || owner.phase == ProjectionPhase.STOPPING -> state.copy(
                    phase = HostConnectionPhase.STOPPING, detail = "", canReturn = false, canDisconnect = false,
                )
                owner.phase == ProjectionPhase.RECOVERING && state.phase != HostConnectionPhase.FAILED -> state.copy(
                    phase = HostConnectionPhase.CONNECTING,
                    detail = state.detail.takeIf { state.phase == HostConnectionPhase.CONNECTING && it.isNotBlank() }
                        ?: context.getString(R.string.projection_widget_recovering),
                    canReturn = false, canDisconnect = state.canDisconnect && !owner.userDisconnected,
                )
                owner.userDisconnected && owner.phase == ProjectionPhase.IDLE -> state.copy(
                    phase = if (owner.userDisconnectCleanupFailure == null) HostConnectionPhase.IDLE else HostConnectionPhase.FAILED,
                    detail = if (owner.userDisconnectCleanupFailure == null) "" else context.getString(R.string.projection_failure_network_release),
                    canReturn = false, canDisconnect = false,
                )
                owner.userDisconnected -> state.copy(canReturn = false, canDisconnect = false)
                observedOwnership && owner.phase == ProjectionPhase.IDLE &&
                    state.phase in setOf(HostConnectionPhase.CONNECTED, HostConnectionPhase.STOPPING) -> state.copy(
                        phase = HostConnectionPhase.IDLE, detail = "", canReturn = false, canDisconnect = false,
                    )
                else -> state
            }
            publishState(context, next)
        }

        private fun AppWidgetManager.widgetIds(context: Context): IntArray =
            getAppWidgetIds(ComponentName(context, ProjectionWidgetProvider::class.java))

        private fun publishState(context: Context, state: ProjectionWidgetState) {
            val next = if (state.phase in setOf(HostConnectionPhase.IDLE, HostConnectionPhase.STOPPING, HostConnectionPhase.FAILED)) {
                state.copy(navigation = null, arrived = false, songTitle = "", songArtist = "", artwork = null)
            } else state
            if (currentState == next) return
            currentState = next
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.widgetIds(context)
            if (ids.isNotEmpty()) manager.updateAppWidget(ids, views(context, next))
        }

        internal fun views(context: Context, state: ProjectionWidgetState): RemoteViews {
            val busy = state.phase == HostConnectionPhase.STOPPING
            val status = when (state.phase) {
                null -> R.string.projection_widget_unknown
                HostConnectionPhase.IDLE -> R.string.projection_widget_idle
                HostConnectionPhase.CONNECTING -> R.string.projection_widget_connecting
                HostConnectionPhase.CONNECTED -> R.string.projection_widget_connected
                HostConnectionPhase.STOPPING -> R.string.projection_widget_stopping
                HostConnectionPhase.FAILED -> R.string.projection_widget_failed
            }
            val detail = when (state.phase) {
                HostConnectionPhase.CONNECTING -> state.detail.ifBlank {
                    context.getString(when (state.step) {
                        HostConnectionStep.DEVICE -> R.string.projection_widget_step_device
                        HostConnectionStep.NETWORK -> R.string.projection_widget_step_network
                        HostConnectionStep.AUTHENTICATION -> R.string.projection_widget_step_authentication
                        HostConnectionStep.STARTING -> R.string.projection_widget_step_starting
                        null -> R.string.projection_widget_connecting_hint
                    })
                }
                HostConnectionPhase.FAILED -> state.detail
                HostConnectionPhase.IDLE -> context.getString(if (state.methodKind == ConnectionMethodKind.USB) {
                    R.string.projection_widget_waiting_usb
                } else R.string.projection_widget_open_hint)
                HostConnectionPhase.CONNECTED -> context.getString(R.string.projection_widget_return_hint)
                HostConnectionPhase.STOPPING -> context.getString(R.string.projection_widget_wait)
                null -> context.getString(R.string.projection_widget_unknown_hint)
            }
            val primary = context.getString(when {
                state.canReturn -> R.string.projection_widget_return
                else -> R.string.projection_widget_open
            })
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            val open = PendingIntent.getActivity(context, 20,
                Intent(context, ProjectionLauncherActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
            val disconnect = PendingIntent.getBroadcast(context, 21,
                Intent(context, ProjectionWidgetProvider::class.java).setAction(ACTION_DISCONNECT), flags)
            return RemoteViews(context.packageName, R.layout.projection_widget).apply {
                setTextViewText(R.id.projection_widget_status, context.getString(status))
                setTextViewText(R.id.projection_widget_identity, state.identity)
                setViewVisibility(R.id.projection_widget_identity, if (state.identity.isEmpty()) View.INVISIBLE else View.VISIBLE)
                setTextViewText(R.id.projection_widget_detail, detail)
                setViewVisibility(R.id.projection_widget_detail, if (detail.isBlank()) View.GONE else View.VISIBLE)
                val connected = state.phase == HostConnectionPhase.CONNECTED
                val hasNavigation = connected && (state.arrived || state.navigation != null)
                val hasMusic = connected && state.songTitle.isNotBlank()
                setViewVisibility(R.id.projection_widget_status_panel, if (hasNavigation || hasMusic) View.GONE else View.VISIBLE)
                setViewVisibility(R.id.projection_widget_navigation_panel, if (hasNavigation) View.VISIBLE else View.GONE)
                val navigation = if (state.arrived) {
                    context.getString(R.string.projection_widget_arrived)
                } else state.navigation?.let { navigationCaption(context, it) }.orEmpty()
                setTextViewText(R.id.projection_widget_navigation, navigation)
                setViewVisibility(R.id.projection_widget_navigation, if (navigation.isBlank()) View.GONE else View.VISIBLE)
                val meters = state.navigation?.distanceToNextManeuverMeters ?: 0
                val distance = distanceText(context, meters)
                setTextViewText(R.id.projection_widget_distance, distance)
                setViewVisibility(R.id.projection_widget_distance, if (!state.arrived && meters > 0) View.VISIBLE else View.GONE)
                setImageViewResource(R.id.projection_widget_navigation_icon, navigationIcon(state.navigation?.maneuver))
                val road = if (state.arrived) "" else state.navigation?.nextRoad.orEmpty()
                setTextViewText(R.id.projection_widget_road, road)
                setViewVisibility(R.id.projection_widget_road, if (road.isBlank()) View.GONE else View.VISIBLE)
                setViewVisibility(R.id.projection_widget_music_compact, if (hasNavigation && hasMusic) View.VISIBLE else View.GONE)
                setViewVisibility(R.id.projection_widget_music, if (hasMusic && !hasNavigation) View.VISIBLE else View.GONE)
                for (id in listOf(R.id.projection_widget_song_title, R.id.projection_widget_song_title_compact)) {
                    setTextViewText(id, state.songTitle)
                }
                for (id in listOf(R.id.projection_widget_song_artist, R.id.projection_widget_song_artist_compact)) {
                    setTextViewText(id, state.songArtist)
                    setViewVisibility(id, if (state.songArtist.isBlank()) View.GONE else View.VISIBLE)
                }
                for (id in listOf(R.id.projection_widget_artwork, R.id.projection_widget_artwork_compact)) {
                    setImageViewBitmap(id, state.artwork?.bitmap)
                    setViewVisibility(id, if (state.artwork == null) View.GONE else View.VISIBLE)
                }
                val navigationDescription = if (state.arrived) navigation else state.navigation?.let { navigationText(context, it) }.orEmpty()
                setContentDescription(R.id.projection_widget_primary, if (hasNavigation) {
                    listOf(primary, state.identity, navigationDescription,
                        if (!state.arrived && meters > 0) distance.toString() else "", road,
                        if (hasMusic) state.songTitle else "", if (hasMusic) state.songArtist else "")
                        .filter(String::isNotBlank).joinToString(", ")
                } else primary)
                setOnClickPendingIntent(R.id.projection_widget_primary, open)
                val secondary = context.getString(if (state.phase == HostConnectionPhase.CONNECTING) {
                    R.string.projection_widget_cancel
                } else R.string.projection_widget_disconnect)
                setTextViewText(R.id.projection_widget_disconnect_label, secondary)
                setContentDescription(R.id.projection_widget_disconnect, secondary)
                setViewVisibility(R.id.projection_widget_disconnect, if (state.canDisconnect && !busy) View.VISIBLE else View.INVISIBLE)
                setOnClickPendingIntent(R.id.projection_widget_disconnect, disconnect)
            }
        }

        private fun navigationText(context: Context, guidance: NavigationGuidance): String {
            val maneuver = context.getString(when (guidance.maneuver) {
                NavigationManeuver.CURRENT_POSITION -> R.string.projection_widget_navigation_current
                NavigationManeuver.STRAIGHT -> R.string.projection_widget_navigation_straight
                NavigationManeuver.TURN_LEFT -> R.string.projection_widget_navigation_left
                NavigationManeuver.TURN_RIGHT -> R.string.projection_widget_navigation_right
                NavigationManeuver.SLIGHT_LEFT -> R.string.projection_widget_navigation_slight_left
                NavigationManeuver.SLIGHT_RIGHT -> R.string.projection_widget_navigation_slight_right
                NavigationManeuver.SHARP_LEFT -> R.string.projection_widget_navigation_sharp_left
                NavigationManeuver.SHARP_RIGHT -> R.string.projection_widget_navigation_sharp_right
                NavigationManeuver.U_TURN_LEFT -> R.string.projection_widget_navigation_u_turn_left
                NavigationManeuver.U_TURN_RIGHT -> R.string.projection_widget_navigation_u_turn_right
                NavigationManeuver.KEEP_DIRECTION -> R.string.projection_widget_navigation_continue
                NavigationManeuver.WAYPOINT -> R.string.projection_widget_navigation_waypoint
                NavigationManeuver.DESTINATION -> R.string.projection_widget_navigation_destination
                NavigationManeuver.ENTER_ROUNDABOUT, NavigationManeuver.ENTER_LEFT_ROUNDABOUT ->
                    R.string.projection_widget_navigation_enter_roundabout
                NavigationManeuver.EXIT_ROUNDABOUT, NavigationManeuver.EXIT_LEFT_ROUNDABOUT ->
                    R.string.projection_widget_navigation_exit_roundabout
            })
            return if (guidance.roundaboutExit > 0 && guidance.maneuver in setOf(
                NavigationManeuver.ENTER_ROUNDABOUT, NavigationManeuver.ENTER_LEFT_ROUNDABOUT,
            )) context.getString(R.string.projection_widget_navigation_roundabout_exit, guidance.roundaboutExit) else maneuver
        }

        private fun navigationCaption(context: Context, guidance: NavigationGuidance): String = when (guidance.maneuver) {
            NavigationManeuver.STRAIGHT, NavigationManeuver.TURN_LEFT, NavigationManeuver.TURN_RIGHT,
            NavigationManeuver.SLIGHT_LEFT, NavigationManeuver.SLIGHT_RIGHT,
            NavigationManeuver.SHARP_LEFT, NavigationManeuver.SHARP_RIGHT,
            NavigationManeuver.U_TURN_LEFT, NavigationManeuver.U_TURN_RIGHT, NavigationManeuver.KEEP_DIRECTION -> ""
            NavigationManeuver.ENTER_ROUNDABOUT, NavigationManeuver.ENTER_LEFT_ROUNDABOUT ->
                if (guidance.roundaboutExit > 0) {
                    context.getString(R.string.projection_widget_navigation_exit_number, guidance.roundaboutExit)
                } else navigationText(context, guidance)
            else -> navigationText(context, guidance)
        }

        private fun distanceText(context: Context, meters: Long): CharSequence {
            val text = if (meters < 1_000) {
                context.getString(R.string.projection_widget_distance_meters, meters)
            } else context.getString(R.string.projection_widget_distance_kilometers, meters / 1_000.0)
            return SpannableString(text).apply {
                setSpan(RelativeSizeSpan(0.45f), text.lastIndexOf(' ') + 1, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }

        private fun navigationIcon(maneuver: NavigationManeuver?): Int = when (maneuver) {
            NavigationManeuver.TURN_LEFT -> R.drawable.ic_widget_turn_left
            NavigationManeuver.TURN_RIGHT -> R.drawable.ic_widget_turn_right
            NavigationManeuver.SLIGHT_LEFT -> R.drawable.ic_widget_turn_slight_left
            NavigationManeuver.SLIGHT_RIGHT -> R.drawable.ic_widget_turn_slight_right
            NavigationManeuver.SHARP_LEFT -> R.drawable.ic_widget_turn_sharp_left
            NavigationManeuver.SHARP_RIGHT -> R.drawable.ic_widget_turn_sharp_right
            NavigationManeuver.U_TURN_LEFT -> R.drawable.ic_widget_u_turn_left
            NavigationManeuver.U_TURN_RIGHT -> R.drawable.ic_widget_u_turn_right
            NavigationManeuver.STRAIGHT, NavigationManeuver.KEEP_DIRECTION -> R.drawable.ic_widget_straight
            NavigationManeuver.ENTER_ROUNDABOUT, NavigationManeuver.EXIT_ROUNDABOUT -> R.drawable.ic_widget_roundabout_right
            NavigationManeuver.ENTER_LEFT_ROUNDABOUT, NavigationManeuver.EXIT_LEFT_ROUNDABOUT -> R.drawable.ic_widget_roundabout_left
            NavigationManeuver.DESTINATION, NavigationManeuver.WAYPOINT, null -> R.drawable.ic_widget_place
            NavigationManeuver.CURRENT_POSITION -> R.drawable.ic_widget_my_location
        }

        internal fun canDisconnect(
            state: ProjectionWidgetState,
            phase: ProjectionPhase,
            disconnected: Boolean,
            stopping: Boolean,
        ): Boolean = state.canDisconnect && !disconnected && !stopping && phase != ProjectionPhase.STOPPING &&
            (state.phase == HostConnectionPhase.CONNECTING || phase in setOf(ProjectionPhase.RUNNING, ProjectionPhase.RECOVERING))
    }
}
