package us.projectplanner.android.ui.overview

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.DailyOverviewState
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.notRead
import us.projectplanner.android.rulebook.OverviewDayWords
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.booking.PendingChangeUi

/**
 * `dailyOverviewDay`'s answer as the screen reads it. Shape only: every number and text is copied from the rulebook's
 * answer, nothing is worked out here. The hours are the answer's own texts (`labourHoursText`,
 * `standardWorkedHoursText`: `formatOverviewHours`, RULEBOOK 1.121.3), as iOS `DailyOverviewView` shows them.
 */
data class OverviewView(
    val dayKey: String,
    val dayLabel: String,
    val isToday: Boolean,
    /** The day's labour hours as Daily Overview prints them, no unit ("16", "7.33"). */
    val labourHoursText: String,
    /** The standard hours worked, the same way. */
    val standardHoursText: String,
    val standardLabel: String,
    val standardHint: String?,
    val overtimeText: String?,
    /** The day's overtime clock hours, no unit ("12", "0"): shown as "12h OT" when there is no [overtimeText]. */
    val overtimeHoursText: String,
    val peopleCount: Int,
    val jobsCount: Int,
    val bookedPeopleCount: Int,
    val unbookedCount: Int,
    val unbookedNames: List<String>,
    val officeCount: Int,
    val wfhCount: Int,
    val onSiteCount: Int,
    val leaveCover: List<LeaveCoverRow>,
    /** `leaveRows` (1.121.3). Null when the answer has none: the page says so, never an empty day. */
    val leave: List<LeaveRow>?,
    val otherGroups: List<PlaceGroup>,
    val siteSurvey: List<PersonRow>,
    val jobs: List<JobCard>,
    val empty: Boolean,
    val fromCache: Boolean,
    val offline: Boolean,
    /**
     * Nothing on the day in the bookings that have come, while a booking list has not come or could not be read
     * ([DailyOverviewState.Ready.mayPublish]): said in place of "No bookings".
     */
    val bookingsUnread: NotRead? = null,
    /** The firms' bookings were not read ([DailyOverviewState.Ready.subcontractorBookingsUnread]): said under what is shown, and in place of "No bookings", once they could not be read (`saysNotRead`). */
    val subcontractorBookingsUnread: NotRead? = null,
    /**
     * The region's bank holidays could not be loaded: the day was worked out without them. The page says nothing of it, as
     * the website and the iPhone (Q149, known issue #9).
     */
    val holidaysMissing: Boolean = false,
    /**
     * The rows (their `id`) that open Edit booking: `canScheduleOperatives` and `canWriteBooking` for that booking
     * (iOS `canBookLabour && userStore.canWriteBooking(on:)`), By project and Site survey only. Worked out by the view
     * model from the rulebook; empty on Home's card.
     */
    val editableRowIds: Set<String> = emptySet(),
    /**
     * The rows (their `id`) whose booking still has a change on this phone the server has not confirmed: they show
     * [pendingLabel] (`OFFLINE_PENDING_SYNC_LABEL`, iOS `PendingSyncIndicator`). Worked out by the view model from the
     * queue; empty on Home's card, and when the rulebook gave no label.
     */
    val pendingRowIds: Set<String> = emptySet(),
    val pendingLabel: String? = null,
    /** What the queued change of each of [pendingRowIds] will do, by row `id` (known issue #53); a row without one shows the mark alone. */
    val pendingChanges: Map<String, PendingChangeUi> = emptyMap(),
    /**
     * The By project cards' jobs that are loaded, by `jobId`, with the collection their reader gives
     * (`parseJobDocument`'s `collection`: "projects" or "smallWorks"): their card shows "Open project →" / "Open small
     * works →" (iOS `liveProjectRevampCard` shows it only `if let project`, the loaded job). An "Unknown job" card has none.
     */
    val jobCollections: Map<String, String> = emptyMap(),
    /**
     * The Unbooked labour and Half-day unbooked cards show "Book labour": `canScheduleOperatives` (iOS `canBookLabour`), and
     * never for a job-scoped viewer (known issue #144); no answer: hidden.
     * Worked out by the view model; false on Home's card.
     */
    val canBookLabour: Boolean = false,
    /** `LEAVE_COVER_WARNING_TITLE`: the Half-day unbooked card's title. */
    val halfDayUnbookedTitle: String = "",
    /** `JOB_SCHEDULE_LEGEND`: the Type chips' words. */
    val legend: List<String> = emptyList(),
    /**
     * Who is unbooked may be said ([DailyOverviewState.Ready.unbookedKnown]). Until then the figure is "…", nobody is named
     * and the Half-day unbooked card waits, while the bookings that have come show.
     */
    val unbookedKnown: Boolean = true,
    /** `nameInitials` of each unbooked, half-day unbooked and on-leave person's name as shown. */
    val initials: Map<String, String> = emptyMap(),
) {
    /**
     * The Type chip's word for a row: `JOB_SCHEDULE_LEGEND`'s for the kind of tile `scheduleCellKind` gave it, as iOS
     * `DailyOverviewTypeChip.label(forTone:)` and web `CELL_LABELS`. Null (no chip) for a kind this app doesn't know.
     */
    fun typeLabel(row: PersonRow): String? = when (row.tone) {
        "standard" -> legend.getOrNull(0)
        "split" -> legend.getOrNull(1)
        "otOnly" -> legend.getOrNull(2)
        "halfDay" -> legend.getOrNull(4)
        else -> null
    }

    companion object {
        /** The names [OverviewDayWords] is asked initials for. */
        fun namesWithoutInitials(day: JsonObject): List<String> =
            day.strings("unbookedNames") + day.objects("leaveCoverRows").mapNotNull { it.text("personName") } + day.objects("leaveRows").mapNotNull { it.text("personName") }


        /**
         * Null when the answer has no hours texts (the screen then says "Couldn't load the rules — try again"): the
         * hours are never rounded here.
         */
        fun from(
            state: DailyOverviewState.Ready,
            label: JsonObject,
            words: OverviewDayWords,
            editableRowIds: Set<String> = emptySet(),
            pendingRowIds: Set<String> = emptySet(),
            pendingLabel: String? = null,
            canBookLabour: Boolean = false,
        ): OverviewView? {
            val cardJobs = state.day.objects("jobCards").mapNotNull { it.text("jobId") }.toSet()
            val d = state.day
            return OverviewView(
                dayKey = state.dayKey,
                dayLabel = d.text("dayLabel").orEmpty(),
                isToday = d.bool("isToday"),
                labourHoursText = d.text("labourHoursText") ?: return null,
                standardHoursText = d.text("standardWorkedHoursText") ?: return null,
                standardLabel = label.text("label").orEmpty(),
                standardHint = label.text("hint"),
                overtimeText = d.text("overtimeText"),
                overtimeHoursText = d.text("overtimeWorkedHoursText") ?: return null,
                peopleCount = d.int("peopleCount"),
                jobsCount = d.int("jobsCount"),
                bookedPeopleCount = d.int("bookedPeopleCount"),
                unbookedCount = if (state.unbookedKnown) d.int("unbookedCount") else 0,
                unbookedNames = if (state.unbookedKnown) d.strings("unbookedNames") else emptyList(),
                officeCount = d.int("officeCount"),
                wfhCount = d.int("wfhCount"),
                onSiteCount = d.int("onSiteCount"),
                leaveCover = d.objects("leaveCoverRows").takeIf { state.unbookedKnown }.orEmpty().map { LeaveCoverRow(it.text("id").orEmpty(), it.text("personName").orEmpty(), it.text("leaveLabel").orEmpty(), it.text("message").orEmpty()) },
                leave = if (d["leaveRows"] is JsonArray) d.objects("leaveRows").map { LeaveRow(it.text("id").orEmpty(), it.text("personName").orEmpty(), it.text("slotLabel").orEmpty()) } else null,
                otherGroups = d.objects("otherGroups").map { g -> PlaceGroup(g.text("kind").orEmpty(), g.text("name").orEmpty(), g.objects("rows").map(PersonRow::from)) },
                siteSurvey = d.objects("siteSurveyRows").map(PersonRow::from),
                jobs = d.objects("jobCards").map(JobCard::from),
                empty = d.bool("empty"),
                fromCache = state.fromCache,
                offline = state.failedSources > 0,
                bookingsUnread = if (d.bool("empty") && !state.mayPublish) state.bookingReads.mapNotNull { it.notRead() }.maxOrNull() ?: NotRead.WAITING else null,
                subcontractorBookingsUnread = state.subcontractorBookingsUnread,
                holidaysMissing = state.bankHolidayStatus == HolidayStatus.Missing,
                editableRowIds = editableRowIds,
                pendingRowIds = if (pendingLabel == null) emptySet() else pendingRowIds,
                pendingLabel = pendingLabel,
                jobCollections = state.jobs.mapNotNull { job ->
                    val id = job.text("id")?.takeIf { it in cardJobs } ?: return@mapNotNull null
                    val collection = job.text("collection")?.takeIf { it == "projects" || it == "smallWorks" } ?: return@mapNotNull null
                    id to collection
                }.toMap(),
                canBookLabour = canBookLabour,
                halfDayUnbookedTitle = words.halfDayUnbookedTitle,
                legend = words.legend,
                unbookedKnown = state.unbookedKnown,
                initials = words.initials,
            )
        }
    }
}

