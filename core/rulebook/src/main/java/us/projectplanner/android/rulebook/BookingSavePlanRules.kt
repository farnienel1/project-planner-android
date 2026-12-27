package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/*
 * The booking save plan (RULEBOOK §5 "The booking save plan", 1.123.0, Android P53) and the rules it is built from that
 * a booking screen shows: "already booked" (`isSameBookingRequest`, `bookingRequestIdentity`, 1.20.2), more than one
 * person with someone already booked (`multiPersonBookingBlocks`, `MULTI_PERSON_ALREADY_BOOKED_*`, 1.60.0) and the
 * Replace choice's words (`BOOKING_REPLACE_LABEL`, `BOOKING_REPLACE_HELP`, `BOOKING_REPLACE_CHOSEN_TEXT`, 1.41.0). Web
 * lib/canonical/bookingSavePlan.ts, bookingSlots.ts, multiPersonBooking.ts, bookingReplace.ts.
 *
 * iOS twins: `bookingSavePlan` has none yet (iOS hand-off v1.123.0; iOS still decides the save in
 * `ScheduleOperativeView.proceedWithBooking` and `BookLabourFlowView`). The others are `CanonicalBusinessEngine`'s
 * `isSameBookingRequest` / `bookingRequestIdentity` (Rulebook+WeekdayPaidDay.swift), `multiPersonBookingBlocks` /
 * `multiPersonAlreadyBookedRemoveLabel` (Rulebook+MultiPersonBooking.swift) and `bookingReplaceLabel` /
 * `bookingReplaceHelp` / `bookingReplaceChosenText` (Rulebook+BookingReplace.swift).
 *
 * Kotlin only passes the input and reads the answer back. A null return means the engine had no answer: the screen
 * says "Couldn't load the rules — try again" and nothing is saved on a guess.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.asTexts(): List<String>? = (this as? JsonArray)?.map { it.asText() ?: return null }

private fun JsonElement?.asObjects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

/** The choices on a "Check these days" row (`BOOKING_CONFLICT_DECISIONS`). Names only: what each does is the plan's. */
object BookingConflictDecision {
    /** ✓ book it anyway. */
    const val CONFIRM = "confirm"

    /** ✕ drop that day for that person. */
    const val DROP = "drop"

    /** Replace the overlapping booking(s) with this one (only where the plan offers it). */
    const val REPLACE = "replace"
}

/**
 * An answer on a "Check these days" row with the bookings it was given for (`BookingConflictAnswer`, RULEBOOK §5, 1.200.1):
 * [value] one of [BookingConflictDecision], [bookingIds] the row's [BookingSavePlanRow.clashBookingIds] as shown when the button
 * was pressed. Whether it still holds is the plan's (`bookingConflictAnswerHolds`): one that does not is asked again.
 */
data class BookingConflictAnswer(val value: String, val bookingIds: List<String>) {
    internal fun json() = JsonObject(mapOf("value" to JsonPrimitive(value), "bookingIds" to JsonArray(bookingIds.map(::JsonPrimitive))))
}

/**
 * One row of the plan that needs a decision (`BookingSavePlanRow`): the request overlaps a booking ([clashBookingIds],
 * an orange row) or falls on annual leave ([leave], a purple row).
 *
 * @property replaceOffered `bookingReplaceOffer` offers Replace; [replaceRefs] the bookings it would remove.
 * @property decision the answer that holds for the bookings there now (one of [BookingConflictDecision]), or null: what the row
 *   shows as chosen, whatever was pressed before (1.200.1).
 * @property resolved false until the row has a decision the plan allows.
 */
data class BookingSavePlanRow(
    val requestId: String,
    val personId: String,
    val dayKey: String,
    val clashBookingIds: List<String>,
    val leave: List<BookingLeaveConflict>,
    val replaceOffered: Boolean,
    val replaceRefs: List<BookingRef>,
    val decision: String?,
    val resolved: Boolean,
)

/**
 * A person in a booking for more than one person who already has a booking on a selected day (`MultiPersonBookingBlock`,
 * 1.60.0): nothing saves until they are removed. [personKey] is the key the app gave the person, [message]
 * `MULTI_PERSON_ALREADY_BOOKED_MESSAGE`.
 */
data class MultiPersonBookingBlock(val personKey: String, val name: String, val dayKeys: List<String>, val message: String)

/** A day dropped with ✕ (`droppedDays`). */
data class DroppedBookingDay(val requestId: String, val personId: String, val dayKey: String)

