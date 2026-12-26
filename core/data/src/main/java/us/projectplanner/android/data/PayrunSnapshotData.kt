package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.PayrunPeriods
import us.projectplanner.android.rulebook.PayrunSnapshotTexts
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.WeeklyReportTimesheetRead
import us.projectplanner.android.rulebook.canOpenWeeklyReport
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.parseUsers
import us.projectplanner.android.rulebook.payrunSnapshotPeriods
import us.projectplanner.android.rulebook.payrunSnapshotTexts
import us.projectplanner.android.rulebook.personIdSets
import us.projectplanner.android.rulebook.recordDatesOffCalendar
import us.projectplanner.android.rulebook.reportPayFailedMessage
import us.projectplanner.android.rulebook.reportReadsCheck
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.userTimesheetSubjects
import us.projectplanner.android.rulebook.weeklyReportPersonName
import java.time.Instant

/**
 * The Payrun Snapshot (A36, read only): Weekly report → Payrun. iOS `PayrunSnapshotView`, web
 * `components/weekly-report/PayrunSnapshot.tsx`. Opens only for `canOpenWeeklyReport` (admins). Reads once each time it
 * opens, from the server (web `loadPayrunSnapshot.ts`, [readPayrunRecords]): every overtime request, review and report,
 * every claim report, price work and expense item, and the timesheets of everyone on the roster, with the people whose
 * document names another company ([AnchoredPeople]). When any of them could not be read there is no Snapshot, and
 * `reportReadsCheck` says whose or what (RULEBOOK §7, known issue #570); they are read again when the signal goes while
 * the page is open, so it then stops the same way. While `privatePay` is on the pay profiles
 * `payProfileReadPlan` names are read too ([RosterPayOverlay]). Bookings and jobs are the app's live ones
 * (`OrganizationData`), as iOS passes its stores' bookings; a period that needs earlier ones asks for them ([need]).
 * When all there is of them, or of the operatives, is this phone's own copy ([payrunBookingsFailed]) the page stops too, in
 * the same words (`reportReadsCheck` `bookingsFailed`, 1.166.0, `operativesFailed`, 1.186.0), and so it does without the
 * company's settings (`settingsFailed`), which the payruns come from.
 * A signed sheet whose bookings changed since is `payrunSnapshotBookingChanges`' answer (RULEBOOK §7, P84), read only
 * from bookings the server gave. Writes nothing.
 *
 * @param reads one-off reads from the server.
 * @param needDays asks the booking download to hold these organisation days (`SessionDataViewModel.need`).
 * @param online the phone's connection: known at once when it goes, while a list says so only when its listener does.
 * @param platformConfig `platformConfig/app` with where it came from, for the `privatePay` switch (as [PeopleData]).
 * @param waitMs how long a cache-only answer waits for the server before it counts as offline.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PayrunSnapshotData(
    private val engine: RulebookEngine,
    private val pay: PayData,
    private val org: OrganizationData,
    private val listener: PlannedListener,
    private val session: Session,
    private val platformConfig: Flow<PlatformConfigSnapshot>,
    private val reads: UserDeleteReads,
    private val needDays: (List<String>) -> Unit = {},
    private val online: Flow<Boolean> = flowOf(true),
    private val waitMs: Long = ComplianceData.OFFLINE_WAIT_MS,
) {
    private val zone = session.timeZone
    private val orgId = session.organizationId
    val builder = PayrunSnapshotBuilder(engine, zone)
    private val figures = FigureReads(engine)
    /** `privatePay` not read yet, or not to be had, is never "off": pay on the users documents would then be shown as theirs. */
    private val overlay = RosterPayOverlay(engine, listener, session, platformConfig, waitMs, unreadSwitchIsOff = false, visitorsToo = true)

    val load: Flow<PayrunSnapshotLoad> = flow {
        when (engine.canOpenWeeklyReport(session.userDocument)) {
            null -> emit(PayrunSnapshotLoad.RulesUnavailable)
            false -> emit(PayrunSnapshotLoad.Locked)
            true -> emitAll(open())
        }
    }.distinctUntilChanged()

    /** The days asked for while the page is open: a period shown again asks nothing new. */
    private val needed = sortedSetOf<String>()

    /** The rows shown need bookings from [dayKey] on ([PayrunSnapshotBuilder.bookingsNeededFrom]). */
    fun need(dayKey: String) {
        val days = synchronized(needed) { if (needed.add(dayKey)) needed.toList() else null } ?: return
        needDays(days)
    }

    /** What was read for these people, kept while the page is open, so a new day or another live change reads nothing again. */
    private class Kept(val people: List<PayrunSnapshotPerson>, val records: PayrunSnapshotBuilder.Stored)

    private fun open(): Flow<PayrunSnapshotLoad> = flow {
        val kept = MutableStateFlow<Kept?>(null)
        val anchored = AnchoredPeople(engine, reads, orgId, readsDetails = false)
        emitAll(pay.baseWithAnswers.flatMapLatest { load ->
            when (load) {
                PayLoad.Loading -> flowOf(PayrunSnapshotLoad.Loading)
                PayLoad.RulesUnavailable -> flowOf(PayrunSnapshotLoad.RulesUnavailable)
                is PayLoad.Ready -> flow {
                    if (kept.value == null) emit(PayrunSnapshotLoad.Loading)
                    when (val roster = withRoster(load.value, anchored)) {
                        is Roster.Whole -> emitAll(withBase(roster.base, kept))
                        is Roster.Stopped -> emit(PayrunSnapshotLoad.Stopped(roster.message))
                        null -> emit(PayrunSnapshotLoad.RulesUnavailable)
                    }
                }
            }
        })
    }

    private sealed interface Roster {
        class Whole(val base: PayData.Base) : Roster
        class Stopped(val message: String) : Roster
    }

    /**
     * [b] with the people who are always on the roster though their users document names another company
     * ([AnchoredPeople]), read and named as the rest of the roster is ([namedHere]). Null: no answer.
     */
    private suspend fun withRoster(b: PayData.Base, anchored: AnchoredPeople): Roster? {
        // Never the defaults of a settings document that was not read, or that is not there. One this phone remembers fills the
        // period buttons while the server is waited for ([withBase]).
        if (b.organization.isEmpty()) return engine.reportReadsCheck(settingsFailed = true)?.message?.let(Roster::Stopped)
        val documents = when (val answer = anchored.read(b.users, b.organization, session.uid)) {
            is AnchoredPeopleRead.Read -> answer.documents
            is AnchoredPeopleRead.Stopped -> return Roster.Stopped(answer.message)
            AnchoredPeopleRead.RulesUnavailable -> return null
        }
        if (documents.isEmpty()) return Roster.Whole(b)
        val read = engine.parseUsers(documents, organizationAnnualLeaveDefaultsMap(b.organization), zone) ?: return null
        val users = b.users + (engine.namedHere(reads, orgId, read) ?: return null)
        return Roster.Whole(b.copy(users = users, members = engine.payMembers(users, orgId, b.organization) ?: return null))
    }

    private suspend fun withBase(b: PayData.Base, kept: MutableStateFlow<Kept?>): Flow<PayrunSnapshotLoad> {
        val unavailable = flowOf<PayrunSnapshotLoad>(PayrunSnapshotLoad.RulesUnavailable)
        val texts = engine.payrunSnapshotTexts() ?: return unavailable
        val organization = builder.organization(b.organization, b.invoicing)
        val periods = engine.payrunSnapshotPeriods(organization, b.today, zone) ?: return unavailable
        val subjects = engine.userTimesheetSubjects(JsonObject(mapOf("viewer" to b.timesheetViewer, "members" to JsonArray(b.members)))) ?: return unavailable
        val people = builder.people(b.users, null, orgId, b.organization.text("creatorUserId"), organizationAnnualLeaveDefaultsMap(b.organization)) ?: return unavailable
        val owners = engine.payrunSnapshotPeople(people) ?: return unavailable
        val lost = payrunSignalLost(online, org.bookings, org.managerBookings, waitMs)
        val records = payrunRecordsWhileOpen(kept.value?.takeIf { it.people == owners }?.let { PayrunRecords.Read(it.records) }, lost) {
            kept.value = null
            readPayrunRecords(engine, reads, orgId, owners).also { if (it is PayrunRecords.Read) kept.value = Kept(owners, it.stored) }
        }
        val failed = payrunBookingsFailed(online, listOf(org.bookings, org.managerBookings, org.jobs), waitMs)
        // What [b] itself was made of: remembered payment runs or operatives make no figures.
        val operativesFailed = payrunReadsFailed(online, flowOf(listOf(b.operativesFailed)), waitMs)
        val settingsFailed = payrunReadsFailed(online, flowOf(listOf(b.settingsFailed)), waitMs)
        return combine(listOf(records, profiles(b), org.bookings, org.managerBookings, org.jobs, org.downloadStartUnanswered, failed, operativesFailed, settingsFailed)) { it.toList() }
            .mapLatest { values -> build(b, values, texts, periods, organization, subjects) }
    }

    private suspend fun build(
        b: PayData.Base, values: List<Any?>, texts: PayrunSnapshotTexts, periods: PayrunPeriods,
        organization: JsonObject, subjects: List<String>,
    ): PayrunSnapshotLoad {
        val records = values[0] as PayrunRecords? ?: return PayrunSnapshotLoad.Loading
        // A booking on a day no calendar has may be in the period or not: that list was not read (RULEBOOK §7, 1.190.0).
        val datesUnread = figures.datesUnread("bookings" to values[2] as Live?, "managerSiteBookings" to values[3] as Live?) ?: return PayrunSnapshotLoad.RulesUnavailable
        // Null: the server may still give them.
        val bookingsFailed = if (datesUnread) true else values[6] as Boolean?
        val operativesFailed = values[7] as Boolean?
        val settingsFailed = values[8] as Boolean?
        val failed = listOf(bookingsFailed, operativesFailed, settingsFailed)
        if (records !is PayrunRecords.Read || true in failed) return engine.payrunStopped(records, bookingsFailed, operativesFailed, settingsFailed)
        val stored = records.stored
        val profiles = values[1] as RosterPayProfiles
        val lists = values.subList(2, 5).map { it as Live? }
        if (profiles is RosterPayProfiles.RulesUnavailable || lists.any { it is Live.RulesUnavailable }) return PayrunSnapshotLoad.RulesUnavailable
        if (profiles is RosterPayProfiles.Loading || profiles is RosterPayProfiles.SwitchLoading || lists.any { it == null }) return PayrunSnapshotLoad.Loading
        if (profiles is RosterPayProfiles.Unavailable) {
            return engine.reportPayFailedMessage()?.let(PayrunSnapshotLoad::Stopped) ?: PayrunSnapshotLoad.RulesUnavailable
        }
        val (labour, site, jobs) = lists.map { it as Live.Rows }
        val bySubject = (profiles as? RosterPayProfiles.Read)?.bySubject
        // A change of employment type with no day: nobody can say how that person is paid, so there are no rows (1.190.0).
        val noPayType = builder.payTypeUnread(b.users, bySubject) ?: return PayrunSnapshotLoad.RulesUnavailable
        if (true in noPayType) {
            val names = b.users.filterIndexed { i, _ -> noPayType[i] }.map { engine.weeklyReportPersonName(it, null) ?: return PayrunSnapshotLoad.RulesUnavailable }
            return engine.reportReadsCheck(payFailedNames = names)?.message?.let(PayrunSnapshotLoad::Stopped) ?: PayrunSnapshotLoad.RulesUnavailable
        }
        val creator = b.organization.text("creatorUserId")
        // The users reader takes the organisation's leave defaults, as iOS (known issue #119).
        val leaveDefaults = organizationAnnualLeaveDefaultsMap(b.organization)
        val people = builder.people(b.users, bySubject, orgId, creator, leaveDefaults) ?: return PayrunSnapshotLoad.RulesUnavailable
        // The signed-in person as a roster row (iOS `userStore.displayUser`): their roster row, else their own users
        // document read the same way (a viewer the roster does not list yet still gets their links).
        val viewer = people.firstOrNull { it.text("id") == session.uid }
            ?: builder.people(listOf(session.user), bySubject, orgId, creator, leaveDefaults)?.singleOrNull()
            ?: return PayrunSnapshotLoad.RulesUnavailable
        val downloaded = engine.bookingsHeldFrom(listOf(labour, site), zone) ?: return PayrunSnapshotLoad.RulesUnavailable
        // Only bookings the server gave can say a sheet changed (iOS `PayInputsLoad.periodBookings`, `serverCoverage`).
        val fromServer = listOf(labour, site).all { it.serverAnswered && it.failedSources == 0 }
        val changes = builder.bookingChanges(
            stored.sheets, people, bySubject, b.organization, b.invoicing, labour.items, site.items, jobs.items, b.operatives,
            todayKey = b.today, nowMs = Instant.parse(b.nowIso).toEpochMilli(),
            bookingsLoadedFrom = downloaded.value?.takeIf { fromServer }?.ifEmpty { "all" },
        ) ?: return PayrunSnapshotLoad.RulesUnavailable
        // Nobody chose their employment type here: "Not set", never self-employed (RULEBOOK §8, 1.189.0).
        val noType = engine.idsWithoutType(session, b.users.map { it to builder.profileOf(it, bySubject) }) ?: return PayrunSnapshotLoad.RulesUnavailable
        val roster = people.map { if (it.text("id") in noType) JsonObject(it + ("employmentTypeNotChosen" to JsonPrimitive(true))) else it }
        val input = builder.input(organization, roster, viewer, subjects, changes.sheets, stored, labour.items, site.items, jobs.items, b.operatives, orgId)
            ?: return PayrunSnapshotLoad.RulesUnavailable
        return PayrunSnapshotLoad.Ready(
            PayrunSnapshot(texts, periods, b.today, input, changes.unreadPersonIds, downloaded.value,
                downloadUnanswered = values[5] as Boolean,
                bookingsAnswered = failed.all { it == false }, sheets = stored.sheets,
            ),
            offline = b.offline,
        )
    }

    /** The roster's pay profiles, everybody's while `privatePay` is on ([RosterPayOverlay], shared with Manage Users). */
    private fun profiles(b: PayData.Base): Flow<RosterPayProfiles> = overlay.profiles(b.users, b.organization).flatMapLatest { settled(b, it) }

    /**
     * [state] once the pay of everybody whose own company is another one is known ([RosterPayProfiles.Read.kept]): the ids the
     * server did not answer for among others are asked for alone, and login ids from before ([OwnPayProfile]). Pay that was refused
     * or could not be read stops the Snapshot as everybody's does, and is never "no pay".
     */
    private suspend fun settled(b: PayData.Base, state: RosterPayProfiles): Flow<RosterPayProfiles> {
        val kept = (state as? RosterPayProfiles.Read)?.kept ?: return flowOf(state)
        if (state.waiting) return flowOf(RosterPayProfiles.Loading)
        val visitors = b.users.filter { it.text("id") in kept }
        if (visitors.isEmpty()) return flowOf(state)
        val reader = OwnPayProfile(engine, listener, orgId)
        val waited = flow { emit(false); delay(waitMs); emit(true) }
        return combine(combine(visitors.map { reader.read(it, state) }) { it.toList() }, waited) { answers, over ->
            val pays = answers.filterNotNull()
            when {
                pays.size < answers.size -> RosterPayProfiles.RulesUnavailable
                pays.any { it.refused || it.failed || over && !it.loaded } -> RosterPayProfiles.Unavailable(offline = true)
                pays.any { !it.loaded } -> RosterPayProfiles.Loading
                else -> state.copy(bySubject = state.bySubject + pays.mapNotNull { it.profile }.associateBy { it.text("subjectId").orEmpty() })
            }
        }.distinctUntilChanged()
    }
}

