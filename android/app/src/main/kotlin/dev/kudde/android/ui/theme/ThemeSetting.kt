package dev.kudde.android.ui.theme

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import dev.kudde.android.R
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Follow the phone, always dark or always light (appearance spec, D4). [stored] is the saved value. */
enum class Appearance(val stored: String) {
    System("system"),
    Dark("dark"),
    Light("light"),
    ;

    /** Whether the app is dark under this choice while the phone is [phoneDark]. */
    fun isDark(phoneDark: Boolean): Boolean = when (this) {
        System -> phoneDark
        Dark -> true
        Light -> false
    }

    companion object {
        val Default = System
    }
}

/** The herdr desk app's five themes, the first step. */
val DeskThemes: List<ThemeName> =
    listOf(ThemeName.Graphite, ThemeName.Ink, ThemeName.Moss, ThemeName.AtomOneDark, ThemeName.Paper)

/**
 * The themes whose token names are in [signedOff], in the Theme screen's fixed
 * order ([ThemeName]'s: the desk's, then the second step's as the owner listed them).
 */
fun offeredThemes(signedOff: Set<String>): List<ThemeName> = ThemeName.entries.filter { it.tokenKey in signedOff }

/**
 * The themes on offer: exactly those the owner signed off (colors.signedOff in
 * design-tokens.json, generated into [SignedOffThemeKeys]; tasks 6.7 and 6.8).
 * A stored name of a theme not on offer reads as the default.
 */
val OfferedThemes: List<ThemeName> = offeredThemes(SignedOffThemeKeys)

/** Whether the second step's themes are on offer: the line under the lists says where the others come from. */
fun isSecondStep(offered: Collection<ThemeName>): Boolean = offered.any { it !in DeskThemes }

/** Whether a theme belongs to dark mode: its own background decides (D3), recorded as its mode. */
val ThemeName.isDark: Boolean get() = kuddeColors(this).isDark

data class ThemeLists(val dark: List<ThemeName>, val light: List<ThemeName>)

/** The two lists of the Theme screen, each in [ThemeName]'s fixed order, split by the themes' own mode. */
fun themeLists(offered: Collection<ThemeName>): ThemeLists {
    val ordered = ThemeName.entries.filter { it in offered }
    return ThemeLists(dark = ordered.filter { it.isDark }, light = ordered.filterNot { it.isDark })
}

/** The Theme row's second line on Machines (design "Texts"), from the stored choice. */
fun themeRowDetail(res: Resources, dark: ThemeName, light: ThemeName, appearance: Appearance): String =
    when (appearance) {
        Appearance.System -> res.getString(R.string.machines_theme_detail_system, dark.label, light.label)
        Appearance.Dark -> res.getString(R.string.machines_theme_detail_dark, dark.label)
        Appearance.Light -> res.getString(R.string.machines_theme_detail_light, light.label)
    }

/**
 * The theme pair and the Appearance choice, kept on the phone only in the
 * `settings` preferences file next to Higher text contrast (D5): `theme_dark` and
 * `theme_light` hold a theme's token name, `appearance` is system, dark or light.
 * A missing, unknown, unoffered or wrongly typed value reads as that field's
 * default (graphite, paper, system) and is only replaced when the person picks.
 * One instance per process lives on KuddeApp. Main thread only.
 */
