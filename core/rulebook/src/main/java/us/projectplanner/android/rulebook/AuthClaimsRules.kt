package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * RULEBOOK 1.32.4 (§16): the security rules read the signed-in person's role and company facts from the ID token's
 * custom claim `pp`. The Cloud Function writes the marker `users/{uid}/private/authClaims` `{ v }` after every claims
 * change; the app refreshes its token when the token's claims are older. Web `lib/canonical/authClaims.ts`.
 * iOS twins: `CanonicalBusinessEngine.authClaimsMarkerPath(uid:)` and `authClaimsTokenIsStale(markerVersion:tokenClaims:)`
 * (`Core/Rulebook+AuthClaims.swift`). The claims are for the rules only: nothing on Android decides access from them.
 */

/**
 * `authClaimsMarkerPath(uid)`: the marker document's path (`users/{uid}/private/authClaims`). Null when the uid is
 * blank or the engine did not answer (iOS: nil for an empty uid or no answer; the token then refreshes hourly).
 */
suspend fun RulebookEngine.authClaimsMarkerPath(uid: String): String? {
    val trimmed = uid.trim()
    if (trimmed.isEmpty()) return null
    val answer = call("authClaimsMarkerPath", JsonArray(listOf(JsonPrimitive(trimmed))), memo = true).valueOrNull()
    return (answer as? JsonPrimitive)?.takeIf { it.isString }?.content?.ifEmpty { null }
}

/**
 * `authClaimsTokenIsStale(markerVersion, tokenClaims)`: true when the token's claims are not the ones the marker
 * names (claims missing or unreadable included). [markerVersion] is the marker's `v` exactly as stored: the rulebook
 * itself answers false for anything that is not a finite number, so Android never judges it. [tokenClaims] is the ID
 * token's claims as the SDK gives them (`GetTokenResult.claims`), or null when they could not be read (the rulebook
 * then answers true for a usable marker, as iOS and web refresh unreadable claims). Null when the engine did not answer.
 */
suspend fun RulebookEngine.authClaimsTokenIsStale(markerVersion: JsonElement, tokenClaims: JsonObject?): Boolean? =
    call("authClaimsTokenIsStale", JsonArray(listOf(markerVersion, tokenClaims ?: JsonNull)))
        .valueOrNull().let { (it as? JsonPrimitive)?.takeUnless { p -> p.isString }?.booleanOrNull }

/**
 * `parseAuthClaims(raw)`: the token's `pp` claim read as the rulebook reads it (`version`, `stamp`,
 * `homeOrganizationId`, `homeFlags`, `organizations`, `omittedCount`). Null when there are no claims of that shape or
 * the engine did not answer. iOS does not call it; Android uses it only in tests, to read a token's `stamp`.
 */
suspend fun RulebookEngine.parseAuthClaims(tokenClaims: JsonObject?): JsonObject? =
    call("parseAuthClaims", JsonArray(listOf(tokenClaims ?: JsonNull))).valueOrNull() as? JsonObject
