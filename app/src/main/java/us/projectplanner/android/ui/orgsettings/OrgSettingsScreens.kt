package us.projectplanner.android.ui.orgsettings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apartment
import androidx.compose.material.icons.rounded.BeachAccess
import androidx.compose.material.icons.rounded.CurrencyPound
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.EventNote
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import android.content.Context
import android.net.Uri
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import us.projectplanner.android.data.CompanyLogoChange
import us.projectplanner.android.data.OrganisationHubData
import us.projectplanner.android.data.OrganisationHubPeople
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.ui.components.IosLineLimitShrink
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.files.KeepFilledForm
import us.projectplanner.android.ui.files.copyPicked
import us.projectplanner.android.ui.files.pickedFacts
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.ComplianceData
import us.projectplanner.android.data.CompliancePage
import us.projectplanner.android.data.ExcludablePerson
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.data.OrganisationSettings
import us.projectplanner.android.data.OrganisationSettingsData
import us.projectplanner.android.data.OrgSettingsSaves
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.missingNotRead
import us.projectplanner.android.data.notRead
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.claimedEmailsOf
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.data.WeekendCoverView
import us.projectplanner.android.rulebook.PayrollPolicyHistoryRow
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.NavyPageTitle
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.nameInitials
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.files.rememberPhonePicker
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.session.PageSends
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.settings.CardDivider
import us.projectplanner.android.ui.settings.SettingsCardInset
import us.projectplanner.android.ui.settings.FamilyMenuRow
import us.projectplanner.android.ui.settings.ReadOnlySwitchRow
import us.projectplanner.android.ui.settings.RemotePhoto
import us.projectplanner.android.ui.settings.SettingsCard
import us.projectplanner.android.ui.settings.SettingsFooter
import us.projectplanner.android.ui.settings.SettingsText
import us.projectplanner.android.ui.settings.TitleRow
import us.projectplanner.android.ui.settings.ValueRow
import us.projectplanner.android.ui.settings.accountData
import us.projectplanner.android.ui.settings.asPageState
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID
import javax.inject.Inject

/** The pages the hub opens (route arg `section`). */
enum class OrgSection(val id: String) {
    Company("company"), Currency("currency"), Hours("hours"), Leave("leave"), Schedule("schedule"),
    Warnings("warnings"), CutOff("cutOff"), PayRuns("payRuns");

