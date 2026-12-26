package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.timesheetDocumentId

/**
 * Starting an update to your own exported timesheet, whole, against **web's real security rules** on the Firebase emulator
 * (`tsRevCreate`: every copied field equal to the stored one, the server's `revisionCreatedAt`), as an operative with the
 * company's three security switches on. Skipped, not failed, when the emulators are not running; run it as
 * [OwnTimesheetSignRulesEmulatorTest] says.
 */
@RunWith(AndroidJUnit4::class)
class OwnTimesheetRevisionRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var sam: WriterRulesRig.Person
        private lateinit var ada: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("ownrevision")
                r.organisation()
                r.securitySwitchesOn()
                ada = r.person("ada", "admin")
                sam = r.person("sam", "operative")
                rig = r
            }
        }
    }

    private val engine get() = TestEngine.engine

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private fun path(id: String) = "organizations/${rig().org}/settings/$id"
    private suspend fun fields(id: String): Map<String, Any?>? = sam.db.document(path(id)).get().await().data
    private fun list(vararg rows: JsonElement) = JsonArray(rows.toList())

    private fun at(seconds: Long, nanos: Int = 0) = rigObj("__seconds" to seconds, "__nanos" to nanos)

    /** An exported sheet of [userId]'s from [day], with what a line manager left on it, times finer than a millisecond. */
    private suspend fun exported(userId: String, day: String, signedOff: Boolean = true): String {
        val id = engine.timesheetDocumentId(userId, day, WriterRulesRig.ZONE)!!
        val exportTimes = if (signedOff) rigObj("managerSignedAt" to at(1_796_100_000), "approvedAt" to at(1_796_100_000), "exportedAt" to at(1_796_200_000, 5_000)) else JsonObject(emptyMap())
        rig().seed("organizations/${rig().org}/settings", id, JsonObject(rigObj(
            "userId" to userId, "weekStartKey" to day, "managerNote" to "Thanks",
            "weekStart" to at(1_794_787_200), "weekEnd" to at(1_795_996_800, 123_456_000), "operativeSignedAt" to at(1_796_000_000),
            "operativeSignedByName" to "Sam Tester", "managerSignedByName" to "Pat Tester",
        ) + exportTimes + mapOf(
            "expenseEntries" to list(rigObj("id" to "e1", "title" to "Fuel", "amount" to 40)),
            "extraEntryReviews" to JsonObject(mapOf("e1" to rigObj("decision" to "declined", "reviewedAmount" to 40))),
            "payrollLineReviews" to JsonObject(mapOf("op-b1" to rigObj("decision" to "approved"))),
        )))
        return id
    }

    private suspend fun start(id: String): OwnRevisionOutcome =
        OwnTimesheetRevisions(engine, rig().writer(sam.db), OfflineGate(engine), MutableStateFlow(true), CoroutineScope(Dispatchers.Default + SupervisorJob())).start(rig().session(sam), id)

    @Test fun theUpdateIsAcceptedOnceAndOpenedAfter() = runBlocking<Unit> {
        rig()
        val id = exported(sam.uid, "2026-12-01")
        val before = fields(id)!!
        assertEquals(OwnRevisionOutcome.Open("${id}_rev1", created = true), start(id))
        val made = fields("${id}_rev1")!!
        for (copied in listOf("userId", "weekStart", "weekEnd", "weekStartKey", "expenseEntries", "extraEntryReviews", "payrollLineReviews")) assertEquals(copied, before[copied], made[copied])
        for (left in listOf("managerNote", "operativeSignedAt", "managerSignedAt", "exportedAt", "revisionDraft")) assertNull(left, made[left])
        assertEquals(listOf(id, id, sam.uid, "android"), listOf("revisionOf", "previousVersionId", "revisionCreatedBy", "updatedFrom").map(made::get))
        assertTrue("the server's time", made["revisionCreatedAt"] is Timestamp)
        assertEquals("the exported version is as it was", before, fields(id))
        assertEquals(OwnRevisionOutcome.Open("${id}_rev1", created = false), start(id))
    }

    @Test fun aSheetThatIsNotExportedGetsNone() = runBlocking<Unit> {
        rig()
        val id = exported(sam.uid, "2026-11-16", signedOff = false)
        assertTrue(start(id) is OwnRevisionOutcome.Refused)
        assertNull(fields("${id}_rev1"))
    }

    /**
     * A sheet filed under an id they went by before (`formerUserIds`) is theirs to correct; one under an id that is not linked
     * is refused. With private pay on, web's rules show them the old id's sheet when nobody goes by that id any more
     * (`callerFormerId`, 1.194.1), or while the staff list still has it with their email address (`canViewPayOfAsMember`).
     */
    @Test fun anOldLoginsSheetIsTheirsAndAnUnlinkedOneIsNot() = runBlocking<Unit> {
        rig()
        val old = "old-${sam.uid}"
        rig().seed("users", sam.uid, JsonObject(sam.document + rigObj("formerUserIds" to listOf(old))))
        rig().seed("organizations/${rig().org}/operatives", old, rigObj("fullName" to "Sam Tester", "email" to sam.document["email"]!!))
        val theirs = exported(old, "2026-12-01")
        assertEquals(OwnRevisionOutcome.Open("${theirs}_rev1", created = true), start(theirs))
        assertEquals(old, fields("${theirs}_rev1")!!["userId"])

        val other = "second-${sam.uid}"
        rig().seed("users", other, JsonObject(sam.document + rigObj("id" to other)))
        val notLinked = exported(other, "2026-12-01")
        assertTrue(start(notLinked) is OwnRevisionOutcome.Failed)
        assertNull(rig().stored(ada.db, path("${notLinked}_rev1")))
    }
}
