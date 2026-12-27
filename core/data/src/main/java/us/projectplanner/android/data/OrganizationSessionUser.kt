package us.projectplanner.android.data

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.MemberDetailsHere
import us.projectplanner.android.rulebook.MemberDetailsRead
import us.projectplanner.android.rulebook.OrganizationSessionProfile
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.detailsKeptHere
import us.projectplanner.android.rulebook.memberDetailsPath
import us.projectplanner.android.rulebook.memberLineManagerPathAnswer
import us.projectplanner.android.rulebook.memberNamePath
import us.projectplanner.android.rulebook.membershipWithLevel
import us.projectplanner.android.rulebook.organizationOpenDecision
import us.projectplanner.android.rulebook.organizationSessionUser
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.permissionLevelOf
import us.projectplanner.android.rulebook.text

/**
 * What a company that is not the person's home one knows about them, as the session read it: the inputs of the
 * rulebook's `organizationSessionUser` other than the users document. Kept on the [Session] so that every later copy
 * of `users/{uid}` (the live listeners, review M2) is read the same way ([sessionUserDocument]).
 */
data class OrganizationSessionInputs(
    /** `users/{uid}/orgMemberships/{org}` as read, or none; one that says no level has that of the company's list (`membershipWithLevel`). */
    val membership: JsonObject?,
    /** The company's `members[uid]` as stored. */
    val membersRole: String?,
    /** The company's `creatorUserId` as stored. */
    val creatorUserId: String?,
    /** `organizations/{org}/memberLineManagers/{uid}` as read, or none. */
    val lineManagerRecord: JsonObject?,
    /** `organizations/{org}/memberNames/{uid}` as read, or none: the name this company has for them (RULEBOOK §11). */
    val memberName: JsonObject? = null,
    /**
     * `organizations/{org}/memberDetails/{uid}` as read: what this company keeps of them (RULEBOOK §11, 1.195.0). Null: their
     * details are on their account (`detailsKeptHere` says no: it names no company).
     */
    val details: MemberDetailsHere? = null,
)

/**
 * The person as a company that is not their home one sees them (P46, P264, P265; RULEBOOK §14 "Opening a company that
 * is not the home company"; iOS `loadDeviceSessionProfile`). Reads, as iOS does, `users/{uid}/orgMemberships/{org}`
 * and `organizations/{org}/memberLineManagers/{uid}`, `organizations/{org}/memberNames/{uid}`, whose name is what the
 * person signs and sends with here, and `organizations/{org}/memberDetails/{uid}`, their details here (server, then this phone's copy). Whether the company opens is the
 * rulebook's `organizationOpenDecision`; the users document the app reads there is the rulebook's
 * `organizationSessionUser`. Nothing is written (iOS: "Does not write `users/{uid}`").
 */
class OrganizationSessionUser(private val engine: RulebookEngine, private val reader: DocumentReader) {
    sealed interface Result {
        /**
         * [userDocument] is what the rest of the app reads as the person's `users/{uid}` in this company: the
         * `user` of the rulebook's `organizationSessionUser`. [inputs] are kept with the session ([Session.otherCompany]).
         */
        data class Ready(
            val profile: OrganizationSessionProfile,
            val userDocument: JsonObject,
            val inputs: OrganizationSessionInputs,
        ) : Result

        /**
         * `organizationOpenDecision` refused: [message] is the rulebook's (`ORGANIZATION_OPEN_REFUSED_MESSAGE` when the
         * membership could be read neither from the server nor from this phone, `ORGANIZATION_NOT_MEMBER_MESSAGE` when
         * the server answered that there is none). Never the home company's rights instead.
         */
        data class Refused(val message: String) : Result

        data object RulesUnavailable : Result
    }

