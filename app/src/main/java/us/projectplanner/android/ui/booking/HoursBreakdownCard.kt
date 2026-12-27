package us.projectplanner.android.ui.booking

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.R
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.theme.ppDynamic

/** iOS `ProjectWorksRevampColors` (ProjectSmallWorksRevampTokens.swift), light and dark. Display only. */
internal object RevampColors {
    val Canvas: Color get() = ppDynamic(Color(0xFFF7F8FA), Color(0xFF12141A))
    val Surface: Color get() = ppDynamic(Color.White, Color(0xFF1C1F28))
    val Ink: Color get() = ppDynamic(Color(0xFF0B1020), Color(0xFFF3F5F8))

    /** iOS's #6B7280 in light mode, a shade deeper: 4.7:1 on the grouped grey (#F2F2F7), where iOS's is 4.3:1. */
    val Muted: Color get() = ppDynamic(Color(0xFF666D7A), Color(0xFF9EA7B5))
    val Border: Color get() = ppDynamic(Color(0xFFEEF0F3), Color(0xFF2E3240))
    val SearchBorder: Color get() = ppDynamic(Color(0xFFE5E7EB), Color(0xFF383D4C))
    val Blue: Color get() = ppDynamic(Color(0xFF185FA5), Color(0xFF61A7E8))
    val BlueTint: Color get() = ppDynamic(Color(0xFFE6F1FB), Color(0xFF1C2C3F))
    val UpcomingAmber: Color get() = ppDynamic(Color(0xFF854F0B), Color(0xFFF4C460))
    val DisabledFill: Color get() = ppDynamic(Color(0xFFD1D6DE), Color(0xFF434857))
    /** iOS `activeGreen` (#0F6E56 / #4AD3A7): Quick Add's "New booking" line. */
    val ActiveGreen: Color get() = ppDynamic(Color(0xFF0F6E56), Color(0xFF4AD3A7))
    /** iOS `requiredPillFg` (#A32D2D / #F88181): Quick Add's error line. */
    val RequiredPillFg: Color get() = ppDynamic(Color(0xFFA32D2D), Color(0xFFF88181))
    /** iOS `requiredPillBg`: the tint under [RequiredPillFg]. */
    val RequiredPillBg: Color get() = ppDynamic(Color(0xFFFCEBEB), Color(0xFF3D2023))
    /** iOS `jobTypePillInk` on `jobTypePillBg`: the person before "Created by" on a task's page. */
    val JobTypePillInk: Color get() = ppDynamic(Color(0xFF3C3489), Color(0xFFC4B7FD))
    val JobTypePillBg: Color get() = ppDynamic(Color(0xFFEEEDFE), Color(0xFF2C2950))
    /** iOS `endDateFg` on `endDateBg`: the flag before "Due" on a task's page. */
    val EndDateFg: Color get() = ppDynamic(Color(0xFF993C1D), Color(0xFFF0A882))
    val EndDateBg: Color get() = ppDynamic(Color(0xFFFAECE7), Color(0xFF3D2820))
    /** iOS `blueLight` (#378ADD / #7AB8F0): the far end of a progress bar. */
    val BlueLight: Color get() = ppDynamic(Color(0xFF378ADD), Color(0xFF7AB8F0))
    /** iOS `blueFill` (#185FA5 / #2968B0): Quick Add's Save, white words. */
    val BlueFill: Color get() = ppDynamic(Color(0xFF185FA5), Color(0xFF2968B0))
    /**
     * iOS `blue` to `blueLight` behind white initials, from the top left. Dark mode keeps `blueFill` and the light
     * `blueLight` (#378ADD): white is too faint on iOS's own dark pair (#61A7E8, #7AB8F0).
     */
    val InitialsFill: Brush get() = Brush.linearGradient(listOf(BlueFill, Color(0xFF378ADD)))
}

/**
 * The first group of a `bookingHoursBreakdownDays` answer as the card shows it: the rulebook's words, figures and spoken
 * rows, read only (Edit booking and Quick Add).
 */
internal fun breakdownOf(group: JsonElement?): Breakdown? {
    val g = group as? JsonObject ?: return null
    return Breakdown(
        headerDetail = g.text("headerDetail").orEmpty(),
        rows = (g["rows"] as? JsonArray).orEmpty().mapNotNull { r ->
            val row = r as? JsonObject ?: return@mapNotNull null
            BreakdownRow(
                kind = row.text("kind").orEmpty(),
                label = row.text("label").orEmpty(),
                details = (row["details"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content },
                value = row.text("value").orEmpty(),
                accessibilityLabel = row.text("accessibilityLabel")?.ifBlank { null },
            )
        },
    )
}

/**
 * iOS `HoursBreakdownCardView`: "HOW THE HOURS ADD UP" with the day's header detail, then Normal hours / Overtime /
 * Total paid hours (`bookingHoursBreakdownDays`' rows, words and figures as the rulebook gives them). One card for every
 * screen that shows it, as iOS (Edit booking, Quick Add). TalkBack reads a row as the rulebook's `accessibilityLabel`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HoursBreakdownCard(breakdown: Breakdown, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(RevampColors.Canvas)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("booking.hoursBreakdownCard"),
    ) {
        // iOS joins the title and the day's detail into one Text; here they are two texts that flow together (each wraps
        // only between words), so the day's detail stays its own text for TalkBack and tests.
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp).semantics(mergeDescendants = true) { heading() },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.booking_edit_how_hours_add_up).uppercase(),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                color = RevampColors.Muted,
            )
            if (breakdown.headerDetail.isNotBlank()) {
                Text(breakdown.headerDetail, style = MaterialTheme.typography.bodySmall, color = RevampColors.Muted)
            }
        }
        breakdown.rows.forEachIndexed { index, row ->
            val overtime = row.kind == "overtime"
            val total = row.kind == "total"
            if (index > 0 && !overtime && breakdown.rows[index - 1].kind != "overtime") {
                Box(Modifier.fillMaxWidth().height(if (total) 1.5.dp else 1.dp).background(if (total) RevampColors.SearchBorder else RevampColors.Border))
            }
            val ink = if (overtime) RevampColors.UpcomingAmber else RevampColors.Ink
            val spoken = row.accessibilityLabel
            Row(
                Modifier
                    // The tag sits outside the spoken row: `clearAndSetSemantics` hides what comes after it.
                    .testTag("booking.hoursBreakdownRow.${row.kind}")
                    .fillMaxWidth()
                    .padding(vertical = if (overtime) 4.dp else 0.dp)
                    .then(
                        if (overtime) {
                            Modifier.clip(RoundedCornerShape(10.dp))
                                .background(RevampColors.UpcomingAmber.copy(alpha = 0.12f))
                                .border(1.dp, RevampColors.UpcomingAmber.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                        } else Modifier,
                    )
                    // iOS reads the rulebook's spoken row (`accessibilityLabel`) in place of the row's texts.
                    .then(if (spoken != null) Modifier.clearAndSetSemantics { contentDescription = spoken } else Modifier)
                    .padding(horizontal = if (overtime) 12.dp else 0.dp, vertical = if (overtime) 10.dp else 9.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        row.label,
                        style = if (total) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
                        fontWeight = if (total) FontWeight.Bold else FontWeight.SemiBold,
                        color = ink,
                    )
                    row.details.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = if (overtime) RevampColors.UpcomingAmber else RevampColors.Muted) }
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    row.value,
                    style = if (total) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyMedium,
                    fontWeight = if (total) FontWeight.Bold else FontWeight.SemiBold,
                    color = ink,
                )
            }
        }
    }
}
