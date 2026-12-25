package us.projectplanner.android.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.data.HomeCardsState
import us.projectplanner.android.rulebook.OnboardingChecklist
import us.projectplanner.android.rulebook.OnboardingItem
import us.projectplanner.android.rulebook.OrgComplianceReminder
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.spokenByItsRow
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.settings.RemotePhoto
import us.projectplanner.android.ui.settings.SettingsText
import us.projectplanner.android.ui.tabs.MainTab
import us.projectplanner.android.ui.theme.PPSystem
import us.projectplanner.android.ui.theme.PPColor

/** Where a Getting started item or the insurance card goes: a page with its arguments, or a main tab. */
sealed interface HomeCardTarget {
    data class Open(val route: String, val args: Map<String, String> = emptyMap()) : HomeCardTarget
    data class Tab(val name: String) : HomeCardTarget
}

/**
 * A Getting started item's screen, by the rulebook's `destination` (iOS `GettingStartedHomeCard.sheetContent`). The
 * company details, working hours and payment runs open the Organisation settings pages; Projects opens its tab; Manage
 * users and Insurance & accreditations open their pages. An unknown destination opens nothing (null).
 */
internal fun onboardingTarget(destination: String, insuranceTitle: String): HomeCardTarget? = when (destination) {
    "companyDetails" -> HomeCardTarget.Open(Routes.ORGANISATION_SETTINGS_PAGE, mapOf("section" to "company"))
    "workingHours" -> HomeCardTarget.Open(Routes.ORGANISATION_SETTINGS_PAGE, mapOf("section" to "hours"))
    "paymentRuns" -> HomeCardTarget.Open(Routes.ORGANISATION_SETTINGS_PAGE, mapOf("section" to "payRuns"))
    "manageUsers" -> HomeCardTarget.Open(Routes.MANAGE_USERS)
    "projects" -> HomeCardTarget.Tab(MainTab.Projects.name)
    "insuranceAccreditations" -> HomeCardTarget.Open(Routes.INSURANCE_ACCREDITATIONS, mapOf("title" to insuranceTitle))
    else -> null
}

/**
 * Home's admin cards for one state (tests drive it directly). Loading and "nothing to show" draw nothing, as iOS; no
 * rulebook answer says "Couldn't load the rules — try again". The Getting started card sits at the top of the light sheet
 * and the insurance reminder below it, with [between] (Home's Quick actions, as iOS) drawn between them in every state.
 * The card's Hide asks first (`ONBOARDING_DISMISS_CONFIRM`) and then calls [onHide]; [hideProblem] is the last Hide's
 * problem, shown under the items.
 */
@Composable
internal fun HomeCardsContent(
    state: HomeCardsState,
    onRetry: () -> Unit,
    onOpen: (HomeCardTarget) -> Unit,
    hideProblem: HideProblem? = null,
    onHide: () -> Unit = {},
    between: @Composable () -> Unit = {},
) {
    when (state) {
        HomeCardsState.Loading -> between()
        HomeCardsState.RulesUnavailable -> {
            RulesUnavailableRow("home.cards.rulesUnavailable", onRetry, retryTag = "home.cards.retry")
            between()
        }
        is HomeCardsState.Ready -> {
            val insuranceTitle = stringResource(R.string.home_insurance_title)
            if (state.gettingStartedRulesUnavailable) RulesUnavailableRow("home.gettingStarted.rulesUnavailable", onRetry)
            state.gettingStarted?.let { checklist ->
                GettingStartedCard(
                    checklist = checklist,
                    optionalLabel = state.optionalLabel,
                    hideLabel = state.hideLabel,
                    hideConfirm = state.hideConfirm,
                    hideProblem = hideProblem,
                    onHide = onHide,
                ) { destination ->
                    onboardingTarget(destination, insuranceTitle)?.let(onOpen)
                }
            }
            between()
            state.insuranceReminder?.let { reminder ->
                InsuranceReminderCard(reminder) {
                    onOpen(HomeCardTarget.Open(Routes.INSURANCE_ACCREDITATIONS, mapOf("title" to insuranceTitle)))
                }
            }
        }
    }
}

