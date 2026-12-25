package us.projectplanner.android.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.data.HomeChips
import us.projectplanner.android.rulebook.HomeOverviewPill
import us.projectplanner.android.ui.components.WholeWordsAutoSize
import us.projectplanner.android.ui.settings.FamilyTile
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily

// Home's "Today's overview" pieces on the navy header (iOS `HomeView` :796–940, `PPHomeComponents.swift`). Drawing
// only: every figure, title, word and gate is the rulebook's, in [HomeFiguresState].

/** iOS `PPColor.onNavyHairline` (white at 12 %): the hairline between two figures. */
private val OnNavyHairline = Color.White.copy(alpha = 0.12f)

/** A figure with no number yet (the warnings scan is running): iOS `WarningsDisplayPhase.homeMetricValue`'s "–". */
@Composable
internal fun figureText(value: Int?): String = value?.toString() ?: stringResource(R.string.home_figure_no_value)

/** iOS ⚙ `home.customize`: `gearshape.fill` in `PPOnNavyCircleButtonStyle(size: 32)`, "Customize dashboard metrics". */
@Composable
internal fun HomeCustomiseButton(onClick: () -> Unit) {
    val label = stringResource(R.string.home_customise_a11y)
    Box(
        Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.12f))
            .border(0.5.dp, Color.White.copy(alpha = 0.22f), CircleShape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label }
            .testTag("home.customize"),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.Settings, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
    }
}

/**
 * iOS `headsUpStatusLabel`: the hi-vis capsule, a 6-point dot and the rulebook's words (`homeTodayStatus`: "Heads up"
 * or "On track"), footnote semibold, 32 high. A label, not a button (as iOS).
 */
@Composable
internal fun HomeStatusPill(status: String) {
    Row(
        Modifier
            .heightIn(min = 32.dp)
            .clip(CircleShape)
            .background(PPColor.HiVis)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("home.status"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(PPColor.HiVisInk))
        Spacer(Modifier.width(6.dp))
        Text(
            status,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = PPColor.HiVisInk,
            maxLines = 1,
            modifier = Modifier.testTag("home.status.text"),
        )
    }
}

/**
 * iOS `overviewStatRow`: the figures side by side, 12 apart, with a hairline between two (`PPStatDivider`), each
 * `PPStat` (the number in title bold, Warnings in amber, the title in caption under it, two lines at most).
 */
@Composable
internal fun HomeFiguresRow(figures: List<HomeOverviewPill>, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().height(IntrinsicSize.Min).testTag("home.figures"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        figures.forEachIndexed { index, figure ->
            if (index > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(OnNavyHairline))
            val value = figureText(figure.value)
            Column(
                Modifier.weight(1f).semantics(mergeDescendants = true) {}.testTag("home.figure.${figure.id}"),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    value,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    // iOS `PPStat`: `.title` rounded bold (PPHomeComponents.swift:200–202).
                    fontFamily = PPFont.Rounded,
                    // iOS `PPStat(highlight:)`: the Warnings figure in amber.
                    color = if (figure.id == WARNINGS_METRIC) PPColor.WarningAmber else Color.White,
                    // iOS has no line limit here. A third of a small phone is narrow for "128" at large text: it shrinks
                    // and is never cut to "12".
                    maxLines = 1,
                    autoSize = WholeWordsAutoSize(MaterialTheme.typography.headlineMedium.fontSize, minScale = 0.6f, lines = 1),
                    modifier = Modifier.testTag("home.figure.${figure.id}.value"),
                )
                Text(
                    figure.title,
                    // iOS `PPStat`: `.caption`.
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Normal,
                    color = PPColor.OnNavyCaption,
                    // iOS `PPStat`: `.lineLimit(2)`, cut with "…".
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("home.figure.${figure.id}.title"),
                )
            }
        }
    }
}

/** The figures had no answer: "Couldn't load the rules — try again", on the navy. */
@Composable
internal fun HomeFiguresUnavailable(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().testTag("home.figures.rulesUnavailable"), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.engine_failed), style = MaterialTheme.typography.bodyMedium, color = Color.White, modifier = Modifier.weight(1f))
        TextButton(onClick = onRetry, modifier = Modifier.testTag("home.figures.retry")) {
            Text(stringResource(R.string.try_again), color = Color.White, fontWeight = FontWeight.SemiBold)
        }
    }
}

/**
 * iOS `homeSecondaryStatusRow` (HomeView.swift:887–913): the Warnings chip (only for people who may open Warnings,
 * `canViewStaffWarnings`; the rulebook's words, `homeWarningsStatusLabel`) and the Tasks chip ("N pending",
 * `homePendingTasks`, P208), side by side, 8 apart, 18 below the figures. As iOS, each chip is drawn whatever the
 * figures do; a chip with no number shows "–" and still opens its page.
 */
@Composable
internal fun HomeStatusChips(chips: HomeChips, onWarnings: () -> Unit, onTasks: () -> Unit, modifier: Modifier = Modifier) {
    val none = stringResource(R.string.home_figure_no_value)
    Row(modifier.fillMaxWidth().height(IntrinsicSize.Min).testTag("home.chips"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (chips.showWarnings) {
            HomeChip(
                icon = { FamilyTile(Icons.Rounded.Warning, PPFamily.Alert, size = 30.dp) },
                title = stringResource(R.string.home_chip_warnings),
                words = chips.warnings ?: none,
                hint = stringResource(R.string.home_chip_warnings_a11y),
                tag = "home.warnings",
                onClick = onWarnings,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
        HomeChip(
            icon = { FamilyTile(Icons.Rounded.Checklist, PPFamily.Plan, size = 30.dp) },
            title = stringResource(R.string.home_chip_tasks),
            words = chips.tasks ?: none,
            hint = stringResource(R.string.home_chip_tasks_a11y),
            tag = "home.tasks",
            onClick = onTasks,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
    }
}

/**
 * iOS `PPStatusChipLabel` in `PPOnNavyChipButtonStyle`: the 30-point family tile, the title in caption at 60 % white,
 * and the value in headline bold with its unit in footnote at 70 % white. As iOS, a value whose first word is a number
 * ("3 active") is drawn as number and unit; any other ("All clear", "Scanning…") whole. Drawing only.
 */
@Composable
private fun HomeChip(
    icon: @Composable () -> Unit,
    title: String,
    words: String?,
    hint: String,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(18.dp)
    val parts = words?.split(" ", limit = 2)
    val number = parts?.takeIf { it.size == 2 && it[0].toIntOrNull() != null }
    Row(
        modifier
            .clip(shape)
            .background(Color.White.copy(alpha = 0.09f))
            .border(0.5.dp, Color.White.copy(alpha = 0.16f), shape)
            .clickable(role = Role.Button, onClickLabel = hint, onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon()
        Spacer(Modifier.width(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Normal, color = Color.White.copy(alpha = 0.6f), modifier = Modifier.testTag("$tag.title"))
            if (words != null) Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    number?.get(0) ?: words,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    // iOS `PPStatusChipLabel`: `.headline` rounded bold (PPHomeComponents.swift:262–264).
                    fontFamily = PPFont.Rounded,
                    color = Color.White,
                    modifier = Modifier.testTag("$tag.value"),
                )
                if (number != null) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        number[1],
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.7f),
                        modifier = Modifier.testTag("$tag.unit"),
                    )
                }
            }
        }
    }
}

/** `HOME_OVERVIEW_METRIC_IDS`' warnings id: iOS draws that figure in amber (`PPStat(highlight:)`). Colour only. */
internal const val WARNINGS_METRIC = "warnings"
