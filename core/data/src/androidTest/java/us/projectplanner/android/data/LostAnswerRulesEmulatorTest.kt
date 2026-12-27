package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.write.CreateGuard
import us.projectplanner.android.data.write.FirestoreWriteSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.LookBy
import us.projectplanner.android.data.write.NewRecordSave
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.NewRecordOutcome
import us.projectplanner.android.rulebook.ServerCopy
import us.projectplanner.android.rulebook.ServerCopyState
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.newRecordSaveOutcome
import us.projectplanner.android.rulebook.payeClaimReportSnapshot
import us.projectplanner.android.rulebook.textConstant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** The answer to a save is lost: Firestore sends it again ([between] the two), and the app hears only the answer to the second send. */
internal class SentTwice(private val inner: WriteSink, private val between: () -> Unit = {}) : WriteSink by inner {
    override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) =
        inner.runTransaction(body) { first -> if (first != null) onComplete(first) else { between(); inner.runTransaction(body, onComplete) } }

    override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) =
        inner.set(path, fields, merge) { first -> if (first != null) onComplete(first) else inner.set(path, fields, merge, onComplete) }
}

/**
 * A new record whose answer was lost (known issue #1493), against **web's real security rules** on the Firebase emulator with
 * the app's own writer. Firestore then sends the same write again. Extra leave days may be added but never changed, so the
 * rules refuse the second send; sending the same record twice here is that second send ([SentTwice] does it inside one save).
 *
 * A leave adjustment and a saved report are then looked for by the person they are about ([FirestoreWriteSink.serverCopy],
 * RULEBOOK §1, 1.186.0): the rules refuse a look by id at one that is not there.
 *
 * Skipped (not failed) when the emulators are not running; how to run it: [DeadlineRulesEmulatorTest].
 */
