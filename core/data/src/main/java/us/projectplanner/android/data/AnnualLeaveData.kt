package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.data.offline.DocumentCreatePayload
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.OutboxOperation
import us.projectplanner.android.rulebook.MemberDetailsHere
import us.projectplanner.android.rulebook.MemberDetailsRead
import us.projectplanner.android.rulebook.LeavePhoneLists
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.LeaveAdjustmentsCard
import us.projectplanner.android.rulebook.LeaveDayColourInput
import us.projectplanner.android.rulebook.leaveCalendarDayColours
import us.projectplanner.android.rulebook.leavePhoneLists
import us.projectplanner.android.rulebook.leaveRowsForPerson
import us.projectplanner.android.rulebook.englishDayKeyTexts
import us.projectplanner.android.rulebook.ownLeaveSlotChangeAllowed
import us.projectplanner.android.rulebook.parseHolidays
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.text
import java.time.LocalDate
import java.time.YearMonth
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.annualLeaveTeamEmptyMessage
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.isWeekendDayKeys
import us.projectplanner.android.rulebook.leaveDaysInRange
import us.projectplanner.android.rulebook.canSelfBookAnnualLeave
import us.projectplanner.android.rulebook.leaveRecordsForAccounts
import us.projectplanner.android.rulebook.leaveDayKinds
import us.projectplanner.android.rulebook.leaveYearBounds
import us.projectplanner.android.rulebook.parseAnnualLeaveDefaults
import us.projectplanner.android.rulebook.LeaveRowStatusAnswer
import us.projectplanner.android.rulebook.TeamLeaveSoon
import us.projectplanner.android.rulebook.leaveAlsoOff
import us.projectplanner.android.rulebook.leaveDaysTexts
import us.projectplanner.android.rulebook.leaveYearLabel
import us.projectplanner.android.rulebook.AnnualLeaveTeamSort
import us.projectplanner.android.rulebook.TeamLeaveHero
import us.projectplanner.android.rulebook.annualLeaveTeamFilter
import us.projectplanner.android.rulebook.annualLeaveTeamTrades
import us.projectplanner.android.rulebook.teamLeaveHero
import us.projectplanner.android.rulebook.teamLeaveSoon
import us.projectplanner.android.rulebook.teamLeaveSoonDays

/**
 * One Team person off on a day (iOS `TeamLeaveEntry`): `leaveDayKind` over that person's records gave [kind]
 * (`approvedFull`, `pendingHalf`…); [timeSlot] is the deciding record's own (`recordId`).
 */
data class TeamDayEntry(val person: JsonObject, val kind: String, val timeSlot: String?) {
    /** The day is still a request: `leaveDayKind` answered `pendingFull` or `pendingHalf`. */
    val pending: Boolean get() = kind == "pendingFull" || kind == "pendingHalf"
}

/**
 * A leave record in the rulebook's words (1.144.0, P20), from its `leaveRowsForPerson` row: [spanText] ("Mon 8 Dec – Fri
 * 12 Dec"), [daysText] `leaveDaysText` of the row's days ("5 days"), [slotText] ("Full day", "AM", "PM"), [status] the
 * status word and its tone.
 */
data class LeaveRecordWords(
    val spanText: String,
    val daysText: String,
    val slotText: String,
    val status: LeaveRowStatusAnswer,
    /** The row's leave days, for "Remaining after" (`leaveRemainingAfterText`). */
    val days: Double,
)

/**
 * [LeaveRecordWords] by record id for every one of [records], finished leave too. `leaveRowsForPerson` words what is not
 * over before the day it is asked from (`upcoming` and `declined`), so it is asked from the earliest record's first day.
 * Null when the engine had no answer, or none for one of them.
 */
internal suspend fun RulebookEngine.leaveRecordWords(records: List<JsonObject>, timeZone: String, nonWorkingDayKeys: List<String>): Map<String, LeaveRecordWords>? {
    if (records.isEmpty()) return emptyMap()
    val firstDay = records.minOf { it.text("startDayKey") ?: return null }
    val lists = leaveRowsForPerson(records, firstDay, timeZone, nonWorkingDayKeys) ?: return null
    val rows = lists.upcoming + lists.declined
    val daysTexts = leaveDaysTexts(rows.map { it.days }) ?: return null
    val words = rows.zip(daysTexts) { row, days -> row.id to LeaveRecordWords(row.spanText, days, row.slotText, LeaveRowStatusAnswer(row.status, row.statusText, row.tone), row.days) }.toMap()
    return words.takeIf { records.all { it.text("id") in words } }
}

/** One of the person's leave records with its leave days (`leaveDaysInRange` over the record's own days). */
data class LeaveRecordRow(
    val record: JsonObject,
    val days: Double,
    /** A request made offline and still queued on this phone (iOS `isPendingSync`: "Pending sync"). */
    val pendingSync: Boolean = false,
)

/**
 * What a calendar day is coloured (`leaveCalendarDayColour`, 1.144.0 P20; one of
 * [us.projectplanner.android.rulebook.LeaveCalendarColour]): [plain], and [picked] once the person looking has picked it.
 * Both are asked for with the page, so a tap redraws at once and no screen decides a colour.
 */
data class LeaveDayColours(val plain: String, val picked: String)

/**
 * [LeaveDayColours] for each of a person's own calendar days: [dayKinds] (`leaveDayKind`'s answers), the region's
 * [bankHolidays] and the [weekend] days (`isWeekendDayKey`). Null when the engine had no answer.
 */
internal suspend fun RulebookEngine.leaveDayColours(dayKinds: Map<String, JsonObject>, bankHolidays: Set<String>, weekend: Set<String>): Map<String, LeaveDayColours>? {
    val days = dayKinds.map { (key, answer) ->
        LeaveDayColourInput(kind = answer.text("kind") ?: return null, bankHoliday = key in bankHolidays, weekend = key in weekend)
    }
    val answers = leaveCalendarDayColours(days + days.map { it.copy(selected = true) }) ?: return null
    return dayKinds.keys.withIndex().associate { (i, key) -> key to LeaveDayColours(plain = answers[i], picked = answers[days.size + i]) }
}

