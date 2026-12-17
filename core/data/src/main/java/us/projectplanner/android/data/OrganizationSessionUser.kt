package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.rulebook.OrganizationSessionProfile
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.memberLineManagerPathAnswer
import us.projectplanner.android.rulebook.organizationSessionProfile
import us.projectplanner.android.rulebook.permissionLevelOf
import us.projectplanner.android.rulebook.taskViewerRole

/**
 * The person as a company that is not their home one sees them (P46; iOS `loadDeviceSessionProfile`). Reads, as iOS
 * does, `users/{uid}/orgMemberships/{org}` and `organizations/{org}/memberLineManagers/{uid}` (server, then this
 * phone's copy), and takes every decision from the rulebook's `organizationSessionProfile`: level, toggles, active,
 * self-manage toggles and line manager. Nothing is written (iOS: "Does not write `users/{uid}`").
 */
class OrganizationSessionUser(private val engine: RulebookEngine, private val reader: DocumentReader) {
    sealed interface Result {
        /**
         * [userDocument] is what the rest of the app reads as the person's `users/{uid}` in this company: the stored
         * document with the profile's fields in place of the home company's ([sessionUserDocument]).
         */
        data class Ready(val profile: OrganizationSessionProfile, val userDocument: JsonObject) : Result

        /** The membership could be read neither from the server nor from this phone. */
        data object Unreadable : Result

        data object RulesUnavailable : Result
    }

    /**
     * [user] is `users/{uid}` as read; [organization] the company's document as read (its `members[uid]` and
     * `creatorUserId` are passed to the rulebook as stored).
     */
    suspend fun load(uid: String, organizationId: String, user: JsonObject, organization: Map<String, Any?>): Result {
        // iOS reads the membership with a 4-second server limit and the cached copy after. When neither answers, iOS
        // keeps the home company's rights; Android opens nothing rather than use them (known issue #173).
        val membership = when (val read = reader.serverThenCache("users/$uid/orgMemberships/$organizationId")) {
            is DocumentRead.Found -> FirestoreJson.document(read.data)
            DocumentRead.Missing -> null
            is DocumentRead.Failed -> return Result.Unreadable
        }
        // iOS `readMemberLineManagerRecord`: a failed read is no record (the rulebook then gives none here).
        val path = engine.memberLineManagerPathAnswer(organizationId, uid) ?: return Result.RulesUnavailable
        val record = path.value?.let { p ->
            (reader.serverThenCache(p) as? DocumentRead.Found)?.let { FirestoreJson.document(it.data) }
        }
        val profile = engine.organizationSessionProfile(
            organizationId = organizationId,
            userId = uid,
            user = user,
            membership = membership,
            membersRole = (organization["members"] as? Map<*, *>)?.get(uid) as? String,
            creatorUserId = organization["creatorUserId"] as? String,
            lineManagerRecord = record,
        ) ?: return Result.RulesUnavailable
        val document = sessionUserDocument(user, profile)
        // The rest of the app reads the level and super-admin from this document (`permissionLevelOf`,
        // `taskViewerRole`). When those rulebook answers disagree with the profile's (a membership whose role and
        // toggles disagree, such as role "manager" with `adminAccess` on), nothing opens rather than give two screens
        // two different levels (review H1; known issue #173, P264).
        val level = engine.permissionLevelOf(document) ?: return Result.RulesUnavailable
        val superAdmin = (engine.taskViewerRole(document)?.get("isSuperAdmin") as? JsonPrimitive)
            ?.takeUnless { it.isString }?.booleanOrNull ?: return Result.RulesUnavailable
        if (level != profile.level || superAdmin != profile.isSuperAdmin) return Result.RulesUnavailable
        return Result.Ready(profile, document)
    }
}

/**
 * The stored `users/{uid}` with every field the profile answers replaced by the profile's answer, as iOS replaces them
 * on its `AppUser` (`organizationId`, `role`, `permissions`, `isSuperAdmin`, `isActive`, the self-manage toggles and the
 * line manager); the name, email, phone, photo and terms acceptance stay the person's own. No value is worked out
 * here: each is copied from [profile]. The toggles are written both flat and under `permissions`, so a reader that
 * looks in either finds the profile's.
 */
internal fun sessionUserDocument(user: JsonObject, profile: OrganizationSessionProfile): JsonObject =
    JsonObject(buildMap<String, JsonElement> {
        putAll(user)
        put("organizationId", JsonPrimitive(profile.organizationId))
        put("role", JsonPrimitive(profile.level))
        put("isSuperAdmin", JsonPrimitive(profile.isSuperAdmin))
        put("organizationSuperAdmin", JsonPrimitive(profile.isSuperAdmin))
        put("isActive", JsonPrimitive(profile.isActive))
        for ((key, value) in profile.permissions) put(key, value)
        put("annualLeaveSelfBook", JsonPrimitive(profile.annualLeaveSelfBook))
        put("timesheetSelfSign", JsonPrimitive(profile.timesheetSelfSign))
        put(
            "permissions",
            JsonObject(profile.permissions + mapOf(
                "annualLeaveSelfBook" to JsonPrimitive(profile.annualLeaveSelfBook),
                "timesheetSelfSign" to JsonPrimitive(profile.timesheetSelfSign),
            )),
        )
        put("assignedManagerUserIds", JsonArray(profile.assignedManagerUserIds.map(::JsonPrimitive)))
        val single = profile.assignedManagerUserId
        if (single != null) put("assignedManagerUserId", JsonPrimitive(single)) else remove("assignedManagerUserId")
        put("hasNoLineManager", JsonPrimitive(profile.hasNoLineManager))
    })
