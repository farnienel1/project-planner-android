package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.bookableJobs
import us.projectplanner.android.rulebook.bookingClashRowText
import us.projectplanner.android.rulebook.bookingIdsForPerson
import us.projectplanner.android.rulebook.bookingJobCollectionFields
import us.projectplanner.android.rulebook.bookingJobId
import us.projectplanner.android.rulebook.bookingRequestClashIds
import us.projectplanner.android.rulebook.dayKeysInOrganizationZone
import us.projectplanner.android.rulebook.normalizeDocumentIds
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.parseManagerSiteBookings
import us.projectplanner.android.rulebook.scheduleQuickAddTarget
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.worksListMembership
import us.projectplanner.android.rulebook.worksTabs

/**
 * One job Edit booking may move a booking to.
 *
 * @property job the stored job, for the check that the booking may be written on it too ([BookingAccess.movedToJob]).
 * @property fields what the edit stores for it: a labour booking's `projectId`, a manager schedule booking's place, each with
 *   its `bookingJobCollectionFields`.
 * @property place "J100 High St".
 */
data class BookingMove(val job: JsonObject, val fields: JsonObject, val place: String)

/** Edit booking's job picker: its two lists, and what a pick from them ([SiteAuditJob.kind] and id) stores. */
data class BookingMoveChoices(
    val projects: SiteAuditJobChoice = SiteAuditJobChoice(),
    val smallWorks: SiteAuditJobChoice = SiteAuditJobChoice(),
    private val moves: Map<Pair<String, String>, BookingMove> = emptyMap(),
) {
    fun move(job: SiteAuditJob): BookingMove? = moves[job.kind to job.id]
}

/** The organisation's `users` and `operatives` documents as stored, for `scheduleQuickAddTarget`. */
data class BookingMovePeople(val users: List<StoredDocument>, val operatives: List<StoredDocument>) {
    companion object {
        /**
         * [users] with the Operatives list as it came. Null while that list has no answer or was not read: somebody on it
         * would pass for a manager who is booked on the manager schedule.
         */
        fun of(users: List<StoredDocument>, operatives: Live): BookingMovePeople? =
            (operatives as? Live.Rows)?.takeIf { it.notRead() == null }?.let { BookingMovePeople(users, it.stored) }
    }
}

/**
 * The jobs a booking may be moved to from Edit booking on Daily Overview (web `DailyOverviewBookingSheet`, Projects and Small
 * works). Every answer is the rulebook's:
 *
 * - **which jobs**: `worksListMembership` and `bookableJobs` for the booking's own collection (visible, not inactive, and
 *   `canWriteBooking`; the job's dates are never checked), sorted under `worksInTab`'s tabs.
 * - **what is stored**: the job's id with `bookingJobCollectionFields`; for a manager schedule booking also
 *   `scheduleQuickAddTarget`'s `locationType`.
 * - **whose booking**: a labour booking, and a manager schedule booking of somebody `scheduleQuickAddTarget` books on a job
 *   as a manager. Somebody it books as labour would change collection (web's `moveManagerSiteBookingIntoBookings`), which is
 *   not built, so no job is offered for them; nor for a firm's booking, as on web.
 */