/** The person's own balance (iOS `AnnualLeaveBalanceHero`), or why it is not shown. Never a guessed figure. */
sealed interface LeaveBalance {
    /**
     * [balance] is `annualLeaveBalance`'s answer as given, [notes] `annualLeaveBalanceNotes`', [adjustmentLabel]
     * `annualLeaveAdjustmentLabel(adjustmentDays)` when this leave year has adjustments.
     */
    data class Shown(
        val balance: JsonObject,
        val notes: JsonObject,
        val adjustmentLabel: String?,
        /**
         * The adjustments card (iOS `AnnualLeaveAdjustmentsCard`) as `annualLeaveAdjustmentsCard` answers it (P50): the
         * person's adjustments of this leave year, oldest first. Null when there are none or the viewer may not see
         * them (no card).
         */
        val adjustments: LeaveAdjustmentsCard? = null,
        /**
         * The whole `annualLeaveBalance` input [balance] answered ([leaveBalanceInput]), so the adjustment form's
         * "Remaining becomes" is the same rule with one more adjustment ([AnnualLeaveAdjuster.preview]). Null in tests
         * that build a balance by hand (no form).
         */
        val input: JsonObject? = null,
        /**
         * The days of [balance] in words, by the answer's own names ("remaining" to "19.5"): `leaveAllowanceDaysText` of
         * each. iOS `formatAllowanceDays` writes the same, but for an allowance on a quarter day: 12.25 is "12.3" by the
         * rulebook and "12.2" there (known issue #1141). A page without the words of a figure it shows says the rules did
         * not load.
         */
        val dayWords: Map<String, String> = emptyMap(),
    ) : LeaveBalance

    /** Still waiting for the switches, the pay record, the adjustments or the bank holidays (at most a few seconds). */
    data object Loading : LeaveBalance

    /** The bank holidays did not load: the days taken can't be counted, so no balance (and a notice). */
    data object HolidaysMissing : LeaveBalance

    /** The adjustments read was refused or failed (iOS `AnnualLeaveAdjustmentsModel.readError`). */
    data object AdjustmentsFailed : LeaveBalance

    /** The leave itself was not read ([NotRead]): nothing taken would be a guess. The page says why. */
    data object LeaveNotRead : LeaveBalance

    /**
     * What this company keeps of somebody whose own company is another one, their leave settings in it, could not be read
     * (RULEBOOK §4.4, §11, 1.195.0): no figure. [message]: `MEMBER_DETAILS_NOT_LOADED_MESSAGE`.
     */
    data class DetailsNotRead(val message: String) : LeaveBalance
}

/** The Annual leave screen, read only. */
sealed interface AnnualLeaveState {
    data object Loading : AnnualLeaveState

    /** The engine had no answer: "Couldn't load the rules — try again". Never a guess. */
    data object RulesUnavailable : AnnualLeaveState

    data class Ready(
        /** The organisation's today (`dayKeyInOrganizationZone`). */
        val todayKey: String,
        /** `leaveYearBounds` for today, from the organisation's `parseAnnualLeaveDefaults` months. */
        val yearStartKey: String,
        val yearEndKey: String,
        /** `leaveRecordsForAccount`: the signed-in person's records, in the order the reader gave them. */
        val mine: List<LeaveRecordRow>,
        /** The month shown (`YYYY-MM`), counted from the organisation's today. */
        val monthKey: String,
        /** `leaveDayKind` for each day of [monthKey], in order. */
        val dayKinds: Map<String, JsonObject>,
        /** `annualLeaveTeamTabVisible`. */
        val teamVisible: Boolean,
        /** `annualLeaveTeamPeople`. */
        val teamPeople: List<JsonObject>,
        /** `leaveDecisionList`: requests waiting for this person's decision (shown, not decided: writes come later). */
        val waiting: List<JsonObject>,
        /** `annualLeaveTeamEmptyMessage`. */
        val teamEmptyMessage: String,
        /** The Team calendar's month (`YYYY-MM`) and, for each of its days, who on the Team list is off. */
        val teamMonthKey: String,
        val teamDays: Map<String, List<TeamDayEntry>>,
        /** `leaveCalendarDayColour` for each day of [teamDays]: one person or more, any of it a request, a bank holiday, a weekend. */
        val teamDayColours: Map<String, String>,
        /** Each day of [teamDays] in words, "Mon 8 Dec" (`englishDayKeyText`), for the day opened (iOS `singleDay`). */
        val teamDayTitles: Map<String, String>,
        /**
         * Who on the Team list is away today and in the next days (`teamLeaveSoon`, 1.144.0 P20; iOS
         * `teamAwayTodayCount`, `teamAwaySoonCount`): approved leave, half days and a waiting cancellation included.
         */
        val teamSoon: TeamLeaveSoon,
        /** The organisation's leave year in words, "Jan 2026 – Dec 2026" (`leaveYearLabel`; iOS `teamLeaveYearLabel`). */
        val yearLabel: String,
        /** The roster the screen names people from. */
        val users: List<JsonObject>,
        /** The person's own balance for the leave year containing today. */
        val balance: LeaveBalance,
        /** The region's bank holidays that have loaded (day key → name), for the calendars. */
        val bankHolidays: Map<String, String>,
        /** The bank holidays of the months shown: still loading, loaded, or missing (none shown, with a notice). */
        val bankHolidayStatus: HolidayStatus,
        val fromCache: Boolean,
        val failedSources: Int,
        /** The leave itself could not be read (what the phone holds is shown): the page says so, with Retry. */
        val leaveFailed: Boolean = false,
        /**
         * The leave was not read and the phone holds none ([NotRead]): "nothing upcoming", "nobody waiting", a calendar
         * without anybody away and a balance would each be a guess.
         */
        val leaveUnread: NotRead? = null,
        /** Some leave is held: read before, or the person's own still waiting to be sent (iOS `holidayStore.bookings` is not empty). */
        val leaveHeld: Boolean = true,
        /**
         * Each waiting request in the rulebook's words, by record id: its days, and how many (over its own range with the
         * region's bank holidays; iOS `AnnualLeaveDateFormat` on the "Waiting for you" card).
         */
        val waitingWords: Map<String, LeaveRecordWords>,
        /** "Also off: …" for each waiting request, by record id (`leaveAlsoOff`, 1.144.0 P20); "" when nobody is. */
        val alsoOff: Map<String, String>,
        /**
         * The days of both calendars' months the rulebook calls a weekend (`isWeekendDayKey`, organisation zone): cell
         * shading only (known issue #116).
         */
        val weekendDayKeys: Set<String> = emptySet(),
        /**
         * Book time off (S3): what the person's picks are judged and saved with ([LeaveRequestBasis]). Its records are
         * [mine]'s with the requests still queued on this phone.
         */
        val request: LeaveRequestBasis? = null,
        /**
         * The records of [dayKinds] whose day part their owner may not change (`ownLeaveSlotChangeAllowed` said no, 1.198.0
         * P956): a tap on such a half day answers as a day that is booked (RULEBOOK §9).
         */
        val fixedSlotRecordIds: Set<String> = emptySet(),
        /** The month's days in words for TalkBack (`englishDayKeyText` `dayMonthYear`, "14 December 2026"); empty without an answer. */
        val spokenDays: Map<String, String> = emptyMap(),
        /** The same for the Team calendar's month ([teamDays]). */
        val teamSpokenDays: Map<String, String> = emptyMap(),
        /**
         * My leave's lists (`leavePhoneLists` over [mine]'s records, 1.152.0 P20): "Upcoming leave" and "Your requests",
         * with every heading, row, order, word, note and button the rulebook's. Each row's "Pending sync" is [mine]'s, by
         * record id.
         */
        val lists: LeavePhoneLists,
        /** What each day of [monthKey] is coloured ([LeaveDayColours]). */
        val dayColours: Map<String, LeaveDayColours>,
        /** What the Team page's own figures and list are worked out from ([AnnualLeaveData.teamFigures]). Null in tests with no Team. */
        val team: TeamLeaveBasis? = null,
    ) : AnnualLeaveState
}

