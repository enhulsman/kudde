package dev.kudde.android.ui.keys

import android.content.Context
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.ui.theme.Contrast
import dev.kudde.android.ui.theme.ContrastSetting
import dev.kudde.android.ui.theme.ThemeSetting
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment

@RunWith(KuddeTestRunner::class)
class KeyBarSettingTest {
    private val context = RuntimeEnvironment.getApplication()
    private val prefs = context.getSharedPreferences(ContrastSetting.FILE, Context.MODE_PRIVATE)

    @Before
    fun clear() { prefs.edit().clear().commit() }

    @Test
    fun fixedBarUpgradePreservesOtherSettingsAndCustomBarSurvivesRestart() {
        prefs.edit().putString(ContrastSetting.KEY, "higher")
            .putString(ThemeSetting.KEY_DARK, "moss")
            .putString(ThemeSetting.KEY_LIGHT, "sand")
            .putString(ThemeSetting.KEY_APPEARANCE, "light")
            .putInt("unrelated", 7).commit()
        val before = prefs.all.toMap()
        val setting = KeyBarSetting.open(context)
        assertEquals(KeyBar.standard, setting.bar.value)
        assertEquals(Contrast.Aa, ContrastSetting.open(context).contrast.value)
        assertEquals(before, prefs.all)
        val bar = KeyBar.standard.saveText(null, "clear", "/clear", true)!!
            .saveText(null, "commit", " git status 🦀 ", false)!!
            .add("text:1")!!.add("text:2")!!.moveUp("text:2")!!
        setting.save(bar)
        assertEquals(bar, KeyBarSetting.open(context).bar.value)
        assertEquals(before, prefs.all.filterKeys { it != "keys" })
        val stored = JSONObject(prefs.getString("keys", null)!!)
        assertEquals(1, stored.getInt("v"))
        assertEquals(false, stored.getJSONArray("text").getJSONObject(1).getBoolean("enter"))
    }

    @Test
    fun corruptWrongTypeAndUnknownVersionUseStandardBar() {
        for (bad in listOf("[", "{}", """{"v":2,"rows":[["keyboard"]],"text":[]}""",
            """{"v":"1","rows":[["keyboard"]],"text":[]}""")) {
            prefs.edit().putString("keys", bad).commit()
            assertEquals(KeyBar.standard, KeyBarSetting.open(context).bar.value)
        }
        prefs.edit().putInt("keys", 1).commit()
        assertEquals(KeyBar.standard, KeyBarSetting.open(context).bar.value)
    }

    private fun record(id: Int, label: String, text: String, enter: Any): JSONObject = JSONObject()
        .put("id", id).put("label", label).put("text", text).put("enter", enter)

    private fun load(rows: List<List<String>>, text: List<JSONObject> = emptyList()): KeyBar {
        val json = JSONObject().put("v", 1).put("rows", JSONArray(rows.map(::JSONArray)))
            .put("text", JSONArray(text))
        prefs.edit().putString("keys", json.toString()).commit()
        return KeyBarSetting.open(context).bar.value
    }

    @Test
    fun invalidTextAndReferencesAreDroppedBeforeWidthAndDuplicateRepair() {
        val badControls = ((0..0x1f) + (0x7f..0x9f) + listOf(0x2028, 0x2029))
            .mapIndexed { i, point -> record(i + 10, "clear", "a${point.toChar()}b", true) }
        val invalid = listOf(record(2, " ", "a", true), record(3, "too long", "a", false),
            record(4, "clear", "", true), record(5, "clear", "🦀".repeat(201), true),
            record(6, "clear", "a", "true"), record(7, "a\nb", "a", false)) + badControls
        val row = listOf("esc", "unknown", "esc") + invalid.map { "text:${it.getInt("id")}" } +
            listOf("text:1", "tab", "alt", "dash", "slash", "up", "down", "right")
        val bar = load(listOf(row, listOf("unknown", "esc"), listOf("pipe"), listOf("left")),
            invalid + record(1, "clear", " /clear ", true))
        assertEquals(listOf(
            listOf("esc", "text:1", "tab", "alt", "dash", "slash", "up", "down"),
            listOf("pipe", "keyboard"),
        ), bar.rows)
        assertEquals(listOf(TextKey(1, "clear", " /clear ", true)), bar.texts)
    }

    @Test
    fun keyboardRepairAppendsOrReplacesTheLastKey() {
        assertEquals(listOf(listOf("esc", "tab", "keyboard")), load(listOf(listOf("esc", "tab"))).rows)
        val first = KeyBar.standard.rows.first().filterNot { it == "keyboard" } + "home"
        val last = KeyBar.standard.rows.last()
        assertEquals(listOf(first, last.dropLast(1) + "keyboard"), load(listOf(first, last)).rows)
        assertEquals(listOf(listOf("keyboard")), load(listOf(emptyList())).rows)
    }
}
