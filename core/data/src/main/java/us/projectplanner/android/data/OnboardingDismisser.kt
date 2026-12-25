package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.LateServerAnswer
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.onboardingDismissWriteFields
import us.projectplanner.android.rulebook.textConstant

/**
 * When Hide was sent from this phone, by company (epoch ms), until the app closes or the server refuses it. iOS keeps the
 * same time on its one copy of the organisation (`currentOrganization`), whatever page is open.
 */
class OnboardingHides {
    private val sentAtMs = MutableStateFlow<Map<String, Long>>(emptyMap())

    fun at(organizationId: String): Flow<Long?> = sentAtMs.map { it[organizationId] }.distinctUntilChanged()

    fun hide(organizationId: String, atMs: Long) = sentAtMs.update { it + (organizationId to atMs) }

    fun undo(organizationId: String) = sentAtMs.update { it - organizationId }
}

/**
 * An admin hides Home's Getting started card for the company (RULEBOOK §33 "Hide", parity A13). The twin of iOS
 * `FirebaseBackend.dismissOnboardingChecklist`: one partial update of `organizations/{orgId}` with
 * `onboardingDismissWriteFields(uid)` (`onboardingDismissedBy`), `ONBOARDING_DISMISSED_AT_FIELD` as the server time, and
 * `writeMetadataFields(uid, 'android')` with the server `updatedAt` ([FirestoreWriter] adds them). The security rules
 * already let an admin of the organisation write it (RULEBOOK §33: no rules change).
 *
 * The rulebook says the write is never waited on and is queued while offline: the card hides at once on the phone
 * ([HomeCardsData.hideLocally]) and [dismiss] only reports the server's answer, so a refusal can bring the card back (iOS
 * `onFailure`). Firestore keeps the write and sends it when it can; it is never cancelled.
 */
class OnboardingDismisser(private val engine: RulebookEngine, private val writer: FirestoreWriter) {
    /** The app's one record of what was hidden on this phone: a Home page built again before the server answers keeps the card hidden. */
    val hidden = OnboardingHides()

    enum class Outcome {
        /** The server has the write. */
        Saved,

        /** The server refused it, or it could not be sent: the card comes back with "Could not hide the card. Try again." */
        Failed,

        /** No rulebook answer: nothing was written ("Couldn't load the rules — try again"). */
        RulesUnavailable,

        /** No signed-in user or organisation: nothing was written (iOS returns false and does nothing). */
        NotSent,
    }

    /**
     * The fields of the write, before anything is sent: the rulebook's `{ onboardingDismissedBy }` and the name of the
     * server-time field. Null without a rulebook answer.
     */
    private data class Fields(val write: RulebookWrite, val dismissedAtField: String)

    private suspend fun fields(uid: String): Fields? {
        val set = engine.onboardingDismissWriteFields(uid) ?: return null
        val at = engine.textConstant(DISMISSED_AT_CONSTANT)?.takeIf { it.isNotBlank() } ?: return null
        return Fields(RulebookWrite(set), at)
    }

    /**
     * Sends the write and waits for the server's answer (offline, until the phone is back online). [onSending] is called
     * once the write has been handed to Firestore, so the caller hides the card then.
     */
    suspend fun dismiss(organizationId: String, uid: String, onSending: () -> Unit = {}): Outcome {
        if (organizationId.isBlank() || '/' in organizationId || uid.isBlank()) return Outcome.NotSent
        val fields = fields(uid) ?: return Outcome.RulesUnavailable
        val late = LateServerAnswer()
        val result = writer.update(
            path = "organizations/$organizationId",
            write = fields.write,
            uid = uid,
            trigger = SyncWriteTrigger.USER_ACTION,
            withMetadata = true,
            serverTimeFields = listOf(fields.dismissedAtField),
            // As iOS: the server's own answer decides the haptic and whether the card comes back.
            wait = null,
            onSettledAfterTimeout = late.onSettled,
            onSending = onSending,
        )
        val settled = if (result == WriteResult.PendingSync) {
            late.await()?.let { writer.outcomeOf(it) } ?: WriteResult.Saved
        } else {
            result
        }
        return when (settled) {
            WriteResult.Saved, WriteResult.NothingToWrite -> Outcome.Saved
            // Before the send, RulesUnavailable means nothing was written. After it ([onSending] called) it can only come
            // from reading the server's error ([FirestoreWriter.outcomeOf] has no `editOfMissingDocumentIsRefused` answer):
            // the caller brings the card back with "Couldn't load the rules — try again", yet Firestore may still hold
            // the write and land it later. If it lands, the organisation document's `onboardingDismissedAt` hides the
            // card again on the next snapshot ([HomeCardsData]). Left as is: no rulebook answer is never read as Saved.
            WriteResult.RulesUnavailable -> Outcome.RulesUnavailable
            WriteResult.PendingSync, WriteResult.NotAllowed, is WriteResult.Refused, is WriteResult.Failed -> Outcome.Failed
        }
    }

    companion object {
        /** The rulebook constant that names the server-time field (`onboardingDismissedAt`). */
        const val DISMISSED_AT_CONSTANT = "ONBOARDING_DISMISSED_AT_FIELD"
    }
}
