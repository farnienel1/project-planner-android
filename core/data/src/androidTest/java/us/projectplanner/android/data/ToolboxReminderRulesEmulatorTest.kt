package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.rulebook.healthSafetyDocumentIds
import java.util.UUID

/**
 * "Remind pending" with its notices, whole, against **web's real security rules** on the Firebase emulator (as
 * [ToolboxIssueRulesEmulatorTest], which says how to run it): the app's own [ToolboxReminderSender],
 * [BookingLeaveNotices] and writer with the real rulebook. Skipped (not failed) when the emulators are not running.
 */
@RunWith(AndroidJUnit4::class)
class ToolboxReminderRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var ada: WriterRulesRig.Person
        private lateinit var mia: WriterRulesRig.Person
        private lateinit var sam: WriterRulesRig.Person
        private lateinit var olly: WriterRulesRig.Person
        private lateinit var outsider: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("tbremind")
                r.organisation()
                r.organisation("${r.org}-other", "Another company")
                ada = r.person("ada", "admin")
                mia = r.person("mia", "manager")
                sam = r.person("sam", "operative")
                olly = r.person("olly", "operative")
                outsider = r.person("zoe", "admin", organizationId = "${r.org}-other")
                rig = r
            }
        }
    }

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private val engine get() = TestEngine.engine

    private object NoQueue : OutboxFile {
        override fun read(): String? = null
        override fun write(text: String) = Unit
        override fun keepAside(text: String) = Unit
    }

    private fun sender(who: WriterRulesRig.Person): ToolboxReminderSender {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val notices = BookingLeaveNotices(
            engine, rig().writer(who.db), FirestoreDocumentReader(who.db), NoticeRosterSource { rig().roster() }, DeferredLeaveNoticeQueue(NoQueue), scope,
        ) { who.uid }
        return ToolboxReminderSender(engine, rig().writer(who.db), MutableStateFlow(true), notices, scope)
    }

    private suspend fun documentId(jobId: String) = engine.healthSafetyDocumentIds(jobId, false)!!.first()

    private val time = mapOf("__seconds" to 1_765_800_000)

    /** A job of its own with one talk sent to Sam, Olly and Mia; Olly has signed it. */
    private suspend fun job(): String {
        val jobId = "tbr-${UUID.randomUUID()}"
        fun row(who: WriterRulesRig.Person, status: String) = mapOf("id" to "SIG-${who.uid}", "issueId" to "ISSUE-1", "userId" to who.uid, "status" to status)
        rig().seed("organizations/${rig().org}/settings", documentId(jobId), rigObj(
            "talks" to listOf(mapOf("id" to "up-1", "title" to "Our own talk", "source" to "uploaded")),
            "issues" to listOf(mapOf(
                "id" to "ISSUE-1", "projectId" to jobId, "talkId" to "up-1", "weekCommencing" to time, "issuedByUserId" to mia.uid, "issuedAt" to time,
                "recipientUserIds" to listOf(sam.uid, olly.uid, mia.uid), "status" to "awaiting",
            )),
            "signatures" to listOf(row(sam, "pending"), row(olly, "signed") + ("signedAt" to time), row(mia, "pending")),
        ))
        return jobId
    }

    private suspend fun stored(jobId: String): Map<String, Any?> =
        mia.db.document("organizations/${rig().org}/settings/${documentId(jobId)}").get().await().data!!

    private suspend fun allNotices(jobId: String): List<Map<String, Any?>> =
        ada.db.collection("organizations/${rig().org}/notifications").whereEqualTo("relatedId", jobId).get().await().documents.map { it.data.orEmpty() }

    @Suppress("UNCHECKED_CAST")
    @Test fun aLineManagerRemindsOnlyThePeopleStillToSign() = runBlocking<Unit> {
        rig()
        val jobId = job()
        val before = stored(jobId)
        val request = ToolboxRemindRequest(jobId, false, "ISSUE-1", rig().roster())
        assertEquals(ToolboxRemindOutcome.Sent(1), sender(mia).remind(rig().session(mia), request))

        val after = stored(jobId)
        assertEquals("the talk itself is untouched", listOf(before["issues"], before["talks"]), listOf(after["issues"], after["talks"]))
        val records = (after["signatureRecords"] as Map<String, Map<String, Any?>>).values
        assertEquals("the sender's own unsigned row is stamped too, never the signed one", setOf(sam.uid, mia.uid), records.map { it["userId"] }.toSet())
        records.forEach {
            assertEquals(setOf("id", "issueId", "userId", "reminderSentAt"), it.keys)
            assertTrue("reminderSentAt is a time", it["reminderSentAt"] is Timestamp)
        }
        assertTrue("every row that was there is there still", (after["signatures"] as List<Any?>).containsAll(before["signatures"] as List<Any?>))
        assertEquals(listOf(mia.uid, "android"), listOf(after["updatedBy"], after["updatedFrom"]))

        val notice = allNotices(jobId).single()
        assertEquals(listOf(sam.uid, mia.uid, "hs_toolbox_reminder", false), listOf(notice["userId"], notice["actorUserId"], notice["type"], notice["isRead"]))
        assertEquals("Our own talk is still awaiting your signature.", notice["message"])
        assertNotNull(notice["createdAt"])

        // Another press is another reminder, to the same one person.
        assertEquals(ToolboxRemindOutcome.Sent(1), sender(mia).remind(rig().session(mia), request))
        assertEquals(listOf(sam.uid, sam.uid), allNotices(jobId).map { it["userId"] })
    }

    @Test fun somebodyOfAnotherCompanyIsRefused() = runBlocking<Unit> {
        rig()
        val jobId = job()
        val before = stored(jobId)
        val session = rig().session(outsider).copy(organizationId = rig().org)
        val outcome = sender(outsider).remind(session, ToolboxRemindRequest(jobId, false, "ISSUE-1", rig().roster()))
        assertTrue(outcome.toString(), outcome is ToolboxRemindOutcome.Failed)
        assertEquals(before, stored(jobId))
        assertEquals(emptyList<Any>(), allNotices(jobId))
    }
}
