package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.data.write.CreateGuard
import us.projectplanner.android.data.write.FirestoreWriteSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.healthSafetyDocumentIds
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.toolboxTalkById
import us.projectplanner.android.rulebook.toolboxTalkPicker
import java.util.Locale
import java.util.UUID

/**
 * Issuing a toolbox talk with its notices, whole, against **web's real security rules** on the Firebase emulator (owner
 * answer Q7: web's `firestore.rules` read in place, never copied): the app's own [ToolboxIssuer], [BookingLeaveNotices]
 * (the writer of every company notice), [FirestoreWriter] and the real rulebook with a talk of its built-in library.
 *
 * A line manager may write the notice of somebody else but not read it back: each person's notices are read as that
 * person, or as the admin, never by the sender.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.ToolboxIssueRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class ToolboxIssueRulesEmulatorTest {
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
                val r = WriterRulesRig("toolbox")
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

    /** The server stores the next transactions and their replies are lost, as when the phone's connection drops. */
    private class LosesReplies(private val inner: WriteSink, var next: Int) : WriteSink by inner {
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) =
            inner.runTransaction(body) { error ->
                val lost = error == null && next > 0
                if (lost) next--
                onComplete(if (lost) FirebaseFirestoreException("reply lost", FirebaseFirestoreException.Code.UNAVAILABLE) else error)
            }
    }

    /** The app's own issuer for [who]. [lostReplies]: how many of its saves are stored without the phone hearing of it. */
    private suspend fun issuer(who: WriterRulesRig.Person, lostReplies: Int = 0): ToolboxIssuer {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val writer = FirestoreWriter(engine, LosesReplies(FirestoreWriteSink(who.db), lostReplies), PendingWrites(), createGuard = CreateGuard.App)
        val notices = BookingLeaveNotices(
            engine, rig().writer(who.db), FirestoreDocumentReader(who.db), NoticeRosterSource { rig().roster() }, DeferredLeaveNoticeQueue(NoQueue), scope,
        ) { who.uid }
        return ToolboxIssuer(engine, writer, MutableStateFlow(true), notices, scope)
    }

    private val none = JsonArray(emptyList())

    /** The [at]th talk of the rulebook's built-in library, whole, as the page hands it over. */
    private suspend fun talk(at: Int = 0): JsonObject {
        val id = engine.toolboxTalkPicker(none, none, "", null)!!.groups.flatMap { it.talks }[at].id
        return engine.toolboxTalkById(none, none, id)!!.value!!
    }

    /** A job of its own for each test, so nothing another test stored is on it. */
    private fun job() = ToolboxJob("tbt-${UUID.randomUUID()}", isSmallWorks = false, siteName = "Station Road")

    private suspend fun request(job: ToolboxJob, vararg people: WriterRulesRig.Person, talk: JsonObject? = null, scheduledInDays: Long? = null) = ToolboxIssueRequest(
        job, UUID.randomUUID().toString().uppercase(Locale.ROOT), talk ?: talk(), people.map { it.uid }, includeIssuer = true,
        scheduled = scheduledInDays != null, publishAtMs = scheduledInDays?.let { System.currentTimeMillis() + it * 86_400_000 }, roster = rig().roster(),
    )

    private suspend fun documentId(job: ToolboxJob) = engine.healthSafetyDocumentIds(job.jobId, job.isSmallWorks)!!.first()

    /** The job's health & safety document as the server holds it: SDK values, so times are Timestamps. */
    private suspend fun stored(job: ToolboxJob): Map<String, Any?>? =
        mia.db.document("organizations/${rig().org}/settings/${documentId(job)}").get().await().data

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.rows(field: String) = (this[field] as? List<Map<String, Any?>>).orEmpty()

    /** [who]'s own notices about [job], read as they read their inbox. */
    private suspend fun inbox(who: WriterRulesRig.Person, job: ToolboxJob): List<Map<String, Any?>> =
        who.db.collection("organizations/${rig().org}/notifications").whereEqualTo("userId", who.uid).get().await()
            .documents.map { it.data.orEmpty() }.filter { it["relatedId"] == job.jobId }

    /** Everybody's notices about [job], read as the admin, who may read them all. */
    private suspend fun allNotices(job: ToolboxJob): List<JsonObject> =
        ada.db.collection("organizations/${rig().org}/notifications").whereEqualTo("relatedId", job.jobId).get().await()
            .documents.map { FirestoreJson.document(it.data) }

    // MARK: Issuing

    @Test fun aLineManagersFirstTalkOnAJobIsSavedAndItsPersonIsTold() = runBlocking<Unit> {
        rig()
        val job = job()
        assertEquals("no health & safety document yet", null, stored(job))
        val ask = request(job, sam)
        assertEquals(ToolboxIssueOutcome.Saved(ask.issueId), issuer(mia).issue(rig().session(mia), ask))

        val document = stored(job)!!
        val issue = document.rows("issues").single()
        assertEquals(ask.issueId, issue["id"])
        assertEquals(listOf(sam.uid, mia.uid), issue["recipientUserIds"])
        assertEquals(mia.uid, issue["issuedByUserId"])
        assertTrue("issuedAt is a time", issue["issuedAt"] is com.google.firebase.Timestamp)
        assertEquals(setOf(sam.uid, mia.uid), document.rows("signatures").map { it["userId"] }.toSet())
        assertEquals(ask.talk!!.text("title"), document.rows("talks").single()["title"])
        assertEquals(listOf(mia.uid, "android"), listOf(document["updatedBy"], document["updatedFrom"]))

        val notice = inbox(sam, job).single()
        assertEquals(listOf(sam.uid, mia.uid, "toolbox_talk_issued", false), listOf(notice["userId"], notice["actorUserId"], notice["type"], notice["isRead"]))
        assertNotNull(notice["createdAt"])
        // The sender signs too, and is not told of their own talk; nobody else is told.
        assertEquals(listOf(sam.uid), allNotices(job).map { it.text("userId") })
    }

    @Test fun anIssueAndASignatureAlreadyThereAreLeftAsTheyWere() = runBlocking<Unit> {
        rig()
        val job = job()
        val time = mapOf("__seconds" to 1_765_800_000)
        rig().seed("organizations/${rig().org}/settings", documentId(job), rigObj(
            "talks" to listOf(mapOf("id" to "up-1", "title" to "Our own talk", "source" to "uploaded")),
            "issues" to listOf(mapOf(
                "id" to "ISSUE-OLD", "projectId" to job.jobId, "talkId" to "up-1", "weekCommencing" to time, "issuedByUserId" to ada.uid, "issuedAt" to time,
                // The word every app stores (`HS_ISSUE_STATUS_STORED`): the rulebook writes an older "complete" back as this.
                "recipientUserIds" to listOf(olly.uid), "status" to "completed",
            )),
            "signatures" to listOf(mapOf("id" to "SIG-OLD", "issueId" to "ISSUE-OLD", "userId" to olly.uid, "status" to "signed", "readConfirmed" to true, "signedAt" to time)),
            "signatureRecords" to mapOf("SIG-2" to mapOf("id" to "SIG-2", "issueId" to "ISSUE-OLD", "userId" to olly.uid, "status" to "signed", "signedAt" to time)),
            "ramsDocuments" to listOf(mapOf("id" to "R1", "title" to "Roof RAMS")),
        ))
        val before = stored(job)!!
        val ask = request(job, sam)
        assertEquals(ToolboxIssueOutcome.Saved(ask.issueId), issuer(mia).issue(rig().session(mia), ask))

        val after = stored(job)!!
        assertEquals(before.rows("issues").single(), after.rows("issues").single { it["id"] == "ISSUE-OLD" })
        assertEquals(before.rows("signatures").single(), after.rows("signatures").single { it["id"] == "SIG-OLD" })
        assertEquals(before["signatureRecords"], after["signatureRecords"])
        assertEquals(before["ramsDocuments"], after["ramsDocuments"])
        assertTrue(after.rows("talks").containsAll(before.rows("talks")))
        assertEquals(setOf("ISSUE-OLD", ask.issueId), after.rows("issues").map { it["id"] }.toSet())
        assertEquals(1, inbox(sam, job).size)
        assertEquals("nobody on the old talk is told", emptyList<Any>(), inbox(olly, job))
    }

    @Test fun onlyThePeopleAddedToAScheduledTalkAreTold() = runBlocking<Unit> {
        rig()
        val job = job()
        val ask = request(job, sam, scheduledInDays = 2)
        assertEquals(ToolboxIssueOutcome.Saved(ask.issueId, scheduled = true), issuer(mia).issue(rig().session(mia), ask))
        assertEquals("scheduled", stored(job)!!.rows("issues").single()["status"])
        val samsNotice = inbox(sam, job).single()

        val more = ToolboxAddPeopleRequest(job, ask.issueId, ask.talk!!.text("title").orEmpty(), listOf(olly.uid), rig().roster())
        assertEquals(ToolboxIssueOutcome.Saved(ask.issueId, scheduled = true), issuer(mia).addPeople(rig().session(mia), more))
        val issue = stored(job)!!.rows("issues").single()
        assertEquals(setOf(sam.uid, mia.uid, olly.uid), (issue["recipientUserIds"] as List<*>).toSet())
        assertEquals("scheduled", issue["status"])
        assertEquals(1, inbox(olly, job).size)
        assertEquals(listOf(samsNotice), inbox(sam, job))
        assertEquals(2, allNotices(job).size)
    }

    // MARK: The same press again

    /** The sender may not read the notices already sent, nor write over them: nobody is told twice, and none is called untold. */
    @Test fun theSameFormPressedAgainIsOneTalkAndOneNoticeEach() = runBlocking<Unit> {
        rig()
        val job = job()
        val ask = request(job, sam)
        val issuer = issuer(mia)
        assertEquals(ToolboxIssueOutcome.Saved(ask.issueId), issuer.issue(rig().session(mia), ask))
        val samsNotice = inbox(sam, job).single()
        assertEquals(ToolboxIssueOutcome.AlreadySent(ask.issueId, addedNow = false), issuer.issue(rig().session(mia), ask))
        assertEquals(1, stored(job)!!.rows("issues").size)
        assertEquals(listOf(samsNotice), inbox(sam, job))

        // Somebody else picked since: added to the same talk, and told.
        val wider = ask.copy(recipientUserIds = listOf(sam.uid, olly.uid))
        assertEquals(ToolboxIssueOutcome.AlreadySent(ask.issueId, addedNow = true), issuer.issue(rig().session(mia), wider))
        assertEquals(1, stored(job)!!.rows("issues").size)
        assertEquals(listOf(samsNotice), inbox(sam, job))
        assertEquals(1, inbox(olly, job).size)
        assertEquals(2, allNotices(job).size)
    }

    /** The save is stored and the phone never hears of it: the next press finds it, and its people are told then, once. */
    @Test fun aSaveWhoseReplyWasLostIsTurnedIntoOneTalkAndOneNoticeEachByTheNextPress() = runBlocking<Unit> {
        rig()
        val job = job()
        val ask = request(job, sam)
        val issuer = issuer(mia, lostReplies = 1)
        assertEquals(ToolboxIssueOutcome.Unconfirmed, issuer.issue(rig().session(mia), ask))
        assertEquals(1, stored(job)!!.rows("issues").size)
        assertEquals("nobody is told of a save that is not confirmed", emptyList<Any>(), inbox(sam, job))
        assertEquals(ToolboxIssueOutcome.Saved(ask.issueId), issuer.issue(rig().session(mia), ask))
        assertEquals(1, stored(job)!!.rows("issues").size)
        assertEquals(1, inbox(sam, job).size)

        val adding = issuer(mia, lostReplies = 1)
        val more = ToolboxAddPeopleRequest(job, ask.issueId, ask.talk!!.text("title").orEmpty(), listOf(olly.uid), rig().roster())
        assertEquals(ToolboxIssueOutcome.Unconfirmed, adding.addPeople(rig().session(mia), more))
        assertEquals(emptyList<Any>(), inbox(olly, job))
        assertEquals(ToolboxIssueOutcome.Saved(ask.issueId), adding.addPeople(rig().session(mia), more))
        assertEquals(1, inbox(olly, job).size)
        assertEquals(2, allNotices(job).size)
    }

    /** Two lost replies: the talk, then the people picked since. Each is told once, though the rulebook names them twice. */
    @Test fun peoplePickedSinceALostReplyAreToldOnce() = runBlocking<Unit> {
        rig()
        val job = job()
        val ask = request(job, sam)
        val wider = ask.copy(recipientUserIds = listOf(sam.uid, olly.uid))
        val issuer = issuer(mia, lostReplies = 2)
        assertEquals(ToolboxIssueOutcome.Unconfirmed, issuer.issue(rig().session(mia), ask))
        assertEquals(ToolboxIssueOutcome.Unconfirmed, issuer.issue(rig().session(mia), wider))
        assertEquals(ToolboxIssueOutcome.AlreadySent(ask.issueId, addedNow = true), issuer.issue(rig().session(mia), wider))
        assertEquals(1, stored(job)!!.rows("issues").size)
        assertEquals(1, inbox(sam, job).size)
        assertEquals(1, inbox(olly, job).size)
        assertEquals(2, allNotices(job).size)
    }

    /** Another talk is picked after a lost reply: the first is the one stored and told of, and the page can say so. */
    @Test fun anotherTalkPickedAfterALostReplyIsNotSent() = runBlocking<Unit> {
        rig()
        val job = job()
        val ask = request(job, sam)
        val issuer = issuer(mia, lostReplies = 1)
        assertEquals(ToolboxIssueOutcome.Unconfirmed, issuer.issue(rig().session(mia), ask))
        val other = ask.copy(talk = talk(1))
        assertEquals(ToolboxIssueOutcome.AlreadySent(ask.issueId, addedNow = false, sameTalk = false), issuer.issue(rig().session(mia), other))
        assertEquals(listOf(ask.talk!!.text("id")), stored(job)!!.rows("issues").map { it["talkId"] })
        val message = inbox(sam, job).single()["message"].toString()
        assertTrue(message, ask.talk!!.text("title").orEmpty() in message)
    }

    // MARK: A RAMS to be signed (P710)

    /** 1.188.0, point 69: each of them is told once, also after a reply that was lost. */
    @Test fun aRamsHasOneRequestAndEachIsToldOnce() = runBlocking<Unit> {
        rig()
        val job = job()
        rig().seed("organizations/${rig().org}/settings", documentId(job), rigObj("ramsDocuments" to listOf(mapOf("id" to "RAMS-1", "title" to "Roof RAMS"))))
        val session = rig().session(mia)
        suspend fun ask(issueId: String, who: WriterRulesRig.Person) = RamsSignatureRequest(job, issueId, "RAMS-1", listOf(who.uid), rig().roster())
        // The first press is stored without the phone hearing of it: pressed again, it is not sent twice.
        val issuer = issuer(mia, lostReplies = 1)
        assertEquals(ToolboxIssueOutcome.Unconfirmed, issuer.askToSign(session, ask("ISSUE-1", sam)))
        assertEquals(ToolboxIssueOutcome.Saved("ISSUE-1"), issuer.askToSign(session, ask("ISSUE-1", sam)))
        assertEquals("another sheet", ToolboxIssueOutcome.Saved("ISSUE-1"), issuer.askToSign(session, ask("ISSUE-2", olly)))
        val document = stored(job)!!
        val issue = document.rows("issues").single()
        assertEquals(listOf("RAMS-1", listOf(sam.uid, olly.uid), "awaiting"), listOf(issue["ramsDocumentId"], issue["recipientUserIds"], issue["status"]))
        assertTrue("issuedAt is a time", issue["issuedAt"] is com.google.firebase.Timestamp)
        assertEquals(setOf(sam.uid, olly.uid), document.rows("signatures").map { it["userId"] }.toSet())
        assertEquals(setOf("RAMS to sign" to sam.uid, "RAMS to sign" to olly.uid), allNotices(job).map { it.text("title") to it.text("userId") }.toSet())
        assertEquals(2, allNotices(job).size)
    }

    // MARK: Who may not

    /**
     * The security rules let anybody of the organisation write its health & safety documents (operatives sign on them), so
     * who may issue is not theirs to decide, but the page's. Somebody of another company they refuse, and that is known:
     * nothing is stored and nobody is told.
     */
    @Test fun somebodyOfAnotherCompanyIsRefused() = runBlocking<Unit> {
        rig()
        val job = job()
        val session = rig().session(outsider).copy(organizationId = rig().org)
        val outcome = issuer(outsider).issue(session, request(job, sam))
        assertTrue(outcome.toString(), outcome is ToolboxIssueOutcome.Failed)
        assertEquals(null, stored(job))
        assertEquals(emptyList<JsonObject>(), allNotices(job))
    }
}
