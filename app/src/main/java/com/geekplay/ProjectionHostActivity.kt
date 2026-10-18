package com.geekplay

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity

/**
 * Canonical Android host lifecycle.
 *
 * Protocol integrations run behind coordinators and host-presentation registrations. The Activity
 * owns only Android lifecycle dispatch; it does not implement protocol transport or presentation.
 */
class ProjectionHostActivity : ComponentActivity() {
    internal lateinit var hostStore: HostStore
        private set
    private var pendingLaunchTarget: ProjectionLaunchTarget? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hostStore = HostStore(
            activity = this,
            composition =
                (application as ProjectionHostApplication).hostComposition(),
        )
        val launchTarget =
            savedInstanceState?.projectionLaunchTarget()
                ?: intent.projectionLaunchTarget()
        val protocolId = launchTarget?.methodKey?.protocol
            ?: hostStore.settings.currentProduct.projection.selectedProtocol
        val registration = hostStore.protocolRegistrations.registration(protocolId)
            ?: run {
                finish()
                return
            }
        hostStore.mount(registration.createCoordinator(this))
        hostStore.onCreate(
            launchTarget?.let {
                Intent(intent).putProjectionLaunchTarget(it)
            } ?: intent,
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val returnTarget = activeProjectionReturnTarget(
            phase = hostStore.projectionApplication.phase,
            activeMethod = hostStore.projectionApplication.activeMethod,
            recoveryState = hostStore.projectionApplication.recoveryState,
        )
        if (returnTarget != null) {
            hostStore.onNewIntent(
                Intent(intent).putProjectionLaunchTarget(returnTarget),
            )
            return
        }
        val targetProtocol = intent.projectionLaunchTarget()?.methodKey?.protocol
        if (targetProtocol != null && targetProtocol != hostStore.protocolId) {
            if (hostStore.protocolRegistrations.registration(targetProtocol) == null) return
            recreate()
            return
        }
        hostStore.onNewIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (::hostStore.isInitialized) hostStore.onResume()
    }

    override fun onStop() {
        if (::hostStore.isInitialized) hostStore.onStop()
        super.onStop()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::hostStore.isInitialized) hostStore.onConfigurationChanged(newConfig)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (::hostStore.isInitialized) hostStore.onWindowFocusChanged(hasFocus)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        (::hostStore.isInitialized && hostStore.onKeyDown(keyCode, event)) ||
            super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        (::hostStore.isInitialized && hostStore.onKeyUp(keyCode, event)) ||
            super.onKeyUp(keyCode, event)

    override fun onDestroy() {
        if (::hostStore.isInitialized) hostStore.close()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pendingLaunchTarget
            ?.let(outState::putProjectionLaunchTarget)
            ?: intent.projectionLaunchTarget()
                ?.let(outState::putProjectionLaunchTarget)
        super.onSaveInstanceState(outState)
    }

    internal fun switchProtocol(target: ProjectionLaunchTarget) {
        requireNotNull(
            hostStore.protocolRegistrations.registration(target.methodKey.protocol),
        ) {
            "Unregistered host protocol: ${target.methodKey.protocol.value}"
        }
        setIntent(
            Intent(intent)
                .setClass(this, ProjectionHostActivity::class.java)
                .putProjectionLaunchTarget(target),
        )
        pendingLaunchTarget = target
        recreate()
    }
}
