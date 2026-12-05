package com.geekplay.ui.host

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.geekplay.ui.geekplay.geekPlayHostPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28])
class HostDiagnosticReportDialogTest {
    @Test
    fun requiresSymptomsAllowsMissingEmailAndKeepsTheDraftAfterFailure() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val submissions = mutableListOf<Pair<String, String?>>()
        var complete: ((String?) -> Unit)? = null
        val dialog = showHostDiagnosticReport(activity, geekPlayHostPalette(dark = false), "Rendered log line", false, onBack = {}) { description, email, callback ->
            submissions += description to email
            complete = callback
        }
        try {
            val root = dialog.window!!.decorView
            fun button(id: Int) = root.walk().filterIsInstance<Button>().single { it.text == activity.getString(id) }
            fun input(label: Int) = root.walk().filterIsInstance<EditText>().single { it.contentDescription == activity.getString(label) }
            val description = input(R.string.host_report_description)
            val email = input(R.string.host_report_email)
            val submit = button(R.string.host_report_submit)
            assertFalse(submit.isEnabled)
            description.setText("  Audio stutters during prompts  ")
            assertTrue(submit.isEnabled)
            email.setText("invalid")
            submit.performClick()
            assertNotNull(email.error)
            assertTrue(submissions.isEmpty())
            email.setText("")
            assertNull(email.error)
            val log = root.walk().filterIsInstance<TextView>().single { it.text == "Rendered log line" }
            assertFalse(log.isShown)
            button(R.string.host_settings_view).performClick()
            assertTrue(log.isShown)
            submit.performClick()
            assertEquals(listOf("Audio stutters during prompts" to null), submissions)
            assertFalse(submit.isEnabled)
            requireNotNull(complete)(null)
            assertEquals("  Audio stutters during prompts  ", description.text.toString())
            assertTrue(submit.isEnabled)
            submit.performClick()
            requireNotNull(complete)("GP-ABCDEF0123456789")
            assertTrue(root.walk().filterIsInstance<TextView>().any {
                it.text.toString() == activity.getString(R.string.host_report_number, "GP-ABCDEF0123456789")
            })
        } finally {
            dialog.dismiss()
        }
    }

    private fun View.walk(): Sequence<View> = sequence {
        yield(this@walk)
        if (this@walk is ViewGroup) for (i in 0 until childCount) yieldAll(getChildAt(i).walk())
    }
}
