package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Give app access (RULEBOOK §11, 1.34.0; web `lib/canonical/ghostOperatives.ts`): an admin turns a ghost into an ordinary
// invite. iOS twins: `Rulebook+Ghosts.swift` (`GhostRulebook.canUpgrade`, `CanonicalBusinessEngine.ghostUpgradeRefusal`,
// `ghostUpgradeRefusalMessage`, `ghostUpgradeWrites`), used by `UserStore.giveGhostAppAccess`.

private suspend fun RulebookEngine.ask(function: String, vararg values: JsonElement) = call(function, JsonArray(values.toList())).valueOrNull()

/** `canUpgradeGhost(viewer, ghost)`: whether "Give app access" shows on this person's page. Null: no answer. */
suspend fun RulebookEngine.canUpgradeGhost(viewer: JsonObject, ghost: JsonObject): Boolean? =
    (ask("canUpgradeGhost", viewer, ghost) as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull()

/** The button's words (`GHOST_UPGRADE_LABEL`, `GHOST_UPGRADE_HELP`). */
data class GhostUpgradeWords(val label: String, val help: String)

suspend fun RulebookEngine.ghostUpgradeWords(): GhostUpgradeWords? =
    GhostUpgradeWords(textConstant("GHOST_UPGRADE_LABEL") ?: return null, textConstant("GHOST_UPGRADE_HELP") ?: return null)

/** `ghostUpgradeRefusal(viewer, ghost, email)` in the rulebook's words (`GHOST_UPGRADE_REFUSAL_MESSAGES`); [Answered] null: allowed. */
suspend fun RulebookEngine.ghostUpgradeRefusalMessage(viewer: JsonObject, ghost: JsonObject, email: String): Answered<String>? =
    when (val code = ask("ghostUpgradeRefusal", viewer, ghost, JsonPrimitive(email))) {
        null -> null
        JsonNull -> Answered(null)
        else -> (constant("GHOST_UPGRADE_REFUSAL_MESSAGES").valueOrNull() as? JsonObject)?.text((code as? JsonPrimitive)?.content.orEmpty())?.let { Answered(it) }
    }

/** `ghostUpgradeWrites`: one batch. [remove]: the fields taken off the ghost's document. */
data class GhostUpgradePlan(
    val userPath: String,
    val userSet: JsonObject,
    val userRemove: List<String>,
    val invitationPath: String,
    val invitation: JsonObject,
    val claimPath: String,
    val claim: JsonObject,
)

/**
 * `ghostUpgradeWrites({ viewer, organizationId, ghostId, ghost, email, invitationId, invitedBy, now, actorUserId, platform: 'android' })`.
 * [ghost] is `users/{ghostId}` as stored. `now` is null: the caller writes `createdAt` as the server's time. Null: no
 * answer, or `ghostUpgradeRefusal` refuses.
 */
suspend fun RulebookEngine.ghostUpgradeWrites(
    viewer: JsonObject,
    organizationId: String,
    ghostId: String,
    ghost: JsonObject,
    email: String,
    invitationId: String,
    invitedBy: String,
    actorUserId: String,
): GhostUpgradePlan? {
    val input = JsonObject(mapOf(
        "viewer" to viewer, "organizationId" to JsonPrimitive(organizationId), "ghostId" to JsonPrimitive(ghostId), "ghost" to ghost,
        "email" to JsonPrimitive(email), "invitationId" to JsonPrimitive(invitationId), "invitedBy" to JsonPrimitive(invitedBy),
        "now" to JsonNull, "actorUserId" to JsonPrimitive(actorUserId), "platform" to JsonPrimitive("android"),
    ))
    val plan = ask("ghostUpgradeWrites", input) as? JsonObject ?: return null
    val user = plan["user"] as? JsonObject ?: return null
    val invitation = plan["invitation"] as? JsonObject ?: return null
    val claim = plan["claim"] as? JsonObject ?: return null
    return GhostUpgradePlan(
        userPath = user.text("path") ?: return null,
        userSet = user["set"] as? JsonObject ?: return null,
        userRemove = (user["remove"] as? JsonArray ?: return null).map { (it as? JsonPrimitive)?.content ?: return null },
        invitationPath = invitation.text("path") ?: return null,
        invitation = invitation["fields"] as? JsonObject ?: return null,
        claimPath = claim.text("path") ?: return null,
        claim = claim["fields"] as? JsonObject ?: return null,
    )
}