/** The first organisation day every one of [lists] holds: `""` for every day, null while a download is not known. */
internal suspend fun RulebookEngine.bookingsHeldFrom(lists: List<Live.Rows>, timeZone: String): Answered<String>? {
    var from = ""
    for (rows in lists) {
        val window = rows.window ?: return Answered(null)
        val startMs = window.fromMs ?: continue
        from = maxOf(from, dayKeyInOrganizationZone(DailyOverviewInput.iso(startMs), timeZone) ?: return null)
    }
    return Answered(from)
}

/** One person as their timesheets are read: every id they go by and the name a failure is said with. */
internal data class PayrunSnapshotPerson(val id: String, val name: String, val userIds: List<String>)

/** Everyone on the roster (`personIdSet`, `weeklyReportPersonName`), as web's `loadPayrunSnapshotInputs`. Null: no answer. */
internal suspend fun RulebookEngine.payrunSnapshotPeople(people: List<JsonObject>): List<PayrunSnapshotPerson>? {
    val ids = personIdSets(people, people) ?: return null
    return people.mapIndexed { i, person ->
        PayrunSnapshotPerson(person.text("id") ?: return null, weeklyReportPersonName(person, null) ?: return null, ids[i].map(String::trim).filter(String::isNotEmpty))
    }
}

