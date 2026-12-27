package us.projectplanner.android.ui.leave

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.R
import us.projectplanner.android.data.AnnualLeaveData
import us.projectplanner.android.data.AnnualLeaveReads
import us.projectplanner.android.data.AnnualLeaveState
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.LeaveBalance
import us.projectplanner.android.data.LeaveDayColours
import us.projectplanner.android.data.LeaveRecordWords
import us.projectplanner.android.data.LeaveRequestResult
import us.projectplanner.android.data.LeaveRequester
import us.projectplanner.android.data.LeaveSelectionPreview
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.TeamFigures
import us.projectplanner.android.data.TeamLeaveBasis
import us.projectplanner.android.data.TeamListQuery
import us.projectplanner.android.data.TeamListing
import us.projectplanner.android.data.TeamPersonBalance
import us.projectplanner.android.data.leavePersonName
import us.projectplanner.android.data.OwnLeaveChanger
import us.projectplanner.android.data.offline.BookingPendingSync
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.rulebook.offlinePendingSyncLabel
import us.projectplanner.android.rulebook.HolidayTimeSlot
import us.projectplanner.android.rulebook.LeavePhoneRow
import us.projectplanner.android.rulebook.LeavePick
import us.projectplanner.android.rulebook.LeaveRowStatus
import us.projectplanner.android.rulebook.OwnLeaveRowAction
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.TeamLeaveTile
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackDecision
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.schedule.askUntilAnswered
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.data.Session
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.ui.nav.SaysWhatFailed

/** The two pages (iOS `AnnualLeavePage`). */
enum class LeavePage { Mine, Team }

/** One calendar cell: a day of the month and its `leaveDayKind` answer (`approvedFull`, `pendingHalf`, `none`…). */
data class LeaveDayCell(
    val dayKey: String,
    val day: Int,
    val kind: String,
    val isToday: Boolean,
    val isWeekend: Boolean,
    /** The bank holiday's name on this day (`bankHolidaysForRegion`), or null. */
    val bankHoliday: String? = null,
    /** `leaveDayKind`'s `isLocked` (a full day of leave), or a half day whose part its owner may not change: nothing more can be booked or changed on it. */
    val isLocked: Boolean = false,
    /** Picked for Book time off (iOS: filled blue, white number). */
    val isSelected: Boolean = false,
    /** The day in words for TalkBack ("14 December 2026", `englishDayKeyText`), or null without an answer. */
    val spokenDate: String? = null,
    /** The picked slot (`FULL DAY`, `AM`, `PM`) when [isSelected] for Book time off; null on a person's page, whose open day has none. */
    val selectedSlot: String? = null,
    /** `leaveDayKind`'s `recordId`: the person's record on this day (a half day opens its slot editor), or null. */
    val recordId: String? = null,
    /** What the day is coloured, plain and once picked (`leaveCalendarDayColour`, 1.144.0 P20). */
    val colours: LeaveDayColours,
) {
    /** The day's colour key as drawn now ([us.projectplanner.android.rulebook.LeaveCalendarColour]). */
    val colour: String get() = if (isSelected) colours.picked else colours.plain
}

/** One picked day under the calendar (iOS `FlowDayChips`): "Mon 14 Dec" and its slot (`FULL DAY`, `AM`, `PM`). */
data class LeavePickChip(val dayKey: String, val label: String, val slot: String)

/** The summary under the chips (iOS `HolidayView.submitButton`), every figure and sentence the rulebook's. */
sealed interface BookPreviewUi {
    /** Nothing picked. */
    data object None : BookPreviewUi

    /** The engine had no answer: "Couldn't load the rules — try again". */
    data object Unavailable : BookPreviewUi

    /**
     * [total] `leaveAllowanceDaysText` of the days picked, [oneDay] for "day" / "days"; [remainingAfter] `leavePicksAfter`'s
     * figure, by the leave year the days are in, null without an allowance; [warning] `leaveRequestCheck`'s allowance
     * warning (P56). Its refusal is not shown here: as iOS, only the "Error" alert after Submit says a day is already taken.
     */
    data class Shown(
        val total: String,
        val oneDay: Boolean,
        val remainingAfter: String?,
        val over: Boolean,
        val warning: String?,
    ) : BookPreviewUi
}

/**
 * Book time off on My leave (iOS `HolidayView` :637–651 and `submitButton`). [selfBooks] (`canSelfBookAnnualLeave`)
 * picks the intro, the button's icon and the toast; [submitLabel] is `leaveSubmitLabel`; [noLineManagerNotice] from
 * `lineManagerRequiredError`.
 */
data class BookTimeOffUi(
    val selfBooks: Boolean,
    val submitLabel: String,
    val noLineManagerNotice: Boolean,
    val chips: List<LeavePickChip>,
    val preview: BookPreviewUi,
    val saving: Boolean,
    /**
     * The person's leave was not read, so no day can be checked against it: with a signal nothing is sent; without one the
     * request waits and is checked before it goes (RULEBOOK §9 "Checking a leave request").
     */
    val leaveUnread: NotRead? = null,
)

/** What a day tap says instead of picking it (iOS `bankHolidayAlertTitle` / `bankHolidayTooltip` sheet). */
sealed interface DayTooltip {
    data object Weekend : DayTooltip
    data class BankHoliday(val name: String) : DayTooltip
    data object AlreadyBooked : DayTooltip
}

/** What a save said, shown once (iOS `successMessage` toast, or the "Error" alert). */
sealed interface BookMessage {
    /** "Annual leave booked for 0.5 days." or "Annual leave request submitted for 2 days." ([days]: [LeaveRequester.daysText]; null: said without them). */
    data class Done(val selfBooked: Boolean, val days: String?) : BookMessage

    /** The "Error" alert: [text] the rulebook's or the server's words; null for [words], by default "Couldn't load the rules — try again". */
    data class Error(val text: String?, @param:StringRes val words: Int = R.string.engine_failed) : BookMessage

    /** Once the page has closed only why it was not saved is still told: the toast goes with its page (iOS `successMessage`). */
    fun forNextVisit(): BookMessage? = this as? Error
}

