package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import java.time.Instant

/**
 * The "Your figures" card's reads and waits (parity A18, iOS `MyProfileFiguresCard`): the `privatePay` switch, the pay
 * record, the adjustments, the bank holidays' few seconds, this week's bookings and "try again". The rulebook's answers
 * are canned ([CannedFiguresEngine]); the reads are a listener the test answers.
 */
class MyProfileFiguresDataTest {
    private val now = Instant.parse("2026-12-09T09:00:41Z").toEpochMilli()
    private val session = Session("u1", "ann@test.example", "org-1", "TEST", "Europe/London", "operative", JsonObject(emptyMap()), JsonObject(emptyMap()))
    private val monday = DownloadStart.From(Instant.parse("2026-12-07T00:00:00Z").toEpochMilli())
    private val today = DownloadStart.From(Instant.parse("2026-12-09T00:00:00Z").toEpochMilli())

    private fun rows(vararg items: JsonObject, window: DownloadStart.From? = null): Live =
        Live.Rows(items.toList(), fromCache = false, failedSources = 0, window = window)

    private fun server(vararg docs: StoredDocument) = PlannedRows(docs.toList(), fromCache = false, failedSources = 0)
    private fun cacheOnly(vararg docs: StoredDocument) = PlannedRows(docs.toList(), fromCache = true, failedSources = 0)

    private inner class Rig(scope: CoroutineScope, val engine: CannedFiguresEngine = CannedFiguresEngine()) {
        val listener = FiguresListener()
        val config = MutableStateFlow<PlatformConfigSnapshot?>(null)
        val holidays = MutableStateFlow(BankHolidayYears(loaded = mapOf(2025 to emptyList(), 2026 to emptyList())))
        var holidayWatches = 0
        val bookings = MutableStateFlow<Live?>(rows(window = monday))
        val managerBookings = MutableStateFlow<Live?>(rows(window = monday))
        val leave = MutableStateFlow<Live?>(rows())
        val tasks = MutableStateFlow<Live?>(rows())
        val operatives = MutableStateFlow(rows())
        val needed = mutableListOf<List<String>>()
        val downloadUnanswered = MutableStateFlow(false)
        var downloadRetries = 0
        val data = MyProfileFiguresData(
            engine = engine,
            lists = MyProfileFiguresLists(
                users = MutableStateFlow(rows(figuresObj("id" to "u1", "email" to "ann@test.example"))),
                operatives = operatives,
                managers = MutableStateFlow(rows()),
                leave = leave,
                tasks = tasks,
                bookings = bookings,
                managerBookings = managerBookings,
                downloadUnanswered = downloadUnanswered,
            ),
            listener = listener,
            session = session,
            watchHolidays = { _, _ -> holidayWatches++; holidays },
            platformConfig = config.filterNotNull(),
            need = { needed += it },
            scope = scope,
            retryDownload = { downloadRetries++ },
            nowMs = { now },
        )
        val state: StateFlow<MyProfileFiguresState?> = data.state.stateIn(scope, SharingStarted.Eagerly, null)

        /** Everything answered from the server: switch off, no adjustments, the organisation document. */
        fun answerAll() {
            config.value = PlatformConfigSnapshot(figuresObj("privatePay" to false), fromCache = false, failed = false)
            listener.adjustments.value = server()
            listener.organization.value = server(StoredDocument("org-1", figuresObj("name" to "Test")))
        }
    }

    private fun TestScope.rig(engine: CannedFiguresEngine = CannedFiguresEngine()) = Rig(backgroundScope, engine)

    /** Known issue #1227: a list this phone never read is not 0 hours, 0 tasks or a whole allowance left. */
    @Test fun eachListThatWasNotReadIsNamed() = runTest {
        val r = rig()
        r.leave.value = Live.Rows(emptyList(), fromCache = true, failedSources = 0)
        r.tasks.value = Live.Rows(emptyList(), fromCache = true, failedSources = 1)
        r.managerBookings.value = Live.Rows(emptyList(), fromCache = true, failedSources = 0, window = monday)
        r.answerAll()
        runCurrent()
        assertEquals(MyProfileFiguresState.Unread(leave = NotRead.WAITING, hours = NotRead.WAITING, tasks = NotRead.FAILED), (r.state.value as MyProfileFiguresState.Ready).unread)
        r.leave.value = rows()
        r.tasks.value = rows()
        r.managerBookings.value = rows(window = monday)
        runCurrent()
        assertEquals(MyProfileFiguresState.Unread(), (r.state.value as MyProfileFiguresState.Ready).unread)
    }

