package us.projectplanner.android.ui.materials

import us.projectplanner.android.data.write.ServerConfirmation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.MaterialLineEditing
import us.projectplanner.android.data.MaterialLineInput
import us.projectplanner.android.data.MaterialLineSave
import us.projectplanner.android.data.MaterialSuggestion
import us.projectplanner.android.data.MaterialSuggestionPool
import us.projectplanner.android.data.MaterialSuggestions
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.data.ReadState
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.nav.LeftPage

/**
 * Add material / Edit material and a line's Delete (parity A48). The units and the permission words are the rulebook's
 * (`MATERIAL_ORDER_UNITS`, `MATERIAL_ORDER_UNIT_DETAILS`, `OFFLINE_SYNC_RESULT_DETAIL_PERMISSION` from
 * `material-catalogue-canned.json`, produced with node from the packed `canonical-business.js`); the writes are a fake
 * [MaterialLineEditing] answering each outcome, so these tests check only what the sheet shows, what it hands over and
 * when it closes. The writes themselves are `MaterialLineEditorTest`'s.
 *
 * The controller runs on `backgroundScope` (its connection watch never ends), and `advanceUntilIdle()` does not run
 * background-only work, so each test uses `UnconfinedTestDispatcher`, as `WholesalerEditorControllerTest` does.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MaterialLineEditorControllerTest {
    private val canned: JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/material-catalogue-canned.json")!!.readText()).jsonObject

    /** [until]: the answers wait for it, as a rulebook that is still starting. */
    private class Canned(
        private val calls: List<JsonObject>, private val silent: Set<String> = emptySet(), private val until: CompletableDeferred<Unit>? = null,
    ) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            until?.await()
            return answer(function, args)
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
            until?.await()
            return calls.map { answer(it.function, it.args) }
        }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
            val hit = calls.firstOrNull { it["function"]!!.jsonPrimitive.content == function && it["args"] == args }
                ?: return RuleAnswer.NoAnswer("not canned: $function $args")
            return RuleAnswer.Value(hit["answer"]!!)
        }
    }

    /** Answers the units late, and to a sheet already closed as well: one of [gates] for each sheet, in the order they open. */
    private class LateUnits(private val rules: RulebookEngine, private val gates: ArrayDeque<CompletableDeferred<Unit>>) : RulebookEngine by rules {
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
            if (calls.any { it.function == "MATERIAL_ORDER_UNITS" }) {
                val gate = gates.removeFirst()
                withContext(NonCancellable) { gate.await() }
            }
            return rules.batch(calls)
        }
    }

    private class FakeEditing(online: Boolean = true) : MaterialLineEditing {
        override val connection = MutableStateFlow(online)
        val answers = ArrayDeque<MaterialLineSave>()
        /** A slow connection: when set, a save answers with it, once it is completed. */
        var hold: CompletableDeferred<MaterialLineSave>? = null
        /** Saves and deletes that ran to their answer. */
        var finished = 0
        val created = mutableListOf<MaterialLineInput>()
        val updated = mutableListOf<List<Any?>>()
        val deleted = mutableListOf<String>()
        override suspend fun blocked(): MaterialLineSave? =
            if (connection.value) null else MaterialLineSave.OnlineOnly("Connect to the internet to change this")
        val kinds = mutableListOf<String?>()
        override suspend fun create(session: Session, jobId: String, input: MaterialLineInput, kind: String?): MaterialLineSave {
            created += input
            kinds += kind
            return (hold?.await() ?: answers.removeFirst()).also { finished++ }
        }
        val against = mutableListOf<Pair<List<JsonObject>?, Boolean>>()
        override suspend fun add(session: Session, jobId: String, input: MaterialLineInput, catalogue: List<JsonObject>?, addAnyway: Boolean, kind: String?): MaterialLineSave {
            against += catalogue to addAnyway
            return create(session, jobId, input, kind)
        }
        override suspend fun update(
            session: Session, jobId: String, id: String, input: MaterialLineInput, opened: MaterialLineInput,
            openedEditor: Pair<String?, String?>, catalogue: List<JsonObject>?,
        ): MaterialLineSave {
            updated += listOf(id, input, opened, openedEditor)
            return (hold?.await() ?: answers.removeFirst()).also { finished++ }
        }
        override suspend fun delete(session: Session, id: String): MaterialLineSave {
            deleted += id
            return (hold?.await() ?: answers.removeFirst()).also { finished++ }
        }
    }

    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    private fun engine(silent: Set<String> = emptySet(), until: CompletableDeferred<Unit>? = null) =
        Canned(canned["calls"]!!.jsonArray.map { it.jsonObject }, silent, until)

    private fun TestScope.controller(editing: FakeEditing, rules: RulebookEngine = engine()) =
        MaterialLineEditorController(rules, editing, MaterialSuggestions(rules), backgroundScope, session, "job1", onSaved = { savedDays += it }, jobKind = "smallWorks")

    private val savedDays = mutableListOf<String>()

    private val drumItem = MaterialSuggestion(
        id = "cat:cat1", fromCatalogue = true, name = "Cable 2.5mm", brand = "Prysmian", brandText = "Prysmian",
        productCode = "CB25", unitLabel = "Drum", content = "50 m", size = "2.5mm", sizeText = "2.5mm", category = "Electrical",
        orderUnit = "Drum", contentAmount = "50", contentMeasure = "m", catalogueItemId = "cat1",
    )

    @Test fun anAddStartsAsOneEachOnTheDayShownAndSavesADraft() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += MaterialLineSave.Saved }
        val c = controller(editing)
        c.openNew("2026-12-21")
        advanceUntilIdle()
        val ui = c.editor.value!!
        assertNull(ui.opened)
        assertEquals("1", ui.form.quantity)
        assertEquals("Each", ui.form.orderUnit)
        assertEquals("2026-12-21", ui.form.dayKey)
        assertFalse("no name yet", ui.saveEnabled)
        c.change(ui.form.copy(name = "Glue", query = "Glue", prefersCustom = true))
        assertTrue(c.editor.value!!.saveEnabled)
        c.save()
        advanceUntilIdle()
        val saved = editing.created.single()
        assertEquals("Glue", saved.name)
        assertEquals("draft", saved.status)
        assertEquals("the page's own collection, for who is told", listOf<String?>("smallWorks"), editing.kinds)
        assertEquals("Other", saved.category)
        assertNull("a saved line closes the sheet", c.editor.value)
    }

    @Test fun aSavedLinesDayIsGivenBack() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += MaterialLineSave.Failed("no"); answers += MaterialLineSave.Saved }
        val c = controller(editing)
        c.openNew("2026-12-21")
        advanceUntilIdle()
        c.change(c.editor.value!!.form.copy(name = "Glue", dayKey = "2026-12-23"))
        c.save()
        assertEquals("not for a save that failed", emptyList<String>(), savedDays)
        c.save()
        assertEquals(listOf("2026-12-23"), savedDays)
    }

    @Test fun aDuplicateAsksAndAddAnywaySaves() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += MaterialLineSave.Duplicate("Add anyway?"); answers += MaterialLineSave.Saved }
        val c = controller(editing)
        c.openNew("2026-12-21")
        advanceUntilIdle()
        val held = canned["refs"]!!.jsonObject["catalogue"]!!.jsonArray.map { it.jsonObject }
        c.setCatalogue(ReadState.Ready(held), listOf("Electrical"))
        c.change(c.editor.value!!.form.copy(name = "Cable"))
        c.save()
        assertEquals(MaterialLineAlert.Duplicate("Add anyway?"), c.alert.value)
        assertEquals("Cable", c.editor.value!!.form.name)
        c.addAnyway()
        assertEquals(listOf<Pair<List<JsonObject>?, Boolean>>(held to false, held to true), editing.against)
        assertNull(c.editor.value)
    }

    /** A catalogue read from this phone, or one that failed, is never what a material is checked against or joins. */
    @Test fun aCatalogueThatDidNotLoadIsNotHandedOver() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing()
        val c = controller(editing)
        for (state in listOf(ReadState.Loading, ReadState.Ready(emptyList<JsonObject>(), fromCache = true), ReadState.Ready(emptyList<JsonObject>(), failedSources = 1))) {
            editing.answers += MaterialLineSave.Saved
            c.openNew("2026-12-21")
            advanceUntilIdle()
            c.setCatalogue(state, emptyList())
            c.change(c.editor.value!!.form.copy(name = "Glue"))
            c.save()
        }
        assertEquals(listOf(null, null, null), editing.against.map { it.first })
    }

    @Test fun aRefusedSaveKeepsTheSheetAndSaysWhy() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += MaterialLineSave.Invalid("Enter a quantity above 0.") }
        val c = controller(editing)
        c.openNew("2026-12-21")
        advanceUntilIdle()
        c.change(c.editor.value!!.form.copy(name = "Glue"))
        c.save()
        advanceUntilIdle()
        assertEquals(MaterialLineAlert.SaveFailed("Enter a quantity above 0."), c.alert.value)
        assertEquals("Glue", c.editor.value!!.form.name)
    }

    /**
     * Owner decision 17 Nov ("A save never sticks on Saving…") and iOS's Cancel, never greyed out: a slow save does not
     * hold the person in the sheet. It carries on, a sheet opened since is left alone, and a late answer that is not a save
     * says so (a duplicate has no sheet to "Add anyway" from, so its words with OK).
     */
    @Test fun cancelDuringASaveClosesTheSheetAndALateFailureStillSaysSo() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing()
        val c = controller(editing)
        for ((late, said) in listOf(
            MaterialLineSave.Failed("permission-denied") to MaterialLineAlert.SaveFailed("permission-denied", "Glue"),
            MaterialLineSave.Duplicate("Add anyway?") to MaterialLineAlert.SaveFailed("Add anyway?", "Glue"),
            // Nothing to repeat: the words with OK only, never a Try again that does nothing.
            MaterialLineSave.RulesUnavailable to MaterialLineAlert.RulesUnavailable(retry = null, "Glue"),
        )) {
            val slow = CompletableDeferred<MaterialLineSave>()
            editing.hold = slow
            c.openNew("2026-12-21")
            advanceUntilIdle()
            c.change(c.editor.value!!.form.copy(name = "Glue"))
            c.save()
            assertTrue(c.editor.value!!.busy)
            c.cancel()
            assertNull(c.editor.value)
            c.openNew("2026-12-22")
            advanceUntilIdle()
            slow.complete(late)
            assertEquals("names the material, whose sheet has closed", said, c.alert.value)
            assertEquals("2026-12-22" to false, c.editor.value!!.let { it.form.dayKey to it.busy })
            c.dismissAlert()
            c.cancel()
        }
        // Saved after all: nothing to say, and the page is not moved to its day.
        val slow = CompletableDeferred<MaterialLineSave>()
        editing.hold = slow
        c.openNew("2026-12-21")
        advanceUntilIdle()
        c.change(c.editor.value!!.form.copy(name = "Glue"))
        c.save()
        c.cancel()
        slow.complete(MaterialLineSave.Saved)
        assertNull(c.alert.value)
        assertEquals(4, editing.created.size)
        assertTrue(savedDays.isEmpty())
    }

    /** Cancel, then Back off the page: a save once started is not dropped half way. */
    @Test fun aSaveFinishesWhenThePageIsLeftMeanwhile() = runTest(UnconfinedTestDispatcher()) {
        val slow = CompletableDeferred<MaterialLineSave>()
        val editing = FakeEditing().apply { hold = slow }
        val rules = engine()
        val page = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + Job())
        val c = MaterialLineEditorController(rules, editing, MaterialSuggestions(rules), page, session, "job1", onSaved = { savedDays += it }, jobKind = "smallWorks")
        c.openNew("2026-12-21")
        advanceUntilIdle()
        c.change(c.editor.value!!.form.copy(name = "Glue"))
        c.save()
        c.cancel()
        page.cancel()
        assertEquals(1 to 0, editing.created.size to editing.finished)
        slow.complete(MaterialLineSave.Saved)
        assertEquals(1, editing.finished)
    }

    @Test fun offlineSaveIsGreyedOutWithTheRulebooksWords() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(FakeEditing(online = false))
        c.openNew("2026-12-21")
        advanceUntilIdle()
        c.change(c.editor.value!!.form.copy(name = "Glue"))
        assertEquals("Connect to the internet to change this", c.editor.value!!.blocked)
        assertFalse(c.editor.value!!.saveEnabled)
    }

    /** The sheet can be typed in while its units are still being read: they must not put back the line as opened. */
    @Test fun whatIsTypedWhileTheSheetOpensIsKept() = runTest(UnconfinedTestDispatcher()) {
        val read = CompletableDeferred<Unit>()
        val c = controller(FakeEditing(), engine(until = read))
        c.openNew("2026-12-21")
        assertTrue("still reading the units", c.editor.value!!.busy)
        c.change(c.editor.value!!.form.copy(name = "Glue", quantity = "3"))
        read.complete(Unit)
        advanceUntilIdle()
        assertEquals("Glue" to "3", c.editor.value!!.form.let { it.name to it.quantity })
        assertTrue(c.editor.value!!.units!!.isNotEmpty())
        assertTrue(c.editor.value!!.saveEnabled)
    }

    @Test fun whatIsTypedWhileAStoredLineOpensIsKept() = runTest(UnconfinedTestDispatcher()) {
        val read = CompletableDeferred<Unit>()
        val c = controller(FakeEditing(), engine(until = read))
        val opened = MaterialLineOpened("line1", MaterialLineInput(name = "Glue", dayKey = "2026-12-21", quantity = "3"), null, null)
        c.openEdit(opened)
        c.change(c.editor.value!!.form.copy(notes = "Level 3"))
        read.complete(Unit)
        advanceUntilIdle()
        assertEquals("Level 3", c.editor.value!!.form.notes)
        assertEquals("Glue", c.editor.value!!.form.name)
        assertEquals("the save still compares with the line as stored", opened, c.editor.value!!.opened)
    }

    /** A drum picked while the units are still being read keeps its 50 m. */
    @Test fun whatIsInAnItemPickedWhileTheSheetOpensIsKept() = runTest(UnconfinedTestDispatcher()) {
        val read = CompletableDeferred<Unit>()
        val c = controller(FakeEditing(), engine(until = read))
        c.openNew("2026-12-21")
        c.pick(drumItem)
        read.complete(Unit)
        advanceUntilIdle()
        val form = c.editor.value!!.form
        assertEquals(drumItem, form.selected)
        assertEquals(listOf("Drum", "50", "m"), listOf(form.orderUnit, form.contentAmount, form.contentMeasure))
    }

    /** On Edit too, an item picked while the units are read is fitted to its unit, as one picked later is; a line nobody touched stays as stored. */
    @Test fun anItemPickedWhileAStoredLineOpensIsFittedToItsUnit() = runTest(UnconfinedTestDispatcher()) {
        fun MaterialLineForm.one() = listOf(orderUnit, contentAmount, contentMeasure)
        val stored = MaterialLineInput(name = "Cable", dayKey = "2026-12-21", orderUnit = "Metre", contentAmount = "50", contentMeasure = "m")
        val read = CompletableDeferred<Unit>()
        val untouched = controller(FakeEditing(), engine(until = read))
        untouched.openEdit(MaterialLineOpened("line1", stored, null, null))
        val picked = controller(FakeEditing(), engine(until = read))
        picked.openEdit(MaterialLineOpened("line2", MaterialLineInput(name = "Glue", dayKey = "2026-12-21"), null, null))
        picked.pick(drumItem.copy(orderUnit = "Metre"))
        read.complete(Unit)
        advanceUntilIdle()
        assertEquals("as stored", listOf("Metre", "50", "m"), untouched.editor.value!!.form.one())
        assertEquals("a metre has nothing in one", listOf("Metre", "", null), picked.editor.value!!.form.one())
    }

    /** Picked over a line of the same unit and measure, it is an item picked all the same; also when the units come only after Try again. */
    @Test fun anItemPickedWithTheStoredUnitAndMeasureIsFittedToo() = runTest(UnconfinedTestDispatcher()) {
        val stored = MaterialLineInput(name = "Cable", dayKey = "2026-12-21", orderUnit = "Metre", contentAmount = "50", contentMeasure = "m")
        val sameUnit = drumItem.copy(orderUnit = "Metre")
        fun MaterialLineEditorController.one() = editor.value!!.form.run { listOf(name, orderUnit, contentAmount, contentMeasure) }
        val read = CompletableDeferred<Unit>()
        val c = controller(FakeEditing(), engine(until = read))
        c.openEdit(MaterialLineOpened("line1", stored, null, null))
        c.pick(sameUnit)
        assertEquals("nothing to fit it to yet", listOf("Cable 2.5mm", "Metre", "50", "m"), c.one())
        read.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("Cable 2.5mm", "Metre", "", null), c.one())

        val silent = mutableSetOf("MATERIAL_ORDER_UNITS")
        val again = controller(FakeEditing(), engine(silent))
        again.openEdit(MaterialLineOpened("line1", stored, null, null))
        advanceUntilIdle()
        again.pick(sameUnit)
        assertNull("couldn't load the rules", again.editor.value!!.units)
        silent.clear()
        again.retryUnits()
        advanceUntilIdle()
        assertEquals(listOf("Cable 2.5mm", "Metre", "", null), again.one())
        assertFalse(again.editor.value!!.pickedUnfitted)
    }

    /** Cancel, then another line, while the first one's units are read: its late answer never puts its id under the second's words. */
    @Test fun aLateAnswerForAClosedLineLeavesTheNextOneAlone() = runTest(UnconfinedTestDispatcher()) {
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        val editing = FakeEditing().apply { answers += MaterialLineSave.Saved }
        val c = controller(editing, LateUnits(engine(), ArrayDeque(listOf(first, second))))
        c.openEdit(MaterialLineOpened("line1", MaterialLineInput(name = "Glue", dayKey = "2026-12-21"), null, null))
        c.cancel()
        val next = MaterialLineOpened("line2", MaterialLineInput(name = "Tape", dayKey = "2026-12-21"), null, null)
        c.openEdit(next)
        c.change(c.editor.value!!.form.copy(notes = "Level 3"))
        first.complete(Unit)
        advanceUntilIdle()
        assertEquals(next, c.editor.value!!.opened)
        assertTrue("its own units are still being read", c.editor.value!!.busy)
        second.complete(Unit)
        advanceUntilIdle()
        c.save()
        advanceUntilIdle()
        assertEquals(listOf<Any?>("line2"), editing.updated.map { it.first() })
        assertEquals("Level 3", (editing.updated.single()[1] as MaterialLineInput).notes)
    }

    @Test fun withoutTheUnitsTheSheetSaysTheRulesDidNotLoad() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(FakeEditing(), engine(setOf("MATERIAL_ORDER_UNITS")))
        c.openNew("2026-12-21")
        advanceUntilIdle()
        assertNull(c.editor.value!!.units)
        c.change(c.editor.value!!.form.copy(name = "Glue"))
        assertFalse(c.editor.value!!.saveEnabled)
    }

    /** The boxes show the page's own copy: each letter is in it at once, before anything else runs, so none typed fast is lost. */
    @Test fun lettersTypedFastAreAllKept() = runTest {
        val c = controller(FakeEditing())
        c.openNew("2026-12-21")
        runCurrent()
        fun type(text: String, put: (MaterialLineForm, String) -> MaterialLineForm, shown: (MaterialLineForm) -> String) {
            for (n in 1..text.length) {
                c.change(put(c.editor.value!!.form, text.take(n)))
                assertEquals(text.take(n), shown(c.editor.value!!.form))
            }
        }
        type("By the gate", { form, text -> form.copy(notes = text) }) { it.notes }
        type("12.5", { form, text -> form.copy(quantity = text) }) { it.quantity }
        type("50", { form, text -> form.copy(contentAmount = text) }) { it.contentAmount }
    }

    @Test fun aPickedCatalogueItemIsMatchedAndFitsItsUnit() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(FakeEditing())
        c.openNew("2026-12-21")
        advanceUntilIdle()
        c.pick(drumItem)
        val form = c.editor.value!!.form
        assertEquals(drumItem, form.selected)
        assertEquals("Drum", form.orderUnit)
        assertEquals("m", form.contentMeasure)
        assertFalse("ITEM DETAILS hidden until the ⚙", form.showsDetails)
        val input = form.input("draft")
        assertEquals("cat1", input.catalogueItemId)
        assertEquals("Prysmian", input.brand)
        assertEquals("Electrical", input.category)
        // After ⚙ a typed brand is this line's own; a blank one falls back to the item's.
        val overridden = form.copy(editMatched = true, brand = "Doncaster", productCode = "").input("draft")
        assertEquals("Doncaster", overridden.brand)
        assertEquals("CB25", overridden.productCode)
        c.clearMatch()
        assertNull(c.editor.value!!.form.selected)
        assertEquals("Cable 2.5mm", c.editor.value!!.form.name)
    }

    @Test fun anEditHandsOverTheLineAsOpenedAndKeepsItsStatus() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += MaterialLineSave.Saved }
        val c = controller(editing)
        val stored = MaterialLineInput(name = "Glue", dayKey = "2026-12-21", quantity = "3", status = "ordered")
        val opened = MaterialLineOpened("line1", stored, editedBy = "Ann", editedByUserId = "u9")
        c.openEdit(opened)
        advanceUntilIdle()
        assertTrue("a line without a catalogue item is a custom entry", c.editor.value!!.form.prefersCustom)
        c.change(c.editor.value!!.form.copy(notes = "Level 3"))
        c.save()
        advanceUntilIdle()
        val (id, input, before, editor) = editing.updated.single()
        assertEquals("line1", id)
        assertEquals("ordered", (input as MaterialLineInput).status)
        assertEquals("Level 3", input.notes)
        assertEquals(stored, before)
        assertEquals("Ann" to "u9", editor)
    }

    /**
     * As iOS (`onAppear`: a blank stored category shows "Other"; `resolvedCategory` saves "Other" when blank): a stored
     * line with no category opens as [MaterialLineForm.OTHER] and an edit hands over [MaterialLineForm.OTHER] against the
     * line as stored (blank), so the save writes it. Pinned to the constant, not a typed word.
     */
    @Test fun aStoredLineWithNoCategoryOpensAndSavesAsOther() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += MaterialLineSave.Saved }
        val c = controller(editing)
        val row = Json.parseToJsonElement(
            """{"id":"line1","material":"Glue","dayKey":"2026-12-21","quantity":1,"orderUnit":"Each","status":"draft"}""",
        ).jsonObject
        val opened = materialLineOpened(row)
        assertEquals("", opened.input.category)
        c.openEdit(opened)
        advanceUntilIdle()
        assertEquals(MaterialLineForm.OTHER, c.editor.value!!.form.category)
        c.change(c.editor.value!!.form.copy(notes = "Level 3"))
        c.save()
        advanceUntilIdle()
        val (_, input, before, _) = editing.updated.single()
        assertEquals(MaterialLineForm.OTHER, (input as MaterialLineInput).category)
        assertEquals("", (before as MaterialLineInput).category)
    }

    /** Known issue #1410: "No items match" was said of a catalogue this phone never read. */
    @Test fun aCatalogueThatWasNotReadIsToldToTheSheet() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(FakeEditing())
        c.openNew("2026-12-21")
        advanceUntilIdle()
        c.setPool(MaterialSuggestionPool.Empty, NotRead.WAITING)
        advanceUntilIdle()
        assertEquals(NotRead.WAITING, c.editor.value!!.catalogueUnread)
        c.setPool(MaterialSuggestionPool(listOf(drumItem), emptyList()))
        advanceUntilIdle()
        assertNull(c.editor.value!!.catalogueUnread)
    }

    @Test fun anOpenedCatalogueLineIsMatchedOnceTheCatalogueIsRead() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(FakeEditing())
        val stored = MaterialLineInput(name = "Cable 2.5mm", dayKey = "2026-12-21", orderUnit = "Drum", catalogueItemId = "cat1")
        c.openEdit(MaterialLineOpened("line1", stored, null, null))
        advanceUntilIdle()
        assertNull(c.editor.value!!.form.selected)
        c.setPool(MaterialSuggestionPool(listOf(drumItem), emptyList()))
        advanceUntilIdle()
        assertEquals(drumItem, c.editor.value!!.form.selected)
        assertTrue("its details open, as iOS", c.editor.value!!.form.editMatched)
    }

    @Test fun aDeleteRefusedForThisPersonSaysSoInTheRulebooksWords() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply { answers += MaterialLineSave.NotAllowed }
        val c = controller(editing)
        c.delete("line1", "Glue")
        advanceUntilIdle()
        assertEquals(listOf("line1"), editing.deleted)
        val alert = c.alert.value as MaterialLineAlert.DeleteFailed
        assertTrue(alert.message.isNotBlank())
        assertEquals("Glue", alert.item)
        assertTrue(c.deleting.value.isEmpty())
    }

    /** iOS `deleteMaterial` starts one for each line: a second line's Delete is not dropped while the first is on its way. */
    @Test fun aSecondLineIsDeletedWhileTheFirstIsStillOnItsWay() = runTest(UnconfinedTestDispatcher()) {
        val slow = CompletableDeferred<MaterialLineSave>()
        val editing = FakeEditing().apply { hold = slow }
        val c = controller(editing)
        c.delete("line1", "Cable")
        c.delete("line2", "Glue")
        c.delete("line1", "Cable")
        assertEquals("each line once", listOf("line1", "line2"), editing.deleted)
        assertEquals(setOf("line1", "line2"), c.deleting.value)
        slow.complete(MaterialLineSave.Saved)
        advanceUntilIdle()
        assertTrue(c.deleting.value.isEmpty())
        assertNull(c.alert.value)
    }

    /** Known issue #1341: Save or Delete, then Back, and only then the answer. The alert of a page left before its OK is said too. */
    @Test fun aLineNotSavedOrDeletedAfterThePageWasLeftIsSaidOverTheApp() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing()
        val c = controller(editing)
        val page = LeftPage(this, c.failed, c.unread, c::dismissAlert)
        suspend fun saveGlue() {
            c.openNew("2026-12-21")
            advanceUntilIdle()
            c.change(c.editor.value!!.form.copy(name = "Glue"))
            c.save()
        }
        for ((late, said) in listOf(
            MaterialLineSave.Failed("permission-denied") to LateReason.Words("permission-denied", "Glue"),
            MaterialLineSave.RulesUnavailable to LateReason.NoRules("Glue"),
        )) {
            val slow = CompletableDeferred<MaterialLineSave>()
            editing.hold = slow
            page.open()
            saveGlue()
            page.leave()
            c.cancel()
            slow.complete(late)
            runCurrent()
            assertEquals(listOf<LateReason>(said), page.said)
            assertNull("not a second time on the page", c.alert.value)
        }
        val slow = CompletableDeferred<MaterialLineSave>()
        editing.hold = slow
        page.open()
        c.delete("line1", "Cable")
        page.leave()
        slow.complete(MaterialLineSave.Failed("permission-denied"))
        runCurrent()
        assertEquals(listOf<LateReason>(LateReason.Words("permission-denied", "Cable")), page.said)

        editing.hold = null
        editing.answers += MaterialLineSave.Invalid("Enter a quantity above 0.")
        page.open()
        saveGlue()
        runCurrent()
        assertEquals("the page's own while it is open", emptyList<LateReason>(), page.said)
        page.leave()
        assertEquals(listOf<LateReason>(LateReason.Words("Enter a quantity above 0.", "Glue")), page.said)
    }

    /** "Duplicate material" was asked and not answered: it goes with its sheet, and is not said over the app. */
    @Test fun aDuplicateNotAnsweredGoesWithThePage() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(FakeEditing().apply { answers += MaterialLineSave.Duplicate("Add anyway?") })
        val page = LeftPage(this, c.failed, c.unread, c::dismissAlert)
        c.openNew("2026-12-21")
        advanceUntilIdle()
        c.change(c.editor.value!!.form.copy(name = "Cable"))
        c.save()
        page.leave()
        c.cancel()
        runCurrent()
        assertTrue(page.said.isEmpty())
        assertNull(c.alert.value)
    }

    /** Two lines' deletes on their way, one refused: the message names the line that is still there. */
    @Test fun aRefusedDeleteNamesItsLine() = runTest(UnconfinedTestDispatcher()) {
        val cable = CompletableDeferred<MaterialLineSave>()
        val glue = CompletableDeferred<MaterialLineSave>()
        val editing = FakeEditing()
        val c = controller(editing)
        editing.hold = cable
        c.delete("line1", "Cable")
        editing.hold = glue
        c.delete("line2", "Glue")
        cable.complete(MaterialLineSave.Failed("permission-denied"))
        advanceUntilIdle()
        assertEquals(MaterialLineAlert.DeleteFailed("permission-denied", "Cable"), c.alert.value)
        assertEquals(setOf("line2"), c.deleting.value)
        glue.complete(MaterialLineSave.Saved)
    }

    /** Delete, then Back off the page: a delete once started is not dropped half way (as [aSaveFinishesWhenThePageIsLeftMeanwhile]). */
    @Test fun aDeleteFinishesWhenThePageIsLeftMeanwhile() = runTest(UnconfinedTestDispatcher()) {
        val slow = CompletableDeferred<MaterialLineSave>()
        val editing = FakeEditing().apply { hold = slow }
        val rules = engine()
        val page = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + Job())
        val c = MaterialLineEditorController(rules, editing, MaterialSuggestions(rules), page, session, "job1", onSaved = { savedDays += it }, jobKind = "smallWorks")
        c.delete("line1", "Glue")
        page.cancel()
        assertEquals(listOf("line1") to 0, editing.deleted to editing.finished)
        slow.complete(MaterialLineSave.Saved)
        assertEquals(1, editing.finished)
    }

    @Test fun aDeleteWithoutTheRulesOffersTryAgain() = runTest(UnconfinedTestDispatcher()) {
        val editing = FakeEditing().apply {
            answers += MaterialLineSave.RulesUnavailable
            answers += MaterialLineSave.Saved
        }
        val c = controller(editing)
        c.delete("line1", "Glue")
        advanceUntilIdle()
        assertEquals("Glue", (c.alert.value as MaterialLineAlert.RulesUnavailable).item)
        c.retryAlert()
        advanceUntilIdle()
        assertNull(c.alert.value)
        assertEquals(listOf("line1", "line1"), editing.deleted)
    }

    @Test fun aStoredLineOpensAsTheReaderPrintedIt() {
        val row = Json.parseToJsonElement(
            """{"id":"line1","material":"Cable","dayKey":"2026-12-21","quantity":2,"orderUnit":"Drum","contentAmount":50,
               "contentMeasure":"m","catalogueItemId":"cat1","brand":"","category":"Electrical","status":"ordered","editedBy":"Ann"}""",
        ).jsonObject
        val opened = materialLineOpened(row)
        assertEquals("line1", opened.id)
        assertEquals("2", opened.input.quantity)
        assertEquals("50", opened.input.contentAmount)
        assertNull("a blank brand is none", opened.input.brand)
        assertEquals("ordered", opened.input.status)
        assertEquals("Ann", opened.editedBy)
        assertNull(opened.editedByUserId)
    }

    /** RULEBOOK §28 (1.187.0): a stored line with no day says "No date", and is saved without one unless a day is picked. */
    @Test fun aStoredLineWithNoDayKeepsNone() = runTest(UnconfinedTestDispatcher()) {
        val noDate = JsonObject(mapOf("function" to JsonPrimitive("MATERIAL_NO_DATE_TEXT"), "args" to JsonArray(emptyList()), "answer" to JsonPrimitive("No date")))
        val rules = Canned(canned["calls"]!!.jsonArray.map { it.jsonObject } + noDate)
        val opened = materialLineOpened(Json.parseToJsonElement("""{"id":"line1","material":"Glue","dayKey":null,"quantity":1,"orderUnit":"Each","status":"draft","category":"Other"}""").jsonObject)
        val editing = FakeEditing().apply { answers += MaterialLineSave.Saved; answers += MaterialLineSave.Saved }
        val c = controller(editing, rules)
        c.openEdit(opened)
        advanceUntilIdle()
        assertEquals("No date" to "", c.editor.value!!.let { it.noDateText to it.form.dayKey })
        c.change(c.editor.value!!.form.copy(notes = "Level 3"))
        c.save()
        advanceUntilIdle()
        assertEquals("" to "", editing.updated.single().let { (it[1] as MaterialLineInput).dayKey to (it[2] as MaterialLineInput).dayKey })
        assertEquals("the page stays where it is", emptyList<String>(), savedDays)

        c.openEdit(opened)
        advanceUntilIdle()
        c.pickDay("2026-12-23")
        c.save()
        advanceUntilIdle()
        assertEquals("2026-12-23", (editing.updated.last()[1] as MaterialLineInput).dayKey)
        assertEquals(listOf("2026-12-23"), savedDays)

        // No word for it: the rules did not load, and nothing is saved.
        val silent = controller(FakeEditing(), engine())
        silent.openEdit(opened)
        advanceUntilIdle()
        assertNull(silent.editor.value!!.units)
        assertFalse(silent.editor.value!!.saveEnabled)
    }

    /** The rulebook with a search answer once [answers]. */
    private class Ranking(private val rules: RulebookEngine) : RulebookEngine by rules {
        var answers = false
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = when {
            function != "rankMaterialRecords" -> rules.call(function, args, memo)
            answers -> RuleAnswer.Value(JsonArray(listOf(JsonObject(mapOf("index" to JsonPrimitive(0))))))
            else -> RuleAnswer.NoAnswer(function)
        }
    }

    /** Known issue #792: Try again on the suggestions ranks what is typed again. */
    @Test fun tryAgainAsksForTheSuggestionsAgain() = runTest(UnconfinedTestDispatcher()) {
        val retries = ReadRetries()
        val rules = Ranking(engine())
        val c = MaterialLineEditorController(rules, FakeEditing(), MaterialSuggestions(rules), backgroundScope, session, "job1", asked = retries.asked)
        c.openNew("2026-12-21")
        advanceUntilIdle()
        c.setPool(MaterialSuggestionPool(listOf(drumItem), emptyList()))
        c.search("cable")
        assertTrue(c.editor.value!!.suggestionsUnavailable)
        rules.answers = true
        retries.askAndWait()
        advanceUntilIdle()
        assertFalse(c.editor.value!!.suggestionsUnavailable)
        assertEquals(listOf(drumItem), c.editor.value!!.suggestions)
        assertEquals("cable", c.editor.value!!.form.query)
    }

    /** Known issue #1341: the save waits for the server, the person's access changes and the page's model goes; the refusal comes after. */
    @Test fun aLineRefusedOnceItsModelHasGoneIsSaidOverTheApp() = runTest(UnconfinedTestDispatcher()) {
        val late = CompletableDeferred<MaterialLineSave>()
        val model = CoroutineScope(coroutineContext + Job())
        val rules = engine()
        val editing = FakeEditing().apply { answers += MaterialLineSave.WaitingForServer(ServerConfirmation { late.await() }) }
        val c = MaterialLineEditorController(rules, editing, MaterialSuggestions(rules), model, session, "job1", onSaved = { savedDays += it })
        val page = LeftPage(this, c.failed, c.unread, c::dismissAlert, model)
        c.openNew("2026-12-21")
        runCurrent()
        c.change(c.editor.value!!.form.copy(name = "Glue"))
        c.save()
        model.cancel()
        late.complete(MaterialLineSave.Failed("permission-denied"))
        runCurrent()
        assertEquals(listOf<LateReason>(LateReason.Words("permission-denied", "Glue")), page.said)
    }

    // MARK: Android closed the app behind another one (known issue #1742)

    /** The job's page opened again, which gives [kept] back as it is drawn. */
    private fun TestScope.again(kept: String, editing: FakeEditing = FakeEditing(), of: Session = session, job: String = "job1", rules: RulebookEngine = engine()) =
        MaterialLineEditorController(rules, editing, MaterialSuggestions(rules), backgroundScope, of, job, onSaved = { savedDays += it }, jobKind = "smallWorks").also { it.reopen(kept) }

    @Test fun afterAndroidClosedTheAppAMaterialIsBackAsItWas() = runTest(UnconfinedTestDispatcher()) {
        val first = controller(FakeEditing())
        assertNull("no sheet", first.filled())
        first.openNew("2026-12-21")
        first.pick(drumItem)
        first.change(first.editor.value!!.form.copy(quantity = "3", notes = "By the gate"))
        val editing = FakeEditing().apply { answers += MaterialLineSave.Saved }
        val c = again(first.filled()!!, editing)
        assertEquals("the item picked, the day and the notes", first.editor.value!!.form, c.editor.value!!.form)
        assertTrue("nothing is saved by itself", editing.created.isEmpty())
        c.save()
        assertEquals(listOf(first.editor.value!!.form.input("draft")), editing.created)
        assertNull("saved", c.filled())
    }

    /** Android closed it while the units were still being read: the item picked then is fitted once they are here. */
    @Test fun aMaterialPickedBeforeTheUnitsCameIsFittedOnceItIsBack() = runTest(UnconfinedTestDispatcher()) {
        val first = controller(FakeEditing(), engine(until = CompletableDeferred()))
        first.openNew("2026-12-21")
        first.pick(drumItem.copy(contentMeasure = null))
        assertTrue(first.editor.value!!.pickedUnfitted)
        val c = again(first.filled()!!)
        assertEquals("Cable 2.5mm" to "m", c.editor.value!!.form.let { it.resolvedName to it.contentMeasure })
        assertFalse(c.editor.value!!.pickedUnfitted)
    }

    /** A save is given the line as the sheet opened it, whatever somebody else saved while the app was closed. */
    @Test fun anEditedLineComesBackOverTheLineItWasOpenedOnAndToNobodyElse() = runTest(UnconfinedTestDispatcher()) {
        val opened = MaterialLineOpened("L1", MaterialLineInput(name = "Glue", dayKey = "2026-12-21", quantity = "2", status = "sent"), "Bo", "u2")
        val first = controller(FakeEditing())
        first.openEdit(opened)
        first.change(first.editor.value!!.form.copy(quantity = "5"))
        val kept = first.filled()!!
        val editing = FakeEditing().apply { hold = CompletableDeferred() }
        val c = again(kept, editing)
        c.save()
        assertEquals(listOf("L1", opened.input.copy(quantity = "5"), opened.input, "Bo" to "u2"), editing.updated.single())
        assertNull("it could be saved twice", c.filled())
        editing.hold!!.complete(MaterialLineSave.Failed("no"))
        assertEquals("not saved: it is still there to lose", kept, c.filled())
        c.change(c.editor.value!!.form.copy(quantity = "9"))
        c.reopen(kept)
        assertEquals("the phone was only turned: the open sheet stays", "9", c.editor.value!!.form.quantity)
        c.cancel()
        assertNull(c.filled())
        val others = listOf(again(kept, job = "job2"), again(kept, of = session.copy(uid = "u2")), again(kept, of = session.copy(organizationId = "org2")))
        assertEquals(List(3) { null }, others.map { it.editor.value })
    }
}
