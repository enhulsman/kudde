package dev.kudde.android.ui.chat

import android.content.Context
import android.content.SharedPreferences
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.ui.theme.ContrastSetting
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment

// The "Working line" setting: which theme's words the working line shows.
// Kept in the app's own settings file under its own key; Herd when it was
// never set or holds something the app does not know.
@RunWith(KuddeTestRunner::class)
class VerbThemeSettingTest {
    private val app = RuntimeEnvironment.getApplication()

    private fun prefs(): SharedPreferences = app.getSharedPreferences(VerbThemeSetting.FILE, Context.MODE_PRIVATE)

    @Test
    fun aFreshInstallIsHerd() {
        assertEquals(VerbTheme.Herd, VerbThemeSetting(prefs()).theme.value)
        assertEquals(VerbTheme.Herd, VerbThemeSetting.open(app).theme.value)
    }

    @Test
    fun everyThemeIsSavedAndReadBack() {
        for (theme in VerbTheme.entries) {
            VerbThemeSetting.open(app).set(theme)
            assertEquals(theme, VerbThemeSetting.open(app).theme.value)
        }
    }

    @Test
    fun setUpdatesTheFlowAtOnce() {
        val setting = VerbThemeSetting(prefs())
        setting.set(VerbTheme.Workshop)
        assertEquals(VerbTheme.Workshop, setting.theme.value)
    }

    @Test
    fun theStoredNamesAreFixed() {
        // Stored by name, not by the enum's Kotlin names, so a rename never loses a choice.
        val stored = VerbTheme.entries.associateWith { t ->
            VerbThemeSetting(prefs()).set(t)
            prefs().getString(VerbThemeSetting.KEY, null)
        }
        assertEquals(
            mapOf(VerbTheme.Herd to "herd", VerbTheme.Kitchen to "kitchen", VerbTheme.Workshop to "workshop", VerbTheme.Plain to "plain"),
            stored,
        )
    }

    @Test
    fun anUnknownOrWronglyTypedValueReadsAsHerd() {
        prefs().edit().putString(VerbThemeSetting.KEY, "garden").commit()
        assertEquals(VerbTheme.Herd, VerbThemeSetting(prefs()).theme.value)
        prefs().edit().putInt(VerbThemeSetting.KEY, 2).commit()
        assertEquals(VerbTheme.Herd, VerbThemeSetting(prefs()).theme.value)
        prefs().edit().putString(VerbThemeSetting.KEY, "Kitchen").commit()
        assertEquals(VerbTheme.Herd, VerbThemeSetting(prefs()).theme.value)
    }

    @Test
    fun itSharesTheSettingsFileButOnlyWritesItsOwnKey() {
        assertEquals(ContrastSetting.FILE, VerbThemeSetting.FILE)
        // Text contrast already set (check 225): a write that cleared the file would lose it.
        prefs().edit().putString(ContrastSetting.KEY, "high").commit()
        VerbThemeSetting(prefs()).set(VerbTheme.Plain)
        assertEquals(setOf(VerbThemeSetting.KEY, ContrastSetting.KEY), prefs().all.keys)
        assertEquals("high", prefs().getString(ContrastSetting.KEY, null))
        assertEquals("plain", prefs().getString(VerbThemeSetting.KEY, null))
        assertEquals("working_line", VerbThemeSetting.KEY)
    }

    @Test
    fun theAppHoldsOneSettingForEveryChat() {
        val kudde = app as dev.kudde.android.KuddeApp
        assertEquals(VerbTheme.Herd, kudde.verbTheme.theme.value)
        kudde.verbTheme.set(VerbTheme.Kitchen)
        assertEquals(VerbTheme.Kitchen, VerbThemeSetting.open(app).theme.value)
    }
}
