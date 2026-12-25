package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.rulebook.OnboardingChecklist
import us.projectplanner.android.rulebook.OrgComplianceReminder
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canManageOrganizationCompliance
import us.projectplanner.android.rulebook.isOrganizationSuperAdmin
import us.projectplanner.android.rulebook.onboardingCardVisible
import us.projectplanner.android.rulebook.onboardingChecklist
import us.projectplanner.android.rulebook.onboardingTeamCount
import us.projectplanner.android.rulebook.onboardingText
import us.projectplanner.android.rulebook.orgComplianceCounts
import us.projectplanner.android.rulebook.orgComplianceDocumentPath
import us.projectplanner.android.rulebook.orgComplianceReminder
import us.projectplanner.android.rulebook.orgComplianceTodayKey
import us.projectplanner.android.rulebook.parseOrgComplianceDocuments
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.withOrganizationSuperAdmin

/** Home's admin cards, read only. */
sealed interface HomeCardsState {
    data object Loading : HomeCardsState

    /** The engine had no answer: "Couldn't load the rules — try again". Never a guess. */
    data object RulesUnavailable : HomeCardsState

    data class Ready(
        /** The "Getting started" checklist while `onboardingCardVisible` says the card shows, else null. */
        val gettingStarted: OnboardingChecklist?,
        /** `ONBOARDING_OPTIONAL_LABEL` ("Optional"). */
        val optionalLabel: String,
        /** `orgComplianceReminder` over `orgComplianceCounts`, null when nothing needs attention (or not an admin). */
        val insuranceReminder: OrgComplianceReminder?,
        /** `ONBOARDING_DISMISS_LABEL` ("Hide"), the card's button and the confirm's action. */
        val hideLabel: String = "",
        /** `ONBOARDING_DISMISS_CONFIRM`, the confirm's question. */
        val hideConfirm: String = "",
        /**
         * The team count (`rosterPeople` / `onboardingTeamCount`) had no answer: the Getting started card's place says
         * "Couldn't load the rules — try again", and the insurance reminder still shows. [gettingStarted] is then null.
         */
        val gettingStartedRulesUnavailable: Boolean = false,
    ) : HomeCardsState
}