/** A request saved with Replace and the bookings it removes (`replace`; written with `bookingReplaceWrites`). */
data class PlannedBookingReplace(val requestId: String, val replacedIds: List<String>, val replaced: List<BookingRef>)

/**
 * `bookingSavePlan`'s answer (`BookingSavePlan`). The plan writes nothing.
 *
 * @property canBook every row resolved, nobody blocked, and something to book or replace.
 * @property create the requests to create, in input order, exactly as they were given ([createRequestIds] their ids).
 * @property skipSame the request ids that repeat an existing booking exactly (`isSameBookingRequest`): not booked again.
 * @property bookedBy what every new booking stores as `bookedBy` (`bookingBookedByText`).
 * @property bookingGroupId the `bookingGroupId` every booking of the save carries, or null.
 * @property everyClashingDayDropped nothing is sent because every clashing day was dropped (1.125.0, P187): passed to
 *   `bookingSaveOutcome`.
 */
data class BookingSavePlan(
    val canBook: Boolean,
    val rows: List<BookingSavePlanRow>,
    val unresolvedRequestIds: List<String>,
    val blocks: List<MultiPersonBookingBlock>,
    val create: List<JsonObject>,
    val skipSame: List<String>,
    val droppedDays: List<DroppedBookingDay>,
    val replace: List<PlannedBookingReplace>,
    val bookedBy: String,
    val bookingGroupId: String?,
    val everyClashingDayDropped: Boolean,
) {
    /** The `requestId` of each [create] request, in order. */
    val createRequestIds: List<String> get() = create.mapNotNull { it["requestId"].asText() }
}

private fun readRef(item: JsonElement?): BookingRef? {
    val o = item as? JsonObject ?: return null
    return BookingRef(o["collection"].asText() ?: return null, o["bookingId"].asText() ?: return null)
}

/** One `multiPersonBookingBlocks` entry; null when it is not that shape. */
internal fun readMultiPersonBlock(item: JsonElement?): MultiPersonBookingBlock? {
    val o = item as? JsonObject ?: return null
    return MultiPersonBookingBlock(
        personKey = o["personKey"].asText() ?: return null,
        name = o["name"].asText() ?: return null,
        dayKeys = o["dayKeys"].asTexts() ?: return null,
        message = o["message"].asText() ?: return null,
    )
}

private fun readRow(item: JsonElement?): BookingSavePlanRow? {
    val o = item as? JsonObject ?: return null
    val decision = when (val d = o["decision"]) {
        null, JsonNull -> null
        else -> d.asText() ?: return null
    }
    return BookingSavePlanRow(
        requestId = o["requestId"].asText() ?: return null,
        personId = o["personId"].asText() ?: return null,
        dayKey = o["dayKey"].asText() ?: return null,
        clashBookingIds = o["clashBookingIds"].asTexts() ?: return null,
        leave = (o["leave"] as? JsonArray ?: return null).map { readBookingLeaveConflict(it) ?: return null },
        replaceOffered = o["replaceOffered"].asBool() ?: return null,
        replaceRefs = (o["replaceRefs"] as? JsonArray ?: return null).map { readRef(it) ?: return null },
        decision = decision,
        resolved = o["resolved"].asBool() ?: return null,
    )
}

/**
 * Reads a `BookingSavePlan` answer; null when it is not that shape (no answer is never a save): a missing or mistyped
 * field anywhere, a row or block that does not read, or a `create` entry that is not an object.
 */
internal fun readBookingSavePlan(answer: JsonElement?): BookingSavePlan? {
    val o = answer as? JsonObject ?: return null
    val groupId = when (val g = o["bookingGroupId"]) {
        null, JsonNull -> null
        else -> g.asText() ?: return null
    }
    return BookingSavePlan(
        canBook = o["canBook"].asBool() ?: return null,
        rows = (o["rows"] as? JsonArray ?: return null).map { readRow(it) ?: return null },
        unresolvedRequestIds = o["unresolvedRequestIds"].asTexts() ?: return null,
        blocks = (o["blocks"] as? JsonArray ?: return null).map { readMultiPersonBlock(it) ?: return null },
        create = o["create"].asObjects() ?: return null,
        skipSame = o["skipSame"].asTexts() ?: return null,
        droppedDays = (o["droppedDays"].asObjects() ?: return null).map { d ->
            DroppedBookingDay(d["requestId"].asText() ?: return null, d["personId"].asText() ?: return null, d["dayKey"].asText() ?: return null)
        },
        replace = (o["replace"].asObjects() ?: return null).map { r ->
            PlannedBookingReplace(
                requestId = r["requestId"].asText() ?: return null,
                replacedIds = r["replacedIds"].asTexts() ?: return null,
                replaced = (r["replaced"] as? JsonArray ?: return null).map { readRef(it) ?: return null },
            )
        },
        bookedBy = o["bookedBy"].asText() ?: return null,
        bookingGroupId = groupId,
        everyClashingDayDropped = o["everyClashingDayDropped"].asBool() ?: return null,
    )
}

