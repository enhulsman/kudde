package dev.kudde.android.ui.chat

import android.content.Context
import android.content.SharedPreferences
import dev.kudde.android.ui.theme.ContrastSetting
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The "Working line" setting (Machines, under "This phone"): which
 * [VerbTheme]'s words the chat's working line shows. Kept under its own key in
 * the app-private settings file the text contrast uses; one instance per
 * process lives on KuddeApp. Main thread only.
 */
class VerbThemeSetting(private val prefs: SharedPreferences) {
    private val state = MutableStateFlow(read())
    val theme: StateFlow<VerbTheme> = state.asStateFlow()

    fun set(theme: VerbTheme) {
        prefs.edit().putString(KEY, theme.stored).apply()
        state.value = theme
    }

    // A value of another type (or none) reads as the default, never a crash.
    private fun read(): VerbTheme = VerbTheme.fromStored(runCatching { prefs.getString(KEY, null) }.getOrNull())

    companion object {
        const val FILE = ContrastSetting.FILE
        const val KEY = "working_line"

        fun open(context: Context): VerbThemeSetting =
            VerbThemeSetting(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))
    }
}
