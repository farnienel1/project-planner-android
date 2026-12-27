package us.projectplanner.android.data

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.ArrayUnionMarker
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules

/**
 * Signing a toolbox talk (parity A54) with a stand-in engine. The canned answers copy web lib/canonical
 * (recordsDocuments.ts `healthSafetySignatureWriteFields`, `healthSafetyDocumentIds`; offlinePolicy.ts) for these
 * inputs; core/rulebook HealthSafetySignatureRulesTest runs the real pack on the emulator.
 */
class ToolboxSignerTest {
    private var availability = "allowedOffline"

    private val rules: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + cannedTakeBack + mapOf(
        "offlineAvailability" to { _ -> JsonPrimitive(availability) },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "HEALTH_SAFETY_SIGNED_OFFLINE_LABEL" to { _ -> JsonPrimitive("Signed — will sync when online") },
        "healthSafetyDocumentIds" to { a -> JsonArray(listOf(JsonPrimitive("healthSafety_projects_p1"))) },
        // As the pack for these inputs: key `{issue}__{user}` lower case, the row id kept, signedAt passed through.
        "healthSafetySignatureWriteFields" to { a ->
            val i = a[0].jsonObject
            val key = "${i["issueId"]!!.jsonPrimitive.content.lowercase()}__${i["userId"]!!.jsonPrimitive.content.lowercase()}"
            val value = JsonObject(mapOf(
                "id" to (i["signatureId"] ?: JsonPrimitive(key)),
                "issueId" to i["issueId"]!!,
                "userId" to i["userId"]!!,
                "status" to JsonPrimitive("signed"),
                "readConfirmed" to JsonPrimitive(true),
                "signatureImageBase64" to i["signatureImageBase64"]!!,
                "signedAt" to i["signedAt"]!!,
            ))
            JsonObject(mapOf(
                "fieldPath" to JsonArray(listOf(JsonPrimitive("signatureRecords"), JsonPrimitive(key))),
                "value" to value,
                // 1.198.0: the row of the array is without the picture.
                "arrayRow" to JsonObject(value - "signatureImageBase64"),
            ))
        },
    )
    private val engine = CannedEngine(rules)
    private val sink = FakeSink()
    private val online = MutableStateFlow(true)
    private val session = Session("u1", "sam@test.example", "o1", "TEST", "Europe/London", "operative", JsonObject(emptyMap()), JsonObject(emptyMap()))
    private val request = ToolboxSignRequest("p1", false, "I1", "S1", "U1", "iVBORw0KGgo=")

    /** The phone's own file: it outlasts a [ToolboxSigner], as it outlasts the app. */
    private val kept = object : KeptSignatures {
        val rows = mutableSetOf<KeptSignature>()
        override fun all() = rows.toSet()
        override fun add(one: KeptSignature) { rows += one }
        override fun remove(gone: Set<KeptSignature>) { rows -= gone }
    }

