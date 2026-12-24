package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

// This device's push token (RULEBOOK §13 "Device push tokens belong to exactly one account", §36 "Push tokens (P41)",
// rulebook 1.124.0; web lib/canonical/pushTokens.ts). Kotlin only passes inputs and returns answers. A null return means
// the engine had no answer: nothing is written.
//
// iOS twins: iOS keeps Swift copies of these rules rather than CanonicalBusinessEngine wrappers
// (`LaunchStartupPolicy.nextStoredPushTokens`, `PushTokenDeviceMemory.tokensReplacedBy` /
// `tokensToRemoveOnSignOut`, `LaunchStartupPolicy.pushTokenStoredLimit`); `isPushTokenPlaceholderUserId` is called
// through `CanonicalBusinessEngine.callJSON` (Rulebook1170Tests). Android calls the rulebook for all of them.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun str(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun texts(values: List<String>): JsonArray = JsonArray(values.map(::JsonPrimitive))

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.asStrings(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

/**
 * `isPushTokenPlaceholderUserId(userId)` (1.17.0, §13): true when a users document id is UUID-shaped (an invite /
 * placeholder document, never a Firebase Auth uid). A push token is never written to one. iOS: called through
 * `CanonicalBusinessEngine.callJSON("isPushTokenPlaceholderUserId")`; `FirebaseBackend.writePushTokens` guards on the
 * auth uid.
 */
suspend fun RulebookEngine.isPushTokenPlaceholderUserId(userId: String): Boolean? =
    call("isPushTokenPlaceholderUserId", args(JsonPrimitive(userId))).valueOrNull().asBool()

/**
 * `nextStoredPushTokens(existing, current, failedTokens)` (1.124.0, P41): the `pushTokens` list to store when this
 * device registers [current]: [current] first, then the stored tokens once each, never one in [failedTokens], at most
 * `PUSH_TOKEN_STORED_LIMIT`. [existing] is the stored list as read (any JSON values; the rule trims and skips what is
 * not a token). Written only when it differs from the stored list. iOS: `LaunchStartupPolicy.nextStoredPushTokens`.
 */
suspend fun RulebookEngine.nextStoredPushTokens(existing: JsonArray, current: String, failedTokens: List<String>): List<String>? =
    call("nextStoredPushTokens", args(existing, JsonPrimitive(current), texts(failedTokens))).valueOrNull().asStrings()

/**
 * `pushTokensReplacedBy(current, previous)` (1.124.0, P41): the token this device wrote last time when it now has a
 * different one (the old token to drop), else empty. iOS: `PushTokenDeviceMemory.tokensReplacedBy`.
 */
suspend fun RulebookEngine.pushTokensReplacedBy(current: String, previous: String?): List<String>? =
    call("pushTokensReplacedBy", args(JsonPrimitive(current), str(previous))).valueOrNull().asStrings()

/**
 * `pushTokensToRemoveOnSignOut(current, previous)` (1.124.0, P41): the tokens sign-out removes from the signed-in
 * account: this device's current and previous tokens, trimmed, non-empty, once each, current first. iOS:
 * `PushTokenDeviceMemory.tokensToRemoveOnSignOut`.
 */
suspend fun RulebookEngine.pushTokensToRemoveOnSignOut(current: String?, previous: String?): List<String>? =
    call("pushTokensToRemoveOnSignOut", args(str(current), str(previous))).valueOrNull().asStrings()

/**
 * `pushTokenList(raw)` (1.16.0, §13): a stored `pushTokens` value (an array, or one legacy string) as a de-duplicated
 * list of tokens. For the Notifications check's "Saved to your account" (iOS `pushTokenSavedOnOwnAccount` reads the
 * array in Swift). [raw] is the stored value, JSON null when missing.
 */
suspend fun RulebookEngine.pushTokenList(raw: JsonElement): List<String>? =
    call("pushTokenList", args(raw)).valueOrNull().asStrings()

/** `PUSH_TOKEN_STORED_LIMIT` (1.124.0, P41: 8). iOS: `LaunchStartupPolicy.pushTokenStoredLimit` (a Swift constant). */
suspend fun RulebookEngine.pushTokenStoredLimit(): Int? =
    (constant("PUSH_TOKEN_STORED_LIMIT").valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull

/**
 * `WRITE_TIMINGS.signOutCleanupSeconds` (1.124.0, P37: 5): how long sign-out waits for this device's push token to be
 * removed before it signs out anyway. Null without an answer or when it is not a number. iOS:
 * `SignOutSequence.defaultCleanupTimeoutSeconds` (a Swift constant, 5).
 */
suspend fun RulebookEngine.signOutCleanupSeconds(): Double? {
    val o = constant("WRITE_TIMINGS").valueOrNull() as? JsonObject ?: return null
    return (o["signOutCleanupSeconds"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
}

/**
 * `PUSH_TEST_NOTICE_TYPE` (1.4.0, §13: `push_test`): the stored type of the Notifications check's "Send test
 * notification" row. iOS: the Swift enum `.pushTest` (no wrapper).
 */
suspend fun RulebookEngine.pushTestNoticeType(): String? = textConstant("PUSH_TEST_NOTICE_TYPE")

/** `PUSH_TEST_NOTICE_TITLE` (P270, §13: "Test notification"). iOS: the same words in Swift (no wrapper). */
suspend fun RulebookEngine.pushTestNoticeTitle(): String? = textConstant("PUSH_TEST_NOTICE_TITLE")

/** `PUSH_TEST_NOTICE_MESSAGE` (P270, §13). iOS: the same words in Swift (no wrapper). */
suspend fun RulebookEngine.pushTestNoticeMessage(): String? = textConstant("PUSH_TEST_NOTICE_MESSAGE")

/**
 * `pushTestRecipients(actor)` (1.4.0, §13): who a `push_test` row goes to — the signed-in user only ([actor], the
 * Firebase Auth uid), empty for none. Null without an answer. iOS: `CanonicalBusinessEngine.pushTestRecipients(actor:)`
 * (Core/Rulebook+CompanyActivity.swift).
 */
suspend fun RulebookEngine.pushTestRecipients(actor: String?): List<String>? =
    call("pushTestRecipients", args(str(actor))).valueOrNull().asStrings()

/**
 * `devicePushAllowed(prefs, type)` (§13): the type sends a device push and the person's toggle for it is on. [prefs] is
 * `parseUserNotificationPreferences`' answer. iOS: `CanonicalBusinessEngine.devicePushAllowed(prefs:type:)`, which
 * `NotificationService.foregroundPresentationOptions` asks before showing a push that arrives while the app is open.
 */
suspend fun RulebookEngine.devicePushAllowed(prefs: JsonObject, type: String): Boolean? =
    call("devicePushAllowed", args(prefs, JsonPrimitive(type))).valueOrNull().asBool()
