package com.geekplay

import android.content.Intent
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.os.Bundle
import android.widget.Button
import android.widget.Switch
import android.widget.TextView
import com.geekplay.application.ProjectionPhase
import com.geekplay.application.ConnectionDiscoveryFailureKind
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = ProjectionHostApplication::class, qualifiers = "w1920dp-h720dp-land-mdpi")
class HomeProtocolSelectionTest {
    @Test
    fun restoringAfterDisablingCarLifeUsesTheCurrentHomeInsteadOfTheOldTarget() {
        val app = RuntimeEnvironment.getApplication() as ProjectionHostApplication
        val initial = CarLifeConnectionMethods.USB
        app.settingsStore.update { it.copy(product = it.product.copy(projection = it.product.projection.withMethod(initial))) }
        val intent = Intent().putProjectionLaunchTarget(ProjectionLaunchTarget(initial, ProjectionLaunchTrigger.USER_OPEN))
        val first = Robolectric.buildActivity(ProjectionHostActivity::class.java, intent).setup()
        val root = requireNotNull(first.get().hostStore.mountedHostUi).root
        descendants(root).single { it.contentDescription == app.getString(com.geekplay.ui.host.R.string.host_ui_open_connection_settings) }.performClick()
        first.get().hostStore.mountedHostUi?.restoreSettingsNavigationDestination("CONNECTION#protocol-carlife")
        val toggle = descendants(root).filterIsInstance<Switch>().single {
            it.contentDescription == app.getString(com.geekplay.ui.host.R.string.host_settings_protocol_enabled, "CarLife")
        }
        (toggle.parent as android.view.View).performClick()
        val saved = Bundle()
        first.pause().saveInstanceState(saved).stop().destroy()

        val restored = Robolectric.buildActivity(ProjectionHostActivity::class.java, intent).setup(saved)
        try {
            val activity = restored.get()
            assertFalse(activity.isFinishing)
            assertEquals(CarPlayConnectionMethods.USB.protocol, activity.hostStore.protocolId)
            assertEquals(CarPlayConnectionMethods.USB.protocol, activity.intent.projectionLaunchTarget()?.methodKey?.protocol)
            assertFalse(activity.hostStore.connectionPending)
            assertEquals(ProjectionPhase.IDLE, app.projectionApplication.phase)
        } finally { restored.pause().stop().destroy() }
    }

    @Test
    fun restoringHomeDoesNotOverwriteANewerSavedConnectionMethod() {
        val app = RuntimeEnvironment.getApplication() as ProjectionHostApplication
        val initial = CarPlayConnectionMethods.USB
        app.settingsStore.update { it.copy(product = it.product.copy(projection = it.product.projection.withMethod(initial))) }
        val intent = Intent().putProjectionLaunchTarget(ProjectionLaunchTarget(initial, ProjectionLaunchTrigger.USER_OPEN))
        val first = Robolectric.buildActivity(ProjectionHostActivity::class.java, intent).setup()
        val saved = Bundle()
        first.pause().saveInstanceState(saved).stop().destroy()
        app.settingsStore.update { it.copy(product = it.product.copy(projection = it.product.projection.withMethod(CarPlayConnectionMethods.WIRELESS))) }
        val restored = Robolectric.buildActivity(ProjectionHostActivity::class.java, intent).setup(saved)
        try {
            assertEquals(CarPlayConnectionMethods.WIRELESS, restored.get().intent.projectionLaunchTarget()?.methodKey)
            assertEquals(CarPlayConnectionMethods.WIRELESS, restored.get().hostStore.settings.draftProduct.projection.methodKeyFor(initial.protocol))
            assertFalse(restored.get().hostStore.connectionPending)
        } finally { restored.pause().stop().destroy() }
    }

