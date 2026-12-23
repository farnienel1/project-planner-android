package us.projectplanner.android.ui.site

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.MaterialSuggestions
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.data.VariationFormInput
import us.projectplanner.android.data.VariationJob
import us.projectplanner.android.data.VariationOpened
import us.projectplanner.android.data.VariationSave
import us.projectplanner.android.data.VariationSaving
import us.projectplanner.android.data.VariationsPage
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.VariationCostInput
import us.projectplanner.android.rulebook.text

/**
 * The variation form and the status control (parity A52, iOS `VariationEditorSheet`). [Rules] stands in for the rulebook
 * with recognisable answers, so these tests check what the form asks, shows, hands to a save and when it closes. The real
 * answers are `VariationSaveRulesTest`'s (emulator) and the documents written are `VariationEditorTest`'s.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class VariationEditorControllerTest {
    private class Rules(var silent: Set<String> = emptySet()) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }

        private fun num(v: JsonElement?) = (v as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0
        private fun row(vararg f: Pair<String, JsonElement>) = JsonObject(mapOf(*f))
        private fun text(v: String) = JsonPrimitive(v)

        private fun answer(function: String, args: JsonArray): RuleAnswer {
            if (function in silent) return RuleAnswer.NoAnswer("silent")
            val first = args.firstOrNull()
            val o = first as? JsonObject ?: JsonObject(emptyMap())
            val value: JsonElement = when (function) {
                "VARIATION_MATERIAL_UNITS" -> JsonArray(listOf("no", "m", "box", "kg").map(::text))
                "currencySymbol" -> text("£")
                "nextVariationNumber" -> text("VO-00${(first as JsonArray).size + 1}")
                "variationLabourLineFields" -> JsonObject(o + ("hours" to JsonPrimitive(num(o["operatives"]) * num(o["hoursEach"]))))
                "variationLabourText" -> text("crew of ${num(o["operatives"]).toInt()}")
                "variationTotals" -> row(
                    "labourHours" to JsonPrimitive((o["labour"] as? JsonArray).orEmpty().sumOf { num((it as JsonObject)["hours"]) }),
                    "customTotal" to JsonPrimitive(100), "subcontractorTotal" to JsonPrimitive(200),
                )
                "variationLineTotal" -> JsonPrimitive(7)
                "formatMoney" -> text("£" + num(first).toInt())
                "variationMaterialQuantityError" -> if (first == text("0")) text("Too small.") else JsonNull
                "variationMaterialLineFields" -> JsonObject(o + ("quantity" to text(o.text("quantity") + o.text("unit"))))
                "variationMaterialQuantity" -> row("quantity" to (o["quantity"] ?: JsonNull), "quantityValue" to JsonPrimitive(3), "unit" to text("box"))
                "variationCustomLineError", "variationSubcontractorLineError" -> if (o.text("cost").isNullOrEmpty()) text("Enter a cost.") else JsonNull
                "variationCustomLineFields", "variationSubcontractorLineFields" -> JsonObject(o + ("quantity" to JsonPrimitive(num(o["quantity"]))) + ("cost" to JsonPrimitive(num(o["cost"]))))
                else -> return RuleAnswer.NoAnswer("not expected: $function")
            }
            return RuleAnswer.Value(value)
        }
    }

    private class Added(val job: VariationJob, val form: VariationFormInput, val existing: List<JsonObject>, val prefix: String, val padding: Int)

    private inner class Saving : VariationSaving {
        override val online = MutableStateFlow(true)
        var answer: VariationSave = VariationSave.Saved("NEW")
        var hold: CompletableDeferred<Unit>? = null
        var opens: VariationOpened = VariationOpened.NotRead
        val added = mutableListOf<Added>()
        val edited = mutableListOf<Pair<JsonObject, VariationFormInput>>()
        val statuses = mutableListOf<Pair<String, String>>()
        override suspend fun gate(): ActionGate = if (online.value) ActionGate.Enabled else ActionGate.Disabled("Connect to the internet to change this")
        override suspend fun savedTrades(session: Session): List<String>? = listOf("Electrician", "Plumber")
        override suspend fun open(session: Session, variationId: String) = opens
        override suspend fun add(session: Session, job: VariationJob, form: VariationFormInput, existing: List<JsonObject>, prefix: String, padding: Int): VariationSave {
            added += Added(job, form, existing, prefix, padding)
            hold?.await()
            return answer
        }
        override suspend fun edit(session: Session, opened: JsonObject, form: VariationFormInput): VariationSave {
            edited += opened to form
            return answer
        }
        override suspend fun setStatus(session: Session, variationId: String, status: String): VariationSave {
            statuses += variationId to status
            hold?.await()
            return answer
        }
    }

    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private val stored = json("""{"id":"v1","voNumber":"VO-001"}""")
    private val page = VariationsPage(
        job = SiteJob("j1", "projects", "J-1", "Station Road"), allowed = true, trackerEnabled = false, variations = emptyList(),
        openCount = 0, hours = 0.0, cost = null, exportRows = listOf(stored), canSeeCosts = true, currency = "GBP",
        numberPrefix = "VO-", numberPadding = 3, fullDayHours = 8.0,
    )
    private val rules = Rules()
    private val saving = Saving()

    private fun TestScope.controller(page: VariationsPage = this@VariationEditorControllerTest.page): VariationEditorController {
        var id = 0
        return VariationEditorController(rules, saving, MaterialSuggestions(rules), backgroundScope, session, newId = { "N${++id}" }).apply { setPage(page) }
    }

    private val VariationEditorController.ui get() = editor.value!!
    private fun test(work: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) { work() }

    // MARK: - Opening

    @Test fun aNewVariationShowsTheNextNumberAndAnEmptyForm() = test {
        val c = controller()
        c.openNew()
        assertEquals("VO-002", c.ui.number)
        assertEquals(VariationNumberNote.NEXT, c.ui.numberNote)
        assertEquals("J-1 · Station Road", c.ui.jobName)
        assertEquals(listOf("no", "m", "box", "kg"), c.ui.units)
        assertEquals("no", c.ui.materialComposer.unit)
        assertEquals(listOf("Electrician", "Plumber"), c.ui.trades)
        assertFalse("no heading yet", c.ui.canSave)
        c.setHeading("  ")
        assertFalse(c.ui.canSave)
        c.setHeading("Extra lighting")
        assertTrue(c.ui.canSave)
    }

    @Test fun aVariationThatLoadsWhileTheFormIsOpenMovesTheNextNumberOn() = test {
        val c = controller(page.copy(trackerEnabled = true))
        c.openNew()
        assertEquals(VariationNumberNote.NEXT_IN_TRACKER, c.ui.numberNote)
        c.setPage(page.copy(trackerEnabled = true, exportRows = listOf(stored, stored)))
        assertEquals("VO-003", c.ui.number)
        // The person's own number stays, until "Use next number".
        c.setNumber(" EX-9 ")
        assertEquals("EX-9" to VariationNumberNote.OWN, c.ui.number to c.ui.numberNote)
        c.setPage(page)
        assertEquals("EX-9", c.ui.number)
        c.setNumber("  ")
        assertEquals("a blank number changes nothing", "EX-9", c.ui.number)
        c.useNextNumber()
        assertEquals("VO-002" to VariationNumberNote.NEXT, c.ui.number to c.ui.numberNote)
    }

    @Test fun aJobWithNoNumberAndNoNameCannotBeAddedTo() = test {
        for ((number, site, can) in listOf(Triple("J-1", "Station Road", true), Triple("J-1", " ", true), Triple("", "Station Road", true), Triple(" ", "", false))) {
            val page = page.copy(job = SiteJob("j1", "projects", number, site))
            assertEquals("$number/$site", can, VariationEditorController.canAdd(page))
            val c = controller(page)
            c.openNew()
            assertEquals("$number/$site", if (can) jobLine(number, site) else null, c.editor.value?.jobName)
        }
        assertFalse(VariationEditorController.canAdd(page.copy(allowed = false)))
    }

    @Test fun withoutTheRulesNothingCanBeSavedUntilTryAgain() = test {
        rules.silent = setOf("nextVariationNumber")
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        assertTrue(c.ui.rulesUnavailable)
        assertNull(c.ui.number)
        assertFalse(c.ui.canSave)
        rules.silent = emptySet()
        c.retry()
        assertFalse(c.ui.rulesUnavailable)
        assertTrue(c.ui.canSave)
    }

    @Test fun offlineTheFormSaysSoAndSaveComesBackWithTheConnection() = test {
        saving.online.value = false
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        assertEquals("Connect to the internet to change this", c.ui.blocked)
        assertFalse(c.ui.canSave)
        saving.online.value = true
        assertNull(c.ui.blocked)
        assertTrue(c.ui.canSave)
    }

    // MARK: - Labour

    @Test fun aLabourItemIsTheRulebooksLine() = test {
        val c = controller()
        c.openNew()
        c.openLabour()
        assertEquals("a full day is offered first", "8", c.ui.labourComposer.hours)
        c.commitLabour()
        assertTrue("no trade chosen", c.ui.labour.isEmpty())
        c.chooseTrade("Electrician")
        c.setOperatives(2)
        c.setHours("4,5")
        assertEquals(9.0, c.ui.figures.composerHours!!, 0.0)
        c.commitLabour()
        assertEquals(json("""{"id":"N1","trade":"Electrician","operatives":2,"hoursEach":4.5,"hours":9.0}"""), c.ui.labour.single())
        assertEquals(9.0, c.ui.figures.labourHours!!, 0.0)
        assertEquals(mapOf("N1" to "crew of 2"), c.ui.figures.crewTexts)
        assertEquals("ready for the next one", LabourComposer(open = true, hours = "8"), c.ui.labourComposer)
    }

    @Test fun theStepsOfTheHours() = test {
        val c = controller()
        c.openNew()
        c.openLabour()
        c.bumpHours(0.5)
        assertEquals("8.5", c.ui.labourComposer.hours)
        c.setHours("0.25")
        c.bumpHours(-0.5)
        assertEquals("0", c.ui.labourComposer.hours)
        c.setOperatives(0)
        assertEquals(1, c.ui.labourComposer.operatives)
    }

    @Test fun aTradeAlreadyThereIsMergedOrAddedSeparately() = test {
        val c = controller()
        c.openNew()
        fun again() { c.openLabour(); c.chooseTrade("Electrician"); c.commitLabour() }
        again()
        again()
        assertEquals("asked first", "N1", c.ui.labourComposer.duplicateOf)
        assertEquals(1, c.ui.labour.size)
        c.mergeLabour()
        assertEquals(json("""{"id":"N1","trade":"Electrician","operatives":1,"hoursEach":16.0,"hours":16.0}"""), c.ui.labour.single())
        assertEquals(VariationToast.Merged("Electrician", 16.0), c.ui.toast)
        again()
        c.addLabour()
        assertEquals(listOf(16.0, 8.0), c.ui.labour.map { it.number("hours") })
    }

    @Test fun anOldLineIsEditedAsOnePersonForItsHours() = test {
        val old = json("""{"id":"L0","trade":"Plasterer","hours":3}""")
        saving.opens = VariationOpened.Ready(json("""{"id":"v1","voNumber":"VO-001","heading":"Wall","description":"","parentName":"J-1"}""").let { JsonObject(it + ("labour" to JsonArray(listOf(old)))) })
        val c = controller()
        c.openEdit("v1")
        assertEquals("untouched, exactly as stored", listOf(old), c.ui.labour)
        c.editLabour("L0")
        assertEquals(LabourComposer(true, "Plasterer", 1, "3", editId = "L0"), c.ui.labourComposer)
        c.setHours("4")
        c.commitLabour()
        assertEquals(4.0, c.ui.labour.single().number("hours"))
        assertEquals(VariationToast.Updated("Plasterer"), c.ui.toast)
    }

    @Test fun aRemovedLineComesBackWithUndoForFiveSeconds() = test {
        val c = controller()
        c.openNew()
        for (trade in listOf("Electrician", "Plumber")) { c.openLabour(); c.chooseTrade(trade); c.commitLabour() }
        c.removeLabour("N1")
        assertEquals(VariationToast.Removed("Electrician"), c.ui.toast)
        assertEquals(8.0, c.ui.figures.labourHours!!, 0.0)
        c.undo()
        assertEquals("back in its place", listOf("Electrician", "Plumber"), c.ui.labour.map { it.text("trade") })
        assertNull(c.ui.toast)
        c.removeLabour("N2")
        testScheduler.advanceTimeBy(VariationEditorController.TOAST_MS + 1)
        assertNull(c.ui.toast)
        c.undo()
        assertEquals("too late", 1, c.ui.labour.size)
    }

    @Test fun aTypedTradeIsUsedAndOfferedFirst() = test {
        val c = controller()
        c.openNew()
        c.addTrade(" Roofer ")
        assertEquals("Roofer", c.ui.labourComposer.trade)
        assertEquals(listOf("Roofer", "Electrician", "Plumber"), c.ui.trades)
        c.addTrade("electrician")
        assertEquals("not listed twice", listOf("Roofer", "Electrician", "Plumber"), c.ui.trades)
    }

    @Test fun noAnswerForTheHoursAddsNothing() = test {
        val c = controller()
        c.openNew()
        c.openLabour()
        c.chooseTrade("Electrician")
        rules.silent = setOf("variationLabourLineFields")
        c.commitLabour()
        assertEquals(VariationEditorError.Hours, c.ui.error)
        assertTrue(c.ui.labour.isEmpty())
    }

    // MARK: - Materials and costs

    @Test fun aMaterialIsCheckedThenAdded() = test {
        val c = controller()
        c.openNew()
        c.setMaterial(MaterialComposer("Cable", "0", "m"))
        c.commitMaterial()
        assertEquals(VariationEditorError.Words("Too small."), c.ui.error)
        assertTrue(c.ui.materials.isEmpty())
        c.setMaterial(MaterialComposer(" Cable ", "", "m"))
        c.commitMaterial()
        assertEquals("a blank quantity is one", json("""{"id":"N1","name":"Cable","quantity":"1m","unit":"m"}"""), c.ui.materials.single())
        assertNull(c.ui.error)
        assertEquals("the unit stays for the next one", MaterialComposer(unit = "m"), c.ui.materialComposer)
        c.editMaterial("N1")
        assertEquals(MaterialComposer("Cable", "3", "box", "N1"), c.ui.materialComposer)
        c.removeMaterial("N1")
        assertEquals("its composer closes with it", MaterialComposer(unit = "box"), c.ui.materialComposer)
    }

    @Test fun aCostLineIsCheckedThenAdded() = test {
        val c = controller()
        c.openNew()
        c.setCustom(VariationCostInput(name = "Skip"))
        c.commitCustom()
        assertEquals(VariationEditorError.Words("Enter a cost."), c.ui.error)
        c.setCustom(VariationCostInput(name = "Skip", description = "8 yard", quantity = "2", cost = "150"))
        c.commitCustom()
        assertEquals(listOf(VariationEditLine("N1", "Skip", "8 yard", "2 × £150 = £7")), c.ui.customRows)
        assertEquals("£100", c.ui.figures.customTotal)
        c.setSubcontractor(VariationCostInput(subcontractorId = "f1", name = "Acme", cost = "99.5"))
        assertEquals("picked from the list", "f1", c.ui.subcontractorComposer.subcontractorId)
        c.setSubcontractor(c.ui.subcontractorComposer.copy(name = "Acme Ltd"))
        assertEquals("a typed name is not the picked firm", "", c.ui.subcontractorComposer.subcontractorId)
        c.commitSubcontractor()
        c.editSubcontractor("N2")
        assertEquals("99.5", c.ui.subcontractorComposer.cost)
        c.setSubcontractor(c.ui.subcontractorComposer.copy(cost = "80"))
        c.commitSubcontractor()
        assertEquals(80.0, c.ui.subcontractorLines.single().number("cost"))
    }

    @Test fun whereCostsAreHiddenNoneAreWorkedOut() = test {
        val c = controller(page.copy(canSeeCosts = false))
        c.openNew()
        assertFalse(c.ui.canSeeCosts)
        assertNull(c.ui.figures.customTotal)
    }

    // MARK: - Save

    @Test fun saveHandsOverTheFormAsShownAndCloses() = test {
        saving.hold = CompletableDeferred()
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        c.setDescription("In the hall")
        c.openLabour(); c.chooseTrade("Electrician"); c.commitLabour()
        c.save()
        c.save()
        assertTrue(c.ui.busy)
        c.cancel()
        assertNotNull("not closed while it is on its way", c.editor.value)
        saving.hold!!.complete(Unit)
        assertNull(c.editor.value)
        val sent = saving.added.single()
        assertEquals(VariationJob("j1", "projects", "J-1 · Station Road"), sent.job)
        assertEquals("VO-002", sent.form.voNumber)
        assertEquals("Extra lighting" to "In the hall", sent.form.heading to sent.form.description)
        assertEquals("N1", sent.form.labour.single().id)
        assertEquals(Triple(listOf(stored), "VO-", 3), Triple(sent.existing, sent.prefix, sent.padding))
    }

    @Test fun aRefusedSaveStaysOpenWithTheReason() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        val reasons = listOf(
            VariationSave.Refused("VO-002 is already used.") to VariationEditorError.Words("VO-002 is already used."),
            VariationSave.Failed("No permission.") to VariationEditorError.Words("No permission."),
            VariationSave.Offline("Offline.") to VariationEditorError.Words("Offline."),
            VariationSave.RulesUnavailable to VariationEditorError.Rules,
        )
        for ((answer, error) in reasons) {
            saving.answer = answer
            c.save()
            assertEquals(error, c.ui.error)
            assertTrue("$answer can be tried again", c.ui.canSave)
        }
    }

    @Test fun anEditSendsWhatWasOpenedAndClosesWithNothingToSave() = test {
        val row = json("""{"id":"v1","voNumber":"VO-001","heading":"Wall","description":"d","parentName":"J-1","evidence":[{"id":"e1","fileName":"photo.jpg"}]}""")
        saving.opens = VariationOpened.Ready(row)
        saving.answer = VariationSave.Unchanged
        val c = controller()
        c.openEdit("v1")
        assertEquals("VO-001" to VariationNumberNote.FIXED, c.ui.number to c.ui.numberNote)
        c.setNumber("VO-009")
        assertEquals("an edit never changes the number", "VO-001", c.ui.number)
        assertEquals(listOf("photo.jpg"), c.ui.evidence)
        c.save()
        assertNull(c.editor.value)
        assertEquals(row to "Wall", saving.edited.single().let { it.first to it.second.heading })
        assertTrue(saving.added.isEmpty())
    }

    @Test fun aVariationThatCannotBeOpenedSaysSo() = test {
        val c = controller()
        c.openEdit("v1")
        assertNull(c.editor.value)
        assertEquals(VariationEditorError.NotRead, c.alert.value)
        c.dismissAlert()
        assertNull(c.alert.value)
    }

    // MARK: - Status

    @Test fun aStatusIsSentOnceAndAFailureIsShown() = test {
        saving.hold = CompletableDeferred()
        saving.answer = VariationSave.Failed("No permission.")
        val c = controller()
        c.setStatus("v1", "submitted")
        c.setStatus("v1", "closed")
        assertTrue(c.statusBusy.value)
        saving.hold!!.complete(Unit)
        assertEquals(listOf("v1" to "submitted"), saving.statuses)
        assertFalse(c.statusBusy.value)
        assertEquals(VariationEditorError.Words("No permission."), c.alert.value)
    }

    @Test fun numbersAsTyped() {
        assertEquals(listOf("8", "2.5", "0.125", "10", "0"), listOf(8.0, 2.5, 0.125, 10.0, 0.0).map(::numberInput))
        assertEquals(listOf(2.5, null, null), listOf(" 2,5 ", "", "two").map(::typedNumber))
    }
}
