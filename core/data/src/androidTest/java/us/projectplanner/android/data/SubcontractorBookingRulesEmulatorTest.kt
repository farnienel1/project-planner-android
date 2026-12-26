package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.parseJobs
import us.projectplanner.android.rulebook.parseSubcontractorBookings
import us.projectplanner.android.rulebook.subcontractorBookingUnknownMessage
import us.projectplanner.android.rulebook.text
import java.util.Date

/**
 * A new firm booking ([SubcontractorBookingSaver], parity A33) against **web's real security rules** on the Firebase
 * emulator, with the app's own writer and the real rulebook: `subcontractorBookings/{id}`'s create, a Custom day with
 * its start and finish (`customHoursBookingFields`, P220). Skipped (not failed) when the emulators are not running; how
 * to run it: `BookingWriteRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class SubcontractorBookingRulesEmulatorTest {
    companion object {
        /** 1 March 2027, a fortnight after the day booked: well outside the days a press reads. */
        private const val LATER_MS = 1_803_859_200_000L

        private var rig: WriterRulesRig? = null
        private lateinit var admin: WriterRulesRig.Person
        private lateinit var operative: WriterRulesRig.Person
        private lateinit var jobId: String
        private lateinit var job: JsonObject

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("firmbooking")
                r.organisation()
                admin = r.person("ada", "admin")
                operative = r.person("ollie", "operative")
                jobId = "J-${r.run}"
                val data = rigObj("name" to "Firm booking job", "status" to "active")
                r.seed("organizations/${r.org}/projects", jobId, data)
                job = TestEngine.engine.parseJobs(listOf(StoredDocument(jobId, data)), "projects", WriterRulesRig.ZONE)!!.single()
                rig = r
            }
        }
    }

    private suspend fun save(rig: WriterRulesRig, who: WriterRulesRig.Person, viewer: JsonObject, ids: List<String>, vararg days: SubcontractorBookingDay): SubcontractorSaveReport {
        val next = ArrayDeque(ids)
        val saver = SubcontractorBookingSaver(TestEngine.engine, rig.writer(who.db), MutableStateFlow(true), FirestoreSubcontractorBookingReads(TestEngine.engine, who.db), newId = { next.removeFirst() })
        return saver.save(rig.session(who), SubcontractorBookingRequest("firm-1", job, "projects", days.toList(), viewer, emptyList()))
    }

    @Test fun aCustomDayIsStoredWithItsStartAndFinish() = runBlocking<Unit> {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        val rig = rig!!
        val ids = listOf("FULL-${rig.run}", "CUSTOM-${rig.run}")
        val report = save(
            rig, admin, rig.viewer(admin), ids,
            SubcontractorBookingDay("2027-01-11", "FULL DAY"),
            SubcontractorBookingDay("2027-01-12", "CUSTOM", SubcontractorDayTimes("08:00", "14:15")),
        )
        assertEquals(BookingSaveOutcomeText.CONFIRMED, report.outcome.kind)
        val stored = ids.map { StoredDocument(it, rig.stored(admin.db, "organizations/${rig.org}/subcontractorBookings/$it")!!) }
        assertNull(stored[0].data.text("workStartTime"))
        assertEquals(listOf("CUSTOM_HOURS", "08:00", "14:15", "android"), listOf("timeSlot", "workStartTime", "workEndTime", "updatedFrom").map { stored[1].data.text(it) })
        // As the grid, the day list and Edit booking read it.
        val read = TestEngine.engine.parseSubcontractorBookings(stored, WriterRulesRig.ZONE)!!.single { it.text("id") == ids[1] }
        assertEquals("08:00" to "14:15", read.text("workStartTime") to read.text("workEndTime"))
    }

    /** A finish of 24:00 is stored as it is and read back as it is. */
    @Test fun aFinishAtMidnightIsStoredAndReadBack() = runBlocking<Unit> {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        val rig = rig!!
        val id = "MIDNIGHT-${rig.run}"
        val report = save(rig, admin, rig.viewer(admin), listOf(id), SubcontractorBookingDay("2027-01-14", "CUSTOM", SubcontractorDayTimes("16:00", "24:00")))
        assertEquals(BookingSaveOutcomeText.CONFIRMED, report.outcome.kind)
        val stored = StoredDocument(id, rig.stored(admin.db, "organizations/${rig.org}/subcontractorBookings/$id")!!)
        assertEquals("16:00" to "24:00", stored.data.text("workStartTime") to stored.data.text("workEndTime"))
        val read = TestEngine.engine.parseSubcontractorBookings(listOf(stored), WriterRulesRig.ZONE)!!.single()
        assertEquals("24:00", read.text("workEndTime"))
    }

    /** Point 65 (1.192.0), the server's own answers: an exact repeat is not booked again, and another day beside it is. */
    @Test fun theSameBookingIsMadeOnce() = runBlocking<Unit> {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        val rig = rig!!
        val (first, second) = SubcontractorBookingDay("2027-02-08", "FULL DAY") to SubcontractorBookingDay("2027-02-09", "FULL DAY")
        val ids = listOf("ONCE-${rig.run}", "TWICE-${rig.run}", "NEXT-${rig.run}")
        assertEquals(BookingSaveOutcomeText.CONFIRMED, save(rig, admin, rig.viewer(admin), ids.take(1), first).outcome.kind)
        val again = save(rig, admin, rig.viewer(admin), ids.slice(1..1), first)
        assertEquals(
            BookingSaveOutcomeText.NOT_SAVED to "This sub contractor is already booked on this job at these times.",
            (again.outcome as BookingSaveOutcome.Finished).text.let { it.kind to it.message },
        )
        val both = save(rig, admin, rig.viewer(admin), listOf(ids[1], ids[2]), first, second)
        assertEquals(BookingSaveOutcomeText.CONFIRMED to listOf("2027-02-08", "2027-02-09"), both.outcome.kind to both.keptDays)
        assertEquals(listOf(true, false, true), ids.map { rig.stored(admin.db, "organizations/${rig.org}/subcontractorBookings/$it") != null })
    }

    /** The answer is lost while the phone has no signal: the same press again, back online, is the same one booking. */
    @Test fun theSamePressAfterALostAnswerIsOneBooking() = runBlocking<Unit> {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        val rig = rig!!
        val again = pressAgainAfterALostAnswer(rig, "2027-02-15", "LOST-${rig.run}", "SECOND-${rig.run}") { }
        assertEquals(BookingSaveOutcomeText.CONFIRMED to null, again.outcome.kind to again.notKnown)
        admin.db.waitForPendingWrites().await()
        assertEquals(listOf("LOST-${rig.run}"), made(rig, "LOST", "SECOND"))
    }

    /** It did reach the server, and a colleague moved it to another week: the press still finds it, by its id, and does not put it back. */
    @Test fun aBookingMovedAfterALostAnswerIsFoundByItsId() = runBlocking<Unit> {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        val rig = rig!!
        val again = pressAgainAfterALostAnswer(rig, "2027-02-17", "MOVED-${rig.run}", "PUTBACK-${rig.run}") {
            admin.db.waitForPendingWrites().await()
            admin.db.document("organizations/${rig.org}/subcontractorBookings/MOVED-${rig.run}").update("date", Timestamp(Date(LATER_MS))).await()
            val there = (FirestoreSubcontractorBookingReads(TestEngine.engine, admin.db).between(rig.org, LATER_MS, LATER_MS + 1, emptyList()) as ServerRead.Found).value
            assertEquals("the move itself is seen", listOf("MOVED-${rig.run}"), there.map { it.document.id })
        }
        assertEquals(BookingSaveOutcomeText.CONFIRMED to null, again.outcome.kind to again.notKnown)
        assertEquals(listOf("MOVED-${rig.run}"), made(rig, "MOVED", "PUTBACK"))
    }

    /** Presses for [dayKey] with the signal gone after the look at the server, lets [meanwhile] happen, and presses again. */
    private suspend fun pressAgainAfterALostAnswer(rig: WriterRulesRig, dayKey: String, vararg ids: String, meanwhile: suspend () -> Unit): SubcontractorSaveReport {
        val session = rig.session(admin)
        val real = FirestoreSubcontractorBookingReads(TestEngine.engine, admin.db)
        var lost = true
        val reads = SubcontractorBookingReads { organizationId, fromMs, beforeMs, asked ->
            if (lost) ServerRead.Found(emptyList<ServerFirmBooking>()).also { admin.db.disableNetwork().await() } else real.between(organizationId, fromMs, beforeMs, asked)
        }
        val next = ArrayDeque(ids.toList())
        val saver = SubcontractorBookingSaver(TestEngine.engine, rig.writer(admin.db), MutableStateFlow(true), reads, newId = { next.removeFirst() })
        val request = SubcontractorBookingRequest("firm-1", job, "projects", listOf(SubcontractorBookingDay(dayKey, "FULL DAY")), rig.viewer(admin), emptyList())
        val first = try {
            saver.save(session, request)
        } finally {
            admin.db.enableNetwork().await()
        }
        assertEquals(TestEngine.engine.subcontractorBookingUnknownMessage(), first.notKnown)
        lost = false
        meanwhile()
        return saver.save(session, request)
    }

    /** The ids of this run's bookings on the server that begin with one of [names]. */
    private suspend fun made(rig: WriterRulesRig, vararg names: String): List<String> =
        (FirestoreSubcontractorBookingReads(TestEngine.engine, admin.db).between(rig.org, 0, 4_000_000_000_000, emptyList()) as ServerRead.Found).value
            .map { it.document.id }.filter { id -> id.endsWith(rig.run) && names.any(id::startsWith) }

    /** Times out of order write nothing, and an operative's phone that tries anyway is refused by the server. */
    @Test fun refusedTimesAndSomeoneWhoMayNotBookWriteNothing() = runBlocking<Unit> {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        val rig = rig!!
        val late = save(rig, admin, rig.viewer(admin), listOf("LATE-${rig.run}"), SubcontractorBookingDay("2027-01-13", "CUSTOM", SubcontractorDayTimes("14:15", "08:00")))
        assertEquals(BookingSaveOutcomeText.NOT_SAVED, late.outcome.kind)
        assertNull(rig.stored(admin.db, "organizations/${rig.org}/subcontractorBookings/LATE-${rig.run}"))
        // The app's own check is answered for the admin, so that the write is sent.
        val sent = save(rig, operative, rig.viewer(admin), listOf("OPS-${rig.run}"), SubcontractorBookingDay("2027-01-13", "CUSTOM", SubcontractorDayTimes("08:00", "14:15")))
        assertEquals(BookingSaveOutcomeText.NOT_SAVED, sent.outcome.kind)
        assertNull(rig.stored(admin.db, "organizations/${rig.org}/subcontractorBookings/OPS-${rig.run}"))
    }
}
