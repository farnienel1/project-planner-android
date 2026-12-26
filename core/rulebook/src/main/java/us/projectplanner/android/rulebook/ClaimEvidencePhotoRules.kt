package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

// RULEBOOK 1.134.0 §26: a claim evidence photo's size, its encodings and the date-and-time stamp drawn on it
// (`CLAIM_EVIDENCE_PHOTO_SPEC`). iOS: `Rulebook+Group3Alignment.swift`.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

/** One JPEG encoding to try: the photo's long edge in pixels and the quality, 0 to 1. iOS: `ClaimEvidencePhotoEncodeAttempt`. */
data class ClaimEvidencePhotoAttempt(val longEdge: Int, val quality: Double)

/** `CLAIM_EVIDENCE_PHOTO_SPEC.targetBytes`: the size to fit when it can. iOS: `CanonicalBusinessEngine.claimEvidencePhotoTargetBytes`. */
suspend fun RulebookEngine.claimEvidencePhotoTargetBytes(): Long? =
    ((constant("CLAIM_EVIDENCE_PHOTO_SPEC").valueOrNull() as? JsonObject)?.get("targetBytes") as? JsonPrimitive)?.longOrNull

/**
 * `claimEvidencePhotoStampText(atMs, timeZone)`: "21 Dec 2026, 14:05", the moment's day and clock in the organisation's
 * zone. [added] (1.187.0): "Added 21 Dec 2026, 14:05", when the moment is when the photo was added and not when it was
 * taken; a photo this phone took is never one, so the app leaves it out. iOS: `CanonicalBusinessEngine.claimEvidencePhotoStampText`.
 */
suspend fun RulebookEngine.claimEvidencePhotoStampText(atMs: Long, timeZone: String, added: Boolean = false): String? {
    val moment = listOf(JsonPrimitive(atMs), JsonPrimitive(timeZone))
    val options = if (added) listOf(JsonObject(mapOf("added" to JsonPrimitive(true)))) else emptyList()
    return (call("claimEvidencePhotoStampText", JsonArray(moment + options)).valueOrNull() as? JsonPrimitive)
        ?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank)
}

/** `claimEvidencePhotoEncodeAttempts(width, height)`: the encodings to try, in order. iOS: `CanonicalBusinessEngine.claimEvidencePhotoEncodeAttempts`. */
suspend fun RulebookEngine.claimEvidencePhotoEncodeAttempts(width: Int, height: Int): List<ClaimEvidencePhotoAttempt>? =
    (call("claimEvidencePhotoEncodeAttempts", args(JsonPrimitive(width), JsonPrimitive(height))).valueOrNull() as? JsonArray)?.map { row ->
        val fields = row as? JsonObject ?: return null
        ClaimEvidencePhotoAttempt(
            (fields["longEdge"] as? JsonPrimitive)?.intOrNull ?: return null,
            (fields["quality"] as? JsonPrimitive)?.doubleOrNull ?: return null,
        )
    }?.takeIf { it.isNotEmpty() }

/** `claimEvidencePhotoStampScale(longEdge)` for each of [longEdges]. iOS: `CanonicalBusinessEngine.claimEvidencePhotoStampScale`. */
suspend fun RulebookEngine.claimEvidencePhotoStampScales(longEdges: List<Int>): Map<Int, Double>? {
    val answers = batch(longEdges.map { RuleCall("claimEvidencePhotoStampScale", args(JsonPrimitive(it))) })
    if (answers.size != longEdges.size) return null
    return longEdges.zip(answers).associate { (edge, answer) ->
        edge to ((answer.valueOrNull() as? JsonPrimitive)?.doubleOrNull ?: return null)
    }
}
