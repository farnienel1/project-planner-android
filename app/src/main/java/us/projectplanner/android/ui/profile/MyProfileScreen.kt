package us.projectplanner.android.ui.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.R
import us.projectplanner.android.data.AccountData
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.MyProfile
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.settings.CardDivider
import us.projectplanner.android.ui.settings.InitialsAvatar
import us.projectplanner.android.ui.settings.RemotePhoto
import us.projectplanner.android.ui.settings.SettingsCard
import us.projectplanner.android.ui.settings.SettingsFooter
import us.projectplanner.android.ui.settings.ValueRow
import us.projectplanner.android.ui.settings.accountData
import us.projectplanner.android.ui.settings.asPageState
import javax.inject.Inject

/** My Profile, read only (A18). The answers are [AccountData.profile]'s. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MyProfileViewModel @Inject constructor(private val config: PlatformConfigRepository) : ViewModel() {
    private val data = MutableStateFlow<AccountData?>(null)

    val profile: StateFlow<AccountLoad<MyProfile>> = data
        .flatMapLatest { it?.profile ?: flowOf(AccountLoad.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountLoad.Loading)

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        data.value = accountData(session, shared, config, viewModelScope)
    }
}

@Composable
fun MyProfileScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: MyProfileViewModel,
    onBack: () -> Unit,
    onSettings: (() -> Unit)? = null,
) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val profile by viewModel.profile.collectAsStateWithLifecycle()
    MyProfileContent(profile, onBack, onSettings)
}

/**
 * iOS `SettingsProfileDetailView` without its writes: the photo's Change, the mobile number's editing, the VAT and
 * UTR editors and Save are left out (wave 3); the values are shown as stored. With [onSettings] it is the Home profile
 * page (iOS `HomeProfileCardSheet`, `isSheetRoot`): a gear opens Settings.
 */
@Composable
internal fun MyProfileContent(profile: AccountLoad<MyProfile>, onBack: () -> Unit, onSettings: (() -> Unit)? = null) {
    PPPage(
        title = stringResource(R.string.account_my_profile),
        tag = "settingsProfileDetail",
        onBack = onBack,
        actions = {
            if (onSettings != null) {
                val label = stringResource(R.string.home_profile_settings)
                Box(
                    Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onSettings)
                        .semantics { contentDescription = label }.testTag("homeProfileCard.settings"),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Settings, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp)) }
            }
        },
    ) {
        stateItems(profile.asPageState(), "settingsProfileDetail") { p ->
            val name = p.displayName ?: p.email?.substringBefore('@')?.replaceFirstChar { it.uppercase() } ?: ""
            item { GroupTitle(stringResource(R.string.profile_section_image)) }
            item {
                SettingsCard {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        RemotePhoto(p.photoUrl, 52.dp, Modifier.testTag("settingsProfileDetail.photo")) { InitialsAvatar(name, 52.dp) }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(stringResource(R.string.profile_photo), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink)
                            Text(stringResource(R.string.profile_photo_caption), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink3)
                        }
                    }
                }
            }
            item {
                SettingsCard {
                    ValueRow(stringResource(R.string.profile_name), name, "settingsProfileDetail.name")
                    p.email?.let {
                        CardDivider()
                        ValueRow(stringResource(R.string.profile_email), it, "settingsProfileDetail.email")
                    }
                    CardDivider()
                    ValueRow(stringResource(R.string.profile_mobile), p.mobile, "settingsProfileDetail.mobileNumber")
                    CardDivider()
                    if (p.organizationName != null) {
                        ValueRow(stringResource(R.string.profile_organisation), p.organizationName, "settingsProfileDetail.organisation")
                    } else {
                        ValueRow(stringResource(R.string.profile_organisation), stringResource(R.string.profile_not_linked), "settingsProfileDetail.organisation", PPInk.Red)
                    }
                    if (p.rate != null) {
                        CardDivider()
                        val label = if (p.rateBasis == "hourly") R.string.profile_hourly_rate else R.string.profile_day_rate
                        ValueRow(stringResource(label), p.rate, "settingsProfileDetail.rate")
                    }
                    p.employment?.let {
                        CardDivider()
                        ValueRow(stringResource(R.string.profile_employment_type), it, "settingsProfileDetail.employmentType")
                    }
                    CardDivider()
                    ValueRow(
                        stringResource(R.string.profile_qualifications),
                        p.qualifications.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: stringResource(R.string.profile_qualifications_none),
                        "settingsProfileDetail.qualifications",
                    )
                }
            }
            if (p.billingVisible) {
                item { GroupTitle(stringResource(R.string.profile_section_billing)) }
                item {
                    SettingsCard {
                        ValueRow(stringResource(R.string.profile_vat), p.vat, "settingsProfileDetail.vatNumber")
                        CardDivider()
                        ValueRow(stringResource(R.string.profile_utr), p.utr, "settingsProfileDetail.utrNumber")
                    }
                }
                item { SettingsFooter(stringResource(R.string.profile_billing_footer, p.exportOptionLabel)) }
            }
        }
    }
}
