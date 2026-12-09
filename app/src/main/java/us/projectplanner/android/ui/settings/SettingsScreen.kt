package us.projectplanner.android.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.BuildConfig
import us.projectplanner.android.R
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SettingsHub
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.gates.SignOutButton
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily

/** The Settings tab (iOS `SettingsView`). Read only: the rows open pages; Sign out is the only action. */
@Composable
fun SettingsScreen(
    session: Session,
    onSignOut: () -> Unit,
    shared: SessionDataViewModel = hiltViewModel(),
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val rules by viewModel.rulesLabel.collectAsStateWithLifecycle()
    val hub by viewModel.hub.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    SettingsContent(
        hub = hub,
        // Only Light is offered for now (see `AppearanceContent`).
        appearance = ThemeChoice.Light,
        rulesLabel = rules,
        onOpen = { route, args -> nav.open(route, *args.toList().toTypedArray()) },
        onSignOut = onSignOut,
    )
}

/** The hub for one state, with no live data (tests). [onOpen] opens a page by route with its arguments. */
@Composable
internal fun SettingsContent(
    hub: AccountLoad<SettingsHub>,
    appearance: ThemeChoice,
    rulesLabel: String?,
    onOpen: (String, Map<String, String>) -> Unit,
    onSignOut: () -> Unit,
) {
    val ready = (hub as? AccountLoad.Ready)?.value
    val fallbackName = stringResource(R.string.account_fallback_name)
    PPPage(
        title = stringResource(R.string.account_settings_title),
        tag = "settings",
        onBack = null,
        header = { ready?.let { ProfileHeader(it, fallbackName) } },
    ) {
        stateItems(hub.asPageState(), "settings") { value ->
            item { GroupTitle(stringResource(R.string.account_section_personal)) }
            item { PersonalCard(value, appearance, onOpen) }
            if (value.companyWide) {
                item { GroupTitle(stringResource(R.string.account_section_company_wide)) }
                value.payeBanner?.let { banner -> item { PayeBanner(banner) { onOpen(Routes.ORGANISATION_SETTINGS_PAGE, mapOf("section" to "payRuns")) } } }
                item { OrganisationCard(value.organizationName) { onOpen(Routes.ORGANISATION_SETTINGS, emptyMap()) } }
                item {
                    Text(
                        stringResource(R.string.account_org_hub_caption, value.organizationName),
                        style = MaterialTheme.typography.bodySmall,
                        color = PPInk.Ink3,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    )
                }
            }
            if (value.dataHealth) {
                item { GroupTitle(stringResource(R.string.account_section_data_health)) }
                item {
                    SettingsCard {
                        val title = stringResource(R.string.account_data_health)
                        FamilyMenuRow(title, Icons.Rounded.Checklist, PPFamily.Trade, "settings.dataHealth", { onOpen(Routes.DATA_HEALTH, mapOf("title" to title)) }, stringResource(R.string.account_data_health_subtitle))
                    }
                }
            }
            item { GroupTitle(stringResource(R.string.account_section_support)) }
            item {
                SettingsCard {
                    FamilyMenuRow(stringResource(R.string.account_help_support), Icons.AutoMirrored.Rounded.Help, PPFamily.Sites, "settings.questionmarkCircleFill", { onOpen(Routes.HELP, emptyMap()) }, stringResource(R.string.account_help_support_subtitle))
                    CardDivider(60.dp)
                    FamilyMenuRow(stringResource(R.string.account_privacy_terms), Icons.Rounded.Description, PPFamily.System, "settings.docTextFill", { onOpen(Routes.PRIVACY_TERMS, emptyMap()) }, stringResource(R.string.account_privacy_terms_subtitle))
                }
            }
        }
        // Sign out and the footers are there whatever the rows' state, as before (iOS shows them to everyone).
        item {
            Column(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                SignOutButton("settings", onSignOut)
                Spacer(Modifier.height(16.dp))
                Text(
                    text = stringResource(R.string.settings_footer, BuildConfig.VERSION_NAME),
                    style = MaterialTheme.typography.bodySmall,
                    color = PPInk.Ink3,
                )
                Text(
                    text = rulesLabel ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = PPInk.Ink3,
                    modifier = Modifier.padding(top = 2.dp).testTag("settings.rulesVersion"),
                )
                val projects = ready?.projectDocuments
                val smallWorks = ready?.smallWorksDocuments
                if (projects != null && smallWorks != null) {
                    Text(
                        stringResource(R.string.account_job_document_counts, projects, smallWorks),
                        style = MaterialTheme.typography.labelSmall,
                        color = PPInk.Ink3,
                        modifier = Modifier.padding(top = 4.dp).testTag("settings.jobDocumentCounts"),
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfileHeader(hub: SettingsHub, fallbackName: String) {
    val name = hub.displayName ?: hub.email?.substringBefore('@')?.replaceFirstChar { it.uppercase() } ?: fallbackName
    Row(Modifier.fillMaxWidth().padding(top = 16.dp).testTag("settings.profileHeader"), verticalAlignment = Alignment.CenterVertically) {
        RemotePhoto(hub.photoUrl, 64.dp, Modifier.border(1.dp, PPColor.OnNavyStroke, CircleShape)) { InitialsAvatar(name, 64.dp) }
        Spacer(Modifier.width(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.testTag("settings.name"))
            Text(hub.organizationName, style = MaterialTheme.typography.bodyMedium, color = PPColor.OnNavySecondary)
            val role = when (hub.permissionLevel) {
                "admin" -> R.string.account_role_admin
                "manager" -> R.string.account_role_manager
                "operative" -> R.string.account_role_operative
                else -> null
            }
            role?.let {
                Row(
                    Modifier.clip(CircleShape).background(PPColor.OnNavyFill).border(1.dp, PPColor.OnNavyStroke, CircleShape)
                        .padding(horizontal = 10.dp, vertical = 4.dp).testTag("settings.role"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = Color.White, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(stringResource(it), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
            }
        }
    }
}

@Composable
private fun PersonalCard(hub: SettingsHub, appearance: ThemeChoice, onOpen: (String, Map<String, String>) -> Unit) {
    SettingsCard {
        val switchTitle = stringResource(R.string.account_switch_organisation)
        FamilyMenuRow(switchTitle, Icons.Rounded.Apartment, PPFamily.Plan, "settings.building2Fill", { onOpen(Routes.SWITCH_ORGANISATION, mapOf("title" to switchTitle)) }, hub.organizationName)
        CardDivider(60.dp)
        FamilyMenuRow(stringResource(R.string.account_my_profile), Icons.Rounded.Person, PPFamily.People, "settings.personFill", { onOpen(Routes.MY_PROFILE, emptyMap()) }, stringResource(R.string.account_my_profile_subtitle))
        CardDivider(60.dp)
        FamilyMenuRow(stringResource(R.string.account_appearance), Icons.Rounded.Contrast, PPFamily.System, "settings.circleLefthalfFilled", { onOpen(Routes.APPEARANCE, emptyMap()) }, stringResource(appearance.label))
        CardDivider(60.dp)
        val passwordTitle = stringResource(R.string.account_sign_in_password)
        FamilyMenuRow(passwordTitle, Icons.Rounded.Key, PPFamily.People, "settings.keyFill", { onOpen(Routes.SIGN_IN_PASSWORD, mapOf("title" to passwordTitle)) }, stringResource(R.string.account_sign_in_password_subtitle))
        CardDivider(60.dp)
        FamilyMenuRow(stringResource(R.string.account_my_notifications), Icons.Rounded.Notifications, PPFamily.Trade, "settings.navigationLink", { onOpen(Routes.MY_NOTIFICATIONS, emptyMap()) }, stringResource(R.string.account_my_notifications_subtitle))
        CardDivider(60.dp)
        val deleteTitle = stringResource(R.string.account_delete_account)
        FamilyMenuRow(deleteTitle, Icons.Rounded.Delete, PPFamily.Alert, "settings.deleteMyAccount", { onOpen(Routes.DELETE_MY_ACCOUNT, mapOf("title" to deleteTitle)) }, stringResource(R.string.account_delete_account_subtitle))
    }
}

/** iOS `PayePaydayBannerText`: amber, tappable, opens Payment runs & timesheets. */
@Composable
private fun PayeBanner(text: String, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        color = PPInk.Amber,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(PPInk.AmberTint).clickable(role = Role.Button, onClick = onClick).padding(14.dp).testTag("settings.payePaydayBanner"),
    )
}

/** The navy "Organisation Settings Hub" card. */
@Composable
private fun OrganisationCard(organizationName: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(shape).background(PPColor.Navy).border(0.5.dp, PPColor.OnNavyStroke, shape)
            .clickable(role = Role.Button, onClick = onClick).padding(16.dp).testTag("settings.building2Fill2"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FamilyTile(Icons.Rounded.Apartment, PPFamily.Plan, 40.dp)
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.account_org_hub_card), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Color.White)
            Text(organizationName, style = MaterialTheme.typography.bodySmall, color = PPColor.OnNavySecondary, textAlign = TextAlign.Start)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPColor.OnNavySecondary)
    }
}
