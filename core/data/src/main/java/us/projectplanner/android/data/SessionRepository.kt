package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.accessProbeFromReadError
import us.projectplanner.android.rulebook.chooseSessionOrganization
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.isHomeOrganization
import us.projectplanner.android.rulebook.isVerifiedPlatformOwner
import us.projectplanner.android.rulebook.legalPackNeedsAcceptance
import us.projectplanner.android.rulebook.orgAccessProbeFromReads
import us.projectplanner.android.rulebook.organizationDeletedMessage
import us.projectplanner.android.rulebook.organizationDeletionState
import us.projectplanner.android.rulebook.organizationIdFromValue
import us.projectplanner.android.rulebook.organizationIdsMatch
import us.projectplanner.android.rulebook.organizationTimeZone
import us.projectplanner.android.rulebook.parseCompanyDetails
import us.projectplanner.android.rulebook.parseOrganizationName
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.permissionLevelOf
import us.projectplanner.android.rulebook.rememberedOrganizationSurvivesSignOut
import us.projectplanner.android.rulebook.shouldClearRememberedOrganization
import us.projectplanner.android.rulebook.subscriptionAccess
import us.projectplanner.android.rulebook.subscriptionLapsedMessage
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.TrialMembership
import us.projectplanner.android.rulebook.hasAccess
import us.projectplanner.android.rulebook.organizationIsTrial
import us.projectplanner.android.rulebook.organizationOpenDecision
import us.projectplanner.android.rulebook.trialLoginBlockMessage
import java.util.concurrent.TimeoutException

/** The signed-in session, once every gate is open. */
data class Session(
    val uid: String,
    val email: String?,
    val organizationId: String,
    /** Follows the server while the session is open ([SessionAccessWatch]), so read it when it is used and don't keep a copy. */
    @Volatile var organizationName: String,
    /** The organisation's IANA zone (`organizationTimeZone`). Every date uses it, never the phone's zone. */
    val timeZone: String,
    /** `permissionLevelOf`: "admin", "manager" or "operative". */
    val permissionLevel: String,
    /**
     * The person as `parseUserDocument` reads them. How they are named, pictured and reached follows the server while the
     * session is open ([takeOwnDetails], known issue #1164), so read it when it is used and don't keep a copy.
     */
    @Volatile var user: JsonObject,
    /**
     * The raw `users/{uid}` document, for rules that read the stored flags (`taskViewerRole`, `effectivePermissions`).
     * In a company that is not the person's home one, the rulebook's `organizationSessionUser` of it (P46, P264:
     * without the home company's pay, employment and leave-allowance fields, with this company's level, toggles and
     * line manager), as iOS's `deviceSessionProfile`. Follows the server as [user] does.
     */
    @Volatile var userDocument: JsonObject,
    /**
     * The organisation document's top-level `annualLeaveDefaults` map as the session read it (known issue #119), for
     * the users reader (`parseUserDocument`) until the live organisation document answers. Null when the document had
     * none: the rulebook's default year then applies, as iOS before its organisation loads.
     */
    val annualLeaveDefaults: JsonObject? = null,
    /**
     * In a company that is not the person's home one, what the session read about them there, so a live copy of
     * `users/{uid}` is read the same way ([sessionUserDocument], review M2). Null in the home company. The name this
     * company has for them follows the server as [user] does.
     */
    @Volatile var otherCompany: OrganizationSessionInputs? = null,
    /**
     * The organisation document's `creatorUserId` as the session read it, so that [SessionAccessWatch] compares the pages the
     * menu shows (`isOrganizationSuperAdmin`, 1.188.0, point 73). Pages ask the live document instead.
     */
    val organizationCreatorUserId: String? = null,
) {
    /**
     * Takes the [fields] of [now], the same person in the same company as the server has them now, and nothing else. In
     * place: a session that was replaced would make every page again, and what was typed there would be gone. Only for
     * [SessionAccessWatch].
     */
    internal fun takeOwnDetails(now: Session, fields: Set<String>) {
        fun JsonObject.with(newer: JsonObject) = JsonObject(filterKeys { it !in fields } + newer.filterKeys { it in fields })
        user = user.with(now.user)
        userDocument = userDocument.with(now.userDocument)
        otherCompany = otherCompany?.let { held -> held.copy(memberName = now.otherCompany?.memberName, details = now.otherCompany?.details) }
    }
}