/** What the Snapshot could read. */
internal sealed interface PayrunRecords {
    class Read(val stored: PayrunSnapshotBuilder.Stored) : PayrunRecords

    /** Something could not be read: `reportReadsCheck`'s message, and what it was told ([names], [recordsFailed]). */
    data class Stopped(val message: String, val names: List<String>, val recordsFailed: Boolean) : PayrunRecords
    data object RulesUnavailable : PayrunRecords
}

/**
 * Why there is no Snapshot, from [records] and whether the bookings or jobs, the operatives, or the company's settings failed
 * ([payrunReadsFailed]): one message of `reportReadsCheck` that names all of it. While the server may still give them it
 * waits, so the message is whole.
 */
internal suspend fun RulebookEngine.payrunStopped(
    records: PayrunRecords, bookingsFailed: Boolean?, operativesFailed: Boolean? = false, settingsFailed: Boolean? = false,
): PayrunSnapshotLoad {
    val lacking = records as? PayrunRecords.Stopped
    if (records is PayrunRecords.RulesUnavailable) return PayrunSnapshotLoad.RulesUnavailable
    if (bookingsFailed == null || operativesFailed == null || settingsFailed == null) return PayrunSnapshotLoad.Loading
    if (!bookingsFailed && !operativesFailed && !settingsFailed) return lacking?.let { PayrunSnapshotLoad.Stopped(it.message) } ?: PayrunSnapshotLoad.RulesUnavailable
    val check = reportReadsCheck(
        timesheetsFailedNames = lacking?.names.orEmpty(), payrunRecordsFailed = lacking?.recordsFailed == true,
        bookingsFailed = bookingsFailed, operativesFailed = operativesFailed, settingsFailed = settingsFailed,
    )
    return check?.message?.let(PayrunSnapshotLoad::Stopped) ?: PayrunSnapshotLoad.RulesUnavailable
}

