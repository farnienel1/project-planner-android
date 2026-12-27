package us.projectplanner.android.ui.pay

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.ClaimOutcome
import us.projectplanner.android.data.OwnEntriesRequest
import us.projectplanner.android.data.OwnEntryFormData
import us.projectplanner.android.data.OwnEntryInput
import us.projectplanner.android.data.OwnEntryRef
import us.projectplanner.android.data.OwnEntryStart
import us.projectplanner.android.data.OwnEntryWords
import us.projectplanner.android.data.OwnSheetEntries
import us.projectplanner.android.data.PendingClaimEvidence
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.pay.claims.ClaimFields
import us.projectplanner.android.ui.pay.claims.ClaimFormCheck
import us.projectplanner.android.ui.pay.claims.ClaimFormController
import us.projectplanner.android.ui.pay.claims.ClaimFormUi
import us.projectplanner.android.ui.pay.claims.ClaimFormWork
import us.projectplanner.android.ui.pay.claims.ClaimWords
import us.projectplanner.android.ui.pay.claims.PreparedEvidence
import us.projectplanner.android.ui.session.SendTurn

/**
 * Known issue #810: a price work or expense form brought back after Android closed the app. It is lost only when the person gives it
 * up, or when its entry has left the sheet and that can be said; only then are its picked files deleted.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OwnEntryFormsTest {
    private val goneWords = "This entry is no longer on the timesheet."

    /** Answers `TIMESHEET_AMOUNT_EDIT_REFUSAL_MESSAGES` when [answers], and nothing else. */
    private inner class Engine(var answers: Boolean = true) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            if (answers && function == "TIMESHEET_AMOUNT_EDIT_REFUSAL_MESSAGES") RuleAnswer.Value(JsonObject(mapOf("notFound" to JsonPrimitive(goneWords))))
            else RuleAnswer.NoAnswer("not canned: $function")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    /** The form's rules, all answered. */
    private object Work : ClaimFormWork {
        override val sendKind = "timesheet/t1"
        override fun sends(editing: JsonObject?): String? = null
        override suspend fun start(editing: JsonObject?) = ClaimFormUi(editing, ClaimFields(title = "Stored"), emptyList(), emptyList(), approvers = emptyList(), evidenceMax = 20)
        override suspend fun gate() = ActionGate.Enabled
        override suspend fun check(fields: ClaimFields, evidenceCount: Int) = ClaimFormCheck(error = null)
        override suspend fun dayText(dayKey: String) = dayKey
        override suspend fun checkPick(source: UploadSource) = UploadCheckResult.Allowed("application/pdf")
        override suspend fun checkEvidence(source: UploadSource) = UploadCheckResult.Allowed("application/pdf")
        override suspend fun checkEvidenceBeforeCopy(fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult? = null
        override suspend fun save(ui: ClaimFormUi, latest: () -> ClaimFormUi, onUpload: (done: Int, total: Int) -> Unit): ClaimOutcome = error("nothing is saved here")
    }

    private val words = EntryFormWords(OwnEntryFormLook("Edit expense", "Save changes"), ClaimWords(
        "Add Expense", "Generate expenses report", "Amount", "Approve", "Edit", "Delete", "Save changes", "Delete this item?",
        "Saving changes sends it back to Needs review.", "They are not notified; the report names them.", "Job number", "Evidence",
        "Photos and PDFs up to 10MB.", "Take photo", "Choose photo", "Add site audit", "Add file", "A frozen copy", "Receipt noted",
        "No evidence", "Up to 20 pieces of evidence.", "Not drawn", "Unreadable", mapOf("admin" to "Admin", "manager" to "Manager"),
    ))

    private val entry = OwnEntryRef("expense", "e1")
    private fun sheet(vararg on: OwnEntryRef) = OwnSheetEntries(
        request = OwnEntriesRequest("t1", "sam", listOf("sam"), "2026-12-01", "2026-12-15", selfSigned = false, shown = null),
        mayAdd = true, mayAddLate = false, mayEdit = true, lockedMessage = null, changeWarning = null,
        words = OwnEntryWords("", "Delete this entry?", "Edit", "Delete", ""), late = emptyList(),
        starts = on.associateWith { OwnEntryStart(OwnEntryInput("Parking", "", "", "12", "2026-12-04"), emptyList()) },
        form = OwnEntryFormData(JsonObject(emptyMap()), emptyList(), emptyList(), "2026-12-11"),
    )

    private fun TestScope.forms(engine: Engine = Engine(), rules: () -> Boolean = { true }, session: () -> Boolean = { true }, load: suspend () -> EntryFormWords? = { words }) = OwnEntryForms(
        this, engine = { engine.takeIf { rules() } }, noAnswer = { "no rules" }, work = { _, _, _ -> Work.takeIf { session() } },
        controller = { ClaimFormController(it, this, { source, _ -> PreparedEvidence.Ready(source, redrawn = false) }, { n -> "Photo $n" }, "not checked", SendTurn(this)) },
        load = { _, _, _ -> load() }, files = this,
    )

    /** The picked receipt of [left]. */
    private lateinit var receipt: File

    /** What the page keeps of a form with "Parking, day 2" typed and one receipt picked, as Android closes the app. */
    private fun TestScope.left(isNew: Boolean = false): String {
        val forms = forms()
        forms.open(sheet(entry), entry, isNew)
        advanceUntilIdle()
        val form = forms.form.value!!
        form.form.edit { it.copy(title = "Parking, day 2") }
        receipt = File.createTempFile("receipt", ".pdf").apply { deleteOnExit(); writeBytes(byteArrayOf(1, 2, 3)) }
        form.form.addEvidence { PendingClaimEvidence(UploadSource(receipt, "receipt.pdf", "application/pdf", photo = false), "receipt.pdf", "file") }
        advanceUntilIdle()
        return form.filled()!!
    }

    private fun OwnEntryForms.assertOpenAsLeft(isNew: Boolean) {
        assertEquals(OwnEntriesUi("t1"), entries.value)
        val open = form.value!!
        assertEquals(entry to isNew, open.entry to open.isNew)
        val ui = open.form.ui.value!!
        assertEquals("Parking, day 2", ui.fields.title)
        assertEquals(listOf(receipt), ui.pending.map { it.source.file })
        assertEquals(0, ui.picksGone)
        assertTrue(receipt.exists())
    }

    @Test fun anEditComesBackAsItWasLeft() = runTest {
        val filled = left()
        val forms = forms()
        forms.reopen(sheet(entry), filled)
        advanceUntilIdle()
        forms.assertOpenAsLeft(isNew = false)
    }

    /** A new entry is not on the sheet yet: it is never taken for one that has gone. */
    @Test fun aNewEntryComesBackThoughItIsNotOnTheSheet() = runTest {
        val filled = left(isNew = true)
        val forms = forms()
        forms.reopen(sheet(), filled)
        advanceUntilIdle()
        forms.assertOpenAsLeft(isNew = true)
    }

    @Test fun withoutTheFormsWordsItWaitsAndTryAgainOpensIt() = runTest {
        val filled = left()
        var answer: EntryFormWords? = null
        val forms = forms(load = { answer })
        repeat(2) {
            forms.reopen(sheet(entry), filled)
            advanceUntilIdle()
            assertEquals(OwnEntriesUi("t1", waiting = filled), forms.entries.value)
            assertNull(forms.form.value)
            assertTrue(receipt.exists())
        }
        answer = words
        forms.reopen(sheet(entry), filled)
        advanceUntilIdle()
        forms.assertOpenAsLeft(isNew = false)
    }

    /** The page has handed the kept form over by then: with nobody signed in yet it must not be lost without a word. */
    @Test fun withNobodySignedInYetItWaitsToo() = runTest {
        for (missing in listOf("rules", "session")) {
            val filled = left()
            var signedIn = false
            val forms = forms(rules = { signedIn || missing != "rules" }, session = { signedIn || missing != "session" })
            forms.reopen(sheet(entry), filled)
            advanceUntilIdle()
            assertEquals(missing, OwnEntriesUi("t1", waiting = filled), forms.entries.value)
            assertTrue(missing, receipt.exists())
            signedIn = true
            forms.reopen(sheet(entry), filled)
            advanceUntilIdle()
            forms.assertOpenAsLeft(isNew = false)
        }
    }

    @Test fun cancelGivesItUpWithItsFiles() = runTest {
        val filled = left()
        val forms = forms(load = { null })
        forms.reopen(sheet(entry), filled)
        advanceUntilIdle()
        forms.giveUp()
        assertEquals(OwnEntriesUi("t1"), forms.entries.value)
        advanceUntilIdle()
        assertFalse(receipt.exists())
    }

    /** The page is left while the rulebook is still asked: the form does not open over nothing afterwards. */
    @Test fun givenUpWhileTheRulebookIsAskedItDoesNotOpen() = runTest {
        val filled = left()
        val asked = CompletableDeferred<EntryFormWords?>()
        val forms = forms(load = { asked.await() })
        forms.reopen(sheet(entry), filled)
        advanceUntilIdle()
        forms.giveUp()
        asked.complete(words)
        advanceUntilIdle()
        assertNull(forms.form.value)
        assertEquals(OwnEntriesUi("t1"), forms.entries.value)
        assertFalse(receipt.exists())
    }

    /** Leaving a page with nothing waiting deletes nothing, an open form's files least of all. */
    @Test fun anOpenFormsFilesAreNotGivenUp() = runTest {
        val filled = left()
        val forms = forms()
        forms.reopen(sheet(entry), filled)
        advanceUntilIdle()
        forms.giveUp()
        advanceUntilIdle()
        forms.assertOpenAsLeft(isNew = false)
    }

    /** The red words under the tiles are not the next visit's (the iPhone's go with its view); a change being saved and a box not read yet stay. */
    @Test fun whatTheLastChangeSaidGoesWithThePage() = runTest {
        val forms = forms()
        fun closedOver(ui: OwnEntriesUi): OwnEntriesUi {
            forms.entries.value = ui
            forms.pageClosed(setOf("t1"))
            return forms.entries.value
        }
        assertEquals(OwnEntriesUi("t1"), closedOver(OwnEntriesUi("t1", message = "Could not save")))
        for (stays in listOf(OwnEntriesUi("t1", busy = true), OwnEntriesUi("t1", gone = goneWords))) assertEquals(stays, closedOver(stays))
    }

    /** A delete failed after its page had closed: another sheet that opens and closes meanwhile does not take the words along. */
    @Test fun whatWasSaidAboutASheetWaitsForThatSheet() = runTest {
        val filled = left()
        val forms = forms()
        for (waits in listOf(OwnEntriesUi("t1", message = "Could not delete"), OwnEntriesUi("t1", waiting = filled))) {
            forms.entries.value = waits
            forms.pageClosed(setOf("t2", "claims|sam"))
            assertEquals(waits, forms.entries.value)
        }
        advanceUntilIdle()
        assertTrue("nor the files picked for it", receipt.exists())
        forms.pageClosed(setOf("t1"))
        assertEquals(OwnEntriesUi("t1"), forms.entries.value)
    }

    /** Edit was pressed and the page closed before the form's words came: no form opens by itself over the next sheet. */
    @Test fun aFormAskedForOnAPageThatClosedDoesNotOpen() = runTest {
        val forms = forms()
        forms.open(sheet(entry), entry, isNew = false)
        forms.pageClosed(setOf("t1"))
        advanceUntilIdle()
        assertNull(forms.form.value)
        assertEquals("nothing holds back the next one", OwnEntriesUi(), forms.entries.value)
        forms.open(sheet(entry), entry, isNew = false)
        advanceUntilIdle()
        assertNotNull(forms.form.value)
    }

    /** Known issue #1210: a save failed after its page had closed: another sheet that opens and closes does not take what was typed along. */
    @Test fun aFormHeldForOneSheetWaitsWhileAnotherOpensAndCloses() = runTest {
        val filled = left()
        val forms = forms()
        forms.reopen(sheet(entry), filled)
        advanceUntilIdle()
        forms.pageClosed(setOf("t2", "claims|sam"))
        forms.assertOpenAsLeft(isNew = false)
        // Its own page: the form closes, which lets its files go.
        val held = forms.form.value!!
        forms.pageClosed(setOf("t1"))
        assertNull(forms.form.value)
        assertNull(held.form.ui.value)
    }

    /** One of another sheet does not stop the form asked for now; a second press on this sheet's still opens nothing new. */
    @Test fun aFormHeldForAnotherSheetGivesWayToTheOneAskedFor() = runTest {
        val forms = forms()
        forms.open(sheet(entry), entry, isNew = false)
        advanceUntilIdle()
        val first = forms.form.value!!
        forms.open(sheet(entry), entry, isNew = false)
        advanceUntilIdle()
        assertTrue(first === forms.form.value)
        forms.open(sheet(entry).let { it.copy(request = it.request.copy(documentId = "t2")) }, entry, isNew = false)
        advanceUntilIdle()
        assertEquals("t2", forms.form.value!!.documentId)
        assertNull("the one before is closed", first.form.ui.value)
    }

    @Test fun anEntryThatLeftTheSheetIsSaidInABoxUntilItIsRead() = runTest {
        val filled = left()
        val forms = forms()
        forms.reopen(sheet(), filled)
        advanceUntilIdle()
        assertEquals(OwnEntriesUi("t1", gone = goneWords), forms.entries.value)
        assertNull(forms.form.value)
        assertFalse(receipt.exists())
        forms.goneRead()
        assertEquals(OwnEntriesUi("t1"), forms.entries.value)
    }

    /** Nothing may go before the person can be told why. */
    @Test fun withoutTheWordsForAGoneEntryNothingGoes() = runTest {
        val filled = left()
        val engine = Engine(answers = false)
        val forms = forms(engine)
        forms.reopen(sheet(), filled)
        advanceUntilIdle()
        assertEquals(OwnEntriesUi("t1", waiting = filled), forms.entries.value)
        assertTrue(receipt.exists())
        // Try again, with the words this time.
        engine.answers = true
        forms.reopen(sheet(), filled)
        advanceUntilIdle()
        assertEquals(OwnEntriesUi("t1", gone = goneWords), forms.entries.value)
    }

    /** Edit pressed on an entry that has just gone: no form was lost, so the sheet's own line says it. */
    @Test fun editOnAnEntryThatHasGoneSaysSoOnTheSheet() = runTest {
        val engine = Engine()
        val forms = forms(engine)
        forms.open(sheet(), entry, isNew = false)
        advanceUntilIdle()
        assertEquals(OwnEntriesUi("t1", message = goneWords), forms.entries.value)
        engine.answers = false
        forms.open(sheet(), entry, isNew = false)
        advanceUntilIdle()
        assertEquals(OwnEntriesUi("t1", message = "no rules"), forms.entries.value)
    }

    /** A sheet nobody could read looks as if it had no entries: nothing is looked for in it. */
    @Test fun anUnreadSheetHasNoEntriesToLookIn() {
        fun page(unread: Boolean): PageState<SheetDetail> = PageState.Ready(SheetDetail(
            documentId = "t1", personName = "Sam Self", startDayKey = "2026-12-01", endDayKey = "2026-12-15", revisionLabel = "", exists = !unread, unread = unread, bucket = "awaiting",
            operativeSigned = false, operativeSignedBy = "", operativeSignedDayKey = null, managerSigned = false, managerSignedBy = "", managerSignedDayKey = null,
            payVisible = true, priceWork = emptyList(), expenses = emptyList(), labourTotal = null, extrasTotal = null, total = null, managerNote = null,
            ownEntries = sheet(),
        ))
        assertNull(page(unread = true).entriesRead())
        assertNotNull(page(unread = false).entriesRead())
        assertNull(PageState.Loading.entriesRead())
    }

    /** The next form keeps "Your signature was removed" on the sheet; leaving the page ends it, as on the iPhone. */
    @Test fun theNextFormKeepsWhatIsSaidOfTheSignature() = runTest {
        val forms = forms()
        forms.entries.value = OwnEntriesUi("t1", signatureRemoved = "Signature removed")
        forms.open(sheet(entry), entry, isNew = false)
        assertEquals("while its words are read", "Signature removed", forms.entries.value.signatureRemoved)
        advanceUntilIdle()
        assertEquals(OwnEntriesUi("t1", signatureRemoved = "Signature removed"), forms.entries.value)
        forms.pageClosed(setOf("t1"))
        assertEquals(OwnEntriesUi("t1"), forms.entries.value)
    }
}