class ThemeSetting(
    private val prefs: SharedPreferences,
    /** The themes on offer, in the fixed order; the Theme screen lists these. */
    val offered: List<ThemeName> = OfferedThemes,
) {
    private val darkState = MutableStateFlow(readTheme(KEY_DARK, dark = true))
    private val lightState = MutableStateFlow(readTheme(KEY_LIGHT, dark = false))
    private val appearanceState = MutableStateFlow(readAppearance())
    private val appearanceListeners = mutableListOf<(Appearance) -> Unit>()
    private val mainHandler = Handler.createAsync(Looper.getMainLooper())
    private val pendingSaves = ArrayDeque<() -> Unit>()
    internal val hasPendingSaves: Boolean get() = pendingSaves.isNotEmpty()

    val dark: StateFlow<ThemeName> = darkState.asStateFlow()
    val light: StateFlow<ThemeName> = lightState.asStateFlow()
    val appearance: StateFlow<Appearance> = appearanceState.asStateFlow()

    /** Keeps [theme] for its own mode's half; a theme not on offer is ignored. */
    fun pick(theme: ThemeName) {
        if (theme !in offered) return
        val (key, state) = if (theme.isDark) KEY_DARK to darkState else KEY_LIGHT to lightState
        save(key, theme.tokenKey) { state.value = theme }
    }

    /** Stores [choice] off main, then tells the listeners (the night-mode adapter). */
    fun setAppearance(choice: Appearance) {
        save(KEY_APPEARANCE, choice.stored) {
            appearanceState.value = choice
            appearanceListeners.toList().forEach { it(choice) }
        }
    }

    private fun save(key: String, value: String, publish: () -> Unit) {
        pendingSaves.addLast {
            saveExecutor.execute {
                val saved = commitChoice(key, value)
                mainHandler.post {
                    if (saved) publish()
                    pendingSaves.removeFirst()
                    pendingSaves.firstOrNull()?.invoke()
                }
            }
        }
        // Finish publishing each result before the next write can change the stored choice.
        if (pendingSaves.size == 1) pendingSaves.first().invoke()
    }

    private fun commitChoice(key: String, value: String): Boolean {
        val previous = prefs.all[key]
        if (prefs.edit().putString(key, value).commit()) return true

        // commit updates the cache even on disk failure. Restore the raw entry
        // before a later save can persist the rejected value.
        val rollback = prefs.edit()
        when (previous) {
            null -> rollback.remove(key)
            is String -> rollback.putString(key, previous)
            is Int -> rollback.putInt(key, previous)
            is Long -> rollback.putLong(key, previous)
            is Float -> rollback.putFloat(key, previous)
            is Boolean -> rollback.putBoolean(key, previous)
            is Set<*> -> {
                @Suppress("UNCHECKED_CAST")
                rollback.putStringSet(key, previous as Set<String>)
            }
        }
        rollback.commit()
        return false
    }

    fun addAppearanceListener(listener: (Appearance) -> Unit) {
        appearanceListeners += listener
    }

    fun removeAppearanceListener(listener: (Appearance) -> Unit) {
        appearanceListeners -= listener
    }

    /** The theme showing while the phone is [phoneDark]. */
    fun showing(phoneDark: Boolean): ThemeName =
        if (appearance.value.isDark(phoneDark)) dark.value else light.value

    private fun readString(key: String): String? = runCatching { prefs.getString(key, null) }.getOrNull()

    private fun readTheme(key: String, dark: Boolean): ThemeName {
        val stored = readString(key)
        return offered.firstOrNull { it.tokenKey == stored && it.isDark == dark }
            ?: if (dark) DEFAULT_DARK else DEFAULT_LIGHT
    }

    private fun readAppearance(): Appearance {
        val stored = readString(KEY_APPEARANCE)
        return Appearance.entries.firstOrNull { it.stored == stored } ?: Appearance.Default
    }

    companion object {
        internal val saveExecutor = Executors.newSingleThreadExecutor {
            Thread(it, "theme-settings").apply { isDaemon = true }
        }

        const val FILE = ContrastSetting.FILE
        const val KEY_DARK = "theme_dark"
        const val KEY_LIGHT = "theme_light"
        const val KEY_APPEARANCE = "appearance"
        val DEFAULT_DARK = ThemeName.Graphite
        val DEFAULT_LIGHT = ThemeName.Paper

        fun open(context: Context): ThemeSetting =
            ThemeSetting(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))
    }
}

/**
 * [KuddeTheme] following both settings: the chosen theme of the showing mode,
 * where the mode is the stored Appearance, or the phone's while following it,
 * and Higher text contrast. A change re-themes every screen at once.
 */
@Composable
fun KuddeTheme(
    contrast: ContrastSetting,
    theme: ThemeSetting,
    phoneDark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val level by contrast.contrast.collectAsState()
    val appearance by theme.appearance.collectAsState()
    val dark by theme.dark.collectAsState()
    val light by theme.light.collectAsState()
    KuddeTheme(if (appearance.isDark(phoneDark)) dark else light, level, content)
}
