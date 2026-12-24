package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

// A revision of an exported timesheet, made by its reviewer (parity A67, RULEBOOK §8 1.55.0, 1.90.0, 1.98.0; web
// `lib/canonical/timesheetRevisions.ts`, `timesheetMakeChanges.ts`; iOS the `CanonicalBusinessEngine` wrappers of the same
// names). Every sheet passed in is the stored document. Kotlin only passes inputs and returns answers; null means the engine
// had no answer.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun options(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))

private fun JsonElement?.words(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.yes(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.whole(): Int? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.let { it.intOrNull ?: it.doubleOrNull?.toInt() }

private fun JsonElement?.names(): List<String>? = (this as? JsonArray)?.map { it.words() ?: return null }

/** The stored `type` of the notice that a revision is ready to sign; its words are the two constants after it. */
const val TIMESHEET_REVISION_NOTICE_TYPE = "TIMESHEET_REVISION_NOTICE_TYPE"
const val TIMESHEET_REVISION_NOTICE_TITLE = "TIMESHEET_REVISION_NOTICE_TITLE"
const val TIMESHEET_REVISION_NOTICE_MESSAGE = "TIMESHEET_REVISION_NOTICE_MESSAGE"

/** `canCreateTimesheetRevision`'s answer. */
data class RevisionCheck(
    val allowed: Boolean,
    /** The next revision's number; null when none may be created. */
    val nextRevision: Int?,
)

/**
 * `canCreateTimesheetRevision({ reviewer, chain, writerIsSubject: false })`: whether this [reviewer]
 * ([timesheetWriterIsReviewer]'s input) may start the next revision of the pay run whose stored versions are [chain]
 * ([timesheetVersionsForPeriod]).
 */
suspend fun RulebookEngine.canCreateTimesheetRevision(reviewer: JsonObject, chain: JsonArray): RevisionCheck? {
    val answer = call("canCreateTimesheetRevision", args(options("reviewer" to reviewer, "chain" to chain, "writerIsSubject" to JsonPrimitive(false))))
        .valueOrNull() as? JsonObject ?: return null
    return RevisionCheck(answer["allowed"].yes() ?: return null, answer["nextRevision"].whole())
}

/** `timesheetRevisionCreateFields`' answer: the new document whole, but for [serverTimeFields] and the write metadata. */
data class RevisionCreate(val documentId: String, val fields: JsonObject, val serverTimeFields: List<String>)

/**
 * `timesheetRevisionCreateFields({ previous, writerUserId, writerIsSubject: false, liveLines, draft: true })`: a reviewer's
 * draft revision of the exported version [previousId]. None when that version is not exported. [liveLines] are the pay run's
 * lines ([timesheetPayrollLines]): a decision on a booking that changed since is not copied.
 */
suspend fun RulebookEngine.timesheetRevisionCreateFields(previousId: String, previous: JsonObject, writerUserId: String, liveLines: JsonArray): Answered<RevisionCreate>? {
    val lines = JsonArray(liveLines.map { raw ->
        val row = raw as? JsonObject ?: return null
        JsonObject(listOf("id", "bookingFingerprint", "amount", "paidHours").associateWith { row[it] ?: JsonNull })
    })
    val answer = call("timesheetRevisionCreateFields", args(options(
        "previous" to options("documentId" to JsonPrimitive(previousId), "data" to previous),
        "writerUserId" to JsonPrimitive(writerUserId),
        "writerIsSubject" to JsonPrimitive(false),
        "liveLines" to lines,
        "draft" to JsonPrimitive(true),
    ))).valueOrNull() ?: return null
    if (answer is JsonNull) return Answered(null)
    val row = answer as? JsonObject ?: return null
    return Answered(RevisionCreate(
        documentId = row["documentId"].words()?.takeIf(String::isNotBlank) ?: return null,
        fields = row["fields"] as? JsonObject ?: return null,
        serverTimeFields = row["serverTimestampFields"].names() ?: return null,
    ))
}

/** `timesheetRevisionIsDraft(sheet)`: a reviewer's revision they have not sent yet. */
suspend fun RulebookEngine.timesheetRevisionIsDraft(sheet: JsonObject): Boolean? = call("timesheetRevisionIsDraft", args(sheet)).valueOrNull().yes()

/** `timesheetRevisionDraftSendWriteFields(sheet)`: the fields to set and to remove; none when [sheet] is no longer a draft. */
suspend fun RulebookEngine.timesheetRevisionDraftSendWriteFields(sheet: JsonObject): Answered<Pair<JsonObject, List<String>>>? {
    val answer = call("timesheetRevisionDraftSendWriteFields", args(sheet)).valueOrNull() ?: return null
    if (answer is JsonNull) return Answered(null)
    val row = answer as? JsonObject ?: return null
    return Answered((row["set"] as? JsonObject ?: return null) to (row["remove"].names() ?: return null))
}

/** `timesheetRevisionCancelConfirmMessage(label, changeCount, removedCount)`. */
suspend fun RulebookEngine.timesheetRevisionCancelConfirmMessage(label: String, bookingEdits: Int, removed: Int): String? =
    call("timesheetRevisionCancelConfirmMessage", args(JsonPrimitive(label), JsonPrimitive(bookingEdits), JsonPrimitive(removed))).valueOrNull().words()

/** What cancelling a draft comes to once its changes were put back. */
data class RevisionCancel(val deleteDraft: Boolean, val message: String)

/** `timesheetRevisionCancelOutcome({ refusedCount })`: a draft with a change that could not be put back is kept. */
suspend fun RulebookEngine.timesheetRevisionCancelOutcome(refused: Int): RevisionCancel? {
    val answer = call("timesheetRevisionCancelOutcome", args(options("refusedCount" to JsonPrimitive(refused)))).valueOrNull() as? JsonObject ?: return null
    return RevisionCancel(answer["deleteDraft"].yes() ?: return null, answer["message"].words() ?: return null)
}

/** `timesheetRevisionToSignRecipients(subject, actor, roster)`: the sheet's person, never whoever sent it. */
suspend fun RulebookEngine.timesheetRevisionToSignRecipients(subject: JsonObject, actor: JsonObject, roster: List<JsonObject>): List<String>? =
    call("timesheetRevisionToSignRecipients", args(subject, actor, JsonArray(roster))).valueOrNull().names()

/** `timesheetRevisionNoticeKey(documentId)`; none for a sheet that is not a revision. */
suspend fun RulebookEngine.timesheetRevisionNoticeKey(documentId: String): Answered<String>? =
    when (val answer = call("timesheetRevisionNoticeKey", args(JsonPrimitive(documentId))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> answer.words()?.let { Answered(it) }
    }
