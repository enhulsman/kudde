package dev.kudde.android.ui.chat

import android.content.Context
import android.content.SharedPreferences
import dev.kudde.android.ui.keys.KeyBar
import dev.kudde.android.ui.keys.TextKey
import dev.kudde.android.ui.theme.ContrastSetting
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * "Show text keys in the chat" on the Keys screen (compose-shortcuts): a
 * boolean in the settings file beside the theme and the key bar. On for a
 * fresh install; absent, or stored as another type, reads as on and writes
 * nothing, so an update changes no saved setting. One instance lives on
 * KuddeApp. Main thread only.
 */
class ChatTextKeysSetting(private val prefs: SharedPreferences) {
    private val state = MutableStateFlow(runCatching { prefs.getBoolean(KEY, true) }.getOrDefault(true))
    val on: StateFlow<Boolean> = state.asStateFlow()

    fun set(on: Boolean) {
        prefs.edit().putBoolean(KEY, on).apply()
        state.value = on
    }

    companion object {
        const val KEY = "chat_keys"

        fun open(context: Context): ChatTextKeysSetting =
            ChatTextKeysSetting(context.getSharedPreferences(ContrastSetting.FILE, Context.MODE_PRIVATE))
    }
}

/**
 * The keys of the chat's row: every text key of [bar] in the order they were
 * made, in the terminal's bar or not, while [on]; none otherwise. Each is
 * checked again with the key bar's own validation, so a text with a control
 * character, U+2028 or U+2029 never reaches a draft. Their Enter flag is not
 * the row's business: a tap only adds the text (ChatState.addText).
 */
fun chatTextKeys(bar: KeyBar, on: Boolean): List<TextKey> =
    if (!on) emptyList() else bar.texts.filter { KeyBar.validatedText(it.id, it.label, it.text, it.enter) == it }