/**
 * The ids of [records] behind the partly taken days of [dayKinds] (`leaveDayKind`: a record, not locked) whose day part the
 * person themself may not change (`ownLeaveSlotChangeAllowed`). Null without an answer.
 */
internal suspend fun RulebookEngine.fixedSlotRecordIds(records: List<JsonObject>, dayKinds: Collection<JsonObject>, selfBooks: Boolean, viewer: JsonObject): Set<String>? {
    val shown = dayKinds.filter { (it["isLocked"] as? JsonPrimitive)?.booleanOrNull != true }.mapNotNull { it.text("recordId") }.toSet()
    val fixed = mutableSetOf<String>()
    for (record in records) {
        val id = record.text("id")?.takeIf { it in shown } ?: continue
        if (!(ownLeaveSlotChangeAllowed(record, selfBooks, viewer) ?: return null)) fixed += id
    }
    return fixed
}

/** What the Team page shows besides the calendar, and what its figures are worked out from. Built with the page itself. */
data class TeamLeaveBasis(
    /** The viewer as the Team rules take it. */
    val viewer: JsonObject,
    /** The people on the list with their row's words, in `annualLeaveTeamPeople`'s order. */
    val people: List<TeamListPerson>,
    val users: List<JsonObject>,
    /** `parseAnnualLeaveDefaults` of the organisation. */
    val defaults: JsonObject,
    val todayKey: String,
    /** Each listed person's leave records (`leaveRecordsForAccount`), by person id. */
    val records: Map<String, List<JsonObject>>,
    /** The requests waiting for the viewer, in the rulebook's words, by record id. */
    val waiting: Map<String, LeaveRecordWords>,
    /** `teamLeaveHero` with nobody's days counted yet: every figure but "Days booked" is right. */
    val hero: TeamLeaveHero,
    /** What [hero] was asked with besides the days, so it can be asked again with them. */
    val heroCounts: TeamHeroCounts,
    /** False: the leave was not read ([NotRead]), so nobody's balance is worked out. */
    val leaveRead: Boolean = true,
) {
    /** The listed person a waiting request belongs to: the one whose records (`leaveRecordsForAccount`) hold it. */
    fun personOf(recordId: String): TeamListPerson? =
        people.firstOrNull { person -> records[person.id].orEmpty().any { it.text("id") == recordId } }
}

/** `teamLeaveHero`'s counts. */
data class TeamHeroCounts(val awayToday: Int, val soon: Int, val waiting: Int, val people: Int, val yearLabel: String)

/** The Team page's figures that need everybody's pay record and adjustments, so they arrive after the page. */
sealed interface TeamFigures {
    data object Loading : TeamFigures

    /** The engine had no answer: "Couldn't load the rules — try again", never a guessed figure. */
    data object RulesUnavailable : TeamFigures

    data class Ready(
        /** `teamLeaveHero` with the days taken. */
        val hero: TeamLeaveHero,
        /**
         * "Days booked" is known: everybody's balance is in. While somebody's is loading or could not be had the total
         * would be too low, so it is not shown (the iPhone adds up what has loaded: known issue #661).
         */
        val daysBookedKnown: Boolean,
        /** Balances by person id. Somebody with none is not in it. */
        val balances: Map<String, TeamPersonBalance>,
        /** Some balance could not be had: a line under the list says so. */
        val missing: Boolean,
        /**
         * "Remaining after: 12 of 25" (`leaveRemainingAfterText`) by request id, of the leave year the request's first day is
         * in; a request with none is not in it.
         */
        val remainingAfter: Map<String, String>,
    ) : TeamFigures
}

/** What the person typed and chose above "Your team" (iOS `teamSearch`, `teamTradeFilter`, `teamSort`). */
data class TeamListQuery(
    val search: String = "",
    /** Null: all trades. */
    val trade: String? = null,
    /** One of [AnnualLeaveTeamSort]. */
    val sort: String = AnnualLeaveTeamSort.FIRST_NAME,
)

/** The Team list for a [TeamListQuery]: the ids to show, in order (`annualLeaveTeamFilter`), and the trades offered (`annualLeaveTeamTrades`). */
data class TeamListing(val ids: List<String>, val trades: List<String>)

/** `englishDayKeyText`'s style for a calendar day read aloud: "14 December 2026". */
private const val SPOKEN_DAY_STYLE = "dayMonthYear"

/** `englishDayKeyText`'s style for the Team calendar's opened day: "Mon 8 Dec" (iOS `AnnualLeaveDateFormat.singleDay`). */
private const val TEAM_DAY_STYLE = "shortWeekdayDayShortMonth"

/** What the Annual leave screen's model reads: [AnnualLeaveData], or a stand-in in its tests. */
interface AnnualLeaveReads {
    /** Somebody pressed Try again ([PlannedListener.retryAsks]), for what the screen itself asks the rulebook. */
    val asked: Flow<Unit>?
    fun state(monthOffset: Int, teamMonthOffset: Int = 0): Flow<AnnualLeaveState>
    suspend fun teamListing(people: List<TeamListPerson>, query: TeamListQuery): TeamListing?
    fun teamFigures(basis: Flow<TeamLeaveBasis?>): Flow<TeamFigures>
    fun askBankHolidaysAgain()
}

