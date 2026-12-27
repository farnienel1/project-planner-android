package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

// Pay: timesheets, overtime, price work and expenses (RULEBOOK §4.5, §8, §26; web `lib/canonical/userTimesheetAccess.ts`,
// `userTimesheetQueue.ts`, `timesheetPeriod.ts`, `timesheetRevisions.ts`, `timesheetTotals.ts`, `paymentRuns.ts`,
// `payePayrun.ts`, `payeOvertime.ts`, `payeClaims.ts`, `payeClaimReviews.ts`, `payProfile.ts`). iOS: the
// `CanonicalBusinessEngine` wrappers of the same names (`UserTimesheetAccessRulebook`, `UserTimesheetQueueRulebook`,
// `Rulebook+Timesheets.swift`, `Rulebook+TimesheetRevisions.swift`, `Rulebook+PayeOvertime.swift`,
// `Rulebook+PayeClaims.swift`). Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun str(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

private fun JsonElement?.textValue(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.boolValue(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.numberValue(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

private fun JsonElement?.textList(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

private fun options(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))

/**
 * One answer per row, in order, in trips of [perTrip] ([batchInTrips]; [READ_EACH_PER_TRIP] unless every row carries a
 * large shared argument, [tripSizeCarrying]). Null when any row had no answer, or the answers do not match the rows.
 */
private suspend fun RulebookEngine.each(function: String, rows: List<JsonArray>, perTrip: TripSize = TripSize.MOST): List<JsonElement>? {
    if (rows.isEmpty()) return emptyList()
    val answers = batchInTrips(rows.map { RuleCall(function, it) }, perTrip)
    if (answers.size != rows.size) return null
    return answers.map { (it as? RuleAnswer.Value)?.json ?: return null }
}

// MARK: - People (who they are, who sees whom)

/** `taskViewerRole(user)` for every row, in trips of [READ_EACH_PER_TRIP]: the `StaffAccountRole` each access rule reads. */
suspend fun RulebookEngine.taskViewerRoles(users: List<JsonObject>): List<JsonObject>? =
    each("taskViewerRole", users.map { args(it) })?.map { it as? JsonObject ?: return null }

/** `timesheetSelfSigned(user)` for every row: whose sheet needs no line-manager counter-signature. */
suspend fun RulebookEngine.timesheetSelfSignedAll(users: List<JsonObject>): List<Boolean>? =
    each("timesheetSelfSigned", users.map { args(it) })?.map { it.boolValue() ?: return null }

/**
 * `personIdSet(person, roster)` for every person; every call carries the whole roster, so as many go per trip as
 * [tripSizeCarrying] allows. iOS: `RulebookPeople.ownerIds`.
 */
suspend fun RulebookEngine.personIdSets(people: List<JsonObject>, roster: List<JsonObject>): List<List<String>>? {
    val all = JsonArray(roster)
    return each("personIdSet", people.map { args(it, all) }, TripSize.carrying(all))?.map { it.textList() ?: return null }
}

/**
 * `lineManagerSummary(person, roster).label` for every person ("Not set", "No line manager", names); every call carries
 * the whole roster ([tripSizeCarrying]).
 */
suspend fun RulebookEngine.lineManagerLabels(people: List<JsonObject>, roster: List<JsonObject>): List<String>? {
    val all = JsonArray(roster)
    return each("lineManagerSummary", people.map { args(it, all) }, TripSize.carrying(all))?.map { ((it as? JsonObject)?.get("label")).textValue() ?: return null }
}

/** `seesEveryUserTimesheet(role)`: admins see every person's timesheet, managers their reports. */
suspend fun RulebookEngine.seesEveryUserTimesheet(role: JsonObject): Boolean? =
    call("seesEveryUserTimesheet", args(role)).valueOrNull().boolValue()

/** `canOpenUserTimesheets({ viewer, members, rosterLoading })`. iOS: `UserStore.canAccessOperativeTimesheets`. */
suspend fun RulebookEngine.canOpenUserTimesheets(input: JsonObject): Boolean? =
    call("canOpenUserTimesheets", args(input)).valueOrNull().boolValue()

/** `userTimesheetSubjects({ viewer, members })`: the member ids the viewer may open on User Timesheets. */
suspend fun RulebookEngine.userTimesheetSubjects(input: JsonObject): List<String>? =
    call("userTimesheetSubjects", args(input)).valueOrNull().objects()?.map { it.text("userId") ?: return null }

/** `exportedTimesheetHistorySubjects({ viewer, members })`: `{ userId, own }` rows whose exported sheets the viewer sees. */
suspend fun RulebookEngine.exportedTimesheetHistorySubjects(input: JsonObject): List<JsonObject>? =
    call("exportedTimesheetHistorySubjects", args(input)).valueOrNull().objects()

/**
 * `userTimesheetQueue({ viewer, members, sheets, timeZone })`: one row per person and pay run with its bucket
 * (`unsigned`, `awaiting`, `signed`, `exported`). iOS: `UserTimesheetQueueRulebook.rows`.
 */
suspend fun RulebookEngine.userTimesheetQueue(input: JsonObject): List<JsonObject>? =
    call("userTimesheetQueue", args(input)).valueOrNull().objects()

/** `showsMyTimesheets(user, { startDayKey, endDayKey }, timeZone)`: self-employed on a day of the run. */
suspend fun RulebookEngine.showsMyTimesheets(user: JsonObject, startDayKey: String, endDayKey: String, timeZone: String): Boolean? =
    call(
        "showsMyTimesheets",
        args(user, options("startDayKey" to JsonPrimitive(startDayKey), "endDayKey" to JsonPrimitive(endDayKey)), JsonPrimitive(timeZone)),
    ).valueOrNull().boolValue()

/** [showsMyTimesheets] of [user] for each of [periods] (first and last day), in their order: a list of pay runs in one call. */
suspend fun RulebookEngine.showsMyTimesheetsEach(user: JsonObject, periods: List<Pair<String, String>>, timeZone: String): List<Boolean>? =
    each("showsMyTimesheets", periods.map { (start, end) ->
        args(user, options("startDayKey" to JsonPrimitive(start), "endDayKey" to JsonPrimitive(end)), JsonPrimitive(timeZone))
    })?.map { it.boolValue() ?: return null }

// MARK: - Payment runs and periods

/** `formatPaymentRunDay(dayKey)`: "Fri 6 Nov". */
suspend fun RulebookEngine.formatPaymentRunDay(dayKey: String): String? =
    call("formatPaymentRunDay", args(JsonPrimitive(dayKey)), memo = true).valueOrNull().textValue()

// MARK: - Timesheet documents

/** `timesheetDocumentId(userId, startDayKey, timeZone)`: `timesheet_{uid}_{unix}`, never built by hand. */
suspend fun RulebookEngine.timesheetDocumentId(userId: String, startDayKey: String, timeZone: String): String? =
    call("timesheetDocumentId", args(JsonPrimitive(userId), JsonPrimitive(startDayKey), JsonPrimitive(timeZone))).valueOrNull().textValue()
        ?.takeIf { it.isNotEmpty() }

/** [timesheetDocumentId] of [userId] for each pay run starting on [startDayKeys], in their order: a list of pay runs in one call. */
suspend fun RulebookEngine.timesheetDocumentIds(userId: String, startDayKeys: List<String>, timeZone: String): List<String>? =
    each("timesheetDocumentId", startDayKeys.map { args(JsonPrimitive(userId), JsonPrimitive(it), JsonPrimitive(timeZone)) })
        ?.map { it.textValue()?.takeIf(String::isNotEmpty) ?: return null }

/** `timesheetDocumentSubjectId(documentId)`: the users id a timesheet id names ('' when not a timesheet id). */
suspend fun RulebookEngine.timesheetDocumentSubjectId(documentId: String): String? =
    call("timesheetDocumentSubjectId", args(JsonPrimitive(documentId))).valueOrNull().textValue()

/** `parseTimesheetRevisionDocId(documentId)`: `{ documentId, baseDocumentId, revision }`, or null. */
suspend fun RulebookEngine.parseTimesheetRevisionDocId(documentId: String): JsonObject? =
    call("parseTimesheetRevisionDocId", args(JsonPrimitive(documentId))).valueOrNull() as? JsonObject

/** `timesheetRevisionLabel(revision)`: "REV 1", '' for the original. */
suspend fun RulebookEngine.timesheetRevisionLabel(revision: Int): String? =
    call("timesheetRevisionLabel", args(JsonPrimitive(revision)), memo = true).valueOrNull().textValue()

/**
 * `timesheetVersionsForPeriod(documents)` then `timesheetLatestVersion` of each chain: one stored version per pay run
 * (the latest), as `{ documentId, baseDocumentId, revision, exported, signedOff, data }`. iOS: `FirebaseBackend.collapseTimesheetVersions`.
 */
suspend fun RulebookEngine.latestTimesheetVersions(documents: List<StoredDocument>): List<JsonObject>? {
    val rows = JsonArray(documents.map { JsonObject(mapOf("documentId" to JsonPrimitive(it.id), "data" to it.data)) })
    val chains = (call("timesheetVersionsForPeriod", args(rows)).valueOrNull() as? JsonArray) ?: return null
    return each("timesheetLatestVersion", chains.map { args(it) })?.mapNotNull { it as? JsonObject }
}

/** `timesheetStoredStartDayKey(weekStart, timeZone)`: the organisation day of a stored instant ('' when none). */
suspend fun RulebookEngine.timesheetStoredDayKeys(values: List<JsonElement?>, timeZone: String): List<String>? =
    each("timesheetStoredStartDayKey", values.map { args(it ?: JsonNull, JsonPrimitive(timeZone)) })?.map { it.textValue() ?: return null }

/**
 * `ownTimesheetPerPeriod(sheets, currentUserId)` (RULEBOOK §8, 1.179.0): the one of a person's stored sheets to list for each
 * pay run, newest first, each as it was given: the one under the login they have now, else the last one read of their other
 * ids. Each is `{ userId, weekStart, startDayKey, endDayKey, … }`, the latest version of its sheet: the id it is filed under,
 * the stored instant in epoch ms ([documentInstantsMs]) and its pay run ([resolveTimesheetPeriod]). iOS: not called yet,
 * `MyTimesheetsHubView`'s `ownPeriods` is its own.
 */
suspend fun RulebookEngine.ownTimesheetPerPeriod(sheets: List<JsonObject>, currentUserId: String): List<JsonObject>? =
    call("ownTimesheetPerPeriod", args(JsonArray(sheets), JsonPrimitive(currentUserId))).valueOrNull().objects()

/** `timesheetSheetHasActivity(data)` of each stored sheet: whether anything is on it (a signature, an entry, a note). iOS: `TimesheetSheetTarget.olderSheets`. */
suspend fun RulebookEngine.timesheetSheetsHaveActivity(sheets: List<JsonObject>): List<Boolean>? =
    each("timesheetSheetHasActivity", sheets.map { args(it) })?.map { it.boolValue() ?: return null }

/** One of a person's stored sheets as [pickTimesheetRowForPeriod] weighs it. [endDayKey] null: its first day alone says which pay run it is. */
data class TimesheetPeriodRow(val startDayKey: String, val endDayKey: String?, val hasActivity: Boolean)

/** `pickTimesheetRowForPeriod(rows, { startDayKey, endDayKey })`: which of [rows] is that pay run's sheet, -1 when none is. iOS: the wrapper of the same name. */
suspend fun RulebookEngine.pickTimesheetRowForPeriod(rows: List<TimesheetPeriodRow>, startDayKey: String, endDayKey: String): Int? =
    call("pickTimesheetRowForPeriod", args(
        JsonArray(rows.map { options("startDayKey" to JsonPrimitive(it.startDayKey), "endDayKey" to str(it.endDayKey), "hasActivity" to JsonPrimitive(it.hasActivity)) }),
        options("startDayKey" to JsonPrimitive(startDayKey), "endDayKey" to JsonPrimitive(endDayKey)),
    )).valueOrNull().numberValue()?.toInt()

/** `resolveTimesheetPeriod({ storedStartDayKey, storedEndDayKey, currentPeriod })`: `{ startDayKey, endDayKey }`. */
suspend fun RulebookEngine.resolveTimesheetPeriod(start: String, end: String?, currentStart: String, currentEnd: String): JsonObject? =
    call(
        "resolveTimesheetPeriod",
        args(options(
            "storedStartDayKey" to JsonPrimitive(start),
            "storedEndDayKey" to str(end),
            "currentPeriod" to options("startDayKey" to JsonPrimitive(currentStart), "endDayKey" to JsonPrimitive(currentEnd)),
        )),
    ).valueOrNull() as? JsonObject

/** `parseTimesheetStatusFields(data)`: signatures and export of a stored sheet. */
suspend fun RulebookEngine.parseTimesheetStatusFields(data: JsonObject): JsonObject? =
    call("parseTimesheetStatusFields", args(data)).valueOrNull() as? JsonObject

/** [parseTimesheetStatusFields] of each of [sheets], in order, in trips ([batchInTrips]); null when any had no answer. */
suspend fun RulebookEngine.parseTimesheetStatusFieldsEach(sheets: List<JsonObject>): List<JsonObject>? =
    batchInTrips(sheets.map { RuleCall("parseTimesheetStatusFields", args(it)) }).map { it.valueOrNull() as? JsonObject ?: return null }

/**
 * `timesheetListBucket(fields, hasLineManager, change)`: `unsigned`, `awaiting`, `signed` or `exported`. [change]: the
 * sheet's booking change, when it has one; it moves a signed sheet back to whoever has to sign it again. iOS:
 * `TimesheetDraftStore.listBucket`.
 */
suspend fun RulebookEngine.timesheetListBucket(fields: JsonObject, hasLineManager: Boolean, change: JsonObject? = null): String? =
    call("timesheetListBucket", JsonArray(listOfNotNull(fields, JsonPrimitive(hasLineManager), change))).valueOrNull().textValue()

/** `isTimesheetOperativeSigned(fields)`. */
suspend fun RulebookEngine.isTimesheetOperativeSigned(fields: JsonObject): Boolean? =
    call("isTimesheetOperativeSigned", args(fields)).valueOrNull().boolValue()

/** `isTimesheetManagerSigned(fields)`. */
suspend fun RulebookEngine.isTimesheetManagerSigned(fields: JsonObject): Boolean? =
    call("isTimesheetManagerSigned", args(fields)).valueOrNull().boolValue()

/** `isTimesheetExported(fields)`. */
suspend fun RulebookEngine.isTimesheetExported(fields: JsonObject): Boolean? =
    call("isTimesheetExported", args(fields)).valueOrNull().boolValue()

/**
 * `parseTimesheetEntries(sheetDocId, sheet, { timeZone, organizationId, ownerUserIds })`: `{ expenseEntries,
 * priceWorkEntries }`. [ownerUserIds]: further ids the sheet's person goes by, so evidence they uploaded under a newer id
 * stays on a sheet filed under an older one.
 */
suspend fun RulebookEngine.parseTimesheetEntries(
    documentId: String, sheet: JsonObject, timeZone: String, organizationId: String, ownerUserIds: List<String> = emptyList(),
): JsonObject? =
    call("parseTimesheetEntries", timesheetEntriesArgs(documentId, sheet, timeZone, organizationId, ownerUserIds)).valueOrNull() as? JsonObject

private fun timesheetEntriesArgs(documentId: String, sheet: JsonObject, timeZone: String, organizationId: String, ownerUserIds: List<String>): JsonArray {
    val given = mapOf("timeZone" to JsonPrimitive(timeZone), "organizationId" to JsonPrimitive(organizationId))
    val owners = if (ownerUserIds.isEmpty()) emptyMap() else mapOf("ownerUserIds" to JsonArray(ownerUserIds.map(::JsonPrimitive)))
    return args(JsonPrimitive(documentId), sheet, JsonObject(given + owners))
}

/** [parseTimesheetEntries] of many sheets, in batches: `{ id, entries }` each, as [timesheetClaimRows] takes them. */
suspend fun RulebookEngine.timesheetClaimSheets(
    sheets: List<StoredDocument>, timeZone: String, organizationId: String, ownerUserIds: List<String>,
): List<JsonObject>? {
    val entries = each("parseTimesheetEntries", sheets.map { timesheetEntriesArgs(it.id, it.data, timeZone, organizationId, ownerUserIds) }) ?: return null
    return sheets.zip(entries) { sheet, read -> JsonObject(mapOf("id" to JsonPrimitive(sheet.id), "entries" to (read as? JsonObject ?: return null))) }
}

/**
 * `timesheetTotals({ sheet, payrollLines: [], extrasMode: 'decided' })`. With no payroll lines the money is right only
 * when a signed snapshot made it (`source` `override`); callers show it only then.
 */
suspend fun RulebookEngine.timesheetSnapshotTotals(sheet: JsonObject): JsonObject? =
    call(
        "timesheetTotals",
        args(options("sheet" to sheet, "payrollLines" to JsonArray(emptyList()), "extrasMode" to JsonPrimitive("decided"))),
    ).valueOrNull() as? JsonObject

// MARK: - Overtime (PAYE)

/** `overtimeHubAccess({ viewer, roster })`: `{ showButton, mine, users }`. */
suspend fun RulebookEngine.overtimeHubAccess(viewer: JsonObject, roster: List<JsonObject>): JsonObject? =
    call("overtimeHubAccess", args(options("viewer" to viewer, "roster" to JsonArray(roster)))).valueOrNull() as? JsonObject

/** `overtimeUserSubjects(viewer, roster)`: whose overtime the viewer sees under Users'. */
suspend fun RulebookEngine.overtimeUserSubjects(viewer: JsonObject, roster: List<JsonObject>): List<String>? =
    call("overtimeUserSubjects", args(viewer, JsonArray(roster))).valueOrNull().textList()

/** `payePastPayruns(organization, todayKey)`: earlier PAYE payruns, newest first. */
suspend fun RulebookEngine.payePastPayruns(organization: JsonObject, todayKey: String): List<JsonObject>? =
    call("payePastPayruns", args(organization, JsonPrimitive(todayKey))).valueOrNull().objects()

/**
 * `payeCustomRange(start, end)`: the two `YYYY-MM-DD` days in order (`{ start, end }`), for Custom date range (RULEBOOK
 * §25, §26: the only range that works until a PAYE payday is set). Null when the engine had no answer; an [Answered]
 * with a null value when the rulebook refused the days (not both day keys). iOS: `CanonicalBusinessEngine.payeCustomRange`
 * (`Rulebook+PayeOvertime.swift` :735).
 */
suspend fun RulebookEngine.payeCustomRange(start: String, end: String): Answered<Pair<String, String>>? =
    when (val v = call("payeCustomRange", args(JsonPrimitive(start), JsonPrimitive(end))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        is JsonObject -> {
            val from = v["start"].textValue()
            val to = v["end"].textValue()
            if (from == null || to == null) null else Answered(from to to)
        }
        else -> null
    }

/** `formatPayePayrunDay(dayKey)`: "25 Nov". */
suspend fun RulebookEngine.formatPayePayrunDay(dayKey: String): String? =
    call("formatPayePayrunDay", args(JsonPrimitive(dayKey)), memo = true).valueOrNull().textValue()

/** `isPayeAccount(user)`: PAYE employment. */
suspend fun RulebookEngine.isPayeAccount(user: JsonObject): Boolean? =
    call("isPayeAccount", args(user)).valueOrNull().boolValue()

/** [isPayeAccount] of each of [users], in order. Null when any had no answer. */
suspend fun RulebookEngine.arePayeAccounts(users: List<JsonObject>): List<Boolean>? {
    if (users.isEmpty()) return emptyList()
    return batchInTrips(users.map { RuleCall("isPayeAccount", args(it)) }).map { it.valueOrNull().boolValue() ?: return null }
}

/** `overtimePersonIds({ person, roster, operatives })`: every id the person's bookings and claims are filed under. */
suspend fun RulebookEngine.overtimePersonIds(person: JsonObject, roster: List<JsonObject>, operatives: List<JsonObject>): List<String>? =
    call("overtimePersonIds", args(options("person" to person, "roster" to JsonArray(roster), "operatives" to JsonArray(operatives))))
        .valueOrNull().textList()

/**
 * [overtimePersonIds] for each of [people], in order. Every call carries the whole [roster] and [operatives], so as many go per trip as
 * [tripSizeCarrying] allows. Null when any had no answer.
 */
suspend fun RulebookEngine.overtimePersonIdsEach(people: List<JsonObject>, roster: List<JsonObject>, operatives: List<JsonObject>): List<List<String>>? {
    val lists = arrayOf("roster" to JsonArray(roster), "operatives" to JsonArray(operatives))
    return each("overtimePersonIds", people.map { args(options("person" to it, *lists)) }, TripSize.carrying(*lists.map { it.second }.toTypedArray()))
        ?.map { it.textList() ?: return null }
}

/** `payeOvertimeLines({ personIds, bookings, organization, timeZone, range, reviews, requests, names, jobs })`. */
suspend fun RulebookEngine.payeOvertimeLines(input: JsonObject): List<JsonObject>? =
    call("payeOvertimeLines", args(input)).valueOrNull().objects()

/** `overtimeLinesTotal(lines)`: total overtime hours (cancelled, deleted and declined count 0). */
suspend fun RulebookEngine.overtimeLinesTotal(lines: List<JsonObject>): Double? =
    call("overtimeLinesTotal", args(JsonArray(lines))).valueOrNull().numberValue()

/** `parseOvertimeRequestDocument(id, data)` for every document. */
suspend fun RulebookEngine.parseOvertimeRequests(documents: List<StoredDocument>): List<JsonObject>? =
    readEach("parseOvertimeRequestDocument", documents)

/**
 * `overtimeNotificationRange({ organization, todayKey, rangeStart, rangeEnd, dayKey })`: the payrun an overtime notice
 * opens, `{ range, start, end }`, or `Answered(null)` when it names no usable day. iOS:
 * `CanonicalBusinessEngine.overtimeNotificationRange` (`OvertimeDeepLinkView`).
 */
suspend fun RulebookEngine.overtimeNotificationRange(
    organization: JsonObject, todayKey: String, rangeStart: String?, rangeEnd: String?, dayKey: String?,
): Answered<JsonObject>? =
    when (val v = call("overtimeNotificationRange", args(options(
        "organization" to organization,
        "todayKey" to JsonPrimitive(todayKey),
        "rangeStart" to str(rangeStart),
        "rangeEnd" to str(rangeEnd),
        "dayKey" to str(dayKey),
    ))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> (v as? JsonObject)?.let { Answered(it) }
    }

/** `parseOvertimeReviewDocument(id, data)` for every document. */
suspend fun RulebookEngine.parseOvertimeReviews(documents: List<StoredDocument>): List<JsonObject>? =
    readEach("parseOvertimeReviewDocument", documents)

// MARK: - Price work and expenses (PAYE claims)

/** `canViewPayeClaims(viewer, subject, roster)`. */
suspend fun RulebookEngine.canViewPayeClaims(viewer: JsonObject, subject: JsonObject, roster: List<JsonObject>): Boolean? =
    call("canViewPayeClaims", args(viewer, subject, JsonArray(roster))).valueOrNull().boolValue()

/** `parsePriceWorkDocument` / `parseExpenseDocument(id, data, { timeZone, organizationId })` for every document. */
suspend fun RulebookEngine.parsePayeClaims(kind: String, documents: List<StoredDocument>, timeZone: String, organizationId: String): List<JsonObject>? =
    readEach(
        if (kind == "expense") "parseExpenseDocument" else "parsePriceWorkDocument",
        documents,
        listOf(options("timeZone" to JsonPrimitive(timeZone), "organizationId" to JsonPrimitive(organizationId))),
    )

/** `parsePayeClaimReviewDocument(id, data)` for every document. */
suspend fun RulebookEngine.parsePayeClaimReviews(documents: List<StoredDocument>): List<JsonObject>? =
    readEach("parsePayeClaimReviewDocument", documents)

/** `payeClaimsInRange(items, { start, end })`: the items of a range, oldest first. */
suspend fun RulebookEngine.payeClaimsInRange(items: List<JsonObject>, start: String, end: String): List<JsonObject>? =
    call("payeClaimsInRange", args(JsonArray(items), options("start" to JsonPrimitive(start), "end" to JsonPrimitive(end)))).valueOrNull().objects()

/**
 * `payeClaimListRow(item, currency)` for every item: `{ title, figure, subtitle }`. [currency] is the organisation's
 * (never null: the rulebook's `formatMoney` would print pounds for a missing one, known issue #118). iOS:
 * `CanonicalBusinessEngine.payeClaimListRow(_:currency: String)` (`Rulebook+PayeClaims.swift` :507).
 */
suspend fun RulebookEngine.payeClaimListRows(items: List<JsonObject>, currency: String): List<JsonObject>? =
    each("payeClaimListRow", items.map { args(it, JsonPrimitive(currency)) })?.map { it as? JsonObject ?: return null }

/** `payeClaimReviewState(item, reviews).label` for every item ("Needs review", "Approved", "Rejected"). */
suspend fun RulebookEngine.payeClaimReviewLabels(items: List<JsonObject>, reviews: List<JsonObject>): List<JsonObject>? {
    val all = JsonArray(reviews)
    return each("payeClaimReviewState", items.map { args(it, all) }, TripSize.carrying(all))?.map { it as? JsonObject ?: return null }
}

/** `payeClaimsTotal(items)`: the sum, to the penny. */
suspend fun RulebookEngine.payeClaimsTotal(items: List<JsonObject>): Double? =
    call("payeClaimsTotal", args(JsonArray(items))).valueOrNull().numberValue()
