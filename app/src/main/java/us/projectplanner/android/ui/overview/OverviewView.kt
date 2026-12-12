package us.projectplanner.android.ui.overview

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.DailyOverviewState
import us.projectplanner.android.rulebook.text

/**
 * `dailyOverviewDay`'s answer as the screen reads it. Shape only: every number and text is copied from the rulebook's
 * answer, nothing is worked out here. Hours shown as numbers use [hoursText], a display format (see its note).
 */
data class OverviewView(
    val dayKey: String,
    val dayLabel: String,
    val isToday: Boolean,
    val labourHours: Double,
    val standardHours: Double,
    val standardLabel: String,
    val standardHint: String?,
    val overtimeText: String?,
    val peopleCount: Int,
    val jobsCount: Int,
    val bookedPeopleCount: Int,
    val unbookedCount: Int,
    val unbookedNames: List<String>,
    val officeCount: Int,
    val wfhCount: Int,
    val onSiteCount: Int,
    val leaveCover: List<LeaveCoverRow>,
    /** Null when the rulebook could not work the day's leave out (iOS shows a message, not an empty list). */
    val leave: List<LeaveRow>?,
    val otherGroups: List<PlaceGroup>,
    val siteSurvey: List<PersonRow>,
    val jobs: List<JobCard>,
    val empty: Boolean,
    val fromCache: Boolean,
    val offline: Boolean,
    /** The region's bank holidays could not be loaded: the day was worked out without them (a small notice). */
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
    /**
     * The By project cards' jobs that are loaded, by `jobId`, with the collection their reader gives
     * (`parseJobDocument`'s `collection`: "projects" or "smallWorks"): their card shows "Open project →" / "Open small
     * works →" (iOS `liveProjectRevampCard` shows it only `if let project`, the loaded job). An "Unknown job" card has none.
     */
    val jobCollections: Map<String, String> = emptyMap(),
) {
    companion object {
        fun from(
            state: DailyOverviewState.Ready,
            label: JsonObject,
            leave: List<LeaveRow>?,
            editableRowIds: Set<String> = emptySet(),
            pendingRowIds: Set<String> = emptySet(),
            pendingLabel: String? = null,
        ): OverviewView {
            val cardJobs = state.day.objects("jobCards").mapNotNull { it.text("jobId") }.toSet()
            val d = state.day
            return OverviewView(
                dayKey = state.dayKey,
                dayLabel = d.text("dayLabel").orEmpty(),
                isToday = d.bool("isToday"),
                labourHours = d.num("labourHours"),
                standardHours = d.num("standardWorkedHours"),
                standardLabel = label.text("label").orEmpty(),
                standardHint = label.text("hint"),
                overtimeText = d.text("overtimeText"),
                peopleCount = d.int("peopleCount"),
                jobsCount = d.int("jobsCount"),
                bookedPeopleCount = d.int("bookedPeopleCount"),
                unbookedCount = d.int("unbookedCount"),
                unbookedNames = d.strings("unbookedNames"),
                officeCount = d.int("officeCount"),
                wfhCount = d.int("wfhCount"),
                onSiteCount = d.int("onSiteCount"),
                leaveCover = d.objects("leaveCoverRows").map { LeaveCoverRow(it.text("id").orEmpty(), it.text("personName").orEmpty(), it.text("leaveLabel").orEmpty(), it.text("message").orEmpty()) },
                leave = leave,
                otherGroups = d.objects("otherGroups").map { g -> PlaceGroup(g.text("kind").orEmpty(), g.text("name").orEmpty(), g.objects("rows").map(PersonRow::from)) },
                siteSurvey = d.objects("siteSurveyRows").map(PersonRow::from),
                jobs = d.objects("jobCards").map(JobCard::from),
                empty = d.bool("empty"),
                fromCache = state.fromCache,
                offline = state.failedSources > 0,
                holidaysMissing = state.bankHolidayStatus == HolidayStatus.Missing,
                editableRowIds = editableRowIds,
                pendingRowIds = if (pendingLabel == null) emptySet() else pendingRowIds,
                pendingLabel = pendingLabel,
                jobCollections = state.jobs.mapNotNull { job ->
                    val id = job.text("id")?.takeIf { it in cardJobs } ?: return@mapNotNull null
                    val collection = job.text("collection")?.takeIf { it == "projects" || it == "smallWorks" } ?: return@mapNotNull null
                    id to collection
                }.toMap(),
            )
        }
    }
}

data class LeaveCoverRow(val id: String, val name: String, val leaveLabel: String, val message: String)

/** An annual leave row: [name] is null when the rulebook found no name for the record's person. */
data class LeaveRow(val id: String, val name: String?, val slot: String)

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
        )
    }
}

data class JobCard(val key: String, val jobId: String?, val jobNumber: String, val siteName: String, val isSmallWorks: Boolean, val bookedText: String, val people: List<PersonRow>) {
    companion object {
        fun from(card: JsonObject) = JobCard(
            key = card.text("key").orEmpty(),
            jobId = card.text("jobId"),
            jobNumber = card.text("jobNumber").orEmpty(),
            siteName = card.text("siteName").orEmpty(),
            isSmallWorks = card.bool("isSmallWorks"),
            bookedText = card.text("bookedText").orEmpty(),
            people = card.objects("people").map(PersonRow::from),
        )
    }
}

/**
 * Hours as Daily Overview writes them: rounded to two decimals, no trailing zeros ("38.25", "8", "6.5"). Display only;
 * the same format as the rulebook's `formatOverviewHours` (web `lib/canonical/bookingTimes.ts`), which is not exported
 * yet (proposal P18 asks for it, or for the day's hours as text). Never used for a figure.
 */
fun hoursText(hours: Double): String {
    val rounded = Math.round(hours * 100) / 100.0
    if (Math.abs(rounded - rounded.toLong()) < 0.001) return rounded.toLong().toString()
    return java.math.BigDecimal(rounded).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
}

internal fun JsonObject.num(key: String): Double = (this[key] as? JsonPrimitive)?.doubleOrNull ?: 0.0
internal fun JsonObject.int(key: String): Int = (this[key] as? JsonPrimitive)?.let { it.intOrNull ?: it.doubleOrNull?.toInt() } ?: 0
internal fun JsonObject.bool(key: String): Boolean = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: false
internal fun JsonObject.strings(key: String): List<String> =
    (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty()
internal fun JsonObject.objects(key: String): List<JsonObject> = (this[key] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