class BookingMoveJobs(
    private val engine: RulebookEngine,
    private val organizationId: String,
    private val timeZone: String,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** Null: not known yet, so there is no answer for a manager schedule booking. */
    private val people: suspend () -> BookingMovePeople?,
) {
    /** [Answered.value] null: this booking is not moved from here. Null: no answer. */
    suspend fun choices(state: DailyOverviewState.Ready, booking: EditableBooking): Answered<BookingMoveChoices>? {
        val viewer = state.viewer ?: return null
        val userId = when (booking.collection) {
            BookingCollection.LABOUR -> null
            BookingCollection.MANAGER_SCHEDULE ->
                engine.parseManagerSiteBookings(listOf(StoredDocument(booking.id, booking.stored)), timeZone)?.firstOrNull()?.text("userId") ?: return null
            else -> return Answered(null)
        }
        val everyone = if (userId == null) null else people() ?: return null
        val context = JsonObject(mapOf(
            "managers" to JsonArray(state.managers),
            "operatives" to JsonArray(state.operatives),
            "bookings" to JsonArray(state.labourRows),
            "managerSiteBookings" to JsonArray(state.managerRows),
            "tasks" to JsonArray(emptyList()),
            "deadlineJobIds" to JsonArray(emptyList()),
            "bookingCollection" to JsonPrimitive(booking.collection),
        ))
        val moves = LinkedHashMap<Pair<String, String>, BookingMove>()
        val lists = listOf(BookingMoveKind.PROJECTS, BookingMoveKind.SMALL_WORKS).map { kind ->
            val fields = placeFields(kind, booking.collection, userId, everyone) ?: return null
            val stored = fields.value ?: return Answered(null)
            val members = engine.worksListMembership(state.everyJob, kind) ?: return null
            val jobs = engine.bookableJobs(members, viewer, context) ?: return null
            val tabs = engine.worksTabs(jobs, DailyOverviewInput.iso(nowMs()), timeZone) ?: return null
            val addresses = engine.addressesAsShown(jobs, "siteAddress") ?: return null
            val shown = jobs.zip(addresses) { job, address ->
                SiteAuditJob(job.text("id").orEmpty(), kind, job.text("jobNumber").orEmpty(), job.text("siteName").orEmpty(), address)
            }
            jobs.zip(shown) { job, row ->
                val id = if (userId == null) "projectId" else "locationId"
                moves[kind to row.id] = BookingMove(job, JsonObject(stored + (id to JsonPrimitive(row.id))), "${row.jobNumber} ${row.siteName}".trim())
            }
            SiteAuditJobChoice(allowed = true, jobs = shown, tabs = tabs.tabs.mapValues { (_, rows) -> rows.mapNotNull { it.text("id") }.toSet() })
        }
        return Answered(BookingMoveChoices(lists[0], lists[1], moves))
    }

    /** What a booking stores besides the job's id. [Answered.value] null: not booked on a job in this collection. */
    private suspend fun placeFields(kind: String, collection: String, userId: String?, everyone: BookingMovePeople?): Answered<JsonObject>? {
        if (userId == null || everyone == null) return Answered(engine.bookingJobCollectionFields(collection, kind, null) ?: return null)
        val target = engine.scheduleQuickAddTarget(JsonObject(mapOf(
            "personIds" to JsonArray(listOf(JsonPrimitive(userId))),
            "operatives" to rows(everyone.operatives),
            "users" to rows(everyone.users),
            "organizationId" to JsonPrimitive(organizationId),
            "jobCollection" to JsonPrimitive(kind),
        ))) ?: return null
        val locationType = target.value?.takeIf { it.collection == collection }?.locationType ?: return Answered(null)
        val stored = engine.bookingJobCollectionFields(collection, kind, locationType) ?: return null
        // A named place's own name goes with it (web passes `customLocationName: undefined`).
        return Answered(JsonObject(stored + mapOf("locationType" to JsonPrimitive(locationType), "customLocationName" to JsonNull)))
    }

    private fun rows(documents: List<StoredDocument>) = JsonArray(documents.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) })
}

/** The collections a job is in (`worksListMembership`'s kinds). */
internal object BookingMoveKind {
    const val PROJECTS = "projects"
    const val SMALL_WORKS = "smallWorks"
}

/**
 * What a moved booking is checked against: every labour and manager schedule booking on this phone as its reader gave it, the
 * jobs they are on, and the working hours in effect (`payrollPolicyState`, else the day's policy).
 */
data class BookedAlready(
    val labour: List<JsonObject>,
    val schedule: List<JsonObject>,
    val jobs: List<JsonObject>,
    val twinSmallWorks: List<JsonObject>,
    val workingHours: JsonElement,
)

