package com.geekplay.protocol.carplay

import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarPlayArtworkTest {
    @Test
    fun keepsValidSquareArtworkWithinTheProtocolLimit() {
        val encoded = png(width = 32, height = 32)

        val icon = requireNotNull(CarPlayArtwork.decode(encoded))

        assertEquals(32, icon.widthPixels)
        assertEquals(32, icon.heightPixels)
        assertArrayEquals(encoded, icon.data)
    }

    @Test
    fun normalizesOversizedSquareArtworkToTheProtocolLimit() {
        val icon = requireNotNull(CarPlayArtwork.decode(png(width = 256, height = 256)))

        assertEquals(CarPlayArtwork.MAX_ICON_PIXELS, icon.widthPixels)
        assertEquals(CarPlayArtwork.MAX_ICON_PIXELS, icon.heightPixels)
    }

    @Test
    fun rejectsNonSquareOrUndecodableArtwork() {
        assertNull(CarPlayArtwork.decode(png(width = 64, height = 32)))
        assertNull(CarPlayArtwork.decode(byteArrayOf(1, 2, 3)))
    }

    private fun png(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.BLUE)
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
