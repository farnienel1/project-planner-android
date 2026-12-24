package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.timesheetDocumentId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * A read under several ids of which **web's real security rules** refuse one (Firebase emulator, `firestore.rules` read in
 * place): with private pay on, a line manager may read their operative's timesheets but not those of an old login whose
 * people record is gone. The app's own [FirestorePlannedListener] must keep the operative's (web `queryIdsSkippingRefused`).
 * The operative has an old login (`formerUserIds`), and all three security switches are on, as in the owner's company. What
 * the operative reads themself is `OperativeSheetReadsEmulatorTest`.
 *
 * Skipped (not failed) when the emulators are not running; how to run it is in [TimesheetExportRulesEmulatorTest].
 */
@RunWith(AndroidJUnit4::class)
class RefusedReadsEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var pat: WriterRulesRig.Person
        private lateinit var sam: WriterRulesRig.Person
        private lateinit var late: WriterRulesRig.Person
        private val gone get() = "gone-${rig!!.run}"
        private val old get() = "old-sam-${rig!!.run}"

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("refused")
                r.organisation()
                pat = r.person("pat", "manager")
                sam = r.person("sam", "operative")
                late = r.person("late", "operative")
                rig = r
                r.seed("users", sam.uid, JsonObject(sam.document + rigObj("assignedManagerUserId" to pat.uid, "assignedManagerUserIds" to listOf(pat.uid), "formerUserIds" to listOf(old))))
                r.seed("platformConfig", "app", JsonObject(listOf("enforcedReads", "privatePay", "operativeOwnLeave").associate { "${it}OrganizationIds" to JsonArray(listOf(JsonPrimitive(r.org))) }))
                for (id in listOf(sam.uid, gone, late.uid)) r.seed(
                    "organizations/${r.org}/settings", TestEngine.engine.timesheetDocumentId(id, "2026-11-30", WriterRulesRig.ZONE)!!,
                    rigObj("userId" to id, "weekStartKey" to "2026-11-30", "weekEndKey" to "2026-12-06"),
                )
            }
        }
    }

    private fun read(skipRefused: Boolean, settled: (PlannedRows) -> Boolean): PlannedRows = runBlocking {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        val query = PlannedQuery.Where("settings", "userId", "in", listOf(sam.uid, old, gone), skipRefused = skipRefused)
        withTimeout(30_000) { FirestorePlannedListener(pat.db).listen(rig!!.org, listOf(query)).first(settled) }
    }

    @Test fun oneRefusedIdDoesNotTakeTheOthersOffTheList() {
        val rows = read(skipRefused = true) { !it.fromCache }
        assertEquals(listOf(TestEngine.engine.let { e -> runBlocking { e.timesheetDocumentId(sam.uid, "2026-11-30", WriterRulesRig.ZONE) } }), rows.documents.map { it.id })
        assertEquals(listOf(old, gone), rows.skipped)
        assertEquals(0, rows.failedSources)
    }

    /** What is signed or paid from asks without it: the refusal stays a failed read, never a short list. */
    @Test fun withoutTheMarkTheWholeReadFails() {
        val rows = read(skipRefused = false) { it.failedSources > 0 }
        assertEquals(1, rows.failedSources)
        assertEquals(emptyList<String>(), rows.skipped)
    }

    /**
     * Retry ([ReadRetries]): a read that failed is asked for again at once and its answer waited for. The rules refuse Pat
     * Late's timesheets until Late is on Pat's team; the wait after a few failures is far longer than this test allows.
     */
    @Test fun retryAsksAFailedReadAgainAndWaitsForItsAnswer() = runBlocking {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        val r = rig!!
        val retries = ReadRetries()
        val query = PlannedQuery.Where("settings", "userId", "in", listOf(late.uid))
        val seen = MutableStateFlow<PlannedRows?>(null)
        val reading = launch(Dispatchers.Default) { FirestorePlannedListener(pat.db, retries = retries).listen(r.org, listOf(query)).collect { seen.value = it } }
        withTimeout(30_000) { seen.first { it != null && it.failedSources > 0 } }
        // Past the first waits (2 s, 4 s, 8 s): the next one by itself is 16 s away.
        delay(15_000)
        assertEquals(1, seen.value?.failedSources)
        r.seed("users", late.uid, JsonObject(late.document + rigObj("assignedManagerUserId" to pat.uid, "assignedManagerUserIds" to listOf(pat.uid))))
        retries.askAndWait()
        val rows = withTimeout(2_000) { seen.first { it != null && it.failedSources == 0 } }!!
        reading.cancel()
        assertEquals(listOf(TestEngine.engine.timesheetDocumentId(late.uid, "2026-11-30", WriterRulesRig.ZONE)), rows.documents.map { it.id })
    }
}
