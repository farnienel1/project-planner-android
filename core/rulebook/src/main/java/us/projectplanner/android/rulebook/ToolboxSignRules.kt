package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Signing a toolbox talk or RAMS: who is reminded (rulebook 1.152.0, P472; RULEBOOK §39; parity A54). Web
// lib/canonical/toolboxTalkSigning.ts. iOS has no wrapper for them yet: it does the same in Swift
// (`ProjectHealthSafetyViewModel.sendReminder`). Kotlin only passes inputs and returns answers; a null return means the
// engine had no answer ("Couldn't load the rules — try again").

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asStrings(): List<String>? = (this as? JsonArray)?.map { it.asText() ?: return null }

private fun JsonElement?.asObjects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

// MARK: - Reminding people who have not signed

/**
 * `toolboxReminderTalkTitle({ issue, talks, ramsDocuments })`: the name a reminder uses. The lists are the health & safety
 * reader's rows.
 */
suspend fun RulebookEngine.toolboxReminderTalkTitle(issue: JsonObject, talks: List<JsonObject>, ramsDocuments: List<JsonObject>): String? =
    call("toolboxReminderTalkTitle", args(JsonObject(mapOf(
        "issue" to issue, "talks" to JsonArray(talks), "ramsDocuments" to JsonArray(ramsDocuments),
    )))).valueOrNull().asText()

/** One value of a reminder's `update`, at its own field path. */
data class ToolboxReminderField(val fieldPath: List<String>, val value: JsonElement)

/** `toolboxTalkReminder`'s answer. */
data class ToolboxReminder(
    /** The people asked again, as stored on their signature rows (the sender's own unsigned row is stamped too). */
    val pendingUserIds: List<String>,
    /** All in one `update`: paths inside each person's own `signatureRecords` entry, never the whole entry. */
    val fieldWrites: List<ToolboxReminderField>,
    /** The same rows for one `arrayUnion` onto `signatures` in that `update`. */
    val arrayRows: List<JsonObject>,
    /** Written as Timestamps: a field path ending in one of these, and that field of each array row. */
    val timestampFields: List<String>,
    /** One inbox row per person still to sign, never the sender. They carry no `id`: the app gives each one. */
    val notices: List<JsonObject>,
)

/**
 * `toolboxTalkReminder({ issue, signatures, talkTitle, sender, roster, jobId, jobCollection, nowMs, words })`: "Remind
 * pending" on one issue. Nobody for a scheduled talk or one everybody signed. [signatures] are the reader's rows,
 * [sender] the signed-in person, [roster] the organisation's users documents. The words are the phones' (`phone`).
 */
suspend fun RulebookEngine.toolboxTalkReminder(
    issue: JsonObject,
    signatures: List<JsonObject>,
    talkTitle: String,
    sender: JsonObject,
    roster: List<JsonObject>,
    jobId: String,
    jobCollection: String,
    nowMs: Long,
): ToolboxReminder? {
    val input = JsonObject(mapOf(
        "issue" to JsonObject(mapOf("id" to (issue["id"] ?: JsonNull), "publishAtMs" to (issue["publishAtMs"] ?: JsonNull))),
        "signatures" to JsonArray(signatures),
        "talkTitle" to JsonPrimitive(talkTitle),
        "sender" to sender,
        "roster" to JsonArray(roster),
        "jobId" to JsonPrimitive(jobId),
        "jobCollection" to JsonPrimitive(jobCollection),
        "nowMs" to JsonPrimitive(nowMs),
        "words" to JsonPrimitive("phone"),
    ))
    val answer = call("toolboxTalkReminder", args(input)).valueOrNull() as? JsonObject ?: return null
    return ToolboxReminder(
        pendingUserIds = answer["pendingUserIds"].asStrings() ?: return null,
        fieldWrites = answer["fieldWrites"].asObjects()?.map {
            ToolboxReminderField(it["fieldPath"].asStrings()?.ifEmpty { null } ?: return null, it["value"] ?: return null)
        } ?: return null,
        arrayRows = answer["arrayRows"].asObjects() ?: return null,
        timestampFields = answer["timestampFields"].asStrings() ?: return null,
        notices = answer["notices"].asObjects() ?: return null,
    )
}
