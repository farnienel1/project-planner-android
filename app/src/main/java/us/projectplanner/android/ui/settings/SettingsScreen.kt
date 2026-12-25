package us.projectplanner.android.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Help
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Apartment
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.BuildConfig
import us.projectplanner.android.R
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SettingsHub
import us.projectplanner.android.ui.applock.AppLockSettingsRow
import us.projectplanner.android.ui.applock.AppLockState
import us.projectplanner.android.ui.applock.AppLockViewModel
import us.projectplanner.android.ui.components.IosLineLimitShrink
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.gates.SignOutButton
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Navigator
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPAppearance
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.components.ppNavyBackdrop

/**
 * The Settings tab (iOS `SettingsView`). Read only: the rows open pages; Sign out is the only action. Both ways in have
 * iOS's 36-point glass back chevron (`goBackFromSettings`, parity A17): with [onBack] it is the Settings page pushed
 * from the Home profile page's gear (iOS `SettingsView(popsNavigationOnBack: true)`), and Back returns to the profile;
 * without it, it is the tab, and Back shows Home, as iOS's `goBackToPreviousTab` does (`ContentView` answers it with
 * `selectTab(0)`, so Home whichever tab was open before). Navigation only: no rule.
 */
@Composable
fun SettingsScreen(
    session: Session,
    onSignOut: () -> Unit,
    onBack: (() -> Unit)? = null,
    shared: SessionDataViewModel = hiltViewModel(),
    viewModel: SettingsViewModel = hiltViewModel(),
    appLock: AppLockViewModel = hiltViewModel(),
) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    // iOS `onAppear { appLock.refreshBiometry() }`: a fingerprint or screen lock set up meanwhile shows at once.
    LaunchedEffect(Unit) { appLock.refreshBiometry() }
    val rules by viewModel.rulesLabel.collectAsStateWithLifecycle()
    val hub by viewModel.hub.collectAsStateWithLifecycle()
    val lock by appLock.state.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    SettingsContent(
        hub = hub,
        // The saved Light / Dark / System (iOS shows `appSettings.settings.theme.displayName`).
        appearance = PPAppearance.choice,
        rulesLabel = rules,
        onOpen = { route, args -> nav.open(route, *args.toList().toTypedArray()) },
        onSignOut = onSignOut,
        appLock = lock,
        onAppLockChange = appLock::setEnabled,
        onBack = onBack ?: { nav.showTab(Navigator.HOME_TAB) },
    )
}

/**
 * The hub for one state, with no live data (tests). [onOpen] opens a page by route with its arguments. [appLock] is the
 * app lock's state for the "Lock with …" row (parity A6); without it the row is left out.
 */
