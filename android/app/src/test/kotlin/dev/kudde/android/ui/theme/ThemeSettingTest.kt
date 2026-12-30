package dev.kudde.android.ui.theme

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import dev.kudde.android.testing.KuddeTestRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

// The theme pair and the Appearance choice (appearance spec: "A theme for each
// mode", "Appearance follows the phone or stays dark or light", "Updating
// preserves existing phone settings"). Stored on the phone only, in the
// `settings` file next to Higher text contrast.
@RunWith(KuddeTestRunner::class)
class ThemeSettingTest {
    private val app = RuntimeEnvironment.getApplication()

    private fun prefs(): SharedPreferences = app.getSharedPreferences(ThemeSetting.FILE, Context.MODE_PRIVATE)

    private fun fresh() = ThemeSetting(prefs())

    private class CachedPreferences(private val memory: SharedPreferences) : SharedPreferences by memory {
        data class Write(val values: Map<String, *>, val onMain: Boolean)

        var diskWritable = true
        var disk: Map<String, *> = emptyMap<String, Any>()
            private set
        val writes = mutableListOf<Write>()

        override fun edit(): SharedPreferences.Editor {
            val pending = memory.edit()
            return object : SharedPreferences.Editor by pending {
                override fun putString(key: String?, value: String?): SharedPreferences.Editor =
                    also { pending.putString(key, value) }

                override fun commit(): Boolean {
                    pending.apply()
                    val snapshot = memory.all
                    writes += Write(snapshot, Looper.myLooper() == Looper.getMainLooper())
                    if (diskWritable) disk = snapshot
                    return diskWritable
                }
            }
        }

        fun reopen() = ThemeSetting(object : SharedPreferences by this {
            override fun getString(key: String?, defValue: String?): String? =
                (disk[key] as String?) ?: defValue
        })
    }

    private fun cachedPrefs() =
        CachedPreferences(app.getSharedPreferences("cache-test", Context.MODE_PRIVATE))


    @Test
    fun rejectedChoicesDoNotReachDiskOnAnUnrelatedSave() {
        val prefs = cachedPrefs()
        prefs.edit().putString(ThemeSetting.KEY_APPEARANCE, Appearance.Light.stored).commit()
        prefs.edit().putString(ThemeSetting.KEY_DARK, ThemeName.Ink.tokenKey).commit()
        prefs.edit().also { it.putInt(ThemeSetting.KEY_LIGHT, 7) }.commit()
        val setting = ThemeSetting(prefs)
        prefs.diskWritable = false

        setting.setAppearance(Appearance.Dark)
        setting.pick(ThemeName.Moss)
        setting.pick(ThemeName.AtomOneLight)
        setting.awaitThemeSaves()

        prefs.diskWritable = true
        assertTrue(prefs.edit().putString(ContrastSetting.KEY, "higher").commit())
        val reopened = prefs.reopen()
        assertEquals(Appearance.Light, reopened.appearance.value)
        assertEquals(ThemeName.Ink, reopened.dark.value)
        assertEquals(7, prefs.disk[ThemeSetting.KEY_LIGHT])
        assertEquals(ThemeName.Paper, reopened.light.value)
    }

    @Test
    fun rejectedChoicesRestoreAbsentKeys() {
        val prefs = cachedPrefs()
        val setting = ThemeSetting(prefs)
        prefs.diskWritable = false

        setting.setAppearance(Appearance.Dark)
        setting.pick(ThemeName.Moss)
        setting.awaitThemeSaves()

        prefs.diskWritable = true
        assertTrue(prefs.edit().putString(ContrastSetting.KEY, "higher").commit())
        assertFalse("rejected Appearance key reached disk", ThemeSetting.KEY_APPEARANCE in prefs.disk)
        assertFalse("rejected theme key reached disk", ThemeSetting.KEY_DARK in prefs.disk)
        assertEquals(Appearance.System, prefs.reopen().appearance.value)
        assertEquals(ThemeName.Graphite, prefs.reopen().dark.value)
    }