    /**
     * [user] is `users/{uid}` as read; [organization] the company's document as read (its `members[uid]` and
     * `creatorUserId` are passed to the rulebook as stored). [membershipFromServer] is the server's answer about their
     * membership when the caller has just had it; without one it is read here.
     */
    suspend fun load(
        uid: String,
        organizationId: String,
        user: JsonObject,
        organization: Map<String, Any?>,
        membershipFromServer: DocumentRead? = null,
    ): Result {
        // How the membership read went, in the rulebook's words: "loaded" when the server answered, and also for "no
        // document" (DocumentRead.Missing does not say whether the server or this phone's cache answered; with no
        // membership the rulebook refuses either way), "cached" for this phone's copy of a membership (used at any age, RULEBOOK §14), "failed" when neither answered. Android
        // waits for the read before it decides, so it never asks with "pending".
        val read = membershipFromServer ?: reader.serverThenCacheEvenRefused("users/$uid/orgMemberships/$organizationId")
        val membership = (read as? DocumentRead.Found)?.let { FirestoreJson.document(it.data) }
        val membershipRead = when (read) {
            is DocumentRead.Found -> if (read.fromCache) "cached" else "loaded"
            DocumentRead.Missing -> "loaded"
            is DocumentRead.Failed -> "failed"
        }
        val membersRole = (organization["members"] as? Map<*, *>)?.get(uid) as? String
        val creatorUserId = organization["creatorUserId"] as? String
        val decision = engine.organizationOpenDecision(
            organizationId = organizationId,
            userId = uid,
            user = user,
            membershipRead = membershipRead,
            membership = membership,
            membersRole = membersRole,
            creatorUserId = creatorUserId,
        ) ?: return Result.RulesUnavailable
        if (decision.decision != "open") {
            // "refuse" carries the rulebook's words; "wait" is never asked for here (no "pending" read).
            return decision.message?.let { Result.Refused(it) } ?: Result.RulesUnavailable
        }
        val levelled = membership?.let { engine.membershipWithLevel(organizationId, uid, it, membersRole) ?: return Result.RulesUnavailable }
        val recordPath = engine.memberLineManagerPathAnswer(organizationId, uid) ?: return Result.RulesUnavailable
        val namePath = engine.memberNamePath(organizationId, uid) ?: return Result.RulesUnavailable
        val detailsPath = if (engine.detailsKeptHere(organizationId, homeOrganizationOf(user)) ?: return Result.RulesUnavailable) {
            engine.memberDetailsPath(organizationId, uid) ?: return Result.RulesUnavailable
        } else {
            null
        }
        // All at once: on a weak signal each can take the server's whole limit.
        val inputs = coroutineScope {
            // iOS `readMemberLineManagerRecord`: a failed read is no record (the rulebook then gives none here).
            val record = async { recordPath.value?.let { stored(it) } }
            // No entry, or a failed read: the name on their account, as everywhere the company's names are laid over the roster.
            val name = async { stored(namePath) }
            val details = async { detailsPath?.let { at -> at.value?.let { details(it) } ?: MemberDetailsHere.Failed } }
            OrganizationSessionInputs(levelled, membersRole, creatorUserId, record.await(), name.await(), details.await())
        }
        val answer = engine.organizationSessionUser(
            organizationId = organizationId,
            userId = uid,
            user = user,
            membership = inputs.membership,
            membersRole = inputs.membersRole,
            creatorUserId = inputs.creatorUserId,
            lineManagerRecord = inputs.lineManagerRecord,
            memberName = inputs.memberName,
        ) ?: return Result.RulesUnavailable
        // The rest of the app reads the level from this document (`permissionLevelOf`). The rulebook guarantees it is
        // the profile's; if a later rulebook ever disagreed, nothing opens rather than give two screens two different
        // levels (review H1). The super admin is read from the document only (`taskViewerRole`): the profile's
        // `isSuperAdmin` also counts a membership's flag, which the document does not (1.130.1).
        val level = engine.permissionLevelOf(answer.user) ?: return Result.RulesUnavailable
        if (level != answer.profile.level) return Result.RulesUnavailable
        // What this company keeps of them, never what their account says (`organizationDetailsPerson`, 1.195.0).
        val here = inputs.details?.let { engine.withDetailsHere(organizationId, answer.user, it) ?: return Result.RulesUnavailable } ?: answer.user
        return Result.Ready(answer.profile, here, inputs)
    }

