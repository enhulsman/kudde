package dev.kudde.android.ui.chat

// The working line's word themes (verb-themes change; chat-view "The working
// line's words are a phone setting"). Every text of the change sits in this
// file, so a reworded text is one edit here.
//
// TEXT PENDING: the theme names, every word but Herd's, and the row and dialog
// texts below are not yet approved by the owner (verb-themes proposal,
// "Texts"). Herd's words are today's, unchanged.

/** A set of words for the working line, kept by [stored], a fixed name independent of the Kotlin name. */
enum class VerbTheme(val stored: String) {
    Herd("herd"),
    Kitchen("kitchen"),
    Workshop("workshop"),
    Plain("plain"),
    ;

    companion object {
        val Default = Herd

        /** The theme stored as [name]; [Default] for anything else, a differently cased name included. */
        fun fromStored(name: String?): VerbTheme = entries.firstOrNull { it.stored == name } ?: Default
    }
}

/** The texts of the "Working line" row and its dialog (TEXT PENDING). */
object WorkingLineTexts {
    const val ROW = "Working line"
    const val DIALOG_TITLE = "Working line"
    const val DIALOG_NOTE = "The words beside the sheep while an agent works."
    const val DONE = "Done"
}

/** What the herd is up to, one at a time: Herd's words, today's list. */
val WORKING_VERBS = listOf(
    "Herding", "Rounding up", "Ruminating", "Grazing", "Mustering", "Wrangling", "Shepherding",
    "Corralling", "Trotting along", "Chewing the cud", "Counting sheep", "Mending fences",
    "Crossing the pasture", "Whistling for the dog",
)

private val KITCHEN = listOf(
    "Simmering", "Stirring", "Kneading", "Whisking", "Seasoning", "Chopping", "Tasting",
    "Proofing the dough", "Reducing the sauce", "Rolling out", "Folding in", "Letting it rest",
    "Plating up", "Washing up",
)

private val WORKSHOP = listOf(
    "Measuring twice", "Sawing", "Planing", "Sanding", "Chiselling", "Clamping", "Gluing",
    "Drilling", "Fitting", "Tightening", "Oiling", "Filing", "Sharpening the tools", "Sweeping up",
)

private val PLAIN = listOf("Working")

/** The theme's name as the row and the dialog show it. */
fun verbThemeName(theme: VerbTheme): String = when (theme) {
    VerbTheme.Herd -> "Herd"
    VerbTheme.Kitchen -> "Kitchen"
    VerbTheme.Workshop -> "Workshop"
    VerbTheme.Plain -> "Plain"
}

/** The theme's words in the order the line shows them. */
fun verbWords(theme: VerbTheme): List<String> = when (theme) {
    VerbTheme.Herd -> WORKING_VERBS
    VerbTheme.Kitchen -> KITCHEN
    VerbTheme.Workshop -> WORKSHOP
    VerbTheme.Plain -> PLAIN
}

/** The row's second line: "Herd: Herding, Rounding up…"; a one-word theme names its one word. */
fun verbThemeDetail(theme: VerbTheme): String =
    "${verbThemeName(theme)}: ${verbWords(theme).take(2).joinToString(", ")}…"

/** A choice's sample in the dialog: the theme's first three words. */
fun verbThemeSample(theme: VerbTheme): String = verbWords(theme).take(3).joinToString(", ")
