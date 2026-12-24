package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.data.reminders.TimesheetSubmissionReminder
import us.projectplanner.android.rulebook.TimesheetSubmissionNotice
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.timesheetSubmissionNoticeId
import java.time.Instant

/**
 * "Submit your timesheet" ([TimesheetSubmissionReminder], parity A77) against **web's real security rules** on the Firebase
 * emulator (web's `firestore.rules` read in place, never copied), with the app's own reader and writer and the real rulebook:
 * an operative's own phone, with `enforcedReads`, `privatePay` and `operativeOwnLeave` on, reads their pay profile and writes
 * their own row once.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.TimesheetReminderRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class TimesheetReminderRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private val invoicing = rigObj(
            "paymentRunMode" to "date_ranges", "paymentRunDateRanges" to listOf(rigObj("startDay" to 1, "endDay" to 31)), "paymentDates" to listOf(20),
        )

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking { rig = WriterRulesRig("timesheetreminder").apply { organisation(); securitySwitchesOn() } }
        }
    }

    private object NoQueue : OutboxFile {
        override fun read(): String? = null
        override fun write(text: String) = Unit
        override fun keepAside(text: String) = Unit
    }

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    /** What [who]'s phone wrote, as the app follows it; null when it had nothing to write within ten seconds. */
    private suspend fun follow(who: WriterRulesRig.Person): NoticeReport? {
        val r = rig()
        val engine = TestEngine.engine
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val session = r.session(who)
        val done = CompletableDeferred<NoticeReport>()
        val notices = BookingLeaveNotices(
            engine, r.writer(who.db), FirestoreDocumentReader(who.db), NoticeRosterSource { error("the row is their own") }, DeferredLeaveNoticeQueue(NoQueue), scope,
        ) { who.uid }
        val reminder = TimesheetSubmissionReminder(
            engine, FirestorePlannedListener(who.db), session, flowOf(session.userDocument), flowOf(Live.Rows(listOf(rigObj("invoicing" to invoicing)), fromCache = false, failedSources = 0)),
            PlatformConfigRepository(who.db).configSnapshots("platformConfig/app"),
            { org, uid, inputs, trigger -> notices.rows(org, uid, inputs, trigger).also { done.complete(it) } },
            nowMs = { Instant.parse("2026-10-17T07:00:00Z").toEpochMilli() },
        )
        scope.launch { reminder.follow() }
        return try {
            runCatching { withTimeout(10_000) { done.await() } }.getOrNull()
        } finally {
            scope.cancel()
        }
    }

    private suspend fun stored(who: WriterRulesRig.Person): JsonObject? {
        val id = TestEngine.engine.timesheetSubmissionNoticeId(rig().org, TimesheetSubmissionNotice("2026-10-20", 0, "", ""), who.uid)
        // An operative may not read a row that is not there.
        return runCatching { rig().stored(who.db, "organizations/${rig().org}/notifications/$id") }.getOrNull()
    }

    @Test fun anOperativesPhoneWritesTheirOwnRowOnce() = runBlocking<Unit> {
        val r = rig()
        val ollie = r.person("ollie", "operative")
        r.seed("organizations/${r.org}/payProfiles", ollie.uid, rigObj("employmentType" to "self_employed"))
        assertEquals(NoticeReport(written = 1), follow(ollie))
        val row = stored(ollie)!!
        assertEquals(listOf("timesheet_submission_reminder", ollie.uid, r.org, "2026-10-20", "2026-10-20"), listOf("type", "userId", "organizationId", "relatedId", "dayKey").map { row.text(it) })
        assertFalse("nobody caused it, so the push reaches them", "actorUserId" in row)
        assertEquals("a second phone finds it there", NoticeReport(alreadyStored = 1), follow(ollie))
    }

    /** PAYE has no timesheet, so no reminder. The read of a login they had before (P495), which holds nothing, does not hold the answer back. */
    @Test fun aPayePersonWithAnOldLoginGetsNone() = runBlocking<Unit> {
        val r = rig()
        val pat = r.person("pat", "operative", extra = rigObj("formerUserIds" to listOf("pat-old-${r.run}")))
        r.seed("organizations/${r.org}/payProfiles", pat.uid, rigObj("employmentType" to "paye"))
        assertNull(follow(pat))
        assertNull(stored(pat))
    }
}
