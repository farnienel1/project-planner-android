package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

// Annual leave (RULEBOOK §9; web `lib/canonical/leaveCalendar.ts`, `leaveRequests.ts`, `annualLeaveTeam.ts`,
// `annualLeaveBalance.ts`, `bookingPerson.ts`). iOS: the `CanonicalBusinessEngine` wrappers of the same names
// (`Rulebook+AnnualLeave.swift`, `Rulebook+AnnualLeaveTeam.swift`). Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

private fun strings(values: List<String>) = JsonArray(values.map(::JsonPrimitive))

/** `parseAnnualLeaveDefaults(annualLeaveDefaults)` (the organisation document's top-level map): the organisation's `{ daysPerYear, startMonth, endMonth, … }`. */
suspend fun RulebookEngine.parseAnnualLeaveDefaults(data: JsonObject?): JsonObject? =
    call("parseAnnualLeaveDefaults", args(data ?: JsonNull)).valueOrNull() as? JsonObject

/** `leaveYearBounds({ startMonth, endMonth, onDayKey })`: `{ startDayKey, endDayKey, yearKey }` of the leave year. */
suspend fun RulebookEngine.leaveYearBounds(startMonth: JsonElement, endMonth: JsonElement, onDayKey: String): JsonObject? =
    call("leaveYearBounds", args(JsonObject(mapOf("startMonth" to startMonth, "endMonth" to endMonth, "onDayKey" to JsonPrimitive(onDayKey)))))
        .valueOrNull() as? JsonObject

/**
 * `leaveRecordsForAccount(records, account, operatives)`: the leave records that are this account's (its ids, former and
 * same-email ids, its catalogue rows and its email). [account] is `{ id, email, formerIds, aliasIds }`.
 */
suspend fun RulebookEngine.leaveRecordsForAccount(records: List<JsonObject>, account: JsonObject, operatives: List<JsonObject>): List<JsonObject>? =
    call("leaveRecordsForAccount", args(JsonArray(records), account, JsonArray(operatives))).valueOrNull().objects()

/** `leaveDayKind(records, dayKey, timeZone, nonWorkingDayKeys)`: `{ kind, recordId, isLocked }` for one calendar day. */
suspend fun RulebookEngine.leaveDayKind(records: List<JsonObject>, dayKey: String, timeZone: String, nonWorkingDayKeys: List<String>): JsonObject? =
    call("leaveDayKind", args(JsonArray(records), JsonPrimitive(dayKey), JsonPrimitive(timeZone), strings(nonWorkingDayKeys))).valueOrNull() as? JsonObject

