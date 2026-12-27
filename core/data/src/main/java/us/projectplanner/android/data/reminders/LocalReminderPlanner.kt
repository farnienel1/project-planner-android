package us.projectplanner.android.data.reminders

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.CompanyClaims
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.OrganizationData
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.PlannedRows
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.ViewerState
import us.projectplanner.android.data.organizationMidnights
import us.projectplanner.android.rulebook.DeadlineOfJob
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.deadlineAssignedProjectIds
import us.projectplanner.android.rulebook.deadlineAssignmentsDocumentId
import us.projectplanner.android.rulebook.deadlineReminderNotices
import us.projectplanner.android.rulebook.deadlinesDocumentId
import us.projectplanner.android.rulebook.deadlinesResponsibleFor
import us.projectplanner.android.rulebook.materialCutOffReminderPlan
import us.projectplanner.android.rulebook.notificationAlertAllowed
import us.projectplanner.android.rulebook.notificationDeliversDevicePush
import us.projectplanner.android.rulebook.parseDeadlineItems
import us.projectplanner.android.rulebook.qualificationExpiryReminders
import us.projectplanner.android.rulebook.text

/**
 * The reminders of one [kind], complete: they replace the phone's earlier ones of that kind. [cutOff] goes with the daily
 * cut-off, so the phone can ask for its next moments when these run out.
 */
data class ReminderPlan(val kind: ReminderKind, val reminders: List<LocalReminder>, val cutOff: CutOffRepeat? = null)

/** What the plans read, live. The open session's own lists ([of]), so nothing is listened to twice. */
class ReminderSources(
    /** The signed-in person's users document, live (`AccountData.storedUser`). */
    val storedUser: Flow<JsonObject>,
    /** The organisation document as stored; no row until it has loaded (`AccountData.organizationDocument`). */
    val organization: Flow<Live>,
    val users: Flow<Live>,
    val operatives: Flow<Live>,
    val jobs: Flow<Live?>,
    val viewer: Flow<ViewerState>,
    /** Whose each email is here (`OrganizationData.emailClaims`), for an entry on the address this company gave somebody. */
    val claims: Flow<CompanyClaims>,
) {
    companion object {
        fun of(org: OrganizationData, storedUser: Flow<JsonObject>, organization: Flow<Live>) =
            ReminderSources(storedUser, organization, org.users, org.operatives, org.jobs, org.viewer, org.emailClaims)
    }
}

