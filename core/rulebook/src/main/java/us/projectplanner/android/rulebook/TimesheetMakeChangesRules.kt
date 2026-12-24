package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

// Correcting a timesheet after sign-off (parity A67, RULEBOOK §8 1.76.0, 1.77.0, 1.90.0; web
// `lib/canonical/timesheetMakeChanges.ts`, `timesheetClarity.ts`, `timesheetReviewerUndo.ts`; iOS the `CanonicalBusinessEngine`
// wrappers of the same names). Every sheet passed in is the stored document. The viewer is a reviewer and never the person
// (`timesheetWriterIsReviewer`). Kotlin only passes inputs and returns answers; null means the engine had no answer.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun options(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))

private fun JsonElement?.words(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.yes(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/** What [timesheetMakeChangesAction] answers. */
object TimesheetMakeChanges {
    /** Signed off, not exported: the review opens again on the page; the first change is what reopens the sheet. */
    const val REOPEN_REVIEW = "reopenReview"

    /** Exported: the changes go on the next revision. */
    const val CREATE_REVISION = "createRevision"
}

private fun makeChangesInput(selfSigned: Boolean, reopened: Boolean, revisionAllowed: Boolean) = options(
    "viewerIsReviewer" to JsonPrimitive(true),
    "viewerIsSubject" to JsonPrimitive(false),
    "selfSigned" to JsonPrimitive(selfSigned),
    "change" to options("reopened" to JsonPrimitive(reopened)),
    "revisionAllowed" to JsonPrimitive(revisionAllowed),
)

/** `timesheetMakeChangesAction(sheet, input)`: [TimesheetMakeChanges], or none when the sheet offers no correction. */
suspend fun RulebookEngine.timesheetMakeChangesAction(sheet: JsonObject, selfSigned: Boolean, reopened: Boolean, revisionAllowed: Boolean): Answered<String>? =
    when (val answer = call("timesheetMakeChangesAction", args(sheet, makeChangesInput(selfSigned, reopened, revisionAllowed))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> answer.words()?.let { Answered(it) }
    }

/** `timesheetMakeChangesHelp(action, sheet, input)`: with no [action], why an old signed copy cannot be reopened, or none. */
suspend fun RulebookEngine.timesheetMakeChangesHelp(action: String?, sheet: JsonObject, selfSigned: Boolean, reopened: Boolean, revisionAllowed: Boolean): Answered<String>? =
    when (val answer = call(
        "timesheetMakeChangesHelp", args(action?.let(::JsonPrimitive) ?: JsonNull, sheet, makeChangesInput(selfSigned, reopened, revisionAllowed)),
    ).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> answer.words()?.let { Answered(it) }
    }

/**
 * `timesheetRevisionReviewerMayEditBookings(sheet, viewer)`: ⚙ and ✕ (no ✓) on the bookings of a revision the person has not
 * signed yet.
 */
suspend fun RulebookEngine.timesheetRevisionReviewerMayEditBookings(sheet: JsonObject): Boolean? =
    call("timesheetRevisionReviewerMayEditBookings", args(sheet, options("viewerIsReviewer" to JsonPrimitive(true), "viewerIsSubject" to JsonPrimitive(false))))
        .valueOrNull().yes()

/** `timesheetCorrectionOption`'s answer for a reviewer: one "Correct this timesheet" entry, or no button. */
data class TimesheetCorrection(
    /** `makeChanges` or `createRevision`; null: nothing to offer. */
    val action: String?,
    val label: String,
    val help: String?,
    val hasButton: Boolean,
) {
    companion object {
        const val MAKE_CHANGES = "makeChanges"
        const val CREATE_REVISION = "createRevision"
    }
}

/**
 * `timesheetCorrectionOption({ sheet, viewerIsReviewer: true, … })` for a reviewer, whose revision starts as a draft
 * (`revisionDraft: true`). [nextRevisionLabel]: "REV 2" (`timesheetRevisionLabel`).
 */
suspend fun RulebookEngine.timesheetCorrectionOption(
    sheet: JsonObject, selfSigned: Boolean, reopened: Boolean, revisionAllowed: Boolean, nextRevisionLabel: String?, personName: String,
): TimesheetCorrection? {
    val answer = call("timesheetCorrectionOption", args(options(
        "sheet" to sheet,
        "viewerIsSubject" to JsonPrimitive(false),
        "viewerIsReviewer" to JsonPrimitive(true),
        "selfSigned" to JsonPrimitive(selfSigned),
        "change" to options("reopened" to JsonPrimitive(reopened)),
        "revisionAllowed" to JsonPrimitive(revisionAllowed),
        "nextRevisionLabel" to (nextRevisionLabel?.let(::JsonPrimitive) ?: JsonNull),
        "personName" to JsonPrimitive(personName),
        "revisionDraft" to JsonPrimitive(true),
    ))).valueOrNull() as? JsonObject ?: return null
    return TimesheetCorrection(answer["action"].words(), answer["label"].words() ?: return null, answer["help"].words(), answer["hasButton"].yes() ?: return null)
}

// MARK: - A revision being prepared

/** Where a reviewer's draft revision stands (`timesheetRevisionDraftState` for the reviewer). */
data class RevisionDraft(
    /** The bookings the reviewer changed or removed on it. */
    val bookingEdits: Int,
    /** Something differs from the exported timesheet, so it can be sent. */
    val canSend: Boolean,
    val sendLabel: String,
    val help: String,
    val cancelLabel: String,
)

/**
 * `timesheetRevisionDraftState({ sheet, previous, viewerIsReviewer: true, … })`: none when [sheet] is not a draft revision.
 * [previous] is the exported version it corrects, and [liveDiffers] whether the bookings differ from that version's. iOS:
 * `CanonicalBusinessEngine.timesheetRevisionDraftState`.
 */
suspend fun RulebookEngine.timesheetRevisionDraft(
    sheet: JsonObject, previous: JsonObject?, personName: String, revisionLabel: String, liveDiffers: Boolean,
): Answered<RevisionDraft>? {
    val answer = call("timesheetRevisionDraftState", args(options(
        "sheet" to sheet,
        "previous" to (previous ?: JsonNull),
        "viewerIsReviewer" to JsonPrimitive(true),
        "viewerIsSubject" to JsonPrimitive(false),
        "personName" to JsonPrimitive(personName),
        "revisionLabel" to JsonPrimitive(revisionLabel),
        "liveDiffersFromPrevious" to JsonPrimitive(liveDiffers),
    ))).valueOrNull() as? JsonObject ?: return null
    if (!(answer["reviewerActs"].yes() ?: return null)) return Answered(null)
    return Answered(RevisionDraft(
        bookingEdits = ((answer["changes"] as? JsonObject)?.get("bookingEdits") as? JsonPrimitive)?.let { it.intOrNull ?: it.doubleOrNull?.toInt() } ?: return null,
        canSend = answer["canSend"].yes() ?: return null,
        sendLabel = answer["sendLabel"].words() ?: return null,
        help = answer["help"].words() ?: return null,
        cancelLabel = answer["cancelLabel"].words() ?: return null,
    ))
}

// MARK: - Cancel changes

/** One thing the reviewer changed since the sheet was signed off (`timesheetReviewerSessionRecords`). */
data class ReviewerSessionRecord(
    val key: String,
    /** A booking's; else a price work or expense decision's. */
    val booking: Boolean,
    val value: JsonObject,
) {
    val collection: String get() = value["collection"].words().orEmpty()
    val bookingId: String get() = value["bookingId"].words().orEmpty()
    val deleted: Boolean get() = value["deleted"].yes() == true
}

/** `timesheetReviewerSessionRecords(sheet)`: what Cancel changes would undo on the [sheet] as stored. */
suspend fun RulebookEngine.timesheetReviewerSessionRecords(sheet: JsonObject): List<ReviewerSessionRecord>? =
    (call("timesheetReviewerSessionRecords", args(sheet)).valueOrNull() as? JsonArray)?.map { raw ->
        val row = raw as? JsonObject ?: return null
        ReviewerSessionRecord(row["key"].words() ?: return null, (row["kind"].words() ?: return null) == "booking", row["value"] as? JsonObject ?: return null)
    }

/** `timesheetReviewerCancelChangesOffered({ sheet, … })` for a reviewer. */
suspend fun RulebookEngine.timesheetReviewerCancelChangesOffered(sheet: JsonObject): Boolean? =
    call("timesheetReviewerCancelChangesOffered", args(options("sheet" to sheet, "viewerIsReviewer" to JsonPrimitive(true), "viewerIsSubject" to JsonPrimitive(false))))
        .valueOrNull().yes()

/** `timesheetReviewerCancelChangesConfirmMessage(count)`. */
suspend fun RulebookEngine.timesheetReviewerCancelChangesConfirmMessage(count: Int): String? =
    call("timesheetReviewerCancelChangesConfirmMessage", args(JsonPrimitive(count))).valueOrNull().words()

/** What `timesheetReviewerUndoPlan` does with one booking the reviewer changed. */
sealed interface ReviewerUndoAction {
    val key: String
    val booking: ReviewedBooking

    /** Its hours go back ([set], [remove]). */
    data class Restore(override val key: String, override val booking: ReviewedBooking, val set: JsonObject, val remove: List<String>) : ReviewerUndoAction

    /** It was removed ([booking]): it is made again from [data] under a new id. */
    data class Recreate(override val key: String, override val booking: ReviewedBooking, val data: JsonObject) : ReviewerUndoAction

    /** It stays as it is, and why. */
    data class Refuse(override val key: String, override val booking: ReviewedBooking, val message: String) : ReviewerUndoAction
}

/**
 * A price work or expense entry whose own decision goes back too (1.173.0): the one at [index] of the stored [list], with only the
 * values of [set] (`managerDecision`, `managerRevisedAmount`) replaced.
 */
data class ReviewerUndoEntry(val list: String, val index: Int, val set: JsonObject)

/** `timesheetReviewerUndoPlan`'s answer. */
data class ReviewerUndoPlan(
    val actions: List<ReviewerUndoAction>,
    /** The price work and expense decisions to put back, as dotted fields of the sheet, and the ones to remove, or the whole `extraEntryReviews`. */
    val reviewSet: JsonObject,
    val reviewRemove: List<String>,
    /** The same decisions as the entries themselves keep them: written with the ones above, or a decline that was undone still pays £0. */
    val entries: List<ReviewerUndoEntry>,
    /** The `reviewerBookingEdits` records of those decisions and of the restored bookings. */
    val removeRecordKeys: List<String>,
    val refusedCount: Int,
)

/** A booking of the session as the server has it: [data] null when it is gone, [tombstoned] when it was deleted. */
data class ReviewerUndoBooking(val booking: ReviewedBooking, val data: JsonObject?, val tombstoned: Boolean)

/** `timesheetReviewerUndoPlan({ sheet, bookings, timeZone })` over the sheet and bookings read fresh. */
suspend fun RulebookEngine.timesheetReviewerUndoPlan(sheet: JsonObject, bookings: List<ReviewerUndoBooking>, timeZone: String): ReviewerUndoPlan? {
    val answer = call("timesheetReviewerUndoPlan", args(options(
        "sheet" to sheet,
        "bookings" to JsonArray(bookings.map {
            options(
                "collection" to JsonPrimitive(it.booking.collection), "bookingId" to JsonPrimitive(it.booking.id), "data" to (it.data ?: JsonNull),
                "tombstoned" to JsonPrimitive(it.tombstoned),
            )
        }),
        "timeZone" to JsonPrimitive(timeZone),
    ))).valueOrNull() as? JsonObject ?: return null
    fun JsonElement?.names(): List<String>? = (this as? JsonArray)?.map { it.words() ?: return null }
    val reviews = answer["reviews"] as? JsonObject ?: return null
    return ReviewerUndoPlan(
        actions = (answer["actions"] as? JsonArray ?: return null).map { raw ->
            val row = raw as? JsonObject ?: return null
            val key = row["key"].words() ?: return null
            val collection = row["collection"].words() ?: return null
            when (row["kind"].words()) {
                "restore" -> ReviewerUndoAction.Restore(
                    key, ReviewedBooking(collection, row["bookingId"].words() ?: return null), row["set"] as? JsonObject ?: return null, row["remove"].names() ?: return null,
                )
                "recreate" -> ReviewerUndoAction.Recreate(key, ReviewedBooking(collection, row["oldBookingId"].words() ?: return null), row["data"] as? JsonObject ?: return null)
                "refuse" -> ReviewerUndoAction.Refuse(key, ReviewedBooking(collection, row["bookingId"].words() ?: return null), row["message"].words() ?: return null)
                else -> return null
            }
        },
        reviewSet = reviews["set"] as? JsonObject ?: return null,
        reviewRemove = reviews["remove"].names() ?: return null,
        entries = (answer["entries"] as? JsonArray ?: return null).map { raw ->
            val row = raw as? JsonObject ?: return null
            ReviewerUndoEntry(
                row["list"].words() ?: return null,
                (row["index"] as? JsonPrimitive)?.takeUnless { it.isString }?.let { it.intOrNull ?: it.doubleOrNull?.toInt() } ?: return null,
                row["set"] as? JsonObject ?: return null,
            )
        },
        removeRecordKeys = answer["removeRecordKeys"].names() ?: return null,
        refusedCount = (answer["refusedCount"] as? JsonPrimitive)?.takeUnless { it.isString }?.let { it.intOrNull ?: it.doubleOrNull?.toInt() } ?: return null,
    )
}

/**
 * `timesheetReviewerRestoredRecords(…)`: the two records on [sheet] once a removed booking is made again as [created] under
 * [newId] — the old one's ([ReviewerBookingEdit.key] [oldKey]) and the new one's. None for a booking that does not read.
 */
suspend fun RulebookEngine.timesheetReviewerRestoredRecords(
    sheet: JsonObject, oldKey: String, oldRecord: JsonObject, collection: String, newId: String, created: JsonObject, editedBy: String, timeZone: String,
): Answered<Pair<ReviewerBookingEdit, ReviewerBookingEdit>>? {
    val answer = call("timesheetReviewerRestoredRecords", args(options(
        "sheet" to sheet,
        "oldKey" to JsonPrimitive(oldKey),
        "oldRecord" to oldRecord,
        "collection" to JsonPrimitive(collection),
        "newBookingId" to JsonPrimitive(newId),
        "createdDoc" to created,
        "editedBy" to JsonPrimitive(editedBy),
        "timeZone" to JsonPrimitive(timeZone),
    ))).valueOrNull() ?: return null
    if (answer is JsonNull) return Answered(null)
    fun record(name: String): ReviewerBookingEdit? {
        val row = (answer as? JsonObject)?.get(name) as? JsonObject ?: return null
        return ReviewerBookingEdit(row["key"].words() ?: return null, row["value"] as? JsonObject ?: return null)
    }
    return Answered((record("old") ?: return null) to (record("created") ?: return null))
}
