package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/*
 * Typed calls for signing in, choosing the organisation and the gates in front of Home (rulebook §2, §11, §13, §18,
 * §19, §20). Each names the iOS wrapper it mirrors. Nothing is decided here: every answer is the packed script's.
 *
 * A null answer means the engine had no answer. The caller shows "Couldn't load the rules — try again"; it never
 * picks a value itself. The one exception is [appUpdateRequired], which is false without an answer because the
 * rulebook says an unreadable update check never blocks anyone (§18), as on iOS.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun str(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

// MARK: - Organisation choice (iOS FirebaseBackend+OrganizationMembership.swift)

/** `orgAccessProbeFromReads`: "allowed", "denied" or "unknown". iOS: `CanonicalBusinessEngine.orgAccessProbeFromReads`. */
suspend fun RulebookEngine.orgAccessProbeFromReads(
    orgRead: String,
    membershipRead: String,
    listed: Boolean,
    isCreator: Boolean,
): String? = call(
    "orgAccessProbeFromReads",
    args(JsonObject(mapOf(
        "orgRead" to JsonPrimitive(orgRead),
        "membershipRead" to JsonPrimitive(membershipRead),
        "listed" to JsonPrimitive(listed),
        "isCreator" to JsonPrimitive(isCreator),
    ))),
    memo = true,
).valueOrNull().asText()

/** `accessProbeFromReadError()`: what a read that threw counts as. iOS: `CanonicalBusinessEngine.accessProbeFromReadError`. */
suspend fun RulebookEngine.accessProbeFromReadError(): String? =
    call("accessProbeFromReadError", args(), memo = true).valueOrNull().asText()

/** The organisation this session opens, and the id to remember on this phone (null: remember nothing new). */
data class SessionOrganizationChoice(val organizationId: String, val persistOrganizationId: String?)

/** `chooseSessionOrganization`. iOS: `CanonicalBusinessEngine.chooseSessionOrganization`. */
suspend fun RulebookEngine.chooseSessionOrganization(
    explicitOrganizationId: String?,
    rememberedOrganizationId: String?,
    documentOrganizationId: String?,
    probes: Map<String, String>,
): SessionOrganizationChoice? {
    val input = JsonObject(mapOf(
        "explicitOrganizationId" to str(explicitOrganizationId),
        "rememberedOrganizationId" to str(rememberedOrganizationId),
        "documentOrganizationId" to str(documentOrganizationId),
        "probes" to JsonObject(probes.mapValues { JsonPrimitive(it.value) }),
    ))
    val row = call("chooseSessionOrganization", args(input)).valueOrNull() as? JsonObject ?: return null
    val organizationId = row["organizationId"].asText() ?: return null
    return SessionOrganizationChoice(organizationId, row["persistOrganizationId"].asText()?.trim()?.ifEmpty { null })
}

/** `organizationIdFromValue`: the id from a stored string, a path or a reference. iOS: `normalizedOrganizationId`. */
suspend fun RulebookEngine.organizationIdFromValue(value: JsonElement): String? =
    call("organizationIdFromValue", args(value), memo = true).valueOrNull().asText()

/** `shouldClearRememberedOrganization`. iOS: `prepareRememberedOrganizationOwner`. */
suspend fun RulebookEngine.shouldClearRememberedOrganization(signedOutUserId: String?, nextUserId: String?): Boolean? =
    call(
        "shouldClearRememberedOrganization",
        args(JsonObject(mapOf("signedOutUserId" to str(signedOutUserId), "nextUserId" to str(nextUserId)))),
        memo = true,
    ).valueOrNull().asBool()

/** `rememberedOrganizationSurvivesSignOut()`. iOS: `CanonicalBusinessEngine.rememberedOrganizationSurvivesSignOut`. */
suspend fun RulebookEngine.rememberedOrganizationSurvivesSignOut(): Boolean? =
    call("rememberedOrganizationSurvivesSignOut", args(), memo = true).valueOrNull().asBool()

/**
 * `organizationIdsMatch(lhs, rhs)` (§14): the same organisation, trimmed and without case; two blanks never match.
 * iOS: the Swift helper `organizationIdsMatch` (FirebaseBackend), which compares the same way.
 */
suspend fun RulebookEngine.organizationIdsMatch(lhs: String?, rhs: String?): Boolean? =
    call("organizationIdsMatch", args(str(lhs), str(rhs)), memo = true).valueOrNull().asBool()

