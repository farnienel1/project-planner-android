package us.projectplanner.android.rulebook

import android.util.Log
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import java.util.IdentityHashMap

/*
 * Typed calls for what the organisation's data is read from (rulebook §17 "Reads are enforced", §9, §27): who the
 * viewer is, which Firestore queries they may run, how far back bookings are downloaded, and the readers that turn each
 * stored document into the shape every app uses. Each names the iOS wrapper it mirrors. Nothing is decided here.
 *
 * A null answer means the engine had no answer: the caller reads nothing and the screen says "Couldn't load the rules —
 * try again". It never falls back to a whole collection or a guessed list (iOS does in places; Android does not).
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun str(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun strings(values: List<String>): JsonArray = JsonArray(values.map(::JsonPrimitive))

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.asStrings(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

// MARK: - The viewer (rulebook §2, §11, §17)

/**
 * `taskViewerRole(user)`: the staff role from the person's level (`permissionLevelOf`), as `{ isSuperAdmin, isAdmin,
 * isManager, isOperativeMode }`. [user] is the raw `users/{uid}` document.
 *
 * Web (`lib/permissions.ts staffAccountRole`) and iOS (`UserStore.staffAccountRole`) each build this role in their own
 * code, from slightly different flags; until 1.172.0 this was the only builder in the rulebook, so Android uses it (proposal
 * P15). [staffAccountRoleOf] is theirs. The two differ for a manager who works as an operative.
 */
suspend fun RulebookEngine.taskViewerRole(user: JsonObject): JsonObject? =
    call("taskViewerRole", args(user)).valueOrNull() as? JsonObject

/**
 * `staffAccountRoleOf(user)` (1.172.0, §35, P775): the same four flags, each read on its own: a manager who works as an
 * operative can be both `isManager` and `isOperativeMode`, where [taskViewerRole] says an operative only. [user] is the raw
 * `users/{uid}` document. iOS: `UserStore.staffAccountRole(for:)`.
 */
suspend fun RulebookEngine.staffAccountRoleOf(user: JsonObject): JsonObject? =
    call("staffAccountRoleOf", args(user)).valueOrNull() as? JsonObject

/**
 * `effectivePermissions(user)`: every permission toggle in effect. [level]: the one they have where [user]'s own flags are not
 * the ones that count (their membership of another company); null: by [user]. iOS: `AppUser.effectivePermissions`.
 */
suspend fun RulebookEngine.effectivePermissions(user: JsonObject, level: String? = null): JsonObject? =
    call("effectivePermissions", if (level == null) args(user) else args(user, JsonPrimitive(level))).valueOrNull() as? JsonObject

/**
 * `personIdSet(person, roster)`: every id the person goes by (own, former invite ids, same-email ids and the roster
 * rows that are them). iOS: `CanonicalBusinessEngine.personIdSet`.
 */
suspend fun RulebookEngine.personIdSet(person: JsonObject, roster: JsonArray): List<String>? =
    call("personIdSet", args(person, roster)).valueOrNull().asStrings()

/**
 * `bookingIdsForAccount(account, operatives)`: the ids the signed-in account's own bookings and leave may be stored
 * under. [account] is `{ id, email, formerIds, aliasIds }`; [operatives] are `{ id, email }` rows.
 * iOS: `CanonicalBusinessEngine.bookingIdsForAccount` (iOS falls back to its own list without an answer; Android doesn't).
 */
suspend fun RulebookEngine.bookingIdsForAccount(account: JsonObject, operatives: JsonArray): List<String>? =
    call("bookingIdsForAccount", args(account, operatives)).valueOrNull().asStrings()

/**
 * `ownReadIdsForAccount(account, operatives, { organizationId, ownReadsOnly })` (1.170.0, P727): the ids a query for the
 * person's own records asks for in the open company [organizationId]. [account] is [bookingIdsForAccount]'s with
 * `homeOrganizationId`, the company stored on their users document. [ownReadsOnly] is the switch that governs the read:
 * `enforcedReads` for bookings, `operativeOwnLeave` for leave. Rows already read are matched by [bookingIdsForAccount].
 * iOS has no wrapper yet: `JobAccessContext.recomputeOwnBookingIds` still asks for `bookingIdsForAccount`.
 */
