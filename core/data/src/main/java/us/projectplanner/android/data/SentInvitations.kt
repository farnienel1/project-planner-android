package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SentInvitation
import us.projectplanner.android.rulebook.invitationListConstraints
import us.projectplanner.android.rulebook.invitationReadErrorIsSkippable
import us.projectplanner.android.rulebook.text

/** The invitation the signed-in person sent to an email in this organisation, so [EditUserData] is tested with a fake. */
fun interface SentInvitationReads {
    /** Null when they sent none, or it could not be read: the line manager then stays locked. */
    suspend fun sentTo(session: Session, email: String): SentInvitation?
}

/**
 * [SentInvitationReads] from the server (web `lib/orgSetup/openInvitation.ts`, iOS `FirebaseBackend.loadSentInvitation`),
 * for a manager with Operatives who may still set the line manager of an operative they invited (RULEBOOK 1.33.0 §11).
 * The queries are the rulebook's `invitationListConstraints` with the values `invitedBy` may be stored under (users id,
 * sign-in email, profile email): every row they return was sent by this person, so [SentInvitation.invitedBy] is their
 * users id, as on both. The security rules accept no other `invitations` list from them. A query the rules refuse is
 * skipped (`invitationReadErrorIsSkippable`); any other failed read gives no invitation. With several (sent again), one
 * not used yet is the one passed on, as on both. Reading only: `editUserAccess` decides.
 */
class SentInvitations(private val engine: RulebookEngine, private val reads: UserDeleteReads) : SentInvitationReads {
    override suspend fun sentTo(session: Session, email: String): SentInvitation? {
        val address = email.trim()
        if (address.isEmpty()) return null
        val senders = listOfNotNull(session.uid, session.email, session.user.text("email")).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val queries = engine.invitationListConstraints(session.organizationId, address, senders, actorManagesOperatives = true) ?: return null
        val sent = mutableListOf<SentInvitation>()
        for (equals in queries) {
            if (equals.isEmpty()) continue
            when (val read = reads.query(INVITATIONS, equals = equals)) {
                is ServerRead.Found -> read.value.mapTo(sent) { SentInvitation(accepted = it.data.flag(IS_USED) == true, invitedBy = session.uid) }
                is ServerRead.Failed -> if (engine.invitationReadErrorIsSkippable(read.code) != true) return null
            }
        }
        return sent.firstOrNull { !it.accepted } ?: sent.firstOrNull()
    }

    private companion object {
        const val INVITATIONS = "invitations"
        const val IS_USED = "isUsed"
    }
}

/**
 * The invitation the signed-in person sent [id], asked for only while that person has not joined (`passwordSet` as
 * `parseUserDocument` reads it; iOS `loadSentInvitationForLineManagerLock`, web `invitationLookupEmail`), once for each
 * email. Null until it is read and once they have joined, so the page never waits for it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun sentInvitation(reads: SentInvitationReads, session: Session, users: Flow<Live>, id: String): Flow<SentInvitation?> =
    users
        .map { live ->
            (live as? Live.Rows)?.items?.firstOrNull { it.text("id") == id }
                ?.takeIf { it.flag("passwordSet") == false }
                ?.text("email")?.trim()?.ifEmpty { null }
        }
        .distinctUntilChanged()
        .flatMapLatest { email ->
            if (email == null) flowOf<SentInvitation?>(null)
            else flow<SentInvitation?> {
                emit(null)
                emit(reads.sentTo(session, email))
            }
        }
        .onStart { emit(null) }
        .distinctUntilChanged()

private fun JsonObject.flag(name: String): Boolean? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
