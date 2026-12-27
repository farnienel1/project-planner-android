package us.projectplanner.android.ui.pay.claims

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.ClaimOutcome
import us.projectplanner.android.data.ObjectStore
import us.projectplanner.android.data.OwnEntriesRequest
import us.projectplanner.android.data.OwnEntryFormData
import us.projectplanner.android.data.OwnEntryInput
import us.projectplanner.android.data.OwnEntryRef
import us.projectplanner.android.data.OwnEntryStart
import us.projectplanner.android.data.OwnTimesheetEntriesSaver
import us.projectplanner.android.data.PendingClaimEvidence
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.StorageUploader
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackEvent
import us.projectplanner.android.ui.feedback.FeedbackHaptic
import us.projectplanner.android.ui.feedback.FeedbackPlaying
import us.projectplanner.android.ui.pay.OwnEntryForm
import us.projectplanner.android.ui.pay.OwnEntryFormLook
import us.projectplanner.android.ui.session.SendTurn

/** The timesheet entry's form ([OwnEntryFormWork]) with canned rulebook answers: what it opens with, asks and says. */
class OwnEntryFormWorkTest {
    private class Engine(val answers: Map<String, (JsonArray) -> JsonElement>) : RulebookEngine {
        val asked = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += function to args
            return answers[function]?.let { RuleAnswer.Value(it(args)) } ?: RuleAnswer.NoAnswer("not canned: $function")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
        fun last(function: String) = asked.last { it.first == function }.second
    }

