package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.MemberDetailsRead
import us.projectplanner.android.rulebook.memberDetailText
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canManageMaterialCatalogue
import us.projectplanner.android.rulebook.canViewSensitiveProfile
import us.projectplanner.android.rulebook.dataCheckPanelEnabled
import us.projectplanner.android.rulebook.dataCheckPanelVisible
import us.projectplanner.android.rulebook.displayOrganizationName
import us.projectplanner.android.rulebook.effectivePermissions
import us.projectplanner.android.rulebook.employmentLabels
import us.projectplanner.android.rulebook.employmentTypeNotChosen
import us.projectplanner.android.rulebook.employmentTypeNotSetLabel
import us.projectplanner.android.rulebook.employmentTypeOnDay
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.formatMoney
import us.projectplanner.android.rulebook.unreadNotificationBadgeCount
import us.projectplanner.android.rulebook.maskSensitiveValue
import us.projectplanner.android.rulebook.notificationDestination
import us.projectplanner.android.rulebook.notificationInboxQueryPlan
import us.projectplanner.android.rulebook.notificationPreferenceCopy
import us.projectplanner.android.rulebook.operativeRowsForPerson
import us.projectplanner.android.rulebook.overlayPayProfile
import us.projectplanner.android.rulebook.ownCompanyIsAnother
import us.projectplanner.android.rulebook.parseNotifications
import us.projectplanner.android.rulebook.visibleSortedInboxNotifications
import us.projectplanner.android.rulebook.parseOrganizationName
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.parsePayProfileDocument
import us.projectplanner.android.rulebook.parseUserNotificationPreferences
import us.projectplanner.android.rulebook.payEditorStartingValues
import us.projectplanner.android.rulebook.payKeptInCompanyProfile
import us.projectplanner.android.rulebook.payNotReadMessage
import us.projectplanner.android.rulebook.payProfilePath
import us.projectplanner.android.rulebook.payePaydayBanner
import us.projectplanner.android.rulebook.personPayProfileIds
import us.projectplanner.android.rulebook.personQualifications
import us.projectplanner.android.rulebook.rateNotSetText
import us.projectplanner.android.rulebook.readStoredRates
import us.projectplanner.android.rulebook.resolveOrganizationCurrency
import us.projectplanner.android.rulebook.resolveSensitiveProfile
import us.projectplanner.android.rulebook.safeExternalUrl
import us.projectplanner.android.rulebook.securitySwitchOn
import us.projectplanner.android.rulebook.sensitiveExportOptionLabel
import us.projectplanner.android.rulebook.SettingsHeaderText
import us.projectplanner.android.rulebook.settingsHeaderText
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.visibleNotificationPreferenceKeys

/** A page's data: waiting, no rules ("Couldn't load the rules — try again"), or ready. */
sealed interface AccountLoad<out T> {
    data object Loading : AccountLoad<Nothing>
    data object RulesUnavailable : AccountLoad<Nothing>
    /**
     * [unread]: the page's own list has nothing in it and was not read ([NotRead]). [missing]: what is not in [value] was not
     * read, so nobody can say that it is not there.
     */
    data class Ready<T>(val value: T, val offline: Boolean = false, val unread: NotRead? = null, val missing: NotRead? = null) : AccountLoad<T>
}

/** The Settings hub (iOS `SettingsView`). Display values only; every decision is a rulebook answer. */
data class SettingsHub(
    /**
     * The profile header as `settingsHeaderText` answers it (P43): name, company line, role badge and initials. iOS
     * `SettingsView`'s header.
     */
    val header: SettingsHeaderText,
    /** `displayOrganizationName(parseOrganizationName(organisation))`. */
    val organizationName: String,
    /** `safeExternalUrl(profilePhotoURL)`. */
    val photoUrl: String?,
    /** COMPANY-WIDE: an admin (`permissionLevelOf`) with the organisation document loaded, as iOS. */
    val companyWide: Boolean,
    /** `payePaydayBanner`. */
    val payeBanner: String?,
    /** `dataCheckPanelVisible({ viewerIsAdmin, dataCheckPanelEnabled })` with the organisation loaded. */
    val dataHealth: Boolean,
    /** Job documents this phone holds (iOS `jobDocumentCountsLine`), null while they load. */
    val projectDocuments: Int?,
    val smallWorksDocuments: Int?,
)

