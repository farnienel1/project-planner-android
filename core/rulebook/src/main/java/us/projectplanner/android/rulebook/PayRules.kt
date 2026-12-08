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

/** One answer per row, in one engine trip. Null when any row had no answer. */
private suspend fun RulebookEngine.each(function: String, rows: List<JsonArray>): List<JsonElement>? {
    if (rows.isEmpty()) return emptyList()
    return batch(rows.map { RuleCall(function, it) }).map { (it as? RuleAnswer.Value)?.json ?: return null }
}

/** A text constant of the packed script (`OVERTIME_HUB_LABEL`…). iOS: `CanonicalBusinessEngine.overtimeText`. */
suspend fun RulebookEngine.textConstant(name: String): String? = constant(name).valueOrNull().textValue()

// MARK: - People (who they are, who sees whom)

/** `taskViewerRole(user)` for every row, in one trip: the `StaffAccountRole` each access rule reads. */
suspend fun RulebookEngine.taskViewerRoles(users: List<JsonObject>): List<JsonObject>? =
    each("taskViewerRole", users.map { args(it) })?.map { it as? JsonObject ?: return null }

/** `timesheetSelfSigned(user)` for every row: whose sheet needs no line-manager counter-signature. */
suspend fun RulebookEngine.timesheetSelfSignedAll(users: List<JsonObject>): List<Boolean>? =
    each("timesheetSelfSigned", users.map { args(it) })?.map { it.boolValue() ?: return null }

/** `personIdSet(person, roster)` for every person, in one trip. iOS: `RulebookPeople.ownerIds`. */
suspend fun RulebookEngine.personIdSets(people: List<JsonObject>, roster: List<JsonObject>): List<List<String>>? {
    val all = JsonArray(roster)
    return each("personIdSet", people.map { args(it, all) })?.map { it.textList() ?: return null }
}

