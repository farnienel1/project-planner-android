package us.projectplanner.android.ui.switchorg

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Apartment
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.MembershipRow
import us.projectplanner.android.rulebook.OrganizationSwitcherText
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.barButtonFontSize
import us.projectplanner.android.ui.components.PageRefresh
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.settings.FamilyTile
import us.projectplanner.android.ui.settings.SettingsCard
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.ppDynamic
import java.util.UUID

/**
 * iOS `SwitchOrganisationView`: navy bar "Switch organisation", the "Work across teams" card, YOUR ORGANISATIONS (the
 * open one marked Active), the note that new organisations are set up by an administrator, and the error line. From
 * Settings it is a pushed page ([onBack]); from a gate it is a sheet with "Close" ([onClose]). [uid], [activeId],
 * [activeName] and [excludedId]: see [SwitchOrganisationViewModel.open].
 */
@Composable
fun SwitchOrganisationScreen(
    viewModel: SwitchOrganisationViewModel,
    uid: String,
    activeId: String?,
    activeName: String?,
    excludedId: String? = null,
    onBack: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
) {
    // Forgotten when the page closes; kept while the phone turns.
    val visit = rememberSaveable { UUID.randomUUID().toString() }
    LaunchedEffect(viewModel, visit) { viewModel.open(visit, uid, activeId, activeName, excludedId) }
    DisposableEffect(viewModel, visit) { onDispose { viewModel.left(visit) } }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    SwitchOrganisationContent(ui, onChoose = viewModel::choose, onRefresh = viewModel::refresh, onBack = onBack, onClose = onClose)
}

@Composable
fun SwitchOrganisationContent(
    ui: SwitchOrganisationUi,
    onChoose: (MembershipRow) -> Unit,
    onRefresh: () -> Unit,
    onBack: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
) {
    PPPage(
        plainBar = true,
        title = stringResource(R.string.switch_org_title),
        tag = "switchOrganisation",
        // A gate passes Close ([onClose]), which takes Back's place.
        onBack = onBack.takeIf { onClose == null },
        // iOS `.refreshable { await reloadMemberships() }`: the memberships are read again (no outbox pass, as iOS).
        refresh = PageRefresh(ui.refreshing, onRefresh),
        // A gate's sheet: iOS `ToolbarItem(placement: .cancellationAction)`, "Close" at the start of the bar.
        leading = if (onClose == null) null else ({
            TextButton(onClick = onClose, modifier = Modifier.testTag("switchOrganisation.close")) {
                // 17, growing with the text size up to 1.3× ([barButtonFontSize]), so "Close" never crowds the title.
                Text(stringResource(R.string.close), color = Color.White, fontSize = barButtonFontSize(), maxLines = 1)
            }
        }),
    ) {
        item { IntroCard() }
        val rows = ui.rows
        val text = ui.text
        when {
            ui.rulesUnavailable -> item { RulesUnavailableRow("switchOrganisation", onRefresh, Modifier.padding(24.dp)) }
            rows == null || text == null -> item {
                Row(Modifier.fillMaxWidth().padding(vertical = 28.dp).testTag("switchOrganisation.loading"), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.switch_org_loading), color = PPInk.Ink2)
                }
            }
            rows.isEmpty() -> item { EmptyState(ui.notRead, onRefresh) }
            else -> {
                item { GroupTitle(stringResource(R.string.switch_org_section)) }
                item {
                    SettingsCard(tag = "switchOrganisation.list") {
                        rows.forEachIndexed { index, row ->
                            MembershipRowView(row, text, busy = ui.switchingId == row.id, enabled = ui.offlineMessage == null && ui.switchingId == null) { onChoose(row) }
                            if (index != rows.lastIndex) RowDivider(start = 61.dp)
                        }
                    }
                }
                ui.offlineMessage?.let { message ->
                    item {
                        Text(message, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp).testTag("switchOrganisation.offline"))
                    }
                }
            }
        }
        item {
            Text(
                stringResource(R.string.switch_org_web_note),
                style = MaterialTheme.typography.bodySmall,
                color = PPInk.Ink2,
                modifier = Modifier.padding(horizontal = 16.dp).padding(top = 16.dp).fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp)).background(PPInk.SlateTint).padding(14.dp).testTag("switchOrganisation.webNote"),
            )
        }
        if (ui.refusal != null || ui.error != null) {
            item {
                Text(
                    ui.refusal ?: ui.error?.let { stringResource(it) }.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = PPInk.RedText,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).spokenWhenItAppears().testTag("switchOrganisation.error"),
                )
            }
        }
    }
}