/** "Couldn't load the rules — try again" with Try again, which asks the rulebook again. */
@Composable
private fun RulesUnavailableRow(tag: String, onRetry: () -> Unit, retryTag: String = "$tag.retry") {
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.engine_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = PPInk.Ink2,
            modifier = Modifier.weight(1f),
        )
        // Asks the rulebook again (the answer may have failed once, for example at the organisation's midnight).
        TextButton(onClick = onRetry, modifier = Modifier.testTag(retryTag)) {
            Text(stringResource(R.string.try_again))
        }
    }
}

/**
 * iOS `GettingStartedHomeCard`: title with Hide, subtitle, progress bar and "3 of 6 done", then the items (green tick and
 * struck through when done, "· Optional"), each opening its screen, and the last Hide's problem in red. Hide asks first
 * (iOS `confirmationDialog`: the rulebook's question, a destructive Hide and Cancel). As iOS, the card has no line round it.
 */
@Composable
private fun GettingStartedCard(
    checklist: OnboardingChecklist,
    optionalLabel: String,
    hideLabel: String,
    hideConfirm: String,
    hideProblem: HideProblem?,
    onHide: () -> Unit,
    onItem: (String) -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    val side = cardSide()
    var confirmingHide by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.padding(horizontal = side).padding(top = 12.dp).fillMaxWidth().clip(shape).background(PPInk.Card)
            .padding(14.dp).testTag("home.gettingStarted"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                checklist.title,
                style = SettingsText.Headline,
                color = PPInk.Ink,
                modifier = Modifier.weight(1f).testTag("home.gettingStarted.title"),
            )
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = { confirmingHide = true }, modifier = Modifier.testTag("home.gettingStarted.hide")) {
                Text(hideLabel, style = SettingsText.Subheadline, fontWeight = FontWeight.SemiBold, color = PPColor.Brand)
            }
        }
        Text(checklist.subtitle, style = SettingsText.Footnote, color = PPInk.Ink2)
        LinearProgressIndicator(
            progress = { checklist.progress.toFloat().coerceIn(0f, 1f) },
            color = PPColor.Brand,
            trackColor = PPInk.Line,
            // iOS `ProgressView`: one bar, no gap and no dot at its end.
            gapSize = 0.dp,
            drawStopIndicator = {},
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = checklist.progressLabel }.testTag("home.gettingStarted.progress"),
        )
        Text(checklist.progressLabel, style = SettingsText.Footnote, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, modifier = Modifier.spokenByItsRow().testTag("home.gettingStarted.progressLabel"))
        checklist.items.forEach { item -> GettingStartedItem(item, optionalLabel) { onItem(item.destination) } }
        hideProblem?.let { problem ->
            Text(
                stringResource(
                    when (problem) {
                        HideProblem.NotHidden -> R.string.home_getting_started_hide_failed
                        HideProblem.RulesUnavailable -> R.string.engine_failed
                    },
                ),
                style = SettingsText.Footnote,
                color = PPInk.RedText,
                modifier = Modifier.spokenWhenItAppears().testTag("home.gettingStarted.hideError"),
            )
        }
    }
    if (confirmingHide) {
        AlertDialog(
            onDismissRequest = { confirmingHide = false },
            text = { Text(hideConfirm, modifier = Modifier.testTag("home.gettingStarted.hideConfirm.question")) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingHide = false
                        onHide()
                    },
                    modifier = Modifier.testTag("home.gettingStarted.hideConfirm.hide"),
                ) {
                    Text(hideLabel, color = PPInk.RedText, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingHide = false }, modifier = Modifier.testTag("home.gettingStarted.hideConfirm.cancel")) {
                    Text(stringResource(R.string.home_getting_started_hide_cancel))
                }
            },
        )
    }
}