    /** Their qualifications are on the operatives list: one that failed or never came is not "None". */
    @Test fun qualificationsAreNotNoneWhileTheirListWasNotRead() = runTest {
        val r = rig()
        r.operatives.value = Live.Rows(emptyList(), fromCache = true, failedSources = 1)
        r.answerAll()
        runCurrent()
        assertEquals(MyProfileFiguresState.Unread(qualifications = NotRead.FAILED), (r.state.value as MyProfileFiguresState.Ready).unread)
        r.operatives.value = rows()
        runCurrent()
        assertEquals(MyProfileFiguresState.Unread(), (r.state.value as MyProfileFiguresState.Ready).unread)
    }

    /** Leave comes from several queries: with one of them silent the days taken were too few, and the allowance left too many. */
    @Test fun leaveIsNotCountedWhileOneOfItsReadsIsSilent() = runTest {
        val r = rig()
        r.leave.value = r.leave.value!!.let { (it as Live.Rows).copy(items = listOf(figuresObj("id" to "l1")), fromCache = true, serverAnswered = false, everySourceSpoke = false) }
        r.answerAll()
        runCurrent()
        assertEquals(NotRead.WAITING, (r.state.value as MyProfileFiguresState.Ready).unread.leave)
    }

    /** So do an operative's bookings and tasks (known issue #1679): a part of the week was shown as all of it, then grew. */
    @Test fun hoursAndTasksAreNotCountedWhileOneOfTheirReadsIsSilent() = runTest {
        val r = rig()
        val part = listOf(figuresObj("id" to "one"))
        val bookings = r.bookings.value as Live.Rows
        r.bookings.value = bookings.copy(items = part, fromCache = true, serverAnswered = false, everySourceSpoke = false)
        r.tasks.value = Live.Rows(part, fromCache = true, failedSources = 0, everySourceSpoke = false)
        r.answerAll()
        runCurrent()
        assertEquals(MyProfileFiguresState.Unread(hours = NotRead.WAITING, tasks = NotRead.WAITING), (r.state.value as MyProfileFiguresState.Ready).unread)
        // All of them spoke, if only from this phone's copy: the figures stand, also without a signal.
        r.bookings.value = bookings.copy(items = part, fromCache = true, serverAnswered = false)
        r.tasks.value = Live.Rows(part, fromCache = true, failedSources = 0)
        runCurrent()
        assertEquals(MyProfileFiguresState.Unread(), (r.state.value as MyProfileFiguresState.Ready).unread)
    }

    @Test fun answersOnceEverythingIsRead() = runTest {
        val r = rig()
        r.answerAll()
        runCurrent()
        assertTrue(r.state.value is MyProfileFiguresState.Ready)
    }

    /** As the iPhone and the website: a switch that has not answered in time counts as off, until it does answer (#97). */
    @Test fun aCacheOnlyNoSwitchWaitsThenCountsAsOffThenTheServersAnswerCounts() = runTest {
        val r = rig()
        r.answerAll()
        r.config.value = PlatformConfigSnapshot(null, fromCache = true, failed = false)
        runCurrent()
        assertEquals("a cache miss is not off", MyProfileFiguresState.Loading, r.state.value)
        advanceTimeBy(5_001)
        runCurrent()
        assertTrue("after 5 s the figures from the users document", r.state.value is MyProfileFiguresState.Ready)
        assertEquals("no pay record is asked about", null, r.engine.asked["annualLeaveEmploymentInput"])
        r.listener.document("organizations/org-1/payProfiles/u1").value = server(StoredDocument("u1", figuresObj("employmentType" to "self_employed")))
        r.config.value = PlatformConfigSnapshot(figuresObj("privatePay" to true), fromCache = false, failed = false)
        runCurrent()
        assertTrue("the server's answer replaces it", r.state.value is MyProfileFiguresState.Ready)
        val asked = r.engine.asked.getValue("annualLeaveEmploymentInput").last()[0] as JsonObject
        assertEquals("with the pay record read", figuresJson(true), asked["payProfileRead"])
    }

    @Test fun aCacheOnlyPayRecordWaits() = runTest {
        val r = rig()
        r.answerAll()
        r.config.value = PlatformConfigSnapshot(figuresObj("privatePay" to true), fromCache = false, failed = false)
        val path = "organizations/org-1/payProfiles/u1"
        r.listener.document(path).value = cacheOnly()
        runCurrent()
        assertEquals("the phone's cache alone is not \"no pay record\"", MyProfileFiguresState.Loading, r.state.value)
        r.listener.document(path).value = server(StoredDocument("u1", figuresObj("employmentType" to "self_employed")))
        runCurrent()
        assertTrue(r.state.value is MyProfileFiguresState.Ready)
        val asked = r.engine.asked.getValue("annualLeaveEmploymentInput").last()[0] as JsonObject
        assertEquals(figuresJson(true), asked["payProfileRead"])
    }

