package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/** The timesheet submission reminder (TimesheetReminderRules.kt, RULEBOOK §13, known issue #156) from the real packed rulebook. */
@RunWith(AndroidJUnit4::class)
class TimesheetReminderRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private val halfMonth = """{"paymentRunMode":"date_ranges","paymentRunDateRanges":[{"startDay":1,"endDay":15},{"startDay":16,"endDay":31}],"paymentDates":[20,5]}"""

    /** Web `canonical.test.ts` "timesheet submission notices": three days before payment, 08:00 on the organisation's clock. */
    @Test fun aReminderIsDueFromEightOClockThreeDaysBeforePayment() = runTest {
        val invoicing = engine.parseInvoicing(objOf(halfMonth))!!
        suspend fun due(iso: String) = engine.dueTimesheetSubmissionNotices(invoicing, iso, zone)!!.filter { it.paymentDayKey == "2026-10-20" }
        assertEquals("07:59 in London", emptyList<TimesheetSubmissionNotice>(), due("2026-10-17T06:59:00Z"))
        val notice = due("2026-10-17T07:00:00Z").single()
        assertEquals("Timesheets need to be submitted by close of play on the 19th for payment on the 20th.", notice.message)
        assertEquals(engine.textConstant("TIMESHEET_SUBMISSION_NOTICE_TITLE"), notice.title)
        assertEquals("timesheet_submission_reminder", engine.textConstant("TIMESHEET_SUBMISSION_NOTICE_TYPE"))
        // 1.200.0: due until the deadline it names, never after it.
        assertEquals("the evening before payment", 1, due("2026-10-19T15:00:00Z").size)
        assertEquals("on the payday itself it would name a deadline that has passed", emptyList<TimesheetSubmissionNotice>(), due("2026-10-20T08:00:00Z"))
        // No settings stored: the defaults, never no answer.
        assertNotNull(engine.dueTimesheetSubmissionNotices(engine.parseInvoicing(null)!!, "2026-10-17T07:00:00Z", zone))
    }

    @Test fun oneRowIdForOnePersonAndPayment() = runTest {
        val notice = TimesheetSubmissionNotice("2026-10-20", 0, "t", "m")
        val id = engine.timesheetSubmissionNoticeId("org1", notice, "ollie")!!
        assertEquals("the same on every phone", id, engine.timesheetSubmissionNoticeId("org1", notice.copy(title = "other"), "ollie"))
        assertEquals("an upper-case id", id.uppercase(), id)
        for (other in listOf(
            engine.timesheetSubmissionNoticeId("org2", notice, "ollie"), engine.timesheetSubmissionNoticeId("org1", notice, "mia"),
            engine.timesheetSubmissionNoticeId("org1", notice.copy(runIndex = 1), "ollie"), engine.timesheetSubmissionNoticeId("org1", notice.copy(paymentDayKey = "2026-11-05"), "ollie"),
        )) assertNotEquals(id, other)
    }

    /** RULEBOOK §8: PAYE has no timesheet, and nor has somebody who has left. */
    @Test fun whoHasTimesheets() = runTest {
        val now = Instant.parse("2026-10-17T07:00:00Z").toEpochMilli()
        suspend fun takesPart(row: String) = engine.timesheetParticipant(objOf(row), now, zone)
        assertEquals(true, takesPart("""{"id":"ollie","email":"o@example.test","name":"Ollie","isActive":true,"employmentType":"self_employed"}"""))
        assertEquals(false, takesPart("""{"id":"pat","email":"p@example.test","name":"Pat","isActive":true,"employmentType":"paye"}"""))
        assertEquals(false, takesPart("""{"id":"gone","email":"g@example.test","name":"Gone","isActive":false,"employmentType":"self_employed"}"""))
    }

    @Test fun aSwitchStopsThePushAndNeverTheLine() = runTest {
        val type = engine.textConstant("TIMESHEET_SUBMISSION_NOTICE_TYPE")!!
        assertEquals(true, engine.notificationShowsInInbox(objOf("""{"timesheetSubmissionReminder":false}"""), type))
        assertEquals(true, engine.notificationShowsInInbox(null, type))
        assertEquals("the server pushes it, so the phone sets no alert", true, engine.notificationDeliversDevicePush(type))
    }
}
