package com.geekplay

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import com.geekplay.application.ProjectionApplication
import com.geekplay.application.ProjectionPhase
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.ui.host.HostConnectionPhase
import com.geekplay.ui.host.HostConnectionStep
import com.geekplay.ui.host.HostUiState

internal data class ProjectionWidgetState(
    val phase: HostConnectionPhase? = null,
    val identity: String = "",
    val methodKind: ConnectionMethodKind? = null,
    val detail: String = "",
    val canReturn: Boolean = false,
    val canDisconnect: Boolean = false,
    val step: HostConnectionStep? = null,
)

internal fun projectionWidgetState(ui: HostUiState): ProjectionWidgetState {
    val connection = ui.connection
    val method = connection.activeMethod
        ?: ui.projection.methodKeyOrNull(ui.projection.selectedProtocol)
    val capability = method?.let(connection::capability)
    return ProjectionWidgetState(
        phase = connection.phase,
        identity = capability?.connectionDisplayName.orEmpty(),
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

        internal fun publish(context: Context, ui: HostUiState) = publishState(context, projectionWidgetState(ui))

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

        private fun publishState(context: Context, next: ProjectionWidgetState) {
            if (currentState == next) return
            currentState = next
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, ProjectionWidgetProvider::class.java))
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
                busy -> R.string.projection_widget_busy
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
                setViewVisibility(R.id.projection_widget_identity, if (state.identity.isEmpty()) View.GONE else View.VISIBLE)
                setTextViewText(R.id.projection_widget_detail, detail)
                setTextViewText(R.id.projection_widget_primary_label, primary)
                setContentDescription(R.id.projection_widget_primary, primary)
                setBoolean(R.id.projection_widget_primary, "setEnabled", !busy)
                setOnClickPendingIntent(R.id.projection_widget_primary, open)
                val secondary = context.getString(if (state.phase == HostConnectionPhase.CONNECTING) {
                    R.string.projection_widget_cancel
                } else R.string.projection_widget_disconnect)
                setTextViewText(R.id.projection_widget_disconnect, secondary)
                setContentDescription(R.id.projection_widget_disconnect, secondary)
                setViewVisibility(R.id.projection_widget_disconnect, if (state.canDisconnect && !busy) View.VISIBLE else View.INVISIBLE)
                setOnClickPendingIntent(R.id.projection_widget_disconnect, disconnect)
            }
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
