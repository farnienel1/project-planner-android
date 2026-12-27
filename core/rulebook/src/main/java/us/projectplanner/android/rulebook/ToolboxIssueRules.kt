package us.projectplanner.android.rulebook

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

// Issuing a toolbox talk (rulebook 1.162.0, P470; RULEBOOK §39; parity A54). Web lib/canonical/toolboxTalkLibrary.ts and
// toolboxTalkIssuing.ts (with a RAMS to be signed, 1.184.0, P710), and the scheduled talks of toolboxTalkSigning.ts (1.152.0, P360). iOS has no wrapper for any of
// them yet: it does the same in Swift (`HSIssueTalkSheet`, `HSAddRecipientsSheet`, `HSScheduledTalksView`,
// `ProjectHealthSafetyViewModel.issueTalk` / `addRecipients`, `NotificationService.notifyToolboxTalkIssued`). Kotlin only
// passes inputs and returns answers; a null return means the engine had no answer ("Couldn't load the rules — try again").

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun strings(values: Collection<String>) = JsonArray(values.map(::JsonPrimitive))

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asStrings(): List<String>? = (this as? JsonArray)?.map { it.asText() ?: return null }

private fun JsonElement?.longOrNull(): Long? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toLong()

private fun JsonElement?.boolean(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

// MARK: - Words

/** The issuing screens' words (`TOOLBOX_ISSUE_COPY`, `TOOLBOX_TALK_PICKER_COPY.searchPlaceholder`, `TOOLBOX_LIVE_CHIP`). */
data class ToolboxIssueCopy(
    val issueTitle: String,
    val scheduleTitle: String,
    val issueNow: String,
    val scheduleTalk: String,
    val addTitle: String,
    val addHeading: String,
    val addRecipients: String,
    val signAsIssuer: String,
    val searchPeople: String,
    val selectAll: String,
    val clearGroup: String,
    /** The people chip that lists only those booked on the job; never one of `trades`, so the app adds it. */
    val liveChip: String,
)

suspend fun RulebookEngine.toolboxIssueCopy(): ToolboxIssueCopy? {
    val copy = constant("TOOLBOX_ISSUE_COPY").valueOrNull() as? JsonObject ?: return null
    val live = constantText("TOOLBOX_LIVE_CHIP") ?: return null
    return ToolboxIssueCopy(
        issueTitle = copy.text("issueTitle") ?: return null,
        scheduleTitle = copy.text("scheduleTitle") ?: return null,
        issueNow = copy.text("issueNow") ?: return null,
        scheduleTalk = copy.text("scheduleTalk") ?: return null,
        addTitle = copy.text("addTitle") ?: return null,
        addHeading = copy.text("addHeading") ?: return null,
        addRecipients = copy.text("addRecipients") ?: return null,
        signAsIssuer = copy.text("signAsIssuer") ?: return null,
        searchPeople = copy.text("searchPeople") ?: return null,
        selectAll = copy.text("selectAll") ?: return null,
        clearGroup = copy.text("clearGroup") ?: return null,
        liveChip = live,
    )
}

/**
 * What a press that is not simply saved came to (`TOOLBOX_ISSUE_COPY`, 1.166.0). The sentences are the rulebook's proposal:
 * the owner has not confirmed them yet, so they are changed there, never here. iOS has no wrapper yet.
 */
data class ToolboxIssueOutcomeCopy(
    val alreadySent: String,
    val alreadySentAdded: String,
    val alreadyScheduled: String,
    val alreadyScheduledAdded: String,
    val nobodyNew: String,
    /** The stored talk is not the one picked now. */
    val otherTalkSent: String,
    /** The server gave no answer, so the talk may be saved or not. */
    val notConfirmed: String,
)

suspend fun RulebookEngine.toolboxIssueOutcomeCopy(): ToolboxIssueOutcomeCopy? {
    val copy = constant("TOOLBOX_ISSUE_COPY").valueOrNull() as? JsonObject ?: return null
    return ToolboxIssueOutcomeCopy(
        alreadySent = copy.text("alreadySent") ?: return null,
        alreadySentAdded = copy.text("alreadySentAdded") ?: return null,
        alreadyScheduled = copy.text("alreadyScheduled") ?: return null,
        alreadyScheduledAdded = copy.text("alreadyScheduledAdded") ?: return null,
        nobodyNew = copy.text("nobodyNew") ?: return null,
        otherTalkSent = copy.text("otherTalkSent") ?: return null,
        notConfirmed = copy.text("notConfirmed") ?: return null,
    )
}

/**
 * `toolboxTalkNotNotifiedText(count, { scheduled, rams })` (1.166.0; [rams], a RAMS sent for signatures: 1.191.0) for each of
 * [counts]: saved, but that many people's notices could not be written ("" for none).
 */
suspend fun RulebookEngine.toolboxTalkNotNotifiedTexts(counts: List<Int>, scheduled: Boolean, rams: Boolean): List<String>? {
    val options = JsonObject(mapOf("scheduled" to JsonPrimitive(scheduled), "rams" to JsonPrimitive(rams)))
    return batchInTrips(counts.map { RuleCall("toolboxTalkNotNotifiedText", args(JsonPrimitive(it), options)) }).map { it.valueOrNull().asText() ?: return null }
}

// MARK: - The library

/** `TOOLBOX_PLATFORM_LIBRARY_DOC_IDS`: the documents under `platformConfig`; the first one with talks is used. */
suspend fun RulebookEngine.toolboxPlatformLibraryDocIds(): List<String>? = constantStrings("TOOLBOX_PLATFORM_LIBRARY_DOC_IDS")

/** `toolboxPlatformLibraryTalks(data)`: the talks one of those documents holds. */
suspend fun RulebookEngine.toolboxPlatformLibraryTalks(data: JsonObject): JsonArray? =
    call("toolboxPlatformLibraryTalks", args(data)).valueOrNull() as? JsonArray

/** One talk on the picker. */
@Serializable
data class ToolboxPickerTalk(val id: String, val reference: String, val title: String, val detailText: String)

/** One heading of the picker and its talks, A to Z. */
data class ToolboxPickerGroup(val category: String, val talks: List<ToolboxPickerTalk>)

/** `toolboxTalkPicker`'s answer. */
data class ToolboxTalkPicker(
    val countText: String,
    /** The chips: "All", "General", then the trades. */
    val trades: List<String>,
    val groups: List<ToolboxPickerGroup>,
    val searchPlaceholder: String,
    val emptyText: String,
    /** What each talk's row says besides its title, by the talk's id. */
    val facts: Map<String, ToolboxTalkRowFacts> = emptyMap(),
)

private fun libraryInput(platformTalks: JsonArray, storedTalks: JsonArray, vararg more: Pair<String, JsonElement>) =
    JsonObject(mapOf("platformTalks" to platformTalks, "storedTalks" to storedTalks) + more)

/**
 * `toolboxTalkPicker({ platformTalks, storedTalks, search, trade })`: the talks that can be issued on the job. The
 * built-in library is inside the packed script and is never passed. [storedTalks] is the job's `talks` as stored;
 * [trade] is a chip as the answer gave it (null: all).
 */
suspend fun RulebookEngine.toolboxTalkPicker(platformTalks: JsonArray, storedTalks: JsonArray, search: String, trade: String?): ToolboxTalkPicker? {
    val input = libraryInput(
        platformTalks, storedTalks,
        "search" to JsonPrimitive(search), "trade" to (trade?.let(::JsonPrimitive) ?: JsonNull),
    )
    val answer = call("toolboxTalkPicker", args(input)).valueOrNull() as? JsonObject ?: return null
    val facts = HashMap<String, ToolboxTalkRowFacts>()
    return ToolboxTalkPicker(
        countText = answer.text("countText") ?: return null,
        trades = answer["trades"].asStrings() ?: return null,
        groups = (answer["groups"] as? JsonArray)?.map { row ->
            val group = row as? JsonObject ?: return null
            ToolboxPickerGroup(
                category = group.text("category") ?: return null,
                talks = (group["talks"] as? JsonArray)?.map { item ->
                    val row = toolboxTalkRowOf(item as? JsonObject ?: return null) ?: return null
                    row.talk.also { facts[it.id] = row.facts }
                } ?: return null,
            )
        } ?: return null,
        searchPlaceholder = answer.text("searchPlaceholder") ?: return null,
        emptyText = answer.text("emptyText") ?: return null,
        facts = facts,
    )
}

/** `toolboxTalksForJob({ platformTalks, storedTalks })`: every talk [toolboxTalkPicker] lists, whole. */
suspend fun RulebookEngine.toolboxTalksForJob(platformTalks: JsonArray, storedTalks: JsonArray): List<JsonObject>? =
    (call("toolboxTalksForJob", args(libraryInput(platformTalks, storedTalks))).valueOrNull() as? JsonArray)?.map { it as? JsonObject ?: return null }

/** `toolboxTalkById({ platformTalks, storedTalks, talkId })`: the whole talk to issue; [Maybe] of null when there is none. */
suspend fun RulebookEngine.toolboxTalkById(platformTalks: JsonArray, storedTalks: JsonArray, talkId: String): Maybe<JsonObject>? =
    when (val answer = call("toolboxTalkById", args(libraryInput(platformTalks, storedTalks, "talkId" to JsonPrimitive(talkId)))).valueOrNull()) {
        null -> null
        JsonNull -> Maybe(null)
        is JsonObject -> Maybe(answer)
        else -> null
    }

// MARK: - The people

data class ToolboxPerson(val userId: String, val name: String, val trade: String, val live: Boolean)

data class ToolboxPeopleGroup(val trade: String, val people: List<ToolboxPerson>)

/** The answer of `toolboxTalkRecipientChoices` or `ramsRecipientChoices`. */
data class ToolboxRecipientChoices(
    /** The chips: "All", then "General" and the trades. On a talk [ToolboxIssueCopy.liveChip] is the app's to add; a RAMS's have it. */
    val trades: List<String>,
    val groups: List<ToolboxPeopleGroup>,
    val eligibleUserIds: List<String>,
    val emptyText: String,
    /** A RAMS only: said above the list when nobody booked on the job can sign. */
    val bookedText: String? = null,
)

/** The lists `toolboxTalkRecipientChoices` reads: every users document of the organisation (never one per email), the Operatives and managers rows and both booking lists. */
data class ToolboxPeopleSources(
    val users: JsonArray,
    val operatives: JsonArray,
    val managers: JsonArray,
    val bookings: JsonArray,
    val managerSiteBookings: JsonArray,
)

/**
 * `toolboxTalkRecipientChoices({ users, jobId, bookings, managerSiteBookings, operatives, managers, alreadySentUserIds,
 * search, trade })`: who a talk can be sent to, one entry per person. [alreadySentUserIds] is who already has the talk
 * ("Send to further operatives"); [trade] is a chip of the answer or [ToolboxIssueCopy.liveChip] (null: all).
 */
suspend fun RulebookEngine.toolboxTalkRecipientChoices(
    sources: ToolboxPeopleSources,
    jobId: String,
    alreadySentUserIds: List<String>,
    search: String,
    trade: String?,
): ToolboxRecipientChoices? = recipientChoices("toolboxTalkRecipientChoices", sources, jobId, alreadySentUserIds, search, trade)

/**
 * `ramsRecipientChoices` (1.184.0, P710), with [toolboxTalkRecipientChoices]' input: who can be asked to sign a RAMS. The chips
 * have "Live" after "All" already. [alreadySentUserIds]: the people on its request ([ramsSignatureRequest]). iOS:
 * `HSAddRecipientsSheet` "Send RAMS for signatures" (no wrapper yet).
 */
suspend fun RulebookEngine.ramsRecipientChoices(
    sources: ToolboxPeopleSources,
    jobId: String,
    alreadySentUserIds: List<String>,
    search: String,
    trade: String?,
): ToolboxRecipientChoices? = recipientChoices("ramsRecipientChoices", sources, jobId, alreadySentUserIds, search, trade)

private suspend fun RulebookEngine.recipientChoices(
    function: String,
    sources: ToolboxPeopleSources,
    jobId: String,
    alreadySentUserIds: List<String>,
    search: String,
    trade: String?,
): ToolboxRecipientChoices? {
    val input = JsonObject(mapOf(
        "users" to sources.users,
        "operatives" to sources.operatives,
        "managers" to sources.managers,
        "bookings" to sources.bookings,
        "managerSiteBookings" to sources.managerSiteBookings,
        "jobId" to JsonPrimitive(jobId),
        "alreadySentUserIds" to strings(alreadySentUserIds),
        "search" to JsonPrimitive(search),
        "trade" to (trade?.let(::JsonPrimitive) ?: JsonNull),
    ))
    val answer = call(function, args(input)).valueOrNull() as? JsonObject ?: return null
    return ToolboxRecipientChoices(
        trades = answer["trades"].asStrings() ?: return null,
        groups = (answer["groups"] as? JsonArray)?.map { row ->
            val group = row as? JsonObject ?: return null
            ToolboxPeopleGroup(
                trade = group.text("trade") ?: return null,
                people = (group["people"] as? JsonArray)?.map { item ->
                    val person = item as? JsonObject ?: return null
                    ToolboxPerson(
                        userId = person.text("userId") ?: return null,
                        name = person.text("name") ?: return null,
                        trade = person.text("trade").orEmpty(),
                        live = person["live"].boolean() ?: return null,
                    )
                } ?: return null,
            )
        } ?: return null,
        eligibleUserIds = answer["eligibleUserIds"].asStrings() ?: return null,
        emptyText = answer.text("emptyText") ?: return null,
        bookedText = answer.text("bookedText"),
    )
}

/** `toolboxRecipientsSelectedText(count)`: the prompt while nobody is chosen, then "3 selected". */
suspend fun RulebookEngine.toolboxRecipientsSelectedText(count: Int): String? =
    call("toolboxRecipientsSelectedText", args(JsonPrimitive(count))).valueOrNull().asText()

// MARK: - When

/** A day of the organisation's calendar and a clock time of its day ("08:00"). */
@Serializable
data class ToolboxScheduleChoice(val dayKey: String, val time: String)

/** `toolboxScheduleDefaults(nowMs, timeZone)`: what the date and time open on. */
suspend fun RulebookEngine.toolboxScheduleDefaults(nowMs: Long, timeZone: String): ToolboxScheduleChoice? {
    val answer = call("toolboxScheduleDefaults", args(JsonPrimitive(nowMs), JsonPrimitive(timeZone))).valueOrNull() as? JsonObject ?: return null
    return ToolboxScheduleChoice(answer.text("dayKey") ?: return null, answer.text("time") ?: return null)
}

/** `toolboxScheduleTime`'s answer: [publishAtMs] null when the choice is no time, [buttonText] what the button does then. */
data class ToolboxScheduleTime(val publishAtMs: Long?, val isPast: Boolean, val buttonText: String, val goesLiveText: String)

/** `toolboxScheduleTime({ dayKey, time, nowMs, timeZone })`: the choice as a moment, on the organisation's clock. */
suspend fun RulebookEngine.toolboxScheduleTime(choice: ToolboxScheduleChoice, nowMs: Long, timeZone: String): ToolboxScheduleTime? {
    val input = JsonObject(mapOf(
        "dayKey" to JsonPrimitive(choice.dayKey), "time" to JsonPrimitive(choice.time),
        "nowMs" to JsonPrimitive(nowMs), "timeZone" to JsonPrimitive(timeZone),
    ))
    val answer = call("toolboxScheduleTime", args(input)).valueOrNull() as? JsonObject ?: return null
    return ToolboxScheduleTime(
        publishAtMs = answer["publishAtMs"].longOrNull(),
        isPast = answer["isPast"].boolean() ?: return null,
        buttonText = answer.text("buttonText") ?: return null,
        goesLiveText = answer.text("goesLiveText").orEmpty(),
    )
}

/** One scheduled talk (`toolboxScheduledTalks`): "Scheduled for 17 Dec 2026, 08:00", "3 recipients". */
data class ToolboxScheduledTalk(val issueId: String, val title: String, val whenText: String, val recipientsText: String)

data class ToolboxScheduledTalks(val title: String, val emptyText: String, val rows: List<ToolboxScheduledTalk>)

/**
 * `toolboxScheduledTalks({ issues, talks, ramsDocuments, nowMs, timeZone })`: the talks still waiting for their time, the
 * soonest first. Every issue not among them has been issued: nobody is asked to sign, counted or reminded for a
 * scheduled one (RULEBOOK §39). The lists are the health & safety reader's rows; [libraryTalks] the built-in talks behind
 * them ([toolboxLibraryTalks]), for their names.
 */
suspend fun RulebookEngine.toolboxScheduledTalks(
    issues: List<JsonObject>,
    talks: List<JsonObject>,
    ramsDocuments: List<JsonObject>,
    nowMs: Long,
    timeZone: String,
    libraryTalks: List<JsonObject> = emptyList(),
): ToolboxScheduledTalks? {
    val input = JsonObject(mapOf(
        "issues" to JsonArray(issues), "talks" to JsonArray(talks), "ramsDocuments" to JsonArray(ramsDocuments),
        "libraryTalks" to JsonArray(libraryTalks), "nowMs" to JsonPrimitive(nowMs), "timeZone" to JsonPrimitive(timeZone),
    ))
    val answer = call("toolboxScheduledTalks", args(input)).valueOrNull() as? JsonObject ?: return null
    return ToolboxScheduledTalks(
        title = answer.text("title") ?: return null,
        emptyText = answer.text("emptyText") ?: return null,
        rows = (answer["rows"] as? JsonArray)?.map { item ->
            val row = item as? JsonObject ?: return null
            ToolboxScheduledTalk(
                issueId = row.text("issueId") ?: return null,
                title = row.text("title") ?: return null,
                whenText = row.text("whenText") ?: return null,
                recipientsText = row.text("recipientsText") ?: return null,
            )
        } ?: return null,
    )
}

// MARK: - The counts

/** The figures on a job's Health & Safety page (`healthSafetyHubStats`). */
data class HealthSafetyHubStats(
    /** Talks and RAMS people can see now, never a scheduled one. */
    val talksIssued: Int = 0,
    val scheduledTalks: Int = 0,
    val ramsDocuments: Int = 0,
    /** Everyone the issued talks went to, and those who signed (iOS `trackingSignOffTotals`). */
    val signatureCount: Int = 0,
    val signedCount: Int = 0,
    /** Signatures still waited for (iOS `pendingSignatureCount`): somebody who signed under another of their ids is not. */
    val awaitingSignatures: Int = 0,
)

/**
 * `healthSafetyHubStats({ issues, signatures, ramsDocuments, nowMs, roster })`: every figure of the manager's Hub and
 * Tracking, in one answer. The lists are the health & safety reader's rows; [roster] every id the people go by. iOS:
 * `managerHub`'s tiles (counted in Swift), `pendingSignatureCount` and `trackingSignOffTotals`.
 */
suspend fun RulebookEngine.healthSafetyHubStats(
    issues: List<JsonObject>, signatures: List<JsonObject>, ramsDocuments: List<JsonObject>, roster: List<JsonObject>, nowMs: Long,
): HealthSafetyHubStats? {
    val input = JsonObject(mapOf(
        "issues" to JsonArray(issues), "signatures" to JsonArray(signatures), "ramsDocuments" to JsonArray(ramsDocuments),
        "roster" to JsonArray(roster), "nowMs" to JsonPrimitive(nowMs),
    ))
    val answer = call("healthSafetyHubStats", args(input)).valueOrNull() as? JsonObject ?: return null
    fun count(name: String): Int? = answer[name].longOrNull()?.toInt()
    return HealthSafetyHubStats(
        talksIssued = count("talksIssued") ?: return null,
        scheduledTalks = count("scheduledTalks") ?: return null,
        ramsDocuments = count("ramsDocuments") ?: return null,
        signatureCount = count("signatureCount") ?: return null,
        signedCount = count("signedCount") ?: return null,
        awaitingSignatures = count("awaitingSignatures") ?: return null,
    )
}

// MARK: - The writes

/** What `toolboxTalkIssueWrite` / `toolboxTalkAddRecipientsWrite` say to do (`action`). */
object ToolboxWriteAction {
    /** The job's H&S document does not exist yet: a merge write with the same fields. */
    const val CREATE = "create"
    const val UPDATE = "update"

    /** Nothing to write: the same issue is stored already, or nobody new was added. */
    const val NONE = "none"
    const val REFUSED = "refused"
}

/**
 * A toolbox talk write. [plan] is the whole answer, in `timesheetSavePlan`'s form (`update`, `deleteKeys`,
 * `timestampFields`, `serverTimestampFields`, `withWriteMetadata`). [message] are the words of a refusal. [notices] are
 * `{ id, type, title, message, userId, relatedId, catalogue }`, to write once the server has the save.
 */
data class ToolboxTalkWrite(
    val action: String,
    val plan: JsonObject,
    val withWriteMetadata: Boolean,
    val refusal: String?,
    val message: String?,
    val notices: List<JsonObject>,
    /** 1.166.0, issuing, with `none`: the talk picked now is the one stored. Null: not said. */
    val sameTalk: Boolean? = null,
    /** 1.166.0, issuing, with `none`: who was picked now (the issuer too, when ticked) and is not on the stored talk. */
    val notOnIssueUserIds: List<String>? = null,
    /** 1.166.0, adding people: who this write puts on the talk; kept for `earlierTry` until the save is answered. */
    val addedUserIds: List<String>? = null,
)

private fun JsonElement?.asToolboxTalkWrite(): ToolboxTalkWrite? {
    val answer = this as? JsonObject ?: return null
    return ToolboxTalkWrite(
        action = answer.text("action")?.takeIf {
            it == ToolboxWriteAction.CREATE || it == ToolboxWriteAction.UPDATE || it == ToolboxWriteAction.NONE || it == ToolboxWriteAction.REFUSED
        } ?: return null,
        plan = answer,
        withWriteMetadata = answer["withWriteMetadata"].boolean() ?: return null,
        refusal = answer.text("refusal"),
        message = answer.text("message"),
        notices = (answer["notices"] as? JsonArray)?.map { it as? JsonObject ?: return null } ?: return null,
        sameTalk = answer["sameTalk"].boolean(),
        notOnIssueUserIds = answer["notOnIssueUserIds"].asStrings(),
        addedUserIds = answer["addedUserIds"].asStrings(),
    )
}


/**
 * `toolboxTalkIssueWrite(input)`: `input` is `{ stored (the document read in the same transaction, null when missing),
 * issueId (one per opened form, never per attempt), talk (from [toolboxTalkById]), recipientUserIds, includeIssuer,
 * issuer (with their own names), scheduled, publishAt, jobId, jobCollection, siteName, roster, nowMs, timeZone }`. The
 * same `issueId` again writes nothing and gives the notices of the people on the stored issue only, and says how this
 * press differs from it ([ToolboxTalkWrite.sameTalk], [ToolboxTalkWrite.notOnIssueUserIds], 1.166.0).
 */
suspend fun RulebookEngine.toolboxTalkIssueWrite(input: JsonObject): ToolboxTalkWrite? =
    call("toolboxTalkIssueWrite", args(input)).valueOrNull().asToolboxTalkWrite()

/**
 * `toolboxTalkAddRecipientsWrite(input)`: `input` is `{ stored, issueId, addedUserIds, sender, talkTitle, jobId,
 * jobCollection, siteName, roster, nowMs, earlierTry }`. Only people the talk has not gone to; nobody new writes nothing.
 * `earlierTry` (1.166.0) is `{ nowMs, addedUserIds }` of the tries of this press that got no answer: whoever of them is on
 * the talk now is told too, under the ids of the first try.
 */
suspend fun RulebookEngine.toolboxTalkAddRecipientsWrite(input: JsonObject): ToolboxTalkWrite? =
    call("toolboxTalkAddRecipientsWrite", args(input)).valueOrNull().asToolboxTalkWrite()

// MARK: - A RAMS to be signed

/** `RAMS_SIGNATURE_COPY` (1.184.0, P710): the button on a RAMS and its sheet's words. iOS: the same, typed in Swift. */
@Serializable
data class RamsSignatureCopy(val button: String, val heading: String, val intro: String)

suspend fun RulebookEngine.ramsSignatureCopy(): RamsSignatureCopy? {
    val copy = constant("RAMS_SIGNATURE_COPY").valueOrNull() as? JsonObject ?: return null
    return RamsSignatureCopy(
        button = copy.text("button") ?: return null,
        heading = copy.text("heading") ?: return null,
        intro = copy.text("intro") ?: return null,
    )
}

/**
 * `ramsSignatureRequest(issues, ramsDocumentId)` (1.184.0, P710): the request a RAMS has already, one of [issues]; [Maybe] of
 * null when nobody has been asked. iOS: `issueRams`' `data.issues.first(where:)` (no wrapper yet).
 */
suspend fun RulebookEngine.ramsSignatureRequest(issues: List<JsonObject>, ramsDocumentId: String): Maybe<JsonObject>? =
    when (val answer = call("ramsSignatureRequest", args(JsonArray(issues), JsonPrimitive(ramsDocumentId))).valueOrNull()) {
        JsonNull -> Maybe(null)
        is JsonObject -> Maybe(answer)
        else -> null
    }

/**
 * `ramsSignatureWrite(input)` (1.184.0, P710): one press of "Send for signatures". `input` is `{ stored (as for
 * [toolboxTalkIssueWrite]), issueId (one per opened sheet), ramsDocument: { id }, recipientUserIds, sender, jobId,
 * jobCollection, siteName, roster, nowMs, earlierTry }`. The first press makes the RAMS's one request, a later one adds the
 * people it does not hold ([ToolboxTalkWrite.addedUserIds]). 1.188.0 (point 69): whoever is newly asked gets a notice ("RAMS to
 * sign"); `earlierTry` is as for [toolboxTalkAddRecipientsWrite]. iOS: `issueRams` (no wrapper yet).
 */
suspend fun RulebookEngine.ramsSignatureWrite(input: JsonObject): ToolboxTalkWrite? =
    call("ramsSignatureWrite", args(input)).valueOrNull().asToolboxTalkWrite()
