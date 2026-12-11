package us.projectplanner.android.ui.materials

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.CatalogueEditing
import us.projectplanner.android.data.CatalogueItemInput
import us.projectplanner.android.data.CatalogueSave
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * The catalogue editor sheet and Remove (parity A50). The units are the rulebook's (`MATERIAL_ORDER_UNITS`,
 * `MATERIAL_ORDER_UNIT_DETAILS` from `material-catalogue-canned.json`, produced with node from the packed
 * `canonical-business.js` 1.122.2); the writes are a fake [CatalogueEditing] answering each outcome, so these tests
 * check only what the sheet shows and when it closes. The writes themselves are `MaterialCatalogueEditorTest`'s.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CatalogueEditorControllerTest {
    private val canned: JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/material-catalogue-canned.json")!!.readText()).jsonObject

    private class Canned(private val calls: List<JsonObject>, private val silent: Set<String> = emptySet()) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
            val hit = calls.firstOrNull { it["function"]!!.jsonPrimitive.content == function && it["args"] == args }
                ?: return RuleAnswer.NoAnswer("not canned: $function $args")
            return RuleAnswer.Value(hit["answer"]!!)
        }
    }

    private class FakeEditing : CatalogueEditing {
        override val connection: StateFlow<Boolean> = MutableStateFlow(true)
        val answers = ArrayDeque<CatalogueSave>()
        val created = mutableListOf<CatalogueItemInput>()
        val updated = mutableListOf<Triple<String, CatalogueItemInput, CatalogueItemInput>>()
        val deleted = mutableListOf<String>()
        override suspend fun mayManage(session: Session): Boolean = true
        override suspend fun blocked(): CatalogueSave? = null
        override suspend fun create(session: Session, input: CatalogueItemInput): CatalogueSave {
            created += input
            return answers.removeFirst()
        }
        override suspend fun update(session: Session, id: String, input: CatalogueItemInput, opened: CatalogueItemInput): CatalogueSave {
            updated += Triple(id, input, opened)
            return answers.removeFirst()
        }
        override suspend fun delete(session: Session, id: String): CatalogueSave {
            deleted += id
            return answers.removeFirst()
        }
    }

    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    private fun engine(silent: Set<String> = emptySet()) = Canned(canned["calls"]!!.jsonArray.map { it.jsonObject }, silent)

    @Test fun aNewItemStartsAsEachWithTheRulebooksUnits() = runTest {
        val c = CatalogueEditorController(engine(), FakeEditing(), this, session)
        c.openNew()
        advanceUntilIdle()
        val ui = c.editor.value!!
        assertNull(ui.editingId)
        assertEquals("Each", ui.input.orderUnit)
        assertEquals(listOf("Each", "Box", "Pack", "Drum", "Reel", "Coil", "Pallet", "Length", "Metre"), ui.units!!.map { it.unit })
        val drum = ui.units!!.first { it.unit == "Drum" }
        assertEquals("Cable on a drum. Add the metres on one drum (50 m).", drum.hint)
        assertEquals(listOf("m"), drum.measures)
    }

    @Test fun changingTheUnitFitsTheMeasureAsIos() = runTest {
        val c = CatalogueEditorController(engine(), FakeEditing(), this, session)
        c.openNew()
        advanceUntilIdle()
        c.selectUnit("Drum")
        assertEquals("m", c.editor.value!!.input.contentMeasure)
        c.change(c.editor.value!!.input.copy(contentAmount = "50"))
        c.selectUnit("Box")
        // Box offers pcs and m: the picked m is kept.
        assertEquals("m", c.editor.value!!.input.contentMeasure)
        c.selectUnit("Pallet")
        // Pallet offers only pcs.
        assertEquals("pcs", c.editor.value!!.input.contentMeasure)
        assertEquals("50", c.editor.value!!.input.contentAmount)
        c.selectUnit("Metre")
        // Metre offers no measure, so nothing is in one.
        assertEquals("", c.editor.value!!.input.contentAmount)
        assertNull(c.editor.value!!.input.contentMeasure)
    }

    @Test fun saveClosesTheSheetOnlyOnceTheSaveAnswers() = runTest {
        val editing = FakeEditing()
        val c = CatalogueEditorController(engine(), editing, this, session)
        c.openNew()
        advanceUntilIdle()
        c.save()
        assertTrue("a blank name is not saved", editing.created.isEmpty())
        c.change(c.editor.value!!.input.copy(name = "Cable"))
        editing.answers += CatalogueSave.Saved
        c.save()
        assertTrue(c.editor.value!!.busy)
        advanceUntilIdle()
        assertNull(c.editor.value)
        assertEquals("Cable", editing.created.single().name)
    }

    @Test fun aRefusalLeavesWhatWasTyped() = runTest {
        val editing = FakeEditing()
        val c = CatalogueEditorController(engine(), editing, this, session)
        c.openNew()
        advanceUntilIdle()
        c.change(c.editor.value!!.input.copy(name = "Cable"))
        editing.answers += CatalogueSave.Invalid("Enter what is in one as a number above 0, or leave it blank.")
        c.save()
        advanceUntilIdle()
        assertEquals("Enter what is in one as a number above 0, or leave it blank.", c.editor.value!!.contentError)
        assertEquals("Cable", c.editor.value!!.input.name)

        editing.answers += CatalogueSave.OnlineOnly("Connect to the internet to change this")
        c.save()
        advanceUntilIdle()
        assertEquals(CatalogueAlert.SaveFailed("Connect to the internet to change this"), c.alert.value)
        assertEquals("Cable", c.editor.value!!.input.name)

        c.dismissAlert()
        editing.answers += CatalogueSave.RulesUnavailable
        editing.answers += CatalogueSave.Saved
        c.save()
        advanceUntilIdle()
        assertTrue(c.alert.value is CatalogueAlert.RulesUnavailable)
        c.retryAlert()
        advanceUntilIdle()
        assertNull(c.alert.value)
        assertNull(c.editor.value)
        assertEquals(4, editing.created.size)
    }

    @Test fun anEditSendsTheItemAsOpened() = runTest {
        val editing = FakeEditing()
        val c = CatalogueEditorController(engine(), editing, this, session)
        val stored = CatalogueItemInput(name = "Cable", orderUnit = "Drum", contentAmount = "50", contentMeasure = "m")
        c.openEdit("id1", stored)
        advanceUntilIdle()
        c.change(c.editor.value!!.input.copy(name = "Cable 2.5mm"))
        editing.answers += CatalogueSave.NothingToSave
        c.save()
        advanceUntilIdle()
        assertNull(c.editor.value)
        val (id, input, opened) = editing.updated.single()
        assertEquals("id1", id)
        assertEquals("Cable 2.5mm", input.name)
        assertEquals(stored, opened)
    }

    @Test fun withoutTheUnitsTheSheetSaysSoAndTriesAgain() = runTest {
        val c = CatalogueEditorController(engine(setOf("MATERIAL_ORDER_UNIT_DETAILS")), FakeEditing(), this, session)
        c.openNew()
        advanceUntilIdle()
        assertNull(c.editor.value!!.units)
        c.retryUnits()
        advanceUntilIdle()
        assertNull(c.editor.value!!.units)
    }

    @Test fun removeAsksThenClosesTheDetailPage() = runTest {
        val editing = FakeEditing()
        val c = CatalogueEditorController(engine(), editing, this, session)
        var closed = 0
        c.askRemove()
        assertTrue(c.confirmRemove.value)
        editing.answers += CatalogueSave.Failed("Missing or insufficient permissions.")
        c.remove("id1") { closed++ }
        advanceUntilIdle()
        assertEquals(CatalogueAlert.DeleteFailed("Missing or insufficient permissions."), c.alert.value)
        assertEquals(0, closed)
        c.dismissAlert()
        editing.answers += CatalogueSave.Saved
        c.remove("id1") { closed++ }
        advanceUntilIdle()
        assertEquals(1, closed)
        assertEquals(listOf("id1", "id1"), editing.deleted)
    }

    @Test fun theSheetIsFilledFromTheRulebooksReader() {
        val row = canned["refs"]!!.jsonObject["apple"]!!.jsonObject
        val input = catalogueItemInput(row)
        assertEquals("apple box", input.name)
        assertEquals("Other", input.category)
        assertEquals(row["orderUnit"]!!.jsonPrimitive.content, input.orderUnit)
    }
}