@Composable
internal fun SettingsContent(
    hub: AccountLoad<SettingsHub>,
    appearance: ThemeChoice,
    rulesLabel: String?,
    onOpen: (String, Map<String, String>) -> Unit,
    onSignOut: () -> Unit,
    appLock: AppLockState? = null,
    onAppLockChange: (Boolean) -> Unit = {},
    /** The back chevron: the pushed page closes, the tab shows Home ([SettingsScreen]). Null draws none (tests). */
    onBack: (() -> Unit)? = null,
) {
    val ready = (hub as? AccountLoad.Ready)?.value
    PPPage(
        title = stringResource(R.string.account_settings_title),
        tag = "settings",
        onBack = onBack,
        header = { ready?.let { ProfileHeader(it) } },
        inlineTitle = true,
        // iOS `PPOnNavyCircleButtonStyle(size: 36)` and `.ppContentSheet()` (parity A17).
        glassBack = true,
        contentSheet = true,
    ) {
        stateItems(hub.asPageState(), "settings") { value ->
            item { SettingsSectionTitle(stringResource(R.string.account_section_personal), top = 22.dp) }
            item { PersonalCard(value, appearance, onOpen, appLock, onAppLockChange) }
            if (value.companyWide) {
                item { SettingsSectionTitle(stringResource(R.string.account_section_company_wide), top = 22.dp) }
                value.payeBanner?.let { banner -> item { PayeBanner(banner) { onOpen(Routes.ORGANISATION_SETTINGS_PAGE, mapOf("section" to "payRuns")) } } }
                item { OrganisationCard(value.organizationName) { onOpen(Routes.ORGANISATION_SETTINGS, emptyMap()) } }
                item {
                    Text(
                        stringResource(R.string.account_org_hub_caption, value.organizationName),
                        style = SettingsText.Footnote,
                        color = PPInk.Ink2,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp).testTag("settings.orgHubCaption"),
                    )
                }
            }
            if (value.dataHealth) {
                item { SettingsSectionTitle(stringResource(R.string.account_section_data_health), top = 22.dp) }
                item {
                    HubCard {
                        val title = stringResource(R.string.account_data_health)
                        FamilyMenuRow(title, Icons.Rounded.Checklist, PPFamily.Trade, "settings.dataHealth", { onOpen(Routes.DATA_HEALTH, mapOf("title" to title)) }, stringResource(R.string.account_data_health_subtitle))
                    }
                }
            }
            item { SettingsSectionTitle(stringResource(R.string.account_section_support), top = 22.dp) }
            item {
                HubCard {
                    FamilyMenuRow(stringResource(R.string.account_help_support), Icons.AutoMirrored.Rounded.Help, PPFamily.Sites, "settings.questionmarkCircleFill", { onOpen(Routes.HELP, emptyMap()) }, stringResource(R.string.account_help_support_subtitle))
                    CardDivider(HUB_DIVIDER_INSET)
                    FamilyMenuRow(stringResource(R.string.account_privacy_terms), Icons.Rounded.Description, PPFamily.System, "settings.docTextFill", { onOpen(Routes.PRIVACY_TERMS, emptyMap()) }, stringResource(R.string.account_privacy_terms_subtitle))
                }
            }
        }
        // Sign out and the footers are there whatever the rows' state, as before (iOS shows them to everyone).
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                // iOS `PPSignOutButtonStyle`: the red "Sign out" card, full width, 52 tall, 22 above. The question before it
                // signs out is the gates' shared one (`signOutConfirmation`).
                SignOutButton("settings", onSignOut, Modifier.padding(top = 22.dp), card = true)
                // iOS `PPVersionFooter`: caption, tertiary, 16 above.
                Text(
                    text = stringResource(R.string.settings_footer, BuildConfig.VERSION_NAME),
                    style = SettingsText.Caption,
                    color = PPInk.Ink2,
                    modifier = Modifier.padding(top = 16.dp).testTag("settings.version"),
                )
                // `rulebookVersionLabel()`, shown only when it has text, as iOS.
                rulesLabel?.takeIf { it.isNotEmpty() }?.let { label ->
                    Text(
                        text = label,
                        style = SettingsText.Caption,
                        color = PPInk.Ink2,
                        modifier = Modifier.padding(top = 2.dp).testTag("settings.rulesVersion"),
                    )
                }
                val projects = ready?.projectDocuments
                val smallWorks = ready?.smallWorksDocuments
                if (projects != null && smallWorks != null) {
                    Text(
                        stringResource(R.string.account_job_document_counts, projects, smallWorks),
                        style = SettingsText.Caption2,
                        color = PPInk.Ink2,
                        modifier = Modifier.padding(top = 4.dp).testTag("settings.jobDocumentCounts"),
                    )
                }
            }
        }
    }
}

/** The PPRowDivider inset: 14 margin + 31 tile + 13 gap. */
private val HUB_DIVIDER_INSET = 58.dp

/** iOS `PPGroupedCard` on the Settings hub: the card colour, radius 22, no margin below (the next title has 22 above). */
@Composable
private fun HubCard(content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(shape).background(PPInk.Card), content = content)
}

/**
 * iOS `settingsHubProfileCard`: 64-point avatar, `PPNavyPageTitle` (name, organisation) and the role pill. The name, the
 * company line, the badge and the initials are `settingsHeaderText`'s answer (P43); Kotlin only lays them out.
 */
@Composable
private fun ProfileHeader(hub: SettingsHub) {
    val header = hub.header
    Row(Modifier.fillMaxWidth().padding(top = 16.dp).testTag("settings.profileHeader"), verticalAlignment = Alignment.CenterVertically) {
        RemotePhoto(hub.photoUrl, 64.dp, Modifier.border(1.dp, PPColor.OnNavyStroke, CircleShape)) { InitialsCircle(header.initials, 64.dp, rounded = true) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // `PPNavyPageTitle`: large rounded title, one line that shrinks to 60 % before it ends in "…"; subheadline medium under it, 2 apart.
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    header.displayName,
                    style = SettingsText.LargeTitle,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    autoSize = IosLineLimitShrink(SettingsText.LargeTitle.fontSize, minScale = 0.6f),
                    modifier = Modifier.testTag("settings.name"),
                )
                Text(
                    header.organizationLine,
                    style = SettingsText.Subheadline,
                    fontWeight = FontWeight.Medium,
                    color = PPColor.OnNavySecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("settings.organisation"),
                )
            }
            header.roleBadge?.let { RolePill(it) }
        }
    }
}