/** `leaveDaysInRange(record, { startDayKey, endDayKey }, timeZone, nonWorkingDayKeys)`: the leave days of [record] in the range. */
suspend fun RulebookEngine.leaveDaysInRange(record: JsonObject, startDayKey: String, endDayKey: String, timeZone: String, nonWorkingDayKeys: List<String>): Double? =
    (call(
        "leaveDaysInRange",
        args(record, JsonObject(mapOf("startDayKey" to JsonPrimitive(startDayKey), "endDayKey" to JsonPrimitive(endDayKey))), JsonPrimitive(timeZone), strings(nonWorkingDayKeys)),
    ).valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()

/**
 * `parseHolidayDecisionNote(value)`: the manager's decision note as the rulebook reads it (trimmed text), or
 * `Answered(null)` when there is none; null when the script did not answer. iOS:
 * `CanonicalBusinessEngine.parseHolidayDecisionNote` (`Rulebook+AnnualLeave.swift`), worded by `leaveDecisionNoteText`
 * ("Manager note: …", 1.133.0 P159) on `HolidayRowView`.
 */
suspend fun RulebookEngine.parseHolidayDecisionNote(value: JsonElement?): Answered<String>? =
    when (val answer = call("parseHolidayDecisionNote", args(value ?: JsonNull)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        is JsonPrimitive -> if (answer.isString) Answered(answer.content) else null
        else -> null
    }

/** `annualLeaveTeamPeople({ viewer, people, roster })`: the people on this viewer's Team list, in input order. */
suspend fun RulebookEngine.annualLeaveTeamPeople(input: JsonObject): List<JsonObject>? =
    call("annualLeaveTeamPeople", args(input)).valueOrNull().objects()

/** `annualLeaveTeamTabVisible({ viewer, people, roster })`: admins, and anyone whose Team list is not empty. */
suspend fun RulebookEngine.annualLeaveTeamTabVisible(input: JsonObject): Boolean? =
    (call("annualLeaveTeamTabVisible", args(input)).valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull()

/** `annualLeaveTeamEmptyMessage(viewer)`: the Team list's empty-state line for this viewer. */
suspend fun RulebookEngine.annualLeaveTeamEmptyMessage(viewer: JsonObject): String? =
    (call("annualLeaveTeamEmptyMessage", args(viewer)).valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * `leaveDecisionList(viewer, requests, roster)` (1.196.0): the requests waiting for this viewer's decision
 * (`leaveDecisionQueue`), in the order the approver's list shows them, the
 * latest first day of leave on top (each request's `startDayKey`, as `parseHolidayDocument` gives it). iOS: no wrapper yet.
 */
suspend fun RulebookEngine.leaveDecisionList(viewer: JsonObject, requests: List<JsonObject>, roster: List<JsonObject>): List<JsonObject>? =
    call("leaveDecisionList", args(viewer, JsonArray(requests), JsonArray(roster))).valueOrNull().objects()

/**
 * `catalogueOperativePaySubjects(operatives, roster)`: the catalogue `operatives` rows with no account, as
 * `{ id, email, catalogueOperative: true }`. iOS adds the same rows to the Team candidates
 * (`AnnualLeavePersonBuilder.candidateRows`); `annualLeaveTeamPeople` lists them for admins.
 */
suspend fun RulebookEngine.catalogueOperativeSubjects(operatives: List<JsonObject>, roster: List<JsonObject>): List<JsonObject>? =
    call("catalogueOperativePaySubjects", args(JsonArray(operatives), JsonArray(roster))).valueOrNull().objects()

/**
 * Both halves of one `rosterPeople(users)` answer. Each half is null when the answer has no readable value for it
 * (`people` not a list of objects, `userIdAliases` not an object), so each caller keeps its own check: a caller that
 * needs [people] stops when [people] is null, Daily Overview stops when [userIdAliases] is null.
 */
data class RosterPeople(
    /** The roster's people, one per kept `users` document, with their same-email ids (`sameEmailUserIds`). */
    val people: List<JsonObject>?,
    /** Every folded same-email id → the id kept for that email. */
    val userIdAliases: JsonObject?,
)

/**
 * `rosterPeople(users)`: the roster's people and its same-email id aliases, from one engine call (not memoised).
 * Null when the engine had no answer or the answer is not an object. iOS: `CanonicalBusinessEngine.rosterPeople(_:)`
 * (`CanonicalBusinessEngine.swift` :3637), which also gives both halves; it treats a missing `userIdAliases` as `[:]`,
 * where Android leaves it null and Daily Overview says "Couldn't load the rules" (known issue #121).
 */
suspend fun RulebookEngine.rosterPeople(users: List<JsonObject>): RosterPeople? {
    val answer = call("rosterPeople", args(JsonArray(users.map(::withRosterMarks)))).valueOrNull() as? JsonObject ?: return null
    val given = users.associateBy { it["id"] }
    return RosterPeople(
        people = answer["people"].objects()?.map { row -> JsonObject(row.filterKeys { it !in ROSTER_MARKS || given[row["id"]]?.containsKey(it) == true }) },
        userIdAliases = answer["userIdAliases"] as? JsonObject,
    )
}

private val ROSTER_MARKS = setOf("admin", "listed")

/**
 * A person as `rosterPeople` reads them (`RosterDocument`): of two accounts on one email it keeps the admin's before all
 * others, and `listed` (on the Admins, Managers or Operatives list) is its last mark but one. Both are the reader's own
 * answers (`parseUserDocument`'s `accountKind`, `permissions`, `operativeMode`), given here so that every page keeps the
 * same account; web's `rosterDocument` gives the same two. The answer's rows come back without them. A row that says
 * either itself, or that has no `accountKind`, is sent as it is.
 */
private fun withRosterMarks(user: JsonObject): JsonObject {
    val kind = user.text("accountKind") ?: return user
    val yes = JsonPrimitive(true)
    val admin = kind == "admin"
    val listed = admin || user["operativeMode"] == yes || (user["permissions"] as? JsonObject)?.get("manager") == yes
    return JsonObject(mapOf("admin" to JsonPrimitive(admin), "listed" to JsonPrimitive(listed)) + user)
}

/**
 * [leaveRecordsForAccount] for many accounts, in trips of [tripSizeCarrying] (every call carries every record) (the Team calendar: iOS `teamLeaveRecords`).
 * Null if any answer is missing.
 */
suspend fun RulebookEngine.leaveRecordsForAccounts(records: List<JsonObject>, accounts: List<JsonObject>, operatives: List<JsonObject>): List<List<JsonObject>>? {
    if (accounts.isEmpty()) return emptyList()
    val recordsJson = JsonArray(records)
    val operativesJson = JsonArray(operatives)
    // Every call carries every record and the operatives: as many per trip as tripSizeCarrying allows (known issue #125).
    return batchInTrips(accounts.map { RuleCall("leaveRecordsForAccount", args(recordsJson, it, operativesJson)) }, TripSize.carrying(recordsJson, operativesJson))
        .map { answer -> answer.valueOrNull().objects() ?: return null }
}

/**
 * `annualLeaveEmploymentInput({ person, payProfile, privatePay, payProfileRead })`: the employment fields of a balance
 * from the person's pay record. `Answered(null)`: unreadable (the balance counts the whole year); null: no answer.
 * `payProfile` is `parsePayProfileDocument`'s answer (`{ subjectId, fields }`) or null. iOS:
 * `CanonicalBusinessEngine.annualLeaveEmploymentInput`. The only wrapper of this rule (known issue #110): Annual leave,
 * My Profile's figures and the Annual leave report all call it.
 */
suspend fun RulebookEngine.annualLeaveEmploymentInput(input: JsonObject): Answered<JsonObject>? =
    when (val value = call("annualLeaveEmploymentInput", args(input)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        is JsonObject -> Answered(value)
        else -> null
    }

/**
 * `annualLeaveBankHolidayRange(input)`: `{ startDayKey, endDayKey, years }`, the bank-holiday days a balance needs (the
 * previous leave year too, for carry-over). iOS: `CanonicalBusinessEngine.leaveBalanceBankHolidayYears`
 * (`myProfileBankHolidayRange`, which calls this).
 */
suspend fun RulebookEngine.annualLeaveBankHolidayRange(input: JsonObject): JsonObject? =
    call("annualLeaveBankHolidayRange", args(input)).valueOrNull() as? JsonObject

/** `annualLeaveBalance(input)`: the leave year's figures. iOS: `CanonicalBusinessEngine.annualLeaveBalanceFull`. */
suspend fun RulebookEngine.annualLeaveBalance(input: JsonObject): JsonObject? =
    call("annualLeaveBalance", args(input)).valueOrNull() as? JsonObject

/**
 * `annualLeaveBalanceNotes(balance, { showsEmploymentType })`: `{ proRata, notCounted, noAllowance }`, the notes under a
 * balance. iOS: `CanonicalBusinessEngine.annualLeaveBalanceNotes`.
 */
suspend fun RulebookEngine.annualLeaveBalanceNotes(balance: JsonObject, showsEmploymentType: Boolean): JsonObject? =
    call("annualLeaveBalanceNotes", args(balance, JsonObject(mapOf("showsEmploymentType" to JsonPrimitive(showsEmploymentType)))))
        .valueOrNull() as? JsonObject

/** `annualLeaveAdjustmentLabel(days)`: "+2 days", "−0.5 day". iOS: `CanonicalBusinessEngine.annualLeaveAdjustmentLabel`. */
suspend fun RulebookEngine.annualLeaveAdjustmentLabel(days: JsonElement): String? =
    (call("annualLeaveAdjustmentLabel", args(days)).valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content

/** `parseAnnualLeaveAdjustmentDocument(id, data)` per document; one it rejects is left out. iOS: the same reader. */
suspend fun RulebookEngine.parseAnnualLeaveAdjustments(documents: List<StoredDocument>): List<JsonObject>? =
    readEach("parseAnnualLeaveAdjustmentDocument", documents)

/**
 * `annualLeaveAdjustmentsForPerson(adjustments, personIds)`: the adjustments filed under any of [personIds] (without
 * case), oldest first (one with no creation time last). Rows are `parseAnnualLeaveAdjustmentDocument`'s answers. iOS:
 * no wrapper; `AnnualLeaveAdjustmentsModel.rows(for:)` filters and sorts the same way in Swift.
 */
suspend fun RulebookEngine.annualLeaveAdjustmentsForPerson(adjustments: List<JsonObject>, personIds: List<String>): List<JsonObject>? =
    call("annualLeaveAdjustmentsForPerson", args(JsonArray(adjustments), strings(personIds))).valueOrNull().objects()

/**
 * `annualLeaveAdjustmentDaysForYear(adjustments, yearKey)`: the days of the adjustments whose `yearKey` is [yearKey],
 * summed and snapped to half days (the sum `annualLeaveBalance` adds). iOS: no wrapper (only inside `annualLeaveBalance`).
 */
suspend fun RulebookEngine.annualLeaveAdjustmentDaysForYear(adjustments: List<JsonObject>, yearKey: String): Double? =
    (call("annualLeaveAdjustmentDaysForYear", args(JsonArray(adjustments), JsonPrimitive(yearKey)), memo = true).valueOrNull() as? JsonPrimitive)
        ?.takeUnless { it.isString }?.doubleOrNull

/** One row of [LeaveAdjustmentsCard], as `annualLeaveAdjustmentsCard` answers it: [negative] colours the amount red. */
data class LeaveAdjustmentRow(
    val id: String,
    val amount: String,
    val negative: Boolean,
    /** The stored reason, else "No reason given". */
    val reason: String,
    /** The organisation's day ("14 Dec 2026", else "Saving…"), with " · by {name}" when the author is shown. */
    val caption: String,
)

/** `annualLeaveAdjustmentsCard`'s answer: [title], the note while there is no paid allowance (else null) and the rows. */
data class LeaveAdjustmentsCard(val title: String, val notCountedNote: String?, val rows: List<LeaveAdjustmentRow>)

/**
 * `annualLeaveAdjustmentsCard({ adjustments, personIds, yearKey, timeZone, showAuthor, roster, hasAllowance })` (RULEBOOK
 * §36, P50): the person's adjustments (any of [personIds]) of exactly the leave year [yearKey], oldest first, each with
 * its amount, reason and the day it was made in the organisation's zone [timeZone], " · by {name}" from [roster] when
 * [showAuthor]. [adjustments] are `parseAnnualLeaveAdjustmentDocument`'s rows. iOS: `AnnualLeaveAdjustmentsCard`
 * (`AnnualLeaveAdjustmentViews.swift`), which P50 moves into this export. Null when the engine had no answer.
 */
suspend fun RulebookEngine.annualLeaveAdjustmentsCard(
    adjustments: List<JsonObject>,
    personIds: List<String>,
    yearKey: String,
    timeZone: String,
    showAuthor: Boolean,
    roster: List<JsonObject>,
    hasAllowance: Boolean,
): LeaveAdjustmentsCard? {
    val o = call("annualLeaveAdjustmentsCard", args(JsonObject(mapOf(
        "adjustments" to JsonArray(adjustments),
        "personIds" to strings(personIds),
        "yearKey" to JsonPrimitive(yearKey),
        "timeZone" to JsonPrimitive(timeZone),
        "showAuthor" to JsonPrimitive(showAuthor),
        "roster" to JsonArray(roster),
        "hasAllowance" to JsonPrimitive(hasAllowance),
    )))).valueOrNull() as? JsonObject ?: return null
    fun JsonElement?.textOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
    val note = o["notCountedNote"]
    val rows = o["rows"].objects()?.map { row ->
        LeaveAdjustmentRow(
            id = row["id"].textOrNull() ?: return null,
            amount = row["amount"].textOrNull() ?: return null,
            negative = (row["negative"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null,
            reason = row["reason"].textOrNull() ?: return null,
            caption = row["caption"].textOrNull() ?: return null,
        )
    } ?: return null
    return LeaveAdjustmentsCard(
        title = o["title"].textOrNull() ?: return null,
        notCountedNote = if (note == null || note is JsonNull) null else note.textOrNull() ?: return null,
        rows = rows,
    )
}

/**
 * `annualLeaveAdjustmentAuthorName(adjustment, roster)`: who made an adjustment, by its `createdBy` on [roster] (any id
 * they go by, without case), "Someone" when they are not on it. iOS: `CanonicalBusinessEngine.annualLeaveAdjustmentAuthorName`.
 */
suspend fun RulebookEngine.annualLeaveAdjustmentAuthorName(adjustment: JsonObject, roster: List<JsonObject>): String? =
    (call("annualLeaveAdjustmentAuthorName", args(adjustment, JsonArray(roster))).valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * `englishDayKeyText(dayKey, style)`: a day key as fixed English words (RULEBOOK §1, 1.121.0), for example
 * `dayShortMonthYear` "17 Nov 2026" ("Sept" for September). Empty for a key that is not a day. iOS: no typed wrapper;
 * `DailyOverviewView` calls it through `CanonicalBusinessEngine.callJSON`.
 */
suspend fun RulebookEngine.englishDayKeyText(dayKey: String, style: String): String? =
    (call("englishDayKeyText", args(JsonPrimitive(dayKey), JsonPrimitive(style)), memo = true).valueOrNull() as? JsonPrimitive)
        ?.takeIf { it.isString }?.content

/**
 * One answer per call, in order, in trips of [perTrip] ([batchInTrips]): each read by [read]. Null when any call had no
 * answer or its answer could not be read (all or nothing: never a list with a gap). No calls, no trip.
 */
private suspend fun <T> RulebookEngine.eachAnswer(calls: List<RuleCall>, perTrip: TripSize = TripSize.MOST, read: (JsonElement) -> T?): List<T>? {
    if (calls.isEmpty()) return emptyList()
    val answers = batchInTrips(calls, perTrip)
    if (answers.size != calls.size) return null
    return answers.map { answer -> read(answer.valueOrNull() ?: return null) ?: return null }
}

private fun JsonElement.textAnswer(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement.numberAnswer(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

/**
 * [annualLeaveAdjustmentDaysForYear] for each of [adjustmentLists] against the same [yearKey], in order and in trips of
 * [READ_EACH_PER_TRIP]. Null when any had no answer. The adjustments card asks it once per row (a one-day probe of the
 * row's `yearKey`) to list the rows the balance counts in that year. iOS: no wrapper (iOS compares `yearKey` in Swift).
 */
suspend fun RulebookEngine.annualLeaveAdjustmentDaysForYearEach(adjustmentLists: List<List<JsonObject>>, yearKey: String): List<Double>? {
    val year = JsonPrimitive(yearKey)
    return eachAnswer(adjustmentLists.map { RuleCall("annualLeaveAdjustmentDaysForYear", args(JsonArray(it), year)) }) { it.numberAnswer() }
}

/**
 * [annualLeaveAdjustmentLabel] for each of [days], in order and in trips of [READ_EACH_PER_TRIP]. Null when any had no
 * answer. iOS: `CanonicalBusinessEngine.annualLeaveAdjustmentLabel`, one row at a time.
 */
suspend fun RulebookEngine.annualLeaveAdjustmentLabels(days: List<JsonElement>): List<String>? =
    eachAnswer(days.map { RuleCall("annualLeaveAdjustmentLabel", args(it)) }) { it.textAnswer() }

/**
 * [annualLeaveAdjustmentAuthorName] for each of [adjustments] over the same [roster], in order. Every call carries the
 * whole roster, so as many go per trip as [tripSizeCarrying] allows (known issue #125). Null when any had no answer.
 * iOS: `CanonicalBusinessEngine.annualLeaveAdjustmentAuthorName`, one row at a time.
 */
suspend fun RulebookEngine.annualLeaveAdjustmentAuthorNames(adjustments: List<JsonObject>, roster: List<JsonObject>): List<String>? {
    val rosterJson = JsonArray(roster)
    return eachAnswer(adjustments.map { RuleCall("annualLeaveAdjustmentAuthorName", args(it, rosterJson)) }, TripSize.carrying(rosterJson)) { it.textAnswer() }
}

/**
 * [englishDayKeyText] for each of [dayKeys] in the same [style], in order and in trips of [READ_EACH_PER_TRIP]. As the
 * single wrapper, an empty text (a key that is not a day) is the rule's answer and is given back as it is; null only
 * when any had no answer. iOS: no typed wrapper (`CanonicalBusinessEngine.callJSON("englishDayKeyText", …)`).
 */
suspend fun RulebookEngine.englishDayKeyTexts(dayKeys: List<String>, style: String): List<String>? {
    val styleJson = JsonPrimitive(style)
    return eachAnswer(dayKeys.map { RuleCall("englishDayKeyText", args(JsonPrimitive(it), styleJson)) }) { it.textAnswer() }
}

/** [leaveDayKind] for many (records, day) pairs in trips of [READ_EACH_PER_TRIP]. Null if any answer is missing. */
suspend fun RulebookEngine.leaveDayKinds(asks: List<Pair<List<JsonObject>, String>>, timeZone: String, nonWorkingDayKeys: List<String>): List<JsonObject>? {
    if (asks.isEmpty()) return emptyList()
    val zone = JsonPrimitive(timeZone)
    val nonWorking = strings(nonWorkingDayKeys)
    return batchInTrips(asks.map { (records, day) -> RuleCall("leaveDayKind", args(JsonArray(records), JsonPrimitive(day), zone, nonWorking)) })
        .map { answer -> answer.valueOrNull() as? JsonObject ?: return null }
}
