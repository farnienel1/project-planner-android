package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.annualLeaveAdjustmentAuthorName
import us.projectplanner.android.rulebook.annualLeaveAdjustmentNote
import us.projectplanner.android.rulebook.canAdjustAnnualLeave
import us.projectplanner.android.rulebook.canBookLeaveFor
import us.projectplanner.android.rulebook.canDecideLeave
import us.projectplanner.android.rulebook.canViewAnnualLeaveAdjustments
import us.projectplanner.android.rulebook.canViewPersonPay
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.isWeekendDayKeys
import us.projectplanner.android.rulebook.leaveDayKinds
import us.projectplanner.android.rulebook.leaveDaysInRange
import us.projectplanner.android.rulebook.leaveDecisionRequesterEach
import us.projectplanner.android.rulebook.leaveOperativeRowIdForAccount
import us.projectplanner.android.rulebook.leaveRecordsForAccount
import us.projectplanner.android.rulebook.parseAnnualLeaveDefaults
import us.projectplanner.android.rulebook.personIdSet
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.LeavePersonPageLists
import us.projectplanner.android.rulebook.LeaveTeamRow
import us.projectplanner.android.rulebook.leavePersonPageLists
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.ConcurrentHashMap

/** One person's leave calendar, read only. */
sealed interface PersonLeaveState {
    data object Loading : PersonLeaveState

    /** The engine had no answer: "Couldn't load the rules — try again". Never a guess. */
    data object RulesUnavailable : PersonLeaveState

    /** `annualLeaveTeamPeople` doesn't list this person for the viewer (or the Team page is hidden): nothing is shown. */
    data object NotOnTeam : PersonLeaveState

    /** As [NotOnTeam], but the people were not read, for [why]: nobody knows whether they are on it (known issue 1410). */
    data class Unread(val why: NotRead) : PersonLeaveState

    data class Ready(
        /** The person as `annualLeaveTeamPeople` listed them (a users row, or a catalogue operative with no account). */
        val person: JsonObject,
        /**
         * The leave report can be opened: a users account (the report is per account, as iOS `HolidayReportView(user:)`)
         * whose leave history `canViewAnnualLeaveAdjustments` lets the viewer see (as web `OperativeAnnualLeaveCalendar`).
         */
        val canOpenReport: Boolean,
        val todayKey: String,
        /** The month shown (`YYYY-MM`), counted from the organisation's today. */
        val monthKey: String,
        /** `leaveDayKind` over the person's records for each day of [monthKey], in order. */
        val dayKinds: Map<String, JsonObject>,
        /** `leaveRecordsForAccount`: the person's records, in the reader's order, with `leaveDaysInRange` days. */
        val records: List<LeaveRecordRow>,
        /** The region's bank holidays that have loaded (day key → name), for the calendar. */
        val bankHolidays: Map<String, String> = emptyMap(),
        /**
         * The bank holidays of the month shown and of the person's records: still loading (the page shows and is
         * counted again as they arrive, as iOS), loaded, or missing (counted without them, with a notice).
         */
        val bankHolidayStatus: HolidayStatus = HolidayStatus.Loaded,
        val fromCache: Boolean,
        val failedSources: Int,
        /** The leave was not read and the phone holds none of anybody's ([NotRead]): the whole page would be a guess. */
        val leaveUnread: NotRead? = null,
        /** The days of [monthKey] the rulebook calls a weekend (`isWeekendDayKey`, organisation zone): shading only (#116). */
        val weekendDayKeys: Set<String> = emptySet(),
        /**
         * The person's balance for the leave year containing today (iOS `AnnualLeaveBalanceHero` on
         * `OperativeAnnualLeaveCalendarView`), or why it is not shown. The same figures every viewer sees; only the
         * notes' wording follows `canViewPersonPay` ([PersonBalanceAccess.showsEmploymentType]).
         */
        val balance: LeaveBalance = LeaveBalance.Loading,
        /**
         * The adjustment form (iOS `AnnualLeaveAdjustmentForm`, parity A63): only for an account, when
         * `canAdjustAnnualLeave(viewer, person, roster)` allows the viewer and the balance shown has a paid allowance
         * (`annualLeaveBalance(...).hasAllowance`), as iOS `canAdjustLeave && summary.hasAllowance`. Null: no form.
         */
        val adjust: LeaveAdjustBasis? = null,
        /**
         * Booking or changing this person's leave from the calendar (iOS `bookPanel` / `changePanel`, parity A63): who
         * the record is filed under and whether `canBookLeaveFor` lets the viewer ([PersonLeaveBookBasis.mayBook]).
         * Saved by [PersonLeaveBooker]. Null while the page has no person to book for.
         */
        val book: PersonLeaveBookBasis? = null,
        /** What each day of [monthKey] is coloured, plain and once opened ([LeaveDayColours]). */
        val dayColours: Map<String, LeaveDayColours>,
        /** `leavePersonPageLists` over [records] from the organisation's today: booked, pending and still to come. */
        val lists: LeavePersonPageLists,
        /** Each of [records] in the rulebook's words, by record id. */
        val recordWords: Map<String, LeaveRecordWords>,
        /** The person's Team row (`annualLeaveTeamPersonRow`): the line under the name ("Operative · email") and their trade. */
        val row: LeaveTeamRow? = null,
    ) : PersonLeaveState
}

