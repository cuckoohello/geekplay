package com.geekplay.ui.host

import android.content.Context
import com.geekplay.configuration.HostUiId
import com.geekplay.configuration.ProductIdentity
import com.geekplay.ui.xcertplay.XcertPlayHostUiProvider
import com.geekplay.ui.geekplay.GeekPlayExperienceProvider
import com.geekplay.ui.geekplay.GeekPlayHostUiProvider
import com.geekplay.ui.geekplay.geekPlayHostPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class HostUiCatalogTest {
    @Test
    fun dozensOfProvidersResolveWithoutCatalogBranches() {
        val providers = (0 until 50).map { index ->
            FakeProvider(index, freshInstallDefault = index == 0)
        }
        val catalog = HostUiCatalog(providers)
        providers.forEach { assertEquals(it, catalog.require(it.id)) }
    }

    @Test
    fun fiftyThemePacksReuseOneCanonicalExperienceImplementation() {
        val providers = (0 until 50).map { index ->
            GeekPlayExperienceProvider(
                theme = HostUiThemePack(
                    id = HostUiId("theme-$index"),
                    displayName = "Theme $index",
                    settingsAccessibilityLabel = "Theme $index layout",
                    lightPalette = geekPlayHostPalette(dark = false),
                    darkPalette = geekPlayHostPalette(dark = true),
                ),
                settingsKeepSystemBarsVisible = true,
                freshInstallDefault = index == 0,
            )
        }

        val catalog = HostUiCatalog(providers)

        assertEquals(50, catalog.providers.size)
        assertEquals(HostUiId("theme-0"), catalog.freshInstallId)
        assertEquals(
            (0 until 50).map { HostUiId("theme-$it") },
            catalog.providers.map(HostUiProvider::id),
        )
        assertEquals(
            50,
            catalog.providers.filterIsInstance<GeekPlayExperienceProvider>().size,
        )
        assertEquals(
            setOf(true),
            catalog.providers.map(HostUiProvider::settingsKeepSystemBarsVisible).toSet(),
        )
        assertEquals(
            setOf(true),
            catalog.providers.map(HostUiProvider::settingsPersistImmediately).toSet(),
        )
    }

    @Test
    fun providerOwnsTheFreshInstallDefaultWithoutCompositionRootKnowledge() {
        val catalog = HostUiCatalog(
            listOf(GeekPlayHostUiProvider, XcertPlayHostUiProvider),
        )

        assertEquals(GeekPlayHostUiProvider.id, catalog.freshInstallId)
        assertEquals(true, GeekPlayHostUiProvider.settingsPersistImmediately)
        assertEquals(false, XcertPlayHostUiProvider.settingsPersistImmediately)
    }

    @Test
    fun duplicateIdsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            HostUiCatalog(
                listOf(
                    FakeProvider(1, freshInstallDefault = true),
                    FakeProvider(1),
                ),
            )
        }
    }

    @Test
    fun sourceListCannotMutateCatalog() {
        val source = mutableListOf(FakeProvider(1, freshInstallDefault = true))
        val catalog = HostUiCatalog(source)
        source.clear()
        assertEquals(1, catalog.providers.size)
    }

    @Test
    fun catalogRejectsAnUnknownPersistedIdInsteadOfMaskingIt() {
        val unknown = HostUiId("future-dashboard")
        val catalog = HostUiCatalog(
            listOf(GeekPlayHostUiProvider, XcertPlayHostUiProvider),
        )

        assertThrows(IllegalArgumentException::class.java) {
            catalog.require(unknown)
        }
    }

    @Test
    fun rejectsMissingOrDuplicateProviderOwnedDefaults() {
        assertThrows(IllegalArgumentException::class.java) {
            HostUiCatalog(listOf(FakeProvider(1)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            HostUiCatalog(
                listOf(
                    FakeProvider(1, freshInstallDefault = true),
                    FakeProvider(2, freshInstallDefault = true),
                ),
            )
        }
    }

    private class FakeProvider(
        index: Int,
        override val freshInstallDefault: Boolean = false,
    ) : HostUiProvider {
        override val id = HostUiId("ui-$index")
        override val displayName = id.value
        override val settingsAccessibilityLabel = "$displayName layout"
        override val settingsKeepSystemBarsVisible = false
        override fun palette(dark: Boolean): HostSettingsPalette = error("not rendered")
        override fun createSettingsView(
            catalog: HostUiCatalog,
            context: Context,
            initialState: HostSettingsUiState,
            navigationDestination: String?,
            commands: HostCommandCallbacks,
        ): HostSettingsView = error("not rendered")
        override fun createShell(
            context: Context,
            productIdentity: ProductIdentity,
            settingsView: HostSettingsView,
            callbacks: HostUiCallbacks,
            palette: HostSettingsPalette,
            videoOutput: HostVideoOutput,
        ): HostUiShell = error("not rendered")
    }
}
