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
        if (savedInstanceState == null && launchTarget?.trigger in setOf(
            ProjectionLaunchTrigger.USER_START, ProjectionLaunchTrigger.USB_ATTACH,
        )) hostStore.projectionApplication.allowExplicitConnection()
        val protocolId = launchTarget?.methodKey?.protocol
            ?: hostStore.settings.currentProduct.projection.selectedProtocol
        val registration = hostStore.protocolRegistration(protocolId)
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
        val trigger = intent.projectionLaunchTarget()?.trigger
        if (trigger == ProjectionLaunchTrigger.WIRELESS_AUTO_START &&
            hostStore.projectionApplication.userDisconnected) return
        if (trigger in setOf(ProjectionLaunchTrigger.USER_START, ProjectionLaunchTrigger.USB_ATTACH)) {
            hostStore.projectionApplication.allowExplicitConnection()
        }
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
            if (hostStore.protocolRegistration(targetProtocol) == null) return
            pendingLaunchTarget = intent.projectionLaunchTarget()
            recreate()
            return
        }
        hostStore.onNewIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (::hostStore.isInitialized) {
            (application as ProjectionHostApplication).foregroundHost = this
            hostStore.onResume()
        }
    }

    override fun onPause() {
        val hostApplication = application as ProjectionHostApplication
        if (hostApplication.foregroundHost === this) hostApplication.foregroundHost = null
        super.onPause()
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

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val handled =
            (::hostStore.isInitialized && hostStore.onKeyUp(keyCode, event)) ||
                super.onKeyUp(keyCode, event)
        if (::hostStore.isInitialized) hostStore.refreshHostUiAfterVolumeKey(keyCode)
        return handled
    }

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
            hostStore.protocolRegistration(target.methodKey.protocol),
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
