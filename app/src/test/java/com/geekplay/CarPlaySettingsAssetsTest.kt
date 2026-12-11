package com.geekplay

import android.content.Context
import com.geekplay.protocol.carplay.CarPlayAssetPersistence
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarPlaySettingsAssetsTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private fun newAssets() = CarPlaySettingsAssets(context)

    @Test
    fun draftChangesRemainTransactionalUntilCommit() {
        val assets = newAssets()
        val artwork = byteArrayOf(1, 2, 3)

        assets.begin()
        assets.changeArtwork(artwork)

        assertTrue(assets.hasChanges())
        assertFalse(
            CarPlayAssetPersistence.loadCustomIconFile(context)?.exists() == true,
        )

        assets.commit()

        assertArrayEquals(
            artwork,
            requireNotNull(CarPlayAssetPersistence.loadCustomIconFile(context)).readBytes(),
        )
    }

    @Test
    fun clearingDraftRestoresPersistedViewWithoutWriting() {
        val persisted = byteArrayOf(9, 8, 7)
        CarPlayAssetPersistence.saveCustomIcon(context, persisted)
        val assets = newAssets()

        assets.begin()
        assets.changeArtwork(null)
        assertTrue(assets.hasChanges())
        assets.discard()

        assertArrayEquals(persisted, assets.artwork(useDraft = false))
        assertFalse(File(context.filesDir, "geekplay-v1-carplay-icon.png").length() == 0L)
    }

    @Test
    fun immediatePersistenceWritesWithoutClosingTheAssetTransaction() {
        val assets = newAssets()
        val artwork = byteArrayOf(4, 5, 6)

        assets.begin()
        assets.changeArtwork(artwork)
        assets.persistDraft()

        assertTrue(assets.isEditing)
        assertTrue(assets.hasChanges())
        assertArrayEquals(
            artwork,
            requireNotNull(CarPlayAssetPersistence.loadCustomIconFile(context)).readBytes(),
        )

        assets.discard()

        assertFalse(assets.isEditing)
        assertArrayEquals(artwork, assets.artwork(useDraft = false))
    }

    @Test
    fun assetMutationRequiresOneExplicitTransaction() {
        val assets = newAssets()

        assertThrows(IllegalStateException::class.java) {
            assets.changeArtwork(byteArrayOf(1))
        }
        assets.begin()
        assertThrows(IllegalStateException::class.java) {
            assets.begin()
        }
        assets.discard()
        assertFalse(assets.isEditing)
    }
}
