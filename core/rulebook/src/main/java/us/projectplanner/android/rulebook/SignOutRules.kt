package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * The sign-out question's words (RULEBOOK §36 "Write timings and words", web P38). iOS twin: `SignOutConfirmation.swift`
 * (`PendingSyncCount.message`, `draftsLine`, the alert's title and buttons and "Finishing sync…"), which says the same
 * in Swift. Kotlin passes the counts and shows the words. A null return means no answer: nothing is guessed.
 */

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * `signOutConfirmationText` as answered: the alert's [title], its [message] (the drafts line after a blank line when
 * there are drafts), [pending] (changes waiting) and the [buttons] in order — "Cancel", "Sign Out" with nothing
 * waiting; "Sync now", "Sign out anyway", "Cancel" with changes waiting.
 */
data class SignOutConfirmationText(
    val title: String,
    val message: String,
    val pending: Boolean,
    val buttons: List<String>,
)

/** `signOutConfirmationText({ pendingCount, siteAuditDraftCount })`. iOS: `SignOutConfirmationModifier` (Swift words). */
suspend fun RulebookEngine.signOutConfirmationText(pendingCount: Int, siteAuditDraftCount: Int): SignOutConfirmationText? {
    val o = call("signOutConfirmationText", JsonArray(listOf(JsonObject(mapOf(
        "pendingCount" to JsonPrimitive(pendingCount),
        "siteAuditDraftCount" to JsonPrimitive(siteAuditDraftCount),
    ))))).valueOrNull() as? JsonObject ?: return null
    val buttons = (o["buttons"] as? JsonArray)?.map { it.asText() ?: return null } ?: return null
    return SignOutConfirmationText(
        title = o["title"].asText() ?: return null,
        message = o["message"].asText() ?: return null,
        pending = (o["pending"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null,
        buttons = buttons,
    )
}

/** `SIGN_OUT_FINISHING_SYNC_TEXT` ("Finishing sync…"). iOS: `SignOutConfirmation.swift`'s overlay text. */
suspend fun RulebookEngine.signOutFinishingSyncText(): String? = textConstant("SIGN_OUT_FINISHING_SYNC_TEXT")