/** My Profile (iOS `SettingsProfileDetailView`): what it shows, and what its editors start from. */
data class MyProfile(
    val displayName: String?,
    val email: String?,
    val mobile: String?,
    val photoUrl: String?,
    val organizationName: String?,
    /** `readStoredRates(...).payBasis` of the shown rate: `hourly` or `day`; null when no rate is stored. */
    val rateBasis: String?,
    /** `formatMoney(rate, resolveOrganizationCurrency(organisation))`. */
    val rate: String?,
    /**
     * `employmentTypeOnDay` today, labelled with `PAYRUN_SNAPSHOT_EMPLOYMENT_LABELS`; `EMPLOYMENT_TYPE_NOT_SET_LABEL` for
     * somebody whose own company is another one while nobody has chosen their type here (`employmentTypeNotChosen`, 1.189.0).
     * Null while the pay record is not known.
     */
    val employment: String?,
    /** `personQualifications` names over the person's own `operatives` rows. */
    val qualifications: List<String>,
    /** `canViewSensitiveProfile` for the person's own billing details. */
    val billingVisible: Boolean,
    /** `maskSensitiveValue(resolveSensitiveProfile(...).vatNumber)`; empty when none is stored. */
    val vat: String,
    val utr: String,
    /** `SENSITIVE_EXPORT_OPTION_LABEL`. */
    val exportOptionLabel: String,
    /** The stored mobile number, trimmed ("" when none): the mobile editor starts from it (iOS `savedMobile`). */
    val mobileSaved: String = "",
    /** `resolveSensitiveProfile(...)`'s values, unmasked, for the billing editors (iOS `SensitiveFieldDraft.saved`). */
    val vatSaved: String = "",
    val utrSaved: String = "",
    /**
     * False: the billing details could not be read ([TaxIdsRead.NotRead]), so [vat], [utr] and their saved values say
     * nothing. The page shows "Billing details could not be loaded." instead of the fields and saves none.
     */
    val billingLoaded: Boolean = true,
    /** The live `users/{uid}` document as stored: the `before` of `userProfileWriteFields` when the mobile is saved. */
    val storedUser: JsonObject = JsonObject(emptyMap()),
    /**
     * What the copy of a saved mobile number onto the person's own Operatives row reads ([LinkedRowCopier]); null
     * when the rulebook could not parse the organisation's users (a Ready profile has always read them): then no copy
     * is made, and the page says the rules could not be read.
     */
    val linkedRow: LinkedRowInputs? = null,
    /** `TIMESHEET_RATE_NOT_SET_TEXT`: the open company, which is not the person's own, has no rate for them. Null: nothing to say. */
    val rateNotSet: String? = null,
    /** `PAY_NOT_READ_MESSAGE`: what that company pays them was refused or could not be read, so neither rate nor type is shown. */
    val payNotRead: String? = null,
    /**
     * In a company that is not the person's own, what stands where it has no mobile number of them (`memberDetailText`,
     * 1.195.0): "Not set", "…" while its record is read or "Not loaded". Null: the number is on their account.
     */
    val mobileNoneText: String? = null,
    /** False: that record is not read, so its number is not known and is not typed over. */
    val detailsRead: Boolean = true,
) {
    /** The unmasked billing values never reach a log: [vatSaved] and [utrSaved] print as `***`. */
    override fun toString(): String =
        "MyProfile(displayName=$displayName, email=$email, mobile=$mobile, photoUrl=$photoUrl, " +
            "organizationName=$organizationName, rateBasis=$rateBasis, rate=$rate, employment=$employment, rateNotSet=$rateNotSet, payNotRead=$payNotRead, " +
            "qualifications=$qualifications, billingVisible=$billingVisible, vat=$vat, utr=$utr, " +
            "exportOptionLabel=$exportOptionLabel, mobileSaved=$mobileSaved, vatSaved=$MASKED, utrSaved=$MASKED, billingLoaded=$billingLoaded, " +
            "storedUser=$storedUser)"

    private companion object {
        const val MASKED = "***"
    }
}

