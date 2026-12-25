package us.projectplanner.android.ui.site

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.ui.components.LocalOnNavy
import us.projectplanner.android.ui.components.NavyStat
import us.projectplanner.android.ui.components.NavyStats
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.statTint
import us.projectplanner.android.ui.theme.PPColor
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A site page's data as the shared page state. */
fun <T> SiteState<T>.asPage(): PageState<T> = when (this) {
    SiteState.Loading -> PageState.Loading
    SiteState.RulesUnavailable -> PageState.RulesUnavailable
    is SiteState.Ready -> PageState.Ready(value, offline)
}

/**
 * Display only. Day texts come from the rulebook (`taskDateText`, `deadlineDayText`, `variationDateText`, worked out in
 * the data layer). The rulebook exports no date-and-time text, so [moment] stays here (known issue, proposal P28):
 * "11 Dec 2026, 14:05" in the organisation's zone (never the phone's).
 */
object SiteText {
    private val moment = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.UK)

    /** "11 Dec 2026, 14:05" for a moment, in [timeZone]. */
    fun moment(ms: Long?, timeZone: String): String = ms?.let {
        runCatching { Instant.ofEpochMilli(it).atZone(ZoneId.of(timeZone)).format(moment) }.getOrNull()
    }.orEmpty()

    /**
     * Hours as the iPhone writes them (`formatHours`): "8", "7.5". A quarter hour is "7.2" and "7.8", as Swift's "%.1f"
     * rounds a half to the even digit; Java's own "%.1f" makes it "7.3".
     */
    fun hours(value: Double): String =
        if (kotlin.math.abs(value - Math.rint(value)) < 0.05) String.format(Locale.UK, "%.0f", value)
        else BigDecimal(value).setScale(1, RoundingMode.HALF_EVEN).toPlainString()
}

/** The keyboard of a variation's and an audit's fields: words start with a capital letter, as the iPhone's; a number has none. */
internal fun siteKeyboard(decimal: Boolean = false, imeAction: ImeAction = ImeAction.Default) = KeyboardOptions(
    capitalization = if (decimal) KeyboardCapitalization.None else KeyboardCapitalization.Sentences,
    keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Text,
    imeAction = imeAction,
)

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
        color = PPInk.textFor(colour),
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

/** The navy header's figures (iOS `PPStat`), 18 under what is above them: value, label, and amber when it is worth a look. */
@Composable
fun HeaderStats(stats: List<Triple<String, String, Boolean>>, tag: String) = NavyStats(
    stats.mapIndexed { index, (value, label, highlight) -> NavyStat(value, label, "$tag.$index", tint = statTint(highlight)) },
    Modifier.padding(top = 18.dp).testTag(tag),
)

/** A short eyebrow line above a navy page's title ("P100 · Project"); in [PPInk.Ink2] under the system bar ([LocalOnNavy]). */
@Composable
fun Eyebrow(text: String) {
    val colour = if (LocalOnNavy.current) PPColor.OnNavyCaption else PPInk.Ink2
    if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = colour, modifier = Modifier.padding(top = 2.dp))
}

/** "P100 · High Street" (iOS `VariationNumbering.parentName`): display only. */
fun jobLine(jobNumber: String, siteName: String): String = listOf(jobNumber.trim(), siteName.trim()).filter { it.isNotEmpty() }.joinToString(" · ")