    @Test
    fun quickTapsWriteAndPublishInOrder() {
        val prefs = cachedPrefs()
        val setting = ThemeSetting(prefs)
        val notifications = mutableListOf<Appearance>()
        setting.addAppearanceListener {
            assertEquals(Looper.getMainLooper(), Looper.myLooper())
            assertEquals(it, setting.appearance.value)
            assertEquals("published before save", it.stored, prefs.disk[ThemeSetting.KEY_APPEARANCE])
            notifications += it
        }

        setting.setAppearance(Appearance.Dark)
        setting.setAppearance(Appearance.Light)

        assertEquals("published before the main looper ran", Appearance.System, setting.appearance.value)
        setting.awaitThemeSaves()
        assertEquals(listOf("dark", "light"), prefs.writes.map { it.values[ThemeSetting.KEY_APPEARANCE] })
        assertEquals(listOf(Appearance.Dark, Appearance.Light), notifications)
        assertEquals(Appearance.Light, prefs.reopen().appearance.value)
    }

    @Test
    fun choiceWritesRunOffMain() {
        val prefs = cachedPrefs()
        val setting = ThemeSetting(prefs)

        setting.pick(ThemeName.Ink)
        setting.setAppearance(Appearance.Dark)
        setting.awaitThemeSaves()

        assertEquals(listOf(false, false), prefs.writes.map { it.onMain })
        assertEquals(ThemeName.Ink, setting.dark.value)
        assertEquals(Appearance.Dark, setting.appearance.value)
        assertEquals(ThemeName.Ink, prefs.reopen().dark.value)
        assertEquals(Appearance.Dark, prefs.reopen().appearance.value)
    }

