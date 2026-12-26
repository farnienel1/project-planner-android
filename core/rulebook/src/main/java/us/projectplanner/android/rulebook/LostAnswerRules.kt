package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * A save whose answer was lost (RULEBOOK §1, 1.186.0; web lib/canonical/lostAnswer.ts). Firestore sends a write again when
 * its answer was lost, and where a document may be added but never changed the second one is refused although the first was
 * saved. The app reads the server's copy and passes on what it got; what that means, and the words, are the rulebook's.
 * iOS: the wrappers its hand-off v1.186.0 names (points 6 and 7); the iPhone has none yet.
 *
 * A null return means the engine had no answer.
 */

/** What the server's copy of a new document says about its save (`NewRecordOutcome`). */
enum class NewRecordOutcome(val code: String) {
    /** There, with what was sent. */
    SAVED("saved"),

    /** There with other values: an earlier press was saved, with what the form held then. */
    OTHER_SAVED("otherSaved"),

    /** The server says it is not there. */
    NOT_SAVED("notSaved"),

    /** Nobody can say yet. Never worded as a failure; pressing again writes the same document. */
    UNKNOWN("unknown"),
}

/** How a look at the server went (`ServerCopy.state`): its answer, not shown to this person, or no answer. */
enum class ServerCopyState(val code: String) { FOUND("found"), MISSING("missing"), REFUSED("refused"), UNREACHED("unreached") }

/**
 * One document as the SERVER has it, never this phone's own copy (`ServerCopy`): the stored [fields] with
 * [ServerCopyState.FOUND]; [unsent] when this phone still holds a write of its own to it, so what was read may be that write.
 */
data class ServerCopy(val state: ServerCopyState, val fields: JsonObject? = null, val unsent: Boolean = false) {
    internal fun toJson(): JsonObject = JsonObject(
        mapOf("state" to JsonPrimitive(state.code), "fields" to (fields ?: JsonNull), "unsent" to JsonPrimitive(unsent)),
    )
}

/**
 * `newRecordSaveOutcome({ sent, read })`: what became of a new document whose write was refused or got no answer, from the
 * server's copy. Every text, number and yes/no of [sent] is compared; times, lists and maps are not.
 */
suspend fun RulebookEngine.newRecordSaveOutcome(sent: JsonObject, read: ServerCopy): NewRecordOutcome? {
    val input = JsonObject(mapOf("sent" to sent, "read" to read.toJson()))
    val code = (call("newRecordSaveOutcome", JsonArray(listOf(input))).valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content
    return NewRecordOutcome.entries.firstOrNull { it.code == code }
}

/**
 * `annualLeaveAdjustmentSaveMessage({ outcome, storedDays, kept, typedSince })`: what the leave adjustment form says.
 * [Answered.value] null once it is plainly saved (`annualLeaveAdjustmentSuccessMessage` then). [storedDays]: the days the
 * server has. [kept]: this press got the late answer to an earlier one and wrote nothing. [typedSince]: the form no longer
 * holds what this answer is about.
 */
suspend fun RulebookEngine.annualLeaveAdjustmentSaveMessage(
    outcome: NewRecordOutcome,
    storedDays: JsonElement? = null,
    kept: Boolean = false,
    typedSince: Boolean = false,
): Answered<String>? {
    val input = JsonObject(
        mapOf(
            "outcome" to JsonPrimitive(outcome.code),
            "storedDays" to (storedDays ?: JsonNull),
            "kept" to JsonPrimitive(kept),
            "typedSince" to JsonPrimitive(typedSince),
        ),
    )
    return when (val words = call("annualLeaveAdjustmentSaveMessage", JsonArray(listOf(input))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> (words as? JsonPrimitive)?.takeIf { it.isString }?.let { Answered(it.content) }
    }
}

/** `CLAIM_REPORT_NOT_SAVED_MESSAGE`: a price work, expenses or overtime report the server says was not saved. */
suspend fun RulebookEngine.claimReportNotSavedMessage(): String? = textConstant("CLAIM_REPORT_NOT_SAVED_MESSAGE")

/** `CLAIM_REPORT_UNKNOWN_MESSAGE`: one whose save got no answer. */
suspend fun RulebookEngine.claimReportUnknownMessage(): String? = textConstant("CLAIM_REPORT_UNKNOWN_MESSAGE")

/** `FILE_REPORT_NOT_SENT_MESSAGE`: a "Report a problem with this file" that was not sent. */
suspend fun RulebookEngine.fileReportNotSentMessage(): String? = textConstant("FILE_REPORT_NOT_SENT_MESSAGE")

/** `FILE_REPORT_UNKNOWN_MESSAGE`: one that got no answer, or was refused to somebody who may not read these reports. */
suspend fun RulebookEngine.fileReportUnknownMessage(): String? = textConstant("FILE_REPORT_UNKNOWN_MESSAGE")
