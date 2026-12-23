package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.SyncSummaryBooking
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.PersonDayHours
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.ScheduleQuickAddTarget
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.personDayHours
import us.projectplanner.android.rulebook.scheduleQuickAddTarget
import us.projectplanner.android.rulebook.scheduleQuickAddTargets
import us.projectplanner.android.rulebook.text

/**
 * The person a quick add books: where (`scheduleQuickAddTarget`) and who (their `schedulablePeople` entry, for the ids
 * their bookings go by and their name).
 */
data class QuickAddPerson(val target: ScheduleQuickAddTarget, val person: SchedulablePerson)

/** What Quick Add reads (a fake in its tests). [ScheduleQuickAddData] is the app's. */
interface ScheduleQuickAddSource {
    /** The job, the organisation's people, their bookings and leave (the Schedule booking wizard's snapshot). */
    fun state(): Flow<ScheduleBookingState>

    /**
     * Which grid rows' empty days open Quick Add: for each row key, the collection `scheduleQuickAddTarget` writes its
     * quick add to ([BookingCollection.LABOUR] or [BookingCollection.MANAGER_SCHEDULE]); a row with none is left out.
     * [rows] gives each row's ids (account, Operatives row, manager). Null: no answer.
     */
    suspend fun collections(snapshot: ScheduleBookingSnapshot, rows: Map<String, List<String>>): Map<String, String>?

    /** The person a quick add on a row with [personIds] books. [Answered.value] null: nobody. Null: no answer. */
    suspend fun person(snapshot: ScheduleBookingSnapshot, session: Session, personIds: List<String>): Answered<QuickAddPerson>?

    /** `dailyOverviewSettings` for [dayKey]: `payrollPolicy` and `payrollPolicyState`. Null: no answer. */
    suspend fun settings(snapshot: ScheduleBookingSnapshot, dayKey: String): JsonObject?

    /** `customHoursPrefillForDays([dayKey])`: the times Custom opens on. [Answered.value] null: none. Null: no answer. */
    suspend fun prefill(snapshot: ScheduleBookingSnapshot, dayKey: String): Answered<ScheduleHoursPrefill>?

    /** The bookings are downloaded back to the day before [dayKey]: true; still loading: false; null: no answer. */
    suspend fun covered(snapshot: ScheduleBookingSnapshot, dayKey: String): Boolean?

    /** `personDayHours` for [person] on [dayKey] with the booking [newBooking] would add (none: null). Null: no answer. */
    suspend fun dayHours(snapshot: ScheduleBookingSnapshot, person: QuickAddPerson, dayKey: String, newBooking: JsonObject?): PersonDayHours?

    /** The save plan's input for one quick add. Null: no answer, or the bookings do not reach the day yet. */
    suspend fun input(
        snapshot: ScheduleBookingSnapshot,
        session: Session,
        person: QuickAddPerson,
        dayKey: String,
        hours: ScheduleHoursChoice,
        notes: String?,
        decisions: Map<String, String>,
        saver: BookingSaving,
    ): BookingSaveInput?
}

/**
 * Quick add's data on one job (slice S6; iOS `ProjectDetailView.quickAddRequest` with `ScheduleQuickAddSheet`, web
 * `ProjectScheduleWeekOverview`), over the Schedule booking wizard's [ScheduleBookingData] for the same job. Every rule
 * is the rulebook's:
 *
 * - **where and under which id**: `scheduleQuickAddTarget` (RULEBOOK §21, 1.127.0 P201) over the organisation's
 *   `operatives` and `users` as stored, with `bookingPersonIdForWrite` (the organisation is named); for the grid's gate
 *   over the wizard's `schedulablePeople` entries.
 * - **who**: the `schedulablePeople` entry whose `bookingIds` hold one of the row's ids (`normalizeDocumentId`), as Book
 *   labour matches its rows.
 * - **the hours lines**: `personDayHours` (1.127.0 P202) over the person's labour and manager bookings that day on every
 *   job (`ScheduleSources.onDays`).
 * - **the save**: one request in the target's collection, planned and saved as Schedule booking's ([bookingPlanContext],
 *   `bookingSavePlan`).
 */