suspend fun RulebookEngine.ownReadIdsForAccount(
    account: JsonObject,
    operatives: JsonArray,
    organizationId: String,
    ownReadsOnly: Boolean,
): List<String>? {
    val read = JsonObject(mapOf("organizationId" to JsonPrimitive(organizationId), "ownReadsOnly" to JsonPrimitive(ownReadsOnly)))
    return call("ownReadIdsForAccount", args(account, operatives, read)).valueOrNull().asStrings()
}

/**
 * `formerLoginReadIds(account, operatives, { organizationId, ownReadsOnly })` (1.194.0, §17 point 93): the logins the person had
 * before that [ownReadIdsForAccount] leaves out in the open company, asked with the same words. Each is a read of its own that the
 * security rules may refuse ([bookingQueryPlan]'s `formerLoginIds`). None at home. iOS has no wrapper yet (its first update after launch).
 */
suspend fun RulebookEngine.formerLoginReadIds(
    account: JsonObject,
    operatives: JsonArray,
    organizationId: String,
    ownReadsOnly: Boolean,
): List<String>? {
    val read = JsonObject(mapOf("organizationId" to JsonPrimitive(organizationId), "ownReadsOnly" to JsonPrimitive(ownReadsOnly)))
    return call("formerLoginReadIds", args(account, operatives, read)).valueOrNull().asStrings()
}

/** [bookingIdsForAccount] for each of [accounts], in order (every call carries the operatives: [tripSizeCarrying]). Null when any had no answer. */
suspend fun RulebookEngine.bookingIdsForAccounts(accounts: List<JsonObject>, operatives: JsonArray): List<List<String>>? {
    if (accounts.isEmpty()) return emptyList()
    return batchInTrips(accounts.map { RuleCall("bookingIdsForAccount", args(it, operatives)) }, TripSize.carrying(operatives))
        .map { it.valueOrNull().asStrings() ?: return null }
}

// MARK: - Security switches (rulebook §17, platformConfig/app)

/** `securitySwitchOn(config, organizationId, name)`. iOS: `SecuritySwitchContext.switches`. */
suspend fun RulebookEngine.securitySwitchOn(config: JsonObject?, organizationId: String, name: String): Boolean? =
    call("securitySwitchOn", args(config ?: JsonNull, JsonPrimitive(organizationId), JsonPrimitive(name)))
        .valueOrNull().asBool()

/** `operativeOwnLeaveEnabled(config, organizationId)`. iOS: `SecuritySwitchContext.operativeOwnLeaveEnabled`. */
suspend fun RulebookEngine.operativeOwnLeaveEnabled(config: JsonObject?, organizationId: String): Boolean? =
    call("operativeOwnLeaveEnabled", args(config ?: JsonNull, JsonPrimitive(organizationId))).valueOrNull().asBool()

// MARK: - Query plans (rulebook §17)

/**
 * One Firestore read a plan names, in the plan's own words. Turning it into a Firestore query is plumbing in core/data.
 */
sealed interface PlannedQuery {
    val collection: String

    /** The whole collection. */
    data class All(override val collection: String) : PlannedQuery

    /** Single documents by id (an operative's jobs). */
    data class Documents(override val collection: String, val ids: List<String>) : PlannedQuery

    /**
     * `field in values` (or `==` when [op] is "=="; `field != null` when it is "!=", with no [values]), all of them or only
     * the [newest].
     *
     * [skipRefused]: a list read under many ids where the security rules may refuse some (an old login whose people
     * record is gone). When they refuse the whole read, each value is asked on its own and only the refused ones are left
     * out, named in `PlannedRows.skipped` (web `queryIdsSkippingRefused`). Never set where the answer is signed or paid
     * from: a refused read there must stay a failed one. The exceptions are the rulebook's own, where a refusal means none
     * ([bookingQueryPlan]): an operative's days from when they were a manager (1.183.0), and a login from before in another
     * company, which the plan itself marks `mayBeRefused` (1.194.0); and a person's own sheets and claims under another id
     * than their users id, as the website and the iPhone read them (`PayData.underEveryId`). Not used together with [newest].
     *
     * With [op] [ID_STARTS_WITH] ([field] is then [DOCUMENT_ID]): the documents whose own id starts with one of the values.
     */
    data class Where(
        override val collection: String,
        val field: String,
        val op: String,
        val values: List<String>,
        val newest: Newest? = null,
        val skipRefused: Boolean = false,
    ) : PlannedQuery

