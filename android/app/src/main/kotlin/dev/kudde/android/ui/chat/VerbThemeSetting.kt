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
    private val ownState = MutableStateFlow(readWords())

    /** The "Your own" words, as [ownWords] keeps them. */
    val words: StateFlow<List<String>> = ownState.asStateFlow()

    fun set(theme: VerbTheme) {
        prefs.edit().putString(KEY, theme.stored).apply()
        state.value = theme
    }

    /** Saves typed or pasted [text] as the "Your own" words. */
    fun setWords(text: String) {
        val words = ownWords(text)
        prefs.edit().putString(WORDS_KEY, words.joinToString("\n")).apply()
        ownState.value = words
    }

    // A value of another type (or none) reads as the default, never a crash.
    private fun read(): VerbTheme = VerbTheme.fromStored(runCatching { prefs.getString(KEY, null) }.getOrNull())

    private fun readWords(): List<String> = ownWords(runCatching { prefs.getString(WORDS_KEY, null) }.getOrNull().orEmpty())

    companion object {
        const val FILE = ContrastSetting.FILE
        const val KEY = "working_line"
        const val WORDS_KEY = "working_line_words"

        fun open(context: Context): VerbThemeSetting =
            VerbThemeSetting(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))
    }
}
