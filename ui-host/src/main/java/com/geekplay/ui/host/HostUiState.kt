package com.geekplay.ui.host

import com.geekplay.projection.RequiredUserAction

internal fun HostUiState.connectionHelpResource(): Int =
    connection.problem?.requiredAction?.let(RequiredUserAction::helpResource)
        ?: when {
        connection.retryAvailable -> R.string.host_ui_manual_retry_help
        connection.phase == HostConnectionPhase.FAILED -> R.string.host_ui_attention_help
        else -> R.string.host_ui_connection_help
        }

private fun RequiredUserAction.helpResource(): Int =
    when (this) {
        RequiredUserAction.UNLOCK_PHONE -> R.string.host_ui_action_unlock_phone
        RequiredUserAction.ENABLE_BLUETOOTH -> R.string.host_ui_action_enable_bluetooth
        RequiredUserAction.ENABLE_WIFI -> R.string.host_ui_action_enable_wifi
        RequiredUserAction.GRANT_PERMISSION -> R.string.host_ui_action_grant_permission
        RequiredUserAction.CONNECT_CABLE -> R.string.host_ui_action_connect_cable
        RequiredUserAction.OPEN_PHONE_APP -> R.string.host_ui_action_open_phone_app
        RequiredUserAction.ACCEPT_ON_PHONE -> R.string.host_ui_action_accept_on_phone
        RequiredUserAction.SELECT_DEVICE -> R.string.host_ui_select_device_description
        RequiredUserAction.RETRY -> R.string.host_ui_manual_retry_help
        RequiredUserAction.RESTART_APP -> R.string.host_ui_action_restart_app
        RequiredUserAction.REPAIR_PROJECTION_CONTROLLER ->
            R.string.host_ui_action_repair_controller
    }

data class HostUiVisibility(
    val gestureLayer: Boolean,
    val logs: Boolean,
    val stage: Boolean,
    val returnButton: Boolean,
    val settings: Boolean,
    val safeAreaEditor: Boolean,
) {
    companion object {
        fun resolve(state: HostUiState): HostUiVisibility {
            val modalOpen = state.settingsOpen || state.safeAreaEditorOpen
            return HostUiVisibility(
                gestureLayer = state.showsProjection,
                logs = state.debugLogsEnabled && !modalOpen && state.connection.displayRecovery == null,
                stage = !modalOpen && !state.showsProjection,
                returnButton = state.showsProjection &&
                    state.returnMethod == com.geekplay.configuration.ProjectionReturnMethod.SCREEN_BUTTON,
                settings = modalOpen,
                safeAreaEditor = state.safeAreaEditorOpen,
            )
        }
    }
}
