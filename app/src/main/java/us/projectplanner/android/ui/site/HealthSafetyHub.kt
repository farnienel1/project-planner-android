package us.projectplanner.android.ui.site

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.rulebook.HealthSafetyHubStats
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.figure

/*
 * The manager Hub tab (parity A54). iOS: `ProjectHealthSafetyView.swift` `managerHub` (:1472) with `HSStatTile`
 * (`HSComponents.swift`). Every figure is the rulebook's (`healthSafetyHubStats`).
 */

/** iOS `managerHub`'s first card: "Manager access" on the blue hero (darkened so its white text passes 4.5:1). */
@Composable
internal fun ManagerAccessCard() {
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(listOf(HeroBlue, HeroBlueDeep))).padding(16.dp).testTag("healthSafety.hub.access"),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(stringResource(R.string.hs_manager_access), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Color.White)
            Text(stringResource(R.string.hs_manager_access_message), style = MaterialTheme.typography.bodySmall, color = Color.White)
        }
    }
}

/** One of the Hub's figures (iOS `HSStatTile`). */
internal data class HubStat(val key: String, val value: Int, val label: Int, val opens: String)

/**
 * iOS `managerHub`'s "This project" tiles: Talks issued and Awaiting signatures (open Tracking), RAMS documents (open
 * RAMS) and Scheduled talks (open the scheduled page). A scheduled talk is not counted as issued, nor its signatures as
 * awaiting, until its time (`healthSafetyHubStats`, iOS `visibleIssues`).
 */
internal fun hubStats(stats: HealthSafetyHubStats): List<HubStat> = listOf(
    HubStat("issued", stats.talksIssued, R.string.hs_talks_issued, "tracking"),
    HubStat("awaiting", stats.awaitingSignatures, R.string.hs_awaiting_signatures, "tracking"),
    HubStat("rams", stats.ramsDocuments, R.string.hs_rams_documents, "rams"),
    HubStat("scheduled", stats.scheduledTalks, R.string.tbi_scheduled_talks, OPENS_SCHEDULED),
)

/** [HubStat.opens] of the tile that opens the scheduled page, not a tab. */
internal const val OPENS_SCHEDULED = "scheduled"

/** iOS `HSStatTile`'s icon and accent for each tile: ink, amber, blue, violet. */
private fun HubStat.look(): Pair<ImageVector, Color> = when (key) {
    "issued" -> Icons.AutoMirrored.Rounded.Send to HS.NavyIcon
    "awaiting" -> Icons.Rounded.Schedule to HS.Amber
    OPENS_SCHEDULED -> Icons.Rounded.CalendarMonth to HS.Violet
    else -> Icons.Rounded.Description to HS.Blue
}

/**
 * The Hub's tiles two to a row (iOS `LazyVGrid` of two flexible columns, 10 pt apart); a row with one tile keeps it
 * half wide. With the phone's text well above standard the tiles go one to a row: half a small phone's width could not
 * hold "signatures" at 2x, so the label split mid-word (CI 21 Dec, LargeTextSmallScreen). Layout only.
 */
@Composable
internal fun HubStatGrid(stats: List<HubStat>, unread: NotRead? = null, onOpen: (HubStat) -> Unit) {
    val perRow = if (LocalDensity.current.fontScale > 1.3f) 1 else 2
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().testTag("healthSafety.hub.stats"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        stats.chunked(perRow).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { stat -> HubStatTile(stat, unread, onOpen = { onOpen(stat) }, modifier = Modifier.weight(1f).fillMaxHeight()) }
                if (pair.size < perRow) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** iOS `HSStatTile`: the figure with its icon in the accent, the label under it (two lines kept), the whole tile a button. */
@Composable
internal fun HubStatTile(stat: HubStat, unread: NotRead? = null, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val (icon, accent) = stat.look()
    val tone = PPInk.textFor(accent)
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(PPInk.Card).clickable(role = Role.Button, onClick = hsTap(onOpen))
            .padding(14.dp).testTag("healthSafety.hub.stat.${stat.key}"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = tone, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                figure(stat.value.toString(), unread),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.ExtraBold,
                color = tone,
                modifier = Modifier.testTag("healthSafety.hub.stat.${stat.key}.value"),
            )
        }
        Text(
            stringResource(stat.label),
            style = MaterialTheme.typography.bodySmall,
            color = PPInk.Ink2,
            minLines = 2,
            modifier = Modifier.heightIn(min = 32.dp),
        )
    }
}

/** iOS `heroBlue`, darkened (`#2F6BFF` under white is 4.3:1). */
private val HeroBlue = Color(0xFF1E4FD8)
private val HeroBlueDeep = Color(0xFF173FAE)
