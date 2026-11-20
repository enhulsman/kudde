package dev.kudde.android.ui.theme

import dev.kudde.android.testing.KuddeTestRunner
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

// "A palette ships with a checked licence" (task 6.4a): every recorded palette
// read from a file is named in THIRD_PARTY_NOTICES.md with its source and
// licence, and every licence text or notice it names ships in the APK's
// assets/licenses/, as the fonts' do.
@RunWith(KuddeTestRunner::class)
class ThemeNoticesTest {
    private val tokensFile = File(requireNotNull(System.getProperty("kudde.designTokens")))
    private val root = tokensFile.parentFile
    private val colors by lazy { JSONObject(tokensFile.readText()).getJSONObject("colors") }
    private val notices by lazy { File(root, "THIRD_PARTY_NOTICES.md").readText() }
    private val licences = File(root, "android/app/src/main/assets/licenses")

    /** The notices' palette section, up to the next heading of its level. */
    private fun section(text: String): String =
        text.substringAfter("\n## Terminal colour palettes\n", "").substringBefore("\n## ")

    private fun filePalettes(colors: JSONObject): List<String> {
        val palettes = colors.getJSONObject("palettes")
        return palettes.keys().asSequence().filter { (palettes.opt(it) as? JSONObject)?.has("file") == true }.toList()
    }

    /** "<name>: why" for every file palette the notices do not cover. */
    private fun missing(colors: JSONObject, notices: String): List<String> {
        val table = section(notices).lines().filter { it.startsWith("| ") }
        val palettes = colors.getJSONObject("palettes")
        val out = mutableListOf<String>()
        for (name in filePalettes(colors)) {
            val p = palettes.getJSONObject(name)
            val source = p.getJSONObject("source")
            val row = table.firstOrNull { it.startsWith("| ${p.getString("label")} |") }
            if (row == null) {
                out += "$name: no entry in THIRD_PARTY_NOTICES.md"
                continue
            }
            for (field in listOf("url", "licence", "upstream")) {
                if (!row.contains(source.getString(field))) out += "$name: the entry does not name its $field"
            }
            if (!row.contains(source.getString("commit"))) out += "$name: the entry does not name its commit"
            val files = p.optJSONArray("notices")
            if (files == null || files.length() == 0) out += "$name: no licence text named"
            for (i in 0 until (files?.length() ?: 0)) {
                val path = files!!.getString(i)
                if (!File(root, path).isFile) out += "$name: $path is missing"
                if (!row.contains("`${File(path).name}`")) out += "$name: the entry does not name ${File(path).name}"
            }
        }
        return out
    }

    @Test
    fun everyRecordedPaletteIsNamedWithItsSourceAndLicence() {
        assertEquals(14, filePalettes(colors).size)
        assertEquals(emptyList<String>(), missing(colors, notices))
    }

    // Twelve files come from the iTerm2-Color-Schemes collection: each ships
    // the collection's MIT text beside its project's own.
    @Test
    fun theCollectionsLicenceShipsWithEveryFileTakenFromIt() {
        val palettes = colors.getJSONObject("palettes")
        val fromCollection = filePalettes(colors).filter {
            palettes.getJSONObject(it).getJSONObject("source").getString("url").contains("/mbadolato/iTerm2-Color-Schemes/")
        }
        assertEquals(12, fromCollection.size)
        for (name in fromCollection) {
            val files = palettes.getJSONObject(name).getJSONArray("notices")
            assertTrue(name, (0 until files.length()).any { files.getString(it).endsWith("/iTerm2-Color-Schemes-MIT.txt") })
        }
    }

    @Test
    fun aPaletteWithoutAnEntryIsNamed() {
        val withoutNord = notices.lines().filterNot { it.startsWith("| Nord |") }.joinToString("\n")
        assertEquals(listOf("nord: no entry in THIRD_PARTY_NOTICES.md"), missing(colors, withoutNord))
    }

    @Test
    fun aMissingLicenceFileIsNamed() {
        val edited = JSONObject(colors.toString())
        edited.getJSONObject("palettes").getJSONObject("dracula").getJSONArray("notices")
            .put(0, "android/app/src/main/assets/licenses/Gone-MIT.txt")
        assertTrue(missing(edited, notices).contains("dracula: android/app/src/main/assets/licenses/Gone-MIT.txt is missing"))
    }

    // Every licence file the palette section names ships, and every shipped
    // licence file is named in the notices.
    @Test
    fun theNamedLicenceFilesShipAndNoneIsUnnamed() {
        val named = Regex("`([A-Za-z0-9.-]+\\.txt)`").findAll(section(notices)).map { it.groupValues[1] }.toSet()
        assertTrue(named.isNotEmpty())
        for (file in named) assertTrue("$file ships in assets/licenses", File(licences, file).isFile)
        for (file in licences.list()!!) assertTrue("$file is named in THIRD_PARTY_NOTICES.md", notices.contains(file))
    }

    // MIT notices carry each project's copyright line; Tokyo Night ships the
    // Apache-2.0 text and a notice; Gruvbox's notice quotes the README.
    @Test
    fun theTextsAreWhatTheirLicencesAskFor() {
        val mit = mapOf(
            "Ghostty-MIT.txt" to "Mitchell Hashimoto",
            "Catppuccin-MIT.txt" to "Catppuccin",
            "GitHubPrimer-MIT.txt" to "Primer",
            "Nord-MIT.txt" to "Sven Greb",
            "RosePine-MIT.txt" to "Rosé Pine",
            "Kanagawa-MIT.txt" to "Tommaso Laurenzi",
            "Atom-MIT.txt" to "GitHub Inc.",
            "Dracula-MIT.txt" to "Dracula Theme",
            "Solarized-MIT.txt" to "Ethan Schoonover",
            "iTerm2-Color-Schemes-MIT.txt" to "Mark Badolato",
        )
        for ((file, holder) in mit) {
            val text = File(licences, file).readText()
            val copyright = text.lines().firstOrNull { it.trim().startsWith("Copyright") }
            assertTrue("$file has a copyright line", copyright != null && copyright.contains(holder))
            assertTrue("$file is the MIT text", text.contains("THE SOFTWARE IS PROVIDED \"AS IS\""))
        }
        val apache = File(licences, "TokyoNight-Apache-2.0.txt").readText()
        assertTrue(apache.contains("Apache License") && apache.contains("Version 2.0, January 2004"))
        assertTrue(File(licences, "TokyoNight-NOTICE.txt").readText().contains("Tokyo Night Day"))
        assertTrue(File(licences, "Gruvbox-NOTICE.txt").readText().contains("[MIT/X11]"))
    }
}
