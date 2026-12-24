package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

// The person's own update to an exported timesheet (parity A65, RULEBOOK §8 1.55.0, 1.77.0; web `lib/canonical/
// timesheetRevisions.ts`, `timesheetClarity.ts`; iOS `Rulebook+TimesheetRevisions.swift`, `Rulebook+TimesheetClarity.swift`). The
// viewer is always the sheet's own person here; a reviewer's side is TimesheetMakeChangesRules.kt. Kotlin only passes inputs
// and returns answers; null means the engine had no answer.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun options(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))

private fun JsonElement?.words(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.yes(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.names(): List<String>? = (this as? JsonArray)?.map { it.words() ?: return null }

/** Whether the person may start the next version of their pay run, and which one; [message] says why not. */
data class OwnRevisionCheck(val allowed: Boolean, val nextRevision: Int?, val message: String)

/**
 * `canCreateTimesheetRevision({ reviewer, chain, writerIsSubject: true })` for the signed-in person [personId], whose pay run's
 * stored versions are [chain] (`timesheetVersionsForPeriod`). iOS: `CanonicalBusinessEngine.canCreateTimesheetRevision`.
 */
suspend fun RulebookEngine.canCreateOwnTimesheetRevision(chain: JsonArray, personId: String): OwnRevisionCheck? {
    val answer = call("canCreateTimesheetRevision", args(options(
        "reviewer" to options("writerUserId" to JsonPrimitive(personId), "subjectUserId" to JsonPrimitive(personId)),
        "chain" to chain,
        "writerIsSubject" to JsonPrimitive(true),
    ))).valueOrNull() as? JsonObject ?: return null
    return OwnRevisionCheck(
        allowed = answer["allowed"].yes() ?: return null,
        nextRevision = (answer["nextRevision"] as? JsonPrimitive)?.intOrNull,
        message = answer["message"].words() ?: return null,
    )
}

/** `timesheetLatestVersion(chain)`'s document id: the version the next one corrects. [Answered.value] null: no version. */
suspend fun RulebookEngine.timesheetLatestVersionId(chain: JsonArray): Answered<String>? = when (val latest = call("timesheetLatestVersion", args(chain)).valueOrNull()) {
    null -> null
    JsonNull -> Answered(null)
    else -> (latest as? JsonObject)?.get("documentId").words()?.let { Answered(it) }
}

/** `timesheetCorrectionOption`'s answer for the sheet's own person: the one "Correct this timesheet" entry. */
data class OwnTimesheetCorrection(
    /** [ADD_LATE_EXTRAS], [REVIEW_AND_SIGN_AGAIN] or [ASK_LINE_MANAGER]; null: nothing to offer. */
    val action: String?,
    val label: String,
    /** One line saying exactly what will happen. */
    val help: String?,
    /** False: guidance only. */
    val hasButton: Boolean,
) {
    companion object {
        const val ADD_LATE_EXTRAS = "addLateExtras"
        const val REVIEW_AND_SIGN_AGAIN = "reviewAndSignAgain"
        const val ASK_LINE_MANAGER = "askLineManager"
    }
}

/** What [ownTimesheetCorrectionOption] is asked with, beside the sheet. */
data class OwnCorrectionInput(
    val selfSigned: Boolean,
    /** The bookings reopened the sheet (`signedTimesheetChangeForPeriod` `reopened`). */
    val reopened: Boolean,
    /** [OwnRevisionCheck.allowed], and the next version's `timesheetRevisionLabel` ("REV 2"). */
    val revisionAllowed: Boolean,
    val nextRevisionLabel: String?,
    /** `timesheetRevisionDue(…).due`. */
    val revisionDue: Boolean,
    /** `timesheetOwnerCanAddLateExtras(…).allowed`. */
    val lateExtrasAllowed: Boolean,
    val lineManagerName: String?,
    val hasLineManager: Boolean,
)

/** `timesheetCorrectionOption({ sheet, viewerIsSubject: true, … })`. iOS: `CanonicalBusinessEngine.timesheetCorrectionOption`. */
suspend fun RulebookEngine.ownTimesheetCorrectionOption(sheet: JsonObject, input: OwnCorrectionInput): OwnTimesheetCorrection? {
    val answer = call("timesheetCorrectionOption", args(options(
        "sheet" to sheet,
        "viewerIsSubject" to JsonPrimitive(true),
        "viewerIsReviewer" to JsonPrimitive(false),
        "selfSigned" to JsonPrimitive(input.selfSigned),
        "change" to options("reopened" to JsonPrimitive(input.reopened)),
        "revisionAllowed" to JsonPrimitive(input.revisionAllowed),
        "nextRevisionLabel" to (input.nextRevisionLabel?.let(::JsonPrimitive) ?: JsonNull),
        "revisionDue" to JsonPrimitive(input.revisionDue),
        "lateExtrasAllowed" to JsonPrimitive(input.lateExtrasAllowed),
        "lineManagerName" to (input.lineManagerName?.let(::JsonPrimitive) ?: JsonNull),
        "hasLineManager" to JsonPrimitive(input.hasLineManager),
    ))).valueOrNull() as? JsonObject ?: return null
    return OwnTimesheetCorrection(answer["action"].words(), answer["label"].words() ?: return null, answer["help"].words(), answer["hasButton"].yes() ?: return null)
}

/** The next version of a pay run as it is stored: a whole new document. */
data class TimesheetRevisionCreate(
    val documentId: String,
    val revision: Int,
    /** Every field but the server's times and the write metadata, each copied value as it was stored. */
    val fields: JsonObject,
    /** The paths in [fields] that are instants (`weekStart`, `expenseEntries.0.date`). */
    val timestampFields: List<String>,
    val serverTimestampFields: List<String>,
)

/**
 * `timesheetRevisionCreateFields({ previous, writerUserId, writerIsSubject: true })` for the person's own update to the exported
 * version [documentId], whose stored document is [stored]. [Answered.value] null: it is not an exported timesheet. The person's
 * update keeps every decision of the line manager's as stored, so no live line is asked for. iOS:
 * `CanonicalBusinessEngine.timesheetRevisionCreateFields`.
 */
suspend fun RulebookEngine.ownTimesheetRevisionCreateFields(documentId: String, stored: JsonObject, personId: String): Answered<TimesheetRevisionCreate>? =
    when (val answer = call("timesheetRevisionCreateFields", args(options(
        "previous" to options("documentId" to JsonPrimitive(documentId), "data" to stored),
        "writerUserId" to JsonPrimitive(personId),
        "writerIsSubject" to JsonPrimitive(true),
    ))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> (answer as? JsonObject)?.let { row ->
            Answered(TimesheetRevisionCreate(
                documentId = row["documentId"].words() ?: return null,
                revision = (row["revision"] as? JsonPrimitive)?.intOrNull ?: return null,
                fields = row["fields"] as? JsonObject ?: return null,
                timestampFields = row["timestampFields"].names() ?: return null,
                serverTimestampFields = row["serverTimestampFields"].names() ?: return null,
            ))
        }
    }