/**
 * Home's "Getting started" card (RULEBOOK §32/§33) and insurance reminder card (§31), for admins. iOS:
 * `GettingStartedHomeCard` and `OrgComplianceHomeReminderCard` through `CanonicalBusinessEngine.canManageOrganizationCompliance`,
 * `parseOrgComplianceDocuments`, `orgComplianceTodayKey`, `orgComplianceCounts`, `orgComplianceReminder`,
 * `onboardingChecklist` and `onboardingCardVisible`. Kotlin decides nothing.
 *
 * - Who is an admin: `canManageOrganizationCompliance` over the users document with `organizationSuperAdmin` from
 *   `isOrganizationSuperAdmin` (iOS `AppUser.permissionSubject`), asked once the organisation document has answered.
 * - The compliance document (`orgComplianceDocumentPath`) is listened to for admins only (the rules refuse others), as
 *   iOS `OrgComplianceStore`; "today" is `orgComplianceTodayKey` in the organisation's zone, again at each midnight.
 * - The "Invite your team" count (1.141.0, P35): `onboardingTeamCount({ roster, creatorUserId, userIdAliases })` over
 *   `rosterPeople` of the organisation's users (web Home's `users` and `userIdAliases`; iOS counts in Swift), the
 *   creator from the stored organisation document. The roster is passed once the users listener has answered from the
 *   server (iOS `organizationUsersFinishedLoadOrganizationId`), null before (the rulebook then answers null and the card
 *   waits). `pendingInvites` is 0 beside a count and null without one: invited people are already on the roster
 *   (RULEBOOK §33). The users are listened to for admins only.
 * - Hide ([OnboardingDismisser]): the card hides at once on the phone ([hideLocally]), as iOS sets
 *   `onboardingDismissedAt` to the phone's time on its copy of the organisation until the server answers; the rulebook
 *   (`onboardingCardVisible` → `onboardingDismissed`) then reads that copy. A refused write puts the card back ([undoHide]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeCardsData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val listener: PlannedListener,
    private val session: Session,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** What was hidden on this phone, kept beyond this page ([OnboardingDismisser.hidden]). */
    private val hidden: OnboardingHides = OnboardingHides(),
) {
    private val zone = session.timeZone

    /** Bumped by [retry]: every rulebook question is asked again (the "Try again" under "Couldn't load the rules"). */
    private val attempts = MutableStateFlow(0)

    /** Asks the rulebook again after "Couldn't load the rules — try again" (iOS re-asks on its next refresh). */
    fun retry() {
        attempts.update { it + 1 }
    }

    /**
     * The phone's time (epoch ms) put on this phone's copy of the organisation document as `ONBOARDING_DISMISSED_AT_FIELD`
     * once Hide is sent, null otherwise. Firestore reads a pending server time as missing, so without it the card would
     * stay until the server answered (and for ever offline).
     */
    private val hiddenAtMs: Flow<Long?> = hidden.at(session.organizationId)

    /** Hide was sent: the card hides now (iOS `dismissOnboardingChecklist` sets the time on `currentOrganization`). */
    fun hideLocally() {
        hidden.hide(session.organizationId, nowMs())
    }

    /** The server refused Hide: the card comes back as the stored document says (iOS puts the previous copy back). */
    fun undoHide() {
        hidden.undo(session.organizationId)
    }

    private sealed interface OrgDoc {
        /** The organisation document has not answered yet. */
        data object Waiting : OrgDoc

        /** The stored document (null when it is missing or refused). */
        data class Known(val data: JsonObject?) : OrgDoc
    }

    private val organization: Flow<OrgDoc> = listener.listenOrganization(session.organizationId).map { rows ->
        val doc = rows.documents.firstOrNull()?.data
        if (doc == null && rows.fromCache && rows.failedSources == 0) OrgDoc.Waiting else OrgDoc.Known(doc)
    }.distinctUntilChanged()

    /** `canManageOrganizationCompliance(permissionSubject)`; null without an answer, Waiting until the organisation answers. */
    private sealed interface Admin {
        data object Waiting : Admin
        data object RulesUnavailable : Admin
        data class Known(val admin: Boolean) : Admin
    }

    private val admin: Flow<Admin> = combine(
        organization.map { doc -> (doc as? OrgDoc.Known)?.let { it.data?.text("creatorUserId") to true } }.distinctUntilChanged(),
        attempts,
    ) { known, _ -> known }
        .mapLatest { known ->
            if (known == null) return@mapLatest Admin.Waiting
            val superAdmin = engine.isOrganizationSuperAdmin(
                viewerId = session.uid,
                viewerIsSuperAdmin = (session.user["isSuperAdmin"] as? JsonPrimitive)?.booleanOrNull == true,
                viewerOrganizationId = session.user.text("organizationId"),
                organizationId = session.organizationId,
                creatorUserId = known.first,
            ) ?: return@mapLatest Admin.RulesUnavailable
            engine.canManageOrganizationCompliance(withOrganizationSuperAdmin(session.userDocument, superAdmin))
                ?.let { Admin.Known(it) } ?: Admin.RulesUnavailable
        }
        // The same answer again (a retry, Home's refresh) never restarts the compliance listener below.
        .distinctUntilChanged()

    /** The compliance document's parsed lists (null while it loads), for admins only. */
    private sealed interface Compliance {
        data object Off : Compliance
        data object Loading : Compliance
        data object RulesUnavailable : Compliance
        data class Docs(val documents: JsonObject) : Compliance
    }

    private val compliance: Flow<Compliance> = admin.flatMapLatest { admin ->
        if (admin !is Admin.Known || !admin.admin) return@flatMapLatest flowOf(Compliance.Off)
        // A retry asks for the path again; the listener is restarted only when the path changes (never on Home's refresh).
        attempts.mapLatest { engine.orgComplianceDocumentPath(session.organizationId) }.distinctUntilChanged().flatMapLatest { path ->
            if (path == null) flowOf(Compliance.RulesUnavailable) else complianceDocument(path)
        }
    }.distinctUntilChanged()

    /** The compliance document at [path], read again by the rulebook on each retry without restarting its listener. */
    private fun complianceDocument(path: String): Flow<Compliance> =
        combine(listener.listenDocument(path), attempts) { rows, _ -> rows }.mapLatest { rows ->
            val stored = rows.documents.firstOrNull()
            // iOS keeps `documents` nil until the first snapshot; a failed read reads as no documents.
            if (stored == null && rows.fromCache && rows.failedSources == 0) Compliance.Loading
            else engine.parseOrgComplianceDocuments(stored?.data, session.organizationId)?.let { Compliance.Docs(it) } ?: Compliance.RulesUnavailable
        }

    /**
     * The "Invite your team" count (`onboardingTeamCount`), for admins only: the users' `rosterPeople` once the server
     * answered, and the stored creator. Unknown while either is still loading.
     */
    private val team: Flow<Team> = admin.flatMapLatest { admin ->
        if (admin !is Admin.Known || !admin.admin) return@flatMapLatest flowOf(Team.Unknown)
        combine(org.users, organization, attempts) { users, doc, _ -> users to doc }.mapLatest { (users, doc) ->
            val stored = (doc as? OrgDoc.Known) ?: return@mapLatest Team.Unknown
            teamCounts(engine, users, stored.data?.text("creatorUserId"))
        }
    }.distinctUntilChanged()

    /** The organisation's today (`orgComplianceTodayKey`), again at each organisation midnight. */
    private val today: Flow<String?> = combine(organizationMidnights(engine, zone, nowMs), attempts) { _, _ -> nowMs() }
        .mapLatest { engine.orgComplianceTodayKey(it, zone) }

    val state: Flow<HomeCardsState> = flowOf(Unit).flatMapLatest {
        combine(admin, organization, compliance, org.jobs, today, team, hiddenAtMs, attempts) { values ->
            @Suppress("UNCHECKED_CAST")
            Inputs(
                values[0] as Admin, values[1] as OrgDoc, values[2] as Compliance, values[3] as Live?, values[4] as String?,
                values[5] as Team, values[6] as Long?,
            )
        }
    }.mapLatest { build(it) }.distinctUntilChanged()

    private data class Inputs(
        val admin: Admin,
        val doc: OrgDoc,
        val compliance: Compliance,
        val jobs: Live?,
        val today: String?,
        val team: Team,
        val hiddenAtMs: Long?,
    )

    private suspend fun build(inputs: Inputs): HomeCardsState {
        val admin = when (val a = inputs.admin) {
            Admin.Waiting -> return HomeCardsState.Loading
            Admin.RulesUnavailable -> return HomeCardsState.RulesUnavailable
            is Admin.Known -> a.admin
        }
        if (!admin) return HomeCardsState.Ready(null, "", null)
        val today = inputs.today ?: return HomeCardsState.RulesUnavailable
        val counts = when (val c = inputs.compliance) {
            Compliance.RulesUnavailable -> return HomeCardsState.RulesUnavailable
            Compliance.Off, Compliance.Loading -> null
            is Compliance.Docs -> engine.orgComplianceCounts(c.documents, today) ?: return HomeCardsState.RulesUnavailable
        }
        val reminder = counts?.let { engine.orgComplianceReminder(it) ?: return HomeCardsState.RulesUnavailable }?.value
        val optional = engine.onboardingText("ONBOARDING_OPTIONAL_LABEL") ?: return HomeCardsState.RulesUnavailable
        val hideLabel = engine.onboardingText("ONBOARDING_DISMISS_LABEL") ?: return HomeCardsState.RulesUnavailable
        val hideConfirm = engine.onboardingText("ONBOARDING_DISMISS_CONFIRM") ?: return HomeCardsState.RulesUnavailable
        // iOS shows the card only with the organisation document read (`onboardingDocumentJSON`).
        val stored = (inputs.doc as? OrgDoc.Known)?.data ?: return HomeCardsState.Ready(null, optional, reminder, hideLabel, hideConfirm)
        // Hidden on this phone, not yet confirmed: the phone's time on this copy, as iOS (the rulebook reads it).
        val orgDoc = inputs.hiddenAtMs?.let { at ->
            val field = engine.textConstant(OnboardingDismisser.DISMISSED_AT_CONSTANT) ?: return HomeCardsState.RulesUnavailable
            JsonObject(stored + (field to JsonPrimitive(at)))
        } ?: stored
        // No team count answer is the Getting started card's problem only: the insurance reminder stays (iOS draws the
        // two cards apart, and its own Swift count cannot fail).
        val team = inputs.team as? Team.Counts
            ?: return HomeCardsState.Ready(null, optional, reminder, hideLabel, hideConfirm, gettingStartedRulesUnavailable = true)
        val jobs = when (val j = inputs.jobs) {
            Live.RulesUnavailable -> return HomeCardsState.RulesUnavailable
            // As iOS `ProjectStore.finishedLoadOrganizationId`: the number of job documents once the server answered.
            is Live.Rows -> j.items.size.takeUnless { j.fromCache }
            null -> null
        }
        val checklist = engine.onboardingChecklist(
            organization = orgDoc,
            people = team.people,
            pendingInvites = team.pendingInvites,
            jobs = jobs,
            complianceDocuments = counts?.total,
        ) ?: return HomeCardsState.RulesUnavailable
        val visible = engine.onboardingCardVisible(checklist, viewerIsAdmin = true, organization = orgDoc) ?: return HomeCardsState.RulesUnavailable
        return HomeCardsState.Ready(checklist.takeIf { visible }, optional, reminder, hideLabel, hideConfirm)
    }
}

