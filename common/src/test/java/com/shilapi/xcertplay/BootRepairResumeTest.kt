package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import com.shilapi.xcertplay.system.E01GocRepairStage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class BootRepairResumeTest {
    private val context
        get() = RuntimeEnvironment.getApplication().applicationContext

    @Before
    fun setUp() {
        installGkuiSystemApp(context)
        context.getSharedPreferences(GOC_PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        AirPlayPersistence.saveAutoStartOnBoot(context, false)
    }

    @After
    fun tearDown() {
        context.getSharedPreferences(GOC_PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        removeGkuiSystemApp(context)
    }

    @Test
    fun pendingRepairReconnectOverridesTheNormalBootPreference() {
        context.getSharedPreferences(GOC_PREFERENCES, Context.MODE_PRIVATE).edit()
            .putString("repair_stage", E01GocRepairStage.REBOOTING.name)
            .putString("repair_bluetooth_address", "AA:BB:CC:DD:EE:01")
            .putBoolean("repair_reconnect_pending", true)
            .commit()

        BootReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))

        val launched = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals(E01GocRepairActivity::class.java.name, launched.component?.className)
        assertEquals(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP,
            launched.flags,
        )
    }

    @Test
    fun bootDoesNothingWithoutPendingRepairOrAutoStart() {
        BootReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))

        assertNull(shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity)
    }

    @Test
    fun nonGkuiBootDiscardsStaleRepairWithoutLaunchingIt() {
        removeGkuiSystemApp(context)
        context.getSharedPreferences(GOC_PREFERENCES, Context.MODE_PRIVATE).edit()
            .putString("repair_stage", E01GocRepairStage.REBOOTING.name)
            .putBoolean("repair_reconnect_pending", true)
            .commit()

        BootReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))

        assertNull(shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity)
        assertEquals(
            false,
            context.getSharedPreferences(GOC_PREFERENCES, Context.MODE_PRIVATE)
                .getBoolean("repair_reconnect_pending", false),
        )
    }

    private companion object {
        const val GOC_PREFERENCES = "e01_goc_firmware"
    }
}