/**
 * The person's other bookings that [request] would overlap, in `bookingClashRowText`'s words ("Already booked · 07:30–16:00 ·
 * J100 High St"): web's `clashRowsFor`. [person] is the leave check's person ([bookingLeavePerson]); their bookings are looked
 * for under every id they go by, and [booking] itself is left out. `bookingRequestClashIds` decides. [Answered.value] null:
 * none. Null: no answer.
 */
internal suspend fun RulebookEngine.clashesOfMove(
    booking: EditableBooking,
    person: JsonObject,
    accounts: JsonObject,
    request: JsonObject,
    booked: BookedAlready,
    timeZone: String,
): Answered<String>? {
    val dayKey = request.text("dayKey") ?: return null
    // A night shift reaches the next morning, so the day before and after are looked at too.
    val fromMs = organizationDayStartMs(addCalendarDayKeys(dayKey, -1) ?: return null, timeZone) ?: return null
    val toMs = organizationDayStartMs(addCalendarDayKeys(dayKey, 2) ?: return null, timeZone) ?: return null
    fun near(rows: List<JsonObject>, collection: String) = rows.mapNotNull { row ->
        (row["dateMs"] as? JsonPrimitive)?.doubleOrNull?.toLong()?.takeIf { it in fromMs until toMs }?.let { ms -> Triple(collection, row, ms) }
    }
    val rows = near(booked.labour, BookingCollection.LABOUR) + near(booked.schedule, BookingCollection.MANAGER_SCHEDULE)
    if (rows.isEmpty()) return Answered(null)

    val linked = (person["operativeIds"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
    val account = person.text("userId")?.let { bookingIdsForPerson(it, accounts) ?: return null }.orEmpty()
    val ids = normalizeDocumentIds(listOfNotNull(person.text("id"), person.text("userId")) + linked + account)?.toSet() ?: return null
    val own = normalizeDocumentIds(listOf(booking.id) + rows.map { it.second.text("id").orEmpty() }) ?: return null
    val owners = normalizeDocumentIds(rows.map { (collection, row) -> row.text(if (collection == BookingCollection.LABOUR) "operativeId" else "userId").orEmpty() }) ?: return null
    val theirs = rows.filterIndexed { n, (collection, _) -> owners[n] in ids && !(collection == booking.collection && own[n + 1] == own[0]) }
    val days = dayKeysInOrganizationZone(theirs.map { DailyOverviewInput.iso(it.third) }, timeZone) ?: return null

    // One id may be a booking in each collection.
    fun key(collection: String, row: JsonObject) = "$collection:${row.text("id")}"
    fun part(row: JsonObject, vararg names: String) = names.mapNotNull { name -> row[name]?.let { name to it } }.toMap()
    val clashing = bookingRequestClashIds(
        request,
        theirs.mapIndexed { n, (collection, row) ->
            JsonObject(part(row, "timeSlot", "workStartTime", "workEndTime", "status") + mapOf("id" to JsonPrimitive(key(collection, row)), "dayKey" to JsonPrimitive(days[n])))
        },
        booked.workingHours,
    )?.toSet() ?: return null
    val said = theirs.zip(days).filter { (row, _) -> key(row.first, row.second) in clashing }.map { (entry, day) ->
        val (collection, row) = entry
        val jobId = bookingJobId(bookingPermissionRef(collection, row)) ?: return null
        val job = jobId.value?.let { (jobOfBooking(row, it, booked.jobs, booked.twinSmallWorks) ?: return null).value }
        JsonObject(buildMap {
            put("dayKey", JsonPrimitive(day))
            putAll(part(row, "timeSlot", "workStartTime", "workEndTime", "isBreakRemoved", "locationType", "customLocationName"))
            if (job != null) put("job", JsonObject(mapOf("jobNumber" to (job["jobNumber"] ?: JsonNull), "siteName" to (job["siteName"] ?: JsonNull))))
        })
    }
    return if (said.isEmpty()) Answered(null) else Answered((bookingClashRowText(said, booked.workingHours) ?: return null).detail)
}