/**
 * One of your own leave records on My leave (iOS `HolidayRowView`), every word `leavePhoneLists`' (1.152.0, P20): Kotlin
 * adds only "Pending sync". A person's page fills it from its own lists.
 */
data class LeaveListRow(
    val id: String,
    /** "Mon 8 Dec – Fri 12 Dec · 5 days", or "Mon 8 Dec". */
    val title: String,
    /** "Full day", "AM" or "PM". */
    val slot: String,
    /** One of [us.projectplanner.android.rulebook.LeaveRowStatus]. */
    val status: String,
    /** "Approved", "Pending approval", "Cancellation requested", "Rejected". */
    val statusText: String,
    /** One of [us.projectplanner.android.rulebook.LeaveRowTone]. */
    val tone: String,
    /**
     * "Request cancellation" is offered under this row (iOS `HolidayRowView`'s action): the rulebook's
     * `leavePhoneLists` answered `requestCancellation` (`ownLeaveRowAction`, 1.131.0, P272).
     * Kotlin never decides who may ask to cancel. Only under "Upcoming leave", as on the iPhone.
     */
    val canRequestCancellation: Boolean = false,
    /**
     * "Remove" is offered under this row: `ownLeaveRowAction` answered `remove` (1.133.0, P300: a self-booker's leave
     * that is not rejected and has not ended before the organisation's today). Not on a request still queued on this
     * phone's outbox: a delete of the stored document could not take it back (known issue #382). Only under "Upcoming
     * leave", as on the iPhone.
     */
    val canRemove: Boolean = false,
    /**
     * The manager's decision note in the rulebook's words, `leaveDecisionNoteText(parseHolidayDecisionNote(…))`
     * ("Manager note: …", 1.133.0 P159), shown as given (iOS `HolidayRowView`) whatever the status. Null when there is
     * none.
     */
    val note: String? = null,
    /** "Cancellation pending manager approval", on My leave only: said to the person who asked, never to who looks at their page. */
    val waiting: String? = null,
    /**
     * The rulebook's `OFFLINE_PENDING_SYNC_LABEL` when the record is queued on this phone or Firestore still holds its
     * write after the wait (iOS `PendingSyncIndicator(leave:)`); null otherwise.
     */
    val pendingSync: String? = null,
)

/** A leave list's heading, the sentence under it and what it says when empty, as the rulebook words them. */
data class LeaveListWords(val title: String = "", val note: String = "", val empty: String = "")

/** One request on "Waiting for you" (iOS `teamRequestCard`). Display only. */
data class LeaveRow(
    val id: String,
    val name: String?,
    /** Its days in the rulebook's words: "Mon 8 Dec – Fri 12 Dec · 5 days", or "Mon 8 Dec · AM · 0.5 days". */
    val dates: String,
    /** The rulebook's `leaveRowStatus` says a cancellation is waiting: the violet tag and stripe. */
    val cancellation: Boolean,
    /** "Also off: Bob Fox" (`leaveAlsoOff`, 1.144.0 P20); null when nobody is. */
    val alsoOff: String? = null,
    /** Their trade, as on their Team row (`annualLeaveTeamPersonRow`); null for somebody not on the list. */
    val trade: String? = null,
    /** "Remaining after: 12 of 25" (`leaveRemainingAfterText`); null without an allowance or until their balance is in. */
    val remainingAfter: String? = null,
)

/** One person off on a Team calendar day (iOS `TeamLeaveEntry`): name, "Full day" / "AM" / "PM", pending or approved. */
data class TeamOff(val name: String, val slot: String, val pending: Boolean)

/** The Team calendar day whose people are shown under it (iOS `teamSummaryDay`): tapped again it closes. */
internal class TeamDayPick {
    private val picked = MutableStateFlow<String?>(null)
    val day: StateFlow<String?> = picked

    fun tap(dayKey: String) = picked.update { if (it == dayKey) null else dayKey }

    fun close() {
        picked.value = null
    }
}

/** One Team calendar cell. */
data class TeamDayCell(
    val dayKey: String,
    val day: Int,
    /** "Mon 8 Dec", for the day opened. */
    val title: String,
    val off: List<TeamOff>,
    val isToday: Boolean,
    /** What the day is coloured (`leaveCalendarDayColour`, 1.144.0 P20): one of [us.projectplanner.android.rulebook.LeaveCalendarColour]. */
    val colour: String,
    /** The day in words for TalkBack ("14 December 2026", `englishDayKeyText`), or null without an answer ([title] then). */
    val spokenDate: String? = null,
    /** The bank holiday's name on this day, or null. */
    val bankHoliday: String? = null,
)

/**
 * The balance hero (iOS `AnnualLeaveBalanceHero`), every figure `annualLeaveBalance`'s, only formatted here.
 * [allowance] has this leave year's adjustments in it (`allowance`, P676; iOS `entitlementDays`); null without one.
 */
data class BalanceHero(
    val yearLabel: String,
    val hasAllowance: Boolean,
    /** Days left with an allowance (may be below zero), else days taken this leave year. */
    val headline: String,
    val over: Boolean,
    val taken: String,
    val pending: String,
    val allowance: String?,
    val carried: String?,
    val adjusted: String?,
    val notes: List<String>,
    /** How full the ring is drawn, 0 to 1 (iOS `ringFraction`): taken and waiting out of all three of the rulebook's figures. */
    val ring: Float = 0f,
)

/**
 * One row of the adjustments card (iOS `AnnualLeaveAdjustmentsCard`), display only, as `annualLeaveAdjustmentsCard`
 * answered it: [reason] ("No reason given" when none), [caption] (the organisation's day or "Saving…", and " · by
 * {name}" on a Team person's page).
 */
data class AdjustmentRowUi(
    val id: String,
    val reason: String,
    val amount: String,
    /** The rule's `negative`: the amount takes days off (red), else adds them (green), as iOS colours it. */
    val takesOff: Boolean,
    val caption: String,
)