    private fun failingWrites(backing: SharedPreferences): SharedPreferences = object : SharedPreferences by backing {
        override fun edit(): SharedPreferences.Editor {
            val pending = backing.edit()
            return object : SharedPreferences.Editor by pending {
                override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                    pending.putString(key, value)
                    return this
                }

                override fun commit() = false
                override fun apply() = Unit
            }
        }
    }

    @Test
    fun aFailedAppearanceWriteKeepsTheChoiceAndDoesNotNotifyListeners() {
        val saved = fresh()
        saved.setAppearance(Appearance.Light)
        saved.awaitThemeSaves()
        val setting = ThemeSetting(failingWrites(prefs()))
        val notifications = mutableListOf<Appearance>()
        setting.addAppearanceListener { notifications += it }

        setting.setAppearance(Appearance.Dark)
        setting.awaitThemeSaves()

        assertEquals(Appearance.Light, setting.appearance.value)
        assertEquals(Appearance.Light, fresh().appearance.value)
        assertTrue(notifications.isEmpty())
    }

    @Test
    fun aFailedThemeWriteKeepsTheSavedTheme() {
        fresh().apply {
            pick(ThemeName.Ink)
            awaitThemeSaves()
        }
        val setting = ThemeSetting(failingWrites(prefs()))

        setting.pick(ThemeName.Moss)
        setting.awaitThemeSaves()

        assertEquals(ThemeName.Ink, setting.dark.value)
        assertEquals(ThemeName.Ink, fresh().dark.value)
    }

    // Scenario "A fresh install".
    @Test
    fun aFreshInstallIsGraphitePaperAndFollowsThePhone() {
        val setting = fresh()
        assertEquals(ThemeName.Graphite, setting.dark.value)
        assertEquals(ThemeName.Paper, setting.light.value)
        assertEquals(Appearance.System, setting.appearance.value)
        assertEquals(ThemeSetting.FILE, ContrastSetting.FILE)
    }

    // Scenario "Choosing moss for dark mode": kept after a restart.
    @Test
    fun aStoredChoiceSurvivesANewInstance() {
        fresh().apply {
            pick(ThemeName.Moss)
            awaitThemeSaves()
        }
        assertEquals(ThemeName.Moss, fresh().dark.value)
        assertEquals(ThemeName.Paper, fresh().light.value)
        fresh().apply {
            pick(ThemeName.Ink)
            awaitThemeSaves()
        }
        assertEquals(ThemeName.Ink, ThemeSetting.open(app).dark.value)
    }

    @Test
    fun aPickGoesToItsOwnModesHalf() {
        val setting = fresh()
        setting.pick(ThemeName.AtomOneDark)
        setting.awaitThemeSaves()
        assertEquals(ThemeName.AtomOneDark, setting.dark.value)
        assertEquals(ThemeName.Paper, setting.light.value)
        setting.pick(ThemeName.Paper)
        setting.awaitThemeSaves()
        assertEquals(ThemeName.AtomOneDark, setting.dark.value)
        assertEquals(ThemeName.Paper, setting.light.value)
    }

    // Scenarios "A stored name the app does not know" and "A theme removed from
    // the list": the default shows, and the stored name stays until a pick.
    // Nord is on offer since the second step, so "removed" is a version offering the desk's five.
    @Test
    fun anUnknownNameReadsAsTheDefaultAndIsNotRewritten() {
        prefs().edit().putString(ThemeSetting.KEY_DARK, "nord").putString(ThemeSetting.KEY_LIGHT, "sepia").commit()
        val setting = ThemeSetting(prefs(), offered = DeskThemes)
        assertEquals(ThemeName.Graphite, setting.dark.value)
        assertEquals(ThemeName.Paper, setting.light.value)
        assertEquals("nord", prefs().getString(ThemeSetting.KEY_DARK, null))
        setting.pick(ThemeName.Ink)
        setting.awaitThemeSaves()
        assertEquals("ink", prefs().getString(ThemeSetting.KEY_DARK, null))
        // A name no version has reads as the default with every theme on offer too.
        prefs().edit().putString(ThemeSetting.KEY_DARK, "midnight").commit()
        assertEquals(ThemeName.Graphite, fresh().dark.value)
    }

    // A theme this version carries but does not offer reads as the default too.
    @Test
    fun aThemeNotOfferedReadsAsTheDefault() {
        prefs().edit().putString(ThemeSetting.KEY_DARK, "moss").commit()
        assertEquals(ThemeName.Graphite, ThemeSetting(prefs(), offered = listOf(ThemeName.Graphite, ThemeName.Paper)).dark.value)
        val narrow = ThemeSetting(prefs(), offered = listOf(ThemeName.Graphite, ThemeName.Paper))
        narrow.pick(ThemeName.Ink)
        narrow.awaitThemeSaves()
        assertEquals(ThemeName.Graphite, narrow.dark.value)
        assertEquals("moss", prefs().getString(ThemeSetting.KEY_DARK, null))
    }

    // Scenario "A stored theme of the other mode".
    @Test
    fun aThemeOfTheOtherModeReadsAsTheDefault() {
        prefs().edit().putString(ThemeSetting.KEY_LIGHT, "moss").putString(ThemeSetting.KEY_DARK, "paper").commit()
        val setting = fresh()
        assertEquals(ThemeName.Paper, setting.light.value)
        assertEquals(ThemeName.Graphite, setting.dark.value)
    }

    @Test
    fun anotherTypeInTheFileNeverCrashes() {
        prefs().edit()
            .putInt(ThemeSetting.KEY_DARK, 3)
            .putBoolean(ThemeSetting.KEY_LIGHT, true)
            .putLong(ThemeSetting.KEY_APPEARANCE, 7L)
            .commit()
        val setting = fresh()
        assertEquals(ThemeName.Graphite, setting.dark.value)
        assertEquals(ThemeName.Paper, setting.light.value)
        assertEquals(Appearance.System, setting.appearance.value)
        setting.pick(ThemeName.Moss)
        setting.awaitThemeSaves()
        setting.setAppearance(Appearance.Dark)
        setting.awaitThemeSaves()
        assertEquals(ThemeName.Moss, fresh().dark.value)
        assertEquals(Appearance.Dark, fresh().appearance.value)
    }

    // "Invalid appearance preference": absent, unknown or not a string.
    @Test
    fun missingUnknownOrNonStringAppearanceIsFollowThePhone() {
        assertEquals(Appearance.System, fresh().appearance.value)
        prefs().edit().putString(ThemeSetting.KEY_APPEARANCE, "dusk").commit()
        assertEquals(Appearance.System, fresh().appearance.value)
        prefs().edit().putInt(ThemeSetting.KEY_APPEARANCE, 2).commit()
        assertEquals(Appearance.System, fresh().appearance.value)
        prefs().edit().putBoolean(ThemeSetting.KEY_APPEARANCE, true).commit()
        assertEquals(Appearance.System, fresh().appearance.value)
    }

    // "Same effective mode, different saved choice" and "Both light choices
    // survive": the stored choice comes back for all three, whatever the phone's
    // mode, which the setting never reads.
    @Test
    fun theStoredAppearanceSurvivesANewInstanceForAllThree() {
        for (phoneDark in listOf(true, false)) {
            // The phone's mode reaches the app through configuration only; the
            // setting never reads it, so both rounds must come back the same.
            RuntimeEnvironment.setQualifiers(if (phoneDark) "+night" else "+notnight")
            val platform = FakeNightModePlatform()
            for (choice in Appearance.entries) {
                val setting = fresh()
                NightModeAdapter(platform, setting).start()
                setting.setAppearance(choice)
                setting.awaitThemeSaves()
                assertEquals(choice.stored, prefs().getString(ThemeSetting.KEY_APPEARANCE, null))
                // A new process: a new instance and adapter over the same file.
                val reopened = ThemeSetting.open(app)
                NightModeAdapter(platform, reopened).start()
                assertEquals("phone dark=$phoneDark", choice, reopened.appearance.value)
            }
        }
    }

    // Scenario "Updating an existing installation": today's file holds Higher
    // text contrast and other keys; nothing about themes.
    @Test
    fun anUpdateGivesGraphitePaperAndSystemAndKeepsOtherSettings() {
        prefs().edit().putString(ContrastSetting.KEY, "higher").putString("key_bar", "esc,ctrl,alt").commit()
        val before = prefs().all.toMap()
        val setting = ThemeSetting.open(app)
        NightModeAdapter(FakeNightModePlatform(), setting).start()
        assertEquals(ThemeName.Graphite, setting.dark.value)
        assertEquals(ThemeName.Paper, setting.light.value)
        assertEquals(Appearance.System, setting.appearance.value)
        assertEquals(before, prefs().all.toMap())
        assertEquals(Contrast.Aa, ContrastSetting.open(app).contrast.value)
    }

    // Scenario "Updating with saved choices": later valid values survive, an
    // invalid field takes only its own default.
    @Test
    fun laterUpdatesKeepValidValuesAndDefaultOnlyInvalidFields() {
        prefs().edit()
            .putString(ThemeSetting.KEY_DARK, "moss")
            .putString(ThemeSetting.KEY_LIGHT, "paper")
            .putString(ThemeSetting.KEY_APPEARANCE, "dark")
            .putString("key_bar", "esc,tab")
            .commit()
        val setting = ThemeSetting.open(app)
        assertEquals(ThemeName.Moss, setting.dark.value)
        assertEquals(ThemeName.Paper, setting.light.value)
        assertEquals(Appearance.Dark, setting.appearance.value)
        assertEquals("esc,tab", prefs().getString("key_bar", null))
        prefs().edit().putString(ThemeSetting.KEY_DARK, "gone").commit()
        val later = ThemeSetting.open(app)
        assertEquals(ThemeName.Graphite, later.dark.value)
        assertEquals(Appearance.Dark, later.appearance.value)
    }

    // The lists on the Theme screen come from each theme's own mode, in the
    // fixed order; the light list holds paper alone before the second step
    // (scenario "Before the second step": the desk's five on offer). The lists
    // after the second step are ThemeListsTest's.
    @Test
    fun theListsPerModeComeFromTheThemesOwnMode() {
        val lists = themeLists(DeskThemes)
        assertEquals(listOf(ThemeName.Graphite, ThemeName.Ink, ThemeName.Moss, ThemeName.AtomOneDark), lists.dark)
        assertEquals(listOf(ThemeName.Paper), lists.light)
        for (name in themeLists(ThemeName.entries).dark) assertTrue(name.tokenKey, kuddeColors(name).isDark)
        for (name in themeLists(ThemeName.entries).light) assertTrue(name.tokenKey, !kuddeColors(name).isDark)
        // The order is the fixed order, whatever order they are given in.
        assertEquals(lists, themeLists(DeskThemes.reversed()))
    }

    @Test
    fun theOtherModesListOnlyTakesItsOwnThemes() {
        val lists = themeLists(listOf(ThemeName.Paper, ThemeName.Moss))
        assertEquals(listOf(ThemeName.Moss), lists.dark)
        assertEquals(listOf(ThemeName.Paper), lists.light)
    }

    /** What the app's KuddeTheme gives its content for the settings and the phone's mode. */
    private fun themed(contrast: ContrastSetting, theme: ThemeSetting, phoneDark: Boolean): KuddeColors {
        var seen: KuddeColors? = null
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller.get().setContent { KuddeTheme(contrast, theme, phoneDark = phoneDark) { seen = KuddeTheme.colors } }
        shadowOf(Looper.getMainLooper()).idle()
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
        return seen!!
    }

    // Scenarios "Choosing moss for dark mode" and "Picking for the mode that is
    // not showing", and KuddeTheme following both settings.
    @Test
    fun kuddeThemeShowsTheChosenThemeOfTheShowingMode() {
        val contrast = ContrastSetting.open(app)
        val theme = ThemeSetting.open(app)
        assertEquals(ThemeName.Paper, themed(contrast, theme, phoneDark = false).name)
        theme.pick(ThemeName.Ink)
        theme.awaitThemeSaves()
        assertEquals(ThemeName.Paper, themed(contrast, theme, phoneDark = false).name)
        assertEquals(ThemeName.Ink, themed(contrast, theme, phoneDark = true).name)
        contrast.toggle()
        assertEquals(kuddeColors(ThemeName.Ink, Contrast.Aa), themed(contrast, theme, phoneDark = true))
    }

    // "Always dark at noon", "The phone switches while the app stays dark",
    // "Back to following the phone".
    @Test
    fun aFixedAppearanceDecidesTheModeWhateverThePhone() {
        val contrast = ContrastSetting.open(app)
        val theme = ThemeSetting.open(app)
        theme.pick(ThemeName.Moss)
        theme.awaitThemeSaves()
        theme.setAppearance(Appearance.Dark)
        theme.awaitThemeSaves()
        assertEquals(ThemeName.Moss, themed(contrast, theme, phoneDark = false).name)
        assertEquals(ThemeName.Moss, themed(contrast, theme, phoneDark = true).name)
        theme.setAppearance(Appearance.Light)
        theme.awaitThemeSaves()
        assertEquals(ThemeName.Paper, themed(contrast, theme, phoneDark = true).name)
        theme.setAppearance(Appearance.System)
        theme.awaitThemeSaves()
        assertEquals(ThemeName.Moss, themed(contrast, theme, phoneDark = true).name)
        assertEquals(ThemeName.Paper, themed(contrast, theme, phoneDark = false).name)
    }
}
