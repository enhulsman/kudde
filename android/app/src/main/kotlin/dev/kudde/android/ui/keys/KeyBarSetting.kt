package dev.kudde.android.ui.keys

import android.content.Context
import android.content.SharedPreferences
import dev.kudde.android.ui.theme.ContrastSetting
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/** The phone's shared terminal key bar, stored beside its appearance preferences. */
class KeyBarSetting(private val prefs: SharedPreferences) {
    private val state = MutableStateFlow(read())
    val bar: StateFlow<KeyBar> = state.asStateFlow()

    fun save(bar: KeyBar) {
        val records = bar.texts.map { record ->
            JSONObject().put("id", record.id)
                .put("label", record.label)
                .put("text", record.text)
                .put("enter", record.enter)
        }
        val value = JSONObject().put("v", 1)
            .put("rows", JSONArray(bar.rows.map { JSONArray(it) }))
            .put("text", JSONArray(records))
        prefs.edit().putString(KEY, value.toString()).apply()
        state.value = bar
    }

    private fun read(): KeyBar {
        val stored = try {
            prefs.getString(KEY, null)
        } catch (_: ClassCastException) {
            null
        } ?: return KeyBar.standard
        return try {
            val parser = JSONTokener(stored)
            val root = parser.nextValue() as? JSONObject ?: return KeyBar.standard
            if (root.opt("v") != 1 || parser.nextClean() != '\u0000') return KeyBar.standard
            val rows = root.getJSONArray("rows")
            val text = root.getJSONArray("text")
            val records = (0 until text.length()).mapNotNull { i ->
                val item = text.optJSONObject(i) ?: return@mapNotNull null
                val id = item.opt("id") as? Int ?: return@mapNotNull null
                val label = item.opt("label") as? String ?: return@mapNotNull null
                val body = item.opt("text") as? String ?: return@mapNotNull null
                val enter = item.opt("enter") as? Boolean ?: return@mapNotNull null
                KeyBar.validatedText(id, label, body, enter)
            }
            val arrangement = (0 until minOf(rows.length(), KeyBar.MAX_ROWS)).map { i ->
                val row = rows.getJSONArray(i)
                (0 until row.length()).mapNotNull { row.opt(it) as? String }
            }
            KeyBar.repair(arrangement, records)
        } catch (_: JSONException) {
            KeyBar.standard
        }
    }

    companion object {
        private const val KEY = "keys"

        fun open(context: Context): KeyBarSetting =
            KeyBarSetting(context.getSharedPreferences(ContrastSetting.FILE, Context.MODE_PRIVATE))
    }
}