    private fun TestScope.signer() = ToolboxSigner(
        engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), online, backgroundScope, kept, nowMs = { 1_797_811_200_000L },
    )

    /** Known issue #1222: signed without a signal, then the app closed: "will sync" is still there when it opens again. */
    @Test fun aSignatureKeptToSyncIsStillMarkedAfterARestart() = runTest {
        online.value = false
        sink.answerAtOnce = null
        signer().sign(session, request)
        val mark = PendingSignature("I1", "S1")
        val opened = signer()
        assertEquals(setOf(mark), opened.unconfirmed.value)
        opened.checkKept(session, "p2", mapOf(mark to false))
        opened.checkKept(session.copy(uid = "u2"), "p1", mapOf(mark to false))
        assertEquals("another job, another person", setOf(mark), opened.unconfirmed.value)
        opened.checkKept(session, "p1", mapOf(mark to true))
        assertTrue(opened.unconfirmed.value.isEmpty() && kept.rows.isEmpty())
        assertTrue("it arrived: nothing is told", told(opened).isEmpty())
    }

    /** iOS `PendingToolboxSignatureRules.overlay`'s `lost`: refused with the app closed, so the server's copy is not signed. */
    @Test fun aSignatureLostWhileTheAppWasClosedIsToldOnce() = runTest {
        online.value = false
        sink.answerAtOnce = null
        signer().sign(session, request)
        val opened = signer()
        repeat(2) { opened.checkKept(session, "p1", mapOf(PendingSignature("I1", "S1") to false)) }
        assertEquals(listOf(ToolboxSignOutcome.LateFailed(null, lost = true)), told(opened))
        assertTrue(told(signer()).isEmpty())
    }

    /** Its own answer is still coming: the server's copy without it says nothing yet. */
    @Test fun aSignatureOfThisRunIsNeverCalledLost() = runTest {
        online.value = false
        sink.answerAtOnce = null
        val signer = signer()
        signer.sign(session, request)
        signer.checkKept(session, "p1", mapOf(PendingSignature("I1", "S1") to false))
        assertEquals(setOf(PendingSignature("I1", "S1")), signer.unconfirmed.value)
        assertTrue(told(signer).isEmpty())
        sink.finish!!(null)
        assertTrue(signer.unconfirmed.value.isEmpty() && kept.rows.isEmpty())
    }

    /** Refused with the page closed and the app closed after it: the next run tells it still. */
    @Test fun aRefusalNobodyWasToldOfOutlastsTheApp() = runTest {
        online.value = false
        sink.answerAtOnce = null
        signer().sign(session, request)
        sink.finish!!(Refusal("permission-denied"))
        testScheduler.runCurrent()
        val opened = signer()
        opened.checkKept(session, "p1", mapOf(PendingSignature("I1", "S1") to false))
        assertEquals(listOf(ToolboxSignOutcome.LateFailed(null, lost = true)), told(opened))
        assertTrue(kept.rows.isEmpty())
    }

    @Test fun aSignatureAnsweredAtOnceIsNotKept() = runTest {
        signer().sign(session, request)
        assertTrue(kept.rows.isEmpty())
    }

    private fun TestScope.told(signer: ToolboxSigner) = mutableListOf<ToolboxSignOutcome>().also { list ->
        val page = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { signer.lateFailures("u1", "p1").collect { list += it } }
        testScheduler.runCurrent()
        page.cancel()
    }

    @Test fun aSignatureIsOnePartialUpdateOfTheJobsDocument() = runTest {
        assertEquals(ToolboxSignOutcome.Saved, signer().sign(session, request))
        val (path, fields) = sink.written.first()
        assertEquals("organizations/o1/settings/healthSafety_projects_p1", path)
        assertEquals(setOf("signatureRecords.i1__u1", "signatures", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
        @Suppress("UNCHECKED_CAST")
        val entry = fields["signatureRecords.i1__u1"] as Map<String, Any?>
        assertEquals("S1", entry["id"])
        assertEquals("I1", entry["issueId"])
        assertEquals("U1", entry["userId"])
        assertEquals("signed", entry["status"])
        assertEquals(true, entry["readConfirmed"])
        assertEquals("iVBORw0KGgo=", entry["signatureImageBase64"])
        assertEquals("TIMESTAMP(1797811200000)", entry["signedAt"])
        val union = fields["signatures"] as ArrayUnionMarker
        assertEquals("the picture is in the person's own entry alone", listOf(entry - "signatureImageBase64"), union.values)
        assertEquals("u1", fields["updatedBy"])
        assertEquals("android", fields["updatedFrom"])
    }

    /** Known issue #1595: sent to somebody under an old and a new login, one signature signs both rows, or the talk never finishes. */
    @Test fun everyRowOfTheirsIsSignedInOneSave() = runTest {
        val signer = signer()
        online.value = false
        sink.answerAtOnce = null
        signer.sign(session, request.copy(others = listOf(OwnSignatureRow("S2", "Old1"), OwnSignatureRow("S1", "U1"), OwnSignatureRow("S9", ""))))
        val fields = sink.written.single().second
        assertEquals(setOf("signatureRecords.i1__u1", "signatureRecords.i1__old1", "signatures", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
        @Suppress("UNCHECKED_CAST")
        val entries = listOf("u1", "old1").map { fields["signatureRecords.i1__$it"] as Map<String, Any?> }
        assertEquals(listOf("S1" to "U1", "S2" to "Old1"), entries.map { it["id"] to it["userId"] })
        assertTrue(entries.all { it["signatureImageBase64"] == "iVBORw0KGgo=" && it["signedAt"] == "TIMESTAMP(1797811200000)" })
        assertEquals(entries.map { it - "signatureImageBase64" }, (fields["signatures"] as ArrayUnionMarker).values)
        assertEquals("one save, one mark", setOf(PendingSignature("I1", "S1")), signer.unconfirmed.value)
        sink.finish!!(null)
        assertTrue(signer.unconfirmed.value.isEmpty() && kept.rows.isEmpty())
    }

    /** RULEBOOK §1 (1.198.0): the job's page is full, now or when a signature kept to sync is sent. Never Firestore's words. */
    @Test fun aFullPageIsSaidInTheRulebooksWords() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("invalid-argument", OVER_THE_LIMIT))
        assertEquals(ToolboxSignOutcome.PageFull("PAGE FULL"), signer().sign(session, request))
        sink.answerAtOnce = Result.failure(Refusal("invalid-argument", "Unsupported field value"))
        assertEquals("the code alone does not say it", ToolboxSignOutcome.Failed("Unsupported field value"), signer().sign(session, request))
        online.value = false
        sink.answerAtOnce = null
        val signer = signer()
        signer.sign(session, request)
        sink.finish!!(Refusal("invalid-argument", OVER_THE_LIMIT))
        testScheduler.runCurrent()
        assertEquals(listOf(ToolboxSignOutcome.PageFull("PAGE FULL")), told(signer))
    }

    @Test fun offlineItIsKeptToSyncWhenTheRulebookAllowsIt() = runTest {
        online.value = false
        sink.answerAtOnce = null
        assertEquals(ToolboxSignOutcome.PendingSync("Signed — will sync when online"), signer().sign(session, request))
        assertEquals(1, sink.written.size)
    }

    /** iOS `queueOfflineSignature` waits for nobody: without a signal no answer can come, so nothing is waited for. */
    @Test fun offlineItIsKeptAtOnce() = runTest {
        online.value = false
        sink.answerAtOnce = null
        val signer = signer()
        signer.sign(session, request)
        assertEquals(0L, testScheduler.currentTime)
        assertEquals(setOf(PendingSignature("I1", "S1")), signer.unconfirmed.value)
    }

    /** Signed at 10 without a signal and refused at 16 with the page long closed: told when that job's is opened next, once, and to nobody else. */
    @Test fun aRefusalWithNoPageOpenIsToldOnTheNextOne() = runTest {
        online.value = false
        sink.answerAtOnce = null
        val signer = signer()
        signer.sign(session, request)
        sink.finish!!(Refusal("permission-denied"))
        testScheduler.runCurrent()
        fun told(uid: String, jobId: String = request.jobId) = mutableListOf<ToolboxSignOutcome>().also { list ->
            val page = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { signer.lateFailures(uid, jobId).collect { list += it } }
            testScheduler.runCurrent()
            page.cancel()
        }
        assertTrue("somebody else", told("u2").isEmpty())
        assertTrue("another job's page", told("u1", "another").isEmpty())
        assertEquals(listOf(ToolboxSignOutcome.LateFailed("refused: permission-denied")), told("u1"))
        assertTrue(told("u1").isEmpty())
    }

    /** Each save adds a row to `signatures`: a second tap on Submit before the first answered adds no second one. */
    @Test fun aSecondTapWhileItIsSavedWritesOneSignature() = runTest {
        sink.answerAtOnce = null
        val signer = signer()
        val first = async { signer.sign(session, request) }
        testScheduler.runCurrent()
        assertEquals(ToolboxSignOutcome.AlreadySigning, signer.sign(session, request.copy(signatureImageBase64 = "b3RoZXI=")))
        assertEquals(1, sink.written.size)
        sink.finish!!(null)
        assertEquals(ToolboxSignOutcome.Saved, first.await())
    }

    @Test fun offlineNothingIsWrittenWhenTheRulebookKeepsItOnline() = runTest {
        online.value = false
        availability = "onlineOnly"
        assertEquals(ToolboxSignOutcome.Offline("Connect to the internet to change this"), signer().sign(session, request))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun noRulesNoWrite() = runTest {
        val bare = CannedEngine(cannedWriteRules + mapOf("offlineAvailability" to { _ -> JsonPrimitive("allowedOffline") }))
        val signer = ToolboxSigner(bare, FirestoreWriter(bare, sink, PendingWrites(), waitMillis = 1_000), online, backgroundScope)
        assertEquals(ToolboxSignOutcome.RulesUnavailable, signer.sign(session, request))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun noDrawingNoWrite() = runTest {
        assertEquals(ToolboxSignOutcome.Invalid, signer().sign(session, request.copy(signatureImageBase64 = " ")))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aRefusalIsShown() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        val outcome = signer().sign(session, request)
        assertTrue(outcome.toString(), outcome is ToolboxSignOutcome.Failed)
    }

    /** The canned reader, issue status and whole-list builder for the status save (as the pack for these inputs). */
    private fun statusRules(status: String): Map<String, (JsonArray) -> JsonElement> = rules + mapOf(
        "parseHealthSafetyDocument" to { a -> a[0] },
        "healthSafetyIssueStatus" to { _ -> JsonPrimitive(status) },
        "healthSafetyDocumentWriteFields" to { a ->
            val next = a[1].jsonObject["issues"] as JsonArray
            val written = JsonArray(next.map { row ->
                val r = row.jsonObject
                JsonObject(r + ("status" to JsonPrimitive(if (r["status"]!!.jsonPrimitive.content == "complete") "completed" else r["status"]!!.jsonPrimitive.content)))
            })
            JsonObject(mapOf("set" to JsonObject(mapOf("issues" to written)), "remove" to JsonArray(emptyList())))
        },
    )

    private val storedDoc = JsonObject(mapOf(
        "issues" to JsonArray(listOf(JsonObject(mapOf("id" to JsonPrimitive("I1"), "title" to JsonPrimitive("Ladders"), "status" to JsonPrimitive("awaiting"))))),
        "signatures" to JsonArray(emptyList()),
    ))
    private val path = "organizations/o1/settings/healthSafety_projects_p1"

    @Test fun oncePastTheServerAFinishedIssueIsSavedComplete() = runTest {
        val canned = CannedEngine(statusRules("complete"))
        sink.docs[path] = storedDoc
        val signer = ToolboxSigner(canned, FirestoreWriter(canned, sink, PendingWrites(), waitMillis = 1_000), online, backgroundScope)
        assertTrue(signer.saveIssueStatuses(session, path, "p1"))
        val (written, fields) = sink.committedUpdates.single()
        assertEquals(path, written)
        @Suppress("UNCHECKED_CAST")
        val issue = (fields["issues"] as List<Map<String, Any?>>).single()
        assertEquals("completed", issue["status"])
        assertEquals("Ladders", issue["title"])
        assertEquals("u1", fields["updatedBy"])
    }

    @Test fun anUnchangedStatusIsNotWritten() = runTest {
        val canned = CannedEngine(statusRules("awaiting"))
        sink.docs[path] = storedDoc
        val signer = ToolboxSigner(canned, FirestoreWriter(canned, sink, PendingWrites(), waitMillis = 1_000), online, backgroundScope)
        assertEquals(false, signer.saveIssueStatuses(session, path, "p1"))
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun aSignatureHeldOfflineThatTheServerRefusesLaterIsTold() = runTest {
        sink.answerAtOnce = null
        val signer = signer()
        val told = mutableListOf<ToolboxSignOutcome>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { signer.lateFailures("u1", request.jobId).collect { told += it } }
        val save = async { signer.sign(session, request) }
        advanceTimeBy(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS + 1)
        testScheduler.runCurrent()
        assertEquals(ToolboxSignOutcome.PendingSync("Signed — will sync when online"), save.await())
        assertEquals(setOf(PendingSignature("I1", "S1")), signer.unconfirmed.value)
        sink.finish!!(Refusal("permission-denied"))
        testScheduler.runCurrent()
        assertEquals(listOf(ToolboxSignOutcome.LateFailed("refused: permission-denied")), told)
        assertTrue(signer.unconfirmed.value.isEmpty())
    }

    @Test fun aLateConfirmationClearsTheMarkAndTellsNothing() = runTest {
        sink.answerAtOnce = null
        val signer = signer()
        val told = mutableListOf<ToolboxSignOutcome>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { signer.lateFailures("u1", request.jobId).collect { told += it } }
        val save = async { signer.sign(session, request) }
        advanceTimeBy(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS + 1)
        testScheduler.runCurrent()
        assertEquals(ToolboxSignOutcome.PendingSync("Signed — will sync when online"), save.await())
        sink.finish!!(null)
        testScheduler.runCurrent()
        assertTrue(told.isEmpty())
        assertTrue(signer.unconfirmed.value.isEmpty())
    }

    @Test fun aSavedSignatureLeavesNoMark() = runTest {
        val signer = signer()
        assertEquals(ToolboxSignOutcome.Saved, signer.sign(session, request))
        assertTrue(signer.unconfirmed.value.isEmpty())
    }
}
