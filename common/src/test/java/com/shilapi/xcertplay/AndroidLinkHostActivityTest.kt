package com.shilapi.xcertplay

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import com.shilapi.xcertplay.androidlink.AndroidLinkFailure
import com.shilapi.xcertplay.androidlink.AndroidLinkFailureKind
import com.shilapi.xcertplay.androidlink.AndroidLinkStatus
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.transport.UsbProjectionDeviceClassifier
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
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
    @Before
    @After
    fun resetWiredMode() {
        AirPlayPersistence.saveWiredEnabled(RuntimeEnvironment.getApplication(), true)
        AirPlayPersistence.saveWiredProjectionMode(
            RuntimeEnvironment.getApplication(),
            WiredProjectionMode.BOTH,
        )
    }

    @Test
    fun carPlayOnlyModeRejectsDirectIccoaLaunch() {
        AirPlayPersistence.saveWiredProjectionMode(
            RuntimeEnvironment.getApplication(),
            WiredProjectionMode.CARPLAY_ONLY,
        )

        val activity = Robolectric.buildActivity(
            AndroidLinkHostActivity::class.java,
            Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                .putExtra(UsbManager.EXTRA_DEVICE, androidPhone()),
        ).create().get()

        assertTrue(activity.isFinishing)
    }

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
        val errorBody = errorText.joinToString("\n")
        assertTrue(errorText.contains(activity.getString(R.string.android_link_connection_failed)))
        assertTrue(errorBody.contains(activity.getString(R.string.android_link_error_certificate_missing)))
        assertFalse(errorBody.contains("protocol", ignoreCase = true))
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
    fun failurePageShowsTypedCodeAndSanitizedTechnicalDetail() {
        val controller = Robolectric.buildActivity(
            AndroidLinkHostActivity::class.java,
            Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                .putExtra(UsbManager.EXTRA_DEVICE, androidPhone()),
        )
        val activity = controller.create().start().resume().visible().get()
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        shadowOf(Looper.getMainLooper()).idle()

        ReflectionHelpers.callInstanceMethod<Unit>(
            activity,
            "onStatus",
            ReflectionHelpers.ClassParameter.from(
                AndroidLinkStatus::class.java,
                AndroidLinkStatus.Authenticating,
            ),
        )
        ReflectionHelpers.callInstanceMethod<Unit>(
            activity,
            "onStatus",
            ReflectionHelpers.ClassParameter.from(
                AndroidLinkStatus::class.java,
                AndroidLinkStatus.Failed(
                    AndroidLinkFailure(
                        kind = AndroidLinkFailureKind.AUTHENTICATION_FAILED,
                        detail = "ICCOA authentication timed out\nwhile waiting for port 57209",
                    ),
                ),
            ),
        )

        val errorText = visibleText(root).joinToString("\n")
        assertTrue(errorText.contains("AUTHENTICATION_FAILED"))
        assertTrue(
            errorText.contains(
                "ICCOA authentication timed out while waiting for port 57209",
            ),
        )
        assertTrue(
            errorText.contains("✓  ${activity.getString(R.string.android_link_step_device)}"),
        )
        assertTrue(
            errorText.contains(
                "!  ${activity.getString(R.string.android_link_step_authentication)}",
            ),
        )
        saveScreenshot(root, "android-link-authentication-detail")
        controller.pause().stop().destroy()
    }

    @Test
    fun failureDetailRedactsSensitiveValuesBeforeDisplay() {
        assertEquals(
            "peer=[address] ip=[ip]",
            sanitizeAndroidLinkFailureDetail(
                "peer=C0:A6:00:29:58:0A ip=192.168.31.71",
            ),
        )
        assertNull(sanitizeAndroidLinkFailureDetail("authentication password=secret"))
        assertNull(sanitizeAndroidLinkFailureDetail(" \n\t "))
        assertFalse(
            sanitizeAndroidLinkFailureDetail("failure id=0123456789abcdef0123456789abcdef")
                .orEmpty()
                .contains("012345"),
        )
    }

    @Test
    fun videoQueueRecoveryRecognizesOnlyH264IdrAccessUnits() {
        assertTrue(
            AndroidLinkMediaRenderer.containsH264Idr(
                byteArrayOf(0, 0, 1, 0x67, 0, 0, 1, 0x65, 1, 2),
            ),
        )
        assertTrue(
            AndroidLinkMediaRenderer.containsH264Idr(
                byteArrayOf(0, 0, 0, 1, 0x65, 1, 2),
            ),
        )
        assertFalse(
            AndroidLinkMediaRenderer.containsH264Idr(
                byteArrayOf(0, 0, 0, 1, 0x41, 1, 2),
            ),
        )
    }

    @Test
    fun aacDecoderConfigMatchesNegotiatedSampleRateAndChannels() {
        assertArrayEquals(
            byteArrayOf(0x11, 0x90.toByte()),
            AndroidLinkMediaRenderer.aacAudioSpecificConfig(48_000, 2),
        )
        assertArrayEquals(
            byteArrayOf(0x12, 0x08),
            AndroidLinkMediaRenderer.aacAudioSpecificConfig(44_100, 1),
        )
    }

    @Test
    fun rendererSessionGenerationInvalidatesQueuedCallbacksOnRetry() {
        val renderer = AndroidLinkMediaRenderer(
            onFirstFrameRendered = {},
            onFailure = { _, _ -> },
        )

        assertTrue(renderer.isCurrentSession(0))
        renderer.onProjectionStopped()
        assertFalse(renderer.isCurrentSession(0))
        assertTrue(renderer.isCurrentSession(1))

        renderer.close()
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

        ReflectionHelpers.callInstanceMethod<Unit>(
            activity,
            "onStatus",
            ReflectionHelpers.ClassParameter.from(
                AndroidLinkStatus::class.java,
                AndroidLinkStatus.Authenticating,
            ),
        )
        ReflectionHelpers.callInstanceMethod<Unit>(
            activity,
            "onStatus",
            ReflectionHelpers.ClassParameter.from(
                AndroidLinkStatus::class.java,
                AndroidLinkStatus.Failed(
                    AndroidLinkFailure(
                        kind = AndroidLinkFailureKind.AUTHENTICATION_FAILED,
                        detail = "ICCOA authentication timed out",
                    ),
                ),
            ),
        )

        val text = visibleText(root).joinToString("\n")
        assertTrue(text.contains(activity.getString(R.string.android_link_connection_failed)))
        assertTrue(text.contains(activity.getString(R.string.app_name)))
        assertTrue(text.contains(activity.getString(R.string.current_connection)))
        assertTrue(text.contains(activity.getString(R.string.android_link_connection_mode)))
        assertTrue(text.contains(activity.getString(R.string.retry_now)))
        assertTrue(text.contains(activity.getString(R.string.back_to_geekplay)))
        assertTrue(text.contains("AUTHENTICATION_FAILED"))
        assertTrue(text.contains("!  ${activity.getString(R.string.android_link_step_authentication)}"))
        assertTrue(hasImageDescription(root, activity.getString(R.string.app_name)))
        val content = root.getChildAt(0) as ViewGroup
        val panel = content.getChildAt(1) as ViewGroup
        val columns = panel.getChildAt(0) as ViewGroup
        assertEquals(3, columns.childCount)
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

    private fun hasImageDescription(root: View, description: String): Boolean {
        if (root is ImageView && root.contentDescription == description) return true
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                if (hasImageDescription(root.getChildAt(index), description)) return true
            }
        }
        return false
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
