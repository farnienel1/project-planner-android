package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// Warnings' material cut-off and unverified-account rows (RULEBOOK §5, §17; web `lib/canonical/materialCutOffWarnings.ts`,
// `warningRows.ts`). iOS: `CanonicalBusinessEngine.materialCutOffWarningRows` (`Rulebook+Warnings.swift`) and
// `CanonicalBusinessEngine.objectRows(function: "unverifiedOperativeRows", …)` (`WarningsComputation.unverifiedRows`).
// Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

/**
 * `materialCutOffWarningRows({ now, timeZone, cutOff, projects, bookings, materials, sendRecords, scope })`: after the
 * organisation's cut-off, one row per job with an active booking tomorrow whose lines for tomorrow are missing or not all
 * ordered. Each row: `id` / `resolutionKey` (`materials-{job}-{day}`), `title`, `message`, `projectId`, `jobNumber`,
 * `projectLabel`, `dayKey` (tomorrow), `unorderedCount`, `cutOffLabel`, `severity`. Null when the engine had no answer.
 * iOS: `CanonicalBusinessEngine.materialCutOffWarningRows` (`WarningsComputation.materialCutOffRows`).
 */
suspend fun RulebookEngine.materialCutOffWarningRows(input: JsonObject): List<JsonObject>? =
    call("materialCutOffWarningRows", args(input)).valueOrNull().objects()

/**
 * `unverifiedOperativeRows({ referenceIso, timeZone, operatives, people, scope })`: active operatives rows whose
 * operative-mode account still has no password three working days after it was made (never a ghost). Each row: `id`
 * (`unverified-{operativeId}`), `operativeId`, `operativeName`, `email`, `title`, `message`. Null when the engine had no
 * answer. iOS: `CanonicalBusinessEngine.objectRows(function: "unverifiedOperativeRows", …)`
 * (`WarningsComputation.unverifiedRows`).
 */
suspend fun RulebookEngine.unverifiedOperativeRows(input: JsonObject): List<JsonObject>? =
    call("unverifiedOperativeRows", args(input)).valueOrNull().objects()