/**
 * `sessionMembershipIds({ discoveredIds, previousIds, explicitOrganizationId, rememberedOrganizationId,
 * documentOrganizationId, discoveryIncomplete })` (§14 "Membership is shared"): every organisation the person belongs
 * to, without repeats. iOS: `CanonicalBusinessEngine.sessionMembershipIds` (`fetchOrganizationsForCurrentUser`,
 * `OrganizationSwitcherCatalog.knownCompaniesBeforeScan`).
 */
suspend fun RulebookEngine.sessionMembershipIds(
    discoveredIds: List<String>,
    previousIds: List<String>,
    rememberedOrganizationId: String?,
    documentOrganizationId: String?,
    explicitOrganizationId: String?,
    discoveryIncomplete: Boolean,
): List<String>? {
    val input = JsonObject(mapOf(
        "discoveredIds" to JsonArray(discoveredIds.map(::JsonPrimitive)),
        "previousIds" to JsonArray(previousIds.map(::JsonPrimitive)),
        "rememberedOrganizationId" to str(rememberedOrganizationId),
        "documentOrganizationId" to str(documentOrganizationId),
        "explicitOrganizationId" to str(explicitOrganizationId),
        "discoveryIncomplete" to JsonPrimitive(discoveryIncomplete),
    ))
    val list = call("sessionMembershipIds", args(input)).valueOrNull() as? JsonArray ?: return null
    return list.map { it.asText() ?: return null }
}

/**
 * `isHomeOrganization(user, organizationId)` (§14 "A role belongs to an organisation"): whether the users document is
 * this organisation's, so the person's rights here are that document's. iOS makes the same test in Swift
 * (`loadDeviceSessionProfile`: `organizationIdsMatch(sharedUserOrganizationId, orgId)`).
 */
suspend fun RulebookEngine.isHomeOrganization(userDocument: JsonObject, organizationId: String): Boolean? =
    call("isHomeOrganization", args(userDocument, JsonPrimitive(organizationId))).valueOrNull().asBool()

/**
 * `coalesceOrganizationName(...names)`: the first name that isn't blank, else "". iOS:
 * `CanonicalBusinessEngine.coalesceOrganizationName`.
 */
suspend fun RulebookEngine.coalesceOrganizationName(names: List<String?>): String? =
    call("coalesceOrganizationName", JsonArray(names.map(::str)), memo = true).valueOrNull().asText()

/**
 * `hasAccess(billing, now)` (§19): whether the organisation's subscription lets anyone in (missing billing is open).
 * iOS: `CanonicalBusinessEngine.hasAccess` (the switcher's `subscriptionHasAccess`).
 */
suspend fun RulebookEngine.hasAccess(billing: JsonObject?, nowMs: Long): Boolean? =
    call("hasAccess", args(billing ?: JsonNull, JsonPrimitive(nowMs))).valueOrNull().asBool()

// MARK: - Organisation and person (iOS Rulebook+OrganisationSettings.swift, Rulebook+PeopleDocuments.swift)

/** `parseOrganizationName(data)`. iOS: `CanonicalBusinessEngine.parseOrganizationName`. */
suspend fun RulebookEngine.parseOrganizationName(organizationDocument: JsonObject): String? =
    call("parseOrganizationName", args(organizationDocument)).valueOrNull().asText()

// The organisation's country is `parseCompanyDetails(...)["countryCode"]` (OrganisationSettingsRules.kt): one wrapper
// per rule (known issue #120).

/** `organizationTimeZone(countryCode)`: the IANA zone every date uses. iOS: `organizationTimeZoneIdentifier`. */
suspend fun RulebookEngine.organizationTimeZone(countryCode: String?): String? =
    call("organizationTimeZone", args(str(countryCode)), memo = true).valueOrNull().asText()

/**
 * `USER_DOCUMENT_KEYS`: the stored fields `parseUserDocument` reads a person's name, phone number and photo from, all of
 * them together. No iOS wrapper: the iPhone's pages read the live record (`userStore.currentUser`). Null: no answer.
 */
suspend fun RulebookEngine.userDocumentKeys(): Set<String>? =
    (constant("USER_DOCUMENT_KEYS").valueOrNull() as? JsonObject)?.values
        ?.flatMap { keys -> (keys as? JsonArray ?: return null).map { it.asText() ?: return null } }?.toSet()

