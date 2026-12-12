package com.geekplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import com.geekplay.application.ProjectionPhase
import com.geekplay.projection.ConnectionMethodKey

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
    private var checkAutoStartOnResume = false
    private var usbAttachReceiverRegistered = false
    private val usbAttachReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
            if (hostStore.projectionApplication.phase != ProjectionPhase.IDLE) return
            val device = intent.usbDevice() ?: return
            val target = ProjectionDestinationResolver.usb(
                projection = hostStore.settings.currentProduct.projection,
                device = HostUsbDeviceIdentity(
                    vendorId = device.vendorId,
                    productId = device.productId,
                    interfaces = (0 until device.interfaceCount).map { index ->
                        val usbInterface = device.getInterface(index)
                        HostUsbInterfaceIdentity(
                            classCode = usbInterface.interfaceClass,
                            subclassCode = usbInterface.interfaceSubclass,
                            protocolCode = usbInterface.interfaceProtocol,
                        )
                    },
                ),
                registrations = (application as ProjectionHostApplication).protocolRegistrations,
            ) ?: return
            onNewIntent(Intent(intent).putProjectionLaunchTarget(target))
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState?.getBoolean(OPEN_SOFTWARE_UPDATES, false) == true) {
            intent.putExtra(OPEN_SOFTWARE_UPDATES, true)
        }
        val app = application as ProjectionHostApplication
        hostStore = HostStore(
            activity = this,
            composition = app.hostComposition(),
        )
        var launchTarget =
            savedInstanceState?.projectionLaunchTarget()
                ?: intent.projectionLaunchTarget()
        if (launchTarget?.trigger == ProjectionLaunchTrigger.USER_OPEN &&
            hostStore.projectionApplication.phase == ProjectionPhase.IDLE
        ) {
            launchTarget = ProjectionDestinationResolver.launcher(hostStore.settings.currentProduct.projection, app.protocolCatalog)
            setIntent(Intent(intent).putProjectionLaunchTarget(launchTarget))
        }
        checkAutoStartOnResume = savedInstanceState?.getBoolean(CHECK_AUTO_START_ON_RESTORE)
            ?: (launchTarget?.trigger == ProjectionLaunchTrigger.USER_OPEN)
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
        if (launchTarget?.trigger == ProjectionLaunchTrigger.USER_SETTINGS) {
            setIntent(Intent(intent).putProjectionLaunchTarget(launchTarget.copy(trigger = ProjectionLaunchTrigger.USER_OPEN)))
        }
        finishSoftwareUpdateNavigation()
        val usbAttachFilter = IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(usbAttachReceiver, usbAttachFilter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(usbAttachReceiver, usbAttachFilter)
        }
        usbAttachReceiverRegistered = true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val target = intent.projectionLaunchTarget()
        val trigger = target?.trigger
        if (trigger == ProjectionLaunchTrigger.WIRELESS_AUTO_START &&
            (hostStore.headUnitCheckOpen || hostStore.projectionApplication.userDisconnected || pendingLaunchTarget != null ||
                (hostStore.connectionPending && this.intent.projectionLaunchTarget() == target))
        ) return
        if (trigger in setOf(ProjectionLaunchTrigger.USER_START, ProjectionLaunchTrigger.USB_ATTACH)) {
            hostStore.projectionApplication.allowExplicitConnection()
        }
        setIntent(intent)
        val returnTarget = activeProjectionReturnTarget(
            phase = hostStore.projectionApplication.phase,
            activeMethod = hostStore.projectionApplication.activeMethod,
        )
        if (returnTarget != null) {
            hostStore.onNewIntent(
                Intent(intent).putProjectionLaunchTarget(returnTarget),
            )
            return
        }
        if (trigger == ProjectionLaunchTrigger.USER_OPEN) checkAutoStartOnResume = true
        val targetProtocol = target?.methodKey?.protocol
        if (targetProtocol != null && targetProtocol != hostStore.protocolId) {
            if (hostStore.protocolRegistration(targetProtocol) == null) return
            if (trigger == ProjectionLaunchTrigger.USER_OPEN && hostStore.projectionApplication.phase == ProjectionPhase.IDLE) {
                hostStore.onNewIntent(intent)
                return
            }
            pendingLaunchTarget = target
            recreate()
            return
        }
        hostStore.onNewIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (::hostStore.isInitialized) {
            val app = application as ProjectionHostApplication
            app.foregroundHost = this
            hostStore.onResume()
            if (checkAutoStartOnResume) {
                checkAutoStartOnResume = false
                if (canAutoStartFromHome()) {
                    app.wirelessProjectionAutoStartCoordinator.onHostOpened { method ->
                        app.foregroundHost === this && canAutoStartFromHome() &&
                            hostStore.connectionPermissionsGranted(method)
                    }
                }
            }
        }
    }

    override fun onPause() {
        if (::hostStore.isInitialized) hostStore.onPause()
        val hostApplication = application as ProjectionHostApplication
        if (hostApplication.foregroundHost === this) hostApplication.foregroundHost = null
        super.onPause()
    }

    override fun onStop() {
        if (::hostStore.isInitialized) {
            // Android may bring the existing task forward without a new launcher intent.
            checkAutoStartOnResume = canAutoStartFromHome()
            hostStore.onStop()
        }
        super.onStop()
    }

    private fun canAutoStartFromHome(): Boolean =
        !isFinishing && !hostStore.settings.isEditing && !hostStore.connectionPending && !hostStore.headUnitCheckOpen &&
            pendingLaunchTarget == null && hostStore.projectionApplication.phase == ProjectionPhase.IDLE &&
            !hostStore.projectionApplication.userDisconnected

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
        if (usbAttachReceiverRegistered) {
            usbAttachReceiverRegistered = false
            runCatching { unregisterReceiver(usbAttachReceiver) }
        }
        if (::hostStore.isInitialized) hostStore.close()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(OPEN_SOFTWARE_UPDATES, intent.getBooleanExtra(OPEN_SOFTWARE_UPDATES, false))
        outState.putBoolean(CHECK_AUTO_START_ON_RESTORE, ::hostStore.isInitialized &&
            !isChangingConfigurations && canAutoStartFromHome())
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

    internal fun rememberHomeSelection(method: ConnectionMethodKey) {
        setIntent(Intent(intent).putProjectionLaunchTarget(ProjectionLaunchTarget(method, ProjectionLaunchTrigger.USER_OPEN)))
    }

    internal fun openSoftwareUpdates(openSettings: () -> Unit) {
        intent.putExtra(OPEN_SOFTWARE_UPDATES, true)
        openSettings()
        finishSoftwareUpdateNavigation()
    }

    private fun finishSoftwareUpdateNavigation() {
        if (!intent.getBooleanExtra(OPEN_SOFTWARE_UPDATES, false) || !hostStore.settings.isEditing) return
        hostStore.mountedHostUi?.restoreSettingsNavigationDestination("SYSTEM#software-update")
        intent.removeExtra(OPEN_SOFTWARE_UPDATES)
    }

    private companion object {
        const val OPEN_SOFTWARE_UPDATES = "com.geekplay.OPEN_SOFTWARE_UPDATES"
        const val CHECK_AUTO_START_ON_RESTORE = "com.geekplay.CHECK_AUTO_START_ON_RESTORE"
    }

}