/** iOS `PPOnNavyPill` with `checkmark.shield.fill`: 26 tall (taller in large text, whose letters it cut), 10 in, caption semibold, glass fill and hairline. */
@Composable
private fun RolePill(text: String) {
    Row(
        Modifier.heightIn(min = 26.dp).clip(CircleShape).background(PPColor.OnNavyFill).border(0.5.dp, PPColor.OnNavyStroke, CircleShape)
            .padding(horizontal = 10.dp).testTag("settings.role"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(5.dp))
        Text(text, style = SettingsText.Caption, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
    }
}

@Composable
private fun PersonalCard(
    hub: SettingsHub,
    appearance: ThemeChoice,
    onOpen: (String, Map<String, String>) -> Unit,
    appLock: AppLockState?,
    onAppLockChange: (Boolean) -> Unit,
) {
    HubCard {
        val switchTitle = stringResource(R.string.account_switch_organisation)
        FamilyMenuRow(switchTitle, Icons.Rounded.Apartment, PPFamily.Plan, "settings.building2Fill", { onOpen(Routes.SWITCH_ORGANISATION, mapOf("title" to switchTitle)) }, hub.organizationName)
        CardDivider(HUB_DIVIDER_INSET)
        FamilyMenuRow(stringResource(R.string.account_my_profile), Icons.Rounded.Person, PPFamily.People, "settings.personFill", { onOpen(Routes.MY_PROFILE, emptyMap()) }, stringResource(R.string.account_my_profile_subtitle))
        CardDivider(HUB_DIVIDER_INSET)
        FamilyMenuRow(stringResource(R.string.account_appearance), Icons.Rounded.Contrast, PPFamily.System, "settings.circleLefthalfFilled", { onOpen(Routes.APPEARANCE, emptyMap()) }, stringResource(appearance.label))
        CardDivider(HUB_DIVIDER_INSET)
        val passwordTitle = stringResource(R.string.account_sign_in_password)
        FamilyMenuRow(passwordTitle, Icons.Rounded.Key, PPFamily.People, "settings.keyFill", { onOpen(Routes.SIGN_IN_PASSWORD, mapOf("title" to passwordTitle)) }, stringResource(R.string.account_sign_in_password_subtitle))
        CardDivider(HUB_DIVIDER_INSET)
        // iOS: "Lock with Face ID" between Sign-in & password and My notifications.
        appLock?.let {
            AppLockSettingsRow(it, onAppLockChange)
            CardDivider(HUB_DIVIDER_INSET)
        }
        FamilyMenuRow(stringResource(R.string.account_my_notifications), Icons.Rounded.Notifications, PPFamily.Trade, "settings.navigationLink", { onOpen(Routes.MY_NOTIFICATIONS, emptyMap()) }, stringResource(R.string.account_my_notifications_subtitle))
        CardDivider(HUB_DIVIDER_INSET)
        val deleteTitle = stringResource(R.string.account_delete_account)
        FamilyMenuRow(deleteTitle, Icons.Rounded.Delete, PPFamily.Alert, "settings.deleteMyAccount", { onOpen(Routes.DELETE_MY_ACCOUNT, mapOf("title" to deleteTitle)) }, stringResource(R.string.account_delete_account_subtitle))
    }
}

/** iOS `PayePaydayBannerText`: amber warning triangle, subheadline text, `PPColor.well`, radius 10, 10 below. Opens Payment runs & timesheets. */
@Composable
private fun PayeBanner(text: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp).fillMaxWidth().clip(shape).background(SettingsColor.Well)
            .clickable(role = Role.Button, onClick = onClick).padding(10.dp).testTag("settings.payePaydayBanner"),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(Icons.Rounded.Warning, contentDescription = null, tint = PPColor.WarningAmber, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = SettingsText.Subheadline, color = PPInk.Ink, modifier = Modifier.weight(1f))
    }
}

/** The navy "Organisation Settings Hub" card (iOS `settingsHubOrganisationPromoCard`): 36-point tile, headline, footnote. */
@Composable
private fun OrganisationCard(organizationName: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(shape).ppNavyBackdrop().border(0.5.dp, Color.White.copy(alpha = 0.12f), shape)
            .clickable(role = Role.Button, onClick = onClick).padding(16.dp).testTag("settings.building2Fill2"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FamilyTile(Icons.Rounded.Apartment, PPFamily.Plan, 36.dp)
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(stringResource(R.string.account_org_hub_card), style = SettingsText.Headline, color = Color.White)
            Text(organizationName, style = SettingsText.Footnote, color = PPColor.OnGlowSecondary, textAlign = TextAlign.Start)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPColor.OnNavySecondary, modifier = Modifier.size(20.dp))
    }
}
