package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.SyncWriteTrigger

/**
 * A new record whose answer was lost (known issue #1493), against **web's real security rules** on the Firebase emulator with
 * the app's own writer. Firestore then sends the same write again. Extra leave days may be added but never changed, so the
 * rules refuse the second send; sending the same record twice here is that second send.
 *
 * Skipped (not failed) when the emulators are not running; how to run it: [DeadlineRulesEmulatorTest].
 */
@RunWith(AndroidJUnit4::class)
class LostAnswerRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var ada: WriterRulesRig.Person
        private lateinit var olly: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("lostanswer")
                r.organisation()
                r.securitySwitchesOn()
                ada = r.person("ada", "admin")
                olly = r.person("olly", "operative")
                rig = r
            }
        }
    }

    /** Asked first in every test: it skips the test before anybody of the company is named. */
    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private val list get() = "organizations/${rig().org}/annualLeaveAdjustments"

    private fun leaveDays(userId: String, days: Double) = rigObj(
        "userId" to userId, "days" to days, "reason" to "Carried over",
        "yearKey" to "${LocalDate.now(ZoneOffset.UTC).year}-01-01", "createdBy" to ada.uid,
    )

    private suspend fun add(id: String, fields: JsonObject): WriteResult = rig().writer(ada.db).create(
        "$list/$id", fields, ada.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true, serverTimeFields = listOf("createdAt"), wait = null,
    )

    @Test fun leaveDaysSentAgainAfterALostAnswerAreSavedOnce() = runBlocking<Unit> {
        rig()
        val id = UUID.randomUUID().toString().uppercase()
        assertEquals(WriteResult.Saved, add(id, leaveDays(olly.uid, 1.5)))
        assertEquals("the second send of the same days", WriteResult.Saved, add(id, leaveDays(olly.uid, 1.5)))

        val other = add(id, leaveDays(olly.uid, 2.0))
        assertEquals("$other", "permission-denied", (other as? WriteResult.Failed)?.code)
        val rows = ada.db.collection(list).whereEqualTo("userId", olly.uid).get().await().documents
        assertEquals("added once, as first sent", listOf(1.5), rows.map { it.getDouble("days") })
    }

    @Test fun leaveDaysTheRulesRefuseStayRefused() = runBlocking<Unit> {
        rig()
        val id = UUID.randomUUID().toString().uppercase()
        val own = add(id, leaveDays(ada.uid, 1.0))
        assertEquals("nobody gives themselves days: $own", "permission-denied", (own as? WriteResult.Failed)?.code)
        assertTrue("$id is not there", ada.db.collection(list).get().await().documents.none { it.id == id })
    }
}