class ScheduleQuickAddData(
    private val engine: RulebookEngine,
    private val sources: ScheduleSources,
    private val booking: ScheduleBookingData,
) : ScheduleQuickAddSource {
    private val zone get() = sources.zone

    override fun state(): Flow<ScheduleBookingState> = booking.state()

    override suspend fun collections(snapshot: ScheduleBookingSnapshot, rows: Map<String, List<String>>): Map<String, String>? {
        val keys = rows.keys.toList()
        val people = JsonArray(snapshot.people.map { p ->
            JsonObject(mapOf(
                "id" to JsonPrimitive(p.personId),
                "kind" to JsonPrimitive(p.kind),
                "name" to JsonPrimitive(p.name),
                "bookingIds" to JsonArray(p.personIds.map(::JsonPrimitive)),
            ))
        })
        val targets = engine.scheduleQuickAddTargets(keys.map { key ->
            JsonObject(mapOf(
                "personIds" to JsonArray(rows.getValue(key).map(::JsonPrimitive)),
                "people" to people,
                "jobCollection" to JsonPrimitive(snapshot.jobCollection),
            ))
        }) ?: return null
        return keys.indices.mapNotNull { i -> targets[i]?.let { keys[i] to it.collection } }.toMap()
    }

    override suspend fun person(snapshot: ScheduleBookingSnapshot, session: Session, personIds: List<String>): Answered<QuickAddPerson>? {
        val answer = engine.scheduleQuickAddTarget(JsonObject(mapOf(
            "personIds" to JsonArray(personIds.map(::JsonPrimitive)),
            "operatives" to JsonArray(withIds(snapshot.storedOperatives)),
            "users" to JsonArray(withIds(snapshot.storedUsers)),
            "organizationId" to JsonPrimitive(session.organizationId),
            "jobCollection" to JsonPrimitive(snapshot.jobCollection),
        ))) ?: return null
        val target = answer.value ?: return Answered(null)
        return Answered(quickAddEntry(target, snapshot.people)?.let { QuickAddPerson(target, it) })
    }

    override suspend fun settings(snapshot: ScheduleBookingSnapshot, dayKey: String): JsonObject? =
        booking.settings(snapshot, listOf(dayKey))?.get(dayKey)

    override suspend fun prefill(snapshot: ScheduleBookingSnapshot, dayKey: String): Answered<ScheduleHoursPrefill>? =
        booking.prefill(snapshot, listOf(dayKey))

    override suspend fun covered(snapshot: ScheduleBookingSnapshot, dayKey: String): Boolean? = booking.covered(snapshot, listOf(dayKey))

    override suspend fun dayHours(snapshot: ScheduleBookingSnapshot, person: QuickAddPerson, dayKey: String, newBooking: JsonObject?): PersonDayHours? {
        val settings = settings(snapshot, dayKey) ?: return null
        val policy = quickAddWorkingHours(settings)
        val bookings = ArrayList<JsonObject>()
        for ((live, personField) in listOf(snapshot.labour to "operativeId", snapshot.schedule to "userId")) {
            for (row in sources.onDays(live.items, dayKey, dayKey) ?: return null) bookings += dayRow(row, personField, dayKey)
        }
        return engine.personDayHours(JsonObject(mapOf(
            "personIds" to JsonArray((person.person.personIds + person.target.personId).distinct().map(::JsonPrimitive)),
            "dayKey" to JsonPrimitive(dayKey),
            "bookings" to JsonArray(bookings),
            "policy" to policy,
            "timeZone" to JsonPrimitive(zone),
            "newBooking" to (newBooking ?: JsonNull),
        )))
    }

    override suspend fun input(
        snapshot: ScheduleBookingSnapshot,
        session: Session,
        person: QuickAddPerson,
        dayKey: String,
        hours: ScheduleHoursChoice,
        notes: String?,
        decisions: Map<String, String>,
        saver: BookingSaving,
    ): BookingSaveInput? {
        // Never a plan on bookings that do not reach the day yet (the sheet waits for [covered] first).
        if (covered(snapshot, dayKey) != true) return null
        val collection = when (person.target.collection) {
            BookingCollection.LABOUR -> BookingCollection.LABOUR
            BookingCollection.MANAGER_SCHEDULE -> BookingCollection.MANAGER_SCHEDULE
            else -> return null
        }
        val settings = settings(snapshot, dayKey) ?: return null
        val jobId = snapshot.job.text("id") ?: return null
        val times = booking.hours(snapshot, listOf(dayKey), hours)?.firstOrNull() ?: return null
        val place = listOf(snapshot.job.text("jobNumber").orEmpty(), snapshot.job.text("siteName").orEmpty()).filter(String::isNotBlank).joinToString(" ")
        val personIds = (person.person.personIds + person.target.personId).distinct()
        val request = BookingSaveRequest(
            requestId = ScheduleBookingData.requestId(person.person.key, dayKey),
            collection = collection,
            personId = person.target.personId,
            personIds = personIds,
            personName = person.person.name,
            dayKey = dayKey,
            timeSlot = hours.timeSlot,
            workStartTime = hours.start,
            workEndTime = hours.end,
            isBreakRemoved = hours.breakRemoved,
            locationType = person.target.locationType,
            locationId = jobId,
            // Notes only where the rulebook shows them (`showNotes`, labour bookings).
            notes = notes?.trim()?.ifEmpty { null }?.takeIf { person.target.showNotes },
            jobCollection = snapshot.jobCollection,
            summary = SyncSummaryBooking(dayKey, place, times.start, times.end, hours.timeSlot),
        )
        val context = bookingPlanContext(
            engine, sources, saver, session, listOf(dayKey), personIds, snapshot.labour, snapshot.schedule, snapshot.viewer,
            snapshot.jobs, snapshot.managers, snapshot.users, snapshot.operatives, snapshot.storedUsers, snapshot.storedOperatives,
        ) ?: return null
        return BookingSaveInput(
            requests = listOf(request),
            existing = context.existing,
            decisions = decisions,
            booker = session.user,
            holidays = snapshot.leave,
            roster = context.roster,
            day = settings["payrollPolicyState"] as? JsonObject,
            notices = BookingSaveNoticeContext(snapshot.users, snapshot.operatives, snapshot.job, snapshot.jobCollection),
            personContext = context.personContext,
            people = context.people,
        )
    }

    internal companion object {
        fun withIds(list: List<StoredDocument>) = list.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }

        /** A stored booking on [dayKey] as `personDayHours` reads it (`{ id, dayKey, personId, status, slot, times… }`). */
        fun dayRow(row: JsonObject, personField: String, dayKey: String): JsonObject = JsonObject(buildMap {
            put("id", row["id"] ?: JsonNull)
            put("dayKey", JsonPrimitive(dayKey))
            put("personId", row[personField] ?: JsonNull)
            for (key in listOf("status", "timeSlot", "workStartTime", "workEndTime", "isBreakRemoved", "otMultiplierOverride")) {
                row[key]?.let { put(key, it) }
            }
        })
    }
}

/** The working hours a quick add's rules read for a day ([settings] is `dailyOverviewSettings`' answer). */
fun quickAddWorkingHours(settings: JsonObject): JsonElement =
    settings["payrollPolicyState"]?.takeUnless { it is JsonNull } ?: settings["payrollPolicy"] ?: JsonNull

/**
 * The people-list entry the rulebook's [target] names: the first whose ids hold `target.personId` exactly, else
 * `target.accountId` exactly. No id comparison of Kotlin's own: the ids are the rulebook's (`scheduleQuickAddTarget`,
 * `schedulablePeople`' `bookingIds`), taken as given. Null: the list has no such entry (the sheet says the person
 * cannot be booked from here).
 */
fun quickAddEntry(target: ScheduleQuickAddTarget, people: List<SchedulablePerson>): SchedulablePerson? =
    people.firstOrNull { target.personId == it.personId || target.personId in it.personIds }
        ?: target.accountId?.let { account -> people.firstOrNull { account == it.personId || account in it.personIds } }