/** `people` and `pendingInvites` as `onboardingChecklist` takes them (null: not known yet). */
internal sealed interface Team {
    data object RulesUnavailable : Team
    data class Counts(val people: Int?, val pendingInvites: Int?) : Team

    companion object {
        val Unknown = Counts(null, null)
    }
}

/**
 * The "Invite your team" counts from the organisation's [users] and its stored [creatorUserId] (RULEBOOK 1.141.0 §33,
 * P35): `rosterPeople` of the users once the server answered (null before: the rulebook answers null), then
 * `onboardingTeamCount`; `pendingInvites` 0 beside a count, as §33 says. Kotlin counts nothing. No answer is
 * [Team.RulesUnavailable].
 */
internal suspend fun teamCounts(engine: RulebookEngine, users: Live, creatorUserId: String?): Team {
    val roster = when (users) {
        Live.RulesUnavailable -> return Team.RulesUnavailable
        is Live.Rows -> if (users.fromCache) null else engine.rosterPeople(users.items) ?: return Team.RulesUnavailable
    }
    // A loaded roster the rulebook could not fold is no answer, never "not loaded yet".
    val people = roster?.let { it.people ?: return Team.RulesUnavailable }
    val aliases = roster?.let { it.userIdAliases ?: return Team.RulesUnavailable }
    val count = engine.onboardingTeamCount(people, creatorUserId, aliases) ?: return Team.RulesUnavailable
    return Team.Counts(people = count.value, pendingInvites = count.value?.let { 0 })
}
