package us.projectplanner.android.ui.orgsettings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.OrganisationHubPeople
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.WholeWordsAutoSize
import us.projectplanner.android.ui.settings.InitialsAvatar
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily

// The Organisation settings hub's people lines (parity A70), as iOS `OrganisationSettingsHubView`.

/** iOS `shortCreatedLabel`: "Oct '26" from the organisation's day. English months, as iOS spells them. Display only. */
internal fun sinceMonth(dayKey: String?): String? {
    val parts = dayKey?.split('-')?.takeIf { it.size == 3 } ?: return null
    val month = SINCE_MONTHS.getOrNull((parts[1].toIntOrNull() ?: return null) - 1) ?: return null
    return "$month '${parts[0].takeLast(2)}"
}

private val SINCE_MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** The row under the company name on the navy header: the owner with "· you", and "Since Oct '26". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OrgOwnerLine(people: OrganisationHubPeople) {
    val owner = people.owner
    val since = sinceMonth(people.sinceDayKey)
    if (owner == AccountLoad.Loading && since == null) return
    val shape = RoundedCornerShape(18.dp)
    FlowRow(
        Modifier.padding(top = 16.dp).fillMaxWidth().clip(shape).background(PPColor.OnNavyFill).border(0.5.dp, PPColor.OnNavyStroke, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp).testTag("organisationSettingsHub.owner"),
        horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (owner == AccountLoad.RulesUnavailable) Column {
            OwnerLabel()
            RulesUnavailableRow("organisationSettingsHub.owner", modifier = Modifier, onNavy = true, style = MaterialTheme.typography.bodyMedium, wordsTag = "organisationSettingsHub.ownerName")
        } else if (owner != AccountLoad.Loading) {
            val line = (owner as? AccountLoad.Ready)?.value
            val name = line?.name ?: "—"
            Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                // iOS draws the circle for "—" too, when nobody on the roster is the owner.
                if (owner is AccountLoad.Ready) {
                    InitialsAvatar(name, 30.dp, PPFamily.People.gradient)
                    Spacer(Modifier.width(10.dp))
                }
                Column(Modifier.weight(1f, fill = false)) {
                    OwnerLabel()
                    val shown = if (line?.isYou == true) stringResource(R.string.org_owner_you, name) else name
                    // Full size over as many lines as it needs, and smaller only when a surname is wider than the line, so no
                    // name is split mid-word (known issue #471 (6)).
                    Text(
                        // iOS: "· you" is plain and dimmer than the name.
                        buildAnnotatedString {
                            append(shown)
                            addStyle(SpanStyle(color = PPColor.OnNavySecondary, fontWeight = FontWeight.Normal), name.length, shown.length)
                        },
                        autoSize = WholeWordsAutoSize(MaterialTheme.typography.bodyMedium.fontSize, minScale = 1f, lines = 1),
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = Color.White, modifier = Modifier.testTag("organisationSettingsHub.ownerName"),
                    )
                }
            }
        }
        since?.let {
            Text(
                stringResource(R.string.org_since, it), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = Color.White,
                modifier = Modifier.clip(CircleShape).background(PPColor.OnNavyFill).border(0.5.dp, PPColor.OnNavyStroke, CircleShape)
                    .heightIn(min = 26.dp).padding(horizontal = 10.dp, vertical = 5.dp).testTag("organisationSettingsHub.since"),
            )
        }
    }
}

@Composable
private fun OwnerLabel() =
    Text(stringResource(R.string.org_owner_label), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, letterSpacing = 1.1.sp, color = PPColor.OnNavySecondary)

/** Under "Schedule options": iOS `scheduleOptionsSubtitle`, counting `enabledScheduleLocations`. */
@Composable
internal fun scheduleOptionsSubtitle(locations: List<String>): String = pluralStringResource(R.plurals.org_schedule_options_count, locations.size, locations.size)

/**
 * Under "Roles & permissions": iOS `roleCountsSubtitle`. Nothing while the roster is still loading. The whole row is a button to
 * Manage users, so "Couldn't load the rules — try again" has none of its own here: Manage users has it, and it is asked for
 * again with the owner's line.
 */
@Composable
internal fun roleCountsSubtitle(people: OrganisationHubPeople): String? = when (val counts = people.roleCounts) {
    AccountLoad.Loading -> null
    AccountLoad.RulesUnavailable -> stringResource(R.string.engine_failed)
    is AccountLoad.Ready -> counts.value
}
