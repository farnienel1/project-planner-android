package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.data.offline.SyncSummaryBooking
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.bookingBreakDeductionText
import us.projectplanner.android.rulebook.bookingIdsForAccount
import us.projectplanner.android.rulebook.bookingOccupiesDay
import us.projectplanner.android.rulebook.canDeleteBooking
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.isBookablePeople
import us.projectplanner.android.rulebook.listedCurrentLabourPeople
import us.projectplanner.android.rulebook.normalizeDocumentId
import us.projectplanner.android.rulebook.permissionLevelOf
import us.projectplanner.android.rulebook.personDedupeKeys
import us.projectplanner.android.rulebook.personSignUpPendingEach
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.userLevelLabel
import us.projectplanner.android.rulebook.weekendBookingNotes

/**
 * One person the Schedule booking wizard offers (iOS `ScheduleBookablePerson`).
 *
 * @property key `personDedupeKey`: one row per email, else per id (RULEBOOK §11).
 * @property personId the id the request is filed under before `bookingPersonIdForWrite` (the catalogue row's id, or the
 *   account's id for a person with no catalogue row).
 * @property personIds every id their bookings may be stored under (`bookingIdsForAccount` plus [personId]).
 * @property role `userLevelLabel` of their account ("Admin", "Manager", "Operative"); "Operative" with no account (iOS).
 * @property trade the catalogue row's trade as stored (display only), or null.
 * @property onJob they have a booking on this job that holds its day (the "On this job" filter).
 */
data class SchedulablePerson(
    val key: String,
    val personId: String,
    val personIds: List<String>,
    val name: String,
    val email: String?,
    val role: String,
    val trade: String?,
    val onJob: Boolean,
)

/** Everything the wizard reads, as last loaded. */
data class ScheduleBookingSnapshot(
    /** `parseJobDocument`'s row. */
    val job: JsonObject,
    /** `projects` or `smallWorks`. */
    val jobCollection: String,
    val todayKey: String,
    val now: Long,
    val organization: JsonObject,
    val users: List<JsonObject>,
    val operatives: List<JsonObject>,
    val managers: List<JsonObject>,
    val jobs: List<JsonObject>,
    val labour: Live.Rows,
    val schedule: Live.Rows,
    val leave: List<JsonObject>,
    /** The stored `users` and `operatives` documents (`bookingPersonIdForWrite`'s context). */
    val storedUsers: List<StoredDocument>,
    val storedOperatives: List<StoredDocument>,
    /** The read plans' viewer (`canDeleteBooking`); null while it loads (nothing may then be replaced). */
    val viewer: JsonObject?,
    /** The region's bank holidays for this year and next (the quick-select chips skip them). */
    val bankHolidays: BankHolidayYears,
    val people: List<SchedulablePerson>,
    val fromCache: Boolean,
    val failedSources: Int,
)

sealed interface ScheduleBookingState {
    data object Loading : ScheduleBookingState
    data object RulesUnavailable : ScheduleBookingState
    data object NotFound : ScheduleBookingState
    data class Ready(val snapshot: ScheduleBookingSnapshot) : ScheduleBookingState
}

/** What the booker picked: the organisation days, the people and the hours (one slot for everyone, iOS shared choice). */
data class ScheduleBookingSelection(
    val dayKeys: List<String>,
    val people: List<SchedulablePerson>,
    /** `BOOKING_TIME_SLOTS` value: `AM`, `PM`, `FULL DAY` (custom hours: not built yet, see the S5 PR). */
    val timeSlot: String,
)

/**
 * One day's figures for the chosen slot (`ScheduleSources.price`): paid hours, the label, the times, and the unpaid
 * break line (`bookingBreakDeductionText`; null when none applies).
 */
data class ScheduleDayHours(
    val dayKey: String,
    val paidHours: Double,
    val label: String,
    val start: String?,
    val end: String?,
    val breakText: String? = null,
)

/** What the Schedule booking wizard reads (a fake in its tests). [ScheduleBookingData] is the app's. */
interface ScheduleBookingSource {
    fun state(): Flow<ScheduleBookingState>

    /** The slot priced on each day. Null: no answer. */
    suspend fun hours(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>, timeSlot: String): List<ScheduleDayHours>?

