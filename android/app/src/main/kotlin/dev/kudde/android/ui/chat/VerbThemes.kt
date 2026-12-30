package dev.kudde.android.ui.chat

// The working line's word themes (verb-themes change; chat-view "The working
// line's words are a phone setting"). Every text of the change sits in this
// file, so a reworded text is one edit here.
//
// The theme names, every word and the row and dialog texts below are
// approved word for word (Ezra, 3 December). Herd's words are today's,
// unchanged.

/** A set of words for the working line, kept by [stored], a fixed name independent of the Kotlin name. */
enum class VerbTheme(val stored: String) {
    Herd("herd"),
    Kitchen("kitchen"),
    Workshop("workshop"),
    Retro("retro"),
    Plain("plain"),

    /** The person's own words, kept by [VerbThemeSetting]; "Working" while there are none. */
    Own("own"),
    ;

    companion object {
        val Default = Herd

        /** The theme stored as [name]; [Default] for anything else, a differently cased name included. */
        fun fromStored(name: String?): VerbTheme = entries.firstOrNull { it.stored == name } ?: Default
    }
}

/** The texts of the "Working line" row and its dialog. */
object WorkingLineTexts {
    const val ROW = "Working line"
    const val DIALOG_TITLE = "Working line"
    const val DIALOG_NOTE = "The words beside the sheep while an agent works."
    const val DONE = "Done"
    const val OWN_LABEL = "Your words, one per line"
    const val OWN_NOTE = "Up to 100 lines. An empty list shows Working."
}

/** The most lines "Your own" keeps. */
const val OWN_MAX = 100

/** Typed or pasted text as "Your own" words: one per line, ends trimmed, blank lines dropped, the first [OWN_MAX] kept in order. */
fun ownWords(text: String): List<String> =
    // Lazily: a long paste is read only up to its 100th phrase (check 237 M2).
    text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(OWN_MAX).toList()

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

// The owner's own words, verbatim (3 December): proper nouns and inner
// punctuation included.
private val RETRO = listOf(
    "Collecting rings",
    "Going fast",
    "Spin dashing",
    "Defeating Dr. Eggman",
    "Entering the Green Hill Zone",
    "Bouncing off springs",
    "Running through Chemical Plant Zone",
    "Turning Super Sonic",
    "Chasing Chaos Emeralds",
    "Rolling into a ball",
    "Breaking item boxes",
    "Outrunning the screen",
    "Wall jumping",
    "Ground pounding",
    "Throwing fireballs",
    "Riding Yoshi",
    "Sliding down flagpoles",
    "Hitting the ? block",
    "Eating power pellets",
    "Chasing ghosts",
    "Clearing the maze",
    "Dodging Blinky",
    "Munching dots",
    "Catching 'em all",
    "Entering tall grass",
    "Evolving",
    "Visiting the Poke Center",
    "Checking the Pokedex",
    "Using a Master Ball",
    "Learning a new move",
    "Training at the gym",
    "Opening a chest",
    "Playing the ocarina",
    "Rolling into Hyrule Field",
    "Smashing pots",
    "Finding a hidden room",
    "Equipping the Master Sword",
    "Cooking dubious food",
    "Gliding from a tower",
    "Solving a shrine",
    "Clearing lines",
    "Waiting for an I-piece",
    "Building a T-spin",
    "Stacking tetrominoes",
    "Going for a Tetris",
)

private val PLAIN = listOf("Working")

/** The theme's name as the row and the dialog show it. */
fun verbThemeName(theme: VerbTheme): String = when (theme) {
    VerbTheme.Herd -> "Herd"
    VerbTheme.Kitchen -> "Kitchen"
    VerbTheme.Workshop -> "Workshop"
    VerbTheme.Retro -> "Retro"
    VerbTheme.Plain -> "Plain"
    VerbTheme.Own -> "Your own"
}

/** The theme's words in the order the line shows them; [own] for "Your own", Plain's while it is empty. */
fun verbWords(theme: VerbTheme, own: List<String> = emptyList()): List<String> = when (theme) {
    VerbTheme.Herd -> WORKING_VERBS
    VerbTheme.Kitchen -> KITCHEN
    VerbTheme.Workshop -> WORKSHOP
    VerbTheme.Retro -> RETRO
    VerbTheme.Plain -> PLAIN
    VerbTheme.Own -> own.ifEmpty { PLAIN }
}

/** The row's second line: "Herd: Herding, Rounding up…"; a one-word theme names its one word. */
fun verbThemeDetail(theme: VerbTheme, own: List<String> = emptyList()): String =
    "${verbThemeName(theme)}: ${verbWords(theme, own).take(2).joinToString(", ")}…"

/** A choice's sample in the dialog: the theme's first three words. */
fun verbThemeSample(theme: VerbTheme, own: List<String> = emptyList()): String =
    verbWords(theme, own).take(3).joinToString(", ")