    /** Nothing may reach the database in these tests. */
    private object NoSink : WriteSink {
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = error("no write")
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = error("no write")
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) = error("no write")
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = error("no write")
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = error("no write")
        override fun errorCode(error: Throwable): String? = null
    }

    private object NoStore : ObjectStore {
        override suspend fun put(path: String, file: File, contentType: String) = error("no upload")
        override suspend fun delete(path: String) = Unit
    }

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private val session = Session("u1", "sam@example.test", "org1", "Acme", "Europe/London", "operative", json("""{"id":"u1"}"""), JsonObject(emptyMap()))
    private val request = OwnEntriesRequest("timesheet_u1_1", "u1", listOf("u1"), "2026-12-01", "2026-12-15", selfSigned = false, shown = null)
    private val data = OwnEntryFormData(json("""{"id":"u1","organizationId":"org1"}"""), listOf(json("""{"id":"m1","organizationId":"org1"}""")), listOf(json("""{"jobNumber":"J-1","siteName":"Station Rd"}""")), today = "2026-12-20", startDay = "2026-12-11")

    /** As `timesheetEntryDraft`: here only the amount and an expense's evidence are missed. */
    private fun draft(input: JsonObject): JsonElement {
        val amount = if (input["amount"] == JsonPrimitive("")) JsonPrimitive("Enter an amount.") else JsonNull
        val evidence = if (input["kind"] == JsonPrimitive("expense") && input["evidence"]!!.jsonArray.isEmpty()) JsonPrimitive("Add a receipt.") else JsonNull
        val error = listOf(amount, evidence).firstOrNull { it != JsonNull } ?: JsonNull
        return JsonObject(mapOf(
            "entry" to (if (error == JsonNull) JsonObject(mapOf("id" to input["id"]!!)) else JsonNull), "error" to error,
            "errors" to JsonObject(mapOf("jobNumber" to JsonNull, "amount" to amount, "date" to JsonNull, "endDate" to JsonNull, "evidence" to evidence)),
        ))
    }

    private fun engine() = Engine(mapOf(
        "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "PAYE_CLAIM_EVIDENCE_MAX" to { _ -> JsonPrimitive(20) },
        "formatPayePayrunDay" to { a -> JsonPrimitive("day ${(a[0] as JsonPrimitive).content}") },
        "timesheetEntryDraft" to { a -> draft(a[0].jsonObject) },
        "jobNumberSuggestions" to { a -> a[0] },
        "agreedManagerSuggestions" to { _ -> JsonArray(listOf(JsonPrimitive("Pat Manager"))) },
    ))

    private fun TestScope.form(
        engine: Engine, entry: OwnEntryRef, start: OwnEntryStart? = null, online: Boolean = true,
        lost: Boolean = false, around: (ClaimFormWork) -> ClaimFormWork = { it },
        prepare: suspend (UploadSource, String) -> PreparedEvidence = { source, _ -> PreparedEvidence.Ready(source, redrawn = false) },
    ): ClaimFormController {
        val saver = OwnTimesheetEntriesSaver(
            engine, FirestoreWriter(engine, NoSink, PendingWrites(), waitMillis = 1_000), StorageUploader(engine, NoStore, Dispatchers.Unconfined),
            OfflineGate(engine), MutableStateFlow(online), CoroutineScope(Dispatchers.Unconfined),
        )
        val work = OwnEntryFormWork(engine, saver, session, request, entry, start, data, unconfirmed = "It may be saved.", onSaved = {}, lastSaveLost = { lost })
        return ClaimFormController(around(work), this, prepare, { "Photo $it" }, "not checked", SendTurn(this))
    }

    /** Rulebook 1.190.0 (point 41): the server has it, but somebody else changed the same line, so it was not kept. Failed before: "saved" was played. */
    @Test fun aLineThatWasNotKeptIsNotToldAsSaved() = runTest {
        val played = mutableListOf<FeedbackEvent>()
        val before = Feedback.player
        Feedback.player = object : FeedbackPlaying {
            override fun play(event: FeedbackEvent) { played += event }
            override fun playHaptic(haptic: FeedbackHaptic) = Unit
            override fun soundsEnabled() = true
        }
        try {
            for (lost in listOf(false, true)) {
                val form = form(engine(), OwnEntryRef("priceWork", "P1"), lost = lost, around = { work ->
                    object : ClaimFormWork by work {
                        override suspend fun save(ui: ClaimFormUi, latest: () -> ClaimFormUi, onUpload: (done: Int, total: Int) -> Unit): ClaimOutcome = ClaimOutcome.Saved
                    }
                })
                form.open(null)
                advanceUntilIdle()
                form.edit { it.copy(title = "Skirting", jobNumber = "stat", amount = "12") }
                advanceUntilIdle()
                form.save()
                advanceUntilIdle()
                assertTrue("the form closes: the sheet behind it says what was not kept", form.ui.value!!.done)
            }
            assertEquals(listOf(FeedbackEvent.TIMESHEET_SAVED, FeedbackEvent.ACTION_REFUSED), played)
        } finally {
            Feedback.player = before
        }
    }

    /** On the sheet's own day, which here is not today. */
    @Test fun addPriceWorkOpensOnTheSheetsDayAndSaysWhatIsMissing() = runTest {
        val engine = engine()
        val form = form(engine, OwnEntryRef("priceWork", "P1"))
        form.open(null)
        advanceUntilIdle()
        val ui = form.ui.value!!
        assertEquals(ClaimFields(from = "2026-12-11"), ui.fields)
        assertEquals("day 2026-12-11", ui.fromText)
        assertEquals("Enter an amount.", ui.check.errors.amount)
        assertFalse("nothing typed yet, so the words wait", ui.started)
        assertFalse(ui.canSave)

        form.edit { it.copy(title = "Skirting", jobNumber = "stat", amount = "12", hasEnd = true, to = "2026-12-12", agreedManager = "pa") }
        advanceUntilIdle()
        val typed = form.ui.value!!
        assertTrue(typed.canSave)
        assertEquals(listOf("J-1") to listOf("Pat Manager"), typed.check.jobNumbers to typed.check.managers)
        assertEquals(
            json("""{"kind":"priceWork","id":"P1","title":"Skirting","details":"","jobNumber":"stat","amount":"12","dateKey":"2026-12-11","includeEndDate":true,
                "endDateKey":"2026-12-12","agreedManagerName":"pa","evidence":[],"receiptName":null,"lateExtra":false,"timeZone":"Europe/London"}"""),
            engine.last("timesheetEntryDraft")[0],
        )
        assertEquals(listOf<JsonElement>(JsonPrimitive("pa"), data.person, JsonArray(data.roster), json("""{"organizationId":"org1"}""")), engine.last("agreedManagerSuggestions").toList())
    }

    @Test fun editOpensWithTheEntryAndKeepsItsReceiptAndEvidence() = runTest {
        val engine = engine()
        val receipt = json("""{"path":"a.jpg"}""")
        val start = OwnEntryStart(OwnEntryInput("Parking", "Site", "J-2", "12.5", "2026-12-04", receiptName = "old.pdf"), listOf(receipt))
        val form = form(engine, OwnEntryRef("expense", "L1", late = true), start)
        form.open(JsonObject(emptyMap()))
        advanceUntilIdle()
        val ui = form.ui.value!!
        assertEquals(listOf("Parking", "Site", "J-2", "12.5", "2026-12-04"), with(ui.fields) { listOf(title, details, jobNumber, amount, from) })
        assertEquals(listOf(receipt), ui.kept)
        assertTrue(ui.canSave)
        val asked = engine.last("timesheetEntryDraft")[0].jsonObject
        assertEquals(listOf(JsonPrimitive("old.pdf"), JsonPrimitive(true)), listOf(asked["receiptName"], asked["lateExtra"]))
        // Without its receipt the rule holds the save.
        form.removeKept(receipt)
        advanceUntilIdle()
        assertEquals("Add a receipt.", form.ui.value!!.check.errors.evidence)
        assertFalse(form.ui.value!!.canSave)
    }

    /** An amount from before with parts of a penny is kept while its box still shows it (`moneyFieldValue`), and read as typed once it is changed. */
    @Test fun anAmountWithPartsOfAPennyIsKeptUntilItIsChanged() = runTest {
        val full = engine()
        val engine = Engine(full.answers + mapOf("moneyFieldValue" to { a ->
            val stored = a[1] as JsonPrimitive
            if ((a[0] as JsonPrimitive).content.trim() == stored.content) stored else a[0]
        }))
        val start = OwnEntryStart(OwnEntryInput("Parking", "", "", "18.375", "2026-12-04", storedAmount = 18.375), listOf(json("""{"path":"a.jpg"}""")))
        val form = form(engine, OwnEntryRef("expense", "E1"), start)
        form.open(JsonObject(emptyMap()))
        form.edit { it.copy(details = "Level 2") }
        advanceUntilIdle()
        assertEquals("the stored number, not a typed text", JsonPrimitive(18.375), engine.last("timesheetEntryDraft")[0].jsonObject["amount"])
        form.edit { it.copy(amount = "18.38") }
        advanceUntilIdle()
        assertEquals(JsonPrimitive("18.38"), engine.last("timesheetEntryDraft")[0].jsonObject["amount"])
    }

    @Test fun offlineTheFormSaysSoAndSaveIsOff() = runTest {
        val form = form(engine(), OwnEntryRef("priceWork", "P1"), online = false)
        form.open(null)
        form.edit { it }
        advanceUntilIdle()
        form.edit { it.copy(title = "Skirting", amount = "12") }
        advanceUntilIdle()
        assertEquals("Connect to the internet to change this", form.ui.value!!.offlineMessage)
        assertFalse(form.ui.value!!.canSave)
    }

    @Test fun withoutARulebookAnswerTheFormCannotBeSaved() = runTest {
        val full = engine()
        val form = form(Engine(full.answers - "timesheetEntryDraft"), OwnEntryRef("priceWork", "P1"))
        form.open(null)
        advanceUntilIdle()
        assertTrue(form.ui.value!!.draftUnavailable)
        assertFalse(form.ui.value!!.canSave)
    }

    /** As on a PAYE claim (iOS uses `ClaimEvidenceEditor` for both): a big photo is redrawn, not refused for its size. */
    @Test fun aPhotoIsJudgedBeforeItIsRedrawnAndTheRedrawnOneIsKept() = runTest {
        val full = engine()
        val engine = Engine(full.answers + mapOf(
            "uploadAllowed" to { a ->
                if (a.toString().contains(PICKED_BYTES.toString())) json("""{"allowed":false,"reason":"tooLarge"}""")
                else json("""{"allowed":true,"contentType":"image/jpeg"}""")
            },
            "uploadRefusalMessage" to { _ -> JsonPrimitive("Too big.") },
            "UPLOAD_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
            "UPLOAD_DIMENSION_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
            "imageDimensionsFromHeader" to { _ -> json("""{"width":40,"height":30}""") },
            "photoPrepareRefusal" to { _ -> JsonNull },
        ))
        val picked = File.createTempFile("pick", ".jpg").apply { deleteOnExit(); writeBytes(ByteArray(PICKED_BYTES)) }
        val drawn = UploadSource(File.createTempFile("photo", ".jpg").apply { deleteOnExit() }, "camera.jpg", "image/jpeg", true)
        val form = form(engine, OwnEntryRef("expense", "L1")) { _, _ -> PreparedEvidence.Ready(drawn, redrawn = true) }
        form.open(null)
        advanceUntilIdle()
        form.addEvidence { PendingClaimEvidence(UploadSource(picked, "camera.jpg", "image/jpeg", true), "Photo 1", "photo") }
        advanceUntilIdle()
        assertEquals(null, form.ui.value!!.evidenceError)
        assertEquals(listOf(PendingClaimEvidence(drawn, "Photo 1", "photo")), form.ui.value!!.pending)
    }

    private companion object {
        const val PICKED_BYTES = 98_765
    }

    /** Android closed the app behind the camera: the form comes back for the same entry, so saving it again replaces it. */
    @Test fun theFormComesBackForTheSameEntryWhenAndroidClosedTheApp() = runTest {
        val entry = OwnEntryRef("priceWork", "P1", late = true)
        val first = form(engine(), entry)
        first.open(null)
        advanceUntilIdle()
        first.edit { it.copy(title = "Skirting", jobNumber = "J-1", amount = "12", hasEnd = true, to = "2026-12-12", agreedManager = "Pat Manager") }
        advanceUntilIdle()
        val before = OwnEntryForm.before(OwnEntryForm("t1", entry, isNew = true, first, words, OwnEntryFormLook("Add", "Save")).filled()!!)!!
        assertEquals(entry to true, before.entry to before.isNew)

        val again = form(engine(), before.entry)
        assertTrue(again.reopen(before.form))
        advanceUntilIdle()
        assertEquals(first.ui.value!!.fields, again.ui.value!!.fields)
        assertEquals(null, again.ui.value!!.editing)
        assertTrue(again.ui.value!!.canSave)
    }

    private val words = ClaimWords(
        "Add Price Work", "Generate price work report", "Amount", "Approve", "Edit", "Delete", "Save changes", "Delete this item?",
        "Saving changes sends it back to Needs review.", "They are not notified; the report names them.", "Job number", "Evidence",
        "Photos and PDFs up to 10MB.", "Take photo", "Choose photo", "Add site audit", "Add file", "A frozen copy", "Receipt noted",
        "No evidence", "Up to 20 pieces of evidence.", "Not drawn", "Unreadable", mapOf("admin" to "Admin", "manager" to "Manager"),
    )
}