@Composable
private fun IntroCard() {
    SettingsCard(modifier = Modifier.padding(top = 8.dp), tag = "switchOrganisation.intro") {
        Column(Modifier.padding(14.dp)) {
            Text(stringResource(R.string.switch_org_intro_title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            Spacer(Modifier.size(8.dp))
            Text(stringResource(R.string.switch_org_intro_body), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
        }
    }
}

@Composable
private fun EmptyState(notRead: Boolean, onRefresh: () -> Unit) {
    // iOS refreshes by pulling down (the page has that too); a tap on the card also reloads, as before.
    SettingsCard(modifier = Modifier.padding(top = 16.dp), tag = "switchOrganisation.empty") {
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onRefresh).padding(14.dp)) {
            Text(stringResource(if (notRead) R.string.list_not_read_failed else R.string.switch_org_empty_title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            Spacer(Modifier.size(8.dp))
            Text(stringResource(if (notRead) R.string.list_not_read_failed_message else R.string.switch_org_empty_body), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
        }
    }
}

/** iOS `ProjectWorksRevampColors.upcomingAmber` (the Trial pill), light and dark. */
internal val TrialAmber: Color get() = ppDynamic(Color(0xFF854F0B), Color(0xFFF4C460))

/**
 * iOS `membershipRow`. Name, role, Trial / Locked pills, the note, Active and access are the rulebook's
 * (`organizationSwitcherRows`, `ORGANIZATION_SWITCHER_TEXT`); "Not available on Android yet" is Android's own refusal
 * for a company the rulebook lets in that Android can't open yet (P46, known issues #40 and #170).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MembershipRowView(row: MembershipRow, text: OrganizationSwitcherText, busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val choosable = enabled && row.canBeChosen()
    Row(
        Modifier.fillMaxWidth()
            .then(if (choosable) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 13.dp)
            .testTag("switchOrganisation.row.${row.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FamilyTile(Icons.Rounded.Apartment, if (row.isOpen) PPFamily.Plan else PPFamily.System)
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(row.name, style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink)
            Spacer(Modifier.size(3.dp))
            // Large text on a small phone has no room for all three beside each other.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(row.role, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink2)
                if (row.isTrial) Pill(text.trialPill, TrialAmber.copy(alpha = 0.18f), "switchOrganisation.row.${row.id}.trial")
                if (row.trialAccessBlocked) Pill(text.lockedPill, PPColor.Danger.copy(alpha = 0.12f), "switchOrganisation.row.${row.id}.locked")
            }
            val note = row.note
            if (note != null) {
                Spacer(Modifier.size(3.dp))
                Text(note, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink2, modifier = Modifier.testTag("switchOrganisation.row.${row.id}.lapsed"))
            }
        }
        Spacer(Modifier.width(8.dp))
        when {
            busy -> CircularProgressIndicator(Modifier.size(18.dp).testTag("switchOrganisation.row.${row.id}.switching"), strokeWidth = 2.dp)
            row.isOpen -> Text(
                text.current,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = PPColor.Brand,
                modifier = Modifier.clip(CircleShape).background(PPColor.Brand.copy(alpha = 0.12f)).padding(horizontal = 8.dp, vertical = 4.dp)
                    .testTag("switchOrganisation.row.${row.id}.active"),
            )
            !row.subscriptionHasAccess -> Unit
            // iOS: the lock for a blocked trial (`!isActive`).
            row.trialAccessBlocked -> Icon(
                Icons.Rounded.Lock,
                contentDescription = null,
                tint = PPColor.Danger.copy(alpha = 0.8f),
                modifier = Modifier.size(18.dp).testTag("switchOrganisation.row.${row.id}.lock"),
            )
            else -> Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPInk.Ink3)
        }
    }
}

/** iOS's Trial / Locked capsule: caption, secondary text on a tinted capsule. */
@Composable
private fun Pill(label: String, background: Color, tag: String) {
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Medium,
        color = PPInk.Ink2,
        modifier = Modifier.clip(CircleShape).background(background).padding(horizontal = 6.dp, vertical = 2.dp).testTag(tag),
    )
}