    companion object {
        fun of(id: String?): OrgSection? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Who the Warnings page's exclusion list offers ([OrgSettingsSaves.excludablePeople] over the organisation's [users]). While
 * either has no rulebook answer, Try again ([asked], `PlannedListener.retryAsks`) asks once more.
 */
internal fun exclusionList(
    users: Flow<Live>, asked: Flow<Unit>?, people: suspend (List<JsonObject>, Set<String>) -> List<ExcludablePerson>?,
): Flow<AccountLoad<List<ExcludablePerson>>> = users.map<Live, AccountLoad<List<ExcludablePerson>>> { live ->
    when (live) {
        Live.RulesUnavailable -> AccountLoad.RulesUnavailable
        is Live.Rows -> people(live.items, live.hiddenIds)?.let { AccountLoad.Ready(it, unread = live.notRead(), missing = live.missingNotRead()) } ?: AccountLoad.RulesUnavailable
    }
}.startedAgain(asked) { it == AccountLoad.RulesUnavailable }

/**
 * Organisation settings (A70–A76): [OrganisationSettingsData] over the live organisation document, and the saves (wave 6
 * slice 1) through [OrgSettingsEditController] over [OrgSettingsSaves].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class OrgSettingsViewModel @Inject constructor(
    private val config: PlatformConfigRepository,
    private val saves: OrgSettingsSaves,
    private val lateRefusals: LateRefusals,
    sends: PageSends,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val data = MutableStateFlow<OrganisationSettingsData?>(null)

    val settings: StateFlow<AccountLoad<OrganisationSettings>> = data
        .flatMapLatest { it?.state ?: flowOf(AccountLoad.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountLoad.Loading)

    private val complianceData = MutableStateFlow<ComplianceData?>(null)

    /**
     * The Compliance row (RULEBOOK §31): shown only when `canManageOrganizationCompliance` allows, as iOS. Offline with
     * nothing cached, [ComplianceData] answers after its wait, so the row does not stay hidden.
     */
    val compliance: StateFlow<CompliancePage?> = complianceData
        .flatMapLatest { it?.page ?: flowOf(SiteState.Loading) }
        .map { (it as? SiteState.Ready)?.value?.takeIf { page -> page.allowed } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val editor = OrgSettingsEditController(saves, viewModelScope, PhoneLogoRedraw(::logoFolder), sends, { session, page -> sends.turn(session, "orgSettings/$page") }) { session, page, note ->
        val name = OrgSection.entries.firstOrNull { it.save == page }?.let { context.getString(it.titleRes()) }
        note.lateReason(page, name)?.let { lateRefusals.refusedFor(session, it) }
    }
    val edit: StateFlow<OrgEditState> = editor.state

    private val hubData = MutableStateFlow<OrganisationHubData?>(null)

    /** The hub's owner line, "Since" pill and role counts ([OrganisationHubData]); read only while the hub shows. */
    val hubPeople: StateFlow<OrganisationHubPeople> = hubData
        .flatMapLatest { it?.people ?: flowOf(OrganisationHubPeople()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OrganisationHubPeople())

    private val exclusions = MutableStateFlow<Flow<AccountLoad<List<ExcludablePerson>>>?>(null)

    /** The Warnings page's exclusion list ([exclusionList]). */
    val people: StateFlow<AccountLoad<List<ExcludablePerson>>> = exclusions
        .flatMapLatest { it ?: flowOf(AccountLoad.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountLoad.Loading)

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        val account = accountData(session, shared, config, viewModelScope)
        data.value = OrganisationSettingsData(shared.engine, account.organizationDocument, session, asked = shared.listener.retryAsks)
        exclusions.value = exclusionList(shared.organization(session).users, shared.listener.retryAsks, saves::excludablePeople)
        hubData.value = OrganisationHubData(
            shared.engine, account.organizationDocument, shared.organization(session).users, session,
            claimedEmails = claimedEmailsOf(shared.listener, session.organizationId), asked = shared.listener.retryAsks,
        )
        complianceData.value = ComplianceData(shared.engine, shared.listener, session, viewModelScope)
        editor.open(session)
        // Try again on an editing page: each of its answers is asked again while it had none.
        viewModelScope.launch { shared.listener.retryAsks?.collect { editor.askAgain() } }
        // Logo picks left by a page closed mid-way, or a crash (as Insurance & accreditations): anything older than a
        // day, never the pick this page holds.
        viewModelScope.launch(Dispatchers.IO) {
            sweepStaleLogoPicks(logoFolder(), (editor.state.value.logo as? CompanyLogoChange.Upload)?.source?.file, System.currentTimeMillis())
        }
        // Clean pages follow the server; a draft keeps its own copy until it is saved or discarded.
        viewModelScope.launch { settings.collect { editor.baseChanged((it as? AccountLoad.Ready)?.value?.edit) } }
    }

    private var visit: String? = null

    private fun logoFolder(): File = File(context.cacheDir, "company-logo-picks").apply { mkdirs() }

    /**
     * A logo picked from Photos ([photo]) or Files (a PDF): [OrgSettingsEditController.pickLogo] copies it into the
     * app's cache with the picker's name and type, then redraws (a photo) and checks it with the rulebook. Runs in
     * [viewModelScope], so a rotation does not drop it; Save waits for it.
     */
    fun pickLogo(uri: Uri, photo: Boolean) {
        editor.pickLogo {
            val picked = pickedFacts(context, uri) ?: return@pickLogo null
            val copied = copyPicked(context, uri, ::logoFolder, "logo", picked.name) ?: return@pickLogo null
            UploadSource(copied, picked.name, picked.type, photo)
        }
    }

    override fun onCleared() {
        // viewModelScope is already cancelled here: the kept copy is deleted now, or once the save that needs it is over.
        editor.release()
        super.onCleared()
    }

    /**
     * The page was entered for [visit] (kept with `rememberSaveable`): the view model outlives the page, so a new visit
     * starts clean even when the last one was left by system back; rotation keeps the visit and its drafts.
     */
    fun enter(visit: String) {
        if (this.visit == visit) return
        if (this.visit != null) editor.discard()
        this.visit = visit
    }
}

private fun monthShort(month: Int) = Month.of(month.coerceIn(1, 12)).getDisplayName(TextStyle.SHORT, Locale.UK)

internal fun monthLong(month: Int) = Month.of(month.coerceIn(1, 12)).getDisplayName(TextStyle.FULL, Locale.UK)

/** "11 Dec 2026" for a day key. Display only. */
internal fun dayLabel(key: String) = runCatching { LocalDate.parse(key).let { "${it.dayOfMonth} ${monthShort(it.monthValue)} ${it.year}" } }.getOrDefault(key)

@Composable
fun OrgSettingsHubScreen(session: Session, shared: SessionDataViewModel, viewModel: OrgSettingsViewModel, onBack: () -> Unit, onOpen: (String, Map<String, String>) -> Unit) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val compliance by viewModel.compliance.collectAsStateWithLifecycle()
    val people by viewModel.hubPeople.collectAsStateWithLifecycle()
    OrgSettingsHubContent(settings, onBack, onOpen, compliance, people)
}

/**
 * iOS `OrganisationSettingsHubView` for one state (tests). [compliance] is the Compliance row's page (null hides the
 * group: still loading, no rules, or not an admin), as iOS shows it only to whoever `canManageOrganizationCompliance`
 * allows. [people]: the owner line, the "Since" pill and the role counts ([OrganisationHubData]).
 */
@Composable
internal fun OrgSettingsHubContent(
    settings: AccountLoad<OrganisationSettings>,
    onBack: () -> Unit,
    onOpen: (String, Map<String, String>) -> Unit,
    compliance: CompliancePage? = null,
    people: OrganisationHubPeople = OrganisationHubPeople(),
) {
    var deleteInfo by rememberSaveable { mutableStateOf(false) }
    val ready = (settings as? AccountLoad.Ready)?.value
    PPPage(
        title = stringResource(R.string.org_title),
        inlineOver = stringResource(R.string.org_over_title),
        tag = "organisationSettingsHub",
        onBack = onBack,
        header = { ready?.let { Column { OrgHero(it); OrgOwnerLine(people) } } },
    ) {
        stateItems(settings.asPageState(), "organisationSettingsHub") { s ->
            fun page(section: OrgSection) = onOpen(PAGE_ROUTE, mapOf("section" to section.id))
            item { GroupTitle(stringResource(R.string.org_section_identity)) }
            item {
                SettingsCard {
                    FamilyMenuRow(stringResource(R.string.org_company_details), Icons.Rounded.Apartment, PPFamily.Plan, "organisationSettingsHub.companyDetails", { page(OrgSection.Company) }, stringResource(R.string.org_company_details_subtitle))
                    CardDivider(58.dp)
                    FamilyMenuRow(stringResource(R.string.org_currency), Icons.Rounded.CurrencyPound, PPFamily.Trade, "organisationSettingsHub.sterlingsignCircleFill", { page(OrgSection.Currency) }, "${s.currency.symbol} ${s.currency.code}")
                }
            }
            compliance?.let { c ->
                item { GroupTitle(c.hubGroup) }
                item {
                    SettingsCard {
                        FamilyMenuRow(
                            c.title, Icons.Rounded.VerifiedUser, PPFamily.Sites, "organisationSettingsHub.insuranceAccreditations",
                            { onOpen(Routes.INSURANCE_ACCREDITATIONS, emptyMap()) }, c.hubSubtitle,
                            trailing = {
                                if (c.counts.attention > 0) {
                                    val spoken = pluralStringResource(R.plurals.org_compliance_attention, c.counts.attention, c.counts.attention)
                                    Text(
                                        c.counts.attention.toString(),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = PPInk.OnAmberFill,
                                        modifier = Modifier.padding(end = 12.dp).clip(RoundedCornerShape(50)).background(PPColor.WarningAmber)
                                            .padding(horizontal = 7.dp, vertical = 2.dp).testTag("organisationSettingsHub.complianceAttention").semantics { contentDescription = spoken },
                                    )
                                }
                            },
                        )
                    }
                }
            }
            item { GroupTitle(stringResource(R.string.org_section_defaults)) }
            item {
                SettingsCard {
                    val h = s.hours
                    FamilyMenuRow(
                        stringResource(R.string.org_working_hours), Icons.Rounded.Schedule, PPFamily.Plan, "organisationSettingsHub.clockFill", { page(OrgSection.Hours) },
                        stringResource(R.string.org_hours_subtitle, h.dayStart, h.dayEnd, h.paidHours, oneDecimalText(h.weekdayMultiplier)),
                    )
                    CardDivider(58.dp)
                    val l = s.leave
                    val days = oneDecimalText(l.daysPerYear)
                    FamilyMenuRow(
                        stringResource(R.string.org_annual_leave), Icons.Rounded.BeachAccess, PPFamily.Sites, "organisationSettingsHub.beachUmbrellaFill", { page(OrgSection.Leave) },
                        l.regionLabel?.let { stringResource(R.string.org_leave_subtitle_region, days, monthShort(l.startMonth), monthShort(l.endMonth), it) }
                            ?: stringResource(R.string.org_leave_subtitle, days, monthShort(l.startMonth), monthShort(l.endMonth)),
                    )
                }
            }
            item { GroupTitle(stringResource(R.string.org_section_booking)) }
            item {
                SettingsCard {
                    FamilyMenuRow(stringResource(R.string.org_schedule_options), Icons.Rounded.EventNote, PPFamily.Plan, "organisationSettingsHub.calendarBadgeClock", { page(OrgSection.Schedule) }, scheduleOptionsSubtitle(s.scheduleLocations))
                    CardDivider(58.dp)
                    FamilyMenuRow(stringResource(R.string.org_warnings), Icons.Rounded.Warning, PPFamily.Alert, "organisationSettingsHub.exclamationmarkTriangleFill", { page(OrgSection.Warnings) }, stringResource(R.string.org_warnings_subtitle))
                    CardDivider(58.dp)
                    FamilyMenuRow(
                        stringResource(R.string.org_material_cut_off), Icons.Rounded.NotificationsActive, PPFamily.Trade, "organisationSettingsHub.bellBadgeFill", { page(OrgSection.CutOff) },
                        if (s.cutOff.on) stringResource(R.string.org_cut_off_daily, s.cutOff.time) else stringResource(R.string.org_cut_off_off),
                    )
                }
            }
            item { GroupTitle(stringResource(R.string.org_section_payment)) }
            item {
                SettingsCard {
                    val p = s.payRuns
                    FamilyMenuRow(
                        stringResource(R.string.org_payment_runs), Icons.Rounded.Description, PPFamily.Plan, "organisationSettingsHub.docTextFill", { page(OrgSection.PayRuns) },
                        if (p.runMode == "recurring_timeframe") stringResource(R.string.org_recurring_subtitle, p.recurringStart, p.recurringEnd)
                        // A run whose days are not set yet is not listed (iOS `invoicingSettings(from:)`).
                        else p.listedDays.joinToString(" · ") { (a, b) -> "$a-$b" }.ifEmpty { null },
                    )
                }
            }
            item { GroupTitle(stringResource(R.string.org_section_team)) }
            item {
                SettingsCard {
                    FamilyMenuRow(stringResource(R.string.org_roles), Icons.Rounded.Groups, PPFamily.People, "organisationSettingsHub.person3Fill", { onOpen(MANAGE_USERS_ROUTE, emptyMap()) }, roleCountsSubtitle(people))
                }
            }
            item { GroupTitle(stringResource(R.string.org_section_danger)) }
            item {
                SettingsCard(border = PPColor.Danger.copy(alpha = 0.35f)) {
                    FamilyMenuRow(
                        stringResource(R.string.org_delete), Icons.Rounded.Delete, PPFamily.Alert, "organisationSettingsHub.delete", { deleteInfo = true },
                        stringResource(R.string.org_delete_subtitle), titleColor = PPColor.Danger,
                    )
                }
            }
        }
    }
    if (deleteInfo) {
        AlertDialog(
            onDismissRequest = { deleteInfo = false },
            title = { Text(stringResource(R.string.org_delete)) },
            text = { Text(stringResource(R.string.org_delete_message)) },
            confirmButton = { TextButton(onClick = { deleteInfo = false }, modifier = Modifier.testTag("organisationSettingsHub.ok")) { Text(stringResource(R.string.org_ok)) } },
        )
    }
}

private const val PAGE_ROUTE = Routes.ORGANISATION_SETTINGS_PAGE
private const val MANAGE_USERS_ROUTE = Routes.MANAGE_USERS

/** The Warnings page's large title and what the page is for (iOS `headerBar`, OrganisationWarningsSettingsView.swift:198–209). */
@Composable
internal fun OrgWarningsHeading(tag: String) =
    NavyPageTitle(stringResource(R.string.org_warnings), tag, Modifier.padding(top = 16.dp), subtitle = stringResource(R.string.org_warnings_header))

@Composable
private fun OrgHero(s: OrganisationSettings) {
    Row(Modifier.fillMaxWidth().padding(top = 16.dp).testTag("organisationSettingsHub.hero"), verticalAlignment = Alignment.CenterVertically) {
        val shape = RoundedCornerShape(17.dp)
        // The saved abbreviation (iOS `documentAbbreviation`); with none, the rulebook's `nameInitials` of the company's name.
        val initials = s.company.abbreviation ?: nameInitials(s.name)
        // iOS `orgLogoBadge`: the whole logo, 6 in from the edges, on white.
        RemotePhoto(
            s.logoUrl, 60.dp, Modifier.background(Color.White, shape).border(1.dp, PPColor.OnNavyStroke, shape), shapeRadius = 17.dp,
            contentScale = ContentScale.Fit, inset = 6.dp, description = stringResource(R.string.org_logo_preview),
        ) {
            Box(Modifier.size(60.dp).clip(shape).background(PPFamily.Plan.gradient), contentAlignment = Alignment.Center) {
                // iOS `orgInitialsBadge` and `PPNavyPageTitle` (OrganisationSettingsHubView.swift:355, :438): rounded bold.
                val style = if (initials.length >= 3) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall
                val spoken = stringResource(R.string.org_initials, initials)
                Text(
                    initials, style = style, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White, maxLines = 1,
                    // iOS stops at 0.7, where three wide letters are cut at the largest text; here they shrink until they are whole.
                    autoSize = IosLineLimitShrink(style.fontSize, minScale = 0.5f),
                    // Until the rulebook has answered there are no letters, and nothing to read out.
                    modifier = Modifier.testTag("organisationSettingsHub.initials").then(if (initials.isEmpty()) Modifier else Modifier.semantics { contentDescription = spoken }),
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        NavyPageTitle(s.name, "organisationSettingsHub", subtitle = stringResource(R.string.org_country_company, s.countryTitle))
    }
}

@Composable
fun OrgSettingsPageScreen(
    section: OrgSection,
    session: Session,
    shared: SessionDataViewModel,
    viewModel: OrgSettingsViewModel,
    onBack: () -> Unit,
    /** Opens another page of the hub (Warnings' "Set up payment runs", iOS `showingPaymentRunsSetUp`). */
    onOpenSection: (OrgSection) -> Unit = {},
    /** Opened from the Warnings page: a save goes back to it (iOS `onSaved`). */
    closesWhenSaved: Boolean = false,
) {
    val visit = rememberSaveable { UUID.randomUUID().toString() }
    LaunchedEffect(visit) { viewModel.enter(visit) }
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val edit by viewModel.edit.collectAsStateWithLifecycle()
    val people by viewModel.people.collectAsStateWithLifecycle()
    OrgSettingsPage(section, session, viewModel.editor, settings, edit, people, pickLogo = viewModel::pickLogo, onBack, onOpenSection, closesWhenSaved)
}

/** [OrgSettingsPageScreen] for what its view model has read. What is changed and not saved stays when Android closes the app. */
@Composable
internal fun OrgSettingsPage(
    section: OrgSection,
    session: Session,
    editor: OrgSettingsEditController,
    settings: AccountLoad<OrganisationSettings>,
    edit: OrgEditState,
    people: AccountLoad<List<ExcludablePerson>>,
    pickLogo: (Uri, Boolean) -> Unit,
    onBack: () -> Unit,
    onOpenSection: (OrgSection) -> Unit = {},
    closesWhenSaved: Boolean = false,
) {
    val ready = (settings as? AccountLoad.Ready)?.value
    if (section == OrgSection.Company) KeepFilledForm(now = editor::filledCompany, reopen = editor::reopenCompany)
    else KeepFilledForm(now = { editor.filled(session, section.save) }, reopen = { editor.reopen(session, section.save, it) })
    // iOS `PhotosPicker(matching: .images)` and `fileImporter(allowedContentTypes: [.pdf])`.
    val photoPicker = rememberPhonePicker(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { pickLogo(it, true) }
    }
    val pdfPicker = rememberPhonePicker(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { pickLogo(it, false) }
    }
    if (ready != null && editable(section, ready, edit)) {
        val e = editor
        OrgSettingsEditContent(
            section, ready, edit,
            OrgEditActions(
                company = e::company,
                companyCountry = e::companyCountry,
                companyPostcode = e::companyPostcode,
                companyAbbreviation = e::companyAbbreviation,
                pickLogoPhoto = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                pickLogoPdf = { pdfPicker.launch(arrayOf(LOGO_PDF_TYPE)) },
                removeLogo = e::removeLogo,
                clearPickedLogo = e::clearPickedLogo,
                currency = e::currency,
                hoursField = e::hoursField,
                hoursFrom = e::hoursFrom,
                sundaySameAsSaturday = e::sundaySameAsSaturday,
                weekendSameAsWeekday = e::weekendSameAsWeekday,
                weekendCountsAsStep = e::weekendCountsAsStep,
                openSchedule = e::openSchedule,
                schedule = e::schedule,
                newItem = e::newItem,
                addItem = e::addItem,
                removeItem = e::removeItem,
                cutOff = e::cutOff,
                payRuns = e::payRuns,
                paymentDate = e::paymentDate,
                recurringPayDay = e::recurringPayDay,
                payRunMode = e::payRunMode,
                payDateMode = e::payDateMode,
                deadline = e::deadline,
                deadlineReset = e::deadlineReset,
                save = e::save,
                scheduleHours = e::scheduleHours,
                cancelScheduled = e::cancelScheduledHours,
                discard = e::discard,
                warnings = e::warnings,
                warningsMode = e::warningsMode,
                warningsDays = e::warningsDays,
                includeWeekends = e::includeWeekends,
                coverDay = e::coverDay,
                coverTime = e::coverTime,
                excluded = e::excluded,
                leave = e::leave,
                leaveStart = e::leaveStart,
                leaveEnd = e::leaveEnd,
            ),
            onBack,
            people = people,
            onOpenSection = onOpenSection,
            closesWhenSaved = closesWhenSaved,
            stillUnsaved = { e.unsaved(section.save) },
        )
    } else {
        OrgSettingsPageContent(section, settings, onBack, edit.mayEdit)
    }
}

/**
 * One of the hub's pages, read only: for anyone but an admin, and while the page's starting values have no rulebook answer.
 */
@Composable
internal fun OrgSettingsPageContent(
    section: OrgSection,
    settings: AccountLoad<OrganisationSettings>,
    onBack: () -> Unit,
    /** `permissionLevelOf(...) == "admin"` ([OrgEditState.mayEdit]): Working hours shows its history card (A72). */
    mayEdit: Boolean? = null,
) {
    val title = stringResource(
        when (section) {
            OrgSection.Company -> R.string.org_company_details
            OrgSection.Currency -> R.string.org_currency
            OrgSection.Hours -> R.string.org_working_hours
            OrgSection.Leave -> R.string.org_annual_leave
            OrgSection.Schedule -> R.string.org_schedule_section
            OrgSection.Warnings -> R.string.org_warnings
            OrgSection.CutOff -> R.string.org_material_cut_off
            OrgSection.PayRuns -> R.string.org_payment_runs
        },
    )
    val tag = "orgSettings.${section.id}"
    // iOS: only the warnings page (`OrganisationWarningsSettingsView`) has the navy header; the others the flat bar.
    PPPage(
        title = title,
        tag = tag,
        onBack = onBack,
        header = { if (section == OrgSection.Warnings) OrgWarningsHeading(tag) },
        plainBar = section != OrgSection.Warnings,
    ) {
        stateItems(settings.asPageState(), tag) { s ->
            // An admin sees this page only when its editor's starting values have no rulebook answer: why nothing can be pressed.
            if (mayEdit == true && !editable(section, s, OrgEditState(mayEdit = true))) {
                item { RulesUnavailableRow(tag, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp), style = SettingsText.Footnote, wordsTag = "$tag.editUnavailable") }
            }
            when (section) {
                OrgSection.Company -> item {
                    SettingsCard {
                        ValueRow(stringResource(R.string.org_company_name), s.company.name, "$tag.name")
                        CardDivider()
                        ValueRow(stringResource(R.string.org_company_abbreviation), s.company.abbreviation, "$tag.abbreviation")
                        CardDivider()
                        ValueRow(stringResource(R.string.org_company_country), s.company.countryTitle, "$tag.country")
                        CardDivider()
                        ValueRow(stringResource(R.string.org_company_region), s.company.regionLabel, "$tag.region")
                        CardDivider()
                        ValueRow(stringResource(R.string.org_company_address), s.company.addressLines.joinToString("\n"), "$tag.address")
                    }
                }
                OrgSection.Currency -> {
                    item { GroupTitle(stringResource(R.string.org_currency_organisation)) }
                    item { SettingsCard { TitleRow("${s.currency.symbol} ${s.currency.code} — ${s.currency.title}", "$tag.option") } }
                    item { SettingsFooter(stringResource(R.string.org_currency_footer), "$tag.footer") }
                    item { GroupTitle(stringResource(R.string.org_currency_preview)) }
                    item {
                        SettingsCard {
                            ValueRow(stringResource(R.string.org_currency_symbol), s.currency.symbol, "$tag.symbol")
                            CardDivider()
                            ValueRow(stringResource(R.string.org_currency_code), s.currency.code, "$tag.code")
                            CardDivider()
                            ValueRow(stringResource(R.string.org_currency_example), s.currency.example, "$tag.example")
                        }
                    }
                }
                OrgSection.Hours -> {
                    val h = s.hours
                    h.scheduledFrom?.let { item { SettingsFooter(stringResource(R.string.org_hours_scheduled, dayLabel(it)), "$tag.scheduled") } }
                    workingHoursHistory(historyCard(mayEdit, h.history), tag)
                    item { GroupTitle(stringResource(R.string.org_hours_weekday)) }
                    item {
                        SettingsCard {
                            ValueRow(stringResource(R.string.org_hours_day_starts), h.dayStart, "$tag.dayStarts")
                            CardDivider()
                            ValueRow(stringResource(R.string.org_hours_day_ends), h.dayEnd, "$tag.dayEnds")
                            CardDivider()
                            ValueRow(stringResource(R.string.org_hours_paid_day), "${h.paidHours}h", "$tag.paidHours")
                            CardDivider()
                            ValueRow(
                                stringResource(R.string.org_hours_lunch),
                                stringResource(if (h.breakPaid) R.string.org_hours_lunch_paid else R.string.org_hours_lunch_unpaid, h.breakMinutes),
                                "$tag.lunch",
                            )
                            CardDivider()
                            ValueRow(stringResource(R.string.org_hours_overtime), "×${oneDecimalText(h.weekdayMultiplier)}", "$tag.overtime")
                        }
                    }
                    item { SettingsFooter(h.paidDayLine, "$tag.paidDayLine") }
                    item { SettingsFooter(h.dayRateNote) }
                    item { GroupTitle(stringResource(R.string.org_hours_saturday)) }
                    item { SettingsCard { Text(h.saturday, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.padding(horizontal = SettingsCardInset, vertical = 16.dp).testTag("$tag.saturday")) } }
                    item { GroupTitle(stringResource(R.string.org_hours_sunday)) }
                    item { SettingsCard { Text(h.sunday, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.padding(horizontal = SettingsCardInset, vertical = 16.dp).testTag("$tag.sunday")) } }
                }
                OrgSection.Leave -> {
                    val l = s.leave
                    item { SettingsFooter(stringResource(R.string.org_leave_applies)) }
                    item { GroupTitle(stringResource(R.string.org_leave_allowance)) }
                    item { SettingsCard { ValueRow(stringResource(R.string.org_leave_days_per_year), stringResource(R.string.org_leave_days_value, oneDecimalText(l.daysPerYear)), "$tag.days") } }
                    item { GroupTitle(stringResource(R.string.org_leave_year)) }
                    item {
                        SettingsCard {
                            TitleRow(stringResource(R.string.org_leave_year_value, monthLong(l.startMonth), monthLong(l.endMonth)), "$tag.year")
                            CardDivider()
                            ReadOnlySwitchRow(stringResource(R.string.org_leave_carry), l.carriesOver, "$tag.carry")
                            if (l.carriesOver) {
                                CardDivider()
                                ValueRow(stringResource(R.string.org_leave_carry_max), l.maxCarryOverDays?.let { oneDecimalText(it) } ?: stringResource(R.string.org_leave_no_limit), "$tag.carryMax")
                            }
                        }
                    }
                    item { GroupTitle(stringResource(R.string.org_leave_region)) }
                    item { SettingsCard { ValueRow(stringResource(R.string.org_leave_region), l.regionLabel ?: stringResource(R.string.org_leave_region_none), "$tag.region") } }
                }
                OrgSection.Schedule -> {
                    item { GroupTitle(stringResource(R.string.org_schedule_section)) }
                    item {
                        SettingsCard {
                            s.scheduleLocations.forEachIndexed { index, location ->
                                if (index > 0) CardDivider()
                                TitleRow(location, "$tag.location.$index")
                            }
                        }
                    }
                }
                OrgSection.Warnings -> {
                    val w = s.warnings
                    item { GroupTitle(stringResource(R.string.org_warnings_detection)) }
                    item {
                        SettingsCard {
                            val mode = when (w.mode) {
                                "endOfInvoicingPeriod" -> R.string.org_warnings_mode_invoicing
                                "endOfWorkingWeek" -> R.string.org_warnings_mode_week
                                else -> R.string.org_warnings_mode_days
                            }
                            TitleRow(stringResource(mode), "$tag.mode")
                            if (w.mode == "numberOfDays") {
                                CardDivider()
                                ValueRow(stringResource(R.string.org_warnings_days_ahead), w.days.toString(), "$tag.days")
                            }
                            if (w.mode == "endOfInvoicingPeriod") {
                                CardDivider()
                                ValueRow(stringResource(R.string.org_warnings_active_run), w.paymentRun ?: stringResource(R.string.org_pay_not_configured), "$tag.paymentRun")
                            }
                        }
                    }
                    item { SettingsCard { ValueRow(stringResource(R.string.org_warnings_excluded), w.excludedCount.toString(), "$tag.excluded") } }
                    item { GroupTitle(stringResource(R.string.org_warnings_types)) }
                    item {
                        SettingsCard {
                            ReadOnlySwitchRow(stringResource(R.string.org_warnings_clashes), w.detectClashes, "$tag.clashes")
                            CardDivider()
                            ReadOnlySwitchRow(stringResource(R.string.org_warnings_weekends), w.includeWeekends, "$tag.weekends")
                            if (w.includeWeekends) {
                                CardDivider()
                                WeekendRow(stringResource(R.string.org_hours_saturday), w.saturday, "$tag.saturday")
                                CardDivider()
                                WeekendRow(stringResource(R.string.org_hours_sunday), w.sunday, "$tag.sunday")
                            }
                        }
                    }
                }
                OrgSection.CutOff -> {
                    val c = s.cutOff
                    item { SettingsFooter(stringResource(R.string.org_cut_off_intro)) }
                    item { SettingsCard { ReadOnlySwitchRow(stringResource(R.string.org_cut_off_toggle), c.on, "$tag.toggle", stringResource(R.string.org_cut_off_toggle_subtitle)) } }
                    item { GroupTitle(stringResource(R.string.org_cut_off_section)) }
                    item { SettingsCard { ValueRow(stringResource(R.string.org_cut_off_time), c.time, "$tag.time") } }
                    item { SettingsFooter(if (c.on) stringResource(R.string.org_cut_off_footer_on, c.time) else stringResource(R.string.org_cut_off_footer_off)) }
                    item {
                        SettingsCard {
                            ReadOnlySwitchRow(stringResource(R.string.org_cut_off_saturday), c.saturday, "$tag.saturday", stringResource(R.string.org_cut_off_saturday_subtitle))
                            CardDivider()
                            ReadOnlySwitchRow(stringResource(R.string.org_cut_off_sunday), c.sunday, "$tag.sunday", stringResource(R.string.org_cut_off_sunday_subtitle))
                        }
                    }
                }
                OrgSection.PayRuns -> {
                    val p = s.payRuns
                    item { GroupTitle(stringResource(R.string.org_pay_at_a_glance)) }
                    item {
                        SettingsCard {
                            Text(
                                p.current?.let { stringResource(R.string.org_pay_current, it) } ?: stringResource(R.string.org_pay_not_configured),
                                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink,
                                modifier = Modifier.padding(horizontal = SettingsCardInset, vertical = 16.dp).testTag("$tag.current"),
                            )
                        }
                    }
                    item { GroupTitle("1. " + stringResource(R.string.org_pay_how)) }
                    item {
                        SettingsCard {
                            TitleRow(stringResource(if (p.runMode == "recurring_timeframe") R.string.org_pay_mode_recurring else R.string.org_pay_mode_ranges), "$tag.mode")
                        }
                    }
                    item { GroupTitle("2. " + stringResource(R.string.org_pay_periods)) }
                    item {
                        SettingsCard {
                            if (p.runMode == "recurring_timeframe") {
                                ValueRow(stringResource(R.string.org_pay_start_day), p.recurringStart, "$tag.start")
                                CardDivider()
                                ValueRow(stringResource(R.string.org_pay_end_day), p.recurringEnd, "$tag.end")
                            } else {
                                p.ranges.forEachIndexed { index, range ->
                                    if (index > 0) CardDivider()
                                    ValueRow(stringResource(R.string.org_pay_run_n, index + 1), range, "$tag.run.$index")
                                }
                            }
                        }
                    }
                    item { GroupTitle("3. " + stringResource(R.string.org_pay_day)) }
                    item {
                        SettingsCard {
                            if (p.payDateMode == "specific_dates") {
                                p.paymentDates.forEachIndexed { index, day ->
                                    if (index > 0) CardDivider()
                                    ValueRow(stringResource(R.string.org_pay_date_n, index + 1), day, "$tag.payDate.$index")
                                }
                            } else {
                                TitleRow(stringResource(R.string.org_pay_every, p.recurringPayDay), "$tag.payDay")
                            }
                        }
                    }
                    item { GroupTitle("4. " + stringResource(R.string.org_pay_line_manager)) }
                    item { SettingsCard { TitleRow(p.lineManagerReminder, "$tag.lineManager") } }
                    item { GroupTitle("5. " + stringResource(R.string.org_pay_note)) }
                    item { SettingsCard { Text(p.noteToUsers.ifBlank { "—" }, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = SettingsCardInset, vertical = 16.dp).testTag("$tag.note")) } }
                    item { GroupTitle("6. " + stringResource(R.string.org_pay_paye)) }
                    item {
                        SettingsCard {
                            Text(p.payeHelp, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(start = SettingsCardInset, end = SettingsCardInset, top = 16.dp))
                            Text(
                                p.paye ?: stringResource(R.string.org_pay_paye_none),
                                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink,
                                modifier = Modifier.padding(horizontal = SettingsCardInset, vertical = 16.dp).testTag("$tag.paye"),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WeekendRow(day: String, cover: WeekendCoverView, tag: String) {
    Column(Modifier.fillMaxWidth()) {
        ReadOnlySwitchRow(day, cover.enabled, tag)
        if (cover.enabled && cover.start != null && cover.end != null) {
            ValueRow(stringResource(R.string.org_warnings_hours_to_cover), "${cover.start}–${cover.end}", "$tag.hours")
        }
    }
}

/** What the Working hours history card (A72) shows. */
internal sealed interface HistoryCard {
    data object Hidden : HistoryCard
    data object RulesUnavailable : HistoryCard
    data class Rows(val rows: List<PayrollPolicyHistoryRow>) : HistoryCard
}

/**
 * iOS `showsHistory, !historyRows.isEmpty` (`OrganisationWorkingHoursView`): admins only, hidden when the rulebook gave
 * no row. The gate is the rulebook's `permissionLevelOf == "admin"` ([mayEdit]; no answer is not an admin), which is
 * broader than iOS's Swift `isRosterAdmin` (it also counts a stored role `super_admin` / `superadmin`; known issue #99 (2),
 * proposal P161). Where iOS hides the card because the script did not answer, an admin here sees "Couldn't load the rules — try
 * again" (AGENTS.md rule 3).
 */
internal fun historyCard(mayEdit: Boolean?, rows: List<PayrollPolicyHistoryRow>?): HistoryCard = when {
    mayEdit != true -> HistoryCard.Hidden
    rows == null -> HistoryCard.RulesUnavailable
    rows.isEmpty() -> HistoryCard.Hidden
    else -> HistoryCard.Rows(rows)
}

/** The Working hours history card, under the scheduled-change line as iOS. Tags: `$tag.history`, `$tag.history.<effectiveFrom>`. */
internal fun LazyListScope.workingHoursHistory(card: HistoryCard, tag: String) {
    if (card == HistoryCard.Hidden) return
    item(key = "$tag.history") { WorkingHoursHistoryCard(card, "$tag.history") }
}

/**
 * iOS `workingHoursHistoryCard`, a drop-down that is closed when the screen opens (RULEBOOK §4.3, 1.205.0; owner, 30 Dec
 * 2026): the title, then per row the rulebook's dates with its "In effect today" (green) or "Scheduled" (indigo; Android's
 * violet token) badge and the three day lines. Display only: every text in a row is the rulebook's
 * (`payrollPolicyHistoryRows`). No answer from the rulebook is said at once, not behind a tap.
 */
@Composable
private fun WorkingHoursHistoryCard(card: HistoryCard, tag: String) {
    var open by rememberSaveable { mutableStateOf(false) }
    PPCard(radius = 16.dp, tag = tag) {
        if (card is HistoryCard.Rows) {
            val state = stringResource(if (open) R.string.org_hours_history_open else R.string.org_hours_history_closed)
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.semantics { stateDescription = state }.testTag("$tag.toggle")
                    .heightIn(min = 48.dp).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HistoryTitle(Modifier.weight(1f))
                Icon(if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = PPInk.Ink2)
            }
            if (open) Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                card.rows.forEach { row -> HistoryRow(row, "$tag.${row.effectiveFrom}") }
            }
        } else {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HistoryTitle()
                RulesUnavailableRow(tag, modifier = Modifier, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun HistoryTitle(modifier: Modifier = Modifier) =
    Text(stringResource(R.string.org_hours_history), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = modifier)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HistoryRow(row: PayrollPolicyHistoryRow, tag: String) {
    val caption = MaterialTheme.typography.bodySmall
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag(tag), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        // The badge goes under the dates where large text leaves it no room beside them.
        FlowRow(itemVerticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(row.dates, style = caption, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2)
            if (row.inEffectToday) HistoryBadge(stringResource(R.string.org_hours_history_in_effect), PPInk.Green, PPInk.GreenTint, "$tag.inEffectToday")
            if (row.scheduled) HistoryBadge(stringResource(R.string.org_hours_history_scheduled), PPInk.Violet, PPInk.VioletTint, "$tag.scheduled")
        }
        Text(stringResource(R.string.org_hours_history_weekday, row.weekday, row.overtime), style = caption, color = PPInk.Ink2)
        Text(stringResource(R.string.org_hours_history_saturday, row.saturday), style = caption, color = PPInk.Ink2)
        Text(stringResource(R.string.org_hours_history_sunday, row.sunday), style = caption, color = PPInk.Ink2)
    }
}

@Composable
private fun HistoryBadge(title: String, tint: Color, background: Color, tag: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = PPInk.textFor(tint),
        modifier = Modifier.clip(RoundedCornerShape(50)).background(background).padding(horizontal = 6.dp, vertical = 2.dp).testTag(tag),
    )
}
