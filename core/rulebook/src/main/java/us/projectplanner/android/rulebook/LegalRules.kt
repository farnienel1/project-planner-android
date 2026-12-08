package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * The customer legal pack gate (rulebook 1.32.0). iOS twins: `CanonicalBusinessEngine.legalPackNeedsAcceptance` and
 * `legalPackAcceptanceWriteFields` (Core/Rulebook+Release1320.swift).
 */

/** `legalPackNeedsAcceptance({ policyAccepted, acceptedVersion, currentVersion })`. Null without an answer. */
suspend fun RulebookEngine.legalPackNeedsAcceptance(
    policyAccepted: Boolean?,
    acceptedVersion: String?,
    currentVersion: String,
): Boolean? = call(
    "legalPackNeedsAcceptance",
    JsonArray(listOf(JsonObject(mapOf(
        "policyAccepted" to (policyAccepted?.let(::JsonPrimitive) ?: JsonNull),
        "acceptedVersion" to (acceptedVersion?.let(::JsonPrimitive) ?: JsonNull),
        "currentVersion" to JsonPrimitive(currentVersion),
    )))),
    memo = true,
).valueOrNull().let { (it as? JsonPrimitive)?.takeUnless { p -> p.isString }?.booleanOrNull }

/**
 * The token that stands for the acceptance time in [legalPackAcceptanceWriteFields]'s answer. The script can't hold a
 * Firestore Timestamp, so, as on iOS (`legalPackAcceptedAtToken`), the caller swaps every field equal to this token
 * for the real time.
 */
const val LEGAL_PACK_ACCEPTED_AT_TOKEN = "__legalPackAcceptedAt__"

/**
 * `legalPackAcceptanceWriteFields({ userId, version, acceptedAt, platform: 'android' })`: the fields of the one
 * `users/{uid}` update, write metadata included. Fields holding [LEGAL_PACK_ACCEPTED_AT_TOKEN] take the acceptance
 * time. Null when the rulebook gave none (blank id or version, or no answer).
 */
suspend fun RulebookEngine.legalPackAcceptanceWriteFields(userId: String, version: String): JsonObject? =
    call(
        "legalPackAcceptanceWriteFields",
        JsonArray(listOf(JsonObject(mapOf(
            "userId" to JsonPrimitive(userId),
            "version" to JsonPrimitive(version),
            "acceptedAt" to JsonPrimitive(LEGAL_PACK_ACCEPTED_AT_TOKEN),
            "platform" to JsonPrimitive("android"),
        )))),
    ).valueOrNull() as? JsonObject