/**
 * What the viewer may read and see for a Team person's balance, every answer the rulebook's:
 * - [payIds]: whose pay record gives the employment type: the account's id, then its former ids (iOS
 *   `AnnualLeaveEmploymentModel` reads them for any account on the page). Null for a catalogue person with no account:
 *   nothing is read and no type is passed (a missing type is self-employed, RULEBOOK §4.4; iOS passes `self_employed`).
 * - [adjustmentIds]: the ids whose adjustments are read: the account's id only, as iOS
 *   (`adjustmentsModel.listen(userIds: [subject.id])`) and web (`useAnnualLeaveAdjustments(orgId, subject.id)`), and as
 *   the read rule allows a line manager (a former id is not one they line-manage, so its query would be refused and
 *   hide the balance). Only when `canViewAnnualLeaveAdjustments` allows the viewer; null: none are read and the balance
 *   counts without them, as iOS (`personAdjustments` is empty then).
 * - [ownerIds]: every id the person goes by (`personIdSet(account, roster)`: their id, former ids and same-email
 *   accounts), the ids the card's rows are kept by (`annualLeaveAdjustmentsForPerson`), as iOS
 *   `adjustmentsModel.rows(for: RulebookPeople.ownerIds(for: subject, users:))`. Null when [adjustmentIds] is.
 * - [showsEmploymentType]: `canViewPersonPay(viewer, person, roster, { context: 'profile' })`, so the notes name the
 *   employment type for the person, admins, an Operatives manager for an operative; a line manager who is none of
 *   these gets the rulebook's neutral wording (iOS `userStore.canViewPay(of:context: .profile)`).
 */
