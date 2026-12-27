package us.projectplanner.android.ui.site

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.HsNewDocument
import us.projectplanner.android.data.HsUploadOutcome
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.files.FakeRedraw
import us.projectplanner.android.ui.files.PLACE
import us.projectplanner.android.ui.files.photoWithPlace
import us.projectplanner.android.ui.files.pickChecks
import java.io.File

/**
 * The state behind "Upload RAMS", "Add H&S Document" and "Upload Toolbox Talk" (parity A54): what Save hands over, when
 * the page closes, and what becomes of the picked file's copy. The engine and the writes are fakes; the writes are
 * core/data `HealthSafetyUploadsTest`'s.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HealthSafetyUploadControllerTest {
    private class Canned(private val silent: Set<String> = emptySet()) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
            fun json(text: String): JsonElement = Json.parseToJsonElement(text)
            return RuleAnswer.Value(when (function) {
                "uploadAllowedHint" -> JsonPrimitive("PDF or photo up to 10 MB")
                "STAFF_TRADE_TYPES" -> json("""[{"value":"Electrician","label":"Electrician"},{"value":"Other","label":"Other"}]""")
                "toolboxTalkPicker" -> json("""{"countText":"2 talks","trades":["All","General","Electrical","Roofing"],"groups":[],"searchPlaceholder":"Search talks","emptyText":"No talks found"}""")
                "dayKeyInOrganizationZone" -> JsonPrimitive("2026-12-24")
                "healthSafetyCategoryText" -> JsonPrimitive("the words of " + args[0].jsonPrimitive.content)
                "HEALTH_SAFETY_ISSUABLE_TEXT" -> JsonPrimitive("Issuable to client")
                "taskDateText" -> JsonPrimitive("day " + args[0].jsonPrimitive.content)
                else -> return RuleAnswer.NoAnswer("not canned: $function")
            })
        }
    }

    private class FakeUploads : HealthSafetyUploadController.Uploads {
        val saved = mutableListOf<Pair<HsNewDocument, UploadSource?>>()
        var checked: UploadCheckResult = UploadCheckResult.Allowed("application/pdf")
        var outcome: HsUploadOutcome = HsUploadOutcome.Saved
        /** Holds the save until it completes. */
        var gate: CompletableDeferred<Unit>? = null
        /** The row is on its way: cancelling no longer stops it (`HealthSafetyUploads.save`). */
        var pastStopping = false
        override val picks = pickChecks { checked }
        override suspend fun isPdf(contentType: String) = contentType == "application/pdf"
        override suspend fun save(document: HsNewDocument, file: UploadSource?): HsUploadOutcome {
            saved += document to file
            if (pastStopping) withContext(NonCancellable) { gate?.await() } else gate?.await()
            return outcome
        }
    }

    private val uploads = FakeUploads()
    private val discarded = mutableListOf<UploadSource>()
    private val redraw = FakeRedraw()
    private var ids = 0

    private fun file(name: String) = UploadSource(File(name), name, "application/pdf", photo = false)

    private fun TestScope.controller(engine: RulebookEngine = Canned()): HealthSafetyUploadController {
        val scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        val controller = HealthSafetyUploadController(
            engine, "Europe/London", scope, uploads, redraw = redraw, discard = { discarded += it }, nowMs = { 0L }, newId = { "ID-${++ids}" },
        )
        scope.launch { controller.page.collect {} }
        return controller
    }

    /** Known issue #1392: another company opens while a document is sent, and its page's own scope ends. */
    @Test fun aSaveGoesOnWhenThePageIsGone() = runTest {
        for (end in listOf(HsUploadOutcome.Saved, HsUploadOutcome.Failed("refused"))) {
            uploads.saved.clear()
            discarded.clear()
            uploads.outcome = end
            val gate = CompletableDeferred<Unit>().also { uploads.gate = it }
            val page = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
            val c = HealthSafetyUploadController(
                Canned(), "Europe/London", page, uploads, redraw = redraw, discard = { discarded += it }, nowMs = { 0L }, newId = { "ID-1" },
                sendScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
            )
            page.launch { c.page.collect {} }
            c.open(HsUploadKind.Rams)
            c.edit { it.copy(title = "Roof RAMS") }
            val pdf = file("roof.pdf").also { c.pick(it) }
            val told = mutableListOf<HsUploadOutcome>()
            c.save { told += it }
            page.cancel()
            c.pageGone()
            assertTrue("$end: still going", c.saving.value)
            assertEquals("its file is still needed", emptyList<UploadSource>(), discarded)
            gate.complete(Unit)
            assertEquals(listOf(end), told)
            assertEquals("the copy goes, whatever came of it", listOf(pdf), discarded)
            assertFalse(c.saving.value)
        }
    }

    /** With nothing being saved the page takes its picked file's copy with it, as before. */
    @Test fun aPageThatIsGoneTakesItsPickedFile() = runTest {
        val c = controller()
        c.open(HsUploadKind.Rams)
        val pdf = file("roof.pdf").also { c.pick(it) }
        c.pageGone()
        assertNull(c.form.value)
        assertEquals(listOf(pdf), discarded)
        assertEquals(emptyList<Any>(), uploads.saved)
    }

    private suspend fun HealthSafetyUploadController.pick(source: UploadSource) = picked(pickStarted()!!, source)

    private val HealthSafetyUploadController.ready get() = (page.value as PageState.Ready).value

    @Test fun aRamsStartsOnTodayWithNoTradeAndOffersTheRulebooks() = runTest {
        val c = controller()
        c.open(HsUploadKind.Rams)
        assertEquals(listOf("General", "Electrician", "Other"), c.ready.trades.map { it.value })
        assertEquals("2026-12-24" to "day 2026-12-24", c.ready.reviewDay to c.ready.reviewText)
        assertEquals("PDF or photo up to 10 MB", c.ready.hint)
        c.save()
        assertEquals("no title: nothing is handed over", emptyList<Any>(), uploads.saved)
        c.edit { it.copy(title = "  Roof RAMS ", reviewDay = "2027-01-04") }
        assertEquals("day 2027-01-04", c.ready.reviewText)
        c.save()
        assertEquals(HsNewDocument.Rams("ID-1", "Roof RAMS", "General", "2027-01-04") to null, uploads.saved.single())
        assertNull("the page closes once saved", c.form.value)
        assertNull("and says nothing", c.outcome.value)
    }

    @Test fun anotherDocumentKeepsWhatWasTypedAndSwitched() = runTest {
        val c = controller()
        c.open(HsUploadKind.Other)
        assertEquals("its trade is typed", emptyList<Any>(), c.ready.trades)
        assertEquals(HS_DOCUMENT_CATEGORIES.map { it to "the words of $it" }, c.ready.categories.map { it.value to it.label })
        assertEquals("Issuable to client", c.ready.issuableLabel)
        c.edit { it.copy(title = "COSHH", trade = " Electrical ", category = "site_wide", issuableToClient = false) }
        val pdf = file("coshh.pdf")
        c.pick(pdf)
        c.save()
        assertEquals(HsNewDocument.Other("ID-1", "COSHH", "Electrical", "site_wide", false) to pdf, uploads.saved.single())
        assertEquals("the copy is deleted once saved", listOf(pdf), discarded)
    }

    @Test fun aTalkNeedsItsPdfTitleAndDescriptionAndGeneralIsNoTrade() = runTest {
        val c = controller()
        c.open(HsUploadKind.Talk)
        assertEquals("the library's groups, without All", listOf("General", "Electrical", "Roofing"), c.ready.trades.map { it.value })
        c.edit { it.copy(title = "Site rules", purpose = "What to know") }
        c.save()
        assertEquals(emptyList<Any>(), uploads.saved)
        c.pick(file("talk.pdf"))
        c.save()
        c.open(HsUploadKind.Talk)
        c.edit { it.copy(title = "Roof rules", purpose = "What to know", trade = "Roofing") }
        c.pick(file("roof.pdf"))
        c.save()
        assertEquals(
            listOf(
                HsNewDocument.Talk("ID-1", "Site rules", "General", null, "What to know"),
                HsNewDocument.Talk("ID-2", "Roof rules", "Roofing", "Roofing", "What to know"),
            ),
            uploads.saved.map { it.first },
        )
    }

    @Test fun aFileThatIsNotTakenIsDeletedAndSaysWhy() = runTest {
        val c = controller()
        c.open(HsUploadKind.Talk)
        val good = file("talk.pdf").also { c.pick(it) }
        val photo = photoWithPlace("photo.jpg")
        uploads.checked = UploadCheckResult.Allowed("image/jpeg")
        c.pick(photo)
        assertEquals(HsPickProblem.PdfNeeded, c.form.value!!.problem)
        assertEquals("the earlier file stays", good, c.form.value!!.file)
        assertFalse(photo.file.exists())
        assertEquals(listOf(redraw.of(photo)), discarded.map { it.file })
        // Nor does one the phone can't read get other words: a talk takes a PDF only.
        redraw.unreadable = { true }
        c.pick(photoWithPlace("photo.heic"))
        assertEquals(HsPickProblem.PdfNeeded, c.form.value!!.problem)
        uploads.checked = UploadCheckResult.Refused("This file is too large.")
        val large = photoWithPlace("photo.jpg")
        c.pick(large)
        assertEquals(HsPickProblem.Refused("This file is too large."), c.form.value!!.problem)
        assertFalse(large.file.exists())
        c.close()
        assertEquals("closing deletes the copy too", listOf(redraw.of(photo), good.file), discarded.map { it.file })
    }

    /** A photo with the place it was taken is saved without it, a HEIC's too; one the phone can't read is never taken. */
    @Test fun aPhotoThatKeepsItsLocationIsNeverTakenAndANewPickReplacesTheOld() = runTest {
        for (kind in listOf(HsUploadKind.Rams, HsUploadKind.Other)) {
            val c = controller()
            c.open(kind)
            c.edit { it.copy(title = "Roof") }
            uploads.saved.clear()
            discarded.clear()
            uploads.checked = UploadCheckResult.Allowed("image/heic")
            redraw.unreadable = { true }
            val first = photoWithPlace("a.heic")
            c.pick(first)
            assertEquals(HsPickProblem.PhotoUnreadable to null, c.form.value!!.problem to c.form.value!!.file)
            redraw.unreadable = { false }
            val second = photoWithPlace("b.heic").also { c.pick(it) }
            assertNull(c.form.value!!.problem)
            val third = photoWithPlace("c.heic").also { c.pick(it) }
            assertEquals("c.jpg" to redraw.of(third), c.form.value!!.file!!.let { it.fileName to it.file })
            assertEquals(listOf(redraw.of(second)), discarded.map { it.file })
            assertTrue("no photo as it was picked is left", listOf(first, second, third).none { it.file.exists() })
            c.save()
            assertFalse(PLACE in uploads.saved.single().second!!.file.readText())
        }
    }

    @Test fun aPickThatArrivesAfterThePageClosedIsDeleted() = runTest {
        val c = controller()
        c.open(HsUploadKind.Rams)
        val page = c.pickStarted()!!
        c.close()
        assertNull("no page takes a pick", c.pickStarted())
        val late = file("late.pdf").also { c.picked(page, it) }
        assertEquals(listOf(late), discarded)
        assertNull(c.form.value)
        // Nor does the next page: it never asked for this file.
        c.open(HsUploadKind.Other)
        val next = c.form.value
        val later = file("later.pdf").also { c.picked(page, it) }
        c.pickFailed(page, HsPickProblem.Unreadable)
        assertEquals(listOf(late, later), discarded)
        assertEquals(next, c.form.value)
    }

    /** As on the other forms (known issue #1131): a file that does not come holds neither Save nor the next pick. */
    @Test fun stopWaitingFreesThePageAndTheFileThatComesLateIsDeleted() = runTest {
        val c = controller()
        c.open(HsUploadKind.Rams)
        c.edit { it.copy(title = "Roof RAMS") }
        val first = file("first.pdf").also { c.pick(it) }
        val slow = c.pickStarted()!!
        assertTrue(c.wanted(slow))
        assertFalse("Save waits for it", c.form.value!!.complete)
        c.stopWaiting()
        assertFalse("its copy is stopped", c.wanted(slow))
        val free = c.form.value!!
        assertEquals("what was typed and the file from before stay", Triple("Roof RAMS", first, true), Triple(free.title, free.file, free.complete))
        val late = file("late.pdf").also { c.picked(slow, it) }
        c.pickFailed(slow, HsPickProblem.Unreadable)
        assertEquals("nothing comes of it, and nothing is said", free, c.form.value)
        // Another picked meanwhile is the one meant.
        val next = c.pickStarted()!!
        val later = file("later.pdf").also { c.picked(slow, it) }
        assertTrue("still waiting for the new one", c.wanted(next))
        val second = file("second.pdf").also { c.picked(next, it) }
        assertEquals(second, c.form.value!!.file)
        assertEquals(listOf(late, later, first), discarded)
    }

    @Test fun aSaveThatFailedKeepsThePageAndItsIdSoAnotherPressAddsNothingTwice() = runTest {
        val c = controller()
        c.open(HsUploadKind.Rams)
        c.edit { it.copy(title = "Roof RAMS") }
        val pdf = file("roof.pdf").also { c.pick(it) }
        val heard = mutableListOf<HsUploadOutcome>()
        uploads.outcome = HsUploadOutcome.Unconfirmed
        c.save { heard += it }
        assertEquals(HsUploadEnd(HsUploadKind.Rams, HsUploadOutcome.Unconfirmed), c.outcome.value)
        assertNotNull(c.form.value)
        assertEquals(emptyList<Any>(), discarded)
        c.dismissOutcome()
        uploads.outcome = HsUploadOutcome.AlreadySaved
        c.save { heard += it }
        assertEquals("the same row and file", listOf("ID-1", "ID-1"), uploads.saved.map { it.first.id })
        assertNull(c.form.value)
        assertEquals("it says it was there", HsUploadEnd(HsUploadKind.Rams, HsUploadOutcome.AlreadySaved), c.outcome.value)
        assertEquals(listOf(pdf), discarded)
        assertEquals(listOf(HsUploadOutcome.Unconfirmed, HsUploadOutcome.AlreadySaved), heard)
    }

    @Test fun oneSaveAtATimeAndClosingStopsIt() = runTest {
        val c = controller()
        c.open(HsUploadKind.Rams)
        c.edit { it.copy(title = "Roof RAMS") }
        val pdf = file("roof.pdf").also { c.pick(it) }
        uploads.gate = CompletableDeferred()
        c.save()
        c.save()
        assertEquals(1 to true, uploads.saved.size to c.saving.value)
        c.edit { it.copy(title = "Changed while saving") }
        assertEquals("Roof RAMS", c.form.value!!.title)
        c.close()
        assertEquals(null to false, c.form.value to c.saving.value)
        assertEquals(listOf(pdf), discarded)
        assertNull(c.outcome.value)
    }

    @Test fun aSaveThatCancelCannotStopIsToldAndTouchesNoOtherPage() = runTest {
        val ends = mapOf(HsUploadOutcome.Saved to true, HsUploadOutcome.Unconfirmed to true, HsUploadOutcome.Failed("refused") to false)
        for ((end, told) in ends) {
            discarded.clear()
            uploads.pastStopping = true
            uploads.outcome = end
            val gate = CompletableDeferred<Unit>().also { uploads.gate = it }
            val c = controller()
            c.open(HsUploadKind.Rams)
            c.edit { it.copy(title = "Roof RAMS") }
            val pdf = file("roof.pdf").also { c.pick(it) }
            c.save()
            c.close()
            assertNull(c.form.value)
            c.open(HsUploadKind.Other)
            assertNull("no page opens over a save still ending", c.form.value)
            gate.complete(Unit)
            assertEquals("$end", if (told) HsUploadEnd(HsUploadKind.Rams, end, closed = true) else null, c.outcome.value)
            assertEquals("the copy goes with its page", listOf(pdf), discarded)
            c.open(HsUploadKind.Other)
            c.edit { it.copy(title = "COSHH") }
            assertEquals("the next page works", "COSHH", c.form.value!!.title)
        }
    }

    @Test fun withoutTheRulesThePageSaysSo() = runTest {
        val asked = listOf("uploadAllowedHint", "STAFF_TRADE_TYPES", "dayKeyInOrganizationZone", "taskDateText").map { it to HsUploadKind.Rams } +
            listOf("healthSafetyCategoryText", "HEALTH_SAFETY_ISSUABLE_TEXT").map { it to HsUploadKind.Other }
        for ((silent, kind) in asked) {
            val c = controller(Canned(setOf(silent)))
            c.open(kind)
            assertEquals(silent, PageState.RulesUnavailable, c.page.value)
            c.edit { it.copy(title = "Roof RAMS") }
            c.save()
        }
        assertEquals(emptyList<Any>(), uploads.saved)
    }

    /** Known issue #810: Android closed the app behind the file picker. */
    @Test fun theFormComesBackWithItsFileAndTheIdItHad() = runTest {
        val copy = File.createTempFile("coshh", ".pdf").apply { writeText("pdf"); deleteOnExit() }
        val pdf = UploadSource(copy, "coshh.pdf", "application/pdf", photo = false)
        val c = controller()
        assertNull("no form", c.filled())
        c.open(HsUploadKind.Other)
        c.edit { it.copy(title = "COSHH", trade = "Electrical", category = "site_wide", issuableToClient = false, purpose = "p", reviewDay = "2027-01-04") }
        c.pick(pdf)
        val kept = c.filled()!!

        val back = controller()
        back.reopen(kept)
        assertEquals("as it was, the file too", c.form.value, back.form.value)
        back.save()
        assertEquals("ID-1", (uploads.saved.single().first as HsNewDocument.Other).id)

        // The file is gone from the phone: the page says so, and the rest is still there.
        copy.delete()
        val without = controller()
        without.reopen(kept)
        assertEquals(c.form.value!!.copy(file = null, problem = HsPickProblem.Unreadable), without.form.value)
    }

    @Test fun anOpenFormStaysAndOneBeingSavedIsNotKept() = runTest {
        val c = controller()
        c.open(HsUploadKind.Rams)
        c.edit { it.copy(title = "Roof") }
        val kept = c.filled()!!
        val open = controller()
        open.open(HsUploadKind.Talk)
        open.reopen(kept)
        assertEquals("a turn of the phone", HsUploadKind.Talk, open.form.value?.kind)
        val other = controller()
        other.reopen("not a form")
        assertNull(other.form.value)
        uploads.gate = CompletableDeferred()
        c.save()
        assertNull("it could be saved twice", c.filled())
    }
}