/** Where a signed-in person lands, in the order iOS `ProjectPlannerRootView.authenticatedShell` checks. */
sealed interface SessionGate {
    /** The engine had no answer for a rule the gates need: "Couldn't load the rules — try again". */
    data object RulesUnavailable : SessionGate

    /**
     * Neither the server nor this phone has a copy of the account or the organisation. [organizationId] is the company that
     * could not be read, for its Switch organisation; null when it was the account, before any company was chosen.
     */
    data class Unreadable(val organizationId: String? = null) : SessionGate

    /**
     * The rulebook's `organizationOpenDecision` refused a company that is not the person's home one (RULEBOOK §14,
     * P265): [message] is its words (`ORGANIZATION_OPEN_REFUSED_MESSAGE` or `ORGANIZATION_NOT_MEMBER_MESSAGE`), shown
     * with Try again and Sign out. The home company's rights are never used there instead.
     */
    data class OrganizationRefused(val message: String, val organizationId: String) : SessionGate

    /**
     * `isActive` is false on `users/{uid}`. [organizationId] is the organisation chosen for the session (iOS
     * `lastUsedOrganizationId`), left off its Switch organisation list; "" when none.
     */
    data class Deactivated(val organizationId: String) : SessionGate

    /**
     * `trialLoginBlockMessage` (RULEBOOK §36, P13): the company is locked, or it is the person's second trial.
     * [message] is its words. iOS `rejectTrialBlockedOrganizationIfNeeded`: the person is signed out and the sign-in
     * page shows it. Somebody who belongs to another company too ([OrganizationMemberships.belongsElsewhere]) stays signed in
     * and can switch to it.
     */
    data class TrialBlocked(val message: String, val organizationId: String) : SessionGate

    /** `organizationDeletionState(...).locked`, and not the platform owner. */
    data class OrganizationDeleted(val organizationName: String, val message: String, val organizationId: String = "") : SessionGate

    /** `subscriptionAccess(...)` is not "open". iOS shows admins the same block (no billing screen). */
    data class SubscriptionLapsed(val message: String, val organizationId: String = "") : SessionGate

    /** No organisation chose itself. */
    data object NoOrganization : SessionGate

    /**
     * The chosen organisation's document doesn't exist. iOS keeps that company for the session and shows
     * "Organization not found. Please contact support."; it never falls back to another company by itself. [organizationId]
     * is that company, left off its Switch organisation list.
     */
    data class OrganizationNotFound(val organizationId: String) : SessionGate

    /**
     * `legalPackNeedsAcceptance` (iOS `PolicyAcceptanceView`): the customer terms must be accepted before anything of
     * the organisation is shown. [isSuperAdmin] adds the "authorised to accept for the organisation" tick.
     */
    data class LegalTerms(val session: Session, val isSuperAdmin: Boolean) : SessionGate

    data class Open(val session: Session) : SessionGate
}

/**
 * Builds the session for a signed-in person, step for step as iOS does it:
 *  1. forget the remembered organisation if it belonged to someone else (`shouldClearRememberedOrganization`);
 *  2. read `users/{uid}` (server, then cache) and its organisation id (`organizationIdFromValue`);
 *  3. probe the remembered and document organisations (`orgAccessProbeFromReads`), then `chooseSessionOrganization`,
 *     and remember its `persistOrganizationId`;
 *  3b. somebody the server says is not in that company ([ProbeReads.saysNotIn]) is told so (`organizationOpenDecision`), and
 *     the phone forgets it, so the next Try again or sign-in opens their own;
 *  4. read the organisation; its name, country and zone (`parseOrganizationName`, `parseCompanyDetails`,
 *     `organizationTimeZone`);
 *  4b. a company that is locked, or the person's second trial (`trialLoginBlockMessage`), closes: [SessionGate.TrialBlocked];
 *  5. in a company that is not the person's home one (`isHomeOrganization` false), whether it opens
 *     (`organizationOpenDecision`) and the person as that company sees them (`organizationSessionUser`; P46, P264,
 *     P265, [OrganizationSessionUser]);
 *  6. the gates: deactivated, deleted (`organizationDeletionState`), lapsed (`subscriptionAccess`), no organisation,
 *     then the customer terms (`legalPackNeedsAcceptance`).
 *
 * Every decision is a rulebook answer. A missing answer is [SessionGate.RulesUnavailable], never a guess.
 *
 * On a slow signal each read is a wait, so nothing is read twice and what doesn't need another's answer is read beside it:
 * the remembered company's two reads (step 3) start with the account's (step 2), and a server answer the probe already has
 * is not asked for again in steps 4 and 5. Which reads count, and in what order they are judged, is as if they had been
 * made one after the other ([ReadAhead]).
 */
