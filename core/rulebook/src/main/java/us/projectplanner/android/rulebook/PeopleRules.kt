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
 * `organizationUsersMissingPayRate({ organizationId, privatePay, roster, payProfiles, otherCompanyPayRead })` (1.184.0, 1.189.0,
 * P811; RULEBOOK §8, §11):
 * ids of active self-employed people with no rate above 0 in the open company (a missing employment type reads as
 * self-employed; one person's same-id rows count together). A rate somebody has at another company is none here, and while
 * [privatePay] is off they are listed only with [otherCompanyPayRead] (1.189.0): their pay here was really read. [roster]: the users rows, each with the company its account
 * names in `organizationId`; [payProfiles]: this company's `parsePayProfileDocument` answers, none while [privatePay] is off.
 * iOS: `CanonicalBusinessEngine.usersMissingPayRate(roster:)` (`PayRateRequiredRulebook`), until its hand-off v1.184.0.
 */
suspend fun RulebookEngine.organizationUsersMissingPayRate(
    organizationId: String,
    privatePay: Boolean,
    roster: List<JsonObject>,
    payProfiles: List<JsonObject>,
    otherCompanyPayRead: Boolean = false,
): List<String>? = call(
    "organizationUsersMissingPayRate",
    args(JsonObject(mapOf(
        "organizationId" to JsonPrimitive(organizationId), "privatePay" to JsonPrimitive(privatePay),
        "roster" to JsonArray(roster), "payProfiles" to JsonArray(payProfiles), "otherCompanyPayRead" to JsonPrimitive(otherCompanyPayRead),
    ))),
).valueOrNull().texts()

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

/** [canViewPersonPay] for each of [subjects], in order, in trips ([batchInTrips]); null when any had no answer. */
suspend fun RulebookEngine.canViewPeoplePay(viewer: JsonObject, subjects: List<JsonObject>, roster: List<JsonObject>, context: String): List<Boolean>? {
    val options = JsonObject(mapOf("context" to JsonPrimitive(context)))
    val all = JsonArray(roster)
    return batchInTrips(subjects.map { RuleCall("canViewPersonPay", args(viewer, it, all, options)) }).map { it.valueOrNull().bool() ?: return null }
}

// MARK: Pay (§8)

/**
 * `payEditorStartingValues(person, profile, { privatePay, organizationId })`: `{ record, pay: { payBasis, dayRate, hourlyRate },
 * rate, employmentType, source }`, the pay a profile shows. iOS: `AppUser.payShown` / `UserStore.payEditorRecord`.
 *
 * [organizationId] is the open company, and [person] names their own in its `organizationId` (1.181.0, P811): the rate on the
 * account of somebody whose own company is another one is left out, with private pay on and off (1.184.0). Read `record`, never
 * [person], whichever the `source` is. For a pay page only: the app's lists of people keep the pay as it is stored, which
 * timesheets are worked out with.
 */
suspend fun RulebookEngine.payEditorStartingValues(person: JsonObject, profile: JsonObject?, privatePay: Boolean, organizationId: String): JsonObject? =
    call(
        "payEditorStartingValues",
        args(person, profile ?: JsonNull, JsonObject(mapOf("privatePay" to JsonPrimitive(privatePay), "organizationId" to JsonPrimitive(organizationId)))),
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

// MARK: Finding a person on the lists (§11, 1.178.0, P350; web `lib/canonical/peopleSearch.ts`, phones only)

/**
 * `peopleSearch({ people, query })`: the people the search box finds, best match first; nothing typed, everybody by name.
 * Each person `{ firstName, surname, email, mobileNumber }` with an `id`, which comes back as given. iOS has no wrapper yet
 * (`ManageOperativesSearch.matches` / `rank` / `sorted`; its hand-off v1.178.0). Null: no answer, never the whole list.
 */
suspend fun RulebookEngine.peopleSearch(people: List<JsonObject>, query: String): List<JsonObject>? =
    call("peopleSearch", args(JsonObject(mapOf("people" to JsonArray(people), "query" to JsonPrimitive(query))))).valueOrNull().objects()

/**
 * `peopleFilter({ people, field, text, pending })`: the people whose [field] (a [PeopleFilterField.field]) holds [text], in the
 * order given. For the last three fields of Operatives each person also has `startDateText`, `qualificationNames`, and
 * `dayRate` / `hourlyRate` (`readStoredRates`, null unless `canViewPersonPay` lets this viewer see them); [pending] (the
 * Pending tab) leaves everybody in for those. iOS has no wrapper yet (`operativeUserPassesTextFilter`,
 * `ManagersView.filteredManagers`; its hand-off v1.178.0). Null: no answer, never the whole list.
 */
suspend fun RulebookEngine.peopleFilter(people: List<JsonObject>, field: String, text: String, pending: Boolean): List<JsonObject>? =
    call(
        "peopleFilter",
        args(JsonObject(mapOf(
            "people" to JsonArray(people), "field" to JsonPrimitive(field), "text" to JsonPrimitive(text), "pending" to JsonPrimitive(pending),
        ))),
    ).valueOrNull().objects()

/** One field of a filter sheet: its key for [peopleFilter], its name, and the words in the empty text box while it is chosen. */
data class PeopleFilterField(val field: String, val label: String, val placeholder: String)

/** A page's filter sheet: its title, the heading over the fields (null: none), the one over the text, and its fields in order. */
data class PeopleFilterSheet(val title: String, val fieldHeading: String?, val textHeading: String, val fields: List<PeopleFilterField>)

/**
 * `PEOPLE_FILTER_SHEETS[page]`, [page] "operatives" or "managers". iOS has no wrapper yet (`OperativeFilterOptionsView`,
 * `ManagerFilterOptionsView`; its hand-off v1.178.0). Null: no answer.
 */
suspend fun RulebookEngine.peopleFilterSheet(page: String): PeopleFilterSheet? {
    val sheet = (constant("PEOPLE_FILTER_SHEETS").valueOrNull() as? JsonObject)?.get(page) as? JsonObject ?: return null
    return PeopleFilterSheet(
        title = sheet["title"].text() ?: return null,
        fieldHeading = sheet["fieldHeading"].text(),
        textHeading = sheet["textHeading"].text() ?: return null,
        fields = sheet["fields"].objects()?.map {
            PeopleFilterField(it["field"].text() ?: return null, it["label"].text() ?: return null, it["placeholder"].text() ?: return null)
        }?.takeIf { it.isNotEmpty() } ?: return null,
    )
}

/**
 * `peopleFilterLine(field, text)`: the line over a filtered list, "Filter: Surname - smith". Ask it only with a text: the
 * rulebook has no line without one, so null here is no answer. iOS has no wrapper yet (its hand-off v1.178.0).
 */
suspend fun RulebookEngine.peopleFilterLine(field: String, text: String): String? =
    call("peopleFilterLine", args(JsonPrimitive(field), JsonPrimitive(text))).valueOrNull().text()
