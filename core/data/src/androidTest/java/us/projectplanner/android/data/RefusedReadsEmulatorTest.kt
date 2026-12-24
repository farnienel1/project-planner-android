package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.timesheetDocumentId

/**
 * A read under several ids of which **web's real security rules** refuse one (Firebase emulator, `firestore.rules` read in
 * place): with private pay on, a line manager may read their operative's timesheets but not those of an old login whose
 * people record is gone. The app's own [FirestorePlannedListener] must keep the operative's (web `queryIdsSkippingRefused`).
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

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("refused")
                r.organisation()
                pat = r.person("pat", "manager")
                sam = r.person("sam", "operative")
                rig = r
                r.seed("users", sam.uid, kotlinx.serialization.json.JsonObject(sam.document + rigObj("assignedManagerUserId" to pat.uid, "assignedManagerUserIds" to listOf(pat.uid))))
                r.seed("platformConfig", "app", rigObj("privatePayOrganizationIds" to listOf(r.org)))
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

    /** What is signed or paid from asks without it: the refusal stays a failed read, never a short list. */
    @Test fun withoutTheMarkTheWholeReadFails() {
        val rows = read(skipRefused = false) { it.failedSources > 0 }
        assertEquals(1, rows.failedSources)
        assertEquals(emptyList<String>(), rows.skipped)
    }
}
