package dev.kudde.android.ui.chat

import android.content.Context
import android.content.SharedPreferences
import dev.kudde.android.KuddeApp
import dev.kudde.android.testing.KuddeTestRunner
import dev.kudde.android.ui.keys.KeyBar
import dev.kudde.android.ui.keys.KeyBarSetting
import dev.kudde.android.ui.keys.TextKey
import dev.kudde.android.ui.theme.ContrastSetting
import dev.kudde.android.ui.theme.ThemeSetting
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment

// compose-shortcuts: "Show text keys in the chat" on the Keys screen, kept as a
// boolean in the settings file beside the theme and the key bar, and which
// text keys the chat's row gets ("Text keys show above the message box",
// "Updates reuse validated text keys without changing settings").
@RunWith(KuddeTestRunner::class)
class ChatTextKeysSettingTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs: SharedPreferences = app.getSharedPreferences(ContrastSetting.FILE, Context.MODE_PRIVATE)

    @Before
    fun clear() {
        prefs.edit().clear().commit()
    }

    private val three = KeyBar.standard
        .saveText(null, "clear", "/clear", true)!!
        .saveText(null, "yes", "yes, go ahead", false)!!
        .saveText(null, "commit", "commit this", false)!!

    // ---- The switch ----------------------------------------------------------------

    @Test
    fun aFreshInstallShowsTheRow() {
        assertTrue(ChatTextKeysSetting(prefs).on.value)
        assertTrue(ChatTextKeysSetting.open(app).on.value)
    }

    @Test
    fun anOffChoiceSurvivesARestart() {
        ChatTextKeysSetting.open(app).set(false)
        assertFalse(ChatTextKeysSetting.open(app).on.value)
        ChatTextKeysSetting.open(app).set(true)
        assertTrue(ChatTextKeysSetting.open(app).on.value)
    }

    @Test
    fun theSwitchFollowsAtOnce() {
        val setting = ChatTextKeysSetting(prefs)
        setting.set(false)
        assertFalse(setting.on.value)
        setting.set(true)
        assertTrue(setting.on.value)
    }

    // Scenario "Invalid switch value".
    @Test
    fun anUnknownValueOrAnotherTypeReadsAsOn() {
        prefs.edit().putString(ChatTextKeysSetting.KEY, "false").commit()
        assertTrue(ChatTextKeysSetting(prefs).on.value)
        prefs.edit().putInt(ChatTextKeysSetting.KEY, 0).commit()
        assertTrue(ChatTextKeysSetting(prefs).on.value)
        prefs.edit().putFloat(ChatTextKeysSetting.KEY, 0f).commit()
        assertTrue(ChatTextKeysSetting(prefs).on.value)
    }

    @Test
    fun onlyItsOwnBooleanIsWritten() {
        ChatTextKeysSetting(prefs).set(false)
        assertEquals(setOf("chat_keys"), prefs.all.keys)
        assertEquals(false, prefs.all["chat_keys"])
    }

    // Scenario "Update with no saved text keys".
    @Test
    fun anUpdateWithoutTextKeysLeavesEverySettingAndShowsNoRow() {
        prefs.edit().putString(ContrastSetting.KEY, "higher")
            .putString(ThemeSetting.KEY_DARK, "moss")
            .putString(ThemeSetting.KEY_LIGHT, "sand")
            .putString(ThemeSetting.KEY_APPEARANCE, "light").commit()
        KeyBarSetting.open(app).save(KeyBar.standard.remove("tilde")!!)
        val before = prefs.all.toMap()
        val setting = ChatTextKeysSetting.open(app)
        assertTrue("the new switch starts on", setting.on.value)
        assertEquals("reading it writes nothing", before, prefs.all)
        val bar = KeyBarSetting.open(app).bar.value
        assertEquals(KeyBar.standard.remove("tilde")!!, bar)
        assertEquals(emptyList<TextKey>(), chatTextKeys(bar, setting.on.value))
    }

    // Scenario "Update with existing text keys and switch off".
    @Test
    fun anUpdateWithTextKeysAndTheSwitchOffKeepsAllOfIt() {
        val bar = three.add("text:2")!!
        prefs.edit().putString(ContrastSetting.KEY, "higher")
            .putString(ThemeSetting.KEY_DARK, "moss")
            .putString(ThemeSetting.KEY_LIGHT, "sand")
            .putString(ThemeSetting.KEY_APPEARANCE, "dark")
            .putBoolean(ChatTextKeysSetting.KEY, false).commit()
        KeyBarSetting.open(app).save(bar)
        val before = prefs.all.toMap()
        val setting = ChatTextKeysSetting.open(app)
        assertFalse(setting.on.value)
        assertEquals(before, prefs.all)
        assertEquals(bar, KeyBarSetting.open(app).bar.value)
        assertEquals("no row shows", emptyList<TextKey>(), chatTextKeys(KeyBarSetting.open(app).bar.value, setting.on.value))
        // Turned on again later: only its own value changed.
        setting.set(true)
        assertEquals(before - ChatTextKeysSetting.KEY, prefs.all - ChatTextKeysSetting.KEY)
        assertEquals(bar, KeyBarSetting.open(app).bar.value)
    }

    @Test
    fun theAppHoldsOneSettingForEveryScreen() {
        val kudde = app as KuddeApp
        assertTrue(kudde.chatKeys.on.value)
        kudde.chatKeys.set(false)
        assertFalse(ChatTextKeysSetting.open(app).on.value)
    }

    // ---- Which keys the row gets ------------------------------------------------------

    // Scenario "No text keys".
    @Test
    fun noTextKeyMadeGivesNoRow() {
        assertEquals(emptyList<TextKey>(), chatTextKeys(KeyBar.standard, on = true))
    }

    // Scenario "Switched off".
    @Test
    fun theSwitchOffGivesNoRow() {
        assertEquals(emptyList<TextKey>(), chatTextKeys(three, on = false))
    }

    @Test
    fun theRowGetsEveryTextKeyInTheOrderMadeInTheBarOrNot() {
        // Only the second is in the terminal's bar, and it was moved first there.
        val bar = three.add("text:3")!!.add("text:2")!!.moveUp("text:2")!!
        assertEquals(listOf("clear", "yes", "commit"), chatTextKeys(bar, on = true).map { it.label })
        assertEquals(listOf("/clear", "yes, go ahead", "commit this"), chatTextKeys(bar, on = true).map { it.text })
    }

    // Scenario "A key that presses Enter in the terminal": its Enter flag travels with it, and is ignored.
    @Test
    fun aKeyWithEnterIsOfferedAndAddsItsTextOnly() {
        val keys = chatTextKeys(three, on = true)
        val clear = keys.first { it.label == "clear" }
        assertTrue(clear.enter)
        val s = ChatState()
        s.addText(clear.text)
        assertEquals("/clear", s.draft)
        assertTrue("nothing was sent", s.pending.isEmpty())
    }

    // Scenario "Invalid stored text is not inserted".
    @Test
    fun invalidStoredTextNeverReachesTheRow() {
        val bad = ((0..0x1f) + (0x7f..0x9f) + listOf(0x2028, 0x2029)).mapIndexed { i, point ->
            JSONObject().put("id", i + 10).put("label", "bad").put("text", "a${point.toChar()}b").put("enter", false)
        }
        val good = JSONObject().put("id", 1).put("label", "yes").put("text", "yes, go ahead").put("enter", true)
        val json = JSONObject().put("v", 1)
            .put("rows", JSONArray(KeyBar.standard.rows.map(::JSONArray)))
            .put("text", JSONArray(bad + good))
        prefs.edit().putString("keys", json.toString()).commit()
        val keys = chatTextKeys(KeyBarSetting.open(app).bar.value, on = true)
        assertEquals(listOf(TextKey(1, "yes", "yes, go ahead", true)), keys)
    }

    @Test
    fun aRecordThatFailsValidationIsDroppedEvenIfItReachedTheBar() {
        // However a record got in, the row checks it again with the key bar's own validation.
        val records = listOf(
            TextKey(1, "ok", "fine", false),
            TextKey(2, "bell", "a\u0007b", false),
            TextKey(3, "nel", "a\u0085b", false),
            TextKey(4, "ls", "a b", false),
            TextKey(5, "ps", "a b", true),
        )
        val bar = KeyBar.repair(KeyBar.standard.rows, records)
        assertEquals(listOf(TextKey(1, "ok", "fine", false)), chatTextKeys(bar, on = true))
    }
}
