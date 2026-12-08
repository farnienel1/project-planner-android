package us.projectplanner.android.ui.site

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.theme.PPColor
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A site page's data as the shared page state. */
fun <T> SiteState<T>.asPage(): PageState<T> = when (this) {
    SiteState.Loading -> PageState.Loading
    SiteState.RulesUnavailable -> PageState.RulesUnavailable
    is SiteState.Ready -> PageState.Ready(value, offline)
}

/** Display only: dates and moments written the iPhone's way, in the organisation's zone (never the phone's). */
object SiteText {
    private val day = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)
    private val weekday = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.UK)
    private val moment = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.UK)

    /** "11 Dec 2026" from a day key; the key itself when it is not one. */
    fun day(dayKey: String?): String = dayKey?.let { runCatching { LocalDate.parse(it).format(day) }.getOrDefault(it) }.orEmpty()

    /** "Fri 11 Dec 2026" from a day key (the site map's day label, iOS "EEE d MMM yyyy"). */
    fun weekday(dayKey: String?): String = dayKey?.let { runCatching { LocalDate.parse(it).format(weekday) }.getOrDefault(it) }.orEmpty()

    /** "11 Dec 2026, 14:05" for a moment, in [timeZone]. */
    fun moment(ms: Long?, timeZone: String): String = ms?.let {
        runCatching { Instant.ofEpochMilli(it).atZone(ZoneId.of(timeZone)).format(moment) }.getOrNull()
    }.orEmpty()

    /** "11 Dec 2026" for a moment, in [timeZone]. */
    fun momentDay(ms: Long?, timeZone: String): String = ms?.let {
        runCatching { Instant.ofEpochMilli(it).atZone(ZoneId.of(timeZone)).format(day) }.getOrNull()
    }.orEmpty()

    /** Hours as the iPhone writes them (`formatHours`): "8", "7.5". */
    fun hours(value: Double): String =
        if (kotlin.math.abs(value - Math.rint(value)) < 0.05) String.format(Locale.UK, "%.0f", value) else String.format(Locale.UK, "%.1f", value)
}

/**
 * Opens a file link the rulebook's `safeExternalUrl` accepted, in the phone's browser or viewer. [url] is that answer;
 * nothing else is ever opened. Returns false when no app can open it.
 */
fun openSafeLink(context: Context, url: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: ActivityNotFoundException) {
    false
}

/** A small capsule (VO number, type, "From tracker"). */
@Composable
fun SitePill(text: String, colour: Color, tint: Color, modifier: Modifier = Modifier, tag: String? = null) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = colour,
        modifier = modifier.clip(RoundedCornerShape(7.dp)).background(tint).padding(horizontal = 8.dp, vertical = 4.dp)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
    )
}

/** A grey chip ("8 hrs", "2 materials"). */
@Composable
fun SiteChip(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = PPInk.Ink2,
        modifier = Modifier.clip(CircleShape).background(PPInk.SlateTint).padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/** The navy header's stats row (iOS `PPStat`): value over label, divided. */
@Composable
fun HeaderStats(stats: List<Triple<String, String, Boolean>>, tag: String) {
    Row(Modifier.fillMaxWidth().padding(top = 18.dp).testTag(tag), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        stats.forEach { (value, label, highlight) ->
            Column(Modifier.weight(1f)) {
                Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = if (highlight) PPColor.WarningAmber else Color.White)
                Text(label, style = MaterialTheme.typography.bodySmall, color = PPColor.OnNavySecondary)
            }
        }
    }
}

/** A short eyebrow line above a navy page's title ("P100 · Project"). */
@Composable
fun Eyebrow(text: String) {
    if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = PPColor.OnNavyCaption, modifier = Modifier.padding(top = 2.dp))
}

/** "P100 · High Street" (iOS `VariationNumbering.parentName`): display only. */
fun jobLine(jobNumber: String, siteName: String): String = listOf(jobNumber.trim(), siteName.trim()).filter { it.isNotEmpty() }.joinToString(" · ")