/**
 * The reminders this phone sets for the signed-in person (parity A77, RULEBOOK §13), planned again whenever something they
 * are made from changes, and at each organisation midnight. Whom, when and in which words are the rulebook's:
 * - material order cut-off: `materialCutOffReminderPlan` with `materialCutOffReminderInstants` (iOS
 *   `NotificationService.refreshDailyMaterialCutOffReminder`, which lets the phone repeat it);
 * - a qualification about to run out: `qualificationExpiryReminders` (iOS `refreshQualificationExpiryReminders`);
 * - deadlines: `deadlineReminderNotices` (iOS `DeadlineLocalNotifications.sync`), for the deadlines the person is on.
 *
 * Each only while My notifications lets it through (`notificationPreferenceAllowsDelivery`). None of these types is pushed
 * by the server (`notificationDeliversDevicePush`), so nobody is told twice. Until when a missed one may still show is each
 * answer's `endsAtMs`. A deadline's lines in Notifications are [us.projectplanner.android.data.DeadlineReminderRows].
 *
 * Without a rulebook answer, or before the server has answered (offline, or while the lists load), nothing is emitted for
 * that kind: the reminders already set on the phone stay.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LocalReminderPlanner(
    private val engine: RulebookEngine,
    private val listener: PlannedListener,
    private val session: Session,
    private val sources: ReminderSources,
    /** The job's name in a deadline's words: "site · job number", as the Deadlines pages say it. */
    private val jobName: (JsonObject) -> String,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val zone = session.timeZone
    private val days: Flow<Long> = organizationMidnights(engine, zone, nowMs)

    val plans: Flow<ReminderPlan> = merge(
        combine(sources.storedUser, sources.organization, days) { user, org, _ -> suspend { cutOff(user, org) } }.plans(),
        combine(sources.storedUser, sources.users, sources.operatives, sources.claims, days) { user, users, operatives, claims, _ ->
            suspend { ReminderKind.QUALIFICATION.plan(qualifications(user, users, operatives, claims)) }
        }.plans(),
        combine(sources.storedUser, sources.users, myJobsDeadlines()) { user, users, jobs -> suspend { ReminderKind.DEADLINE.plan(deadlines(user, users, jobs)) } }.plans(),
    )

    /** Lists arrive in bursts, so a plan is made once they settle. */
    private fun Flow<suspend () -> ReminderPlan?>.plans(): Flow<ReminderPlan> = mapLatest { plan ->
        delay(SETTLE_MS)
        plan()
    }.filterNotNull().distinctUntilChanged()

    private fun ReminderKind.plan(reminders: List<LocalReminder>?): ReminderPlan? = reminders?.let { ReminderPlan(this, it) }

    // MARK: Material order cut-off

    private suspend fun cutOff(user: JsonObject, organization: Live): ReminderPlan? {
        val none = ReminderPlan(ReminderKind.MATERIAL_CUT_OFF, emptyList())
        if (!(allowed(user, CUT_OFF) ?: return null)) return none
        val document = organization.known()?.firstOrNull() ?: return null
        val stored = (document["settings"] as? JsonObject)?.get("materialCutOff") as? JsonObject
        val plan = (engine.materialCutOffReminderPlan(person(user), stored ?: JsonObject(emptyMap())) ?: return null).value ?: return none
        val repeat = CutOffRepeat(plan.title, plan.body, plan.hour, plan.minute, plan.isoWeekdays, zone)
        return none.copy(reminders = engine.nextCutOffReminders(repeat, nowMs()) ?: return null, cutOff = repeat)
    }

    // MARK: A qualification about to run out

    /**
     * While the email claims are on their way nothing is said, so a reminder set for an entry found by them stays. When they
     * do not come in [CLAIMS_WAIT_MS], the rulebook's answer without them, as before 1.200.0; asked again once they are read.
     */
    private suspend fun qualifications(user: JsonObject, users: Live, operatives: Live, claims: CompanyClaims): List<LocalReminder>? {
        if (!(allowed(user, QUALIFICATION) ?: return null)) return emptyList()
        val people = users.known() ?: return null
        val rows = operatives.known() ?: return null
        if (claims == CompanyClaims.RulesUnavailable) return null
        // Read meanwhile: this question is dropped, and the one with them asked.
        if (claims == CompanyClaims.Loading) delay(CLAIMS_WAIT_MS)
        return engine.qualificationExpiryReminders(person(user), people, rows, nowMs(), zone, claims.byEmail)
            ?.map { LocalReminder("$QUALIFICATION/${it.key}", ReminderKind.QUALIFICATION, it.title, it.body, it.fireAtMs, endsAtMs = it.endsAtMs) }
    }

    // MARK: Deadlines

    private data class MyJob(val id: String, val name: String, val path: String)

    /** The jobs with a deadline naming this person (`deadlineAssignedProjectIds`), each with its stored deadlines. Null: not known. */
    private fun myJobsDeadlines(): Flow<List<Pair<MyJob, JsonArray>>?> = flow {
        val id = engine.deadlineAssignmentsDocumentId()
        if (id.isNullOrBlank()) return@flow emit(null)
        emitAll(combine(sources.viewer, sources.jobs, listener.listenDocument(settingsPath(id)), ::Triple).mapLatest { (viewer, jobs, named) -> myJobs(viewer, jobs, named) })
    }.distinctUntilChanged().flatMapLatest { jobs ->
        if (jobs.isNullOrEmpty()) flowOf(jobs?.let { emptyList() })
        else combine(jobs.map { listener.listenDocument(it.path) }) { documents ->
            if (documents.all { it.known }) jobs.zip(documents.map { it.documents.firstOrNull()?.data?.get("items") as? JsonArray ?: JsonArray(emptyList()) }) else null
        }
    }

    private suspend fun myJobs(viewer: ViewerState, jobs: Live?, named: PlannedRows): List<MyJob>? {
        val ids = ((viewer as? ViewerState.Ready)?.viewer?.viewer?.get("ids") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: return null
        // Every job document (iOS `projects + smallWorks`): a job in both collections has deadlines stored under each.
        val rows = jobs?.knownRows()?.everyJob ?: return null
        if (!named.known) return null
        val mine = engine.deadlineAssignedProjectIds(named.documents.firstOrNull()?.data, ids, rows.mapNotNull { it.text("id") })?.toSet() ?: return null
        return rows.filter { it.text("id") in mine }.map { job ->
            val id = job.text("id") ?: return null
            MyJob(id, jobName(job), settingsPath(engine.deadlinesDocumentId(id, job.text("collection") == "smallWorks") ?: return null))
        }
    }

    private suspend fun deadlines(user: JsonObject, users: Live, jobs: List<Pair<MyJob, JsonArray>>?): List<LocalReminder>? {
        val wanted = listOf(DEADLINE_REMINDER, DEADLINE_DUE).filter { allowed(user, it) ?: return null }
        if (wanted.isEmpty()) return emptyList()
        val roster = users.known() ?: return null
        val mine = (jobs ?: return null).flatMap { (job, stored) ->
            val items = engine.parseDeadlineItems(stored, job.id, zone)?.map { it.item } ?: return null
            (engine.deadlinesResponsibleFor(items, session.uid, roster, nowMs(), zone) ?: return null).map { DeadlineOfJob(it, job.name) }
        }
        val notices = engine.deadlineReminderNotices(mine, zone) ?: return null
        return mine.zip(notices).flatMap { (of, list) ->
            val id = of.deadline.text("id") ?: return null
            list.filter { it.type in wanted }.map { notice ->
                LocalReminder(
                    "${notice.type}/$id", ReminderKind.DEADLINE, notice.title, notice.message, notice.fireAtMs,
                    // As iOS `NotificationDeepLink.userInfo(type:relatedId:userId:)`, with the company, as a push has it.
                    mapOf("type" to notice.type, "relatedId" to id, "userId" to session.uid, "organizationId" to session.organizationId),
                    endsAtMs = notice.endsAtMs,
                )
            }
        }
    }

    /** Not one the server pushes itself, should it ever start to (nobody is told twice), and let through by My notifications. */
    private suspend fun allowed(user: JsonObject, type: String): Boolean? {
        if (engine.notificationDeliversDevicePush(type) ?: return null) return false
        return engine.notificationAlertAllowed(user["notificationPreferences"] as? JsonObject, type)
    }

    private fun person(user: JsonObject) = JsonObject(user + ("id" to JsonPrimitive(session.uid)))

    private fun settingsPath(id: String) = "organizations/${session.organizationId}/settings/$id"

    /** The rows once the server has answered; null while they load, offline, or without a rulebook answer. */
    private fun Live.knownRows(): Live.Rows? = (this as? Live.Rows)?.takeIf { it.serverAnswered && it.failedSources == 0 }

    private fun Live.known(): List<JsonObject>? = knownRows()?.items

    private val PlannedRows.known: Boolean get() = serverAnswered && failedSources == 0

    companion object {
        const val CUT_OFF = "material_order_cut_off"
        const val QUALIFICATION = "qualification_expiry"
        const val DEADLINE_REMINDER = "deadline_reminder"
        const val DEADLINE_DUE = "deadline_due"

        /** The `notifications` types this phone sets its own alerts for. */
        val TYPES = listOf(CUT_OFF, QUALIFICATION, DEADLINE_REMINDER, DEADLINE_DUE)

        private const val SETTLE_MS = 1_000L

        /** How long a person's qualification reminders wait for the company's email claims. */
        const val CLAIMS_WAIT_MS = 30_000L
    }
}
