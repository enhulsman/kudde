# Verb themes for the working line (#38)

## Summary for the owner

**Yours to decide** (each with my pick; Ezra allowed an overnight local
build from these picks on 2 December, so a branch shows them in the
morning; nothing is merged, pushed or shipped, and a no costs only the
branch):

1. **The themes and every word in them** (section "Texts", word for word).
   My pick: four themes. **Herd**, today's words, stays the default.
   **Kitchen** and **Workshop** are two other trades with the same feel.
   **Plain** is a single "Working" for anyone who wants no play on words.
2. **Where the setting sits.** My pick: a row "Working line" in the
   Machines screen's "This phone" card, under "Stay connected". Its second
   line names the chosen theme and two of its words. Tapping it opens a
   small dialog with one choice per theme, each with a sample. The other
   way: tapping the row cycles to the next theme in place, as the switch
   rows do (no dialog, but four choices are harder to find that way).
3. **What it changes.** My pick: only the words. The hopping sheep stay
   for every theme (they are the app's mark), and the words still change
   every 4 s in a fixed order. The setting is per phone and applies to
   every chat on it. The desk and the desktop chat are not affected.

**What changes for you:** in Machines, "This phone" gains a "Working line"
row. Pick Kitchen and, while an agent works, the chat's line reads
"Simmering…", "Stirring…" and so on beside the same sheep. Pick Plain and it
reads "Working…" throughout. Nothing changes until you pick something:
Herd is the default.

## Why

The desk agents let you set your own spinner words. The phone's working
line has one fixed herd list. A few themes to pick from give some of that
choice without a text field to fill in.

## What changes

- A phone setting holds the chosen theme (stored by a fixed name, so an
  unknown or missing value reads as Herd and never crashes).
- The working line takes its words from the chosen theme. The rotation,
  the 4 s step and the ellipsis stay as they are.
- A "Working line" row in Machines, "This phone", with a choice dialog.

## Texts

New texts, for approval. Each sits in one marked place in the code, so a
change is one edit.

| Where | Text |
|---|---|
| Machines row | Working line |
| Row, second line | `<theme name>`: `<first word>`, `<second word>`… (for example "Herd: Herding, Rounding up…"; Plain reads "Plain: Working…") |
| Dialog title | Working line |
| Dialog note | The words beside the sheep while an agent works. |
| Each choice | `<theme name>`, with its first three words beneath (Plain: "Working") |
| Dialog button | Done (closes the dialog; a choice takes effect when tapped) |
| Theme names | Herd, Kitchen, Workshop, Retro, Plain, Your own (the dialog's order) |
| "Your own" text box label | Your words, one per line |
| Under the box | Up to 100 lines. An empty list shows Working. |

Herd (today's 14, unchanged): Herding, Rounding up, Ruminating, Grazing,
Mustering, Wrangling, Shepherding, Corralling, Trotting along, Chewing the
cud, Counting sheep, Mending fences, Crossing the pasture, Whistling for the
dog.

Kitchen (14): Simmering, Stirring, Kneading, Whisking, Seasoning, Chopping,
Tasting, Proofing the dough, Reducing the sauce, Rolling out, Folding in,
Letting it rest, Plating up, Washing up.

Workshop (14): Measuring twice, Sawing, Planing, Sanding, Chiselling,
Clamping, Gluing, Drilling, Fitting, Tightening, Oiling, Filing, Sharpening
the tools, Sweeping up.

Plain (1): Working.

Retro (45, the owner's own words, verbatim, added 3 December): Collecting
rings, Going fast, Spin dashing, Defeating Dr. Eggman, Entering the Green
Hill Zone, Bouncing off springs, Running through Chemical Plant Zone,
Turning Super Sonic, Chasing Chaos Emeralds, Rolling into a ball, Breaking
item boxes, Outrunning the screen, Wall jumping, Ground pounding, Throwing
fireballs, Riding Yoshi, Sliding down flagpoles, Hitting the ? block, Eating
power pellets, Chasing ghosts, Clearing the maze, Dodging Blinky, Munching
dots, Catching 'em all, Entering tall grass, Evolving, Visiting the Poke
Center, Checking the Pokedex, Using a Master Ball, Learning a new move,
Training at the gym, Opening a chest, Playing the ocarina, Rolling into
Hyrule Field, Smashing pots, Finding a hidden room, Equipping the Master
Sword, Cooking dubious food, Gliding from a tower, Solving a shrine,
Clearing lines, Waiting for an I-piece, Building a T-spin, Stacking
tetrominoes, Going for a Tetris. Six of them end in an ellipsis at the
largest font size (Entering the Green Hill Zone, Running through Chemical
Plant Zone, Chasing Chaos Emeralds, Visiting the Poke Center, Rolling into
Hyrule Field, Equipping the Master Sword).

Your own (added 3 December): the person's words, one per line, up to 100;
"Working" while there are none. Kept on this phone only.

## Not in this change

- The desk's own spinner words (Claude Code's setting) read from the desk.
- Other animations per theme.
- The desktop chat's working line.

## Capabilities

### Modified Capabilities

- `chat-view`: the working line's words come from the theme the phone's
  setting names.