    /** `weekendBookingNotes` for the days. Null: no answer. */
    suspend fun weekendNotes(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>): List<String>?

    /** The save plan's input. Null: no answer. */
    suspend fun input(
        snapshot: ScheduleBookingSnapshot,
        session: Session,
        selection: ScheduleBookingSelection,
        decisions: Map<String, String>,
        saver: BookingSaving,
    ): BookingSaveInput?
}

/**
 * The Schedule booking wizard's data (slice S5; iOS `ScheduleOperativeView` and `SelectOperativesView` with their stores):
 * the job, the organisation's people, their bookings and leave, and the request the save plan is asked about.
 *
 * Every rule is the rulebook's: who is offered (`listedCurrentLabourPeople`, `isBookablePerson`, `personSignUpPending`,
 * `personDedupeKey`, `permissionLevelOf`, `userLevelLabel`, `bookingIdsForAccount`), the days a stored booking falls on
 * (`ScheduleSources.onDays`, `dayKeyInOrganizationZone`), who may replace it (`canDeleteBooking`), the hours
 * (`payrollHoursResult` through `ScheduleSources.price`). The order of the list is iOS's
 * (`ScheduleBookablePersonBuilder.build`: active catalogue rows by name, then managers); a packed `schedulablePeople`
 * rule is web proposal (S5 PR), web `buildSchedulablePeople` being app code too.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleBookingData(
    private val engine: RulebookEngine,
    private val sources: ScheduleSources,
    bankHolidays: BankHolidays,
    private val jobId: String,
    /** `projects` or `smallWorks`. */
    private val jobCollection: String,
    /** The stored `users` documents (`PlannedListener.listenUsers`). */
    private val storedUsers: Flow<List<StoredDocument>> =
        sources.listener.listenUsers(sources.session.organizationId).map { it.documents }.distinctUntilChanged(),
) : ScheduleBookingSource {
    private val org = sources.org
    private val zone get() = sources.zone
    private val holidayYears = MutableStateFlow<Set<Int>>(emptySet())
    private val holidays: Flow<BankHolidayYears> =
        bankHolidays.watch(sources.organizationDocument.map { (it as? Live.Rows)?.items?.firstOrNull() }, holidayYears)

    override fun state(): Flow<ScheduleBookingState> {
        val inputs: List<Flow<Any?>> = listOf(
            sources.organizationDocument, org.users, org.operatives, org.managers, org.bookings, org.managerBookings,
            org.leave, org.jobs, sources.midnight, holidays, org.viewer, storedUsers,
        )
        return combine(inputs) { it.toList() }
            .mapLatest { values -> build(jobId, jobCollection, values) }
            .distinctUntilChanged()
    }

    private var peopleCache: Pair<List<Any>, List<SchedulablePerson>>? = null

    @Suppress("UNCHECKED_CAST")
    private suspend fun build(jobId: String, jobCollection: String, values: List<Any?>): ScheduleBookingState {
        val lists = values.subList(0, 8).map { it as Live? }
        val now = values[8] as Long
        val years = values[9] as BankHolidayYears
        val viewer = (values[10] as? ViewerState.Ready)?.viewer?.viewer
        val stored = values[11] as List<StoredDocument>
        val unavailable = ScheduleBookingState.RulesUnavailable
        if (lists.any { it is Live.RulesUnavailable } || years.rulesUnavailable) return unavailable
        val rows = ScheduleSources.ready(*lists.toTypedArray()) ?: return ScheduleBookingState.Loading
        val orgDoc = rows[0]; val users = rows[1]; val operatives = rows[2]; val managers = rows[3]
        val labour = rows[4]; val schedule = rows[5]; val leave = rows[6]; val jobs = rows[7]
        val orgData = orgDoc.items.firstOrNull()
            ?: return if (ScheduleSources.organizationDocumentMissing(orgDoc)) unavailable else ScheduleBookingState.Loading
        val job = jobs.items.firstOrNull { sources.sameId(it.text("id"), jobId) ?: return unavailable } ?: return ScheduleBookingState.NotFound
        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now), zone) ?: return unavailable
        // This year's and next year's bank holidays: the chips can run past the new year.
        val year = today.take(4).toIntOrNull() ?: return unavailable
        holidayYears.update { it + setOf(year, year + 1) }
        val key = listOf<Any>(users.items, operatives.items, labour.items, jobId)
        val people = peopleCache?.takeIf { it.first == key }?.second
            ?: (engine.schedulablePeople(users.items, operatives.items, labour.items, jobId) ?: return unavailable).also { peopleCache = key to it }
        return ScheduleBookingState.Ready(ScheduleBookingSnapshot(
            job = job,
            jobCollection = jobCollection,
            todayKey = today,
            now = now,
            organization = orgData,
            users = users.items,
            operatives = operatives.items,
            managers = managers.items,
            jobs = jobs.items,
            labour = labour,
            schedule = schedule,
            leave = leave.items,
            storedUsers = stored,
            storedOperatives = operatives.stored,
            viewer = viewer,
            bankHolidays = years,
            people = people,
            fromCache = rows.any { it.fromCache },
            failedSources = rows.sumOf { it.failedSources },
        ))
    }

    /**
     * The organisation's working-hours state for each of [dayKeys] (`dailyOverviewSettings`): `payrollPolicy` and
     * `payrollPolicyState` by day. Null: no answer.
     */
    suspend fun settings(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>): Map<String, JsonObject>? =
        sources.settings(snapshot.organization, dayKeys, snapshot.now)

    /** The chosen slot priced on each day under that day's working hours (`ScheduleSources.price`). Null: no answer. */
    override suspend fun hours(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>, timeSlot: String): List<ScheduleDayHours>? {
        if (dayKeys.isEmpty()) return emptyList()
        val settings = settings(snapshot, dayKeys) ?: return null
        val booking = JsonObject(mapOf("timeSlot" to JsonPrimitive(timeSlot), "isBreakRemoved" to JsonPrimitive(false)))
        return dayKeys.map { day ->
            val policy = settings.getValue(day)["payrollPolicy"] ?: JsonNull
            val priced = sources.price(booking, day, policy) ?: return null
            val paid = (priced.result["totalPaidHours"] as? JsonPrimitive)?.doubleOrNull ?: return null
            val breakText = (engine.bookingBreakDeductionText(policy, day, booking, zone) ?: return null).value
            ScheduleDayHours(day, paid, priced.hoursLabel, priced.start, priced.end, breakText?.ifBlank { null })
        }
    }

    /** `weekendBookingNotes(policyState, dayKeys, zone)` under the first day's working-hours state. */
    override suspend fun weekendNotes(snapshot: ScheduleBookingSnapshot, dayKeys: List<String>): List<String>? {
        if (dayKeys.isEmpty()) return emptyList()
        val settings = settings(snapshot, dayKeys) ?: return null
        return engine.weekendBookingNotes(settings.getValue(dayKeys.min())["payrollPolicyState"] ?: JsonNull, dayKeys, zone)
    }

    /**
     * The save plan's input for [selection] (iOS `proceedWithBooking`'s requests, all in the labour `bookings` collection
     * on this job): one request per person and day ([requestId]), the stored labour and manager schedule bookings of
     * those people from the day before the first to the day after the last (overnight bookings), each with
     * `canDeleteBooking`, the leave, the booker, `bookingPersonIdForWrite`'s context and the notices' context.
     * Null: no rulebook answer.
     */
    override suspend fun input(
        snapshot: ScheduleBookingSnapshot,
        session: Session,
        selection: ScheduleBookingSelection,
        decisions: Map<String, String>,
        saver: BookingSaving,
    ): BookingSaveInput? {
        val days = selection.dayKeys.sorted()
        if (days.isEmpty() || selection.people.isEmpty()) return null
        val settings = settings(snapshot, days) ?: return null
        val place = listOf(snapshot.job.text("jobNumber").orEmpty(), snapshot.job.text("siteName").orEmpty()).filter(String::isNotBlank).joinToString(" ")
        val hours = hours(snapshot, days, selection.timeSlot) ?: return null
        val timesByDay = hours.associateBy { it.dayKey }
        val jobId = snapshot.job.text("id") ?: return null
        val requests = selection.people.flatMap { person ->
            days.map { day ->
                BookingSaveRequest(
                    requestId = requestId(person.key, day),
                    collection = BookingCollection.LABOUR,
                    personId = person.personId,
                    personIds = person.personIds,
                    personName = person.name,
                    dayKey = day,
                    timeSlot = selection.timeSlot,
                    locationId = jobId,
                    jobCollection = snapshot.jobCollection,
                    summary = SyncSummaryBooking(day, place, timesByDay[day]?.start, timesByDay[day]?.end, selection.timeSlot),
                )
            }
        }
        val from = engine.addCalendarDayKeys(days.first(), -1) ?: return null
        val to = engine.addCalendarDayKeys(days.last(), 1) ?: return null
        val ids = selection.people.flatMap { it.personIds }.distinct()
        val existing = ArrayList<BookingSaveExisting>()
        for ((collection, live, personField) in listOf(
            Triple(BookingCollection.LABOUR, snapshot.labour, "operativeId"),
            Triple(BookingCollection.MANAGER_SCHEDULE, snapshot.schedule, "userId"),
        )) {
            val storedById = live.stored.associate { it.id to it.data }
            for (row in sources.onDays(live.items, from, to) ?: return null) {
                if (!(sources.idIn(row.text(personField), ids) ?: return null)) continue
                val id = row.text("id") ?: continue
                val stored = storedById[id] ?: continue
                val mayDelete = snapshot.viewer?.let { viewer ->
                    val bookingJob = sources.jobIdOf(row, collection)?.value
                    val job = bookingJob?.let { b -> snapshot.jobs.firstOrNull { sources.sameId(it.text("id"), b) == true } }
                    engine.canDeleteBooking(viewer, JsonObject(row + ("collection" to JsonPrimitive(collection))), job, snapshot.managers) ?: return null
                } ?: false
                existing += saver.existing(collection, id, stored, mayDelete, zone) ?: continue
            }
        }
        val roster = snapshot.users.map { u ->
            JsonObject(mapOf(
                "id" to (u["id"] ?: JsonNull), "email" to (u["email"] ?: JsonNull),
                "formerUserIds" to (u["formerUserIds"] ?: JsonArray(emptyList())),
                "sameEmailUserIds" to (u["sameEmailUserIds"] ?: JsonArray(emptyList())),
            ))
        } + snapshot.operatives.map { JsonObject(mapOf("id" to (it["id"] ?: JsonNull), "email" to (it["email"] ?: JsonNull))) }
        fun documents(list: List<StoredDocument>) = JsonArray(list.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "data" to it.data)) })
        return BookingSaveInput(
            requests = requests,
            existing = existing,
            decisions = decisions,
            booker = session.user,
            holidays = snapshot.leave,
            roster = roster,
            day = settings.getValue(days.first())["payrollPolicyState"] as? JsonObject,
            notices = BookingSaveNoticeContext(snapshot.users, snapshot.operatives, snapshot.job, snapshot.jobCollection),
            personContext = JsonObject(mapOf(
                "organizationId" to JsonPrimitive(session.organizationId),
                "operatives" to documents(snapshot.storedOperatives),
                "users" to documents(snapshot.storedUsers),
                "matchUsersByEmail" to JsonPrimitive(true),
            )),
            people = BookingSavePeople(snapshot.users, snapshot.operatives),
        )
    }

    companion object {
        /** iOS's role for a catalogue row with no account (`ScheduleBookablePersonBuilder`). Display only. */
        const val OPERATIVE = "Operative"

        /** The request id of [personKey] on [dayKey]: the plan returns it unchanged. */
        fun requestId(personKey: String, dayKey: String) = "$personKey|$dayKey"
    }
}