class SessionRepository(
    private val engine: RulebookEngine,
    private val reader: DocumentReader,
    private val store: SessionStore,
    /** The legal pack version this app carries (`customer-legal-pack.json`, taken from web). */
    private val legalPackVersion: String,
    /** Every company the person belongs to (iOS `fetchOrganizationsForCurrentUser`), read only for a trial company. */
    private val companies: suspend (uid: String, organizationId: String) -> MembershipList =
        { _, _ -> MembershipList.RulesUnavailable },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class NoAnswer : Exception()

    private fun <T> T?.orNoAnswer(): T = this ?: throw NoAnswer()

    /**
     * The session for [user]. [explicitOrganizationId] is a switch the person asked for (iOS
     * `organizationSwitchTargetId`): the rulebook's `chooseSessionOrganization` puts it first, and remembers it.
     */
    suspend fun open(user: SignedInUser, explicitOrganizationId: String? = null): SessionGate = try {
        build(user, explicitOrganizationId)
    } catch (_: NoAnswer) {
        SessionGate.RulesUnavailable
    }

    /**
     * The session as it would open now from [documents], for the company already open ([organizationId]; null when none
     * is). [SessionAccessWatch] asks while the app is open. The steps and the rulebook answers are [open]'s, with the
     * open company in the remembered one's place, so `chooseSessionOrganization` leaves it only when the person is
     * definitely not a member any more, never because `users/{uid}.organizationId` moved (a switch on another device;
     * as web and iOS). Nothing this phone remembers is read or changed.
     */
    suspend fun reopen(user: SignedInUser, organizationId: String?, documents: DocumentReader): SessionGate = try {
        build(user, null, documents, OpenCompany(organizationId))
    } catch (_: NoAnswer) {
        SessionGate.RulesUnavailable
    }

    /** The company a session is already open in, or none. */
    private class OpenCompany(val id: String?)

    /** Whether a switch to [organizationId] may start (iOS `switchActiveOrganization`'s checks before it changes anything). */
    sealed interface SwitchCheck {
        /** Start it: reopen the session with [organizationId] as the explicit choice. */
        data class Allowed(val organizationId: String) : SwitchCheck

        /** iOS `OrganizationSwitchError.organizationNotFound`: "That organisation could not be found." */
        data object NotFound : SwitchCheck

        /** iOS `OrganizationSwitchError.notAMember`: the rulebook would not open it for this person. */
        data object NotAMember : SwitchCheck

        /**
         * iOS `OrganizationSwitchError.trialBlocked` / `.subscriptionLapsed`: the company is locked, a second trial, or
         * its subscription is not open. [message] is the rulebook's words.
         */
        data class Refused(val message: String) : SwitchCheck

        /** The account or the organisation couldn't be read from the server. */
        data object Unreadable : SwitchCheck

        data object RulesUnavailable : SwitchCheck
    }

    /**
     * Before a switch, as iOS `switchActiveOrganization`: the organisation must exist, the rulebook's
     * `chooseSessionOrganization` must choose it with this person's probe (`orgAccessProbeFromReads`). Any of their
     * companies opens, the home one or another (P46). Reads only; nothing is remembered until the session opens.
     */
    suspend fun switchCheck(uid: String, organizationId: String): SwitchCheck = try {
        checkSwitch(uid, organizationId)
    } catch (_: NoAnswer) {
        SwitchCheck.RulesUnavailable
    }

    private suspend fun checkSwitch(uid: String, target: String): SwitchCheck {
        val id = engine.organizationIdFromValue(JsonPrimitive(target)).orNoAnswer()
        if (id.isEmpty()) return SwitchCheck.NotFound
        val userData = when (val read = reader.serverThenCacheEvenRefused("users/$uid")) {
            is DocumentRead.Found -> FirestoreJson.document(read.data)
            DocumentRead.Missing -> JsonObject(emptyMap())
            is DocumentRead.Failed -> return SwitchCheck.Unreadable
        }
        val organizationRead = reader.serverOnly("organizations/$id")
        val organizationData = when (organizationRead) {
            DocumentRead.Missing -> return SwitchCheck.NotFound
            is DocumentRead.Failed -> return SwitchCheck.Unreadable
            is DocumentRead.Found -> organizationRead.data
        }
        val documentOrganizationId = engine.organizationIdFromValue(userData["organizationId"] ?: JsonNull).orNoAnswer()
        val choice = engine.chooseSessionOrganization(
            explicitOrganizationId = id,
            rememberedOrganizationId = store.rememberedOrganizationId(),
            documentOrganizationId = documentOrganizationId,
            probes = mapOf(id to probe(uid, ProbeReads(organizationRead, reader.serverOnly(membershipPath(uid, id))))),
        ).orNoAnswer()
        if (!engine.organizationIdsMatch(choice.organizationId, id).orNoAnswer()) return SwitchCheck.NotAMember
        // iOS's last two checks before it changes anything, in its order.
        trialBlockMessage(uid, id, FirestoreJson.document(organizationData), fromCache = false)?.let { return SwitchCheck.Refused(it) }
        if (!engine.hasAccess(FirestoreJson.organizationMap(organizationData["billing"]), clock()).orNoAnswer()) {
            return SwitchCheck.Refused(engine.subscriptionLapsedMessage().orNoAnswer())
        }
        return SwitchCheck.Allowed(id)
    }

    /**
     * Why this company does not open, or null (iOS `rejectTrialBlockedOrganizationIfNeeded`): a lock is known from the
     * company alone; only a trial needs the person's other companies, so only then are they read. With no connection
     * ([fromCache]) they cannot be, and the rulebook then lets only a lock refuse.
     */
    private suspend fun trialBlockMessage(uid: String, organizationId: String, organization: JsonObject, fromCache: Boolean): String? {
        engine.trialLoginBlockMessage(organizationId, organization, emptyList(), complete = false).orNoAnswer().value?.let { return it }
        if (fromCache || !engine.organizationIsTrial(organization).orNoAnswer()) return null
        val list = companies(uid, organizationId) as? MembershipList.Ready ?: throw NoAnswer()
        val rows = list.rows.map { TrialMembership(it.id, it.isTrial, it.createdAt) }
        return engine.trialLoginBlockMessage(organizationId, organization, rows, complete = list.complete).orNoAnswer().value
    }

    private suspend fun build(
        user: SignedInUser,
        explicitOrganizationId: String?,
        reader: DocumentReader = this.reader,
        openCompany: OpenCompany? = null,
    ): SessionGate {
        // 1. iOS `prepareRememberedOrganizationOwner`. Before any read: a company somebody else left here is not theirs to read.
        if (openCompany == null) {
            val previousOwner = store.ownerUserId()
            if (engine.shouldClearRememberedOrganization(previousOwner, user.uid).orNoAnswer()) store.forgetOrganization()
            if (previousOwner != user.uid) store.setOwner(user.uid)
        }
        return coroutineScope {
            // Only as the app opens. [reopen]'s documents are held already, and what is read there is itself an answer: a company's
            // document refused beside an account that could not be read would say "taken off it" ([CompanyAccessReader]).
            val ahead = if (openCompany == null) async { readAhead(this@coroutineScope, user.uid, reader) } else null
            try {
                gate(user, explicitOrganizationId, reader, openCompany, ahead)
            } finally {
                // Whatever the answer didn't need is let go, so it never waits for it.
                coroutineContext.cancelChildren()
            }
        }
    }

    /**
     * The two reads of the remembered company's probe, started while the account is still being read. Only a head start: the
     * probe takes an answer from here if it asks about this very company, and reads for itself when there is none.
     */
    private class ReadAhead(val organizationId: String, val organization: Deferred<DocumentRead?>, val membership: Deferred<DocumentRead?>)

    /** Null: no company is remembered, or there is no answer to which. Nothing is read then, and step 3 asks again. */
    private suspend fun readAhead(scope: CoroutineScope, uid: String, reader: DocumentReader): ReadAhead? = quietly {
        val remembered = store.rememberedOrganizationId() ?: return@quietly null
        val id = engine.organizationIdFromValue(JsonPrimitive(remembered))
        if (id.isNullOrEmpty()) return@quietly null
        ReadAhead(
            id,
            scope.async { quietly { reader.serverOnly(organizationPath(id)) } },
            scope.async { quietly { reader.serverOnly(membershipPath(uid, id)) } },
        )
    }

    /** [block], or null when it threw: what is asked ahead may not stop an opening that perhaps never needs it. */
    private suspend fun <T> quietly(block: suspend () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** What a company's probe is made from, as the server gave it: its document and the person's membership of it. */
    private class ProbeReads(val organization: DocumentRead, val membership: DocumentRead) {
        /**
         * The server refused the person the company's document and answered that they have no membership there. A read that failed
         * never says that, and this phone's own copies are not asked.
         */
        val saysNotIn get() = organization is DocumentRead.Failed && organization.refused && membership == DocumentRead.Missing
    }

    /** iOS `probeSessionOrganizationAccess`: 2.5-second server reads, side by side. */
    private suspend fun probeReads(uid: String, organizationId: String, reader: DocumentReader, ahead: ReadAhead?): ProbeReads = coroutineScope {
        val same = ahead?.takeIf { it.organizationId == organizationId }
        val organization = async { probeRead(organizationPath(organizationId), reader, same?.organization) }
        val membership = async { probeRead(membershipPath(uid, organizationId), reader, same?.membership) }
        ProbeReads(organization.await(), membership.await())
    }

    /**
     * One read of a probe. What was started [ahead] and failed is read again, both within the 2.5 seconds the probe has from now
     * on, so a head start never makes it longer. Time that ran out is a failed read, as in the reader: never "no such document".
     */
    private suspend fun probeRead(path: String, reader: DocumentReader, ahead: Deferred<DocumentRead?>?): DocumentRead {
        if (ahead == null) return reader.serverOnly(path)
        return withTimeoutOrNull(DocumentReader.PROBE_LIMIT) { ahead.await().fromServer() ?: reader.serverOnly(path) }
            ?: DocumentRead.Failed(TimeoutException("$path took longer than ${DocumentReader.PROBE_LIMIT}"))
    }

    /** The server's own answer ("no such document" is one), or null: a failed read, or this phone's copy. */
    private fun DocumentRead?.fromServer(): DocumentRead? = when (this) {
        is DocumentRead.Found -> takeUnless { it.fromCache }
        DocumentRead.Missing -> this
        is DocumentRead.Failed, null -> null
    }

    private fun organizationPath(organizationId: String) = "organizations/$organizationId"

    private fun membershipPath(uid: String, organizationId: String) = "users/$uid/orgMemberships/$organizationId"

    /** Steps 2 to 6. */
    private suspend fun gate(
        user: SignedInUser,
        explicitOrganizationId: String?,
        reader: DocumentReader,
        openCompany: OpenCompany?,
        ahead: Deferred<ReadAhead?>?,
    ): SessionGate {
        val uid = user.uid

        // 2. The account.
        val userData = when (val read = reader.serverThenCacheEvenRefused("users/$uid")) {
            is DocumentRead.Found -> FirestoreJson.document(read.data)
            DocumentRead.Missing -> JsonObject(emptyMap())
            is DocumentRead.Failed -> return SessionGate.Unreadable()
        }
        val documentOrganizationId = engine.organizationIdFromValue(userData["organizationId"] ?: JsonNull).orNoAnswer()

        // 3. iOS `applySessionOrganizationChoice`: an explicit switch, then the remembered, then the document company.
        val remembered = if (openCompany == null) store.rememberedOrganizationId() else openCompany.id
        val probes = linkedMapOf<String, String>()
        val probed = mutableMapOf<String, ProbeReads>()
        for (raw in listOf(explicitOrganizationId, remembered, documentOrganizationId)) {
            val id = engine.organizationIdFromValue(JsonPrimitive(raw.orEmpty())).orNoAnswer()
            if (id.isEmpty() || probes.containsKey(id)) continue
            val reads = probeReads(uid, id, reader, ahead?.await())
            probed[id] = reads
            probes[id] = probe(uid, reads)
        }
        val choice = engine.chooseSessionOrganization(
            explicitOrganizationId = explicitOrganizationId,
            rememberedOrganizationId = remembered,
            documentOrganizationId = documentOrganizationId,
            probes = probes,
        ).orNoAnswer()
        if (openCompany == null) choice.persistOrganizationId?.let { store.rememberOrganization(it) }
        val organizationId = choice.organizationId.trim()
        val home = organizationId.isEmpty() || engine.isHomeOrganization(userData, organizationId).orNoAnswer()

        // 3b. The rules refuse its document to somebody who is not in the company, so for `chooseSessionOrganization` its probe
        // is only "unknown" and it stays the chosen one, also after signing out and in. The membership says it for certain.
        if (!home && probed[organizationId]?.saysNotIn == true) {
            val decision = engine.organizationOpenDecision(
                organizationId, uid, userData, membershipRead = "loaded", membership = null, membersRole = null, creatorUserId = null,
            ).orNoAnswer()
            if (decision.decision == "refuse") {
                if (openCompany == null) store.forgetOrganization()
                return SessionGate.OrganizationRefused(decision.message.orNoAnswer(), organizationId)
            }
        }

        // 4. The organisation. The server answered the probe a moment ago: the same document is not read twice. Without its
        // answer, the longer read, then this phone's copy.
        val organizationRead: DocumentRead? =
            if (organizationId.isEmpty()) null
            else probed[organizationId]?.organization.fromServer() ?: reader.serverThenCacheEvenRefused(organizationPath(organizationId))
        val organizationData = (organizationRead as? DocumentRead.Found)?.data
        val organization = organizationData?.let { FirestoreJson.document(it) }
        // Only when somebody signs in or switches, as iOS: a company already open is not closed over another company's trial,
        // nor because the person's list of companies could not be read just now.
        if (organization != null && openCompany == null) {
            trialBlockMessage(uid, organizationId, organization, fromCache = (organizationRead as? DocumentRead.Found)?.fromCache == true)
                ?.let { return SessionGate.TrialBlocked(it, organizationId) }
        }
        // The one `parseCompanyDetails` wrapper's country, as iOS `CanonicalBusinessEngine.parseCompanyDetails(orgDocument:)`
        // (known issue #120). No answer, or no text country in it: no session, as before.
        val country = organization?.let { engine.parseCompanyDetails(it)?.text("countryCode").orNoAnswer() }
        // Without the organisation, the rulebook's default zone (organizationTimeZone of no country).
        val timeZone = engine.organizationTimeZone(country).orNoAnswer()
        // The organisation's leave defaults, as iOS `OrganizationRulebookContext.annualLeaveDefaults` (none without the
        // organisation: the rulebook's default year, as iOS before its organisation loads). Known issue #119.
        val leaveDefaults = organizationAnnualLeaveDefaultsMap(organization)

        // 5. Whether the users document is this organisation's (§14). Every gate below reads the person (`isActive`,
        // the level), so in another company they are read as that company sees them (iOS `loadDeviceSessionProfile`):
        // whether it opens is the rulebook's `organizationOpenDecision`, and the users document is its
        // `organizationSessionUser`; both need the company's document (its `members` entry and creator). An account
        // whose users document has no organisation id has no home company: every company is opened this way (known
        // issue #40).
        var profileLevel: String? = null
        var otherCompanyInputs: OrganizationSessionInputs? = null
        val sessionUserData: JsonObject = if (home) {
            userData
        } else {
            when (organizationRead) {
                DocumentRead.Missing -> return SessionGate.OrganizationNotFound(organizationId)
                is DocumentRead.Failed, null -> return SessionGate.Unreadable(organizationId)
                is DocumentRead.Found -> Unit
            }
            if (organizationData == null) return SessionGate.Unreadable(organizationId)
            val membershipRead = probed[organizationId]?.membership.fromServer()
            when (val other = OrganizationSessionUser(engine, reader).load(uid, organizationId, userData, organizationData, membershipRead)) {
                is OrganizationSessionUser.Result.Ready -> {
                    profileLevel = other.profile.level
                    otherCompanyInputs = other.inputs
                    other.userDocument
                }
                is OrganizationSessionUser.Result.Refused -> return SessionGate.OrganizationRefused(other.message, organizationId)
                OrganizationSessionUser.Result.RulesUnavailable -> throw NoAnswer()
            }
        }
        val person = engine.parseUserDocument(uid, sessionUserData, leaveDefaults, timeZone).orNoAnswer()

        // 6. The gates, in iOS order. Deactivated comes first; in the home company even when the organisation couldn't
        // be read. In another company an unreadable or missing organisation has already stopped above, and `isActive` is
        // the profile's `accountActive`.
        if (person.flag("isActive") == false) return SessionGate.Deactivated(organizationId)
        when (organizationRead) {
            null -> return SessionGate.NoOrganization
            DocumentRead.Missing -> return SessionGate.OrganizationNotFound(organizationId)
            is DocumentRead.Failed -> return SessionGate.Unreadable(organizationId)
            is DocumentRead.Found -> Unit
        }
        if (organization == null || organizationData == null) return SessionGate.Unreadable(organizationId)

        val name = engine.parseOrganizationName(organization).orNoAnswer()
        val isPlatformOwner = engine.isVerifiedPlatformOwner(user.email, user.emailVerified).orNoAnswer()
        val now = clock()
        val deletion = engine.organizationDeletionState(FirestoreJson.organizationMap(organizationData["deletion"]), now)
            .orNoAnswer()
        if (deletion.locked && !isPlatformOwner) {
            val message = engine.organizationDeletedMessage(deletion.eraseAfterMs, timeZone).orNoAnswer()
            return SessionGate.OrganizationDeleted(name, message, organizationId)
        }

        // In another company the profile's level (`organizationLevelFor`; `permissionLevelOf` of the session document
        // gives the same, checked in [OrganizationSessionUser]), as iOS's `userRole = profile.role`.
        val level = profileLevel ?: engine.permissionLevelOf(userData).orNoAnswer()
        val access = engine.subscriptionAccess(
            billing = FirestoreJson.organizationMap(organizationData["billing"]),
            viewerIsAdmin = level == "admin",
            viewerIsPlatformOwner = isPlatformOwner,
            nowMs = now,
        ).orNoAnswer()
        if (access != "open") return SessionGate.SubscriptionLapsed(engine.subscriptionLapsedMessage().orNoAnswer(), organizationId)

        val session = Session(
            uid = uid,
            email = user.email,
            organizationId = organizationId,
            organizationName = name,
            timeZone = timeZone,
            permissionLevel = level,
            user = person,
            userDocument = sessionUserData,
            annualLeaveDefaults = leaveDefaults,
            otherCompany = otherCompanyInputs,
            organizationCreatorUserId = organization.text("creatorUserId"),
        )
        val needsTerms = engine.legalPackNeedsAcceptance(
            policyAccepted = person.flag("policyAccepted"),
            acceptedVersion = person.text("legalPackVersion"),
            currentVersion = legalPackVersion,
        ).orNoAnswer()
        if (needsTerms) return SessionGate.LegalTerms(session, isSuperAdmin = person.flag("isSuperAdmin") == true)
        return SessionGate.Open(session)
    }

    /** iOS `probeSessionOrganizationAccess`: what the rulebook makes of [reads]; a failed read is never proof of "denied". */
    private suspend fun probe(uid: String, reads: ProbeReads): String {
        var orgRead = "failed"
        var listed = false
        var isCreator = false
        when (val read = reads.organization) {
            is DocumentRead.Found -> {
                orgRead = "loaded"
                // Field reads only, as iOS `listedMemberRole`: whether this uid is in `members`, and the creator id.
                listed = ((read.data["members"] as? Map<*, *>)?.get(uid) as? String)?.isNotBlank() == true
                isCreator = (read.data["creatorUserId"] as? String)?.trim()?.let { it.isNotEmpty() && it == uid } == true
            }
            DocumentRead.Missing -> orgRead = "missing"
            is DocumentRead.Failed -> Unit
        }
        val membershipRead = when (val read = reads.membership) {
            is DocumentRead.Found ->
                if ((read.data["status"] as? String)?.trim()?.lowercase() == "pending") "pending" else "active"
            DocumentRead.Missing -> "missing"
            is DocumentRead.Failed -> "failed"
        }
        return engine.orgAccessProbeFromReads(orgRead, membershipRead, listed, isCreator)
            ?: engine.accessProbeFromReadError().orNoAnswer()
    }

    /**
     * iOS sign-out (its auth listener, so any sign-out): forget the organisation only if the rulebook says it doesn't
     * survive sign-out.
     */
    suspend fun afterSignOut() {
        if (engine.rememberedOrganizationSurvivesSignOut() == false) store.forgetOrganization()
    }
}