/** `lineManagerSummary(person, roster).label` for every person ("Not set", "No line manager", names). */
suspend fun RulebookEngine.lineManagerLabels(people: List<JsonObject>, roster: List<JsonObject>): List<String>? {
    val all = JsonArray(roster)
    return each("lineManagerSummary", people.map { args(it, all) })?.map { ((it as? JsonObject)?.get("label")).textValue() ?: return null }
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

/** `canViewPersonPay(viewer, subject, roster, { context })`. [context] is `profile` or `timesheetReview`. */
suspend fun RulebookEngine.canViewPersonPay(viewer: JsonObject, subject: JsonObject, roster: List<JsonObject>, context: String): Boolean? =
    call("canViewPersonPay", args(viewer, subject, JsonArray(roster), options("context" to JsonPrimitive(context)))).valueOrNull().boolValue()

// MARK: - Payment runs and periods

/** `parseInvoicing(organization.invoicing)`: the organisation's payment-run settings with their defaults. */
suspend fun RulebookEngine.parseInvoicing(invoicing: JsonObject?): JsonObject? =
    call("parseInvoicing", args(invoicing ?: JsonObject(emptyMap()))).valueOrNull() as? JsonObject

/**
 * `activePaymentRunSummary(invoicing, now, timeZone)`: `{ notConfigured }` or `{ start, end, payDate, label }`, the
 * run containing the organisation's today.
 */
suspend fun RulebookEngine.activePaymentRunSummary(invoicing: JsonObject?, nowIso: String, timeZone: String): JsonObject? =
    call("activePaymentRunSummary", args(invoicing ?: JsonNull, JsonPrimitive(nowIso), JsonPrimitive(timeZone))).valueOrNull() as? JsonObject

/** `formatPaymentRunDay(dayKey)`: "Fri 6 Nov". */
suspend fun RulebookEngine.formatPaymentRunDay(dayKey: String): String? =
    call("formatPaymentRunDay", args(JsonPrimitive(dayKey)), memo = true).valueOrNull().textValue()

/** `resolveOrganizationCurrency(organization)`: the organisation's ISO currency code. */
suspend fun RulebookEngine.resolveOrganizationCurrency(organization: JsonObject): String? =
    call("resolveOrganizationCurrency", args(organization)).valueOrNull().textValue()

/** `formatMoney(amount, currency)`: "£12.50". */
suspend fun RulebookEngine.formatMoney(amount: Double, currency: String?): String? =
    call("formatMoney", args(JsonPrimitive(amount), str(currency)), memo = true).valueOrNull().textValue()

// MARK: - Timesheet documents

/** `timesheetDocumentId(userId, startDayKey, timeZone)`: `timesheet_{uid}_{unix}`, never built by hand. */
suspend fun RulebookEngine.timesheetDocumentId(userId: String, startDayKey: String, timeZone: String): String? =
    call("timesheetDocumentId", args(JsonPrimitive(userId), JsonPrimitive(startDayKey), JsonPrimitive(timeZone))).valueOrNull().textValue()
        ?.takeIf { it.isNotEmpty() }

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
 * (the latest), as `{ documentId, revision, exported, signedOff, data }`. iOS: `FirebaseBackend.collapseTimesheetVersions`.
 */
suspend fun RulebookEngine.latestTimesheetVersions(documents: List<StoredDocument>): List<JsonObject>? {
    val rows = JsonArray(documents.map { JsonObject(mapOf("documentId" to JsonPrimitive(it.id), "data" to it.data)) })
    val chains = (call("timesheetVersionsForPeriod", args(rows)).valueOrNull() as? JsonArray) ?: return null
    return each("timesheetLatestVersion", chains.map { args(it) })?.mapNotNull { it as? JsonObject }
}

/** `timesheetStoredStartDayKey(weekStart, timeZone)`: the organisation day of a stored instant ('' when none). */
suspend fun RulebookEngine.timesheetStoredDayKeys(values: List<JsonElement?>, timeZone: String): List<String>? =
    each("timesheetStoredStartDayKey", values.map { args(it ?: JsonNull, JsonPrimitive(timeZone)) })?.map { it.textValue() ?: return null }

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

/** `timesheetListBucket(fields, hasLineManager)`: `unsigned`, `awaiting`, `signed` or `exported`. */
suspend fun RulebookEngine.timesheetListBucket(fields: JsonObject, hasLineManager: Boolean): String? =
    call("timesheetListBucket", args(fields, JsonPrimitive(hasLineManager))).valueOrNull().textValue()

/** `isTimesheetOperativeSigned(fields)`. */
suspend fun RulebookEngine.isTimesheetOperativeSigned(fields: JsonObject): Boolean? =
    call("isTimesheetOperativeSigned", args(fields)).valueOrNull().boolValue()

/** `isTimesheetManagerSigned(fields)`. */
suspend fun RulebookEngine.isTimesheetManagerSigned(fields: JsonObject): Boolean? =
    call("isTimesheetManagerSigned", args(fields)).valueOrNull().boolValue()

/** `isTimesheetExported(fields)`. */
suspend fun RulebookEngine.isTimesheetExported(fields: JsonObject): Boolean? =
    call("isTimesheetExported", args(fields)).valueOrNull().boolValue()

/** `parseTimesheetEntries(sheetDocId, sheet, { timeZone, organizationId })`: `{ expenseEntries, priceWorkEntries }`. */
suspend fun RulebookEngine.parseTimesheetEntries(documentId: String, sheet: JsonObject, timeZone: String, organizationId: String): JsonObject? =
    call(
        "parseTimesheetEntries",
        args(JsonPrimitive(documentId), sheet, options("timeZone" to JsonPrimitive(timeZone), "organizationId" to JsonPrimitive(organizationId))),
    ).valueOrNull() as? JsonObject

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

/** `payePaydayBanner({ organization, loaded, viewerIsAdmin })`: the "no PAYE payday" banner, or null. */
suspend fun RulebookEngine.payePaydayBanner(organization: JsonObject, viewerIsAdmin: Boolean): Pair<Boolean, String?> =
    call("payePaydayBanner", args(options("organization" to organization, "loaded" to JsonPrimitive(true), "viewerIsAdmin" to JsonPrimitive(viewerIsAdmin))))
        .let { answer -> (answer is RuleAnswer.Value) to answer.valueOrNull().textValue() }

/** `payePayrunPeriod(organization, dayKey)`: the PAYE payrun containing the day, or null when no payday is set. */
suspend fun RulebookEngine.payePayrunPeriod(organization: JsonObject, dayKey: String): Pair<Boolean, JsonObject?> =
    call("payePayrunPeriod", args(organization, JsonPrimitive(dayKey))).let { (it is RuleAnswer.Value) to (it.valueOrNull() as? JsonObject) }

/** `payePastPayruns(organization, todayKey)`: earlier PAYE payruns, newest first. */
suspend fun RulebookEngine.payePastPayruns(organization: JsonObject, todayKey: String): List<JsonObject>? =
    call("payePastPayruns", args(organization, JsonPrimitive(todayKey))).valueOrNull().objects()

/** `payePayrunLabel(payrun)`: "PAYE payrun: 26 Oct – 25 Nov · paid 25 Nov". */
suspend fun RulebookEngine.payePayrunLabel(payrun: JsonObject): String? =
    call("payePayrunLabel", args(payrun)).valueOrNull().textValue()

/** `formatPayePayrunDay(dayKey)`: "25 Nov". */
suspend fun RulebookEngine.formatPayePayrunDay(dayKey: String): String? =
    call("formatPayePayrunDay", args(JsonPrimitive(dayKey)), memo = true).valueOrNull().textValue()

/** `isPayeAccount(user)`: PAYE employment. */
suspend fun RulebookEngine.isPayeAccount(user: JsonObject): Boolean? =
    call("isPayeAccount", args(user)).valueOrNull().boolValue()

/** `overtimePersonIds({ person, roster, operatives })`: every id the person's bookings and claims are filed under. */
suspend fun RulebookEngine.overtimePersonIds(person: JsonObject, roster: List<JsonObject>, operatives: List<JsonObject>): List<String>? =
    call("overtimePersonIds", args(options("person" to person, "roster" to JsonArray(roster), "operatives" to JsonArray(operatives))))
        .valueOrNull().textList()

/** `payeOvertimeLines({ personIds, bookings, organization, timeZone, range, reviews, requests, names, jobs })`. */
suspend fun RulebookEngine.payeOvertimeLines(input: JsonObject): List<JsonObject>? =
    call("payeOvertimeLines", args(input)).valueOrNull().objects()

/** `overtimeLinesTotal(lines)`: total overtime hours (cancelled, deleted and declined count 0). */
suspend fun RulebookEngine.overtimeLinesTotal(lines: List<JsonObject>): Double? =
    call("overtimeLinesTotal", args(JsonArray(lines))).valueOrNull().numberValue()

/** `parseOvertimeRequestDocument(id, data)` for every document. */
suspend fun RulebookEngine.parseOvertimeRequests(documents: List<StoredDocument>): List<JsonObject>? =
    readEach("parseOvertimeRequestDocument", documents)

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

/** `payeClaimListRow(item, currency)` for every item: `{ title, figure, subtitle }`. */
suspend fun RulebookEngine.payeClaimListRows(items: List<JsonObject>, currency: String?): List<JsonObject>? =
    each("payeClaimListRow", items.map { args(it, str(currency)) })?.map { it as? JsonObject ?: return null }

/** `payeClaimReviewState(item, reviews).label` for every item ("Needs review", "Approved", "Rejected"). */
suspend fun RulebookEngine.payeClaimReviewLabels(items: List<JsonObject>, reviews: List<JsonObject>): List<JsonObject>? {
    val all = JsonArray(reviews)
    return each("payeClaimReviewState", items.map { args(it, all) })?.map { it as? JsonObject ?: return null }
}

/** `payeClaimsTotal(items)`: the sum, to the penny. */
suspend fun RulebookEngine.payeClaimsTotal(items: List<JsonObject>): Double? =
    call("payeClaimsTotal", args(JsonArray(items))).valueOrNull().numberValue()

/** `dayKeyInOrganizationZone(iso, timeZone)` for many moments in one trip (a parsed booking's `dateMs`). */
suspend fun RulebookEngine.organizationDayKeys(isoInstants: List<String>, timeZone: String): List<String>? =
    each("dayKeyInOrganizationZone", isoInstants.map { args(JsonPrimitive(it), JsonPrimitive(timeZone)) })?.map { it.textValue() ?: return null }
