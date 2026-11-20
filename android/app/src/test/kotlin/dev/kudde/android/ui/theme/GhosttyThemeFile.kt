package dev.kudde.android.ui.theme

import java.io.File

/**
 * Test-only reader for a Ghostty theme file (design D9), the format of
 * `design/themes/<token name>`: `key = value` lines. `background`, `foreground`,
 * `selection-background`, optional `cursor-color` and `palette = N=#rrggbb` for
 * N 0 to 15 map onto the desk's palette shape, and the optional
 * `selection-foreground` is the selection text; `cursor-text` is read and not
 * used. A missing required key or
 * entry, any other key, a repeated key and a colour that is not `#rrggbb` are
 * refused with the offending name, never repaired. The app parses nothing at
 * run time; the tokens hold the result.
 */
object GhosttyThemeFile {
    class Refused(message: String) : IllegalArgumentException(message)

    private val KEYS = setOf(
        "background", "foreground", "selection-background", "cursor-color",
        "cursor-text", "selection-foreground", "palette",
    )
    private val COLOUR = Regex("#[0-9a-fA-F]{6}")

    fun parse(file: File): ThemePalette = try {
        parse(file.readText())
    } catch (e: Refused) {
        throw Refused("${file.name}: ${e.message}")
    }

    fun parse(text: String): ThemePalette {
        val values = mutableMapOf<String, Int>()
        val palette = arrayOfNulls<Int>(16)
        fun colour(name: String, value: String): Int {
            if (!COLOUR.matches(value)) throw Refused("$name: \"$value\" is not #rrggbb")
            return value.substring(1).toInt(16)
        }
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val eq = line.indexOf('=')
            if (eq < 0) throw Refused("not a key = value line: \"$line\"")
            val key = line.substring(0, eq).trim()
            val value = line.substring(eq + 1).trim()
            if (key !in KEYS) throw Refused("unknown key $key")
            if (key == "palette") {
                val inner = value.indexOf('=')
                val index = (if (inner < 0) null else value.substring(0, inner).trim().toIntOrNull())
                    ?: throw Refused("palette: \"$value\" is not N=#rrggbb")
                val name = "palette $index"
                if (index !in 0..15) throw Refused("$name: only entries 0 to 15 are read")
                if (palette[index] != null) throw Refused("$name: given twice")
                palette[index] = colour(name, value.substring(inner + 1).trim())
            } else {
                if (key in values) throw Refused("$key: given twice")
                values[key] = colour(key, value)
            }
        }
        for (key in listOf("background", "foreground", "selection-background")) {
            if (key !in values) throw Refused("missing $key")
        }
        palette.forEachIndexed { i, c -> if (c == null) throw Refused("missing palette $i") }
        return ThemePalette(
            bg = values.getValue("background"),
            fg = values.getValue("foreground"),
            selection = values.getValue("selection-background"),
            cursor = values["cursor-color"],
            selectionFg = values["selection-foreground"],
            ansi = palette.map { requireNotNull(it) },
        )
    }
}
