package com.geekplay

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarPlayArtworkPickerControllerTest {
    private val context = RuntimeEnvironment.getApplication().applicationContext

    @Test
    fun cacheOwnedDraftIsReadAndDeleted() {
        val draft = File(context.cacheDir, "artwork-draft-test.png")
        draft.writeBytes(byteArrayOf(1, 2, 3))

        val bytes = consumeCarPlayArtworkDraft(context.cacheDir, draft.absolutePath)

        assertArrayEquals(byteArrayOf(1, 2, 3), bytes)
        assertFalse(draft.exists())
    }

    @Test
    fun absentResultHasNoDraft() {
        assertNull(consumeCarPlayArtworkDraft(context.cacheDir, null))
    }

    @Test
    fun draftOutsideApplicationCacheIsRejectedWithoutDeletion() {
        val outside = File(context.filesDir, "outside-artwork-draft.png")
        outside.writeBytes(byteArrayOf(9))

        val error = runCatching {
            consumeCarPlayArtworkDraft(context.cacheDir, outside.absolutePath)
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertTrue(outside.exists())
        outside.delete()
    }
}