internal data class PersonBalanceAccess(
    val payIds: List<String>?,
    val adjustmentIds: List<String>?,
    val showsEmploymentType: Boolean,
    val ownerIds: List<String>? = null,
    /** Their own company is another one: their pay record here is read with `privatePay` off too (1.195.0). */
    val elsewhere: Boolean = false,
) {
    companion object {
        /**
         * [teamViewer] is the viewer as the Team rules take it ([LeaveTeam.viewer]), [payViewer] the signed-in users row
         * (as the People pages pass `canViewPersonPay`), [person] the row `annualLeaveTeamPeople` listed, [account] their
         * users row (null for a catalogue person). Null when the engine had no answer.
         */
        suspend fun of(
            engine: RulebookEngine,
            teamViewer: JsonObject,
            payViewer: JsonObject,
            /** The open company, and the one the viewer's own account names ([homeOrganizationOf]). */
            organizationId: String,
            viewerCompany: JsonElement?,
            person: JsonObject,
            account: JsonObject?,
            users: List<JsonObject>,
        ): PersonBalanceAccess? {
            val shows = engine.canViewPersonPay(payViewer, person, users, "profile", organizationId, viewerCompany) ?: return null
            if (account == null) return PersonBalanceAccess(null, null, shows)
            val id = account.text("id") ?: return null
            val former = (account["formerUserIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.ifEmpty { null } }.orEmpty()
            val payIds = (listOf(id) + former).distinct()
            val mayReadAdjustments = engine.canViewAnnualLeaveAdjustments(teamViewer, account, users) ?: return null
            val elsewhere = account.detailsHere != null
            if (!mayReadAdjustments) return PersonBalanceAccess(payIds, null, shows, elsewhere = elsewhere)
            val ownerIds = engine.personIdSet(account, JsonArray(users))?.takeIf { it.isNotEmpty() } ?: return null
            return PersonBalanceAccess(payIds, listOf(id), shows, ownerIds, elsewhere)
        }
    }
}

/** The pay record of the person [access] opens (null: nobody yet): nothing is read for a person with no account (iOS `employment` self-employed; here no type). */
internal fun LeavePayRecords.payRecordFor(access: Flow<PersonBalanceAccess?>): Flow<LeavePayRecord> =
    access.map { Triple(it?.payIds, it != null, it?.elsewhere == true) }.distinctUntilChanged()
        .answerStandsFor<_, LeavePayRecord>(LeavePayRecord.Loading, { it != LeavePayRecord.RulesUnavailable }) { (ids, open, elsewhere) ->
            when {
                !open -> flowOf(LeavePayRecord.Loading)
                ids == null -> flowOf(LeavePayRecord.Off)
                else -> payRecord(ids, elsewhere)
            }
        }

/**
 * Their adjustments. Not the viewer's to see (`canViewAnnualLeaveAdjustments`, no [PersonBalanceAccess.adjustmentIds]): never read,
 * the balance counts without them.
 */
internal fun LeavePayRecords.adjustmentsFor(access: Flow<PersonBalanceAccess?>): Flow<LeaveAdjustments> =
    access.map { it?.adjustmentIds to (it != null) }.distinctUntilChanged()
        .answerStandsFor<_, LeaveAdjustments>(LeaveAdjustments.Loading, { it is LeaveAdjustments.Rows }) { (ids, open) ->
            when {
                !open -> flowOf(LeaveAdjustments.Loading)
                ids == null -> flowOf(LeaveAdjustments.Rows(emptyList(), failed = false))
                else -> adjustments(ids)
            }
        }

/**
 * The ids of [records] the viewer may remove: `canDecideLeave` on each record's `leaveDecisionRequester` (iOS `canDecide`). A record
 * that names nobody is not one of them. Every question carries the whole [roster], and one person's records nearly all name the same
 * requester: whose they are is asked together, and whether the viewer may decide once for each different person, not once a record
 * (sixty records were a hundred and twenty trips, at every turn of the month). Null when the engine had no answer.
 */
internal suspend fun removableLeaveIds(engine: RulebookEngine, viewer: JsonObject, records: List<JsonObject>, roster: List<JsonObject>): Set<String>? {
    val named = records.mapNotNull { record -> record.text("id")?.let { it to record } }
    val requesters = engine.leaveDecisionRequesterEach(named.map { it.second }, roster) ?: return null
    val may = HashMap<JsonObject, Boolean>()
    for (who in requesters.mapNotNull { it.value }.distinct()) may[who] = engine.canDecideLeave(viewer, who, roster) ?: return null
    return named.zip(requesters) { (id, _), requester -> id.takeIf { requester.value?.let(may::get) == true } }.filterNotNull().toSet()
}

/** What a person's leave page reads: [PersonLeaveData], or a stand-in in its tests. */
interface PersonLeaveReads {
    /** Somebody pressed Try again ([PlannedListener.retryAsks]), for what the page itself asks the rulebook. */
    val asked: Flow<Unit>?
    fun state(personId: String, monthOffset: Int): Flow<PersonLeaveState>
}

/**
 * A Team person's leave calendar (iOS `OperativeAnnualLeaveCalendarView`), read only: the person's records under every id
 * they go by (`leaveRecordsForAccount`, as iOS `holidayStore.myBookings(account:)`), and the month's `leaveDayKind`.
 * Only a person `annualLeaveTeamPeople` lists for the viewer is shown ([LeaveTeam.openable]). Kotlin decides nothing.
 *
 * The region's bank holidays ([bankHolidays], `bankHolidaysForRegion` for the organisation document's region) are the
 * non-working days of `leaveDaysInRange` and `leaveDayKind`, for the years of the month shown and of the person's
 * records. As iOS `OperativeAnnualLeaveCalendarView` (which counts with `OrganizationBankHolidays.dayKeys` as loaded and
 * redraws when `BankHolidayService` publishes), the page never waits for Nager.Date: it is counted again as each year
 * arrives, and says so when one could not be loaded (known issue #95).
 *
 * The balance hero (parity A63, iOS `AnnualLeaveBalanceHero` with "Awaiting approval"): `annualLeaveBalance` over the
 * same records with the region's bank holidays for the years `annualLeaveBankHolidayRange` names, the person's users
 * row as `parseUserDocument` read it with the organisation's leave defaults, the organisation's
 * `parseAnnualLeaveDefaults`, the employment type from their pay record (`annualLeaveEmploymentInput`) and their
 * adjustments (`parseAnnualLeaveAdjustmentDocument`) when `canViewAnnualLeaveAdjustments` lets the viewer read them;
 * the notes from `annualLeaveBalanceNotes` ([PersonBalanceAccess]). Built with My leave's own parts
 * ([LeavePayRecords], [LeaveBalanceInputs]), so the two balances never differ in what they pass. Nothing is read for a
 * person the viewer may not open.
 *
 * The adjustments card (iOS `AnnualLeaveAdjustmentsCard`, read only): this leave year's adjustments with who made each,
 * when `canViewAnnualLeaveAdjustments` allows ([LeaveBalanceInputs.adjustmentsCard]).
 *
 * The adjustment form (iOS `AnnualLeaveAdjustmentForm`): [PersonLeaveState.Ready.adjust], saved by [AnnualLeaveAdjuster].
 *
 * Booking and changing the person's leave from the day panel (iOS `bookPanel`, `changePanel`):
 * [PersonLeaveState.Ready.book], saved by [PersonLeaveBooker]. Not here: removing a day (iOS "Remove this annual leave
 * day": no `OFFLINE_ACTIONS` id or words, known issue #310, web P411), and iOS's Swift-only status split and "Upcoming"
 * filter (proposal P20).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PersonLeaveData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    listener: PlannedListener,
    private val session: Session,
    bankHolidays: BankHolidays,
    /** `platformConfig/app` with where each answer came from, for the `privatePay` switch (as My leave's). */
    platformConfig: Flow<PlatformConfigSnapshot>,
    private val scope: CoroutineScope,
    nowMs: () -> Long = System::currentTimeMillis,
    /** How long the balance waits for the switches, the pay record and the adjustments before it says so (as My leave). */
    waitMs: Long = 5_000,
    /**
     * Edit user's "Remaining this leave year" (iOS `remainingLeaveLine`, for whoever the page is open on): somebody the Team
     * list leaves out (the viewer, a pending or inactive person) is counted too, when `canViewAnnualLeaveAdjustments` lets
     * the viewer see their leave history. Without that the leave read may be short, so nothing is shown for them.
     */
    private val beyondTeam: Boolean = false,
) : PersonLeaveReads {
    private val reads = LeavePayRecords(engine, listener, session.organizationId, platformConfig, scope, waitMs)

    private val midnight: Flow<Long> = organizationMidnights(engine, session.timeZone, nowMs)
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private val organizationDocument: Flow<JsonObject?> = listener.listenOrganization(session.organizationId)
        .map { rows -> rows.documents.firstOrNull()?.data }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /** What the viewer may read for a person's balance, or why not yet. */
    private sealed interface Access {
        data object Waiting : Access
        data object RulesUnavailable : Access
        /** The viewer may not open this person: nothing of theirs is read. */
        data object NotOpenable : Access
        data class Open(val access: PersonBalanceAccess) : Access
    }

    /**
     * The balance's own reads for a person, kept across month taps (the listeners and their waits are not restarted). When the
     * page was away for some seconds they start again, and what they last answered stands until then ([answerStands], for the same ids: [answerStandsFor], #1241).
     */
    private class BalanceReads(val access: Flow<Access>, val pay: Flow<LeavePayRecord>, val adjustments: Flow<LeaveAdjustments>)

    private val balanceReads = ConcurrentHashMap<String, BalanceReads>()

    private fun balanceReads(personId: String): BalanceReads = balanceReads.getOrPut(personId) {
        val sharing = SharingStarted.WhileSubscribed(5_000)
        val access: Flow<Access> = combine(org.viewer, org.users, org.operatives) { viewer, users, operatives -> Triple(viewer, users, operatives) }
            .mapLatest { (viewer, users, operatives) -> accessOf(personId, viewer, users, operatives) }
            .startedAgain(org.asked) { it == Access.RulesUnavailable }
            .distinctUntilChanged()
            .answerStands(Access.Waiting) { it != Access.RulesUnavailable }
            .shareIn(scope, sharing, 1)
        val opened = access.map { (it as? Access.Open)?.access }
        val pay = reads.payRecordFor(opened).shareIn(scope, sharing, 1)
        val adjustments = reads.adjustmentsFor(opened).shareIn(scope, sharing, 1)
        BalanceReads(access, pay, adjustments)
    }

    /** Whose leave it is; [person] null: not the viewer's to open. */
    private class Found(val person: JsonObject?)

    /** Null when the engine had no answer. */
    private suspend fun find(personId: String, team: LeaveTeam, users: List<JsonObject>): Found? {
        team.openable.firstOrNull { it.text("id") == personId }?.let { return Found(it) }
        val account = users.takeIf { beyondTeam }?.firstOrNull { it.text("id") == personId } ?: return Found(null)
        val allowed = engine.canViewAnnualLeaveAdjustments(team.viewer, account, users) ?: return null
        return Found(account.takeIf { allowed })
    }

    private suspend fun accessOf(personId: String, viewer: ViewerState, users: Live?, operatives: Live?): Access {
        if (viewer is ViewerState.RulesUnavailable || users is Live.RulesUnavailable || operatives is Live.RulesUnavailable) return Access.RulesUnavailable
        if (viewer !is ViewerState.Ready || users !is Live.Rows || operatives !is Live.Rows) return Access.Waiting
        val team = LeaveTeam.of(engine, session, viewer.viewer, users.items, operatives.items) ?: return Access.RulesUnavailable
        val person = (find(personId, team, users.items) ?: return Access.RulesUnavailable).person ?: return Access.NotOpenable
        val account = users.items.firstOrNull { it.text("id") == personId }
        return PersonBalanceAccess.of(
            engine, team.viewer, session.user, session.organizationId, homeOrganizationOf(session.userDocument), person, account, users.items,
        )?.let(Access::Open) ?: Access.RulesUnavailable
    }

    override val asked: Flow<Unit>? get() = org.asked

    /** The calendar years whose bank holidays the page has asked for (the months shown and the person's records). */
    private val holidayYears = MutableStateFlow<Set<Int>>(emptySet())

    /** The region's bank holidays, loaded on their own (as Annual leave's): the page never waits for Nager.Date. */
    private val holidays: StateFlow<BankHolidayYears> = bankHolidays
        .watch(organizationDocument, holidayYears, asked = org.asked)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), BankHolidayYears())

    override fun state(personId: String, monthOffset: Int): Flow<PersonLeaveState> {
        val balance = balanceReads(personId)
        val sources: List<Flow<Any?>> = listOf(
            org.viewer, org.users, org.operatives, org.leave, holidays, midnight,
            // The organisation document for its leave defaults: until it answers only the balance waits.
            organizationDocument.map<JsonObject?, OrganizationRead?> { OrganizationRead(it) }.onStart { emit(null) },
            balance.access, balance.pay, balance.adjustments,
        )
        return combine(sources) { it.toList() }
            .mapLatest { values -> build(personId, monthOffset, values) }
            .startedAgain(org.asked) { it == PersonLeaveState.RulesUnavailable }
            .distinctUntilChanged()
    }

    /** The organisation document as read ([data] null when there is none: the rulebook's defaults, as iOS `?? .default`). */
    private data class OrganizationRead(val data: JsonObject?)

    private suspend fun build(personId: String, monthOffset: Int, values: List<Any?>): PersonLeaveState {
        val viewer = values[0] as ViewerState
        val lists = values.subList(1, 4).map { it as Live? }
        val holidays = values[4] as BankHolidayYears
        val now = values[5] as Long
        val orgRead = values[6] as OrganizationRead?
        val access = values[7] as Access
        val pay = values[8] as LeavePayRecord
        val adjustments = values[9] as LeaveAdjustments
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable } || holidays.rulesUnavailable) return PersonLeaveState.RulesUnavailable
        if (access is Access.RulesUnavailable || pay is LeavePayRecord.RulesUnavailable || adjustments is LeaveAdjustments.RulesUnavailable) return PersonLeaveState.RulesUnavailable
        if (viewer !is ViewerState.Ready || lists.any { it == null }) return PersonLeaveState.Loading
        val (users, operatives, leave) = lists.map { it as Live.Rows }
        val zone = session.timeZone
        val unavailable = PersonLeaveState.RulesUnavailable

        val team = LeaveTeam.of(engine, session, viewer.viewer, users.items, operatives.items) ?: return unavailable
        val person = (find(personId, team, users.items) ?: return unavailable).person
            ?: return listOfNotNull(users.missingNotRead(), operatives.missingNotRead()).maxOrNull()?.let(PersonLeaveState::Unread) ?: PersonLeaveState.NotOnTeam
        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), zone) ?: return unavailable
        val records = engine.leaveRecordsForAccount(leave.items, team.accountOf(person), team.operativeRows) ?: return unavailable
        // The report link: `canViewAnnualLeaveAdjustments` for an account (null answer: rules unavailable).
        val account = users.items.firstOrNull { it.text("id") == personId }
        val canOpenReport = account != null && (engine.canViewAnnualLeaveAdjustments(team.viewer, account, users.items) ?: return unavailable)
        // The month's days: calendar counting on the organisation's day key, no zone involved.
        val month = runCatching { YearMonth.from(LocalDate.parse(today)).plusMonths(monthOffset.toLong()) }.getOrNull() ?: return unavailable

        // The bank holidays the page counts with: the month shown and each record's years ([leaveRecordYears]). Asked for
        // here and loaded on their own; until they arrive the days are counted with those already loaded, then again (iOS
        // redraws on `holidaysByDayKey`).
        val recordYears = leaveRecordYears(records) ?: return unavailable
        // The balance's inputs, as iOS `annualLeaveSummary` passes them: the person's users row as the reader gave it
        // with the organisation's leave defaults (`OrganizationData.users`, known issue #119), the organisation's
        // defaults (the document's top-level map, #103), the employment type from their pay record.
        val granted = (access as? Access.Open)?.access
        val employment = when (val e = LeaveBalanceInputs.employment(engine, pay, LeaveBalanceInputs.storedEmployment(account), leaveCompanies(session, account))) {
            LeaveBalanceInputs.Employment.NoAnswer -> return unavailable
            LeaveBalanceInputs.Employment.Waiting -> null
            is LeaveBalanceInputs.Employment.Known -> e.value
        }
        // Nor from the company's defaults while what it keeps of a visitor is not read.
        val balanceBase = if (granted == null || orgRead == null || employment == null || !LeaveBalanceInputs.settingsRead(account)) null else {
            val defaults = engine.parseAnnualLeaveDefaults(organizationAnnualLeaveDefaultsMap(orgRead.data)) ?: return unavailable
            LeaveBalanceInputs.base((LeaveBalanceInputs.withCarryOver(engine, account, defaults) ?: return unavailable).value, defaults, employment, today, zone)
        }
        // The balance's leave years' bank holidays (`annualLeaveBankHolidayRange`, the previous year too for carry-over).
        val rangeYears = balanceBase?.let { LeaveBalanceInputs.rangeYears(engine, it) ?: return unavailable }

        val neededYears = recordYears + month.year
        holidayYears.update { it + neededYears + rangeYears.orEmpty() }
        val nonWorking = holidays.dayKeys

        val rows = records.map { record ->
            val start = record.text("startDayKey") ?: return unavailable
            val end = record.text("endDayKey") ?: return unavailable
            LeaveRecordRow(record, engine.leaveDaysInRange(record, start, end, zone, nonWorking) ?: return unavailable)
        }
        val dayKeys = (1..month.lengthOfMonth()).map { month.atDay(it).toString() }
        val dayKinds = dayKeys.zip(engine.leaveDayKinds(dayKeys.map { records to it }, zone, nonWorking) ?: return unavailable).toMap()
        // Which cells are shaded as a weekend is the rulebook's answer; none, no page (as every other rule here).
        val weekend = engine.isWeekendDayKeys(dayKeys, zone) ?: return unavailable
        val dayColours = engine.leaveDayColours(dayKinds, nonWorking.toSet(), weekend) ?: return unavailable
        val personLists = engine.leavePersonPageLists(records, today, zone, nonWorking) ?: return unavailable
        val row = TeamLeave.rows(engine, listOf(person), users.items, operatives.items)?.single()?.row ?: return unavailable
        val recordWords = engine.leaveRecordWords(records, zone, nonWorking) ?: return unavailable

        // Never a figure before the pay record has answered or could not be read, nor without the balance years' bank
        // holidays or (when read) the adjustments.
        val balance = LeaveBalanceInputs.decide(engine, account, leave.wholeNotRead(), balanceBase, rangeYears?.let { holidays.status(it) }, adjustments) { adjustmentRows ->
            // The adjustments card (iOS `AnnualLeaveAdjustmentsCard(showAuthor: true)`, shown when
            // `canViewAnnualLeaveAdjustments` allows): the rows read under the person's id, kept by every id they go by
            // (`personIdSet`, iOS `rows(for: ownerIds)`), each with who made it.
            val card = LeaveBalanceInputs.AdjustmentsCard(granted!!.ownerIds.orEmpty(), authorRoster = users.items)
            LeaveBalanceInputs.shown(engine, balanceBase!!, records, nonWorking, adjustmentRows, granted.showsEmploymentType, card)
        } ?: return unavailable

        val adjust = adjustBasis(team.viewer, account, users.items, balance) ?: return unavailable
        val book = bookBasis(team.viewer, person, account, users.items, operatives.items, records, nonWorking) ?: return unavailable

        val read = listOf(users, operatives, leave)
        return PersonLeaveState.Ready(
            person = person,
            canOpenReport = canOpenReport,
            todayKey = today,
            monthKey = month.toString(),
            dayKinds = dayKinds,
            records = rows,
            bankHolidays = holidays.holidays.associate { it.dayKey to it.name },
            bankHolidayStatus = holidays.status(neededYears),
            fromCache = read.any { it.fromCache },
            failedSources = read.sumOf { it.failedSources },
            leaveUnread = leave.wholeNotRead(),
            weekendDayKeys = weekend,
            balance = balance,
            adjust = adjust.value,
            book = book,
            dayColours = dayColours,
            lists = personLists,
            recordWords = recordWords,
            row = row,
        )
    }

    /**
     * What booking for this person needs ([PersonLeaveBookBasis]): their account (`userId`, and the `operativeId` of
     * their catalogue row, `leaveOperativeRowIdForAccount`), or for a catalogue row with no account its id as
     * `operativeId` and `{ id, email }` as the person `canBookLeaveFor` is asked about (iOS `canBookForPerson`); which
     * records the viewer may remove (`canDecideLeave` on each record's `leaveDecisionRequester`, iOS `canDecide`).
     * Null when the engine had no answer.
     */
    private suspend fun bookBasis(
        viewer: JsonObject,
        person: JsonObject,
        account: JsonObject?,
        users: List<JsonObject>,
        operatives: List<JsonObject>,
        records: List<JsonObject>,
        nonWorking: List<String>,
    ): PersonLeaveBookBasis? {
        val id = person.text("id")?.trim()?.ifEmpty { null } ?: return null
        val subject = account ?: JsonObject(mapOf("id" to JsonPrimitive(id), "email" to (person["email"] ?: JsonNull)))
        val may = engine.canBookLeaveFor(viewer, subject, users) ?: return null
        val operativeId = if (account == null) id else (engine.leaveOperativeRowIdForAccount(account, operatives) ?: return null).value
        val removable = removableLeaveIds(engine, viewer, records, users) ?: return null
        return PersonLeaveBookBasis(
            organizationId = session.organizationId,
            uid = session.uid,
            timeZone = session.timeZone,
            viewer = viewer,
            person = subject,
            roster = users,
            userId = if (account != null) id else null,
            operativeId = operativeId,
            records = records,
            nonWorkingDayKeys = nonWorking,
            mayBook = may,
            actor = users.firstOrNull { it.text("id") == session.uid } ?: session.user,
            removable = removable,
            personName = leavePersonName(person),
        )
    }

    /**
     * The adjustment form's basis, or [Answered] null for no form: no account (a catalogue person), no balance figure
     * yet, no paid allowance, or `canAdjustAnnualLeave` says no. Null when the engine had no answer.
     */
    private suspend fun adjustBasis(viewer: JsonObject, account: JsonObject?, users: List<JsonObject>, balance: LeaveBalance): Answered<LeaveAdjustBasis>? {
        val none = Answered<LeaveAdjustBasis>(null)
        val shown = balance as? LeaveBalance.Shown ?: return none
        val input = shown.input ?: return none
        if (account == null) return none
        val hasAllowance = (shown.balance["hasAllowance"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
        if (!hasAllowance) return none
        if (!(engine.canAdjustAnnualLeave(viewer, account, users) ?: return null)) return none
        val subjectId = account.text("id") ?: return null
        val yearKey = shown.balance.text("yearKey") ?: return null
        // Who made it, by the same rule the adjustments card names them with (iOS `fullName`, else the email).
        val actorName = engine.annualLeaveAdjustmentAuthorName(JsonObject(mapOf("createdBy" to JsonPrimitive(session.uid))), users) ?: return null
        val note = engine.annualLeaveAdjustmentNote() ?: return null
        return Answered(LeaveAdjustBasis(session.organizationId, session.uid, subjectId, yearKey, viewer, actorName, note, input))
    }
}