data class LeaveCoverRow(val id: String, val name: String, val leaveLabel: String, val message: String)

/** An annual leave row: the rulebook's name and slot ("Full day", "AM 07:30–11:45"). */
data class LeaveRow(val id: String, val name: String, val slot: String)

data class PlaceGroup(val kind: String, val name: String, val rows: List<PersonRow>)

/** A person row. [bookingId] is the stored booking the row names (`dailyOverviewDay`'s `bookingId`), for Edit booking. */
data class PersonRow(
    val id: String,
    val name: String,
    val initials: String,
    val subtitle: String,
    val pill: String,
    val kind: String,
    val bookingId: String? = null,
    /** The person behind the row, the same on every row of theirs that day. */
    val personKey: String? = null,
    /** `cell.tone` (`scheduleCellKind`): "standard", "split", "otOnly" or "halfDay". */
    val tone: String? = null,
    /** The line and pill are amber ("OT only"). */
    val overtimeColour: Boolean = false,
) {
    companion object {
        fun from(row: JsonObject) = PersonRow(
            id = row.text("id").orEmpty(),
            name = row.text("name").orEmpty(),
            initials = row.text("initials").orEmpty(),
            subtitle = row.text("subtitle").orEmpty(),
            pill = row.text("pillText").orEmpty(),
            kind = row.text("kind").orEmpty(),
            bookingId = row.text("bookingId"),
            personKey = row.text("personKey"),
            tone = (row["cell"] as? JsonObject)?.text("tone"),
            overtimeColour = row.bool("overtimeColour"),
        )
    }
}