/**
 * iOS `ScheduleBookablePersonBuilder.build` with every decision the rulebook's: the catalogue rows and accounts the
 * lists show (`listedCurrentLabourPeople`), a catalogue row on a pending invite's key left out unless a signed-up
 * account shares it, accounts offered only when `isBookablePerson`, one row per `personDedupeKey`, operatives
 * (`permissionLevelOf` "operative") with no catalogue row added under their account id, then managers and admins.
 * Catalogue rows are offered when `isBookablePerson` (active, not a deleted profile).
 */
internal suspend fun RulebookEngine.schedulablePeople(users: List<JsonObject>, operatives: List<JsonObject>, labour: List<JsonObject>, jobId: String): List<SchedulablePerson>? {
    val engine = this
    val listedOps = engine.listedCurrentLabourPeople(operatives) ?: return null
    val listedUsers = engine.listedCurrentLabourPeople(users) ?: return null
    val opKeys = engine.personDedupeKeys(listedOps) ?: return null
    val userKeys = engine.personDedupeKeys(listedUsers) ?: return null
    val pending = engine.personSignUpPendingEach(listedUsers) ?: return null
    val bookable = engine.isBookablePeople(listedUsers) ?: return null
    val bookableOps = engine.isBookablePeople(listedOps) ?: return null
    val levels = listedUsers.map { engine.permissionLevelOf(it) ?: return null }
    val labels = listedUsers.map { engine.userLevelLabel(it) ?: return null }
    val acceptedKeys = userKeys.filterIndexed { i, k -> !pending[i] && k.isNotEmpty() }.toSet()
    val pendingOnly = userKeys.filterIndexed { i, k -> pending[i] && k.isNotEmpty() && k !in acceptedKeys }.toSet()
    val operativesJson = JsonArray(operatives)

    // Who has a booking holding its day on this job (iOS `pastOperativeIds`).
    val jobKey = engine.normalizeDocumentId(jobId) ?: return null
    val onJobIds = HashSet<String>()
    for (b in labour) {
        if (engine.bookingOccupiesDay(b["status"]) != true) continue
        val project = b.text("projectId") ?: continue
        if (engine.normalizeDocumentId(project) != jobKey) continue
        b.text("operativeId")?.let { id -> engine.normalizeDocumentId(id)?.let(onJobIds::add) }
    }

    val out = ArrayList<SchedulablePerson>()
    val seen = HashSet<String>()
    suspend fun add(key: String, personId: String, user: JsonObject?, name: String, email: String?, role: String, trade: String?): Boolean {
        if (key.isEmpty() || !seen.add(key)) return true
        val ids = LinkedHashSet<String>()
        ids += personId
        if (user != null) ids += engine.bookingIdsForAccount(user, operativesJson) ?: return false
        val normalized = ids.map { engine.normalizeDocumentId(it) ?: return false }
        out += SchedulablePerson(key, personId, ids.toList(), name, email, role, trade, normalized.any { it in onJobIds })
        return true
    }
    fun accepted(i: Int) = !pending[i]

    // Active catalogue rows by name (iOS `activeOps.sorted`), each with the signed-up account that shares its key.
    val ops = listedOps.indices.filter { i -> opKeys[i] !in pendingOnly && bookableOps[i] }.sortedBy { listedOps[it].text("name").orEmpty().lowercase() }
    for (i in ops) {
        val op = listedOps[i]
        val id = op.text("id") ?: continue
        val u = listedUsers.indices.firstOrNull { j -> accepted(j) && userKeys[j].isNotEmpty() && userKeys[j] == opKeys[i] }
            ?: listedUsers.indices.firstOrNull { j -> accepted(j) && sameDocument(listedUsers[j].text("id"), op.text("linkedUserId")) }
        val name = op.text("name")?.ifBlank { null } ?: op.text("email").orEmpty()
        val trade = op.text("tradeTypeCustom")?.ifBlank { null } ?: op.text("tradeTypePreset")?.ifBlank { null }
        if (!add(opKeys[i], id, u?.let { listedUsers[it] }, name, op.text("email"), u?.let { labels[it] } ?: ScheduleBookingData.OPERATIVE, trade)) return null
    }
    // Signed-up operatives with no catalogue row, then managers and admins, under their account id.
    for (pass in 0..1) for (j in listedUsers.indices) {
        if (!bookable[j]) continue
        val operative = levels[j] == "operative"
        if ((pass == 0) != operative) continue
        val u = listedUsers[j]
        val id = u.text("id") ?: continue
        val name = u.text("displayName")?.ifBlank { null } ?: u.text("email").orEmpty()
        if (!add(userKeys[j], id, u, name, u.text("email"), labels[j], null)) return null
    }
    return out
}

/** Both ids name the same document (`normalizeDocumentId`); false when either is blank or there is no answer. */
private suspend fun RulebookEngine.sameDocument(a: String?, b: String?): Boolean {
    if (a.isNullOrBlank() || b.isNullOrBlank()) return false
    val left = normalizeDocumentId(a) ?: return false
    return left.isNotEmpty() && left == normalizeDocumentId(b)
}
