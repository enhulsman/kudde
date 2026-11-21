package dev.kudde.android.ui.themepicker

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.kudde.android.R
import dev.kudde.android.ui.components.SubScreenTopBar
import dev.kudde.android.ui.theme.Appearance
import dev.kudde.android.ui.theme.KuddeBorder
import dev.kudde.android.ui.theme.KuddeLayout
import dev.kudde.android.ui.theme.KuddeRadius
import dev.kudde.android.ui.theme.KuddeSpacing
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.KuddeType
import dev.kudde.android.ui.theme.ThemeLists
import dev.kudde.android.ui.theme.ThemeName
import dev.kudde.android.ui.theme.ThemeSetting
import dev.kudde.android.ui.theme.isSecondStep
import dev.kudde.android.ui.theme.kuddeColors
import dev.kudde.android.ui.theme.themeLists

// The Theme screen, renders 28 and 29 (design/checkpoints/28-theme-dark.png,
// 29-theme-light.png; sizes from .trow, .tswatch, .tline, .caption and .mcard
// in design/renders/screens.html; design D8). Three cards in one scrolling
// column, always in the same order: Appearance, the dark list, the light list.
// A tap applies and keeps the choice at once; there is no save step.

/** What the screen shows: the stored choices and the lists on offer. */
@Immutable
data class ThemeScreenUi(
    val appearance: Appearance,
    val dark: ThemeName,
    val light: ThemeName,
    val lists: ThemeLists,
) {
    /** The second step's themes are on offer: the line under the lists says where the others come from. */
    val secondStep: Boolean get() = isSecondStep(lists.dark + lists.light)
}

// Render 28's sizes without a token of their own: the row's name (.tname,
// 15.5 sp), the captions (12.5 sp, as on Machines), the line under the lists
// (13 sp at 1.45), the 56 dp row and the swatch.
private val rowName = KuddeType.settingRow.copy(fontSize = 15.5.sp)
private val caption = KuddeType.sectionHeader.copy(fontSize = 12.5.sp)
private val line = KuddeType.secondary.copy(lineHeight = 1.45.em)
private val rowMinHeight = 56.dp
private val swatchWidth = 56.dp
private val swatchHeight = 32.dp
private val dot = 9.dp

@Composable
fun ThemeScreen(
    ui: ThemeScreenUi,
    onAppearance: (Appearance) -> Unit,
    onPick: (ThemeName) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = KuddeTheme.colors
    Column(
        modifier
            .fillMaxSize()
            .background(c.chrome)
            .safeDrawingPadding()
            // A fresh state each time the screen opens: it opens at its top.
            .verticalScroll(rememberScrollState()),
    ) {
        SubScreenTopBar(stringResource(R.string.theme_title), stringResource(R.string.back), onBack)
        Caption(stringResource(R.string.theme_appearance))
        Card {
            val appearances = listOf(
                Appearance.System to R.string.theme_follow_phone,
                Appearance.Dark to R.string.theme_always_dark,
                Appearance.Light to R.string.theme_always_light,
            )
            appearances.forEachIndexed { i, (choice, label) ->
                ChoiceRow(stringResource(label), ui.appearance == choice, first = i == 0, swatch = null) { onAppearance(choice) }
            }
        }
        Caption(stringResource(R.string.theme_in_dark_mode))
        ThemeCard(ui.lists.dark, ui.dark, onPick)
        Caption(stringResource(R.string.theme_in_light_mode))
        ThemeCard(ui.lists.light, ui.light, onPick)
        BasicText(
            stringResource(if (ui.secondStep) R.string.theme_line_second_step else R.string.theme_line_desk),
            Modifier.padding(start = 32.dp, end = 32.dp, top = KuddeSpacing.s2, bottom = 18.dp),
            style = line.copy(color = c.muted),
        )
        Spacer(Modifier.height(KuddeSpacing.s8))
    }
}

/** The screen fed by the stored setting; a tap stores the choice, and the theme follows it app-wide. */
@Composable
fun ThemeRoute(setting: ThemeSetting, onBack: () -> Unit) {
    val appearance by setting.appearance.collectAsState()
    val dark by setting.dark.collectAsState()
    val light by setting.light.collectAsState()
    ThemeScreen(
        ThemeScreenUi(appearance, dark, light, themeLists(setting.offered)),
        onAppearance = setting::setAppearance,
        onPick = setting::pick,
        onBack = onBack,
    )
}