@Composable
private fun GettingStartedItem(item: OnboardingItem, optionalLabel: String, onClick: () -> Unit) {
    val label = stringResource(if (item.done) R.string.home_getting_started_item_done else R.string.home_getting_started_item_open, item.title)
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = label }
            .testTag("home.gettingStarted.${item.key}"),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            if (item.done) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (item.done) PPInk.Green else PPInk.Ink3,
            modifier = Modifier.size(20.dp).testTag("home.gettingStarted.${item.key}.${if (item.done) "done" else "open"}"),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                if (item.optional) stringResource(R.string.home_getting_started_item_optional, item.title, optionalLabel) else item.title,
                style = SettingsText.Subheadline,
                fontWeight = FontWeight.SemiBold,
                color = if (item.done) PPInk.Ink2 else PPInk.Ink,
                textDecoration = if (item.done) TextDecoration.LineThrough else null,
                // "(optional)" is not in the row's description.
                modifier = if (item.optional) Modifier else Modifier.spokenByItsRow(),
            )
            Text(item.detail, style = SettingsText.Footnote, color = PPInk.Ink2)
        }
        Spacer(Modifier.width(8.dp))
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(18.dp))
    }
}

/** iOS `OrgComplianceHomeReminderCard`: an orange shield, the rulebook's title and detail, a chevron. */
@Composable
private fun InsuranceReminderCard(reminder: OrgComplianceReminder, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val side = cardSide()
    val hint = stringResource(R.string.home_insurance_reminder_hint)
    Row(
        Modifier.padding(horizontal = side).padding(top = 12.dp).fillMaxWidth().clip(shape).background(PPInk.Card)
            .clickable(role = Role.Button, onClickLabel = hint, onClick = onClick).padding(14.dp).testTag("home.orgComplianceReminder"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.VerifiedUser, contentDescription = null, tint = Orange, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(reminder.title, style = SettingsText.Subheadline, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("home.orgComplianceReminder.title"))
            Text(reminder.detail, style = SettingsText.Footnote, color = PPInk.Ink2, modifier = Modifier.testTag("home.orgComplianceReminder.detail"))
        }
        Spacer(Modifier.width(8.dp))
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(18.dp))
    }
}

/**
 * The two cards' distance from the screen's edge: 32, as on the iPhone (their own 16 inside the sheet's 16). Above 1.3×
 * text it is the sheet's 16, so the longest words stay whole.
 */
@Composable
private fun cardSide(): Dp = if (LocalDensity.current.fontScale > 1.3f) 16.dp else 32.dp

/** iOS `.orange` (system orange). */
private val Orange: Color get() = PPSystem.Orange

/**
 * The header's 40dp avatar (iOS `ProfilePhotoAvatar` over initials on blue, with a faint white ring): opens the profile
 * page. Initials until the photo loads, as iOS.
 */
@Composable
internal fun HomeAvatarButton(avatar: HomeAvatar?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.home_profile_open)
    val name = avatar?.name.orEmpty()
    Row(
        modifier.size(40.dp).clip(CircleShape).border(0.5.dp, Color.White.copy(alpha = 0.22f), CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .testTag("home.profile"),
    ) {
        RemotePhoto(avatar?.photoUrl, 40.dp) {
            // iOS Home has its own letters here (`HomeView.profileInitials`), which no rulebook function gives (known issue
            // #167, P258). Drawn as there: 13 points, medium, not growing with the phone's text size.
            val points = with(LocalDensity.current) { 13.dp.toSp() }
            Box(Modifier.size(40.dp).background(PPInk.Blue), contentAlignment = Alignment.Center) {
                Text(
                    name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() },
                    fontSize = points, lineHeight = with(LocalDensity.current) { 16.dp.toSp() }, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1,
                    modifier = Modifier.spokenByItsRow().testTag("home.profile.initials"),
                )
            }
        }
    }
}