/**
 * `parseUserDocument(docId, data, { timeZone, annualLeaveDefaults })`: the person as every app reads them, or null
 * without an answer. The one Kotlin wrapper of the users reader (known issue #119); [parseUsers] is the same call over
 * a list. iOS: `CanonicalBusinessEngine.parseUserDocument(documentId:data:annualLeaveDefaults:timeZone:)`
 * (`Rulebook+PeopleDocuments.swift`), in the same argument order.
 *
 * [annualLeaveDefaults] is the organisation document's top-level `annualLeaveDefaults` map as stored (RULEBOOK §4.4;
 * the reader parses it with `parseAnnualLeaveDefaults`), and resolves the leave year of a person who stores none of
 * their own. Null when the organisation (or its map) is not loaded: no key is sent and the rulebook's default year
 * applies with `annualLeaveDefaultsPending` true, as iOS sends none while `OrganizationRulebookContext.annualLeaveDefaults`
 * is nil. Android has no global organisation context, so there is no default value here: every caller passes the
 * organisation's map it holds.
 */
suspend fun RulebookEngine.parseUserDocument(
    documentId: String,
    data: JsonObject,
    annualLeaveDefaults: JsonObject?,
    timeZone: String,
): JsonObject? =
    call("parseUserDocument", args(JsonPrimitive(documentId), data, userReaderOptions(annualLeaveDefaults, timeZone)))
        .valueOrNull() as? JsonObject

/**
 * [parseUserDocument] over the roster, in one trip ([readEach]): the same options for every document. A document the
 * reader rejects is left out; null when the engine had no answer. iOS reads each with the same wrapper (the roster
 * listener in `FirebaseBackend`).
 */
suspend fun RulebookEngine.parseUsers(
    documents: List<StoredDocument>,
    annualLeaveDefaults: JsonObject?,
    timeZone: String,
    kept: KeptReads? = null,
): List<JsonObject>? =
    readEach("parseUserDocument", documents, listOf(userReaderOptions(annualLeaveDefaults, timeZone)), kept = kept)

/** The users reader's options, as iOS builds them: `timeZone`, and `annualLeaveDefaults` only when there is a map. */
private fun userReaderOptions(annualLeaveDefaults: JsonObject?, timeZone: String) = JsonObject(buildMap<String, JsonElement> {
    put("timeZone", JsonPrimitive(timeZone))
    if (annualLeaveDefaults != null) put("annualLeaveDefaults", annualLeaveDefaults)
})

/** `permissionLevelOf(user)`: "admin", "manager" or "operative". iOS: `CanonicalBusinessEngine.permissionLevelOf`. */
suspend fun RulebookEngine.permissionLevelOf(user: JsonObject): String? =
    call("permissionLevelOf", args(user)).valueOrNull().asText()

/**
 * `isVerifiedPlatformOwner({ email, emailVerified })` (§14, §16): the Firebase Auth email is the platform owner's
 * **and** verified, the same test as the security rules. iOS calls `isPlatformOwnerEmail` with the users-document
 * email instead (reported as an iOS gap in the 4b PR).
 */
suspend fun RulebookEngine.isVerifiedPlatformOwner(email: String?, emailVerified: Boolean): Boolean? =
    call(
        "isVerifiedPlatformOwner",
        args(JsonObject(mapOf("email" to JsonPrimitive(email ?: ""), "emailVerified" to JsonPrimitive(emailVerified)))),
        memo = true,
    ).valueOrNull().asBool()

// MARK: - Gates

/**
 * `appUpdateRequired({ platform: 'android', runningBuild }, config)` (§18). False without an answer: an unreadable
 * check never blocks (iOS `CanonicalBusinessEngine.appUpdateRequired`). Since rulebook 1.129.0 (P1) it compares this
 * build's versionCode with `platformConfig/app`'s `minimumAndroidBuild`.
 */
suspend fun RulebookEngine.appUpdateRequired(runningBuild: Int, config: JsonObject?): Boolean {
    val running = JsonObject(mapOf("platform" to JsonPrimitive("android"), "runningBuild" to JsonPrimitive(runningBuild)))
    return call("appUpdateRequired", args(running, config ?: JsonNull)).valueOrNull().asBool() ?: false
}

/** The update screen's own words: [title] `APP_UPDATE_REQUIRED_TITLE`, [message] `APP_UPDATE_REQUIRED_MESSAGE`. */
data class AppUpdateWords(val title: String, val message: String)

/** [AppUpdateWords] (§18, 1.185.0, P148); null without an answer for both. iOS: `ForcedUpdateView` has the same words in Swift. */
suspend fun RulebookEngine.appUpdateRequiredWords(): AppUpdateWords? {
    val (title, message) = batch(listOf("APP_UPDATE_REQUIRED_TITLE", "APP_UPDATE_REQUIRED_MESSAGE").map { RuleCall(it, args(), constant = true) })
        .map { it.valueOrNull().asText() }
    return AppUpdateWords(title ?: return null, message ?: return null)
}

