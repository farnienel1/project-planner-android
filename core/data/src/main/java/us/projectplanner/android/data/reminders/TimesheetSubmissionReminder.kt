package us.projectplanner.android.data.reminders

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.DailyOverviewInput
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.NoticeReport
import us.projectplanner.android.data.NoticeRowWriter
import us.projectplanner.android.data.OwnPayProfile
import us.projectplanner.android.data.OwnTimesheetLabour
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.PlatformConfigSnapshot
import us.projectplanner.android.data.RosterPayProfiles
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.homeOrganizationOf
import us.projectplanner.android.data.organizationMidnights
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.dueTimesheetSubmissionNotices
import us.projectplanner.android.rulebook.notificationShowsInInbox
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.overlayPayProfile
import us.projectplanner.android.rulebook.parseInvoicing
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.payKeptInCompanyProfile
import us.projectplanner.android.rulebook.securitySwitchOn
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetParticipant
import us.projectplanner.android.rulebook.timesheetSubmissionNoticeId

/**
 * "Submit your timesheet" (`timesheet_submission_reminder`, parity A77, RULEBOOK §13; iOS
 * `NotificationService.performTimesheetSubmissionReminderRefresh`): once a payment run's reminder is due, the signed-in
 * person's own line in Notifications, for a person who has timesheets. The server pushes it to their phones, so this phone
 * sets no alert of its own. When it is due, its words and its row id are the rulebook's, so web, the iPhone and Android
 * write one row between them and a second phone finds it already there. Nobody caused it: the row names no `actorUserId`,
 * which the security rules allow for this type and the push needs (whoever caused a notice is not pushed it).
 *
 * Nothing is decided before the server has given the organisation, the security switches and, where this company keeps the
 * person's pay on a profile of its own (`payKeptInCompanyProfile`), those pay details: without those a PAYE person reads as self-employed (RULEBOOK §8). My notifications' switch
 * stops the push, not the row (`notificationShowsInInbox`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TimesheetSubmissionReminder(
    private val engine: RulebookEngine,
    private val listener: PlannedListener,
    private val session: Session,
    /** The signed-in person's users document, live (`AccountData.storedUser`). */
    private val storedUser: Flow<JsonObject>,
    /** The organisation document as stored (`AccountData.organizationDocument`). */
    private val organization: Flow<Live>,
    private val platformConfig: Flow<PlatformConfigSnapshot>,
    private val rows: NoticeRowWriter,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val org = session.organizationId
    private val zone = session.timeZone

    /** iOS `SecuritySwitchContext.hasRead`: unknown is not off. */
    private val privatePay: Flow<Boolean> = platformConfig.filter { !it.failed && (it.config != null || !it.fromCache) }
        .mapNotNull { engine.securitySwitchOn(it.config, org, "privatePay") }.distinctUntilChanged()

    /** The person with their own pay type (iOS `currentUserWithPay`); nothing until it is known (`ownPaySettled`). */
    private val person: Flow<JsonObject> = combine(storedUser, privatePay, ::Pair).flatMapLatest { (stored, private) ->
        val row = engine.parseUserDocument(session.uid, stored, null, zone)?.let { OwnTimesheetLabour.timesheetPerson(it) } ?: return@flatMapLatest emptyFlow()
        val me = JsonObject(row + listOfNotNull(stored["notificationPreferences"]?.let { PREFERENCES to it }))
        val kept = engine.payKeptInCompanyProfile(org, homeOrganizationOf(stored), private) ?: return@flatMapLatest emptyFlow()
        if (!kept) flowOf(me)
        else OwnPayProfile(engine, listener, org).read(me, RosterPayProfiles.Read(emptyMap())).mapNotNull { pay ->
            if (pay?.loaded != true) null else pay.profile?.let { engine.overlayPayProfile(me, it) } ?: me.takeIf { pay.profile == null }
        }
    }

    /** Looks now, whenever what it reads changes and at the organisation's midnight, for as long as it is collected. */
    suspend fun follow() = combine(person, organization, organizationMidnights(engine, zone, nowMs), ::Triple)
        .mapLatest { it.also { delay(SETTLE_MS) } }
        .conflate()
        .collect { (me, organization, _) -> send(me, organization) }

    /** Writes what is due and not stored yet; what was written. */
    internal suspend fun send(me: JsonObject, organization: Live): NoticeReport {
        val document = (organization as? Live.Rows)?.takeIf { it.serverAnswered && it.failedSources == 0 }?.items?.firstOrNull() ?: return NoticeReport()
        val none = NoticeReport(rulesUnavailable = true)
        if (!(engine.timesheetParticipant(me, nowMs(), zone) ?: return none)) return NoticeReport()
        val type = engine.textConstant("TIMESHEET_SUBMISSION_NOTICE_TYPE") ?: return none
        if (!(engine.notificationShowsInInbox(me[PREFERENCES] as? JsonObject, type) ?: return none)) return NoticeReport()
        val invoicing = engine.parseInvoicing(document["invoicing"] as? JsonObject) ?: return none
        val due = engine.dueTimesheetSubmissionNotices(invoicing, DailyOverviewInput.iso(nowMs()), zone) ?: return none
        val inputs = due.filter { it.title.isNotBlank() && it.message.isNotBlank() }.map { notice ->
            val id = engine.timesheetSubmissionNoticeId(org, notice, session.uid) ?: return none
            val day = engine.organizationDayStartMs(notice.paymentDayKey, zone) ?: return none
            JsonObject(mapOf(
                "id" to JsonPrimitive(id), "organizationId" to JsonPrimitive(org), "type" to JsonPrimitive(type),
                "title" to JsonPrimitive(notice.title), "message" to JsonPrimitive(notice.message), "userId" to JsonPrimitive(session.uid),
                "relatedId" to JsonPrimitive(notice.paymentDayKey), "dayKey" to JsonPrimitive(notice.paymentDayKey), "deepLinkWeekStartMs" to JsonPrimitive(day),
            ))
        }
        return if (inputs.isEmpty()) NoticeReport() else rows.rows(org, session.uid, inputs, SyncWriteTrigger.USER_ACTION)
    }

    private companion object {
        const val PREFERENCES = "notificationPreferences"

        /** The reads arrive in bursts. */
        const val SETTLE_MS = 1_000L
    }
}
