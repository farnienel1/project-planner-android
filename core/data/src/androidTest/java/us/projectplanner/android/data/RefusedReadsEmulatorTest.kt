package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.timesheetDocumentId

/**
 * A read under several ids of which **web's real security rules** refuse one (Firebase emulator, `firestore.rules` read in
 * place): with private pay on, a line manager may read their operative's timesheets but not those of an old login whose
 * people record is gone. The app's own [FirestorePlannedListener] must keep the operative's (web `queryIdsSkippingRefused`).
 * The operative has an old login (`formerUserIds`) and a second users document on the same email that is not linked, and
 * all three security switches are on, as in the owner's company.
 *
 * Skipped (not failed) when the emulators are not running; how to run it is in [TimesheetExportRulesEmulatorTest].
 */
@RunWith(AndroidJUnit4::class)
class RefusedReadsEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var pat: WriterRulesRig.Person
        private lateinit var sam: WriterRulesRig.Person
        private val gone get() = "gone-${rig!!.run}"
        private val old get() = "old-sam-${rig!!.run}"
        private val twin get() = "twin-sam-${rig!!.run}"

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("refused")
                r.organisation()
                pat = r.person("pat", "manager")
                sam = r.person("sam", "operative")
                rig = r
                r.seed("users", sam.uid, JsonObject(sam.document + rigObj("assignedManagerUserId" to pat.uid, "assignedManagerUserIds" to listOf(pat.uid), "formerUserIds" to listOf(old))))
                r.seed("users", twin, sam.document)
                r.seed("platformConfig", "app", JsonObject(listOf("enforcedReads", "privatePay", "operativeOwnLeave").associate { "${it}OrganizationIds" to JsonArray(listOf(JsonPrimitive(r.org))) }))
                r.seed("organizations/${r.org}/priceWorkItems", "pw-${r.run}", rigObj("userId" to sam.uid, "title" to "Tiling", "jobNumber" to "J-1"))
                for (id in listOf(sam.uid, gone)) r.seed(
                    "organizations/${r.org}/settings", TestEngine.engine.timesheetDocumentId(id, "2026-11-30", WriterRulesRig.ZONE)!!,
                    rigObj("userId" to id, "weekStartKey" to "2026-11-30", "weekEndKey" to "2026-12-06"),
                )
            }
        }
    }

    private fun read(skipRefused: Boolean, settled: (PlannedRows) -> Boolean): PlannedRows = runBlocking {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        val query = PlannedQuery.Where("settings", "userId", "in", listOf(sam.uid, gone), skipRefused)
        withTimeout(30_000) { FirestorePlannedListener(pat.db).listen(rig!!.org, listOf(query)).first(settled) }
    }

    @Test fun oneRefusedIdDoesNotTakeTheOthersOffTheList() {
        val rows = read(skipRefused = true) { !it.fromCache }
        assertEquals(listOf(TestEngine.engine.let { e -> runBlocking { e.timesheetDocumentId(sam.uid, "2026-11-30", WriterRulesRig.ZONE) } }), rows.documents.map { it.id })
        assertEquals(listOf(gone), rows.skipped)
        assertEquals(0, rows.failedSources)
    }

    /** The person's own pages read under every id they go by; the rules let an operative read their current one only. */
    private fun ownRows(queries: List<PlannedQuery>): PlannedRows = runBlocking {
        withTimeout(30_000) { FirestorePlannedListener(sam.db).listen(rig!!.org, queries).first { !it.fromCache || it.failedSources > 0 } }
    }

    @Test fun anOperativesOwnTimesheetsShowWhateverTheirOtherLoginsAreRefused() {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        val rows = ownRows(TeamTimesheetReads.own(sam.uid, listOf(sam.uid, old, twin)))
        assertEquals("a refused second login is no rows, never a page that could not load", 0, rows.failedSources)
        assertEquals(listOf(sam.uid), rows.documents.map { it.data.text("userId") })
        assertTrue("${rows.skipped}", twin in rows.skipped && sam.uid !in rows.skipped)
    }

    @Test fun anOperativesOwnPriceWorkShowsWhateverTheirOtherLoginsAreRefused() {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        val rows = ownRows(TeamTimesheetReads.underEveryId("priceWorkItems", listOf(sam.uid, old, twin, "operative-row")))
        assertEquals(0, rows.failedSources)
        assertEquals(listOf("pw-${rig!!.run}"), rows.documents.map { it.id })
        assertTrue("${rows.skipped}", twin in rows.skipped)
    }

    /** What is signed or paid from asks without it: the refusal stays a failed read, never a short list. */
    @Test fun withoutTheMarkTheWholeReadFails() {
        val rows = read(skipRefused = false) { it.failedSources > 0 }
        assertEquals(1, rows.failedSources)
        assertEquals(emptyList<String>(), rows.skipped)
    }
}