    @Test
    fun disablingTheCurrentProtocolReturnsToTheOtherHomeWithoutStartingProjection() {
        for (initial in listOf(CarPlayConnectionMethods.USB, CarLifeConnectionMethods.USB)) {
            val app = RuntimeEnvironment.getApplication() as ProjectionHostApplication
            val document = app.settingsStore.load()
            app.settingsStore.save(document.copy(product = document.product.copy(
                projection = document.product.projection.copy(protocolEnabledOverrides = emptyMap())
                    .withMethod(CarPlayConnectionMethods.USB).withMethod(CarLifeConnectionMethods.USB).withMethod(initial),
            )))
            val controller = Robolectric.buildActivity(ProjectionHostActivity::class.java,
                Intent().putProjectionLaunchTarget(ProjectionLaunchTarget(initial, ProjectionLaunchTrigger.USER_OPEN))).setup()
            try {
                val root = requireNotNull(controller.get().hostStore.mountedHostUi).root
                descendants(root).single { it.contentDescription == app.getString(com.geekplay.ui.host.R.string.host_ui_open_connection_settings) }
                    .performClick()
                controller.get().hostStore.mountedHostUi?.restoreSettingsNavigationDestination("CONNECTION#protocol-${initial.protocol.value}")
                val name = if (initial.protocol == CarPlayConnectionMethods.USB.protocol) "CarPlay" else "CarLife"
                val toggle = descendants(root).filterIsInstance<Switch>().single {
                    it.contentDescription == app.getString(com.geekplay.ui.host.R.string.host_settings_protocol_enabled, name)
                }
                (toggle.parent as android.view.View).performClick()
                root.findViewById<android.view.View>(com.geekplay.ui.host.R.id.host_settings_back).performClick()
                shadowOf(android.os.Looper.getMainLooper()).idle()

                val current = controller.get()
                val other = if (name == "CarPlay") CarLifeConnectionMethods.USB.protocol else CarPlayConnectionMethods.USB.protocol
                assertEquals(other, current.hostStore.settings.currentProduct.projection.selectedProtocol)
                assertEquals(other, current.hostStore.protocolId)
                assertFalse(current.hostStore.settings.isEditing)
                assertFalse(current.hostStore.connectionPending)
                assertEquals(ProjectionPhase.IDLE, app.projectionApplication.phase)
                val caption = if (name == "CarPlay") "CarLife" else "CarPlay"
                assertTrue(descendants(requireNotNull(current.hostStore.mountedHostUi).root).filterIsInstance<TextView>()
                    .any { it.isShown && it.text == caption })
            } finally { controller.pause().stop().destroy() }
        }
    }

    @Test
    fun bothProtocolsOffKeepSettingsAccessibleAndReenablingRestoresTheHome() {
        val app = RuntimeEnvironment.getApplication() as ProjectionHostApplication
        val document = app.settingsStore.load()
        val allOff = document.product.projection.copy(protocolEnabledOverrides = emptyMap())
            .withProtocolEnabled(CarPlayConnectionMethods.USB.protocol, false)
            .withProtocolEnabled(CarLifeConnectionMethods.USB.protocol, false)
        app.settingsStore.save(document.copy(product = document.product.copy(projection = allOff)))
        val target = ProjectionDestinationResolver.launcher(allOff, app.protocolCatalog)
        val controller = Robolectric.buildActivity(ProjectionHostActivity::class.java,
            Intent().putProjectionLaunchTarget(target)).setup()
        try {
            val root = requireNotNull(controller.get().hostStore.mountedHostUi).root
            assertTrue(descendants(root).filterIsInstance<TextView>().any {
                it.isShown && it.text == app.getString(com.geekplay.ui.host.R.string.host_ui_projection_disabled)
            })
            assertFalse(controller.get().hostStore.connectionPending)
            descendants(root).single { it.contentDescription == app.getString(com.geekplay.ui.host.R.string.host_ui_open_connection_settings) }
                .performClick()
            assertTrue(controller.get().hostStore.settings.isEditing)
            controller.get().hostStore.mountedHostUi?.restoreSettingsNavigationDestination("CONNECTION#protocol-carplay")
            val toggle = descendants(root).filterIsInstance<Switch>().single {
                it.contentDescription == app.getString(com.geekplay.ui.host.R.string.host_settings_protocol_enabled, "CarPlay")
            }
            (toggle.parent as android.view.View).performClick()
            root.findViewById<android.view.View>(com.geekplay.ui.host.R.id.host_settings_back).performClick()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            val current = controller.get()
            assertEquals(CarPlayConnectionMethods.USB.protocol, current.hostStore.settings.currentProduct.projection.selectedProtocol)
            assertFalse(current.hostStore.connectionPending)
            assertEquals(ProjectionPhase.IDLE, app.projectionApplication.phase)
            assertTrue(descendants(requireNotNull(current.hostStore.mountedHostUi).root).filterIsInstance<TextView>()
                .any { it.isShown && it.text == "CarPlay" })
        } finally { controller.pause().stop().destroy() }
    }