/**
 * The adjustments card under the balance (iOS `AnnualLeaveAdjustmentsCard`): [title] and this leave year's rows, oldest
 * first; [notCountedNote] while the person has no paid allowance. Every word is `annualLeaveAdjustmentsCard`'s (P50).
 */
data class AdjustmentsCardUi(val title: String, val notCountedNote: String?, val rows: List<AdjustmentRowUi>)

/** The balance part of My leave. */
sealed interface BalanceUi {
    /** [adjustments] null: no card (none this leave year, or not the viewer's to see), as iOS draws nothing. */
    data class Shown(val hero: BalanceHero, val adjustments: AdjustmentsCardUi? = null) : BalanceUi
    data object HolidaysMissing : BalanceUi
    data object AdjustmentsFailed : BalanceUi

    /** The leave was not read: nothing here, the page's own card says why. */
    data object LeaveNotRead : BalanceUi

    /** The person's leave settings in this company, which is not their own, could not be read: the rulebook's [message], no figure. */
    data class DetailsNotRead(val message: String) : BalanceUi

    /** Waiting for the pay record, the adjustments or the bank holidays (the rest of the page is already shown). */
    data object Loading : BalanceUi

    /** The rulebook's answer lacked a figure: "Couldn't load the rules — try again", never a made-up number. */
    data object RulesUnavailable : BalanceUi
}

/** The balance at the end of a Team row (iOS `teamPersonRow`), every figure the rulebook's. */
data class TeamRowBalance(
    /** Days left with an allowance (may be below zero), else the days taken this leave year. */
    val figure: String,
    val hasAllowance: Boolean,
    /** What [figure] is out of ("of 25 left"), this leave year's adjustments in it; null without an allowance. */
    val allowance: String?,
    /** Below zero: red, as on iOS. */
    val over: Boolean,
)

/** A person on the Team list, in the rulebook's words (`annualLeaveTeamPersonRow`). [balance] null: none, or not in yet. */
data class TeamPersonRow(val id: String, val name: String, val trade: String, val balance: TeamRowBalance? = null)

/** "Your team": what was typed and chosen, the trades offered, and the people it leaves (iOS `teamPeopleSection`). */
data class TeamListUi(
    val query: TeamListQuery = TeamListQuery(),
    val trades: List<String> = emptyList(),
    /** Null while the rulebook is asked (a moment after a change the last list stays). */
    val people: List<TeamPersonRow>? = emptyList(),
    /** The rulebook had no answer: "Couldn't load the rules — try again" in place of the list. */
    val rulesUnavailable: Boolean = false,
    /** The team is empty, whatever is typed: the rulebook's own line instead of "No one on the team matches". */
    val teamIsEmpty: Boolean = false,
    /** Some balance could not be had: a line under the search says so. */
    val balancesMissing: Boolean = false,
    /** The figures' rules had no answer: the same line says that instead. */
    val balancesUnavailable: Boolean = false,
)

/** A tile at the foot of Team's figures. [value] null: not known yet. */
data class TeamTile(val key: String, val label: String, val value: String?)

/** The figures at the top of Team, every word `teamLeaveHero`'s. */
data class TeamHeroUi(val eyebrow: String, val awayToday: String, val awayTodayLabel: String, val ring: Float, val soonText: String, val tiles: List<TeamTile>)

sealed interface LeaveUi {
    /**
     * The page while a Retry or a pull is [asking] again: iOS `loadData()` clears `errorMessage` first, so the "could not be
     * synced" card goes; the refresh indicator shows the wait. With no leave held the page says "Loading…" instead of
     * looking empty (iOS `isLoading && bookings.isEmpty`).
     */
    fun whileAsking(asking: Boolean): LeaveUi =
        if (asking && this is Ready && leaveFailed) {
            if (leaveHeld) copy(leaveFailed = false, offline = false) else Loading
        } else this

    data object Loading : LeaveUi
    data object RulesUnavailable : LeaveUi
    data class Ready(
        val page: LeavePage,
        val teamVisible: Boolean,
        val waitingCount: Int,
        val monthTitle: String,
        /** Blank cells before the 1st (weeks start on Monday, as the iPhone's UK calendar). */
        val leadingBlanks: Int,
        val days: List<LeaveDayCell>,
        /** "Upcoming leave": `leavePhoneLists`' `upcoming`, in its order. */
        val upcoming: List<LeaveListRow>,
        /** "Your requests": `leavePhoneLists`' `requests` (what waits and what was declined), in its order. */
        val requests: List<LeaveListRow>,
        val waiting: List<LeaveRow>,
        val team: TeamListUi,
        val teamEmptyMessage: String,
        val teamMonthTitle: String,
        val teamLeadingBlanks: Int,
        val teamDays: List<TeamDayCell>,
        /** The figures at the top of Team; null draws none (no Team). */
        val teamHero: TeamHeroUi?,
        val offline: Boolean,
        /** The leave could not be read (iOS `holidayStore.errorMessage`): the card with Retry, in place of "Last updated". */
        val leaveFailed: Boolean = false,
        /** The leave was not read and the phone holds none ([NotRead]): no list, calendar or figure here says "none". */
        val leaveUnread: NotRead? = null,
        /** Some leave is held, so the page has something to show while it is asked for again. */
        val leaveHeld: Boolean = true,
        val balance: BalanceUi? = null,
        /** Some bank holidays did not load: a small notice under the calendar. */
        val holidaysMissing: Boolean = false,
        /** Book time off; null shows no booking section. */
        val book: BookTimeOffUi? = null,
        /** Book time off's rules had no answer: "Couldn't load the rules — try again" under the calendar. */
        val bookUnavailable: Boolean = false,
        /** The reader's records behind [waiting] (id → record), for the decisions they offer (`LeaveDecider.offers`). */
        val waitingRecords: Map<String, JsonObject> = emptyMap(),
        /** [upcoming]'s and [requests]' headings and sentences, the rulebook's (`LEAVE_PHONE_LIST_COPY`). */
        val upcomingWords: LeaveListWords = LeaveListWords(),
        val requestsWords: LeaveListWords = LeaveListWords(),
    ) : LeaveUi
}