@Composable
private fun ThemeCard(themes: List<ThemeName>, chosen: ThemeName, onPick: (ThemeName) -> Unit) {
    Card {
        themes.forEachIndexed { i, theme ->
            ChoiceRow(theme.label, theme == chosen, first = i == 0, swatch = theme) { onPick(theme) }
        }
    }
}

@Composable
private fun Caption(text: String) {
    BasicText(
        text,
        Modifier.padding(start = 32.dp, end = 32.dp, top = KuddeSpacing.s6, bottom = KuddeSpacing.s8),
        style = caption.copy(color = KuddeTheme.colors.dimText),
    )
}

/** Machines' card (.mcard): popover, 16 dp radius, a thin border; its rows are one choice group. */
@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    val c = KuddeTheme.colors
    val shape = RoundedCornerShape(KuddeRadius.machineCard)
    Column(
        Modifier
            .padding(start = KuddeLayout.screenPaddingX, end = KuddeLayout.screenPaddingX, bottom = KuddeSpacing.s14)
            .fillMaxWidth()
            .clip(shape)
            .background(c.popover)
            .border(KuddeBorder.thin, c.border, shape)
            // A CSS border takes room; a Compose border is drawn over the content.
            .padding(KuddeBorder.thin)
            .selectableGroup(),
        content = content,
    )
}

/**
 * One choice: the whole row is the target, a screen reader hears its name and
 * whether it is selected; the swatch is silent. The check marks the chosen one.
 */
@Composable
private fun ChoiceRow(label: String, selected: Boolean, first: Boolean, swatch: ThemeName?, onClick: () -> Unit) {
    val c = KuddeTheme.colors
    Column {
        if (!first) Box(Modifier.fillMaxWidth().height(KuddeBorder.thin).background(c.border))
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = rowMinHeight)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
                .padding(horizontal = KuddeSpacing.s16, vertical = KuddeSpacing.s4),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KuddeSpacing.s14),
        ) {
            swatch?.let { Swatch(it) }
            // Wraps under itself at large font sizes; never cut.
            BasicText(label, Modifier.weight(1f).padding(vertical = KuddeSpacing.s8), style = rowName.copy(color = c.fg))
            if (selected) CheckIcon(c.fg)
        }
    }
}

/**
 * The swatch (design D8): about 56 x 32 dp, radius 8, a thin border in the
 * showing theme's border colour, filled with [theme]'s terminal background;
 * "Aa" in the terminal type and [theme]'s terminal text, then [theme]'s
 * working, needs-you and done dots. Drawn in its own theme, not the showing
 * one. A picture: its "Aa" keeps its size at large font sizes, and it is not read.
 */
@Composable
private fun Swatch(theme: ThemeName) {
    val own = kuddeColors(theme)
    val shape = RoundedCornerShape(KuddeRadius.key)
    val aa = with(LocalDensity.current) { 11.dp.toSp() }
    Row(
        Modifier
            .size(swatchWidth, swatchHeight)
            .clip(shape)
            .background(own.bg)
            .border(KuddeBorder.thin, KuddeTheme.colors.border, shape)
            .padding(horizontal = KuddeSpacing.s4)
            .clearAndSetSemantics {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KuddeSpacing.s2),
    ) {
        BasicText(
            "Aa",
            Modifier.padding(end = 1.dp),
            style = KuddeType.cardMsg.copy(color = own.termFg, fontSize = aa, lineHeight = aa),
            maxLines = 1,
            softWrap = false,
        )
        for (colour in listOf(own.working, own.blocked, own.done)) {
            Box(Modifier.size(dot).clip(CircleShape).background(colour))
        }
    }
}

/** Render 28's check (24-unit viewBox, stroke 2), 20 dp. */
@Composable
private fun CheckIcon(color: Color) {
    Canvas(Modifier.size(20.dp)) {
        val unit = size.width / 24f
        val path = Path().apply {
            moveTo(5f * unit, 12.5f * unit)
            lineTo(9.5f * unit, 17f * unit)
            lineTo(19f * unit, 7.5f * unit)
        }
        drawPath(path, color, style = Stroke(width = 2f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