    @Test
    fun returningFromBluetoothSettingsRefreshesCarPlayWhileKeepingTheCarLifeCoordinator() {
        val app = RuntimeEnvironment.getApplication() as ProjectionHostApplication
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH, Manifest.permission.BLUETOOTH_ADMIN,
            Manifest.permission.ACCESS_FINE_LOCATION)
        @Suppress("DEPRECATION")
        val bluetooth = shadowOf(requireNotNull(BluetoothAdapter.getDefaultAdapter()))
        bluetooth.setEnabled(false)
        val initial = CarLifeConnectionMethods.USB
        val document = app.settingsStore.load()
        app.settingsStore.save(document.copy(product = document.product.copy(
            projection = document.product.projection.withMethod(initial),
        )))
        val controller = Robolectric.buildActivity(ProjectionHostActivity::class.java,
            Intent().putProjectionLaunchTarget(ProjectionLaunchTarget(initial, ProjectionLaunchTrigger.USER_OPEN))).setup()
        try {
            val activity = controller.get()
            val store = activity.hostStore
            val shell = requireNotNull(store.mountedHostUi)
            shell.root.findViewWithTag<Button>(CarPlayConnectionMethods.WIRELESS.protocol.value).performClick()
            awaitDiscovery {
                app.connectionDiscoveryController.snapshot(CarPlayConnectionMethods.WIRELESS)?.let {
                    !it.refreshing && it.failure?.kind == ConnectionDiscoveryFailureKind.SETUP_REQUIRED
                } == true
            }
            controller.pause()
            bluetooth.setEnabled(true)
            controller.resume()
            awaitDiscovery {
                app.connectionDiscoveryController.snapshot(CarPlayConnectionMethods.WIRELESS)?.let {
                    !it.refreshing && it.failure == null
                } == true
            }
            assertFalse(activity.isDestroyed)
            assertSame(shell, store.mountedHostUi)
            assertEquals(initial.protocol, store.protocolId)
            assertEquals(CarPlayConnectionMethods.WIRELESS.protocol, store.settings.currentProduct.projection.selectedProtocol)
            assertEquals(ProjectionPhase.IDLE, app.projectionApplication.phase)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun selectingAHomeProtocolKeepsTheActivityStoreAndShellWithoutStartingAConnection() {
        for (initial in listOf(CarPlayConnectionMethods.USB, CarLifeConnectionMethods.USB)) {
            val app = RuntimeEnvironment.getApplication() as ProjectionHostApplication
            val document = app.settingsStore.load()
            app.settingsStore.save(document.copy(product = document.product.copy(
                projection = document.product.projection.withMethod(initial),
            )))
            val controller = Robolectric.buildActivity(ProjectionHostActivity::class.java,
                Intent().putProjectionLaunchTarget(ProjectionLaunchTarget(initial, ProjectionLaunchTrigger.USER_OPEN))).setup()
            val activity = controller.get()
            val store = activity.hostStore
            val shell = requireNotNull(store.mountedHostUi)
            try {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                val other: ConnectionMethodKey = if (initial.protocol == CarPlayConnectionMethods.USB.protocol) {
                    CarLifeConnectionMethods.USB
                } else CarPlayConnectionMethods.USB
                val methods = store.settings.currentProduct.projection.selectedMethodByProtocol
                for (choice in listOf(other, initial, other, initial, other)) {
                    val button = requireNotNull(shell.root.findViewWithTag<Button>(choice.protocol.value))
                    assertTrue(button.isEnabled)
                    button.performClick()
                    shadowOf(android.os.Looper.getMainLooper()).idle()
                    assertFalse("Home selection must not recreate the Activity", activity.isDestroyed)
                    assertSame(store, activity.hostStore)
                    assertSame(shell, store.mountedHostUi)
                    assertEquals(choice.protocol, store.settings.currentProduct.projection.selectedProtocol)
                    assertEquals(methods, store.settings.currentProduct.projection.selectedMethodByProtocol)
                    assertEquals(initial.protocol, store.protocolId)
                    assertEquals(ProjectionPhase.IDLE, app.projectionApplication.phase)
                }
                val remembered = ProjectionLaunchTarget(store.settings.currentProduct.projection.methodKeyFor(other.protocol),
                    ProjectionLaunchTrigger.USER_OPEN)
                assertEquals(remembered, activity.intent.projectionLaunchTarget())
                controller.newIntent(Intent().putProjectionLaunchTarget(remembered))
                shadowOf(android.os.Looper.getMainLooper()).idle()
                assertFalse(activity.isDestroyed)
                assertSame(shell, store.mountedHostUi)
                val saved = Bundle()
                controller.saveInstanceState(saved)
                assertEquals(remembered, saved.projectionLaunchTarget())
            } finally {
                controller.pause().stop().destroy()
            }
        }
    }

    @Test
    fun openingSettingsAfterPreviewActivatesTheSelectedProtocolWithoutStartingIt() {
        for (initial in listOf(CarPlayConnectionMethods.USB, CarLifeConnectionMethods.USB)) {
            val app = RuntimeEnvironment.getApplication() as ProjectionHostApplication
            val document = app.settingsStore.load()
            app.settingsStore.save(document.copy(product = document.product.copy(
                projection = document.product.projection.withMethod(initial),
            )))
            val controller = Robolectric.buildActivity(ProjectionHostActivity::class.java,
                Intent().putProjectionLaunchTarget(ProjectionLaunchTarget(initial, ProjectionLaunchTrigger.USER_OPEN))).setup()
            try {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                val other = if (initial.protocol == CarPlayConnectionMethods.USB.protocol) {
                    CarLifeConnectionMethods.USB.protocol
                } else CarPlayConnectionMethods.USB.protocol
                val root = requireNotNull(controller.get().hostStore.mountedHostUi).root
                root.findViewWithTag<Button>(other.value).performClick()
                val openSettings = descendants(root).first {
                    it.contentDescription == app.getString(com.geekplay.ui.host.R.string.host_ui_open_connection_settings)
                }
                openSettings.performClick()
                shadowOf(android.os.Looper.getMainLooper()).idle()
                val current = controller.get()
                assertEquals(other, current.hostStore.protocolId)
                assertTrue(current.hostStore.settings.isEditing)
                assertEquals(ProjectionLaunchTrigger.USER_OPEN, current.intent.projectionLaunchTarget()?.trigger)
                assertEquals(ProjectionPhase.IDLE, app.projectionApplication.phase)
            } finally {
                controller.pause().stop().destroy()
            }
        }
    }

    private fun descendants(view: android.view.View): Sequence<android.view.View> = sequence {
        yield(view)
        if (view is android.view.ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }

    private fun awaitDiscovery(condition: () -> Boolean) {
        val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(6)
        while (System.nanoTime() < deadline) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        assertTrue("Discovery did not reflect the Bluetooth state after returning to the home", condition())
    }
}
