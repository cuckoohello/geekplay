package com.geekplay

import android.content.Context
import com.geekplay.protocol.carplay.CarPlayAssetPersistence
import com.geekplay.vehicle.DisplayArea
import com.geekplay.vehicle.DisplaySize
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    private val size = DisplaySize(1_280, 720)

    @Test
    fun draftChangesRemainTransactionalUntilCommit() {
        val assets = CarPlaySettingsAssets(context)
        val safeArea = DisplayArea(10, 20, 1_200, 680)
        val artwork = byteArrayOf(1, 2, 3)

        assets.begin(size)
        assets.changeSafeArea(size, safeArea)
        assets.changeArtwork(artwork)

        assertTrue(assets.hasChanges())
        assertEquals(safeArea, assets.selectedSafeArea(size, useDraft = true))
        assertNull(CarPlayAssetPersistence.loadSafeArea(context, size))
        assertNull(CarPlayAssetPersistence.loadCustomIconFile(context))

        assets.commit()

        assertEquals(safeArea, CarPlayAssetPersistence.loadSafeArea(context, size))
        assertArrayEquals(
            artwork,
            requireNotNull(CarPlayAssetPersistence.loadCustomIconFile(context)).readBytes(),
        )
    }

    @Test
    fun clearingDraftRestoresPersistedViewWithoutWriting() {
        val persisted = byteArrayOf(9, 8, 7)
        CarPlayAssetPersistence.saveCustomIcon(context, persisted)
        val assets = CarPlaySettingsAssets(context)

        assets.begin(size)
        assets.changeArtwork(null)
        assertTrue(assets.hasChanges())
        assets.discard()

        assertArrayEquals(persisted, assets.artwork(useDraft = false))
        assertFalse(File(context.filesDir, "geekplay-v1-carplay-icon.png").length() == 0L)
    }

    @Test
    fun immediatePersistenceWritesWithoutClosingTheAssetTransaction() {
        val assets = CarPlaySettingsAssets(context)
        val safeArea = DisplayArea(30, 40, 1_100, 650)
        val artwork = byteArrayOf(4, 5, 6)

        assets.begin(size)
        assets.changeSafeArea(size, safeArea)
        assets.changeArtwork(artwork)
        assets.persistDraft()

        assertTrue(assets.isEditing)
        assertTrue(assets.hasChanges())
        assertEquals(safeArea, CarPlayAssetPersistence.loadSafeArea(context, size))
        assertArrayEquals(
            artwork,
            requireNotNull(CarPlayAssetPersistence.loadCustomIconFile(context)).readBytes(),
        )

        assets.discard()

        assertFalse(assets.isEditing)
        assertEquals(safeArea, CarPlayAssetPersistence.loadSafeArea(context, size))
        assertArrayEquals(artwork, assets.artwork(useDraft = false))
    }

    @Test
    fun safeAreaEditorLifetimeRemainsInsideCarPlayAssetTransaction() {
        val assets = CarPlaySettingsAssets(context)
        assets.begin(size)
        assets.openEditor(size)
        val safeArea = DisplayArea(10, 20, 1_200, 680)

        assertTrue(assets.editorActive)
        assertEquals(size, assets.changeEditorArea(safeArea))
        assertEquals(
            safeArea,
            assets.editorState(
                useDraft = true,
                onChange = {},
                onSave = {},
                onCancel = {},
                onClose = {},
            )?.area,
        )
        assertEquals(size, assets.saveEditorArea(safeArea))
        assertTrue(assets.editorActive)
        assertTrue(assets.closeEditor())
        assertFalse(assets.editorActive)
    }

    @Test
    fun assetMutationRequiresOneExplicitTransaction() {
        val assets = CarPlaySettingsAssets(context)

        assertThrows(IllegalStateException::class.java) {
            assets.changeArtwork(byteArrayOf(1))
        }
        assets.begin(size)
        assertThrows(IllegalStateException::class.java) {
            assets.begin(size)
        }
        assets.discard()
        assertFalse(assets.isEditing)
    }
}