data class JobCard(val key: String, val jobId: String?, val jobNumber: String, val siteName: String, val isSmallWorks: Boolean, val bookedText: String, val people: List<PersonRow>, val peopleCount: Int = people.size) {
    companion object {
        fun from(card: JsonObject) = JobCard(
            key = card.text("key").orEmpty(),
            jobId = card.text("jobId"),
            jobNumber = card.text("jobNumber").orEmpty(),
            siteName = card.text("siteName").orEmpty(),
            isSmallWorks = card.bool("isSmallWorks"),
            bookedText = card.text("bookedText").orEmpty(),
            people = card.objects("people").map(PersonRow::from),
            peopleCount = card.int("peopleCount"),
        )
    }
}

/** The day as Home's card takes it: nothing until the bookings have come (RULEBOOK §6), where the page shows those that have. */
internal fun DailyOverviewState.onHome(): DailyOverviewState = if (this is DailyOverviewState.Ready && !mayPublish) DailyOverviewState.Loading else this

internal fun JsonObject.int(key: String): Int = (this[key] as? JsonPrimitive)?.let { it.intOrNull ?: it.doubleOrNull?.toInt() } ?: 0
internal fun JsonObject.bool(key: String): Boolean = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: false
internal fun JsonObject.strings(key: String): List<String> =
    (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty()
internal fun JsonObject.objects(key: String): List<JsonObject> = (this[key] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