/**
 * `APP_CHECK_HEADER` when [route] is one of `APP_CHECK_PHONE_ROUTES` ("sendEmail", "/api/account/delete"), the requests a
 * phone puts its App Check token on (1.185.0, P149); null for another route or without an answer. iOS: `AppEmailClient`
 * has the name in Swift.
 */
suspend fun RulebookEngine.appCheckPhoneHeader(route: String): String? {
    val (header, routes) = batch(listOf("APP_CHECK_HEADER", "APP_CHECK_PHONE_ROUTES").map { RuleCall(it, args(), constant = true) })
        .map { it.valueOrNull() }
    return header.asText()?.takeIf { (routes as? JsonArray)?.contains(JsonPrimitive(route)) == true }
}

/** `subscriptionAccess(...)` (§19): "open", "adminBillingOnly" or "blocked". iOS: `CanonicalBusinessEngine.subscriptionAccess`. */
suspend fun RulebookEngine.subscriptionAccess(
    billing: JsonObject?,
    viewerIsAdmin: Boolean,
    viewerIsPlatformOwner: Boolean,
    nowMs: Long,
): String? = call(
    "subscriptionAccess",
    args(JsonObject(mapOf(
        "billing" to (billing ?: JsonNull),
        "now" to JsonPrimitive(nowMs),
        "viewerIsAdmin" to JsonPrimitive(viewerIsAdmin),
        "viewerIsPlatformOwner" to JsonPrimitive(viewerIsPlatformOwner),
    ))),
).valueOrNull().asText()

/** `SUBSCRIPTION_LAPSED_MESSAGE` (§19). iOS: `CanonicalBusinessEngine.subscriptionLapsedMessage`. */
suspend fun RulebookEngine.subscriptionLapsedMessage(): String? =
    constant("SUBSCRIPTION_LAPSED_MESSAGE").valueOrNull().asText()

/** `OFFLINE_ONLINE_ONLY_MESSAGE` (§2): sign-in needs the internet. iOS: `OfflinePolicy.onlineOnlyMessage`. */
suspend fun RulebookEngine.offlineOnlineOnlyMessage(): String? =
    constant("OFFLINE_ONLINE_ONLY_MESSAGE").valueOrNull().asText()

/** What `organizationDeletionState` says about the organisation (§20). */
data class OrganizationDeletion(val state: String, val locked: Boolean, val eraseAfterMs: Double?)

/**
 * `organizationDeletionState({ deletion }, now)`. iOS: `CanonicalBusinessEngine.organizationDeletionState`, which
 * passes only the `deletion` map. The rulebook's `active` answer has no `locked` (there is nothing to lock); its others always
 * say it, so any other state without it is no answer, never "not locked".
 */
suspend fun RulebookEngine.organizationDeletionState(deletion: JsonObject?, nowMs: Long): OrganizationDeletion? {
    val org = JsonObject(if (deletion != null) mapOf("deletion" to deletion) else emptyMap())
    val row = call("organizationDeletionState", args(org, JsonPrimitive(nowMs))).valueOrNull() as? JsonObject ?: return null
    val state = row["state"].asText() ?: return null
    return OrganizationDeletion(
        state = state,
        locked = row["locked"].asBool() ?: if (state == "active") false else return null,
        eraseAfterMs = (row["eraseAfterMs"] as? JsonPrimitive)?.doubleOrNull,
    )
}

/** `organizationDeletedMessage(eraseAfterMs, timeZone)`. iOS: `CanonicalBusinessEngine.organizationDeletedMessage`. */
suspend fun RulebookEngine.organizationDeletedMessage(eraseAfterMs: Double?, timeZone: String): String? =
    call(
        "organizationDeletedMessage",
        args(eraseAfterMs?.let(::JsonPrimitive) ?: JsonNull, JsonPrimitive(timeZone)),
    ).valueOrNull().asText()

/** Reads a text field of a parsed row (for `parseUserDocument` answers). */
fun JsonObject.text(name: String): String? = this[name].asText()

/** Reads a true/false field of a parsed row. */
fun JsonObject.flag(name: String): Boolean? = this[name].asBool()

/** `PLATFORM_CONFIG_APP_PATH` (§18). iOS: `CanonicalBusinessEngine.platformConfigAppPath`. */
suspend fun RulebookEngine.platformConfigAppPath(): String? =
    constant("PLATFORM_CONFIG_APP_PATH").valueOrNull().asText()