    /** Only the [limit] newest rows by the stored moment [field], newest first (the inbox: RULEBOOK §1 "newest 150 rows"). */
    data class Newest(val field: String, val limit: Int)

    /** `a in [...] OR b in [...]` (own leave). Parts with no values are left out by the caller. */
    data class AnyOf(override val collection: String, val parts: List<Pair<String, List<String>>>) : PlannedQuery

    companion object {
        /** The [Where.op] of a read by the start of the document's id. No rulebook plan names it. */
        const val ID_STARTS_WITH = "idStartsWith"

        /** The document's own id, as a [Where.field]. */
        const val DOCUMENT_ID = "__name__"
    }
}

/** What an own read of only the newest rows adds to a plan's entry. */
private val NEWEST_KEYS = listOf("orderBy", "direction", "limit")

/** Reads the `queries` of a plan. Null when any entry has a shape this app doesn't know: read nothing, never guess. */
internal fun plannedQueries(plan: JsonElement?): List<PlannedQuery>? {
    val queries = (plan as? JsonObject)?.get("queries") as? JsonArray ?: return null
    return queries.map { raw ->
        val q = raw as? JsonObject ?: return null
        val collection = q["collection"].asText() ?: return null
        when (q["kind"].asText()) {
            "all" -> PlannedQuery.All(collection)
            "documents" -> PlannedQuery.Documents(collection, q["ids"].asStrings() ?: return null)
            "own" -> {
                val anyOf = q["anyOf"] as? JsonArray
                if (anyOf != null) {
                    PlannedQuery.AnyOf(collection, anyOf.map { part ->
                        val p = part as? JsonObject ?: return null
                        if (p["op"].asText() != "in") return null
                        (p["field"].asText() ?: return null) to (p["values"].asStrings() ?: return null)
                    })
                } else {
                    val op = q["op"].asText() ?: return null
                    if (op != "in" && op != "==") return null
                    // Only the newest rows (`notificationInboxQueryPlan`): newest first and a count, or a shape not known here.
                    val newest = if (NEWEST_KEYS.none { it in q }) null else {
                        if (q["direction"].asText() != "desc") return null
                        val limit = (q["limit"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toInt()?.takeIf { it > 0 } ?: return null
                        PlannedQuery.Newest(q["orderBy"].asText() ?: return null, limit)
                    }
                    val refusable = (q["mayBeRefused"] as? JsonPrimitive)?.booleanOrNull == true
                    PlannedQuery.Where(collection, q["field"].asText() ?: return null, op, q["values"].asStrings() ?: return null, newest, skipRefused = refusable)
                }
            }
            else -> return null
        }
    }
}

/**
 * `notificationInboxQueryPlan(uid)` (1.170.0, P718): the signed-in person's newest notifications, how many of them and in
 * which order. iOS: its own number in Swift (`NotificationService.startNotificationsListenerIfNeeded`).
 */
suspend fun RulebookEngine.notificationInboxQueryPlan(uid: String): List<PlannedQuery>? =
    plannedQueries(call("notificationInboxQueryPlan", args(JsonPrimitive(uid))).valueOrNull())

/**
 * `jobQueryPlan(viewer, { documentIds, enforced })`: the job reads (`projects`, `smallWorks`). [documentIds] are the
 * job ids an operative reads by: their own bookings', tasks' and deadlines' ([operativeJobIds]); staff read every job
 * whatever is given. iOS: `FirebaseBackend.jobReadSources`.
 */
suspend fun RulebookEngine.jobQueryPlan(viewer: JsonObject, documentIds: List<String>, enforced: Boolean): List<PlannedQuery>? =
    plannedQueries(
        call(
            "jobQueryPlan",
            args(viewer, JsonObject(mapOf("documentIds" to strings(documentIds), "enforced" to JsonPrimitive(enforced)))),
        ).valueOrNull(),
    )

/**
 * `bookingQueryPlan(viewer, visibleJobIds, { ownBookingIds, ownManagerBookingIds, formerLoginIds, enforced })`: the reads of `bookings`,
 * `managerSiteBookings` and `subcontractorBookings`. iOS: `FirebaseBackend.bookingReadSources` (which passes
 * `ownBookingIds` only when it has some; so does this).
 *
 * [ownManagerBookingIds] (1.183.0, §17): whoever does not read every booking then also reads the manager site bookings under
 * these ids, their days from when they were a manager; an empty list still asks under their login. Null: no such read, as
 * before. The security rules refuse that read until the ones of 1.183.0 are published, and a refusal means none, never a
 * failed read (web marks it `optional`): the query comes back with [PlannedQuery.Where.skipRefused]. Any other error is a
 * failed read as ever. iOS has no `ownManagerBookingIds` yet.
 *
 * [formerLoginIds] ([formerLoginReadIds], 1.194.0): their own labour bookings under a login from before in another company,
 * one read for each id, never together with another id. The plan marks them `mayBeRefused`: a refusal means none here too.
 */
suspend fun RulebookEngine.bookingQueryPlan(
    viewer: JsonObject,
    ownBookingIds: List<String>,
    enforced: Boolean,
    ownManagerBookingIds: List<String>? = null,
    formerLoginIds: List<String> = emptyList(),
): List<PlannedQuery>? {
    val options = buildMap {
        if (ownBookingIds.isNotEmpty()) put("ownBookingIds", strings(ownBookingIds))
        ownManagerBookingIds?.let { put("ownManagerBookingIds", strings(it)) }
        if (formerLoginIds.isNotEmpty()) put("formerLoginIds", strings(formerLoginIds))
        put("enforced", JsonPrimitive(enforced))
    }
    return plannedQueries(call("bookingQueryPlan", args(viewer, JsonArray(emptyList()), JsonObject(options))).valueOrNull())
        ?.map { if (it is PlannedQuery.Where && it.collection == MANAGER_SITE_BOOKINGS) it.copy(skipRefused = true) else it }
}

/** The manager site bookings' collection, as the plan names it. */
private const val MANAGER_SITE_BOOKINGS = "managerSiteBookings"

/** `leaveQueryPlan`'s answer. [readsEveryLeave]: the queries read the whole company's leave, not only the viewer's own. */
data class LeaveReadPlan(val queries: List<PlannedQuery>, val readsEveryLeave: Boolean)

/**
 * `leaveQueryPlan(viewer, { ownIds, email, operativeOwnLeave })`: the `holidayBookings` reads.
 * iOS: `FirebaseBackend.leaveReadDecision` / `LeaveReadDecision.decide`.
 */
suspend fun RulebookEngine.leaveQueryPlan(
    viewer: JsonObject,
    ownIds: List<String>,
    email: String?,
    operativeOwnLeave: Boolean,
): LeaveReadPlan? {
    val plan = call(
        "leaveQueryPlan",
        args(viewer, JsonObject(mapOf(
            "ownIds" to strings(ownIds),
            "email" to str(email),
            "operativeOwnLeave" to JsonPrimitive(operativeOwnLeave),
        ))),
    ).valueOrNull()
    val every = ((plan as? JsonObject)?.get("readsEveryLeave") as? JsonPrimitive)?.booleanOrNull ?: return null
    return LeaveReadPlan(plannedQueries(plan) ?: return null, every)
}

// MARK: - How far back bookings are downloaded (rulebook §1)

/** [startDayKey] null means the whole collection. [reload]: the download must restart from an earlier day. */
data class BookingLoadStart(val startDayKey: String?, val reload: Boolean)

/**
 * `bookingLoadStart({ loadedFromDayKey, neededDayKeys, fullHistory })`. [fullHistory]: a history screen is open, which
 * asks for the full archive (RULEBOOK §1): the answer is the whole collection. iOS:
 * `CanonicalBusinessEngine.bookingLoadStart`.
 */
suspend fun RulebookEngine.bookingLoadStart(loadedFromDayKey: String?, neededDayKeys: List<String>, fullHistory: Boolean = false): BookingLoadStart? {
    val row = call(
        "bookingLoadStart",
        args(JsonObject(buildMap {
            put("loadedFromDayKey", str(loadedFromDayKey))
            put("neededDayKeys", strings(neededDayKeys))
            if (fullHistory) put("fullHistory", JsonPrimitive(true))
        })),
        memo = true,
    ).valueOrNull() as? JsonObject ?: return null
    val start = row["startDayKey"]
    val startKey = if (start == null || start is JsonNull) null else start.asText() ?: return null
    return BookingLoadStart(startKey, row["reload"].asBool() ?: return null)
}

/** `dayKeyInOrganizationZone(iso, zone)`: the organisation's day for a moment. iOS: same name. */
suspend fun RulebookEngine.dayKeyInOrganizationZone(isoInstant: String, timeZone: String): String? =
    call("dayKeyInOrganizationZone", args(JsonPrimitive(isoInstant), JsonPrimitive(timeZone))).valueOrNull().asText()

/** `organizationDayStartMs(dayKey, zone)`: the moment the organisation's day starts. iOS: `date(fromDayKey:)`. */
suspend fun RulebookEngine.organizationDayStartMs(dayKey: String, timeZone: String): Long? =
    (call("organizationDayStartMs", args(JsonPrimitive(dayKey), JsonPrimitive(timeZone)), memo = true).valueOrNull() as? JsonPrimitive)
        ?.takeUnless { it.isString }?.doubleOrNull?.toLong()

// MARK: - Document readers (rulebook §27: every app reads a stored document the same way)

/** Calls per engine trip in [readEach], [batchInTrips] and the list wrappers. Plumbing, not a rule. */
const val READ_EACH_PER_TRIP = 250

/**
 * The most JSON one trip may carry, counted in characters of the shared argument's `toString()` (not bytes: a name in
 * another alphabet is fewer characters than UTF-8 bytes), when every call of a list carries the same large argument (the
 * whole roster, every task row, every review): that argument's length then sets how many calls go per trip
 * ([tripSizeCarrying]), so one trip stays inside the engine's per-call time limit and heap. Plumbing, not a rule.
 */
const val SHARED_ARGUMENT_CHARS_PER_TRIP = 1_000_000

/**
 * How many calls go in one trip when each carries a shared argument of [sharedChars] characters of JSON: as many as keep
 * shared argument × calls under [SHARED_ARGUMENT_CHARS_PER_TRIP], at least one and at most [READ_EACH_PER_TRIP].
 */
fun tripSizeCarrying(sharedChars: Int): Int =
    (SHARED_ARGUMENT_CHARS_PER_TRIP / sharedChars.coerceAtLeast(1)).coerceIn(1, READ_EACH_PER_TRIP)

/** [tripSizeCarrying] for the JSON of [shared], the arguments every call of a list carries unchanged. */
fun tripSizeCarrying(vararg shared: JsonElement): Int = tripSizeCarrying(shared.sumOf { it.toString().length })

/**
 * How many calls go in one trip, when that is to be measured first: [batchInTrips] asks it on [RulebookEngine.measuresOn], never on the main
 * thread a page may ask from. Plumbing, not a rule.
 */
internal fun interface TripSize {
    fun calls(): Int

    companion object {
        /** [READ_EACH_PER_TRIP]: nothing to measure. */
        val MOST = TripSize { READ_EACH_PER_TRIP }

        /** [tripSizeCarrying] of [shared], the arguments every call of a list carries unchanged. */
        fun carrying(vararg shared: JsonElement) = TripSize { tripSizeCarrying(*shared) }

        /** [tripSizeCarrying] of the longest of [inputs]. A list that several of them hold as a field (the whole roster) is measured once. */
        fun carryingLongestOf(inputs: List<JsonObject>) = TripSize {
            val measured = IdentityHashMap<JsonElement, Int>()
            tripSizeCarrying(inputs.maxOfOrNull { input -> input.jsonLength { field -> measured.getOrPut(field) { field.jsonLength() } } } ?: 0)
        }
    }
}

/** The length of [this]'s `toString()`, without writing it out. [ofField]: the same of what an object holds directly, for a caller that has measured it before. */
internal fun JsonElement.jsonLength(ofField: (JsonElement) -> Int = { it.jsonLength() }): Int = when (this) {
    is JsonPrimitive -> toString().length
    is JsonArray -> sumOf { it.jsonLength() } + (size - 1).coerceAtLeast(0) + 2
    is JsonObject -> entries.sumOf { (key, value) -> JsonPrimitive(key).toString().length + 1 + ofField(value) } + (size - 1).coerceAtLeast(0) + 2
}

/**
 * The most JSON one trip carries when it holds more than one call, counted in characters: a page of old records can carry
 * a signature or a long note in each, and 250 of those in one trip can pass the engine's time limit or heap, which loses the
 * whole list. Above [SHARED_ARGUMENT_CHARS_PER_TRIP], which already sizes the trips of a shared argument. Plumbing, not a rule.
 */
const val CHARS_PER_TRIP = 2_000_000

/** About how many characters of JSON [this] is, without writing it out. */
private fun JsonElement.chars(): Int = when (this) {
    is JsonPrimitive -> content.length + 3
    is JsonArray -> sumOf { it.chars() } + 2
    is JsonObject -> entries.sumOf { (key, value) -> key.length + 4 + value.chars() } + 2
}

/**
 * As [chars], for a call's argument. What many calls carry (the whole roster) is the same object in each, as the argument itself or as a field of
 * the one object a rule takes: [measured] holds it, so that it is gone through once, not once a call.
 */
private fun JsonElement.argumentChars(measured: IdentityHashMap<JsonElement, Int>): Int = when (this) {
    is JsonPrimitive -> chars()
    is JsonArray -> measured.getOrPut(this) { chars() }
    is JsonObject -> measured.getOrPut(this) {
        entries.sumOf { (key, value) -> key.length + 4 + if (value is JsonPrimitive) value.chars() else measured.getOrPut(value) { value.chars() } } + 2
    }
}

/** [calls] in order, in trips of at most [perTrip] calls and, with more than one call in it, [CHARS_PER_TRIP] characters. */
private fun trips(calls: List<RuleCall>, perTrip: Int): List<List<RuleCall>> {
    val measured = IdentityHashMap<JsonElement, Int>()
    val trips = ArrayList<List<RuleCall>>()
    var trip = ArrayList<RuleCall>()
    var chars = 0L
    for (call in calls) {
        val size = call.args.sumOf { it.argumentChars(measured) } + 2 // as the arguments' own [chars]
        if (trip.isNotEmpty() && (trip.size == perTrip || chars + size > CHARS_PER_TRIP)) {
            trips += trip
            trip = ArrayList()
            chars = 0
        }
        trip += call
        chars += size
    }
    if (trip.isNotEmpty()) trips += trip
    return trips
}

/**
 * Asks [calls] in trips of at most [perTrip] (default [READ_EACH_PER_TRIP]) and [CHARS_PER_TRIP]: the one way a list wrapper
 * sends many calls, so no list goes to the engine in one unbounded trip. Each call is sent exactly as given, shared arguments included, and
 * the answers come back in the same order, one per call. A trip that gives back a different number of answers than it
 * was asked counts as no answer for each of its calls, so the wrapper's all-or-nothing check fails instead of reading an
 * answer against the wrong call. No calls, no trip.
 */
suspend fun RulebookEngine.batchInTrips(calls: List<RuleCall>, perTrip: Int = READ_EACH_PER_TRIP): List<RuleAnswer> {
    require(perTrip > 0) { "perTrip must be at least 1" }
    return batchInTrips(calls) { perTrip }
}

/** [batchInTrips] with a trip's size still to be measured. All measuring is on [RulebookEngine.measuresOn] (known issue #1761). */
internal suspend fun RulebookEngine.batchInTrips(calls: List<RuleCall>, perTrip: TripSize): List<RuleAnswer> {
    if (calls.isEmpty()) return emptyList()
    return withContext(measuresOn) { trips(calls, perTrip.calls()) }.flatMap { part ->
        val answers = batch(part)
        if (answers.size == part.size) answers
        else part.map { RuleAnswer.NoAnswer("${it.function}: the engine gave ${answers.size} answers to ${part.size} calls") }
    }
}

/** One stored document, as Firestore gave it (already turned into JSON). */
data class StoredDocument(val id: String, val data: JsonObject)

/**
 * What one live list's reader answered for each of its documents, so that a change of one document asks for that one only:
 * a company with 8,000 bookings had every one of them read again each time one was made (known issue #1420). An answer is
 * used again only for the same document, unchanged, by the same reader with the same trailing arguments (`timeZone`, the
 * leave defaults); a reader looks at nothing else, no clock included. "No answer" is never kept, and a document that left
 * the list is forgotten with it. One of these per list, held for as long as the list is. Plumbing, not a rule.
 */
class KeptReads {
    private class Kept(val reader: String, val trailing: List<JsonElement>, val byId: Map<String, Pair<StoredDocument, RuleAnswer>>)

    @Volatile private var kept: Kept? = null

    /** The answer already held for each of [documents], in order; null where the reader is to be asked. */
    internal fun answersTo(reader: String, documents: List<StoredDocument>, trailing: List<JsonElement>): List<RuleAnswer?> {
        val held = kept?.takeIf { it.reader == reader && it.trailing == trailing }?.byId.orEmpty()
        return documents.map { document -> held[document.id]?.takeIf { it.first == document }?.second }
    }

    /** [answers] to [documents], in order, instead of what was held. */
    internal fun keep(reader: String, documents: List<StoredDocument>, trailing: List<JsonElement>, answers: List<RuleAnswer>) {
        val byId = HashMap<String, Pair<StoredDocument, RuleAnswer>>()
        documents.forEachIndexed { i, document -> if (answers[i] is RuleAnswer.Value) byId[document.id] = document to answers[i] }
        kept = Kept(reader, trailing, byId)
    }
}

/**
 * Runs one rulebook reader over many documents, in trips of [READ_EACH_PER_TRIP]: `reader(id, data, ...trailing)` per document.
 * Null when the engine had no answer for any of them (the list would be incomplete). A document the reader
 * rejects (returns null) is left out, as on iOS and web.
 *
 * A document the reader fails on ([RuleAnswer.NoAnswer.threw]: a stored date no calendar has, say) is no answer too, so
 * the page says the rules could not be loaded: a pay, booking, job, leave or people list one record short gives a wrong
 * figure or a wrong check that nobody sees (known issue #827). [leaveOutOdd] is only for a list that feeds neither
 * (tasks, materials, site audits…): there that document is left out and the rest stay (known issue #824), and it is
 * still no answer when nothing else was read ([restWasRead]).
 *
 * [kept]: a live list's own answers, asked for again only where a document changed ([KeptReads]).
 */
suspend fun RulebookEngine.readEach(
    reader: String,
    documents: List<StoredDocument>,
    trailing: List<JsonElement> = emptyList(),
    leaveOutOdd: Boolean = false,
    kept: KeptReads? = null,
): List<JsonObject>? {
    if (documents.isEmpty()) return emptyList()
    val held = kept?.answersTo(reader, documents, trailing) ?: documents.map { null }
    val unread = documents.filterIndexed { i, _ -> held[i] == null }
    // In trips of READ_EACH_PER_TRIP, so one trip stays well inside the engine's per-call time limit.
    val asked = batchInTrips(unread.map { RuleCall(reader, JsonArray(listOf(JsonPrimitive(it.id), it.data) + trailing)) }).iterator()
    val answers = held.map { it ?: asked.next() }
    kept?.keep(reader, documents, trailing, answers)
    if (leaveOutOdd && !answers.restWasRead(reader)) return null
    return answers.mapNotNull { answer ->
        if (leaveOutOdd && answer.threw) return@mapNotNull null
        val value = (answer as? RuleAnswer.Value ?: return null).json
        value as? JsonObject
    }
}

/**
 * For a list that leaves out what [reader] fails on: false when it failed on some and read none of the others, which is
 * a list that could not be read, never an empty one. Logs how many were left out, and nothing about them.
 */
internal fun List<RuleAnswer>.restWasRead(reader: String): Boolean {
    val odd = count { it.threw }
    if (odd == 0) return true
    // A JVM test has no Android log.
    runCatching { Log.w("Rulebook", "$reader failed on $odd of $size records") }
    return any { it.valueOrNull() is JsonObject }
}

private fun zone(timeZone: String) = JsonObject(mapOf("timeZone" to JsonPrimitive(timeZone)))

/**
 * `parseBookingDocument(id, data, { timeZone })` → its `booking` when `ok`. A document that fails to read is left
 * out, as iOS `BookingStore` does. iOS: `CanonicalBusinessEngine.parseBookingDocument`.
 */
suspend fun RulebookEngine.parseBookings(documents: List<StoredDocument>, timeZone: String, kept: KeptReads? = null): List<JsonObject>? =
    readEach("parseBookingDocument", documents, listOf(zone(timeZone)), kept = kept)?.okRows("booking")

/** `parseManagerSiteBookingDocument(id, data, { timeZone })` → `booking` when `ok`. */
suspend fun RulebookEngine.parseManagerSiteBookings(documents: List<StoredDocument>, timeZone: String, kept: KeptReads? = null): List<JsonObject>? =
    readEach("parseManagerSiteBookingDocument", documents, listOf(zone(timeZone)), kept = kept)?.okRows("booking")

private fun List<JsonObject>.okRows(field: String): List<JsonObject> = mapNotNull { it.okRow(field) }

private fun JsonObject.okRow(field: String): JsonObject? = if (this["ok"].asBool() == true) this[field] as? JsonObject else null

/**
 * [parseBookings] ([manager] true: [parseManagerSiteBookings]) with a place for every one of [documents], in order: null for one the reader leaves
 * out. Null as a whole when any had no answer, as those.
 */
suspend fun RulebookEngine.parseBookingsInPlace(documents: List<StoredDocument>, manager: Boolean, timeZone: String): List<JsonObject?>? {
    val reader = if (manager) "parseManagerSiteBookingDocument" else "parseBookingDocument"
    val options = zone(timeZone)
    return batchInTrips(documents.map { RuleCall(reader, JsonArray(listOf(JsonPrimitive(it.id), it.data, options))) }).map { answer ->
        ((answer as? RuleAnswer.Value ?: return null).json as? JsonObject)?.okRow("booking")
    }
}

/** `parseSubcontractorBookingDocument(id, data, { timeZone })`. */
suspend fun RulebookEngine.parseSubcontractorBookings(documents: List<StoredDocument>, timeZone: String, kept: KeptReads? = null): List<JsonObject>? =
    readEach("parseSubcontractorBookingDocument", documents, listOf(zone(timeZone)), kept = kept)

/** `parseSubcontractorDocument(id, data)`. */
suspend fun RulebookEngine.parseSubcontractors(documents: List<StoredDocument>): List<JsonObject>? =
    readEach("parseSubcontractorDocument", documents)

/** `parseJobDocument(id, data, { kind, timeZone })`; [collection] is `projects` or `smallWorks`. */
suspend fun RulebookEngine.parseJobs(documents: List<StoredDocument>, collection: String, timeZone: String, kept: KeptReads? = null): List<JsonObject>? =
    readEach(
        "parseJobDocument",
        documents,
        listOf(JsonObject(mapOf("kind" to JsonPrimitive(collection), "timeZone" to JsonPrimitive(timeZone)))),
        kept = kept,
    )

/** `parseOperativeDocument(id, data, timeZone)`. */
suspend fun RulebookEngine.parseOperatives(documents: List<StoredDocument>, timeZone: String, kept: KeptReads? = null): List<JsonObject>? =
    readEach("parseOperativeDocument", documents, listOf(JsonPrimitive(timeZone)), kept = kept)

/** `parseManagerDocument(id, data)`. */
suspend fun RulebookEngine.parseManagers(documents: List<StoredDocument>, kept: KeptReads? = null): List<JsonObject>? =
    readEach("parseManagerDocument", documents, kept = kept)

/**
 * `parseHolidayDocuments(docs, timeZone)`: the whole leave list in one call (the reader looks across documents).
 * iOS: `CanonicalBusinessEngine.parseHolidayDocuments`.
 */
suspend fun RulebookEngine.parseHolidays(documents: List<StoredDocument>, timeZone: String): List<JsonObject>? {
    val docs = JsonArray(documents.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "data" to it.data)) })
    val rows = call("parseHolidayDocuments", args(docs, JsonPrimitive(timeZone))).valueOrNull() as? JsonArray ?: return null
    return rows.map { it as? JsonObject ?: return null }
}
