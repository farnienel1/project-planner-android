package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

// People, clients, job types and sub contractors (RULEBOOK §5, §8, §11, §30; web `lib/canonical/rosterLists.ts`,
// `userRoster.ts`, `ghosts.ts`, `lineManagers.ts`, `payAccess.ts`, `payProfiles.ts`, `qualifications.ts`, `jobTypes.ts`,
// `subcontractors.ts`). iOS: the `CanonicalBusinessEngine` wrappers of the same names (`Rulebook+PeopleHome.swift`
// `RulebookRosterLists`, `Rulebook+Ghosts.swift`, `Rulebook+LineManagers.swift`, `Rulebook+PayPrivacy.swift`,
// `Rulebook+Qualifications.swift`, `Rulebook+OperationsDocuments.swift`, `Rulebook+PeopleDocuments.swift`).
// Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

private fun JsonElement?.texts(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun strings(values: List<String>) = JsonArray(values.map(::JsonPrimitive))

// MARK: Roster lists (§11)

/**
 * `rosterListFor(kind, roster, claimedEmails)`: the people on the Admins, Managers or Operatives list (one per email,
 * no identifiable leftover invites, sorted by name). [claimedEmails] null means the claim read failed (a pending
 * invite with an email stays). iOS: `RulebookRosterLists.list` / `UserStore.rosterList`.
 */
suspend fun RulebookEngine.rosterListFor(kind: String, roster: List<JsonObject>, claimedEmails: List<String>?): List<JsonObject>? =
    call("rosterListFor", args(JsonPrimitive(kind), JsonArray(roster), claimedEmails?.let(::strings) ?: JsonNull)).valueOrNull().objects()

/** `rosterSegment(profile)`: "active", "inactive" or "pending". iOS: `GhostRulebook.segment` (`rosterSegmentForRow`). */
suspend fun RulebookEngine.rosterSegment(profile: JsonObject): String? =
    call("rosterSegment", args(profile)).valueOrNull().text()

/** [rosterSegment] for many people in trips of 100 ([batchInTrips]), in order; null when any had no answer. */
suspend fun RulebookEngine.rosterSegments(profiles: List<JsonObject>): List<String>? = eachText("rosterSegment", profiles)

/** [ghostBadgeLabel] for many people in trips of 100 ([batchInTrips]), in order; null when any had no answer. */
suspend fun RulebookEngine.ghostBadgeLabels(profiles: List<JsonObject>): List<String>? = eachText("ghostBadgeLabel", profiles)

/**
 * `staffTradeLabel(preset, custom)` (1.125.0, Android P197): a person's trade as every app shows it — the preset; the
 * typed trade for "Other" or no preset; "—" when there is none. iOS twin: `StaffTradeType.displayLabel` (Swift, the same
 * answer; iOS hand-off v1.125.0). Null when the engine had no answer.
 */
suspend fun RulebookEngine.staffTradeLabel(preset: String?, custom: String?): String? =
    call("staffTradeLabel", args(preset?.let(::JsonPrimitive) ?: JsonNull, custom?.let(::JsonPrimitive) ?: JsonNull), memo = true)
        .valueOrNull().text()

/**
 * [staffTradeLabel] of each person's stored `tradeTypePreset` and `tradeTypeCustom`, in trips of 100 ([batchInTrips]),
 * in order; null when any had no answer.
 */
suspend fun RulebookEngine.staffTradeLabels(people: List<JsonObject>): List<String>? {
    if (people.isEmpty()) return emptyList()
    val calls = people.map { RuleCall("staffTradeLabel", args(it["tradeTypePreset"] ?: JsonNull, it["tradeTypeCustom"] ?: JsonNull)) }
    return batchInTrips(calls, perTrip = 100).map { it.valueOrNull().text() ?: return null }
}

private suspend fun RulebookEngine.eachText(function: String, rows: List<JsonObject>): List<String>? {
    if (rows.isEmpty()) return emptyList()
    // In trips of 100, so one trip stays well inside the engine's per-call time limit (as `readEach`).
    return batchInTrips(rows.map { RuleCall(function, args(it)) }, perTrip = 100).map { it.valueOrNull().text() ?: return null }
}

/** `userLevelLabel(person)`: "Admin", "Manager", "Operative", "Admin (Super Admin)". iOS: `CanonicalBusinessEngine.userLevelLabel`. */
suspend fun RulebookEngine.userLevelLabel(person: JsonObject): String? =
    call("userLevelLabel", args(person)).valueOrNull().text()

/** `ghostBadgeLabel(person)`: "No app login", "No app login · Invited", or "". iOS: `GhostRulebook.badge`. */
suspend fun RulebookEngine.ghostBadgeLabel(person: JsonObject): String? =
    call("ghostBadgeLabel", args(person)).valueOrNull().text()

/** `usersMissingLevel(roster)`: people with no user level. iOS: `RulebookRosterLists.usersMissingLevel`. */
suspend fun RulebookEngine.usersMissingLevel(roster: List<JsonObject>): List<JsonObject>? =
    call("usersMissingLevel", args(JsonArray(roster))).valueOrNull().objects()

/** `usersMissingLineManager(roster)`: ids of people who need a line manager. iOS: `AnnualLeaveApproval.usersMissingLineManager`. */
suspend fun RulebookEngine.usersMissingLineManager(roster: List<JsonObject>): List<String>? =
    call("usersMissingLineManager", args(JsonArray(roster))).valueOrNull().texts()

/**
 * `usersMissingPayRate(roster)`: ids of active self-employed people with no rate above 0 (a missing employment type
 * reads as self-employed; one person's same-id rows count together). RULEBOOK 1.14.0 §8, §11. Pass the rows with the
 * pay the screen shows: while `privatePay` is on, each users document with its pay profile laid over
 * (`overlayPayProfile`). iOS: `CanonicalBusinessEngine.usersMissingPayRate(roster:)` (`PayRateRequiredRulebook`).
 */
suspend fun RulebookEngine.usersMissingPayRate(roster: List<JsonObject>): List<String>? =
    call("usersMissingPayRate", args(JsonArray(roster))).valueOrNull().texts()

/** `PAY_RATE_REQUIRED_MESSAGE`. Null with no answer (no fallback text). iOS: `CanonicalBusinessEngine.payRateRequiredMessage`. */
suspend fun RulebookEngine.payRateRequiredMessage(): String? = textConstant("PAY_RATE_REQUIRED_MESSAGE")

/** `lineManagerSummary(person, roster).label`: "No line manager", "Not set", a name, or "First +N more". iOS: `LineManagerRulebook.summary`. */
suspend fun RulebookEngine.lineManagerSummaryLabel(person: JsonObject, roster: List<JsonObject>): String? =
    ((call("lineManagerSummary", args(person, JsonArray(roster))).valueOrNull() as? JsonObject)?.get("label")).text()

// MARK: Who may do what (§8, §11, §30)

/** `canManageOperatives(user)`. iOS: `CanonicalBusinessEngine.canManageOperatives(permissionSubject)`. */
suspend fun RulebookEngine.canManageOperatives(user: JsonObject): Boolean? =
    call("canManageOperatives", args(user)).valueOrNull().bool()

/** `canManageSubcontractors(user)`. iOS: `UserStore.canManageSubcontractors`. */
suspend fun RulebookEngine.canManageSubcontractors(user: JsonObject): Boolean? =
    call("canManageSubcontractors", args(user)).valueOrNull().bool()

/**
 * `canViewPersonPay(viewer, subject, roster, { context })`. [context] is "profile" (people pages) or "timesheetReview".
 * iOS: `UserStore.canViewPay(of:context:)`.
 */
suspend fun RulebookEngine.canViewPersonPay(viewer: JsonObject, subject: JsonObject, roster: List<JsonObject>, context: String): Boolean? =
    call("canViewPersonPay", args(viewer, subject, JsonArray(roster), JsonObject(mapOf("context" to JsonPrimitive(context))))).valueOrNull().bool()

// MARK: Pay (§8)

/**
 * `payEditorStartingValues(person, profile, { privatePay })`: `{ record, pay: { payBasis, dayRate, hourlyRate }, rate,
 * employmentType, source }`, the pay a profile shows. iOS: `AppUser.payShown` / `UserStore.payEditorRecord`.
 */
suspend fun RulebookEngine.payEditorStartingValues(person: JsonObject, profile: JsonObject?, privatePay: Boolean): JsonObject? =
    call(
        "payEditorStartingValues",
        args(person, profile ?: JsonNull, JsonObject(mapOf("privatePay" to JsonPrimitive(privatePay)))),
    ).valueOrNull() as? JsonObject

/**
 * `normalizeEmploymentType(raw)`: "paye" or "self_employed", the employment a stored value means. iOS:
 * `CanonicalBusinessEngine.normalizeEmploymentType` (`AppModels.EmploymentType`).
 */
suspend fun RulebookEngine.normalizeEmploymentType(raw: String?): String? =
    call("normalizeEmploymentType", args(raw?.let(::JsonPrimitive) ?: JsonNull)).valueOrNull().text()

/** A number field of a rulebook answer. */
fun JsonObject.number(name: String): Double? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

// MARK: Qualifications (§5)

/** `qualificationExpiryRows({ referenceIso, timeZone, operatives })`: expired and expiring-soon rows (the Warnings rule). */
suspend fun RulebookEngine.qualificationExpiryRows(input: JsonObject): List<JsonObject>? =
    call("qualificationExpiryRows", args(input)).valueOrNull().objects()

// MARK: Clients, job types, sub contractors (§1, §30)

/** `parseClientDocument(id, data)` for each `clients` document. iOS: `FirebaseBackend.clients(fromDocuments:)`. */
suspend fun RulebookEngine.parseClients(documents: List<StoredDocument>): List<JsonObject>? =
    readEach("parseClientDocument", documents, leaveOutOdd = true)

/** `parseJobTypesDocument(data, organization).jobTypes`. iOS: `CanonicalBusinessEngine.parseJobTypesDocument`. */
suspend fun RulebookEngine.parseJobTypesDocument(data: JsonObject?, organization: JsonObject?): List<String>? =
    ((call("parseJobTypesDocument", args(data ?: JsonNull, organization ?: JsonNull)).valueOrNull() as? JsonObject)?.get("jobTypes")).texts()

/** `mergeJobTypeCatalogues(stored, recovered)`. iOS: `CanonicalBusinessEngine.mergeJobTypeCatalogues`. */
suspend fun RulebookEngine.mergeJobTypeCatalogues(stored: List<String>, recovered: List<String>): List<String>? =
    call("mergeJobTypeCatalogues", args(strings(stored), strings(recovered))).valueOrNull().texts()

/** A text constant the rulebook exports (`USER_MISSING_LEVEL_MESSAGE`, …). iOS: `CanonicalBusinessEngine.constant`. */
suspend fun RulebookEngine.textConstant(name: String): String? = constant(name).valueOrNull().text()