/**
 * Whether these rows are only what this phone remembers (RULEBOOK §7, "Loaded"): false once the server has answered them in
 * this session and not refused them since. After a failed or refused read (true) the last rows stay in the list
 * ([PlannedSourceStates.failed]). Null: the server has not said yet, and these are the phone's copy.
 */
internal val Live.Rows.readFailed: Boolean? get() = if (failedSources > 0) true else if (serverAnswered) false else null

/** Whether the bookings or the jobs ([lists]) are only this phone's own copy ([payrunReadsFailed]). */
internal fun payrunBookingsFailed(online: Flow<Boolean>, lists: List<Flow<Live?>>, waitMs: Long): Flow<Boolean?> =
    payrunReadsFailed(online, combine(lists) { all -> all.filterIsInstance<Live.Rows>().map { it.readFailed } }, waitMs)

/**
 * Whether one of [reads] ([Live.Rows.readFailed]) failed: true when a read did, when there is no connection ([online]) to
 * answer one still waiting, or when the server has not answered one within [waitMs]. Null while it still may; false once
 * it has answered them all.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun payrunReadsFailed(online: Flow<Boolean>, reads: Flow<List<Boolean?>>, waitMs: Long): Flow<Boolean?> =
    combine(online, reads) { on, failed ->
        when {
            true in failed -> true
            null in failed -> if (on) null else true
            else -> false
        }
    }.distinctUntilChanged().transformLatest { failed ->
        emit(failed)
        if (failed == null) {
            delay(waitMs)
            emit(true)
        }
    }

private enum class BookingSignal { Answered, Unanswered, Gone }

/**
 * True while the server is out of reach: the phone's connection is gone ([online]), a booking list it had answered is the
 * phone's copy again, or a list has waited [waitMs] for its first answer (Wi-Fi with no internet behind it, which neither
 * of the others notices). A connection that goes after such a wait turns it false and true again: one more loss.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun payrunSignalLost(online: Flow<Boolean>, bookings: Flow<Live?>, managerBookings: Flow<Live?>, waitMs: Long): Flow<Boolean> = flow {
    var waitedOut = false
    emitAll(combine(online, bookings, managerBookings) { on, labour, site ->
        val lists = listOf(labour, site).filterIsInstance<Live.Rows>()
        when {
            !on || lists.any { it.signalLost } -> BookingSignal.Gone
            lists.any { !it.serverAnswered } -> BookingSignal.Unanswered
            else -> BookingSignal.Answered
        }
    }.distinctUntilChanged().transformLatest { signal ->
        val again = waitedOut
        waitedOut = false
        when (signal) {
            BookingSignal.Answered -> emit(false)
            BookingSignal.Unanswered -> {
                emit(false)
                delay(waitMs)
                waitedOut = true
                emit(true)
            }
            BookingSignal.Gone -> {
                if (again) emit(false)
                emit(true)
            }
        }
    })
}

/** Each time this turns true, starting from [was] (null: not known, so a first true is no change). */
private fun Flow<Boolean>.losses(was: Boolean?): Flow<Unit> = flow {
    var before = was
    collect { now ->
        if (now && before == false) emit(Unit)
        before = now
    }
}

