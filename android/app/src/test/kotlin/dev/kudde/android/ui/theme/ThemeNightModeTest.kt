package dev.kudde.android.ui.theme

import android.app.UiModeManager
import android.content.Context
import dev.kudde.android.testing.KuddeTestRunner
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** The platform side as the adapter sees it: the per-app night mode it sets. */
class FakeNightModePlatform : NightModePlatform {
    /** Every value set, in order (UiModeManager.MODE_NIGHT_*). */
    val applied = mutableListOf<Int>()

    /** What the stored appearance read when each value was set. */
    val storedAtApply = mutableListOf<String?>()
    var readStored: () -> String? = { null }

    override fun setApplicationNightMode(mode: Int) {
        applied += mode
        storedAtApply += readStored()
    }
}

// D4: the stored three-state choice drives Android's per-app night mode.
// Always dark and always light map to YES and NO; follow the phone maps to AUTO,
// which sets no per-app override, so the platform itself follows the phone's
// mode, manual or scheduled, and the adapter never has to read it.
@RunWith(KuddeTestRunner::class)
class ThemeNightModeTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = app.getSharedPreferences(ThemeSetting.FILE, Context.MODE_PRIVATE)
    private val setting = ThemeSetting(prefs)
    private val platform = FakeNightModePlatform().also {
        it.readStored = { prefs.getString(ThemeSetting.KEY_APPEARANCE, null) }
    }
    private val adapter = NightModeAdapter(platform, setting)

    @Test
    fun eachChoiceMapsToItsNightMode() {
        adapter.start()
        setting.setAppearance(Appearance.Dark)
        setting.awaitThemeSaves()
        assertEquals(UiModeManager.MODE_NIGHT_YES, platform.applied.last())
        setting.setAppearance(Appearance.Light)
        setting.awaitThemeSaves()
        assertEquals(UiModeManager.MODE_NIGHT_NO, platform.applied.last())
        setting.setAppearance(Appearance.System)
        setting.awaitThemeSaves()
        assertEquals(UiModeManager.MODE_NIGHT_AUTO, platform.applied.last())
        assertEquals(Appearance.System, setting.appearance.value)
    }

    // A fresh install or an update from today: follow the phone, no override.
    @Test
    fun startAppliesTheStoredChoice() {
        adapter.start()
        assertEquals(listOf(UiModeManager.MODE_NIGHT_AUTO), platform.applied)
        prefs.edit().putString(ThemeSetting.KEY_APPEARANCE, "dark").commit()
        val fresh = FakeNightModePlatform()
        NightModeAdapter(fresh, ThemeSetting(prefs)).start()
        assertEquals(listOf(UiModeManager.MODE_NIGHT_YES), fresh.applied)
    }

    // "Back to following the phone": always light, then follow the phone hands
    // the mode back to the platform.
    @Test
    fun backToFollowingThePhoneClearsTheOverride() {
        adapter.start()
        setting.setAppearance(Appearance.Light)
        setting.setAppearance(Appearance.System)
        setting.awaitThemeSaves()
        assertEquals(
            listOf(UiModeManager.MODE_NIGHT_AUTO, UiModeManager.MODE_NIGHT_NO, UiModeManager.MODE_NIGHT_AUTO),
            platform.applied,
        )
    }

    // The selection is never inferred from configuration: only the person's
    // choice is stored, and setting a night mode writes nothing.
    @Test
    fun theStoredChoiceIsOnlyThePersonsPick() {
        adapter.start()
        assertEquals(null, prefs.getString(ThemeSetting.KEY_APPEARANCE, null))
        setting.setAppearance(Appearance.Light)
        setting.awaitThemeSaves()
        assertEquals(Appearance.Light, ThemeSetting(prefs).appearance.value)
        setting.setAppearance(Appearance.System)
        setting.awaitThemeSaves()
        assertEquals(Appearance.System, ThemeSetting(prefs).appearance.value)
    }

    // D5: persist before applying the platform mapping.
    @Test
    fun theChoiceIsStoredBeforeTheNightModeIsSet() {
        adapter.start()
        setting.setAppearance(Appearance.Dark)
        setting.setAppearance(Appearance.System)
        setting.setAppearance(Appearance.Light)
        setting.awaitThemeSaves()
        assertEquals(listOf("dark", "system", "light"), platform.storedAtApply.drop(1))
    }

    // The Android implementation passes the value to UiModeManager as is.
    @Test
    fun theAndroidPlatformSetsTheApplicationNightMode() {
        val manager = app.getSystemService(UiModeManager::class.java)
        val android = AndroidNightModePlatform(app)
        for (mode in listOf(UiModeManager.MODE_NIGHT_YES, UiModeManager.MODE_NIGHT_NO, UiModeManager.MODE_NIGHT_AUTO)) {
            android.setApplicationNightMode(mode)
            assertEquals(mode, shadowOf(manager).applicationNightMode)
        }
    }

    // The app applies the stored choice at start: a fresh install follows the phone.
    @Test
    fun theAppStartsFollowingThePhone() {
        val manager = app.getSystemService(UiModeManager::class.java)
        assertEquals(UiModeManager.MODE_NIGHT_AUTO, shadowOf(manager).applicationNightMode)
        val kudde = app as dev.kudde.android.KuddeApp
        kudde.theme.setAppearance(Appearance.Dark)
        kudde.theme.awaitThemeSaves()
        assertEquals(UiModeManager.MODE_NIGHT_YES, shadowOf(manager).applicationNightMode)
    }
}
