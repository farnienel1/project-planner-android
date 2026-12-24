package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.DocumentCreatePayload
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.OutboxOperation
import us.projectplanner.android.data.offline.OutboxReplayer
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.offline.QueuedLeaveAnswer
import us.projectplanner.android.rulebook.CreateDocumentAnswer
import us.projectplanner.android.rulebook.holidayRequestCreateDocument
import java.util.UUID

/**
 * A leave request made without a signal, sent and taken back against web's own `firestore.rules` (known issue #382), with
 * the real rulebook: a request whose reply was lost is not written over its approval, and one that may be stored is
 * looked up before it is dropped. Skipped without the Firebase emulators ([WriterRulesRig]).
 */
@RunWith(AndroidJUnit4::class)
class LeaveQueueRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var admin: WriterRulesRig.Person
        private lateinit var operative: WriterRulesRig.Person
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("leavequeue")
                r.organisation()
                admin = r.person("ada", "admin")
                operative = r.person("ollie", "operative")
                rig = r
            }
        }

        @AfterClass @JvmStatic
        fun tearDown() = scope.cancel()
    }

    /** Before anything else: without the emulators nobody is set up, and a test that names a person first would fail, not skip. */
    @Before fun onlyWithTheEmulators() {
        rig()
    }

    private val engine get() = TestEngine.engine

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private fun path(id: String) = "organizations/${rig().org}/holidayBookings/$id"

    /** [who]'s own request for one day, as [LeaveRequester] queues it (`holidayRequestCreateDocument`). */
    private suspend fun request(who: WriterRulesRig.Person, id: String): OutboxEntry {
        val answer = engine.holidayRequestCreateDocument(rigObj(
            "id" to id, "organizationId" to rig().org, "userId" to who.uid, "startDayKey" to "2027-01-11", "endDayKey" to "2027-01-11",
            "timeZone" to WriterRulesRig.ZONE, "timeSlot" to "FULL DAY", "status" to "pending", "createdAtMs" to System.currentTimeMillis(),
        ))
        val document = (answer as? CreateDocumentAnswer.Ok)?.document ?: error("no request document: $answer")
        val payload = checkNotNull(DocumentCreatePayload.of(path(id), document))
        return OutboxEntry(
            UUID.randomUUID().toString(), "annual_leave.request", OutboxOperation.LEAVE_CREATE, rig().org, who.uid, id,
            Json { encodeDefaults = true }.encodeToJsonElement(payload) as JsonObject, System.currentTimeMillis(),
        )
    }

    private fun replayer(who: WriterRulesRig.Person, outbox: OutboxStore) = OutboxReplayer(outbox, rig().writer(who.db), engine, scope)

    private fun newId() = UUID.randomUUID().toString().uppercase()

    @Test fun aRequestSentTwiceIsNotWrittenOverItsApproval() = runBlocking<Unit> {
        val id = newId()
        val entry = request(operative, id)
        val outbox = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.IO)
        outbox.enqueue(entry)
        assertEquals(1, replayer(operative, outbox).replay(operative.uid).synced)
        rig().seed("organizations/${rig().org}/holidayBookings", id, rigObj("id" to id, "userId" to operative.uid, "status" to "approved", "approvedByUserId" to admin.uid))
        outbox.enqueue(entry)
        val report = replayer(operative, outbox).replay(operative.uid)
        assertEquals("$report", 1, report.synced)
        assertEquals("$report", 0, report.refused)
        assertEquals("approved", admin.db.document(path(id)).get().await().getString("status"))
    }

    @Test fun aRequestThatNeverLeftThePhoneIsTakenBackAndNeverSent() = runBlocking<Unit> {
        val id = newId()
        val outbox = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.IO)
        outbox.enqueue(request(operative, id))
        val replayer = replayer(operative, outbox)
        assertEquals(QueuedLeaveAnswer.TAKEN_BACK, replayer.takeBack(rig().org, operative.uid, id, path(id)))
        assertEquals(0, replayer.replay(operative.uid).synced)
        assertFalse(admin.db.document(path(id)).get().await().exists())
    }

    /** A pass had started to send it: the rules show the person their stored request, and answer for one never stored. */
    @Test fun aRequestThatMayBeStoredIsLookedUpFirst() = runBlocking<Unit> {
        for (stored in listOf(true, false)) for (who in listOf(admin, operative)) {
            val id = newId()
            val entry = request(who, id)
            val outbox = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.IO)
            if (stored) {
                outbox.enqueue(entry)
                assertEquals(1, replayer(who, outbox).replay(who.uid).synced)
            }
            outbox.enqueue(entry)
            outbox.claim(entry.id)
            outbox.release(entry.id)
            val answer = replayer(who, outbox).takeBack(rig().org, who.uid, id, path(id))
            assertEquals("stored=$stored ${who.key}", if (stored) QueuedLeaveAnswer.STORED else QueuedLeaveAnswer.TAKEN_BACK, answer)
            assertTrue(outbox.entries.value.isEmpty())
        }
    }
}