/**
 * The records while the page is open: [held] ones as they are, else [read] (null while it runs). When the signal goes
 * ([lost] turns true), also during a read, what was read before is not shown again: the server is asked anew, and with
 * no signal `reportReadsCheck` stops the page, as when it is opened offline. A page already stopped waits for Try again.
 */
internal fun payrunRecordsWhileOpen(held: PayrunRecords.Read?, lost: Flow<Boolean>, read: suspend () -> PayrunRecords): Flow<PayrunRecords?> = flow {
    coroutineScope {
        // Watched from before the first read. A signal already gone then is what that read meets; held records met none.
        val losses = lost.losses(was = if (held != null) false else null).buffer(Channel.CONFLATED).produceIn(this)
        var shown: PayrunRecords = held ?: run { emit(null); read() }
        emit(shown)
        for (loss in losses) {
            if (shown !is PayrunRecords.Read) continue
            emit(null)
            shown = read()
            emit(shown)
        }
    }
}

/**
 * The Snapshot's reads, all of them or none (web `loadPayrunSnapshotInputs`): the timesheets of everyone on the roster and
 * the six collections, from the server. `reportReadsCheck` decides whether they are enough and what to say when not.
 */
internal suspend fun readPayrunRecords(engine: RulebookEngine, reads: UserDeleteReads, organizationId: String, people: List<PayrunSnapshotPerson>): PayrunRecords = coroutineScope {
    val unavailable = PayrunRecords.RulesUnavailable
    val names = listOf(
        "OVERTIME_REQUESTS_COLLECTION", "OVERTIME_REVIEWS_COLLECTION", "OVERTIME_REPORTS_COLLECTION",
        "PAYE_CLAIM_REPORTS_COLLECTION", "PRICE_WORK_ITEMS_COLLECTION", "EXPENSE_ITEMS_COLLECTION",
    ).map { engine.textConstant(it) ?: return@coroutineScope unavailable }
    val sheets = async { readTimesheetsOf(engine, reads, organizationId, people.map { WeeklyReportTimesheetRead(it.id, it.userIds, limit = 0) }) }
    val found = names.map { async { reads.collection(organizationId, it) } }.awaitAll()
    // With a stored date no calendar has a record may be in the period or not: its collection was not read (1.190.0).
    val records = found.mapIndexed { i, rows -> rows?.takeUnless { engine.recordDatesOffCalendar(names[i], it) ?: return@coroutineScope unavailable } }
    val timesheets = sheets.await() ?: return@coroutineScope unavailable
    val nameOf = people.associate { it.id to it.name }
    val failedNames = timesheets.failedPersonIds.map(nameOf::getValue)
    val recordsFailed = records.any { it == null }
    val check = engine.reportReadsCheck(timesheetsFailedNames = failedNames, payrunRecordsFailed = recordsFailed) ?: return@coroutineScope unavailable
    val stopped = check.message?.let { PayrunRecords.Stopped(it, failedNames, recordsFailed) } ?: unavailable
    val read = records.map { it ?: return@coroutineScope stopped }
    if (!check.ready) return@coroutineScope stopped
    PayrunRecords.Read(PayrunSnapshotBuilder.Stored(
        sheets = timesheets.documents, overtimeRequests = read[0], overtimeReviews = read[1], overtimeReports = read[2],
        payeClaimReports = read[3], priceWork = read[4], expenses = read[5],
    ))
}
