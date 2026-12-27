package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

// Signing a toolbox talk or RAMS: what a person is asked to sign, week by week, and who is reminded (rulebook 1.152.0,
// P360 and P472; RULEBOOK §39; parity A54). Web lib/canonical/toolboxTalkSigning.ts. iOS has no wrapper for them yet: it
// does the same in Swift (`operativeToolboxList`, `myAssignedIssueEntries`, `isIssueOverdue`, `issueDisplayTitle`,
// `ProjectHealthSafetyViewModel.sendReminder`). Kotlin only passes inputs and returns answers; a null return means the
// engine had no answer ("Couldn't load the rules — try again").

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asStrings(): List<String>? = (this as? JsonArray)?.map { it.asText() ?: return null }

private fun JsonElement?.asObjects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

private fun JsonElement?.asInt(): Int? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull

private fun JsonElement?.asBoolean(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun strings(values: Collection<String>) = JsonArray(values.map(::JsonPrimitive))

// MARK: - What a person is asked to sign

/** `toolboxTalksToSign`'s states of one talk for one person. */
object ToolboxSignState {
    const val SIGNED = "signed"
    const val OVERDUE = "overdue"
    const val AWAITING = "awaiting"
}

/** One talk or RAMS a person is a signer of. [signatureId] and [signatureUserId] name their stored signature row. */
data class ToolboxSignerRow(
    val issueId: String,
    val signatureId: String,
    val signatureUserId: String,
    val title: String,
    val reference: String,
    val trade: String,
    val whenText: String,
    /** [ToolboxSignState]; [stateText] are its words ("Signed", "Overdue", "Awaiting"). */
    val state: String,
    val stateText: String,
    val canSign: Boolean,
    val signedCount: Int,
    val recipientCount: Int,
)

/** The words on a talk to sign and over a manager's own ones (`TOOLBOX_SIGNER_COPY`). */
data class ToolboxSignerCopy(val openToSign: String = "", val viewSigned: String = "", val assignedTitle: String = "", val signNow: String = "")

/** `TOOLBOX_SIGNER_COPY`: "Open to sign", "View signed", "Assigned to me", "Sign now". iOS: the same words in Swift. */
suspend fun RulebookEngine.toolboxSignerCopy(): ToolboxSignerCopy? {
    val copy = constant("TOOLBOX_SIGNER_COPY").valueOrNull() as? JsonObject ?: return null
    return ToolboxSignerCopy(
        openToSign = copy.text("openToSign") ?: return null,
        viewSigned = copy.text("viewSigned") ?: return null,
        assignedTitle = copy.text("assignedTitle") ?: return null,
        signNow = copy.text("signNow") ?: return null,
    )
}

data class ToolboxSignerWeek(val dayKey: String, val label: String)

/** `toolboxTalksToSign`'s answer. */
data class ToolboxSignerLists(
    /** One chip per organisation week the person has a talk in, newest first. */
    val weeks: List<ToolboxSignerWeek>,
    /** The week [rows] are of: the one asked for, else the newest; null when the person has none. */
    val weekDayKey: String?,
    val title: String,
    val emptyTitle: String,
    val emptyMessage: String,
    val rows: List<ToolboxSignerRow>,
    /** Every issued talk the person is on, newest first: a manager's "Assigned to me". */
    val assigned: List<ToolboxSignerRow>,
    /**
     * What the person can sign now, for the banner and the tab: "N toolbox talks to sign". A talk still scheduled is
     * not in it; since 1.188.0 (point 135) `bannerCount` and `bannerText` are this figure too.
     */
    val openCount: Int,
)

private fun JsonElement?.asSignerRows(): List<ToolboxSignerRow>? = asObjects()?.map { row ->
    ToolboxSignerRow(
        issueId = row.text("issueId") ?: return null,
        signatureId = row.text("signatureId").orEmpty(),
        signatureUserId = row.text("signatureUserId") ?: return null,
        title = row.text("title") ?: return null,
        reference = row.text("reference").orEmpty(),
        trade = row.text("trade").orEmpty(),
        whenText = row.text("whenText").orEmpty(),
        state = row.text("state") ?: return null,
        stateText = row.text("stateText") ?: return null,
        canSign = row["canSign"].asBoolean() ?: return null,
        signedCount = row["signedCount"].asInt() ?: return null,
        recipientCount = row["recipientCount"].asInt() ?: return null,
    )
}

private fun toSignInput(issues: List<JsonObject>, signatures: List<JsonObject>, personIds: List<String>, weekDayKey: String?, nowMs: Long, timeZone: String) =
    mapOf(
        "issues" to JsonArray(issues), "signatures" to JsonArray(signatures), "personIds" to strings(personIds),
        "weekDayKey" to (weekDayKey?.let(::JsonPrimitive) ?: JsonNull), "nowMs" to JsonPrimitive(nowMs), "timeZone" to JsonPrimitive(timeZone),
    )

/**
 * `toolboxTalksToSign({ issues, signatures, talks, libraryTalks, ramsDocuments, personIds, weekDayKey, nowMs, timeZone })`:
 * the talks and RAMS one person is asked to sign on a job. The lists are the health & safety reader's rows;
 * [libraryTalks] the built-in talks behind them ([toolboxLibraryTalks]), for their names; [personIds] every id the person
 * goes by.
 */
suspend fun RulebookEngine.toolboxTalksToSign(
    issues: List<JsonObject>,
    signatures: List<JsonObject>,
    talks: List<JsonObject>,
    libraryTalks: List<JsonObject>,
    ramsDocuments: List<JsonObject>,
    personIds: List<String>,
    weekDayKey: String?,
    nowMs: Long,
    timeZone: String,
): ToolboxSignerLists? {
    val input = JsonObject(toSignInput(issues, signatures, personIds, weekDayKey, nowMs, timeZone) + mapOf(
        "talks" to JsonArray(talks), "libraryTalks" to JsonArray(libraryTalks), "ramsDocuments" to JsonArray(ramsDocuments),
    ))
    val answer = call("toolboxTalksToSign", args(input)).valueOrNull() as? JsonObject ?: return null
    return ToolboxSignerLists(
        weeks = answer["weeks"].asObjects()?.map { ToolboxSignerWeek(it.text("dayKey") ?: return null, it.text("label") ?: return null) } ?: return null,
        weekDayKey = answer.text("weekDayKey"),
        title = answer.text("title") ?: return null,
        emptyTitle = answer.text("emptyTitle") ?: return null,
        emptyMessage = answer.text("emptyMessage") ?: return null,
        rows = answer["rows"].asSignerRows() ?: return null,
        assigned = answer["assigned"].asSignerRows() ?: return null,
        openCount = answer["openCount"].asInt() ?: return null,
    )
}

/** The issue ids [toolboxTalksToSign] lists in each of [weekDayKeys], in order. Null when any week had no answer. */
suspend fun RulebookEngine.toolboxTalksToSignInWeeks(
    issues: List<JsonObject>,
    signatures: List<JsonObject>,
    personIds: List<String>,
    weekDayKeys: List<String>,
    nowMs: Long,
    timeZone: String,
): List<List<String>>? {
    if (weekDayKeys.isEmpty()) return emptyList()
    val calls = weekDayKeys.map { RuleCall("toolboxTalksToSign", args(JsonObject(toSignInput(issues, signatures, personIds, it, nowMs, timeZone)))) }
    return batchInTrips(calls, TripSize.carrying(JsonArray(issues), JsonArray(signatures)))
        .map { answer -> (answer.valueOrNull() as? JsonObject)?.get("rows").asObjects()?.map { it.text("issueId") ?: return null } ?: return null }
}

/** `toolboxIssueIsOverdue(issue, nowMs, timeZone)` for each of [issues] (`status`, `weekCommencingMs`), in order. */
suspend fun RulebookEngine.toolboxIssuesOverdue(issues: List<JsonObject>, nowMs: Long, timeZone: String): List<Boolean>? {
    if (issues.isEmpty()) return emptyList()
    return batchInTrips(issues.map { RuleCall("toolboxIssueIsOverdue", args(it, JsonPrimitive(nowMs), JsonPrimitive(timeZone))) })
        .map { it.valueOrNull().asBoolean() ?: return null }
}

/** `TOOLBOX_SIGN_STATE_LABELS.overdue`: "Overdue". */
suspend fun RulebookEngine.toolboxOverdueLabel(): String? = (constant("TOOLBOX_SIGN_STATE_LABELS").valueOrNull() as? JsonObject)?.text(ToolboxSignState.OVERDUE)

/** `toolboxIssueTitle({ issue, talks, libraryTalks, ramsDocuments })` for each of [issues]: the name it is listed under. */
suspend fun RulebookEngine.toolboxIssueTitles(
    issues: List<JsonObject>,
    talks: List<JsonObject>,
    libraryTalks: List<JsonObject>,
    ramsDocuments: List<JsonObject>,
): List<String>? {
    if (issues.isEmpty()) return emptyList()
    val shared = mapOf("talks" to JsonArray(talks), "libraryTalks" to JsonArray(libraryTalks), "ramsDocuments" to JsonArray(ramsDocuments))
    return batchInTrips(issues.map { RuleCall("toolboxIssueTitle", args(JsonObject(shared + ("issue" to it)))) }, TripSize.carrying(JsonObject(shared)))
        .map { it.valueOrNull().asText() ?: return null }
}

/** `toolboxTalkTradeText(talk)` for each of [talks]: "General", or its trades. */
suspend fun RulebookEngine.toolboxTalkTradeTexts(talks: List<JsonObject>): List<String>? {
    if (talks.isEmpty()) return emptyList()
    return batchInTrips(talks.map { RuleCall("toolboxTalkTradeText", args(it)) }).map { it.valueOrNull().asText() ?: return null }
}

/** `toolboxTalkDetailText(talk)`: the small line under a talk, as [toolboxTalkPicker]'s rows carry it. */
suspend fun RulebookEngine.toolboxTalkDetailText(talk: JsonObject): String? = call("toolboxTalkDetailText", args(talk)).valueOrNull().asText()

/**
 * The built-in talk behind each of [talkIds] (`toolboxTalkById` with no platform or stored talks; the library is inside
 * the packed script), [Maybe] of null for an id it has not.
 */
suspend fun RulebookEngine.toolboxLibraryTalks(talkIds: List<String>): List<Maybe<JsonObject>>? {
    if (talkIds.isEmpty()) return emptyList()
    val none = JsonArray(emptyList())
    return batchInTrips(talkIds.map { id ->
        RuleCall("toolboxTalkById", args(JsonObject(mapOf("platformTalks" to none, "storedTalks" to none, "talkId" to JsonPrimitive(id)))))
    }).map { answer ->
        when (val talk = answer.valueOrNull()) {
            JsonNull -> Maybe(null)
            is JsonObject -> Maybe(talk)
            else -> return null
        }
    }
}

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

// MARK: - Taking a talk back

/** The words of taking a talk back, or one person off it (`TOOLBOX_TAKE_BACK_COPY`, 1.198.0). [personText] follows the person's name. */
data class ToolboxTakeBackCopy(
    val remove: String = "",
    val cancelTalk: String = "",
    val removeQuestion: String = "",
    val removeText: String = "",
    val cancelQuestion: String = "",
    val cancelText: String = "",
    val personQuestion: String = "",
    val personText: String = "",
    val keep: String = "",
    /** Said for each answer of [toolboxTalkTakeBackRefusals], by its word. */
    val refusals: Map<String, String> = emptyMap(),
    /** Without a connection: nothing was removed. */
    val notSaved: String = "",
)

/** `TOOLBOX_TAKE_BACK_COPY`. iOS has no wrapper yet: it removes at once, with no question. */
suspend fun RulebookEngine.toolboxTakeBackCopy(): ToolboxTakeBackCopy? {
    val copy = constant("TOOLBOX_TAKE_BACK_COPY").valueOrNull() as? JsonObject ?: return null
    return ToolboxTakeBackCopy(
        remove = copy.text("remove") ?: return null,
        cancelTalk = copy.text("cancelTalk") ?: return null,
        removeQuestion = copy.text("removeQuestion") ?: return null,
        removeText = copy.text("removeText") ?: return null,
        cancelQuestion = copy.text("cancelQuestion") ?: return null,
        cancelText = copy.text("cancelText") ?: return null,
        personQuestion = copy.text("personQuestion") ?: return null,
        personText = copy.text("personText") ?: return null,
        keep = copy.text("keep") ?: return null,
        refusals = listOf("signed", "sent").associateWith { copy.text(it) ?: return null },
        notSaved = copy.text("notSaved") ?: return null,
    )
}

/**
 * `toolboxTalkTakeBackRefusal({ issue, signatures, nowMs, userId })` (1.198.0) for each of [issues]: why the talk may not be
 * taken back, or [userId] taken off it (`signed`, `sent`: a key of [ToolboxTakeBackCopy.refusals]); null inside the list when it
 * may. Toolbox talks only: the rulebook has no answer for a RAMS. [signatures] are the reader's rows; no picture is sent.
 */
suspend fun RulebookEngine.toolboxTalkTakeBackRefusals(issues: List<JsonObject>, signatures: List<JsonObject>, nowMs: Long, userId: String? = null): List<String?>? {
    if (issues.isEmpty()) return emptyList()
    val rows = JsonArray(signatures.map { row -> JsonObject(row.filterKeys { it in TAKE_BACK_SIGNATURE_FIELDS }) })
    val calls = issues.map { issue ->
        RuleCall("toolboxTalkTakeBackRefusal", args(JsonObject(mapOf(
            "issue" to JsonObject(mapOf("id" to (issue["id"] ?: JsonNull), "publishAtMs" to (issue["publishAtMs"] ?: JsonNull))),
            "signatures" to rows, "nowMs" to JsonPrimitive(nowMs), "userId" to JsonPrimitive(userId),
        ))))
    }
    return batchInTrips(calls, TripSize.carrying(rows)).map { answer ->
        when (val refusal = answer.valueOrNull()) {
            JsonNull -> null
            else -> refusal.asText() ?: return null
        }
    }
}

private val TAKE_BACK_SIGNATURE_FIELDS = setOf("id", "issueId", "userId", "status")