    @Test fun aCacheOnlyEmptyAdjustmentsAnswerCountsAsFailedAfterTheWait() = runTest {
        val r = rig()
        r.answerAll()
        r.listener.adjustments.value = cacheOnly()
        runCurrent()
        assertEquals(MyProfileFiguresState.Loading, r.state.value)
        advanceTimeBy(5_001)
        runCurrent()
        assertEquals(MyProfileFiguresState.NotShown, r.state.value)
        assertEquals(
            listOf<PlannedQuery>(PlannedQuery.Where("annualLeaveAdjustments", "userId", "==", listOf("u1"))),
            r.listener.queries.last(),
        )
    }

    @Test fun theBankHolidaysAreWaitedForAFewSeconds() = runTest {
        val r = rig()
        r.answerAll()
        r.holidays.value = BankHolidayYears(loaded = mapOf(2026 to emptyList()))
        runCurrent()
        assertEquals("2025 still loading", MyProfileFiguresState.Loading, r.state.value)
        advanceTimeBy(5_001)
        runCurrent()
        assertTrue("after 5 s the figures use what loaded", r.state.value is MyProfileFiguresState.Ready)
    }

    @Test fun thisWeeksMondayIsAskedForAndWaitedFor() = runTest {
        val r = rig()
        r.bookings.value = rows(window = today)
        r.answerAll()
        runCurrent()
        assertEquals("Monday is asked for before any figures", listOf("2026-12-07"), r.needed.first())
        assertEquals("a download from today would count too few hours", MyProfileFiguresState.Loading, r.state.value)
        r.bookings.value = rows(window = monday)
        runCurrent()
        assertTrue(r.state.value is MyProfileFiguresState.Ready)
    }

    /**
     * Known issue #97 a: the download could not move back to Monday (no `bookingLoadStart` answer): "try again", which
     * asks the session's download again, then the figures once it reaches Monday.
     */
    @Test fun aDownloadThatCouldNotMoveBackSaysSoAndTryAgainAsksTheDownloadAgain() = runTest {
        val r = rig()
        r.bookings.value = rows(window = today)
        r.answerAll()
        runCurrent()
        assertEquals(MyProfileFiguresState.Loading, r.state.value)
        r.downloadUnanswered.value = true
        runCurrent()
        assertEquals("never loading for ever", MyProfileFiguresState.RulesUnavailable, r.state.value)

        r.data.retry()
        runCurrent()
        assertEquals("try again asks where the download starts again", 1, r.downloadRetries)
        r.downloadUnanswered.value = false
        r.bookings.value = rows(window = monday)
        runCurrent()
        assertTrue(r.state.value is MyProfileFiguresState.Ready)
    }

    /**
     * Known issue #97 b: no answer for this week's Monday is "try again", and try again asks the rulebook for the Monday
     * again and the download for it, not only at the organisation's next midnight.
     */
    @Test fun noAnswerForMondayIsTryAgainAndTryAgainAsksForMondayAgain() = runTest {
        val engine = CannedFiguresEngine().apply { missing += "organizationWeekDayKeys" }
        val r = rig(engine)
        r.answerAll()
        runCurrent()
        assertEquals(MyProfileFiguresState.RulesUnavailable, r.state.value)
        assertTrue("no Monday, nothing asked for", r.needed.isEmpty())
        val weeksAsked = engine.asked.getValue("organizationWeekDayKeys").size

        engine.missing.clear()
        r.data.retry()
        runCurrent()
        assertTrue("the Monday is asked again at once", engine.asked.getValue("organizationWeekDayKeys").size > weeksAsked)
        assertEquals(listOf("2026-12-07"), r.needed.last())
        assertTrue(r.state.value is MyProfileFiguresState.Ready)
    }

    @Test fun tryAgainReadsAgain() = runTest {
        val engine = CannedFiguresEngine().apply {
            missing += "ANNUAL_LEAVE_ADJUSTMENTS_COLLECTION"
            missing += "payProfilePath"
        }
        val r = rig(engine)
        r.answerAll()
        r.config.value = PlatformConfigSnapshot(figuresObj("privatePay" to true), fromCache = false, failed = false)
        r.holidays.value = BankHolidayYears(rulesUnavailable = true)
        runCurrent()
        assertEquals(MyProfileFiguresState.RulesUnavailable, r.state.value)
        val watches = r.holidayWatches

        engine.missing.clear()
        r.holidays.value = BankHolidayYears(loaded = mapOf(2025 to emptyList(), 2026 to emptyList()))
        r.listener.document("organizations/org-1/payProfiles/u1").value = server()
        r.listener.document("organizations/org-1/payProfiles/old-u1").value = server()
        r.data.retry()
        runCurrent()
        assertTrue("the reads are made again, not just the answers held", r.state.value is MyProfileFiguresState.Ready)
        assertTrue("the bank holidays are asked for again", r.holidayWatches > watches)
        assertEquals(2, engine.asked.getValue("ANNUAL_LEAVE_ADJUSTMENTS_COLLECTION").size)
    }
}