@RunWith(AndroidJUnit4::class)
class LostAnswerRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var ada: WriterRulesRig.Person
        private lateinit var olly: WriterRulesRig.Person
        /** Pia's line manager. */
        private lateinit var mia: WriterRulesRig.Person
        private lateinit var pia: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("lostanswer")
                r.organisation()
                r.securitySwitchesOn()
                ada = r.person("ada", "admin")
                olly = r.person("olly", "operative")
                mia = r.person("mia", "manager")
                pia = r.person("pia", "operative", extra = rigObj("assignedManagerUserIds" to listOf(mia.uid), "assignedManagerUserId" to mia.uid))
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

    private val engine get() = TestEngine.engine
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    @After fun stop() = scope.cancel()

    private fun writer(who: WriterRulesRig.Person, lost: Boolean = true): FirestoreWriter {
        val sink = FirestoreWriteSink(who.db)
        return FirestoreWriter(engine, if (lost) SentTwice(sink) else sink, PendingWrites(), createGuard = CreateGuard.App)
    }

    /** Mia's form for Pia's leave, as the page has it. */
    private fun basis() = LeaveAdjustBasis(
        organizationId = rig().org, uid = mia.uid, subjectUserId = pia.uid, yearKey = "${LocalDate.now(ZoneOffset.UTC).year}-01-01",
        actor = rigObj(), actorName = "Mia Tester", note = "", balanceInput = rigObj(),
    )

    private fun adjuster(records: NewRecordSaver) =
        AnnualLeaveAdjuster(engine, records, MutableStateFlow(true), AnnualLeaveAdjustedNotices { NoticeReport() }, scope)

    /** The days Pia was given for [reason], as the server has them. */
    private suspend fun daysFor(reason: String): List<Double?> =
        ada.db.collection(list).whereEqualTo("userId", pia.uid).get(Source.SERVER).await().documents.filter { it.getString("reason") == reason }.map { it.getDouble("days") }

    /** A line manager may look only at their people's: by id the rules refuse what is not there, by person they answer. */
    @Test fun aLineManagersDaysWhoseAnswerWasLostAreSaved() = runBlocking<Unit> {
        rig()
        val answer = adjuster(NewRecordSaver(engine, writer(mia), scope)).save(basis(), "Pia Tester", 2.5, "Long service")
        assertEquals("$answer", NewRecordOutcome.SAVED, (answer as? LeaveAdjustResult.Answer)?.outcome)
        assertEquals("added once", listOf(2.5), daysFor("Long service"))

        val nowhere = "$list/${UUID.randomUUID().toString().uppercase()}"
        assertEquals(ServerCopy(ServerCopyState.MISSING), writer(mia).serverCopy(nowhere, LookBy("userId", pia.uid)))
        assertEquals("which a look by id cannot say", ServerCopyState.REFUSED, writer(mia).serverCopy(nowhere).state)
    }

    /** A saved report, read back by its person's `userId`: saved after a lost answer, and not saved where the server has none. */
    @Test fun aSavedReportWhoseAnswerWasLostIsSavedAndARefusedOneIsNot() = runBlocking<Unit> {
        val reports = "organizations/${rig().org}/${engine.textConstant("PAYE_CLAIM_REPORTS_COLLECTION")!!}"
        suspend fun report(name: String) = engine.payeClaimReportSnapshot(
            rigObj(
                "kind" to "expense", "userId" to pia.uid, "userName" to name, "companyName" to rig().orgName, "currency" to "GBP",
                "rangeStart" to "2026-11-25", "rangeEnd" to "2026-12-24", "items" to emptyList<Any>(), "generatedBy" to pia.uid,
            ),
        )!!
        suspend fun ids() = ada.db.collection(reports).whereEqualTo("userId", pia.uid).get(Source.SERVER).await().documents.map { it.id }

        val saved = NewRecordSaver(engine, writer(pia), scope).saveOwnReport(reports, report("Pia"), pia.uid) as NewRecordSave.Answer
        assertEquals(NewRecordOutcome.SAVED, saved.outcome)
        assertEquals("once, under the id it was given", listOf(saved.id), ids())

        // The rules refuse a report made by somebody else.
        val refused = NewRecordSaver(engine, writer(pia), scope)
            .saveOwnReport(reports, JsonObject(report("Pia T") + ("generatedBy" to JsonPrimitive(ada.uid))), pia.uid) as NewRecordSave.Answer
        assertEquals("the server says it is not there", NewRecordOutcome.NOT_SAVED, refused.outcome)
        assertEquals("a look by id cannot say so", ServerCopyState.REFUSED, writer(pia).serverCopy("$reports/${refused.id}").state)
        assertEquals(listOf(saved.id), ids())
    }

    /**
     * No network: this phone holds the write (`hasPendingWrites`), and its own copy is never taken for the server's. The save
     * is not known, and is the answer that comes once the network is back.
     */
    @Test fun aWriteThisPhoneStillHoldsIsNotTheServersCopy() = runBlocking<Unit> {
        rig()
        val id = UUID.randomUUID().toString().uppercase()
        val late = CompletableDeferred<LeaveAdjustResult.Answer>()
        val form = adjuster(NewRecordSaver(engine, writer(mia, lost = false), scope, newId = { id }, waitMillis = 2_000))
        mia.db.disableNetwork().await()
        try {
            val answer = form.save(basis(), "Pia Tester", 1.0, "No signal") { late.complete(it) }
            assertEquals("$answer", NewRecordOutcome.UNKNOWN, (answer as? LeaveAdjustResult.Answer)?.outcome)
            val held = mia.db.document("$list/$id").get(Source.CACHE).await()
            assertTrue("this phone still holds it", held.exists() && held.metadata.hasPendingWrites())
            for (by in listOf(null, LookBy("userId", pia.uid))) {
                val copy = withTimeout(20_000) { writer(mia).serverCopy("$list/$id", by) }
                assertTrue("by $by: $copy", copy.state != ServerCopyState.FOUND || copy.unsent)
                assertEquals("by $by", NewRecordOutcome.UNKNOWN, engine.newRecordSaveOutcome(rigObj("userId" to pia.uid, "days" to 1.0, "reason" to "No signal"), copy))
            }
            assertEquals("nothing on the server", emptyList<Double?>(), daysFor("No signal"))
        } finally {
            mia.db.enableNetwork().await()
        }
        assertEquals("the late answer", NewRecordOutcome.SAVED, withTimeout(30_000) { late.await() }.outcome)
        assertEquals("added once", listOf(1.0), daysFor("No signal"))
    }
}
