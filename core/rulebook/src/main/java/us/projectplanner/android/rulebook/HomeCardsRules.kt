package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

// Home's admin cards: "Getting started" (RULEBOOK §32/§33, web `lib/canonical/onboardingChecklist.ts`) and the insurance
// reminder (§31, web `lib/canonical/orgCompliance.ts`). iOS: `Rulebook+Onboarding.swift` and `Rulebook+OrgCompliance.swift`
// (`CanonicalBusinessEngine.onboardingChecklist` / `onboardingCardVisible` / `onboardingText`, and
// `canManageOrganizationCompliance` / `parseOrgComplianceDocuments` / `orgComplianceTodayKey` / `orgComplianceCounts` /
// `orgComplianceReminder`). Kotlin only passes inputs and returns answers. A null return means the engine had no answer:
// the screen says "Couldn't load the rules — try again".

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun count(value: Int?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.int(): Int? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull

private fun JsonElement?.number(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

/** One `onboardingChecklist` item. iOS: `RulebookOnboardingItem`. */
data class OnboardingItem(
    val key: String,
    val title: String,
    val detail: String,
    val done: Boolean,
    val optional: Boolean,
    /** `companyDetails`, `workingHours`, `paymentRuns`, `manageUsers`, `projects` or `insuranceAccreditations`. */
    val destination: String,
)

/** `onboardingChecklist(org, counts)`, as read back. iOS: `RulebookOnboardingChecklist`. */
data class OnboardingChecklist(
    val items: List<OnboardingItem>,
    val doneCount: Int,
    val total: Int,
    /** "3 of 6 done". */
    val progressLabel: String,
    /** 0–1, for the progress bar. */
    val progress: Double,
    val complete: Boolean,
    val ready: Boolean,
    val title: String,
    val subtitle: String,
    /** The script's own answer, passed back to [onboardingCardVisible] unchanged. */
    val raw: JsonObject,
)

private fun JsonObject.onboardingItem(): OnboardingItem? = OnboardingItem(
    key = this["key"].str() ?: return null,
    title = this["title"].str() ?: return null,
    detail = this["detail"].str() ?: return null,
    done = this["done"].bool() ?: return null,
    optional = this["optional"].bool() ?: return null,
    destination = this["destination"].str() ?: return null,
)

private fun JsonObject.onboardingChecklist(): OnboardingChecklist? {
    val items = (this["items"] as? JsonArray)?.map { (it as? JsonObject)?.onboardingItem() ?: return null } ?: return null
    return OnboardingChecklist(
        items = items,
        doneCount = this["doneCount"].int() ?: return null,
        total = this["total"].int() ?: return null,
        progressLabel = this["progressLabel"].str() ?: return null,
        progress = this["progress"].number() ?: return null,
        complete = this["complete"].bool() ?: return null,
        ready = this["ready"].bool() ?: return null,
        title = this["title"].str() ?: return null,
        subtitle = this["subtitle"].str() ?: return null,
        raw = this,
    )
}

/**
 * `onboardingChecklist(org, { people, pendingInvites, jobs, complianceDocuments })`: the six items, which are done, and the
 * progress words. A count still loading (or not known on Android) is null; the checklist is then not `ready`.
 * [organization] is the `organizations/{orgId}` document as stored. iOS: `CanonicalBusinessEngine.onboardingChecklist`.
 */
suspend fun RulebookEngine.onboardingChecklist(
    organization: JsonObject,
    people: Int?,
    pendingInvites: Int?,
    jobs: Int?,
    complianceDocuments: Int?,
): OnboardingChecklist? {
    val counts = JsonObject(mapOf(
        "people" to count(people),
        "pendingInvites" to count(pendingInvites),
        "jobs" to count(jobs),
        "complianceDocuments" to count(complianceDocuments),
    ))
    return (call("onboardingChecklist", args(organization, counts)).valueOrNull() as? JsonObject)?.onboardingChecklist()
}

/**
 * `onboardingTeamCount({ roster, creatorUserId, userIdAliases })` (1.141.0, P35): the count behind "Invite your team"
 * (`counts.people`): the roster's people other than the organisation's creator, under every id they go by. [roster] is
 * `rosterPeople`'s folded rows, null while the roster has not loaded; [userIdAliases] is `rosterPeople`'s fold. Null when
 * the engine had no answer; an answer of null (the roster not loaded) is `Answered(null)`. iOS: none yet
 * (`GettingStartedHomeCard.checklist` counts in Swift; web hand-off v1.141.0 names this function).
 */
suspend fun RulebookEngine.onboardingTeamCount(roster: List<JsonObject>?, creatorUserId: String?, userIdAliases: JsonObject?): Answered<Int>? {
    val input = JsonObject(mapOf(
        "roster" to (roster?.let(::JsonArray) ?: JsonNull),
        "creatorUserId" to (creatorUserId?.let(::JsonPrimitive) ?: JsonNull),
        "userIdAliases" to (userIdAliases ?: JsonNull),
    ))
    val answer = call("onboardingTeamCount", args(input)).valueOrNull() ?: return null
    if (answer is JsonNull) return Answered(null)
    return Answered(answer.int() ?: return null)
}

/**
 * `onboardingCardVisible({ checklist, viewerIsAdmin, org })`: admins only, every count loaded, a required item open, and
 * nobody has hidden it. iOS: `CanonicalBusinessEngine.onboardingCardVisible` (asked over the checklist it just built).
 */
suspend fun RulebookEngine.onboardingCardVisible(checklist: OnboardingChecklist, viewerIsAdmin: Boolean, organization: JsonObject): Boolean? =
    call("onboardingCardVisible", args(JsonObject(mapOf(
        "checklist" to checklist.raw,
        "viewerIsAdmin" to JsonPrimitive(viewerIsAdmin),
        "org" to organization,
    )))).valueOrNull().bool()

/**
 * `onboardingDismissWriteFields(uid)`: who hid the Getting started card (`{ onboardingDismissedBy: uid }`), null without
 * an answer or an id. The caller adds `ONBOARDING_DISMISSED_AT_FIELD` as the server time and the write metadata, as iOS
 * `FirebaseBackend.dismissOnboardingChecklist`. iOS: `CanonicalBusinessEngine.onboardingDismissWriteFields`.
 */
suspend fun RulebookEngine.onboardingDismissWriteFields(userId: String): JsonObject? =
    call("onboardingDismissWriteFields", args(JsonPrimitive(userId))).valueOrNull() as? JsonObject

/** An `ONBOARDING_*` text constant (`ONBOARDING_OPTIONAL_LABEL`…). iOS: `CanonicalBusinessEngine.onboardingText`. */
suspend fun RulebookEngine.onboardingText(name: String): String? = constant(name).valueOrNull().str()

// MARK: - Insurance & accreditations (§31)

/** `orgComplianceCounts(documents, todayKey)`. iOS: `RulebookOrgComplianceCounts`. */
data class OrgComplianceCounts(val total: Int, val expiringSoon: Int, val expired: Int, val attention: Int, val raw: JsonObject)

/** `orgComplianceReminder(counts)`. iOS: `RulebookOrgComplianceReminder`. */
data class OrgComplianceReminder(val count: Int, val title: String, val detail: String)

/**
 * `canManageOrganizationCompliance(user)`: admins and super admins only. [subject] is the users document with
 * `organizationSuperAdmin` ([withOrganizationSuperAdmin]), as iOS `AppUser.permissionSubject`.
 * iOS: `CanonicalBusinessEngine.canManageOrganizationCompliance`.
 */
suspend fun RulebookEngine.canManageOrganizationCompliance(subject: JsonObject): Boolean? =
    call("canManageOrganizationCompliance", args(subject)).valueOrNull().bool()

/**
 * `orgComplianceDocumentPath(organizationId)`: `organizations/{orgId}/orgCompliance/documents`. iOS builds the same path
 * in `OrgComplianceStore.start` (`FirebaseBackend+OrgCompliance.swift`).
 */
suspend fun RulebookEngine.orgComplianceDocumentPath(organizationId: String): String? =
    call("orgComplianceDocumentPath", args(JsonPrimitive(organizationId))).valueOrNull().str()

/**
 * `parseOrgComplianceDocuments(data, { organizationId })`: `{ insurance, trade, quality }` lists. [data] is the stored
 * document, null when there is none. iOS: `CanonicalBusinessEngine.parseOrgComplianceDocuments`.
 */
suspend fun RulebookEngine.parseOrgComplianceDocuments(data: JsonObject?, organizationId: String): JsonObject? =
    call("parseOrgComplianceDocuments", args(data ?: JsonNull, JsonObject(mapOf("organizationId" to JsonPrimitive(organizationId)))))
        .valueOrNull() as? JsonObject

/** `orgComplianceTodayKey(nowMs, timeZone)` in the organisation's zone. iOS: `CanonicalBusinessEngine.orgComplianceTodayKey`. */
suspend fun RulebookEngine.orgComplianceTodayKey(nowMs: Long, timeZone: String): String? =
    call("orgComplianceTodayKey", args(JsonPrimitive(nowMs), JsonPrimitive(timeZone))).valueOrNull().str()

/** `orgComplianceCounts(documents, todayKey)`. iOS: `CanonicalBusinessEngine.orgComplianceCounts`. */
suspend fun RulebookEngine.orgComplianceCounts(documents: JsonObject, todayKey: String): OrgComplianceCounts? {
    val row = call("orgComplianceCounts", args(documents, JsonPrimitive(todayKey))).valueOrNull() as? JsonObject ?: return null
    return OrgComplianceCounts(
        total = row["total"].int() ?: return null,
        expiringSoon = row["expiringSoon"].int() ?: return null,
        expired = row["expired"].int() ?: return null,
        attention = row["attention"].int() ?: return null,
        raw = row,
    )
}

/**
 * `orgComplianceReminder(counts)`: the admins' Home reminder, `Answered(null)` when nothing has expired or expires within
 * 30 days. iOS: `CanonicalBusinessEngine.orgComplianceReminder`.
 */
suspend fun RulebookEngine.orgComplianceReminder(counts: OrgComplianceCounts): Answered<OrgComplianceReminder>? =
    when (val row = call("orgComplianceReminder", args(counts.raw)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        is JsonObject -> OrgComplianceReminder(
            count = row["count"].int() ?: return null,
            title = row["title"].str() ?: return null,
            detail = row["detail"].str() ?: return null,
        ).let { Answered(it) }
        else -> null
    }
