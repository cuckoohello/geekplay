package com.geekplay

import android.app.Activity
import android.app.AlertDialog
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ApplicationExitConfirmationControllerTest {
    private val activity =
        Robolectric.buildActivity(Activity::class.java).setup().get()

    @Test
    fun confirmationIsSuppressedWhileExitCannotStartAndWhileAlreadyVisible() {
        var canShow = false
        var confirmations = 0
        val controller = ApplicationExitConfirmationController(
            context = activity,
            canShow = { canShow },
            onConfirm = { confirmations += 1 },
        )

        controller.show()
        assertTrue(ShadowDialog.getShownDialogs().isEmpty())

        canShow = true
        controller.show()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        controller.show()

        assertEquals(1, ShadowDialog.getShownDialogs().size)
        assertSame(dialog, ShadowAlertDialog.getLatestAlertDialog())
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, confirmations)
        controller.close()
    }

    @Test
    fun closeDismissesTheOwnedDialog() {
        val controller = ApplicationExitConfirmationController(
            context = activity,
            canShow = { true },
            onConfirm = {},
        )
        controller.show()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertTrue(dialog.isShowing)

        controller.close()

        assertFalse(dialog.isShowing)
    }
}