/**
 * `bookingSavePlan({ requests, existing, decisions, booker, holidays, roster, timeZone, day, editingGroupId,
 * keptGroupCount, newGroupId })` (RULEBOOK §5, 1.123.0; 1.125.0 P185 adds `otMultiplierOverride` and `notes` to each
 * request and `otMultiplierOverride` to each existing booking, and the answer's `everyClashingDayDropped`): what one
 * booking save writes. [input] is built by the caller
 * (core/data `BookingSaver`): each request one person on one organisation day, the people's existing bookings around
 * those days, the booker, the leave and roster, the organisation's IANA zone and working hours, and a new upper-case group id.
 * [decisions]: the booker's answer per `requestId`, always sent with the bookings it was given for (1.200.1, P964), so a booking
 * that came in after it is asked about. Null when the engine had no answer. iOS twin: not yet (iOS hand-off v1.123.0).
 */
suspend fun RulebookEngine.bookingSavePlan(input: JsonObject, decisions: Map<String, BookingConflictAnswer>): BookingSavePlan? =
    readBookingSavePlan(call("bookingSavePlan", args(JsonObject(input + ("decisions" to JsonObject(decisions.mapValues { it.value.json() }))))).valueOrNull())

/**
 * `isSameBookingRequest(a, b)` (1.20.2): true when [a] and [b] (`BookingRequestIdentityInput`: `personId`, `dayKey`,
 * `timeSlot`, `locationType`, `locationId`, `customLocationName`, `workStartTime`, `workEndTime`, `isBreakRemoved`) are
 * the same booking. Null when the engine had no answer. iOS: `CanonicalBusinessEngine.isSameBookingRequest`.
 */
suspend fun RulebookEngine.isSameBookingRequest(a: JsonObject, b: JsonObject): Boolean? =
    call("isSameBookingRequest", args(a, b)).valueOrNull().asBool()

/**
 * `bookingRequestIdentity(input)` (1.20.2): the identity text two requests share when they are the same booking. Null
 * when the engine had no answer. iOS: `CanonicalBusinessEngine.bookingRequestIdentity`.
 */
suspend fun RulebookEngine.bookingRequestIdentity(input: JsonObject): String? =
    call("bookingRequestIdentity", args(input)).valueOrNull().asText()

/**
 * `multiPersonBookingBlocks({ people, dayKeys, bookings, ignoreBookingIds })` (1.60.0): the people of a booking for more
 * than one person who already have a booking on a selected day. The save plan gives the same blocks (`blocks`); this is
 * for a screen that shows them before it has a plan. Null when the engine had no answer. iOS:
 * `CanonicalBusinessEngine.multiPersonBookingBlocks`.
 */
suspend fun RulebookEngine.multiPersonBookingBlocks(input: JsonObject): List<MultiPersonBookingBlock>? =
    (call("multiPersonBookingBlocks", args(input)).valueOrNull() as? JsonArray)?.map { readMultiPersonBlock(it) ?: return null }

/** `MULTI_PERSON_ALREADY_BOOKED_MESSAGE`. iOS: `CanonicalBusinessEngine.multiPersonAlreadyBookedMessage`. */
suspend fun RulebookEngine.multiPersonAlreadyBookedMessage(): String? = textConstant("MULTI_PERSON_ALREADY_BOOKED_MESSAGE")

/** `MULTI_PERSON_ALREADY_BOOKED_REMOVE_LABEL` ("Remove"). iOS: `CanonicalBusinessEngine.multiPersonAlreadyBookedRemoveLabel`. */
suspend fun RulebookEngine.multiPersonAlreadyBookedRemoveLabel(): String? = textConstant("MULTI_PERSON_ALREADY_BOOKED_REMOVE_LABEL")

