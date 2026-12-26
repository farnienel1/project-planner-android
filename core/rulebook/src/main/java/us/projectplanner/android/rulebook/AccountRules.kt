package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

// Settings, My Profile, My notifications, the notifications inbox and Organisation settings (RULEBOOK §2, §4, §8, §12,
// §13, §15, §27). Each wrapper names the iOS `CanonicalBusinessEngine` wrapper it mirrors. Kotlin only passes inputs and
// returns answers. A null return means the engine had no answer: the screen says "Couldn't load the rules — try again".

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun str(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.asNumber(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

private fun JsonElement?.asStrings(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

/** An answer that may itself be null (the rule said "nothing"), told apart from no answer at all (the wrapper's null). */
data class Answered<T>(val value: T?)

private suspend fun RulebookEngine.answer(function: String, vararg values: JsonElement): JsonElement? =
    call(function, args(*values)).valueOrNull()

private suspend fun RulebookEngine.optionalText(function: String, vararg values: JsonElement): Answered<String>? =
    when (val v = answer(function, *values)) {
        null -> null
        JsonNull -> Answered(null)
        else -> v.asText()?.let { Answered(it) }
    }

/**
 * `nameInitials(name)` for each of [names], in trips of 100: two words' first letters, a single word's first two, "?" for
 * none. iOS: `PlannerUIInitials.from` (Swift, the same answer). Null when any had no answer.
 */
suspend fun RulebookEngine.nameInitials(names: List<String>): Map<String, String>? {
    val asked = names.distinct()
    val answers = batchInTrips(asked.map { RuleCall("nameInitials", args(JsonPrimitive(it))) }, perTrip = 100)
    if (answers.size != asked.size) return null
    return asked.withIndex().associate { (n, name) -> name to (answers[n].valueOrNull().asText() ?: return null) }
}

// MARK: - Settings hub (iOS SettingsView)

/** `displayOrganizationName(name)`. iOS: `CanonicalBusinessEngine.displayOrganizationName`. */
suspend fun RulebookEngine.displayOrganizationName(name: String?): String? =
    answer("displayOrganizationName", str(name)).asText()

/**
 * The Settings hub header as `settingsHeaderText` answers it (RULEBOOK §36, P43): the name (else the email before "@"
 * capitalised, else "Account"), the company line (else "No organisation linked"), the role badge by level (null: no
 * pill) and the avatar initials (`nameInitials` of the name).
 */
data class SettingsHeaderText(
    val displayName: String,
    val organizationLine: String,
    val roleBadge: String?,
    val initials: String,
)

/**
 * `settingsHeaderText({ firstName, surname, email, organizationName, level, isSuperAdmin })`. iOS: `SettingsView`
 * `settingsHubDisplayName` / `settingsHubOrgLine` / `settingsHubRoleBadge` / `settingsHubInitials`, which this export
 * replaces (P43).
 */
suspend fun RulebookEngine.settingsHeaderText(
    firstName: String?,
    surname: String?,
    email: String?,
    organizationName: String?,
    level: String,
    isSuperAdmin: Boolean,
): SettingsHeaderText? {
    val o = answer("settingsHeaderText", JsonObject(mapOf(
        "firstName" to str(firstName),
        "surname" to str(surname),
        "email" to str(email),
        "organizationName" to str(organizationName),
        "level" to JsonPrimitive(level),
        "isSuperAdmin" to JsonPrimitive(isSuperAdmin),
    ))) as? JsonObject ?: return null
    val badge = o["roleBadge"]
    return SettingsHeaderText(
        displayName = o["displayName"].asText() ?: return null,
        organizationLine = o["organizationLine"].asText() ?: return null,
        roleBadge = if (badge == null || badge is JsonNull) null else badge.asText() ?: return null,
        initials = o["initials"].asText() ?: return null,
    )
}

/**
 * `payePaydayBanner({ organization, loaded, viewerIsAdmin })`: the banner text while no PAYE payday is set, or none.
 * iOS: `CanonicalBusinessEngine.payePaydayBanner` (`Rulebook+Release1320.swift`).
 */
suspend fun RulebookEngine.payePaydayBanner(organization: JsonObject?, loaded: Boolean, viewerIsAdmin: Boolean): Answered<String>? =
    optionalText("payePaydayBanner", JsonObject(mapOf(
        "organization" to (organization ?: JsonNull),
        "loaded" to JsonPrimitive(loaded),
        "viewerIsAdmin" to JsonPrimitive(viewerIsAdmin),
    )))

/** `dataCheckPanelEnabled(config, organizationId)`. iOS: `DataParityMonitor` through `CanonicalBusinessEngine.dataCheckPanelEnabled`. */
suspend fun RulebookEngine.dataCheckPanelEnabled(config: JsonObject?, organizationId: String): Boolean? =
    answer("dataCheckPanelEnabled", config ?: JsonNull, JsonPrimitive(organizationId)).asBool()

/** `dataCheckPanelVisible({ viewerIsAdmin, dataCheckPanelEnabled })`. iOS: `DataParityMonitor.panelVisible`. */
suspend fun RulebookEngine.dataCheckPanelVisible(viewerIsAdmin: Boolean, enabled: Boolean): Boolean? =
    answer("dataCheckPanelVisible", JsonObject(mapOf(
        "viewerIsAdmin" to JsonPrimitive(viewerIsAdmin),
        "dataCheckPanelEnabled" to JsonPrimitive(enabled),
    ))).asBool()

// MARK: - My Profile (iOS SettingsProfileDetailView)

/** `readStoredRates({ payBasis, dayRate, hourlyRate })`: `{ payBasis, dayRate, hourlyRate }`. iOS: `CanonicalBusinessEngine.readStoredRates`. */
suspend fun RulebookEngine.readStoredRates(person: JsonObject): JsonObject? =
    answer("readStoredRates", storedRates(person)) as? JsonObject

/** [readStoredRates] of each of [people], in order, in trips ([batchInTrips]); null when any had no answer. */
suspend fun RulebookEngine.readPeoplesStoredRates(people: List<JsonObject>): List<JsonObject>? =
    batchInTrips(people.map { RuleCall("readStoredRates", args(storedRates(it))) }).map { it.valueOrNull() as? JsonObject ?: return null }

private fun storedRates(person: JsonObject) = JsonObject(mapOf(
    "payBasis" to (person["payBasis"] ?: JsonNull),
    "dayRate" to (person["dayRate"] ?: JsonNull),
    "hourlyRate" to (person["hourlyRate"] ?: JsonNull),
))

/**
 * `formatMoney(amount, currencyCode, { decimals: 2 })`. iOS: `OrgMoney.format` (`RulebookFoundation.swift` :100–103),
 * which always sends `{ decimals }` (2 unless asked) and the organisation's code; `formatMoneyEach` (Variations) sends
 * the same JSON per amount (known issue #124). [currencyCode] is the organisation's (`resolveOrganizationCurrency`),
 * never null: iOS falls back to `OrganizationRulebookContext.currencyCode` for a nil code, and every Android caller
 * already holds the organisation's code, so a null would only make the rulebook print pounds (as #118 for PAYE rows).
 */
suspend fun RulebookEngine.formatMoney(amount: Double, currencyCode: String): String? =
    answer("formatMoney", JsonPrimitive(amount), JsonPrimitive(currencyCode), JsonObject(mapOf("decimals" to JsonPrimitive(2)))).asText()

/**
 * `resolveOrganizationCurrency(orgDocument)`: the organisation's currency code (`{}` when there is no document). iOS:
 * `CanonicalBusinessEngine.resolveOrganizationCurrency(orgDocument:)`, held as `OrganizationRulebookContext.currencyCode`.
 * The one wrapper for this rule (known issue #112): Pay, People, Organisation settings, Compliance, Account and Variations.
 */
suspend fun RulebookEngine.resolveOrganizationCurrency(organization: JsonObject?): String? =
    answer("resolveOrganizationCurrency", organization ?: JsonObject(emptyMap())).asText()

/** `currencyOption(code)`: `{ code, title, symbol }`. iOS: `OrganizationCurrencyCatalog.option`. */
suspend fun RulebookEngine.currencyOption(code: String?): JsonObject? =
    answer("currencyOption", str(code)) as? JsonObject

/**
 * `employmentTypeOnDay({ employmentType, employmentTypeTransitionFrom, employmentTypeEffectiveAt }, dateIso, timeZone)`:
 * `paye` or `self_employed`. Moments are ISO-8601 UTC, as iOS passes them (`CanonicalBusinessEngine.employmentTypeOnDay`).
 */
suspend fun RulebookEngine.employmentTypeOnDay(user: JsonObject, dateIso: String, timeZone: String): String? =
    answer("employmentTypeOnDay", user, JsonPrimitive(dateIso), JsonPrimitive(timeZone)).asText()

/** `PAYRUN_SNAPSHOT_EMPLOYMENT_LABELS`: `{ paye, selfEmployed }`. */
suspend fun RulebookEngine.employmentLabels(): JsonObject? =
    constant("PAYRUN_SNAPSHOT_EMPLOYMENT_LABELS").valueOrNull() as? JsonObject

// `personQualifications` is in QualificationsRules.kt (known issue #110: one wrapper per rule).

/** `canViewSensitiveProfile({ viewerUserId, subjectUserId, viewerRole })`. iOS: `CanonicalBusinessEngine.canViewSensitiveProfile`. */
suspend fun RulebookEngine.canViewSensitiveProfile(viewerUserId: String, subjectUserId: String, viewerRole: JsonObject): Boolean? =
    answer("canViewSensitiveProfile", JsonObject(mapOf(
        "viewerUserId" to JsonPrimitive(viewerUserId),
        "subjectUserId" to JsonPrimitive(subjectUserId),
        "viewerRole" to viewerRole,
    ))).asBool()

/**
 * `sensitiveProfileBoxesShown({ viewerUserId, subjectUserId, viewerRole, organizationId, homeOrganizationId })` (1.187.0, #91):
 * whether a person's page and Edit user show the UTR and VAT number boxes: as [canViewSensitiveProfile], and for somebody
 * whose own company ([homeOrganizationId], as stored) is not the open one only to that person. Only those two boxes:
 * timesheets, invoices and exports ask [canViewSensitiveProfile]. Null: no answer. iOS: `CanonicalBusinessEngine.sensitiveProfileBoxesShown`.
 */
suspend fun RulebookEngine.sensitiveProfileBoxesShown(
    viewerUserId: String,
    subjectUserId: String,
    viewerRole: JsonObject,
    organizationId: String,
    homeOrganizationId: JsonElement?,
): Boolean? =
    answer("sensitiveProfileBoxesShown", JsonObject(mapOf(
        "viewerUserId" to JsonPrimitive(viewerUserId),
        "subjectUserId" to JsonPrimitive(subjectUserId),
        "viewerRole" to viewerRole,
        "organizationId" to JsonPrimitive(organizationId),
        "homeOrganizationId" to (homeOrganizationId ?: JsonNull),
    ))).asBool()

/** `sensitiveProfileDocPath(userId)`: `users/{uid}/private/taxIds`. iOS: `CanonicalBusinessEngine.sensitiveProfileDocPath`. */
suspend fun RulebookEngine.sensitiveProfileDocPath(userId: String): String? =
    answer("sensitiveProfileDocPath", JsonPrimitive(userId)).asText()

/** `resolveSensitiveProfile({ privateDoc, legacyUser })`: `{ utrNumber, vatNumber, source }`. */
suspend fun RulebookEngine.resolveSensitiveProfile(privateDoc: JsonObject?, legacyUser: JsonObject): JsonObject? =
    answer("resolveSensitiveProfile", JsonObject(mapOf(
        "privateDoc" to (privateDoc ?: JsonNull),
        "legacyUser" to legacyUser,
    ))) as? JsonObject

/** `maskSensitiveValue(value)`: "•••• 1234". iOS: `SensitiveFieldEditor` through `CanonicalBusinessEngine.maskSensitiveValue`. */
suspend fun RulebookEngine.maskSensitiveValue(value: String): String? =
    answer("maskSensitiveValue", JsonPrimitive(value)).asText()

/** `SENSITIVE_EXPORT_OPTION_LABEL`. iOS: `CanonicalBusinessEngine.sensitiveExportOptionLabel`. */
suspend fun RulebookEngine.sensitiveExportOptionLabel(): String? =
    constant("SENSITIVE_EXPORT_OPTION_LABEL").valueOrNull().asText()

/** `payProfilePath(organizationId, subjectId)`. iOS: `FirebaseBackend.loadPayProfile` path. */
suspend fun RulebookEngine.payProfilePath(organizationId: String, subjectId: String): String? =
    answer("payProfilePath", JsonPrimitive(organizationId), JsonPrimitive(subjectId)).asText()

/** `parsePayProfileDocument(id, data)`: `{ subjectId, fields }`. */
suspend fun RulebookEngine.parsePayProfileDocument(id: String, data: JsonObject): JsonObject? =
    answer("parsePayProfileDocument", JsonPrimitive(id), data) as? JsonObject

/**
 * `personPayProfileIds(person)` (§8, P495): the ids whose pay profile may hold this person's pay, in the order they are
 * tried: their own, then each `formerUserIds` entry. iOS: `CanonicalBusinessEngine` reads the same order in
 * `Rulebook+SecuritySwitches.swift` (its own loop; no engine wrapper yet).
 */
suspend fun RulebookEngine.personPayProfileIds(person: JsonObject): List<String>? =
    answer("personPayProfileIds", person).asStrings()

/**
 * `personPayProfile(person, profiles)` (§8, P495): the pay profile that counts for this person among [profiles]
 * (`parsePayProfileDocument` answers), or `Answered(null)` when none is theirs. Null when the engine had no answer.
 */
suspend fun RulebookEngine.personPayProfile(person: JsonObject, profiles: List<JsonObject>): Answered<JsonObject>? =
    when (val v = answer("personPayProfile", person, JsonArray(profiles))) {
        null -> null
        JsonNull -> Answered(null)
        else -> (v as? JsonObject)?.let { Answered(it) }
    }

/** `overlayPayProfile(person, profile)`: the person with their pay profile laid over. iOS: `AppUser.payShown`. */
suspend fun RulebookEngine.overlayPayProfile(person: JsonObject, profile: JsonObject?): JsonObject? =
    answer("overlayPayProfile", person, profile ?: JsonNull) as? JsonObject

/**
 * [overlayPayProfile] for each `(person, profile)` pair, in order, in trips ([batchInTrips]); each call sends the same
 * JSON as the single form. Null when any pair had no answer. iOS: `FirebaseBackend.overlayRosterPayIfPrivateResult`
 * (each roster user through `CanonicalBusinessEngine.overlayPayProfile`).
 */
suspend fun RulebookEngine.overlayPayProfiles(pairs: List<Pair<JsonObject, JsonObject?>>): List<JsonObject>? {
    if (pairs.isEmpty()) return emptyList()
    return batchInTrips(pairs.map { (person, profile) -> RuleCall("overlayPayProfile", args(person, profile ?: JsonNull)) })
        .map { it.valueOrNull() as? JsonObject ?: return null }
}

/**
 * `organizationPayPerson({ organizationId, person, payProfile })` (§7, §8, 1.176.0) for each `(person, pay profile)` pair, in
 * order, in trips: the person as [organizationId] pays them. The pay on a document that names another company is taken off
 * and only this company's own pay profile laid over it; anybody else comes back unchanged. Null when any had no answer. iOS
 * has no wrapper yet (its hand-off v1.176.0).
 *
 * @param people each person as stored, with their `organizationId`, and the `parsePayProfileDocument` answer that counts for
 *   them here (null: none, or private pay off).
 */
suspend fun RulebookEngine.organizationPayPeople(organizationId: String, people: List<Pair<JsonObject, JsonObject?>>): List<JsonObject>? {
    if (people.isEmpty()) return emptyList()
    return batchInTrips(people.map { (person, profile) ->
        RuleCall("organizationPayPerson", args(JsonObject(mapOf(
            "organizationId" to JsonPrimitive(organizationId),
            "person" to person,
            "payProfile" to (profile ?: JsonNull),
        ))))
    }).map { it.valueOrNull() as? JsonObject ?: return null }
}

/** `safeExternalUrl(url)`: the URL when it is safe to load, else null. iOS: `CanonicalBusinessEngine.safeExternalURL`. */
suspend fun RulebookEngine.safeExternalUrl(url: String?): Answered<String>? =
    optionalText("safeExternalUrl", str(url))

// MARK: - My notifications (iOS SettingsNotificationsHubView)

// `canManageMaterialCatalogue` is in MaterialsRules.kt (known issue #110: one wrapper per rule).

/** `visibleNotificationPreferenceKeys(audience)`. iOS: `CanonicalBusinessEngine.visibleNotificationPreferenceKeys`. */
suspend fun RulebookEngine.visibleNotificationPreferenceKeys(audience: JsonObject): List<String>? =
    answer("visibleNotificationPreferenceKeys", audience).asStrings()

/** `notificationPreferenceCopy(key, audience)`: `{ label, description }`. iOS: `CanonicalBusinessEngine.notificationPreferenceCopy`. */
suspend fun RulebookEngine.notificationPreferenceCopy(key: String, audience: JsonObject): JsonObject? =
    answer("notificationPreferenceCopy", JsonPrimitive(key), audience) as? JsonObject

/** `parseUserNotificationPreferences(raw)`: every toggle's value. iOS: `CanonicalBusinessEngine.parseUserNotificationPreferences`. */
suspend fun RulebookEngine.parseUserNotificationPreferences(raw: JsonObject?): JsonObject? =
    answer("parseUserNotificationPreferences", raw ?: JsonNull) as? JsonObject

// MARK: - Notifications inbox (iOS NotificationService.listedInbox, NotificationDeepLink)

/** `parseNotificationDocument(id, data, { timeZone, organizationId })` for each document (`readEach`). */
suspend fun RulebookEngine.parseNotifications(documents: List<StoredDocument>, timeZone: String, organizationId: String): List<JsonObject>? =
    readEach(
        "parseNotificationDocument",
        documents,
        listOf(JsonObject(mapOf("timeZone" to JsonPrimitive(timeZone), "organizationId" to JsonPrimitive(organizationId)))),
        leaveOutOdd = true,
    )

/**
 * `inboxNotificationVisibleToUser({ userId, createdAt, type }, ids, now)`. iOS: `CanonicalBusinessEngine.inboxNotificationVisibleToUser`
 * (`Rulebook+NotificationRecipients.swift`), asked per row with the person's ids (`personIdSet`).
 */
suspend fun RulebookEngine.inboxNotificationVisibleToUser(row: JsonObject, ids: List<String>, nowMs: Long): Boolean? =
    call("inboxNotificationVisibleToUser", inboxVisibleArgs(row, ids, nowMs)).valueOrNull().asBool()

private fun inboxVisibleArgs(row: JsonObject, ids: List<String>, nowMs: Long) = args(JsonObject(mapOf(
    "userId" to (row["userId"] ?: JsonNull),
    "createdAt" to (row["createdAtMs"] ?: JsonNull),
    "type" to (row["type"] ?: JsonNull),
)), JsonArray(ids.map(::JsonPrimitive)), JsonPrimitive(nowMs))

/**
 * The inbox rows `inboxNotificationVisibleToUser` keeps, newest first by `compareInboxNotificationsByCreatedAt`, in trips
 * of [READ_EACH_PER_TRIP] calls ([batchInTrips], known issue #125). iOS: `CanonicalBusinessEngine.visibleSortedInboxNotifications`
 * (`rows.filter(inboxNotificationVisibleToUser).sort(compareInboxNotificationsByCreatedAt)` in one script). The trips
 * hold each row's [inboxNotificationVisibleToUser] call (the same call) and, last of all, one sort of every row's
 * `{ createdAt, at }` (`at` is its place in [rows]) with the comparator itself, inside the script ([RuleCall.sortWith]).
 * JavaScript's sort is stable, so keeping the visible rows of the sorted list gives the order of sorting the visible
 * rows, as iOS. Kotlin only applies the answers. Null when any answer is missing or unreadable: no order is guessed.
 * Known issue #120 (was `inboxOrderKey`, a per-row key sorted in Kotlin).
 */
suspend fun RulebookEngine.visibleSortedInboxNotifications(rows: List<JsonObject>, ids: List<String>, nowMs: Long): List<JsonObject>? {
    if (rows.isEmpty()) return emptyList()
    val sort = RuleCall(
        "compareInboxNotificationsByCreatedAt",
        args(JsonArray(rows.mapIndexed { at, row ->
            JsonObject(mapOf("createdAt" to (row["createdAtMs"] ?: JsonNull), "at" to JsonPrimitive(at)))
        })),
        sortWith = true,
    )
    // In trips of READ_EACH_PER_TRIP (known issue #125): the newest 150, or every one while the inbox index is missing.
    // The sort is the last call, so it rides in the last trip with the whole list, as before.
    val answers = batchInTrips(rows.map { RuleCall("inboxNotificationVisibleToUser", inboxVisibleArgs(it, ids, nowMs)) } + sort)
    if (answers.size != rows.size + 1) return null
    val visible = answers.take(rows.size).map { it.valueOrNull().asBool() ?: return null }
    val order = (answers.last().valueOrNull() as? JsonArray)
        ?.map { ((it as? JsonObject)?.get("at") as? JsonPrimitive)?.takeUnless { p -> p.isString }?.intOrNull ?: return null }
        ?: return null
    // The engine's answer must be every row once; anything else is unreadable.
    if (order.sorted() != rows.indices.toList()) return null
    return order.filter { visible[it] }.map { rows[it] }
}

/**
 * `notificationDestination({ type, relatedId, dayKey, catalogue, role, deepLinkUserId })`: `{ kind, relatedId?, dayKey?, userId?, catalogue? }`.
 * The person is the row's own `deepLinkUserId`, never its `userId`, which is who the notice was sent to (1.182.0, P830).
 * iOS: `CanonicalBusinessEngine.notificationDestination` (`NotificationDeepLink.route`).
 */
suspend fun RulebookEngine.notificationDestination(row: JsonObject, role: String): JsonObject? =
    answer("notificationDestination", JsonObject(mapOf(
        "type" to (row["type"] ?: JsonNull),
        "relatedId" to (row["relatedId"] ?: JsonNull),
        "dayKey" to (row["dayKey"] ?: JsonNull),
        "catalogue" to (row["catalogue"] ?: JsonNull),
        "role" to JsonPrimitive(role),
        "deepLinkUserId" to (row["deepLinkUserId"] ?: JsonNull),
    ))) as? JsonObject

// MARK: Notification writes (§13, wave 1 slice 5)

/**
 * `unreadNotificationBadgeCount(rows, ids, now)`: unread inbox rows addressed to one of the person's ids, for the bell
 * dot. iOS: `CanonicalBusinessEngine.unreadNotificationBadgeCount` (called from `NotificationService.setUnreadCount`).
 * [rows] are `parseNotificationDocument` rows. Null: no answer.
 */
suspend fun RulebookEngine.unreadNotificationBadgeCount(rows: List<JsonObject>, ids: List<String>, nowMs: Long): Int? =
    answer(
        "unreadNotificationBadgeCount",
        JsonArray(rows.map { row ->
            JsonObject(mapOf(
                "userId" to (row["userId"] ?: JsonNull),
                "createdAt" to (row["createdAtMs"] ?: JsonNull),
                "type" to (row["type"] ?: JsonNull),
                "isRead" to (row["isRead"] ?: JsonNull),
            ))
        }),
        JsonArray(ids.map(::JsonPrimitive)),
        JsonPrimitive(nowMs),
    ).asNumber()?.toInt()

/**
 * `NOTIFICATION_ICON_BADGE_CLEARS_ON_FOREGROUND` (§13, 1.79.0): whether the app-icon number clears while the app is open.
 * False today: the icon is the unread inbox count, always. iOS: `CanonicalBusinessEngine.notificationIconBadgeClearsOnForeground`
 * (read by `NotificationService.clearAppIconBadgeIfNeeded` / `syncAppIconBadgeToUnreadCount`). Null: no answer.
 */
suspend fun RulebookEngine.notificationIconBadgeClearsOnForeground(): Boolean? =
    constant("NOTIFICATION_ICON_BADGE_CLEARS_ON_FOREGROUND").valueOrNull().asBool()

/** What `notificationReadWriteFields` says for one row. */
sealed interface NotificationReadWrite {
    /** Write these fields (`{ isRead: true }`), with no write metadata. */
    data class Write(val fields: JsonObject) : NotificationReadWrite

    /** The row is already read: nothing is written. */
    data object AlreadyRead : NotificationReadWrite
}

/**
 * `notificationReadWriteFields({ isRead })` (RULEBOOK §13): `{ set: { isRead: true } }`, or null when the row is
 * already read. iOS: `FirebaseBackend.markNotificationRead` passes `["isRead": wasRead]` the same way. Null here:
 * no answer.
 */
suspend fun RulebookEngine.notificationReadWriteFields(wasRead: Boolean): NotificationReadWrite? =
    when (val answer = call(
        "notificationReadWriteFields",
        args(JsonObject(mapOf("isRead" to JsonPrimitive(wasRead)))),
        memo = true,
    )) {
        is RuleAnswer.NoAnswer -> null
        is RuleAnswer.Value -> when (val json = answer.json) {
            JsonNull -> NotificationReadWrite.AlreadyRead
            is JsonObject -> NotificationReadWrite.Write(json)
            else -> null
        }
    }

// MARK: Push taps (§13, wave 1 slice 6)

/**
 * `pushPayloadFields(row)` (RULEBOOK 1.16.0 §13, `PUSH_PAYLOAD_KEYS`): the payload fields of a tapped push, the same
 * shape on every platform. [raw] is whatever the tap carried (a push's data keys arrive as the launch intent's
 * extras); the rulebook keeps only its own keys and drops empty or malformed ones. iOS:
 * `CanonicalBusinessEngine.pushPayloadFields` (`NotificationDeepLink.payloadFields`). Null: no answer.
 */
suspend fun RulebookEngine.pushPayloadFields(raw: Map<String, String>): Map<String, String>? {
    val answer = answer("pushPayloadFields", JsonObject(raw.mapValues { JsonPrimitive(it.value) })) as? JsonObject
        ?: return null
    return answer.mapValues { (_, value) -> value.asText() ?: return null }
}

/**
 * `notificationOrganizationSwitch({ rowOrganizationId, openOrganizationId, membershipIds })`: the company to open
 * before routing a tap, or `Answered(null)` to route in the open one. iOS:
 * `CanonicalBusinessEngine.notificationOrganizationSwitch` (`NotificationDeepLink.organizationToOpen`). Null: no answer.
 */
suspend fun RulebookEngine.notificationOrganizationSwitch(
    rowOrganizationId: String?,
    openOrganizationId: String?,
    membershipIds: List<String>,
): Answered<String>? =
    optionalText("notificationOrganizationSwitch", JsonObject(mapOf(
        "rowOrganizationId" to str(rowOrganizationId),
        "openOrganizationId" to str(openOrganizationId),
        "membershipIds" to JsonArray(membershipIds.map(::JsonPrimitive)),
    )))
