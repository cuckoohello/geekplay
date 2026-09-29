package com.shilapi.xcertplay

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 29], manifest = Config.NONE)
class AppLanguageTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    @After
    fun clearPreference() {
        context.getSharedPreferences("xcertplay_airplay", 0).edit()
            .remove("app_language")
            .commit()
    }

    @Test
    fun defaultsToSimplifiedChinese() {
        assertEquals(AppLanguage.SIMPLIFIED_CHINESE, AirPlayPersistence.loadAppLanguage(context))
    }

    @Test
    fun languageRoundTripsThroughPreferences() {
        AirPlayPersistence.saveAppLanguage(context, AppLanguage.ENGLISH)
        assertEquals(AppLanguage.ENGLISH, AirPlayPersistence.loadAppLanguage(context))

        AirPlayPersistence.saveAppLanguage(context, AppLanguage.SIMPLIFIED_CHINESE)
        assertEquals(AppLanguage.SIMPLIFIED_CHINESE, AirPlayPersistence.loadAppLanguage(context))
    }

    @Test
    fun wrappedContextUsesSelectedResources() {
        val chinese = AppLanguage.SIMPLIFIED_CHINESE.wrap(context)
        val english = AppLanguage.ENGLISH.wrap(context)

        assertEquals("设置", chinese.getString(R.string.settings))
        assertEquals("Settings", english.getString(R.string.settings))
        assertTrue(AppLanguage.SIMPLIFIED_CHINESE.matches(chinese.resources.configuration))
        assertTrue(AppLanguage.ENGLISH.matches(english.resources.configuration))
    }

    @Test
    fun settingsPageUsesPersistedLanguage() {
        assertSettingsContains(AppLanguage.SIMPLIFIED_CHINESE, "程序语言 · 简体中文")
        assertSettingsContains(AppLanguage.ENGLISH, "App language · English")
    }

    private fun assertSettingsContains(language: AppLanguage, vararg expected: String) {
        AirPlayPersistence.saveAppLanguage(context, language)
        val controller = Robolectric.buildActivity(
            GeekPlayActivity::class.java,
            Intent(context, GeekPlayActivity::class.java).putExtra("page", "settings"),
        ).setup()
        val activity = controller.get()
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        findText(content, activity.getString(R.string.settings_category_diagnostics))
            ?.performClick()
        val texts = collectText(activity.findViewById(android.R.id.content))

        expected.forEach { value -> assertTrue("$value was not rendered", value in texts) }
        controller.pause().stop().destroy()
    }

    private fun collectText(view: View): List<String> = buildList {
        if (view is TextView) add(view.text.toString())
        if (view is ViewGroup) {
            repeat(view.childCount) {
                addAll(collectText(view.getChildAt(it)))
            }
        }
    }

    private fun findText(view: View, value: String): TextView? {
        if (view is TextView && view.text.toString() == value) return view
        if (view is ViewGroup) {
            repeat(view.childCount) { index ->
                findText(view.getChildAt(index), value)?.let { return it }
            }
        }
        return null
    }
}
