package com.shilapi.xcertplay

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.shilapi.xcertplay.androidlink.AndroidLinkStatus
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.transport.UsbProjectionDeviceClassifier
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class AndroidLinkHostActivityTest {
    @Test
    fun recognizedAndroidShowsTypedCertificateFailureWithoutProtocolPrompt() {
        val controller = Robolectric.buildActivity(
            AndroidLinkHostActivity::class.java,
            Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                .putExtra(UsbManager.EXTRA_DEVICE, androidPhone()),
        )
        val activity = controller.create().start().resume().visible().get()
        val root = activity.findViewById<ViewGroup>(android.R.id.content)

        shadowOf(Looper.getMainLooper()).idle()

        val errorText = visibleText(root)
        assertTrue(errorText.contains(activity.getString(R.string.android_link_connection_failed)))
        assertTrue(errorText.contains(activity.getString(R.string.android_link_error_certificate_missing)))
        assertTrue(errorText.none { it.contains("protocol", ignoreCase = true) })
        saveScreenshot(root, "android-link-certificate-missing")

        ReflectionHelpers.callInstanceMethod<Unit>(
            activity,
            "onStatus",
            ReflectionHelpers.ClassParameter.from(
                AndroidLinkStatus::class.java,
                AndroidLinkStatus.WaitingForPhoneConfirmation,
            ),
        )
        assertTrue(
            visibleText(root).contains(activity.getString(R.string.android_link_waiting_phone)),
        )
        saveScreenshot(root, "android-link-waiting-phone")
        controller.pause().stop().destroy()
    }

    @Test
    @Config(sdk = [28], qualifiers = "w800dp-h480dp-land")
    fun compactConnectionPageKeepsAllTextAndActionsVisible() {
        val controller = Robolectric.buildActivity(
            AndroidLinkHostActivity::class.java,
            Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                .putExtra(UsbManager.EXTRA_DEVICE, androidPhone()),
        )
        val activity = controller.create().start().resume().visible().get()
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        shadowOf(Looper.getMainLooper()).idle()

        val text = visibleText(root)
        assertTrue(text.contains(activity.getString(R.string.android_link_connection_failed)))
        assertTrue(text.contains(activity.getString(R.string.android_link_return_home)))
        saveScreenshot(root, "android-link-compact-error")
        controller.pause().stop().destroy()
    }

    private fun androidPhone(): UsbDevice {
        val device = Shadow.newInstanceOf(UsbDevice::class.java)
        ReflectionHelpers.setField(device, "mName", "test-android-phone")
        ReflectionHelpers.setField(
            device,
            "mVendorId",
            UsbProjectionDeviceClassifier.XIAOMI_VENDOR_ID,
        )
        ReflectionHelpers.setField(device, "mProductId", 0xff48)
        return device
    }

    private fun visibleText(root: View): List<String> {
        val output = mutableListOf<String>()
        fun visit(view: View) {
            if (view.visibility != View.VISIBLE) return
            if (view is TextView) output += view.text.toString()
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) visit(view.getChildAt(index))
            }
        }
        visit(root)
        return output
    }

    private fun saveScreenshot(root: View, name: String) {
        val width = root.resources.displayMetrics.widthPixels
        val height = root.resources.displayMetrics.heightPixels
        root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, width, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val output = File("build/reports/$name.png")
        output.parentFile?.mkdirs()
        output.outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }
}