/**
 * Annual leave, read only. Every answer is the rulebook's ([AnnualLeaveData]); this only formats day keys and picks
 * the page and month the person is looking at.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AnnualLeaveViewModel @Inject constructor(
    private val requester: LeaveRequester,
    private val outbox: OutboxStore,
    pendingWrites: PendingWrites,
    changer: OwnLeaveChanger,
) : ViewModel(), StartsAgain, SaysWhatFailed {
    private val data = MutableStateFlow<AnnualLeaveReads?>(null)
    private val monthOffset = MutableStateFlow(0)
    private val teamMonthOffset = MutableStateFlow(0)
    private val page = MutableStateFlow(LeavePage.Mine)

    /** The day tapped on the Team calendar: open until this visit of the tab ends ([startAgain]). */
    internal val teamDay = TeamDayPick()

    /** Book time off's picks, day key → slot (iOS `selectedDates` + `selectedDaySlots`); kept across months. */
    private val picks = MutableStateFlow<Map<String, String>>(emptyMap())
    private val saving = MutableStateFlow(false)
    private val messageState = MutableStateFlow<BookMessage?>(null)
    private val tooltipState = MutableStateFlow<DayTooltip?>(null)

    /** The last save's outcome, until [messageShown]. */
    val message: StateFlow<BookMessage?> = messageState.asStateFlow()

    /** The sheet a day tap opened instead of picking the day (or the half day editor's Save instead of saving), until [tooltipShown]. */
    val tooltip: StateFlow<DayTooltip?> = tooltipState.asStateFlow()

    /** Try again, for the answers this screen asks for itself. */
    private val asked: Flow<Unit> = data.flatMapLatest { it?.asked ?: emptyFlow() }

    private val state: StateFlow<AnnualLeaveState> = combine(data, monthOffset, teamMonthOffset) { d, offset, team -> Triple(d, offset, team) }
        .flatMapLatest<_, AnnualLeaveState> { (d, offset, team) -> d?.state(offset, team) ?: flowOf(AnnualLeaveState.Loading) }
        // The balance's own words, while the rest of the page stands: a figure its answer lacked.
        .startedAgain(asked) { it is AnnualLeaveState.Ready && balance(it.balance) == BalanceUi.RulesUnavailable }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AnnualLeaveState.Loading)

    /** Request cancellation and the half-day slot editor (web P57; [OwnLeaveChanges]). */
    val changes = OwnLeaveChanges(changer, viewModelScope, alreadyBooked = { tooltipState.value = DayTooltip.AlreadyBooked }) { state.value as? AnnualLeaveState.Ready }

    /** Said over the app when it comes once another tab is open ([SaysWhatFailed]): a request that was not sent, else a change of one's own leave. */
    override val failed: Flow<LateReason?>
        get() = combine(messageState, changes.failed) { said, change ->
            when (said) {
                is BookMessage.Error -> said.text?.let { LateReason.Words(it) } ?: LateReason.Own(said.words)
                is BookMessage.Done, null -> change
            }
        }

    override fun failedTold() {
        if (messageState.value is BookMessage.Error) messageShown() else changes.messageShown()
    }

    /** The picks' summary, asked again when the picks or the person's leave change. */
    private val preview: Flow<BookPreviewUi> = combine(state.map { (it as? AnnualLeaveState.Ready)?.request }.distinctUntilChanged(), picks) { basis, p -> basis to p }
        .mapLatest<_, BookPreviewUi> { (basis, p) ->
            when {
                p.isEmpty() -> BookPreviewUi.None
                basis == null -> BookPreviewUi.Unavailable
                else -> requester.preview(basis, p.map { (day, slot) -> LeavePick(day, slot) })?.let(::previewUi) ?: BookPreviewUi.Unavailable
            }
        }
        .startedAgain(asked) { it == BookPreviewUi.Unavailable }

    /** `OFFLINE_PENDING_SYNC_LABEL`, asked from the page's first opening until it answers ([askPendingLabel]); null until then (no badge). */
    private val pendingLabel = MutableStateFlow<String?>(null)
    private val organizationId = MutableStateFlow<String?>(null)

    /** The queue's and Firestore's unconfirmed writes (iOS `PendingSyncIndicator(leave:)`: outbox or `SDKPendingWrites`). */
    private val marking: Flow<PendingMarks> = combine(BookingPendingSync.snapshots(outbox, pendingWrites), pendingLabel, organizationId, ::PendingMarks)

    private val basis: Flow<TeamLeaveBasis?> = state.map { (it as? AnnualLeaveState.Ready)?.team }.distinctUntilChanged()

    /** What the person typed and chose above "Your team". */
    private val teamQuery = MutableStateFlow(TeamListQuery())

    /** The Team list for [teamQuery], asked of the rulebook again when the list or the query changes; null until it answers. */
    private val teamListing: Flow<TeamListing?> = combine(data, basis.map { it?.people }.distinctUntilChanged(), teamQuery, ::Triple)
        .mapLatest { (d, people, query) -> if (d == null || people == null) null else d.teamListing(people, query) ?: NO_LISTING }
        .startedAgain(asked) { it === NO_LISTING }

    /** Everybody's balance: read only while the Team page is open. */
    private val teamFigures: Flow<TeamFigures> = combine(data, page) { d, p -> d.takeIf { p == LeavePage.Team } }
        .distinctUntilChanged()
        .flatMapLatest<_, TeamFigures> { d -> d?.teamFigures(basis) ?: flowOf(TeamFigures.Loading) }
        .startedAgain(asked) { it == TeamFigures.RulesUnavailable }

    private val teamPart: Flow<TeamPart> = combine(teamQuery, teamListing.onStart { emit(null) }, teamFigures, ::TeamPart)

    val ui: StateFlow<LeaveUi> = combine(combine(state, marking, teamPart, ::Triple), page, picks, preview, saving) { (s, marks, team), p, chosen, summary, busy ->
        present(s, p, chosen, summary, busy, marks, team)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LeaveUi.Loading)

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        organizationId.value = session.organizationId
        askPendingLabel(shared.engine)
        val org = shared.organization(session)
        open(
            AnnualLeaveData(
                shared.engine, org, shared.listener, session, shared.bankHolidays, shared.platformConfigSnapshots, viewModelScope,
                queue = outbox.entries,
            ),
        )
    }

    /** The "Pending sync" word, asked until the rulebook answers, or at once on a Try again: missed once, no row said it until the app was opened again. */
    internal fun askPendingLabel(engine: RulebookEngine) {
        viewModelScope.launch { pendingLabel.value = askUntilAnswered({}, asked) { engine.offlinePendingSyncLabel() } }
    }

    internal fun open(reads: AnnualLeaveReads) {
        data.value = reads
    }

    /**
     * iOS `HolidayView`: `leavePage`, both months, `teamSummaryDay`, `selectedDates`, `teamSearch`, `teamSort`, `teamTradeFilter` and the sheets
     * are the view's own. Days being sent stay picked until their answer has come.
     */
    override fun startAgain() {
        visit++
        page.value = LeavePage.Mine
        monthOffset.value = 0
        teamMonthOffset.value = 0
        teamDay.close()
        teamQuery.value = TeamListQuery()
        if (!saving.value) picks.value = emptyMap()
        tooltipShown()
        messageState.update { it?.forNextVisit() }
        changes.startAgain()
    }

    /** Counts the page's visits: a request answered after its page closed is only told when it was not saved. */
    private var visit = 0

    /** "Search name or trade". */
    fun searchTeam(text: String) {
        teamQuery.update { it.copy(search = text) }
    }

    /** "Sort by": one of [us.projectplanner.android.rulebook.AnnualLeaveTeamSort]. */
    fun sortTeam(sort: String) {
        teamQuery.update { it.copy(sort = sort) }
    }

    /** "Trade"; null for all trades. */
    fun filterTeam(trade: String?) {
        teamQuery.update { it.copy(trade = trade) }
    }

    /** A day tapped on My leave ([tap]). */
    fun tapDay(cell: LeaveDayCell) {
        val tooltip = tap(cell)
        if (tooltip != null) tooltipState.value = tooltip
        else if (picksTheDay(cell)) picks.update { if (cell.dayKey in it) it - cell.dayKey else it + (cell.dayKey to HolidayTimeSlot.FULL_DAY) }
        else editsTheSlot(cell)?.let(changes::openEditor)
    }

    /** A chip's Full / AM / PM. */
    fun pickSlot(dayKey: String, slot: String) {
        picks.update { if (dayKey in it) it + (dayKey to slot) else it }
    }

    /** A chip's ×. */
    fun unpick(dayKey: String) {
        picks.update { it - dayKey }
    }

    fun tooltipShown() {
        tooltipState.value = null
    }

    fun messageShown() {
        messageState.value = null
    }

    /**
     * Submit (iOS `submitHoliday`): saved through [LeaveRequester]; the picks clear once it is saved. The save runs to
     * its end even if the page closes, so a request is never left half told.
     */
    fun submit() {
        val basis = (state.value as? AnnualLeaveState.Ready)?.request ?: return
        val chosen = picks.value
        if (chosen.isEmpty() || saving.value) return
        saving.value = true
        val asked = visit
        val days = chosen.map { (day, slot) -> LeavePick(day, slot) }
        viewModelScope.launch {
            val result = try {
                withContext(NonCancellable) { requester.submit(basis, days) }
            } finally {
                saving.value = false
            }
            Feedback.play(FeedbackDecision.leave(result))
            picks.update { picksAfter(result, it) }
            val said = when (result) {
                is LeaveRequestResult.Sent -> BookMessage.Done(result.selfBooked, requester.daysText(days))
                is LeaveRequestResult.PartlySent -> errorFor(result.problem)
                else -> errorFor(result)
            }
            (if (asked == visit) said else said.forNextVisit())?.let { messageState.value = it }
        }
    }

    private fun errorFor(result: LeaveRequestResult): BookMessage.Error = when (result) {
        is LeaveRequestResult.Refused -> BookMessage.Error(result.message)
        is LeaveRequestResult.OnlineOnly -> BookMessage.Error(result.message)
        is LeaveRequestResult.Failed -> BookMessage.Error(result.message)
        is LeaveRequestResult.PartlySent -> errorFor(result.problem)
        LeaveRequestResult.LeaveNotRead -> BookMessage.Error(null, R.string.leave_book_not_read)
        is LeaveRequestResult.Sent, LeaveRequestResult.RulesUnavailable -> BookMessage.Error(null)
    }

    /**
     * This page's own part of pull to refresh and Retry (iOS `reloadBankHolidays(forceRefresh: true)`): the bank holiday
     * years that could not be had are asked for again ([AnnualLeaveData.askBankHolidaysAgain]). The reads that failed are
     * the refresh's.
     */
    fun askAgain() {
        data.value?.askBankHolidaysAgain()
    }

    fun show(next: LeavePage) {
        page.value = next
    }

    fun moveMonth(by: Int) {
        monthOffset.value += by
    }

    fun moveTeamMonth(by: Int) {
        teamMonthOffset.value += by
    }

    /** What the Team page draws besides the calendar: the query, the rulebook's list for it, and the figures. */
    internal data class TeamPart(val query: TeamListQuery, val listing: TeamListing?, val figures: TeamFigures)

    private fun present(state: AnnualLeaveState, chosen: LeavePage, picked: Map<String, String>, summary: BookPreviewUi, busy: Boolean, marks: PendingMarks, team: TeamPart): LeaveUi =
        when (val ui = present(state, chosen, team)) {
            is LeaveUi.Ready -> {
                val ready = state as AnnualLeaveState.Ready
                val request = ready.request
                ui.copy(
                    upcoming = upcoming(ready, marks::labelFor),
                    requests = requests(ready, marks::labelFor),
                    days = ui.days.map { it.copy(isSelected = it.dayKey in picked, selectedSlot = picked[it.dayKey]) },
                    book = request?.let { basis ->
                        BookTimeOffUi(
                            selfBooks = basis.selfBooks,
                            submitLabel = basis.submitLabel,
                            noLineManagerNotice = basis.noLineManagerNotice,
                            chips = chips(picked),
                            preview = summary,
                            saving = busy,
                            leaveUnread = basis.leaveUnread,
                        )
                    },
                    bookUnavailable = request == null,
                )
            }
            else -> ui
        }

    private fun present(state: AnnualLeaveState, chosen: LeavePage, team: TeamPart): LeaveUi = when (state) {
        AnnualLeaveState.Loading -> LeaveUi.Loading
        AnnualLeaveState.RulesUnavailable -> LeaveUi.RulesUnavailable
        is AnnualLeaveState.Ready -> {
            val month = YearMonth.parse(state.monthKey)
            val names = state.users.associate { (it.text("id") ?: "") to nameOf(it) }
            LeaveUi.Ready(
                page = if (state.teamVisible) chosen else LeavePage.Mine,
                teamVisible = state.teamVisible,
                waitingCount = state.waiting.size,
                monthTitle = month.format(monthFormat),
                leadingBlanks = month.atDay(1).dayOfWeek.value - 1,
                days = dayCells(state.dayKinds, state.todayKey, state.dayColours, state.bankHolidays, state.weekendDayKeys, state.fixedSlotRecordIds).map { it.copy(spokenDate = state.spokenDays[it.dayKey]) },
                upcoming = upcoming(state),
                requests = requests(state),
                upcomingWords = state.lists.upcoming.let { LeaveListWords(it.title, it.note, it.emptyText) },
                requestsWords = state.lists.requests.let { LeaveListWords(it.title, it.note, it.emptyText) },
                waiting = state.waiting.map { record ->
                    val id = record.text("id").orEmpty()
                    val listed = state.team?.personOf(id)?.row
                    row(record, listed?.displayName ?: names[record.text("userId")] ?: names[record.text("operativeId")], state.waitingWords.getValue(id), state.alsoOff.getValue(id))
                        .copy(trade = listed?.tradeLabel, remainingAfter = (team.figures as? TeamFigures.Ready)?.remainingAfter?.get(id))
                },
                waitingRecords = state.waiting.associateBy { it.text("id").orEmpty() },
                team = teamList(state.team, team),
                teamEmptyMessage = state.teamEmptyMessage,
                teamMonthTitle = YearMonth.parse(state.teamMonthKey).format(monthFormat),
                teamLeadingBlanks = YearMonth.parse(state.teamMonthKey).atDay(1).dayOfWeek.value - 1,
                teamDays = teamCells(state),
                teamHero = teamHero(state.team, team.figures),
                offline = state.failedSources > 0,
                leaveFailed = state.leaveFailed,
                leaveUnread = state.leaveUnread,
                leaveHeld = state.leaveHeld,
                balance = balance(state.balance),
                holidaysMissing = state.bankHolidayStatus == HolidayStatus.Missing,
            )
        }
    }

    /** What marks a leave row "Pending sync": the queue and Firestore's held writes, the rulebook's word, the organisation. */
    internal data class PendingMarks(val sync: BookingPendingSync, val label: String?, val organizationId: String?) {
        /**
         * [label] when the record is queued ([queued], or in the queue by id) or Firestore still holds its write. The
         * queue is checked by id even before the organisation is known (iOS `PendingSyncIndicator(entityId:)`); only
         * Firestore's held writes need the organisation's path.
         */
        fun labelFor(id: String, queued: Boolean): String? {
            val held = sync.queued(id) || organizationId?.let { sync.isPending(it, HOLIDAY_BOOKINGS, id) } == true
            return label?.takeIf { queued || held }
        }
    }

    companion object {
        private const val KIND_NONE = "none"
        /** `leaveDayKind`'s half-day kinds (RULEBOOK §9 "The leave calendar"). */
        private val HALF_DAY_KINDS = setOf("approvedHalf", "pendingHalf")
        private const val HOLIDAY_BOOKINGS = "holidayBookings"
        /** The rulebook had no answer for the Team list (told apart from "not asked yet"). */
        internal val NO_LISTING = TeamListing(emptyList(), emptyList())

        /** "Your team" from the rulebook's list and balances: only matched up by id here. */
        internal fun teamList(basis: TeamLeaveBasis?, part: TeamPart): TeamListUi {
            val figures = part.figures as? TeamFigures.Ready
            val people = basis?.people.orEmpty().associateBy { it.id }
            return TeamListUi(
                query = part.query,
                trades = part.listing?.trades.orEmpty(),
                people = part.listing?.ids?.mapNotNull { id ->
                    val person = people[id] ?: return@mapNotNull null
                    TeamPersonRow(id, person.row.displayName, person.row.tradeLabel, figures?.balances?.get(id)?.let(::rowBalance))
                },
                rulesUnavailable = part.listing === NO_LISTING,
                teamIsEmpty = people.isEmpty(),
                // Leave that was not read has the page's own card instead.
                balancesMissing = figures?.missing == true && basis?.leaveRead != false,
                balancesUnavailable = part.figures == TeamFigures.RulesUnavailable,
            )
        }

        private fun rowBalance(balance: TeamPersonBalance) = TeamRowBalance(
            figure = balance.figureText,
            hasAllowance = balance.hasAllowance,
            allowance = balance.allowanceText,
            over = (balance.remaining ?: 0.0) < 0,
        )

        /** The figures at the top: "Days booked" has no value until everybody's balance is in. */
        internal fun teamHero(basis: TeamLeaveBasis?, figures: TeamFigures): TeamHeroUi? {
            val ready = figures as? TeamFigures.Ready
            val hero = basis?.hero ?: return null
            // The counts are the page's own (live); only the days come from the figures.
            val booked = ready?.takeIf { it.daysBookedKnown }?.hero?.tiles?.firstOrNull { it.key == TeamLeaveTile.DAYS_BOOKED }?.value
            return TeamHeroUi(
                eyebrow = hero.eyebrow,
                awayToday = hero.awayToday,
                awayTodayLabel = hero.awayTodayLabel,
                ring = hero.ringFraction.toFloat(),
                soonText = hero.soonText,
                tiles = hero.tiles.map { TeamTile(it.key, it.label, if (it.key == TeamLeaveTile.DAYS_BOOKED) booked else it.value) },
            )
        }


        /**
         * "Upcoming leave" (iOS `upcomingLeaveSection`): `leavePhoneLists`' `upcoming`, each with what it offers
         * (`ownLeaveRowAction`, P272, P300). [pendingSync] is given the record's id and whether it is queued here.
         */
        internal fun upcoming(state: AnnualLeaveState.Ready, pendingSync: (String, Boolean) -> String? = { _, _ -> null }): List<LeaveListRow> {
            val queued = queuedIds(state)
            return state.lists.upcoming.rows.map { listRow(it, queued, pendingSync) }
        }

        /**
         * "Your requests" (iOS `ownRequestsSection`, no buttons): `leavePhoneLists`' `requests`, what waits and what was
         * declined together, in the rulebook's order.
         */
        internal fun requests(state: AnnualLeaveState.Ready, pendingSync: (String, Boolean) -> String? = { _, _ -> null }): List<LeaveListRow> {
            val queued = queuedIds(state)
            return state.lists.requests.rows.map { listRow(it, queued, pendingSync) }
        }

        /** The records still queued on this phone. */
        private fun queuedIds(state: AnnualLeaveState.Ready): Set<String?> = state.mine.filter { it.pendingSync }.map { it.record.text("id") }.toSet()

        private fun listRow(row: LeavePhoneRow, queued: Set<String?>, pendingSync: (String, Boolean) -> String?) = LeaveListRow(
            id = row.id,
            title = row.title,
            slot = row.slotText,
            status = row.status,
            statusText = row.statusText,
            tone = row.tone,
            canRequestCancellation = row.action == OwnLeaveRowAction.REQUEST_CANCELLATION,
            canRemove = row.action == OwnLeaveRowAction.REMOVE,
            // The rulebook's note as given; no status check in Kotlin (known issue #96, P159).
            note = row.noteText.ifEmpty { null },
            waiting = row.waitingText.ifEmpty { null },
            pendingSync = pendingSync(row.id, row.id in queued),
        )

        /**
         * What a day tap shows instead of picking it, in iOS `dayCell`'s order: first `AnnualLeaveCalendarRules.blockReason`
         * (a bank holiday, by its name, before a weekend, so a bank holiday on a weekend shows its name), then a full day
         * of leave, or a half day that may not be changed ("Already booked"). Null: the tap picks or un-picks the day ([picksTheDay]), or does nothing.
         */
        internal fun tap(cell: LeaveDayCell): DayTooltip? = when {
            cell.bankHoliday != null -> DayTooltip.BankHoliday(cell.bankHoliday)
            cell.isWeekend -> DayTooltip.Weekend
            cell.isLocked -> DayTooltip.AlreadyBooked
            else -> null
        }

        /** A free day ([tap] null and no leave) toggles its pick. A half day opens the slot editor ([editsTheSlot]). */
        internal fun picksTheDay(cell: LeaveDayCell): Boolean = tap(cell) == null && cell.kind == KIND_NONE

        /**
         * The record whose slot editor a tap opens (iOS `dayCell`: `.approvedHalf(b)`, `.pendingHalf(b)` →
         * `halfDayBookingEditor = b`): a half day by `leaveDayKind`'s kind and `recordId`, when nothing else answers the
         * tap ([tap]). Null otherwise.
         */
        internal fun editsTheSlot(cell: LeaveDayCell): String? =
            cell.recordId?.takeIf { tap(cell) == null && cell.kind in HALF_DAY_KINDS }

        /**
         * The picks after a save (iOS `clearSelection()` on success): every pick clears once it is saved; when only part
         * was saved ([LeaveRequestResult.PartlySent]) the saved days clear and the rest stay to send again; otherwise all
         * stay.
         */
        internal fun picksAfter(result: LeaveRequestResult, picks: Map<String, String>): Map<String, String> = when (result) {
            is LeaveRequestResult.Sent -> emptyMap()
            is LeaveRequestResult.PartlySent -> picks - result.savedDayKeys
            else -> picks
        }
        private val chipFormat = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

        /** The chips in day order, each "Mon 14 Dec" (iOS `AnnualLeaveDateFormat.singleDay`). Display only. */
        internal fun chips(picked: Map<String, String>): List<LeavePickChip> = picked.toSortedMap().map { (day, slot) ->
            LeavePickChip(day, runCatching { LocalDate.parse(day).format(chipFormat) }.getOrDefault(day), slot)
        }

        /** The rulebook's summary as shown ([BookPreviewUi.Shown]). Display only. */
        internal fun previewUi(preview: LeaveSelectionPreview): BookPreviewUi = BookPreviewUi.Shown(
            total = preview.total,
            oneDay = preview.oneDay,
            remainingAfter = preview.remainingAfter,
            over = preview.over,
            warning = preview.warning,
        )

        internal val monthFormat = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.UK)
        private val dayFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)

        /** The name shown for a person ([leavePersonName]). */
        internal fun nameOf(person: JsonObject): String? = leavePersonName(person)

        private val yearMonthFormat = DateTimeFormatter.ofPattern("MMM yyyy", Locale.UK)

        private fun JsonObject.number(name: String): Double? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()

        /**
         * The hero from the rulebook's answer, as iOS `AnnualLeavePolicy.usageSummary` reads it (display only). A figure
         * the answer lacks is never filled in: the balance then says the rules could not be loaded.
         */
        internal fun balance(balance: LeaveBalance): BalanceUi = when (balance) {
            LeaveBalance.HolidaysMissing -> BalanceUi.HolidaysMissing
            LeaveBalance.AdjustmentsFailed -> BalanceUi.AdjustmentsFailed
            LeaveBalance.LeaveNotRead -> BalanceUi.LeaveNotRead
            is LeaveBalance.DetailsNotRead -> BalanceUi.DetailsNotRead(balance.message)
            LeaveBalance.Loading -> BalanceUi.Loading
            is LeaveBalance.Shown -> hero(balance) ?: BalanceUi.RulesUnavailable
        }

        private fun hero(balance: LeaveBalance.Shown): BalanceUi.Shown? {
            val b = balance.balance
            val words = balance.dayWords
            val hasAllowance = (b["hasAllowance"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
            val headline = (if (hasAllowance) b.number("remaining") else b.number("usedThisYear")) ?: return null
            val taken = b.number("shownTaken") ?: return null
            val pending = b.number("shownPending") ?: return null
            val carried = b.number("carriedForward") ?: return null
            val allowance = if (hasAllowance) b.number("allowance") ?: return null else null
            val start = b.text("startDayKey")?.let { runCatching { LocalDate.parse(it).format(yearMonthFormat) }.getOrNull() } ?: return null
            val end = b.text("endDayKey")?.let { runCatching { LocalDate.parse(it).format(yearMonthFormat) }.getOrNull() } ?: return null
            val card = balance.adjustments?.takeIf { it.rows.isNotEmpty() }?.let { answer ->
                AdjustmentsCardUi(
                    title = answer.title,
                    notCountedNote = answer.notCountedNote,
                    rows = answer.rows.map { row -> AdjustmentRowUi(row.id, row.reason, row.amount, takesOff = row.negative, caption = row.caption) },
                )
            }
            return BalanceUi.Shown(BalanceHero(
                yearLabel = "$start – $end",
                hasAllowance = hasAllowance,
                headline = (if (hasAllowance) words["remaining"] else words["usedThisYear"]) ?: return null,
                over = hasAllowance && headline < -0.001,
                taken = words["shownTaken"] ?: return null,
                pending = words["shownPending"] ?: return null,
                allowance = if (allowance != null) words["allowance"] ?: return null else null,
                carried = if (hasAllowance && carried > 0.001) words["carriedForward"] ?: return null else null,
                adjusted = if (hasAllowance) balance.adjustmentLabel else null,
                notes = listOf("proRata", "notCounted", "noAllowance").mapNotNull { balance.notes.text(it)?.ifBlank { null } },
                ring = ringFraction(taken + pending, allowance),
            ), card)
        }

        /** Drawing only, as iOS `ringFraction`: [used] as a share of the rulebook's [allowance]; empty without one. */
        private fun ringFraction(used: Double, allowance: Double?): Float =
            if (allowance != null && allowance > 0) (used / allowance).coerceIn(0.0, 1.0).toFloat() else 0f

        internal fun day(key: String?): String = key?.let { runCatching { LocalDate.parse(it).format(dayFormat) }.getOrNull() } ?: ""

        /** The month's cells for `leaveDayKind`'s answers (display only: the day of the month from the day key). */
        internal fun dayCells(
            dayKinds: Map<String, JsonObject>,
            todayKey: String,
            /** What each day is coloured (`leaveCalendarDayColour`), for every day of [dayKinds]. */
            colours: Map<String, LeaveDayColours>,
            /** The region's bank holidays (day key → name), for the day's label. */
            bankHolidays: Map<String, String> = emptyMap(),
            /** The days the rulebook calls a weekend (`isWeekendDayKey`, [AnnualLeaveState.Ready.weekendDayKeys]): the day's label and tap. */
            weekendDayKeys: Set<String> = emptySet(),
            /** The records whose day part may not be changed ([AnnualLeaveState.Ready.fixedSlotRecordIds]): their days answer as booked ones. */
            fixedSlotRecordIds: Set<String> = emptySet(),
        ): List<LeaveDayCell> = dayKinds.map { (key, answer) ->
            val date = LocalDate.parse(key)
            LeaveDayCell(
                dayKey = key,
                day = date.dayOfMonth,
                kind = answer.text("kind") ?: "none",
                isToday = key == todayKey,
                isWeekend = key in weekendDayKeys,
                bankHoliday = bankHolidays[key],
                isLocked = (answer["isLocked"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == true ||
                    answer.text("recordId") in fixedSlotRecordIds,
                recordId = answer.text("recordId"),
                colours = colours.getValue(key),
            )
        }

        /** The Team month's cells: who is off each day, its colour and its words, all the rulebook's. */
        internal fun teamCells(state: AnnualLeaveState.Ready): List<TeamDayCell> = state.teamDays.map { (key, entries) ->
            val date = LocalDate.parse(key)
            TeamDayCell(
                dayKey = key,
                day = date.dayOfMonth,
                title = state.teamDayTitles.getValue(key),
                off = entries.map { entry ->
                    val full = entry.kind == "approvedFull" || entry.kind == "pendingFull"
                    // As iOS: a half day shows its record's own slot, PM or else AM.
                    TeamOff(nameOf(entry.person).orEmpty(), if (full) "Full day" else if (entry.timeSlot.equals("PM", ignoreCase = true)) "PM" else "AM", entry.pending)
                },
                isToday = key == state.todayKey,
                colour = state.teamDayColours.getValue(key),
                spokenDate = state.teamSpokenDays[key],
                bankHoliday = state.bankHolidays[key],
            )
        }

        /** A "Waiting for you" card in the rulebook's words, put together as iOS `teamRequestCard`: a half day names its slot. [days] false leaves the day count out (the Tasks hub's card, iOS `HolidayApprovalTaskCard`). */
        internal fun row(record: JsonObject, name: String?, words: LeaveRecordWords, alsoOff: String, days: Boolean = true): LeaveRow {
            val half = record.text("timeSlot")?.takeIf { it == HolidayTimeSlot.AM || it == HolidayTimeSlot.PM }
            return LeaveRow(
                id = record.text("id").orEmpty(),
                name = name,
                dates = listOfNotNull(words.spanText, half, words.daysText.takeIf { days }).joinToString(" · "),
                cancellation = words.status.status == LeaveRowStatus.CANCELLING,
                alsoOff = alsoOff.ifEmpty { null },
            )
        }
    }
}
