package com.geekplay.ui.host
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProjectionProblem
import com.geekplay.projection.ProjectionProblemCategory
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.RequiredUserAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostUiStateTest {
    @Test
    fun typedRequiredActionOverridesGenericProtocolHelp() {
        val state = HostUiState(
            connection = HostConnectionUiState(
                status = "Permission denied",
                phase = HostConnectionPhase.FAILED,
                problem = ProjectionProblem(
                    protocolId = ProtocolId("carplay"),
                    category = ProjectionProblemCategory.PERMISSION,
                    diagnosticCode = "usb.permission-denied",
                    requiredAction = RequiredUserAction.GRANT_PERMISSION,
                    retryable = true,
                ),
            ),
            settingsOpen = false,
            safeAreaEditorOpen = false,
            debugLogsEnabled = false,
            projection = testProjectionSettings(),
        )

        assertEquals(R.string.host_ui_action_grant_permission, state.connectionHelpResource())
    }

    @Test
    fun disconnectedStateShowsStageAndSettings() {
        val visibility = HostUiVisibility.resolve(state())

        assertFalse(visibility.gestureLayer)
        assertTrue(visibility.stage)
        assertFalse(visibility.returnButton)
        assertFalse(visibility.logs)
        assertFalse(visibility.settings)
        assertFalse(visibility.safeAreaEditor)
    }

    @Test
    fun activeProjectionKeepsAReturnEntry() {
        val visibility = HostUiVisibility.resolve(
            state(connectionPhase = HostConnectionPhase.CONNECTED),
        )

        assertTrue(visibility.gestureLayer)
        assertFalse(visibility.stage)
        assertTrue(visibility.returnButton)
    }

    @Test
    fun activeSessionCanShowTheConnectionPageWithoutExposingProjectionInput() {
        val visibility = HostUiVisibility.resolve(state(connectionPhase = HostConnectionPhase.CONNECTED)
            .copy(connectionStatusOpen = true))
        assertTrue(visibility.stage)
        assertFalse(visibility.gestureLayer)
        assertFalse(visibility.returnButton)
        assertFalse(visibility.settings)
    }

    @Test
    fun debugLogsKeepTheHomeUnderneathSoCollapsingRevealsTheConnectionActions() {
        val visibility = HostUiVisibility.resolve(state(debugLogsEnabled = true))

        assertTrue(visibility.logs)
        assertTrue(visibility.stage)
        assertFalse(visibility.returnButton)
    }

    @Test
    fun settingsAdapterOwnsItsEditorModal() {
        val settings = HostUiVisibility.resolve(state(settingsOpen = true))
        val editor = HostUiVisibility.resolve(
            state(settingsOpen = true, safeAreaEditorOpen = true),
        )

        assertTrue(settings.settings)
        assertFalse(settings.safeAreaEditor)
        assertFalse(settings.gestureLayer)
        assertTrue(editor.settings)
        assertTrue(editor.safeAreaEditor)
        assertFalse(editor.gestureLayer)
    }

    @Test
    fun genericFallbackHelpDoesNotGuessProtocolInstructions() {
        assertEquals(R.string.host_ui_connection_help, state().connectionHelpResource())
    }

    @Test
    fun effectiveCandidateIsExactMethodScopedAndAutoSelectsOnlyOneOffer() {
        val method = ConnectionMethodKey(
            ProtocolId("future"),
            ConnectionMethodId("wireless"),
        )
        val other = ConnectionMethodKey(
            ProtocolId("future"),
            ConnectionMethodId("other-wireless"),
        )
        val candidate = HostWirelessProjectionCandidate(
            id = "phone",
            name = "Phone",
            detail = "Paired",
            methodKey = method,
        )
        val discovery = HostConnectionDiscoveryUiState(
            candidates = listOf(
                candidate,
                candidate.copy(id = "other", methodKey = other),
            ),
            selectedCandidateIds = mapOf(method to "stale"),
        )

        assertEquals(listOf(candidate), discovery.candidates(method))
        assertEquals(candidate.id, discovery.effectiveCandidateId(method))
        assertEquals("other", discovery.effectiveCandidateId(other))
        assertNull(
            discovery.copy(
                candidates = discovery.candidates + candidate.copy(id = "second"),
            ).effectiveCandidateId(method),
        )
    }

    private fun state(
        settingsOpen: Boolean = false,
        safeAreaEditorOpen: Boolean = false,
        debugLogsEnabled: Boolean = false,
        connectionPhase: HostConnectionPhase = HostConnectionPhase.IDLE,
    ): HostUiState = HostUiState(
        connection = HostConnectionUiState(
            phase = connectionPhase,
            status = "Waiting",
            capabilities = listOf(
                testHostConnectionCapability(
                    protocol = ProtocolId("carplay"),
                    kind = ConnectionMethodKind.WIRELESS,
                    available = true,
                    methodKey = ConnectionMethodKey(
                        ProtocolId("carplay"),
                        ConnectionMethodId("bluetooth-bootstrap"),
                    ),
                ),
            ),
        ),
        settingsOpen = settingsOpen,
        safeAreaEditorOpen = safeAreaEditorOpen,
        debugLogsEnabled = debugLogsEnabled,
        projection = testProjectionSettings(),
    )
}
