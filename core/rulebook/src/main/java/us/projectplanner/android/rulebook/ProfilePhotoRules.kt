package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

// My Profile's photo (parity A18; RULEBOOK §12 "Profile photo" (P58), §24 "What may be uploaded"). Where the photo is
// stored, what is written on `users/{uid}` when it changes, its size cap and its two messages are the rulebook's.
// iOS has no wrappers for these yet: it builds the same path and fields in Swift (`FirebaseBackend.uploadUserProfilePhoto`
// → `StorageUploadPolicy.profileObjectName`, `updateUserProfilePhotoURL`), which `lib/canonical/profilePhoto.ts` says is
// the same answer. A null return means the engine had no answer: nothing is uploaded or written.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * `profilePhotoStoragePath(organizationId, userId)` → `organizations/{orgId}/userProfiles/{uid}/profile.jpg` (a fixed
 * name: a new photo replaces the old one). `""` without an organisation or user, returned as null here like no answer:
 * nothing is uploaded either way. iOS: Swift `"organizations/\(organizationId)/userProfiles/\(userId)/\(profileObjectName)"`.
 */
suspend fun RulebookEngine.profilePhotoStoragePath(organizationId: String, userId: String): String? =
    call("profilePhotoStoragePath", args(JsonPrimitive(organizationId), JsonPrimitive(userId)), memo = true)
        .valueOrNull().asText()?.takeIf { it.isNotBlank() }

/**
 * What `profilePhotoWriteFields(url)` says to write on `users/{uid}`: [set] (`profilePhotoURL`), [remove] (a blank URL
 * removes `profilePhotoURL`), [serverTimeFields] (`profilePhotoUpdatedAt`, `updatedAt`) and whether the write metadata
 * goes with it ([withWriteMetadata], true).
 */
data class ProfilePhotoWrite(
    val set: JsonObject,
    val remove: List<String>,
    val serverTimeFields: List<String>,
    val withWriteMetadata: Boolean,
)

/**
 * `profilePhotoWriteFields(url)` (RULEBOOK §12, P58): the partial update of `users/{uid}` after an upload. iOS: Swift
 * `FirebaseBackend.updateUserProfilePhotoURL(userId:url:)` (the same fields). Null: no answer.
 */
suspend fun RulebookEngine.profilePhotoWriteFields(url: String): ProfilePhotoWrite? {
    val answer = call("profilePhotoWriteFields", args(JsonPrimitive(url))).valueOrNull() as? JsonObject ?: return null
    val set = answer["set"] as? JsonObject ?: return null
    val remove = (answer["remove"] as? JsonArray)?.map { it.asText() ?: return null } ?: return null
    val serverTime = (answer["serverTimeFields"] as? JsonArray)?.map { it.asText() ?: return null } ?: return null
    val metadata = (answer["withWriteMetadata"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
    return ProfilePhotoWrite(set, remove, serverTime, metadata)
}

/** `PROFILE_PHOTO_TOO_LARGE_MESSAGE`. iOS: Swift `oversizedMessage` in `uploadUserProfilePhoto` (the same words). */
suspend fun RulebookEngine.profilePhotoTooLargeMessage(): String? =
    constant("PROFILE_PHOTO_TOO_LARGE_MESSAGE").valueOrNull().asText()

/** `PROFILE_PHOTO_PROCESS_FAILED_MESSAGE`. iOS: Swift `encodeFailedMessage` in `uploadUserProfilePhoto` (the same words). */
suspend fun RulebookEngine.profilePhotoProcessFailedMessage(): String? =
    constant("PROFILE_PHOTO_PROCESS_FAILED_MESSAGE").valueOrNull().asText()

/**
 * `UPLOAD_ALLOWED_TYPES[kind].maxBytes` (RULEBOOK §24): the most bytes an upload of [kind] may be (`profile_photo`:
 * 2 MB). iOS: `StorageUploadPolicy.maxBytes(for:)` → `CanonicalBusinessEngine.uploadAllowedTypes[kind].maxBytes`.
 * Null: no answer or no such kind.
 */
suspend fun RulebookEngine.uploadMaxBytes(kind: String): Long? {
    val types = constant("UPLOAD_ALLOWED_TYPES").valueOrNull() as? JsonObject ?: return null
    val row = types[kind] as? JsonObject ?: return null
    return (row["maxBytes"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
}

/**
 * `PROFILE_PHOTO_PHONE_REDRAW` (P263, §36; 1.187.0: 512 px, was 2560): how a phone redraws the profile photo. iOS holds the same numbers in Swift
 * (`StorageUploadPolicy`, `uploadUserProfilePhoto`). Null: no answer, so nothing is uploaded.
 */
suspend fun RulebookEngine.profilePhotoRedraw(): PhotoRedraw? {
    val o = constant("PROFILE_PHOTO_PHONE_REDRAW").valueOrNull() as? JsonObject ?: return null
    fun number(name: String) = (o[name] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
    return PhotoRedraw(
        maxLongEdge = number("maxLongEdge")?.toInt() ?: return null,
        targetBytes = number("targetBytes")?.toLong() ?: return null,
        firstQuality = number("firstQuality") ?: return null,
        lowerQualities = (o["lowerQualities"] as? JsonArray)?.map { (it as? JsonPrimitive)?.takeUnless { p -> p.isString }?.doubleOrNull ?: return null } ?: return null,
        firstShrinkFactor = number("firstShrinkFactor") ?: return null,
        shrinkFactor = number("shrinkFactor") ?: return null,
        shrinkSteps = number("shrinkSteps")?.toInt() ?: return null,
        minLongEdge = number("minLongEdge")?.toInt() ?: return null,
    )
}

/**
 * How a phone makes a photo smaller before the upload (`PROFILE_PHOTO_PHONE_REDRAW`'s shape; iOS `StorageUploadPolicy`):
 * at most [maxLongEdge] px on the long edge (never enlarged), as JPEG at [firstQuality], then at each of [lowerQualities];
 * still over [targetBytes]: [firstShrinkFactor] of that size, then [shrinkFactor] of the one before, at most [shrinkSteps]
 * sizes and none under [minLongEdge] px, each at every quality. Qualities and factors are fractions of 1.
 */
data class PhotoRedraw(
    val maxLongEdge: Int,
    val targetBytes: Long,
    val firstQuality: Double,
    val lowerQualities: List<Double>,
    val firstShrinkFactor: Double,
    val shrinkFactor: Double,
    val shrinkSteps: Int,
    val minLongEdge: Int,
)
