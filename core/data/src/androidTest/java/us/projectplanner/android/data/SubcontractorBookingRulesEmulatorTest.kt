package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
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
import us.projectplanner.android.rulebook.text

/**
 * A new firm booking ([SubcontractorBookingSaver], parity A33) against **web's real security rules** on the Firebase
 * emulator, with the app's own writer and the real rulebook: `subcontractorBookings/{id}`'s create, a Custom day with
 * its start and finish (`customHoursBookingFields`, P220). Skipped (not failed) when the emulators are not running; how
 * to run it: `BookingWriteRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class SubcontractorBookingRulesEmulatorTest {
    companion object {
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
        val saver = SubcontractorBookingSaver(TestEngine.engine, rig.writer(who.db), MutableStateFlow(true), newId = { next.removeFirst() })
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