/** `BOOKING_REPLACE_LABEL` ("Replace"), the third choice on an orange row. iOS: `CanonicalBusinessEngine.bookingReplaceLabel`. */
suspend fun RulebookEngine.bookingReplaceLabel(): String? = textConstant("BOOKING_REPLACE_LABEL")

/** `BOOKING_REPLACE_HELP`, Replace's spoken description. iOS: `CanonicalBusinessEngine.bookingReplaceHelp`. */
suspend fun RulebookEngine.bookingReplaceHelp(): String? = textConstant("BOOKING_REPLACE_HELP")

/** `BOOKING_REPLACE_CHOSEN_TEXT`, the row's text once Replace is chosen. iOS: `CanonicalBusinessEngine.bookingReplaceChosenText`. */
suspend fun RulebookEngine.bookingReplaceChosenText(): String? = textConstant("BOOKING_REPLACE_CHOSEN_TEXT")

// MARK: - Write timings (1.124.0, web P37)

/**
 * `WRITE_TIMINGS` (1.124.0, P37): [bookingFirstWaitSeconds] the first wait of a booking save (iOS `BookingWriteSession`),
 * [ackSeconds] a single write's or transaction's wait for the server (iOS `FirestoreWriteAck.defaultTimeoutSeconds`,
 * the online Replace's bound).
 */
data class BookingWriteTimings(val bookingFirstWaitSeconds: Double, val ackSeconds: Double)

/** `WRITE_TIMINGS`' booking waits; null without an answer or when they are not numbers. */
suspend fun RulebookEngine.bookingWriteTimings(): BookingWriteTimings? {
    val o = constant("WRITE_TIMINGS").valueOrNull() as? JsonObject ?: return null
    fun seconds(key: String) = (o[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
    return BookingWriteTimings(seconds("bookingFirstWaitSeconds") ?: return null, seconds("ackSeconds") ?: return null)
}

/**
 * `bookingPersonIdForWrite({ ...context, candidateId })` (RULEBOOK 1.101.0 §11): the id a new labour booking is filed
 * under: the person's login account when [candidateId] is their Operatives row, else [candidateId] as given. [context]
 * is `{ organizationId, operatives: [{ id, data }], users: [{ id, data }], matchUsersByEmail: true }` (iOS
 * `BookingPersonIdContext`). Null without an answer. iOS: `CanonicalBusinessEngine.bookingPersonIdForWrite`
 * (Rulebook+BookingPersonId.swift), used by `BookingPersonFiling.forCreate`.
 */
suspend fun RulebookEngine.bookingPersonIdForWrite(context: JsonObject, candidateId: String): String? =
    call("bookingPersonIdForWrite", args(JsonObject(context + ("candidateId" to JsonPrimitive(candidateId))))).valueOrNull().asText()

/**
 * [bookingPersonIdForWrite] of each of [candidateIds], in order: null for one that had no answer, the others keep theirs. Every call carries
 * [context] (the whole roster), so as many go per trip as [tripSizeCarrying] allows.
 */
suspend fun RulebookEngine.bookingPersonIdsForWrite(context: JsonObject, candidateIds: List<String>): List<String?> =
    batchInTrips(candidateIds.map { RuleCall("bookingPersonIdForWrite", args(JsonObject(context + ("candidateId" to JsonPrimitive(it))))) }, TripSize.carrying(context))
        .map { it.valueOrNull().asText() }

/**
 * `bookingWriteWaitSeconds({ full, elapsedSeconds, timedOut })` (1.124.0, web P37): how long the next wait of one
 * booking save may last, in seconds: [full] at most, within the save's shared budget, and short once a wait of the
 * same save has timed out. Null without an answer. iOS: `BookingWriteSession.wait(_:)`.
 */
suspend fun RulebookEngine.bookingWriteWaitSeconds(full: Double, elapsedSeconds: Double, timedOut: Boolean): Double? =
    (call(
        "bookingWriteWaitSeconds",
        args(JsonObject(mapOf(
            "full" to JsonPrimitive(full),
            "elapsedSeconds" to JsonPrimitive(elapsedSeconds),
            "timedOut" to JsonPrimitive(timedOut),
        ))),
    ).valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

/** `WRITE_TIMED_OUT_MESSAGE` (1.124.0, web P38): a write the server has not confirmed in time. */
suspend fun RulebookEngine.writeTimedOutMessage(): String? = textConstant("WRITE_TIMED_OUT_MESSAGE")
