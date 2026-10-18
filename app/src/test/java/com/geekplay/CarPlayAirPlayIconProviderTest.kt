package com.geekplay

import android.graphics.Bitmap
import com.geekplay.protocol.carplay.CarPlayAssetPersistence
import java.io.ByteArrayOutputStream
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarPlayAirPlayIconProviderTest {
    private val context = RuntimeEnvironment.getApplication().applicationContext

    @After
    fun clearCustomArtwork() {
        CarPlayAssetPersistence.clearCustomIcon(context)
    }

    @Test
    fun invalidCustomArtworkIsRemovedAndPackagedArtworkIsUsed() {
        CarPlayAssetPersistence.saveCustomIcon(context, byteArrayOf(1, 2, 3))
        val packaged = png(32)
        val provider = CarPlayAirPlayIconProvider(context, packagedBytes = { packaged })

        val icon = provider.load()

        assertEquals(32, icon.widthPixels)
        assertEquals(32, icon.heightPixels)
        assertNull(CarPlayAssetPersistence.loadCustomIconFile(context))
    }

    @Test
    fun oversizedCustomArtworkIsOptimizedAndPersistedOnce() {
        val custom = png(256)
        CarPlayAssetPersistence.saveCustomIcon(context, custom)
        val provider = CarPlayAirPlayIconProvider(
            context,
            packagedBytes = { png(32) },
        )

        val icon = provider.load()
        val persisted =
            requireNotNull(CarPlayAssetPersistence.loadCustomIconFile(context)).readBytes()

        assertEquals(180, icon.widthPixels)
        assertEquals(180, icon.heightPixels)
        assertTrue(!icon.data.contentEquals(custom))
        assertArrayEquals(icon.data, persisted)
    }

    private fun png(side: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        return try {
            ByteArrayOutputStream().use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                output.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }
}