/**
 * Annual leave (RULEBOOK §9), read only: the person's own leave, a month of the leave calendar, and the Team list.
 * iOS: `HolidayView` through `CanonicalBusinessEngine.leaveDayAnswer`, `leaveRecordsForAccount`, `annualLeaveTeamPeople`,
 * `annualLeaveTeamTabVisible`, `annualLeaveTeamEmptyMessage` and `leaveDecisionList`. Kotlin decides nothing.
 *
 * The balance (known issue #15) is `annualLeaveBalance` over the person's records, with the region's bank holidays
 * ([bankHolidays], `bankHolidaysForRegion`) as non-working days for the years `annualLeaveBankHolidayRange` names, the
 * employment type from the pay record (`annualLeaveEmploymentInput`, iOS `AnnualLeaveEmploymentModel`) and this
 * person's adjustments (`parseAnnualLeaveAdjustmentDocument`, iOS `AnnualLeaveAdjustmentsModel`).
 *
 * My leave's "Upcoming leave" and "Your requests" are `leavePhoneLists`' (1.152.0, P20), where iOS filters,
 * joins and orders the records in Swift.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AnnualLeaveData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val listener: PlannedListener,
    private val session: Session,
    bankHolidays: BankHolidays,
    /**
     * `platformConfig/app` with where each answer came from ([PlatformConfigRepository.configSnapshots]), for the
     * `privatePay` switch. A cache-only "no document" is not an answer; a copy (cached or the server's), the server's
     * "none" or a failed read is.
     */
    platformConfig: Flow<PlatformConfigSnapshot>,
    scope: CoroutineScope,
    nowMs: () -> Long = System::currentTimeMillis,
    /** How long the balance waits for the switches, the pay record and the adjustments before it says so. */
    private val waitMs: Long = 5_000,
    /**
     * The phone's queue ([us.projectplanner.android.data.offline.OutboxStore.entries]): this person's leave requests made
     * offline show as "Pending sync" until they are sent (iOS `HolidayStore.queueCreate` keeps them on screen).
     */
    private val queue: Flow<List<OutboxEntry>> = flowOf(emptyList()),
) : AnnualLeaveReads {
    private val queueJson = Json { ignoreUnknownKeys = true }
    private val sharing = SharingStarted.WhileSubscribed(5_000)

    /** The switches, the pay record and the adjustments, read as a Team person's leave page reads them. */
    private val reads = LeavePayRecords(engine, listener, session.organizationId, platformConfig, scope, waitMs)

    /**
     * The person's pay record for the balance's employment type (iOS `AnnualLeaveEmploymentModel`): their id, then their
     * former ids ([LeavePayRecords.payRecord]).
     */
    private val payRecord: Flow<LeavePayRecord> = reads
        .payRecord(listOf(session.uid) + ((session.user["formerUserIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.ifEmpty { null } }.orEmpty()), elsewhere = session.otherCompany?.details != null)
        .answerStands(LeavePayRecord.Loading) { it != LeavePayRecord.RulesUnavailable }
        .shareIn(scope, sharing, 1)

    /**
     * The person's adjustments: `userId ==` their account id only, as iOS `HolidayView` (`adjustmentsModel.listen(userIds:
     * [holidayProfileUser.id, …])`), web `PersonalLeave` (`useAnnualLeaveAdjustments(orgId, user.id)`) and My Profile's
     * figures here. The read rule lets a person read only their own id's, so a query under a former or same-email id
     * would be refused and hide the balance. The card keeps them by every id the person goes by (`personIdSet`, below).
     */
    private val adjustments: Flow<LeaveAdjustments> = reads.adjustments(listOf(session.uid))
        .onStart { emit(LeaveAdjustments.Loading) }
        .answerStands(LeaveAdjustments.Loading) { it is LeaveAdjustments.Rows }
        .shareIn(scope, sharing, 1)

    /** What the open company keeps of the person when it is not their own, live; null: their details are on their account. */
    private val ownDetails: Flow<OwnDetailsRead?> = ownDetailsRead(engine, listener, session)

    private val organizationDocument: Flow<Live> = listener.listenOrganization(session.organizationId)
        .distinctUntilChanged()
        .mapLatest { rows -> Live.Rows(rows.documents.map { it.data }, rows.fromCache, rows.failedSources) }
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /** The calendar years whose bank holidays the screen has asked for (the balance's range and the months shown). */
    private val holidayYears = MutableStateFlow<Set<Int>>(emptySet())

    /** Bumped by [askBankHolidaysAgain]. */
    private val holidayAsks = MutableStateFlow(0)

    /**
     * Pull to refresh (iOS `HolidayView` `.refreshable`: `reloadBankHolidays(forceRefresh: true)`): the bank holiday
     * years that could not be had are asked for again. Loaded years and the live leave listeners are kept.
     */
    override fun askBankHolidaysAgain() {
        holidayAsks.update { it + 1 }
    }

    /** The region's bank holidays, loaded on their own: the screen never waits for Nager.Date. */
    private val holidays: StateFlow<BankHolidayYears> = bankHolidays
        .watch(organizationDocument.map { (it as? Live.Rows)?.items?.firstOrNull() }, holidayYears, holidayAsks, asked = org.asked)
        .stateIn(scope, sharing, BankHolidayYears())

    /** The Team list's leave records per person, with the inputs they were worked out from. */
    @Volatile private var teamRecordsCache: Pair<Any, List<Pair<JsonObject, List<JsonObject>>>>? = null

    private val midnight: Flow<Long> = organizationMidnights(engine, session.timeZone, nowMs)
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    override val asked: Flow<Unit>? get() = org.asked

    /** The screen, with the month [monthOffset] months from the organisation's today answered by `leaveDayKind`. */
    override fun state(monthOffset: Int, teamMonthOffset: Int): Flow<AnnualLeaveState> {
        val sources: List<Flow<Any?>> = listOf(
            org.viewer, organizationDocument, org.users, org.operatives, org.leave, payRecord, adjustments, midnight, holidays,
            queue.map { entries -> entries.filter { it.operation == OutboxOperation.LEAVE_CREATE } }.distinctUntilChanged(),
            ownDetails,
        )
        return combine(sources) { it.toList() }
            .mapLatestAgain(org.asked, { it == AnnualLeaveState.RulesUnavailable || (it is AnnualLeaveState.Ready && it.request?.slotCheck.let { check -> check == null || check == SlotCheckBasis.RulesUnavailable }) }) { values -> build(monthOffset, teamMonthOffset, values) }
            .distinctUntilChanged()
    }

    /** The person's row, and what their balance is worked out from ([LeaveBalanceInputs.base]); null: their pay record or settings are not known. */
    private data class OwnFigures(val person: JsonObject, val balanceBase: Map<String, JsonElement>?)

    /** [OwnFigures] with [details], what a company that is not their own keeps of them. Null: no answer from the rulebook. */
    private suspend fun ownFigures(details: MemberDetailsHere?, pay: LeavePayRecord, defaultsData: JsonObject?, defaults: JsonObject, today: String): OwnFigures? {
        val zone = session.timeZone
        val document = if (details == null) session.userDocument else engine.withDetailsHere(session.organizationId, session.userDocument, details) ?: return null
        val person = withDetailsRead(engine.parseUserDocument(session.uid, document, defaultsData, zone) ?: return null, details?.read)
        // Null while the pay record is not known: the balance waits; the rest of the page shows. One that could not be read
        // is the rulebook's to answer (the whole year counts, known issue #30).
        val employment = when (val e = LeaveBalanceInputs.employment(engine, pay, LeaveBalanceInputs.storedEmployment(person), leaveCompanies(session, person))) {
            LeaveBalanceInputs.Employment.NoAnswer -> return null
            LeaveBalanceInputs.Employment.Waiting -> null
            is LeaveBalanceInputs.Employment.Known -> e.value
        }
        val settings = (LeaveBalanceInputs.withCarryOver(engine, person, defaults) ?: return null).value
        // Never from the company's defaults because the person's own settings are not read yet.
        return OwnFigures(person, employment?.takeIf { LeaveBalanceInputs.settingsRead(person) }?.let { LeaveBalanceInputs.base(settings, defaults, it, today, zone) })
    }

    private suspend fun build(monthOffset: Int, teamMonthOffset: Int, values: List<Any?>): AnnualLeaveState {
        val viewer = values[0] as ViewerState
        val lists = values.subList(1, 5).map { it as Live? }
        val pay = values[5] as LeavePayRecord
        val adjustments = values[6] as LeaveAdjustments?
        val now = values[7] as Long
        val holidays = values[8] as BankHolidayYears
        @Suppress("UNCHECKED_CAST")
        val queuedEntries = values[9] as List<OutboxEntry>
        val details = values[10] as OwnDetailsRead?
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable }) return AnnualLeaveState.RulesUnavailable
        if (pay is LeavePayRecord.RulesUnavailable || adjustments is LeaveAdjustments.RulesUnavailable || holidays.rulesUnavailable) return AnnualLeaveState.RulesUnavailable
        // Only the screen's own lists are waited for; the balance waits for the rest by itself.
        if (viewer !is ViewerState.Ready || lists.any { it == null }) return AnnualLeaveState.Loading
        val (orgDoc, users, operatives, leave) = lists.map { it as Live.Rows }
        // A missing or refused organisation document gives the defaults, as iOS's `?? .default` (never a spinner).
        val orgData = orgDoc.items.firstOrNull()
        val zone = session.timeZone
        val unavailable = AnnualLeaveState.RulesUnavailable

        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), zone) ?: return unavailable
        // The top-level `annualLeaveDefaults` map, as iOS `organizationSettingsFromOrgDocument` (`data["annualLeaveDefaults"]`)
        // fills `currentOrganization?.settings.annualLeaveDefaults` (known issue #103).
        val defaultsData = organizationAnnualLeaveDefaultsMap(orgData)
        val defaults = engine.parseAnnualLeaveDefaults(defaultsData) ?: return unavailable
        val year = engine.leaveYearBounds(defaults["startMonth"] ?: JsonNull, defaults["endMonth"] ?: JsonNull, today) ?: return unavailable
        val yearStart = year.text("startDayKey") ?: return unavailable
        val yearEnd = year.text("endDayKey") ?: return unavailable
        val month = runCatching { YearMonth.from(LocalDate.parse(today)).plusMonths(monthOffset.toLong()) }.getOrNull() ?: return unavailable
        val teamMonth = runCatching { YearMonth.from(LocalDate.parse(today)).plusMonths(teamMonthOffset.toLong()) }.getOrNull() ?: return unavailable

        // The balance's inputs, as iOS `HolidayView.annualLeaveSummary` passes them: the person read with the
        // organisation's leave defaults, the employment type from the pay record, the organisation's defaults.
        // In a company that is not theirs with its own leave settings of them, live (RULEBOOK §4.4, 1.195.0).
        val (person, balanceBase) = ownFigures(details?.here, pay, defaultsData, defaults, today) ?: return unavailable

        // The region's bank holidays: the years the balance needs (`annualLeaveBankHolidayRange`), the months shown and the
        // days `teamLeaveSoon` looks ahead, then (below) the years of the leave the page counts. Asked for here and loaded
        // on their own (the page redraws as they arrive). Until then the days are counted without them and the balance
        // waits.
        val rangeYears = balanceBase?.let { LeaveBalanceInputs.rangeYears(engine, it) ?: return unavailable }
        val soonEnd = engine.addCalendarDayKeys(today, engine.teamLeaveSoonDays() ?: return unavailable) ?: return unavailable
        val soonYears = listOf(today, soonEnd).map { it.take(4).toIntOrNull() ?: return unavailable }
        val shownYears = setOf(month.year, teamMonth.year) + soonYears
        holidayYears.update { it + shownYears + rangeYears.orEmpty() }
        val nonWorking = holidays.dayKeys

        // The account as `OrganizationData` builds it for the booking download (iOS `myBookings(account:operatives:)`).
        val read = viewer.viewer
        val ids = (read.viewer["ids"] as? JsonArray) ?: JsonArray(emptyList())
        val team = LeaveTeam.of(engine, session, read, users.items, operatives.items) ?: return unavailable
        val operativeRows = team.operativeRows
        val storedMine = OwnLeave.records(engine, session, read, operatives.items, leave.items) ?: return unavailable
        // This person's requests made offline, read by the leave reader from the queued document (iOS shows the queued
        // booking). One that has reached Firestore by now is shown from there only.
        val queued = queuedRecords(queuedEntries)?.filter { q -> storedMine.none { it.text("id").equals(q.text("id"), ignoreCase = true) } } ?: return unavailable
        val queuedIds = queued.mapNotNull { it.text("id") }.toSet()
        val mineRecords = storedMine + queued
        val selfBooks = engine.canSelfBookAnnualLeave(person, users.items) ?: return unavailable
        val mine = mineRecords.map { record ->
            val start = record.text("startDayKey") ?: return unavailable
            val end = record.text("endDayKey") ?: return unavailable
            LeaveRecordRow(record, engine.leaveDaysInRange(record, start, end, zone, nonWorking) ?: return unavailable, record.text("id") in queuedIds)
        }
        // The month's days: calendar counting on the organisation's day key, no zone involved.
        val dayKeys = (1..month.lengthOfMonth()).map { month.atDay(it).toString() }
        val dayKinds = dayKeys.zip(engine.leaveDayKinds(dayKeys.map { mineRecords to it }, zone, nonWorking) ?: return unavailable).toMap()
        val fixedSlots = engine.fixedSlotRecordIds(mineRecords, dayKinds.values, selfBooks, team.viewer) ?: return unavailable
        // My leave's lists: the rulebook's rows, one per record, from the organisation's today, each with its manager's note
        // and what it offers its owner (whether their leave saves approved decides it).
        val myLists = engine.leavePhoneLists(mineRecords, today, zone, nonWorking, selfBooks) ?: return unavailable
        // Each day as TalkBack says it ("14 December 2026", iOS `date.formatted(date: .long)`); without an answer the
        // cells keep their plain label.
        val spokenDays = engine.englishDayKeyTexts(dayKeys, SPOKEN_DAY_STYLE)?.let { dayKeys.zip(it).toMap() }.orEmpty()

        val role = read.viewer["role"] ?: return unavailable
        val teamVisible = team.visible
        val teamPeople = team.people
        val waiting = engine.leaveWaitingFor(session.uid, role, leave.items, mineRecords, users.items) ?: return unavailable
        val empty = engine.annualLeaveTeamEmptyMessage(team.viewer) ?: return unavailable
        // Leave running into another year is counted with that year's bank holidays too, as on a person's page.
        val neededYears = shownYears + (leaveRecordYears(mineRecords + waiting) ?: return unavailable)
        holidayYears.update { it + neededYears }
        val waitingWords = engine.leaveRecordWords(waiting, zone, nonWorking) ?: return unavailable

        // The Team calendar, as iOS `teamLeave(on:)` / `teamAway(on:)`: each listed person's records under every id they
        // go by (`leaveRecordsForAccount`), then `leaveDayKind` for each day. Only people with records are asked.
        val teamDayKeys = (1..teamMonth.lengthOfMonth()).map { teamMonth.atDay(it).toString() }
        // Every id a person goes by: their former ids and same-email accounts (`rosterPeople`), as iOS `myBookings` passes.
        val people = team.openable
        val accounts = people.map(team::accountOf)
        // Kept until the leave, the people or the catalogue change (iOS caches `teamLeaveRecords` the same way), so a
        // month tap or the midnight tick doesn't ask again.
        val recordsKey = Triple(leave.items, accounts, operativeRows)
        val teamRecords: List<Pair<JsonObject, List<JsonObject>>> = teamRecordsCache?.takeIf { it.first == recordsKey }?.second ?: run {
            val perPerson = engine.leaveRecordsForAccounts(leave.items, accounts, operativeRows) ?: return unavailable
            people.zip(perPerson).filter { it.second.isNotEmpty() }.also { teamRecordsCache = recordsKey to it }
        }
        // `leaveDayKind` for each day of the month for each person with records, in trips of 250 (`leaveDayKinds`).
        val asks = teamDayKeys.flatMap { day -> teamRecords.map { (_, records) -> records to day } }
        val answers = engine.leaveDayKinds(asks, zone, nonWorking) ?: return unavailable
        val teamDays = teamDayKeys.withIndex().associate { (d, day) ->
            day to teamRecords.indices.mapNotNull { p ->
                val (person, records) = teamRecords[p]
                val answer = answers[d * teamRecords.size + p]
                val kind = answer.text("kind") ?: return unavailable
                if (kind == "none") null else TeamDayEntry(person, kind, records.firstOrNull { it.text("id") == answer.text("recordId") }?.text("timeSlot"))
            }
        }
        // Which cells of both months are shaded as a weekend is the rulebook's answer, in one trip; none, no page.
        val weekend = engine.isWeekendDayKeys((dayKeys + teamDayKeys).distinct(), zone) ?: return unavailable
        val bankHolidayDays = nonWorking.toSet()
        val dayColours = engine.leaveDayColours(dayKinds, bankHolidayDays, weekend) ?: return unavailable
        val teamDayColours = teamDayKeys.zip(
            engine.leaveCalendarDayColours(teamDayKeys.map { day ->
                val off = teamDays.getValue(day)
                LeaveDayColourInput(teamCount = off.size, teamPending = off.any { it.pending }, bankHoliday = day in bankHolidayDays, weekend = day in weekend)
            }) ?: return unavailable,
        ).toMap()
        val teamDayTitles = teamDayKeys.zip(engine.englishDayKeyTexts(teamDayKeys, TEAM_DAY_STYLE) ?: return unavailable).toMap()
        val teamSpokenDays = engine.englishDayKeyTexts(teamDayKeys, SPOKEN_DAY_STYLE)?.let { teamDayKeys.zip(it).toMap() }.orEmpty()
        val clashes = teamClashes(team, people, users.items, leave.items, waiting, today, nonWorking) ?: return unavailable
        val yearLabel = engine.leaveYearLabel(yearStart, yearEnd) ?: return unavailable
        val counts = TeamHeroCounts(clashes.soon.awayTodayCount, clashes.soon.soonCount, waiting.size, people.size, yearLabel)
        // One of the reads of their leave still silent: neither "no leave" nor a balance yet, whatever the others brought.
        val leaveUnread = leave.wholeNotRead()
        val teamBasis = TeamLeaveBasis(
            viewer = team.viewer,
            people = teamRows(people, users.items, operatives.items) ?: return unavailable,
            users = users.items,
            defaults = defaults,
            todayKey = today,
            records = teamRecords.associate { (person, records) -> person.text("id").orEmpty() to records },
            waiting = waitingWords,
            hero = engine.teamLeaveHero(counts, emptyList()) ?: return unavailable,
            heroCounts = counts,
            leaveRead = leaveUnread == null,
        )

        // The balance (known issue #15): never shown before the pay record has answered or could not be read, nor without the
        // bank holidays of its own leave years (a month browsed elsewhere does not count) or the adjustments (iOS r306 #9).
        val rangeStatus = rangeYears?.let { holidays.status(it) }
        val balance = LeaveBalanceInputs.decide(engine, person, leaveUnread, balanceBase, rangeStatus, adjustments) { adjustmentRows ->
            // The person's own balance: they may see their own employment type (iOS `showsEmploymentType` true). Their
            // adjustments card lists the ones read under their id, kept by every id they go by (`personIdSet`, iOS
            // `rows(for: ownerIds)`), without who made them (iOS `HolidayView` `AnnualLeaveAdjustmentsCard(showAuthor: false)`).
            val card = LeaveBalanceInputs.AdjustmentsCard(ids.mapNotNull { (it as? JsonPrimitive)?.content }, authorRoster = null)
            LeaveBalanceInputs.shown(engine, balanceBase!!, mineRecords, nonWorking, adjustmentRows, showsEmploymentType = true, card = card)
        } ?: return unavailable

        // A longer day on one of their half days is checked with their settings as the session read them where the page has none.
        val toCheck = if (details == null || details.toCheck == details.here) OwnFigures(person, balanceBase) else ownFigures(details.toCheck, pay, defaultsData, defaults, today)
        val slotCheck = if (toCheck == null) SlotCheckBasis.RulesUnavailable else slotCheckBasis(details, leaveUnread, pay, toCheck.balanceBase, adjustments, nonWorking)

        // Book time off: the person, the roster and their leave, with the balance's input once it is shown.
        val request = LeaveRequestBasis.of(
            engine = engine,
            session = session,
            todayKey = today,
            person = person,
            roster = users.items,
            operatives = operatives.items,
            records = mineRecords,
            nonWorkingDayKeys = nonWorking,
            balanceBase = balanceBase,
            adjustments = (adjustments as? LeaveAdjustments.Rows)?.takeIf { !it.failed }?.rows,
            leaveUnread = leaveUnread,
            slotCheck = slotCheck,
        ) // Null: only Book time off says the rules had no answer; the balance and the lists still show.

        val rows = listOf(orgDoc, users, operatives, leave)
        return AnnualLeaveState.Ready(
            todayKey = today,
            yearStartKey = yearStart,
            yearEndKey = yearEnd,
            mine = mine,
            monthKey = month.toString(),
            dayKinds = dayKinds,
            teamVisible = teamVisible,
            teamPeople = teamPeople,
            waiting = waiting,
            teamEmptyMessage = empty,
            teamMonthKey = teamMonth.toString(),
            teamDays = teamDays,
            teamDayColours = teamDayColours,
            teamDayTitles = teamDayTitles,
            teamSoon = clashes.soon,
            yearLabel = yearLabel,
            users = users.items + team.cataloguePeople,
            balance = balance,
            bankHolidays = holidays.holidays.associate { it.dayKey to it.name },
            bankHolidayStatus = holidays.status(neededYears),
            fromCache = rows.any { it.fromCache },
            failedSources = rows.sumOf { it.failedSources },
            leaveFailed = leave.failedSources > 0,
            leaveUnread = leaveUnread,
            leaveHeld = leave.items.isNotEmpty() || mineRecords.isNotEmpty(),
            waitingWords = waitingWords,
            alsoOff = clashes.alsoOff,
            weekendDayKeys = weekend,
            request = request,
            fixedSlotRecordIds = fixedSlots,
            spokenDays = spokenDays,
            teamSpokenDays = teamSpokenDays,
            lists = myLists,
            dayColours = dayColours,
            team = teamBasis,
        )
    }

    private suspend fun RulebookEngine.teamLeaveHero(counts: TeamHeroCounts, takenDays: List<Double?>): TeamLeaveHero? =
        teamLeaveHero(counts.awayToday, counts.soon, counts.waiting, counts.people, takenDays, counts.yearLabel)

    /** [TeamLeave.rows]' last answer with what it was asked with, so a month tap doesn't ask again. */
    @Volatile private var teamRowsCache: Pair<List<Any?>, List<TeamListPerson>>? = null

    private suspend fun teamRows(people: List<JsonObject>, users: List<JsonObject>, operatives: List<JsonObject>): List<TeamListPerson>? {
        val key = listOf(people, users, operatives)
        teamRowsCache?.takeIf { it.first == key }?.let { return it.second }
        return TeamLeave.rows(engine, people, users, operatives)?.also { teamRowsCache = key to it }
    }

    /** The Team list for what was typed and chosen. Null when the engine had no answer. */
    override suspend fun teamListing(people: List<TeamListPerson>, query: TeamListQuery): TeamListing? {
        val rows = people.map { it.row.asInput(it.id) }
        val listed = engine.annualLeaveTeamFilter(rows, query.search, query.trade, query.sort) ?: return null
        return TeamListing(listed.map { it.text("id") ?: return null }, engine.annualLeaveTeamTrades(rows) ?: return null)
    }

    /**
     * Team's "Days booked", each person's balance and "Remaining after" (iOS `teamDaysBooked`, `teamBalance(for:)`,
     * `remainingAfterNote`), for the page [basis] gives. Reads everybody's pay record and adjustments only while it is
     * collected (the Team page is open), in two listeners. The page itself never waits for it.
     */
    override fun teamFigures(basis: Flow<TeamLeaveBasis?>): Flow<TeamFigures> {
        // Whose figures: asked again only when the list or the roster changes, so the listeners are kept.
        val subjects: Flow<List<TeamBalanceSubject>?> = basis.filterNotNull()
            .map { b -> TeamAsk(b.viewer, b.people.map { it.id }, b.users) }
            .distinctUntilChanged()
            .mapLatest { ask -> TeamLeave.subjects(engine, ask.viewer, ask.ids.map { JsonObject(mapOf("id" to JsonPrimitive(it))) }, ask.users) }
            .distinctUntilChanged()
        val read: Flow<TeamReads> = subjects.flatMapLatest { people ->
            when {
                people == null -> flowOf(TeamReads.NoAnswer)
                people.isEmpty() -> flowOf(TeamReads.Of(people, emptyList(), emptyList()))
                else -> combine(reads.payRecords(people.map { it.payIds }, people.map { it.elsewhere }), reads.adjustmentsEach(people.map { it.adjustmentsId })) { pay, adjustments ->
                    TeamReads.Of(people, pay, adjustments)
                }
            }
        }
        return combine(basis.filterNotNull(), read, holidays) { b, r, h -> Triple(b, r, h) }
            .conflate()
            .map { (b, r, h) -> figures(b, r, h) }
            .onStart { emit(TeamFigures.Loading) }
            .distinctUntilChanged()
    }

    private data class TeamAsk(val viewer: JsonObject, val ids: List<String>, val users: List<JsonObject>)

    private sealed interface TeamReads {
        data object NoAnswer : TeamReads
        data class Of(val people: List<TeamBalanceSubject>, val pay: List<LeavePayRecord>, val adjustments: List<LeaveAdjustments>) : TeamReads
    }

    private suspend fun figures(basis: TeamLeaveBasis, read: TeamReads, holidays: BankHolidayYears): TeamFigures {
        val unavailable = TeamFigures.RulesUnavailable
        if (read !is TeamReads.Of) return unavailable
        val accounts = basis.users.associateBy { it.text("id") }
        // A roster that changed a moment ago: the reads for it are on their way.
        val rows = read.people.map { accounts[it.personId] ?: return TeamFigures.Loading }
        val bases = TeamLeave.bases(engine, rows, read.pay, basis.defaults, basis.todayKey, session.timeZone, rows.map { leaveCompanies(session, it) }) ?: return unavailable
        val years = TeamLeave.years(engine, bases) ?: return unavailable
        // A request's "Remaining after" is of the leave year its first day is in, with that year's bank holidays; the people's
        // own balances and "Days booked" stay today's (hand-off 1.201.0, point 8).
        val requests = teamRequests(basis, read.people) ?: return unavailable
        val requestBases = TeamLeave.requestBases(requests, bases)
        val requestYears = TeamLeave.years(engine, requestBases) ?: return unavailable
        holidayYears.update { it + (years + requestYears).filterNotNull().flatten() }
        fun statusOf(each: List<List<Int>?>) = each.map { own -> own?.let { holidays.status(it) } }
        val detailsFailed = rows.map { it.detailsHere == MemberDetailsRead.Failed }
        val balances = TeamLeave.balances(engine, read.people, read.adjustments, bases, statusOf(years), basis.records, holidays.dayKeys, basis.leaveRead, detailsFailed) ?: return unavailable
        val hero = engine.teamLeaveHero(basis.heroCounts, basis.people.map { balances.byPerson[it.id]?.taken }) ?: return unavailable
        val after = TeamLeave.remainingAfter(engine, requests, read.adjustments, requestBases, statusOf(requestYears), holidays.dayKeys, detailsFailed) ?: return unavailable
        return TeamFigures.Ready(hero, daysBookedKnown = balances.settled && !balances.missing, balances.byPerson, balances.missing, after)
    }

    /** The waiting requests of [subjects], with what their "Remaining after" needs; none while the leave is not read. Null when one has no first day. */
    private fun teamRequests(basis: TeamLeaveBasis, subjects: List<TeamBalanceSubject>): List<TeamRequest>? {
        if (!basis.leaveRead) return emptyList()
        return basis.waiting.mapNotNull { (recordId, words) ->
            val person = basis.personOf(recordId) ?: return@mapNotNull null
            val subject = subjects.indexOfFirst { it.personId == person.id }.takeIf { it >= 0 } ?: return@mapNotNull null
            val records = basis.records[person.id].orEmpty()
            TeamRequest(recordId, subject, records.first { it.text("id") == recordId }.text("startDayKey") ?: return null, words, records)
        }
    }

    /** `teamLeaveSoon` for the Team list, and "Also off: …" for each waiting request by record id (`leaveAlsoOff`). */
    private data class TeamClashes(val soon: TeamLeaveSoon, val alsoOff: Map<String, String>)

    /** [teamClashes]' last answer with what it was asked with, so a month tap doesn't ask again. */
    @Volatile private var teamClashesCache: Pair<List<Any?>, TeamClashes>? = null

    /**
     * Who on the Team list ([listed]) is away today and soon, and who else is off beside each of [waiting] (1.144.0,
     * P20). "Also off" is asked with everyone, not only the list: the roster's people (`rosterPeople`, which picks the
     * document that stands for someone with two accounts on one email) and the catalogue operatives with no account. The
     * rulebook decides who shares a line manager. Null when the engine had no answer.
     */
    private suspend fun teamClashes(
        team: LeaveTeam,
        listed: List<JsonObject>,
        users: List<JsonObject>,
        records: List<JsonObject>,
        waiting: List<JsonObject>,
        today: String,
        nonWorking: List<String>,
    ): TeamClashes? {
        val key = listOf(team, listed, users, records, waiting, today, nonWorking)
        teamClashesCache?.takeIf { it.first == key }?.let { return it.second }
        val soon = engine.teamLeaveSoon(records, team.withLeaveIds(engine, listed) ?: return null, today, session.timeZone, nonWorking, users) ?: return null
        val alsoOff = if (waiting.isEmpty()) emptyList() else {
            val everyone = team.withLeaveIds(engine, team.roster + team.cataloguePeople) ?: return null
            engine.leaveAlsoOff(waiting, records, everyone, users, session.timeZone, nonWorking) ?: return null
        }
        return TeamClashes(soon, waiting.zip(alsoOff) { record, off -> record.text("id").orEmpty() to off.text }.toMap())
            .also { teamClashesCache = key to it }
    }

    /**
     * This person's queued leave requests in this organisation, each read by `parseHolidayDocument` from the document
     * it will write (the queue keeps `holidayRequestCreateDocument`'s answer). Null when the engine had no answer.
     */
    private suspend fun queuedRecords(entries: List<OutboxEntry>): List<JsonObject>? {
        val mine = entries.filter {
            it.userId.trim() == session.uid.trim() && it.organizationId.trim().equals(session.organizationId.trim(), ignoreCase = true)
        }
        if (mine.isEmpty()) return emptyList()
        val documents = mine.mapNotNull { entry ->
            runCatching { queueJson.decodeFromJsonElement(DocumentCreatePayload.serializer(), entry.payload) }.getOrNull()
                ?.let { StoredDocument(it.documentId, it.set) }
        }
        return engine.parseHolidays(documents, session.timeZone)
    }
}

/**
 * [this], but if no value [known] accepts comes within [ms], [fallback] is sent; values that are not yet known are then
 * held back, and a known value still replaces the fallback when it comes.
 */
internal fun <T> Flow<T>.orAfter(ms: Long, fallback: T, known: (T) -> Boolean): Flow<T> = channelFlow {
    val lock = Mutex()
    var settled = false
    var timedOut = false
    val timer = launch {
        delay(ms)
        lock.withLock { if (!settled) { timedOut = true; send(fallback) } }
    }
    collect { value ->
        lock.withLock {
            if (known(value)) {
                settled = true
                timer.cancel()
                send(value)
            } else if (!timedOut && !settled) {
                send(value)
            }
        }
    }
}