/** One notification toggle, shown with its current value (iOS `SettingsNotificationsHubView`). */
data class NotificationToggle(val key: String, val label: String, val description: String, val on: Boolean)

/** One inbox row (iOS `NotificationRowView`), from `parseNotificationDocument`. */
data class InboxRow(
    val id: String,
    val type: String,
    val title: String,
    val message: String,
    val detail: String?,
    val createdAtMs: Long?,
    val isRead: Boolean,
    /** `notificationDestination`: `{ kind, relatedId?, dayKey?, userId?, catalogue? }`. */
    val destination: JsonObject?,
    /** `parseNotificationDocument`'s `deepLinkWeekStartMs`: the week a timesheet notice is about (iOS `deepLinkWeekStart`). */
    val weekStartMs: Long? = null,
)

/**
 * The signed-in person's own pages: Settings hub, My Profile, My notifications and the notifications inbox. Read only.
 * Everything shown is a rulebook answer over the stored documents (`parseUserDocument`, the organisation document,
 * `parseNotificationDocument`, the pay profile and the private billing document).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AccountData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val listener: PlannedListener,
    private val session: Session,
    /** `platformConfig/app` (null until read or when missing; the rulebook's switches answer for that themselves). */
    private val platformConfig: Flow<JsonObject?>,
    scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** How long the pay of somebody whose own company is another one waits for the server, as [PeopleData]'s person page. */
    private val waitMs: Long = 5_000,
) {
    private val sharing = SharingStarted.WhileSubscribed(5_000)
    private val isAdmin = session.permissionLevel == "admin"

    /** The live organisation document (none listed when missing or refused). */
    val organizationDocument: Flow<Live> = listener.listenOrganization(session.organizationId)
        .distinctUntilChanged()
        .map { rows -> Live.Rows(rows.documents.map { it.data }, rows.fromCache, rows.failedSources) }
        .shareIn(scope, sharing, 1)

    private val config: Flow<JsonObject?> = platformConfig.onStart { emit(null) }.distinctUntilChanged()

    /**
     * The person's own `users/{uid}` document, live (known issue #22: My Profile and My notifications used to read it
     * once per session). The session's copy until the listener answers, and when it lists none. In a company that is
     * not the person's home one each snapshot is read as that company sees it ([sessionUserDocument], the rulebook's
     * `organizationSessionUser`; review M2) with that company's own details of them (1.195.0), never the home company's
     * document as stored; with no rulebook answer the session's copy stays.
     */
    private val own: Flow<OwnDocument> = ownDocument(engine, listener, session).shareIn(scope, sharing, 1)

    /** [own], without how far the read of the details is. */
    val storedUser: Flow<JsonObject> = own.map { it.user }.distinctUntilChanged()

    // MARK: Settings hub

    private data class HubInputs(val organization: Live, val config: JsonObject?, val jobs: Live?, val person: SignedInPerson)

    val hub: Flow<AccountLoad<SettingsHub>> = combine(organizationDocument, config, org.jobs, signedInPerson(engine, listener, session), ::HubInputs)
        .mapLatest { buildHub(it.organization as Live.Rows, it.config, it.jobs, it.person) }
        .startedAgain(org.asked) { it == AccountLoad.RulesUnavailable }
        .distinctUntilChanged()

    private suspend fun buildHub(doc: Live.Rows, config: JsonObject?, jobs: Live?, person: SignedInPerson): AccountLoad<SettingsHub> {
        val unavailable = AccountLoad.RulesUnavailable
        val orgDoc = doc.items.firstOrNull()
        val stored = orgDoc?.let { engine.parseOrganizationName(it) } ?: session.organizationName
        val name = engine.displayOrganizationName(stored) ?: return unavailable
        // P43: the header's name, company line, badge and initials are one rulebook answer (iOS `SettingsView`).
        val header = engine.settingsHeaderText(
            firstName = person.firstName,
            surname = person.surname,
            email = session.email ?: session.user.text("email"),
            organizationName = stored,
            level = session.permissionLevel,
            isSuperAdmin = session.user.flag("isSuperAdmin") == true,
        ) ?: return unavailable
        val photo = engine.safeExternalUrl(person.photoUrl) ?: return unavailable
        val loaded = orgDoc != null
        val banner = if (isAdmin && loaded) engine.payePaydayBanner(orgDoc, loaded = true, viewerIsAdmin = true) ?: return unavailable else null
        val enabled = engine.dataCheckPanelEnabled(config, session.organizationId) ?: return unavailable
        val dataHealth = loaded && (engine.dataCheckPanelVisible(isAdmin, enabled) ?: return unavailable)
        val rows = jobs as? Live.Rows
        return AccountLoad.Ready(
            SettingsHub(
                header = header,
                organizationName = name,
                photoUrl = photo.value,
                companyWide = isAdmin && loaded,
                payeBanner = banner?.value,
                dataHealth = dataHealth,
                projectDocuments = rows?.jobsOfKind("projects")?.size,
                smallWorksDocuments = rows?.jobsOfKind("smallWorks")?.size,
            ),
            offline = doc.failedSources > 0,
        )
    }

    // MARK: My Profile

    /** The company the person's account names. */
    private val ownCompany = homeOrganizationOf(session.userDocument)

    /** What the read of the person's own pay profile depends on. */
    private data class PayAsk(val kept: Boolean, val visitor: Boolean)

    /**
     * Read only while this company keeps the person's pay on its own profile of them (`payKeptInCompanyProfile`): while
     * `securitySwitchOn(config, org, "privatePay")` (iOS `payShown`), and for somebody whose own company is another one with
     * the switch off too (1.189.0). Of anybody else a refused or failed read shows what the users document holds, as iOS.
     */
    private val payProfile: Flow<PayProfileRead> = config
        .mapLatest { cfg ->
            val privatePay = engine.securitySwitchOn(cfg, session.organizationId, "privatePay") ?: return@mapLatest null
            PayAsk(
                engine.payKeptInCompanyProfile(session.organizationId, ownCompany, privatePay) ?: return@mapLatest null,
                engine.ownCompanyIsAnother(session.organizationId, ownCompany) ?: return@mapLatest null,
            )
        }
        .distinctUntilChanged()
        .flatMapLatest { ask ->
            when {
                ask == null -> flowOf(PayProfileRead.RulesUnavailable)
                !ask.kept -> flowOf(PayProfileRead.NotRead)
                ask.visitor -> {
                    val former = session.user["formerUserIds"] ?: JsonArray(emptyList())
                    val ids = engine.personPayProfileIds(JsonObject(mapOf("id" to JsonPrimitive(session.uid), "formerUserIds" to former)))
                    if (ids == null) flowOf(PayProfileRead.RulesUnavailable)
                    else payProfileRead(engine, listener, session.organizationId, ids, visitor = true, waitMs)
                }
                else -> {
                    val path = engine.payProfilePath(session.organizationId, session.uid)
                    if (path == null) flowOf(PayProfileRead.RulesUnavailable)
                    else listener.listenDocument(path).map { rows ->
                        val stored = rows.documents.firstOrNull()
                        if (stored == null) PayProfileRead.Read(null)
                        else engine.parsePayProfileDocument(stored.id, stored.data)?.let { PayProfileRead.Read(it) } ?: PayProfileRead.RulesUnavailable
                    }
                }
            }
        }

    private val billingDocument: Flow<TaxIdsRead> = taxIdsRead(engine, listener, session.uid)

    val profile: Flow<AccountLoad<MyProfile>> = combine(
        listOf(organizationDocument, org.viewer, org.operatives, payProfile, billingDocument, own, org.users, config, org.emailClaims),
    ) { it.toList() }
        .mapLatest { values -> buildProfile(values) }
        .startedAgain(org.asked) { it == AccountLoad.RulesUnavailable }
        .distinctUntilChanged()

    private suspend fun buildProfile(values: List<Any?>): AccountLoad<MyProfile> {
        val unavailable = AccountLoad.RulesUnavailable
        val doc = values[0] as Live.Rows
        val viewer = values[1] as ViewerState
        val operatives = values[2] as Live
        val pay = values[3] as PayProfileRead
        val billing = values[4] as TaxIdsRead
        val (live, details) = values[5] as OwnDocument
        val roster = values[6] as Live
        val cfg = values[7] as JsonObject?
        val claims = values[8] as CompanyClaims
        if (claims == CompanyClaims.RulesUnavailable || viewer is ViewerState.RulesUnavailable || operatives is Live.RulesUnavailable || pay is PayProfileRead.RulesUnavailable) return unavailable
        if (viewer !is ViewerState.Ready || operatives !is Live.Rows) return AccountLoad.Loading
        if (billing is TaxIdsRead.RulesUnavailable) return unavailable
        val orgDoc = doc.items.firstOrNull()
        // The organisation's leave defaults go to the users reader, as iOS `parseAppUserDocument` sends them (#119).
        val leaveDefaults = organizationAnnualLeaveDefaultsMap(orgDoc)
        val user = engine.parseUserDocument(session.uid, live, leaveDefaults, session.timeZone) ?: return unavailable

        val rows = payRows(live, pay, orgDoc, leaveDefaults) ?: return unavailable

        // The person's own catalogue rows: the `operatives` rows whose id is one of their booking ids (`bookingIdsForAccount`),
        // and those their profile on Manage Users shows ([PeopleData]), one on an email this company gave them included.
        val own = viewer.viewer.allOwnBookingIds.toSet() + (ownRowIds(user, roster, operatives.items, claims.byEmail) ?: return unavailable)
        val ownRows = operatives.items.filter { it.text("id") in own }
        val qualifications = engine.personQualifications(ownRows, session.uid)?.mapNotNull { it.text("name")?.takeIf(String::isNotBlank) } ?: return unavailable

        val role = engine.taskViewerRole(session.userDocument) ?: return unavailable
        val billingVisible = engine.canViewSensitiveProfile(session.uid, session.uid, role) ?: return unavailable
        // Not read is not "none saved": nothing is resolved, not even the old copies on `users/{uid}`.
        val sensitive = (billing as? TaxIdsRead.Read)?.let { engine.resolveSensitiveProfile(it.document, live) ?: return unavailable }
        val vatSaved = sensitive?.text("vatNumber").orEmpty()
        val utrSaved = sensitive?.text("utrNumber").orEmpty()
        val vat = vatSaved.let { if (it.isEmpty()) "" else engine.maskSensitiveValue(it) ?: return unavailable }
        val utr = utrSaved.let { if (it.isEmpty()) "" else engine.maskSensitiveValue(it) ?: return unavailable }
        val exportLabel = engine.sensitiveExportOptionLabel() ?: return unavailable

        val orgName = orgDoc?.let { engine.parseOrganizationName(it) } ?: session.organizationName

        // The linked Operatives row copy's inputs (iOS `UserStore.linkedRowCopy`): the parsed person, the parsed roster
        // and rows, and `privatePay` as iOS passes it (`SecuritySwitchContext.privatePay || !hasRead`). `cfg == null`
        // covers both `platformConfig/app` not read yet and the document missing: either way privacy stays on, so no
        // pay key is written.
        val privatePay = cfg == null || (engine.securitySwitchOn(cfg, session.organizationId, "privatePay") ?: return unavailable)
        val linkedRow = (roster as? Live.Rows)?.let { LinkedRowInputs(profile = user, roster = it.items, rows = operatives.items, privatePay = privatePay) }
        return AccountLoad.Ready(
            MyProfile(
                displayName = user.text("displayName")?.trim()?.ifEmpty { null },
                email = session.email ?: user.text("email"),
                mobile = user.text("mobileNumber")?.trim()?.ifEmpty { null },
                photoUrl = engine.safeExternalUrl(user.text("profilePhotoURL"))?.value,
                organizationName = engine.displayOrganizationName(orgName) ?: return unavailable,
                rateBasis = rows.rateBasis,
                rate = rows.rate,
                employment = rows.employment,
                qualifications = qualifications,
                billingVisible = billingVisible,
                vat = vat,
                utr = utr,
                exportOptionLabel = exportLabel,
                mobileSaved = user.text("mobileNumber")?.trim().orEmpty(),
                vatSaved = vatSaved,
                utrSaved = utrSaved,
                billingLoaded = billing is TaxIdsRead.Read,
                storedUser = live,
                linkedRow = linkedRow,
                rateNotSet = rows.rateNotSet,
                payNotRead = rows.notRead,
                mobileNoneText = details?.let { engine.memberDetailText(null, it) ?: return unavailable },
                detailsRead = details == null || details == MemberDetailsRead.Loaded,
            ),
            offline = doc.failedSources > 0 || (billing as? TaxIdsRead.NotRead)?.failed == true || (pay as? PayProfileRead.NotLoaded)?.offline == true,
        )
    }

    /** `operativeRowsForPerson`: [user]'s rows by the company's people and its email claims ([claims]). None while those are not read: the booking ids' rows are shown as before. Null: no answer. */
    private suspend fun ownRowIds(user: JsonObject, roster: Live, operatives: List<JsonObject>, claims: Map<String, String>?): Set<String>? {
        if (claims == null || operatives.isEmpty() || roster !is Live.Rows) return emptySet()
        val input = StaffRecordInput.of(engine, roster.items, operatives) ?: return null
        return engine.operativeRowsForPerson(StaffRecordInput.person(user), input.operatives, input.roster, claims)?.mapNotNull { it.text("id") }?.toSet()
    }

    /** What the page says of the person's pay in the open company: [MyProfile]'s fields of the same names. */
    private data class PayRows(val rateBasis: String? = null, val rate: String? = null, val employment: String? = null, val rateNotSet: String? = null, val notRead: String? = null)

    /** Null: no answer from the rulebook. */
    private suspend fun payRows(live: JsonObject, pay: PayProfileRead, orgDoc: JsonObject?, leaveDefaults: JsonObject?): PayRows? {
        val visitor = engine.ownCompanyIsAnother(session.organizationId, ownCompany) ?: return null
        val profile = (pay as? PayProfileRead.Read)?.profile
        // Somebody whose own company is another one has this company's pay or none (1.189.0): never what their account holds,
        // and nothing is said of it until their profile here was read.
        val here = if (!visitor) null else when (pay) {
            is PayProfileRead.NotLoaded -> return PayRows(notRead = engine.payNotReadMessage() ?: return null)
            is PayProfileRead.Read ->
                engine.payEditorStartingValues(namingOwnCompany(live, ownCompany), profile, privatePay = true, session.organizationId) ?: return null
            else -> return PayRows()
        }
        // The pay profile goes over the stored users document (iOS `currentUserWithPay`), then the merged document is
        // read by `parseUserDocument`, so the rates and the employment transition come from the profile when it holds
        // them (overlaying onto the already-parsed person would miss `employmentTypeEffectiveAt`, which the reader turns
        // into `employmentTypeEffectiveAtMs`).
        val stored = when {
            here != null -> here["record"] as? JsonObject ?: return null
            pay is PayProfileRead.Read -> engine.overlayPayProfile(live, profile) ?: return null
            else -> live
        }
        val shown = engine.parseUserDocument(session.uid, stored, leaveDefaults, session.timeZone) ?: return null
        val rates = engine.readStoredRates(shown) ?: return null
        val basis = rates.text("payBasis")
        val amount = when (basis) {
            "hourly" -> (rates["hourlyRate"] as? JsonPrimitive)?.content?.toDoubleOrNull()
            else -> (rates["dayRate"] as? JsonPrimitive)?.content?.toDoubleOrNull()
        }
        val currency = engine.resolveOrganizationCurrency(orgDoc) ?: return null
        val rate = amount?.let { engine.formatMoney(it, currency) ?: return null }

        val notChosen = here != null && (engine.employmentTypeNotChosen(session.organizationId, ownCompany, here.text("employmentType")) ?: return null)
        val employment = if (notChosen) engine.employmentTypeNotSetLabel() ?: return null else {
            val employmentUser = JsonObject(mapOf(
                "employmentType" to (shown["employmentType"] ?: JsonNull),
                "employmentTypeTransitionFrom" to (shown["employmentTypeTransitionFrom"] ?: JsonNull),
                "employmentTypeEffectiveAt" to ((shown["employmentTypeEffectiveAtMs"] as? JsonPrimitive)?.content?.toDoubleOrNull()
                    ?.let { JsonPrimitive(DailyOverviewInput.iso(it.toLong())) } ?: JsonNull),
            ))
            val type = engine.employmentTypeOnDay(employmentUser, DailyOverviewInput.iso(nowMs()), session.timeZone) ?: return null
            val labels = engine.employmentLabels() ?: return null
            labels.text(if (type == "paye") "paye" else "selfEmployed") ?: return null
        }
        return PayRows(
            rateBasis = if (amount != null) (if (basis == "hourly") "hourly" else "day") else null,
            rate = rate,
            employment = employment,
            rateNotSet = if (here != null && amount == null) engine.rateNotSetText() ?: return null else null,
        )
    }

    // MARK: My notifications

    /**
     * The toggles this person sees (`visibleNotificationPreferenceKeys(audience)`), each with `notificationPreferenceCopy`
     * and its stored value (`parseUserNotificationPreferences(users/{uid}.notificationPreferences)`). The audience is
     * iOS `UserStore.notificationPreferenceAudience`: the role (`taskViewerRole`), the Projects / Small works toggles
     * (`effectivePermissions`), and `canManageMaterialCatalogue`.
     */
    val notificationToggles: Flow<AccountLoad<List<NotificationToggle>>> = storedUser
        .map { it["notificationPreferences"] as? JsonObject }
        .distinctUntilChanged()
        .mapLatest { buildToggles(it) }
        .startedAgain(org.asked) { it == AccountLoad.RulesUnavailable }

    private suspend fun buildToggles(stored: JsonObject?): AccountLoad<List<NotificationToggle>> {
        val unavailable = AccountLoad.RulesUnavailable
        val role = engine.taskViewerRole(session.userDocument) ?: return unavailable
        val permissions = engine.effectivePermissions(session.userDocument) ?: return unavailable
        val materials = engine.canManageMaterialCatalogue(role) ?: return unavailable
        val audience = JsonObject(mapOf(
            "role" to role,
            "catalogue" to JsonObject(mapOf(
                "projects" to JsonPrimitive(permissions.flag("projects") == true),
                "smallWorks" to JsonPrimitive(permissions.flag("smallWorks") == true),
            )),
            "canManageMaterials" to JsonPrimitive(materials),
        ))
        val keys = engine.visibleNotificationPreferenceKeys(audience) ?: return unavailable
        val prefs = engine.parseUserNotificationPreferences(stored) ?: return unavailable
        val rows = keys.map { key ->
            val copy = engine.notificationPreferenceCopy(key, audience) ?: return unavailable
            NotificationToggle(key, copy.text("label") ?: key, copy.text("description").orEmpty(), prefs.flag(key) == true)
        }
        return AccountLoad.Ready(rows)
    }

    // MARK: Notifications inbox

    /**
     * The inbox: the person's newest `notifications` rows (`notificationInboxQueryPlan`), read by `parseNotificationDocument`, kept by
     * `inboxNotificationVisibleToUser` with every id the person
     * goes by (`personIdSet`), ordered by `compareInboxNotificationsByCreatedAt` in the script
     * (`visibleSortedInboxNotifications`, in trips of 250 with the sort in the last), each with its `notificationDestination`.
     * Asked again when a reminder written ahead of time falls due ([askedAgainWhenDue]).
     */
    val inbox: Flow<AccountLoad<List<InboxRow>>> = inboxRead()
        .flatMapLatest { read ->
            when (read) {
                InboxRead.Loading -> flowOf(AccountLoad.Loading)
                InboxRead.RulesUnavailable -> flowOf(AccountLoad.RulesUnavailable)
                is InboxRead.Ready -> askedAgainWhenDue(nowMs, read.dueMs) { now -> buildInbox(read, now) }
            }
        }
        .startedAgain(org.asked) { it == AccountLoad.RulesUnavailable }
        .distinctUntilChanged()

    /**
     * The bell dot (iOS `CanonicalBusinessEngine.unreadNotificationBadgeCount`): the same rows, parsed, then one
     * `unreadNotificationBadgeCount` call, asked again when a reminder falls due as the inbox is. Null until it answers
     * (no dot is guessed). The number on the app icon follows this too.
     */
    val unreadCount: Flow<Int?> = inboxRead()
        .flatMapLatest { read ->
            if (read !is InboxRead.Ready) flowOf(null)
            else askedAgainWhenDue(nowMs, read.dueMs) { now -> engine.unreadNotificationBadgeCount(read.rows, read.ids, now) }
        }
        .distinctUntilChanged()

    /** The inbox rows as read, before asking which of them show now. */
    private sealed interface InboxRead {
        data object Loading : InboxRead
        data object RulesUnavailable : InboxRead
        /** [rows] parsed, [ids] every id the person goes by. */
        data class Ready(val rows: List<JsonObject>, val ids: List<String>, val offline: Boolean, val unread: NotRead?) : InboxRead {
            /** Each row's own moment (a reminder written ahead of time holds the moment it is due). */
            val dueMs: List<Long> = rows.mapNotNull(::createdAtMs)
        }
    }

    /** The rulebook says which rows to read; with no answer it is asked again ([untilAnswered]), and nothing is read meanwhile. */
    private fun inboxRead(): Flow<InboxRead> = untilAnswered { engine.notificationInboxQueryPlan(session.uid) }
        .flatMapLatest { plan -> if (plan == null) flowOf(InboxRead.RulesUnavailable) else inboxRead(plan) }

    private fun inboxRead(plan: List<PlannedQuery>): Flow<InboxRead> = combine(
        listener.listen(session.organizationId, plan),
        org.viewer,
        // Pull to refresh: the reader and the inbox rules are asked again; the same answer changes nothing.
        listener.askRounds(),
    ) { rows, viewer, _ -> rows to viewer }
        .mapLatest { (stored, viewer) ->
            if (stored == null || viewer is ViewerState.RulesUnavailable) return@mapLatest InboxRead.RulesUnavailable
            if (viewer !is ViewerState.Ready) return@mapLatest InboxRead.Loading
            val ids = (viewer.viewer.viewer["ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }
                ?: return@mapLatest InboxRead.RulesUnavailable
            val parsed = engine.parseNotifications(stored.documents, session.timeZone, session.organizationId)
                ?: return@mapLatest InboxRead.RulesUnavailable
            InboxRead.Ready(parsed, ids, offline = stored.failedSources > 0, unread = stored.notRead())
        }

    private suspend fun buildInbox(read: InboxRead.Ready, now: Long): AccountLoad<List<InboxRow>> {
        val unavailable = AccountLoad.RulesUnavailable
        val role = session.permissionLevel
        // Kept and ordered in the script, in trips of 250 (iOS `visibleSortedInboxNotifications`; known issues #120, #125).
        val ordered = engine.visibleSortedInboxNotifications(read.rows, read.ids, now) ?: return unavailable
        val rows = ordered.map { row ->
            InboxRow(
                id = row.text("id").orEmpty(),
                type = row.text("type").orEmpty(),
                title = row.text("title").orEmpty(),
                message = row.text("message").orEmpty(),
                detail = row.text("detail")?.takeIf(String::isNotBlank),
                createdAtMs = createdAtMs(row),
                isRead = row.flag("isRead") == true,
                destination = engine.notificationDestination(row, role),
                weekStartMs = wholeMs(row, "deepLinkWeekStartMs"),
            )
        }
        return AccountLoad.Ready(rows, offline = read.offline, unread = read.unread)
    }

    private companion object {
        /** `parseNotificationDocument`'s `createdAtMs`. */
        fun createdAtMs(row: JsonObject): Long? = wholeMs(row, "createdAtMs")

        fun wholeMs(row: JsonObject, field: String): Long? = (row[field] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toLong()
    }
}