    /** The record at [path]: "none" is an answer, a read that failed is not. */
    private suspend fun details(path: String): MemberDetailsHere = when (val read = reader.serverThenCacheEvenRefused(path)) {
        is DocumentRead.Found -> MemberDetailsHere(FirestoreJson.document(read.data), MemberDetailsRead.Loaded)
        DocumentRead.Missing -> MemberDetailsHere(null, MemberDetailsRead.Loaded)
        is DocumentRead.Failed -> MemberDetailsHere.Failed
    }

    /** The document at [path]; null when there is none or the read failed. */
    private suspend fun stored(path: String): JsonObject? =
        (reader.serverThenCacheEvenRefused(path) as? DocumentRead.Found)?.let { FirestoreJson.document(it.data) }
}

/**
 * [stored], a copy of `users/{uid}` read after the session opened (a live listener's snapshot), as the session's
 * company sees it: as stored in the home company; in another company the rulebook's `organizationSessionUser` over it
 * with the inputs the session read ([Session.otherCompany]), so a snapshot never puts the home company's document
 * back in its place (review M2). [details]: this company's record of them; of the account's own there nothing is left
 * (1.195.0). Null when the engine had no answer.
 */
suspend fun RulebookEngine.sessionUserDocument(
    session: Session,
    stored: JsonObject,
    details: MemberDetailsHere? = session.otherCompany?.details,
): JsonObject? {
    val inputs = session.otherCompany ?: return stored
    val user = organizationSessionUser(
        organizationId = session.organizationId,
        userId = session.uid,
        user = stored,
        membership = inputs.membership,
        membersRole = inputs.membersRole,
        creatorUserId = inputs.creatorUserId,
        lineManagerRecord = inputs.lineManagerRecord,
        memberName = inputs.memberName,
    )?.user ?: return null
    return if (details == null) user else withDetailsHere(session.organizationId, user, details)
}

/** The signed-in person's own name and photo, as `parseUserDocument` reads them. Display only. */
data class SignedInPerson(val firstName: String?, val surname: String?, val displayName: String?, val photoUrl: String?) {
    companion object {
        fun of(user: JsonObject) = SignedInPerson(user.text("firstName"), user.text("surname"), user.text("displayName"), user.text("profilePhotoURL"))
    }
}

/**
 * [SignedInPerson] from the live `users/{uid}` (iOS `userStore.currentUser`), so a photo or a name changed while the app
 * is open shows on Home and in Settings at once: [Session.user] takes it over too, but the page isn't redrawn: a change
 * that gives no other access leaves it as it is ([SessionAccessWatch]). The session's copy first; after that the last one
 * shown, also when it is collected again, while the document is not there or the rulebook has no answer; Try again on any
 * page asks the rulebook once more.
 */
fun signedInPerson(engine: RulebookEngine, listener: PlannedListener, session: Session): Flow<SignedInPerson> {
    val last = MutableStateFlow(SignedInPerson.of(session.user))
    // In a company that is not their own the photo is this company's (1.195.0); in their own nothing more is read.
    return combine(listener.listenDocument("users/${session.uid}"), ownDetails(engine, listener, session)) { rows, here -> rows.documents.firstOrNull()?.data?.let { it to here } }
        .filterNotNull()
        // Until the record is read the last one shown stays, not a person without a photo.
        .filter { (_, here) -> here?.read != MemberDetailsRead.Loading }
        .distinctUntilChanged()
        .mapLatestAgain(listener.retryAsks, { it == null }) { (stored, here) ->
            engine.sessionUserDocument(session, stored, here)
                ?.let { engine.parseUserDocument(session.uid, it, session.annualLeaveDefaults, session.timeZone) }
                ?.let { SignedInPerson.of(it) }
        }
        .filterNotNull()
        .onEach { last.value = it }
        .onStart { emit(last.value) }
        .distinctUntilChanged()
}
