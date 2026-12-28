package us.projectplanner.android.ui.site

import us.projectplanner.android.R
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.NotRead
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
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
import java.io.File
import us.projectplanner.android.data.AttachmentOutcome
import us.projectplanner.android.data.AttachmentPlace
import us.projectplanner.android.data.AttachmentUploads
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.data.StoredFileRemover
import us.projectplanner.android.data.StoredUpload
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.VariationEvidenceFile
import us.projectplanner.android.data.VariationEvidenceLink
import us.projectplanner.android.data.VariationEvidenceSaving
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
import us.projectplanner.android.rulebook.VariationHourShortcut
import us.projectplanner.android.rulebook.VariationCostInput
import us.projectplanner.android.rulebook.VariationTwinWarning
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.files.AttachmentIntake
import us.projectplanner.android.ui.files.FakeRedraw
import us.projectplanner.android.ui.files.PLACE
import us.projectplanner.android.ui.files.photoWithPlace
import us.projectplanner.android.ui.files.pickChecks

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
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            hold?.await()
            return answer(function, args)
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
            hold?.await()
            return calls.map { answer(it.function, it.args) }
        }

        /** Holds every answer until it is completed. */
        var hold: CompletableDeferred<Unit>? = null

        private fun num(v: JsonElement?) = (v as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0
        private fun row(vararg f: Pair<String, JsonElement>) = JsonObject(mapOf(*f))
        private fun text(v: String) = JsonPrimitive(v)

        private fun answer(function: String, args: JsonArray): RuleAnswer {
            if (function in silent) return RuleAnswer.NoAnswer("silent")
            val first = args.firstOrNull()
            val o = first as? JsonObject ?: JsonObject(emptyMap())
            val value: JsonElement = when (function) {
                "VARIATION_EVIDENCE_MAX_FILES" -> JsonPrimitive(3)
                "FILE_KEPT_ON_REMOVE_COPY" -> text("The file is kept.")
                "VARIATION_MATERIAL_UNITS" -> JsonArray(listOf("no", "m", "box", "kg").map(::text))
                "currencySymbol" -> text("£")
                "personSignatureName" -> text(o.text("firstName") ?: o.text("email").orEmpty())
                "nextVariationNumber" -> text("VO-00${(first as JsonArray).size + 1}")
                "variationLabourLineFields" -> JsonObject(o + ("hours" to JsonPrimitive(num(o["operatives"]) * num(o["hoursEach"]))))
                "variationLabourText" -> text("crew of ${num(o["operatives"]).toInt()}")
                "variationTotals" -> row(
                    "labourHours" to JsonPrimitive((o["labour"] as? JsonArray).orEmpty().sumOf { num((it as JsonObject)["hours"]) }),
                    "customTotal" to JsonPrimitive(100), "subcontractorTotal" to JsonPrimitive(200),
                )
                "variationLineTotal" -> JsonPrimitive(7)
                "variationHoursText" -> text((first as JsonPrimitive).content.removeSuffix(".0") + " written")
                "formatMoney" -> text("£" + num(first).toInt())
                "variationMaterialQuantityError" -> if (first == text("0") || first == text("")) text("Too small.") else JsonNull
                "variationTradeOptions" -> JsonArray((listOf("Electrician", "Plumber").map(::text) + first as JsonArray).distinctBy { (it as JsonPrimitive).content.lowercase() })
                "variationLabourTwin" -> (first as JsonArray).firstOrNull { (it as JsonObject)["trade"] == args[1] }?.let { (it as JsonObject)["id"] } ?: JsonNull
                "variationLabourTwinWarning" -> row("bold" to text("${(first as JsonPrimitive).content} is there"), "rest" to text(" at ${(args[1] as JsonPrimitive).content}."))
                "variationLabourMergedLine" -> ((num(o["hours"]) + num((args[1] as JsonObject)["operatives"]) * num((args[1] as JsonObject)["hoursEach"]))).let { hours ->
                    JsonObject(o + mapOf("operatives" to JsonPrimitive(1), "hoursEach" to JsonPrimitive(hours), "hours" to JsonPrimitive(hours)))
                }
                "variationMaterialQuantityTyped" -> text((first as JsonPrimitive).content.trim().ifEmpty { if (args.size > 1) "" else "1" })
                "variationMaterialSuggestions" -> JsonArray((o["catalogue"] as JsonArray).map { row("name" to ((it as JsonObject)["name"] ?: JsonNull), "unit" to text("unit of " + it.text("defaultUnit"))) })
                "variationMaterialLineFields" -> JsonObject(o + ("quantity" to text(o.text("quantity") + o.text("unit"))))
                "variationMaterialQuantity" -> row("quantity" to (o["quantity"] ?: JsonNull), "quantityValue" to if (o.text("quantity").orEmpty().any(Char::isDigit)) JsonPrimitive(3) else JsonNull, "unit" to text("box"))
                "variationCustomLineError", "variationSubcontractorLineError" -> when {
                    // `typedMoney`: a typed text has pennies at most; a number is one that was stored before.
                    (o["cost"] as JsonPrimitive).isString && o.text("cost").orEmpty().substringAfter('.', "").length > 2 -> text("Type the amount like 1250.")
                    (o["cost"] as JsonPrimitive).content.isEmpty() -> text("Enter a cost.")
                    else -> JsonNull
                }
                // Every open line, where the rulebook names the first: "+" for something typed but the name, "*" for one being changed.
                "variationOpenLineMessage" -> (first as JsonArray).map { it as JsonObject }.filter { it.text("name")!!.isNotBlank() || it["typed"] == JsonPrimitive(true) }.joinToString { line ->
                    listOf(line.text("kind"), line.text("name"), num(line["hours"]).takeIf { it > 0 }).filterNotNull().joinToString(" ") + (if (line["typed"] == JsonPrimitive(true)) "+" else "") + if (line["editing"] == JsonPrimitive(true)) "*" else ""
                }.let { if (it.isEmpty()) JsonNull else text(it) }
                "moneyFieldValue" -> if ((first as JsonPrimitive).content.trim() == (args[1] as JsonPrimitive).content) args[1] else first
                "variationCustomLineFields", "variationSubcontractorLineFields" -> JsonObject(o + ("quantity" to JsonPrimitive(num(o["quantity"]))) + ("cost" to JsonPrimitive(Math.round(num(o["cost"]) * 100) / 100.0)))
                else -> return RuleAnswer.NoAnswer("not expected: $function")
            }
            return RuleAnswer.Value(value)
        }
    }

    private class Added(val id: String, val job: VariationJob, val form: VariationFormInput, val existing: List<JsonObject>, val prefix: String, val padding: Int)

    private inner class Saving : VariationSaving {
        override val online = MutableStateFlow(true)
        var answer: VariationSave = VariationSave.Saved("NEW")
        var hold: CompletableDeferred<Unit>? = null
        var opens: VariationOpened = VariationOpened.NotRead
        val added = mutableListOf<Added>()
        val edited = mutableListOf<Pair<JsonObject, VariationFormInput>>()
        val statuses = mutableListOf<Pair<String, String>>()
        /** The job passed with each open and status (known issue #511). */
        val jobs = mutableListOf<String?>()
        var openHold: CompletableDeferred<Unit>? = null
        var finished = 0
        private var ids = 0
        override fun newId() = "NEW-${++ids}"
        override suspend fun gate(): ActionGate = if (online.value) ActionGate.Enabled else ActionGate.Disabled("Connect to the internet to change this")
        var trades: List<String>? = listOf("Roofer")
        var tradeAnswer: VariationSave = VariationSave.Saved("variationTrades")
        val savedNow = mutableListOf<String>()
        override suspend fun savedTrades(session: Session): List<String>? = trades
        override suspend fun saveTrade(session: Session, trade: String): VariationSave { savedNow += trade; return tradeAnswer }
        override suspend fun open(session: Session, variationId: String, jobId: String?): VariationOpened {
            jobs += jobId
            openHold?.await()
            return opens
        }
        override suspend fun add(session: Session, id: String, job: VariationJob, form: VariationFormInput, existing: List<JsonObject>, prefix: String, padding: Int): VariationSave {
            added += Added(id, job, form, existing, prefix, padding)
            hold?.await()
            finished++
            return answer
        }
        override suspend fun edit(session: Session, opened: JsonObject, form: VariationFormInput): VariationSave {
            edited += opened to form
            return answer
        }
        override suspend fun setStatus(session: Session, variationId: String, status: String, jobId: String?): VariationSave {
            jobs += jobId
            statuses += variationId to status
            hold?.await()
            return answer
        }
    }

    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "admin", user = JsonObject(mapOf("firstName" to JsonPrimitive("Sam Lee"))), userDocument = JsonObject(emptyMap()),
    )
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private val stored = json("""{"id":"v1","voNumber":"VO-001"}""")
    /** Recognisable hours, never worked out here (`variationHourShortcuts`). */
    private val shortcuts = listOf(VariationHourShortcut("Half day", 3.75), VariationHourShortcut("Full day", 8.0), VariationHourShortcut("Day + 2", 11.0))
    private val page = VariationsPage(
        job = SiteJob("j1", "projects", "J-1", "Station Road"), allowed = true, trackerEnabled = false, variations = emptyList(),
        openCount = 0, hours = "0", cost = null, exportRows = listOf(stored), canSeeCosts = true, currency = "GBP",
        numberPrefix = "VO-", numberPadding = 3, fullDayHours = 8.0, hourShortcuts = shortcuts, jobStoredName = "The rulebook's name",
    )
    private val rules = Rules()
    private val saving = Saving()

    private fun TestScope.controller(page: VariationsPage = this@VariationEditorControllerTest.page, scope: CoroutineScope = backgroundScope, session: Session = this@VariationEditorControllerTest.session): VariationEditorController {
        var id = 0
        val intake = AttachmentIntake(files, "variation_evidence", redraw, "This photo could not be read.", UnconfinedTestDispatcher(testScheduler), jpegOnly = true)
        return VariationEditorController(rules, saving, scope, session, VariationEvidenceTools(files, files, files, intake), newId = { "N${++id}" }).apply { setPage(page) }
    }

    /** Uploads and evidence saves that answer as told: a file goes up at "up/{name}" and onto the variation. */
    private class Files : AttachmentUploads, StoredFileRemover, VariationEvidenceSaving {
        val sent = mutableListOf<Pair<AttachmentPlace, String>>()
        val bytes = mutableListOf<String>()
        val back = mutableListOf<String>()
        override fun picks(kind: String) = pickChecks { check(kind, it) }
        val linked = mutableListOf<Pair<String, List<String>>>()
        val removed = mutableListOf<Pair<String, String>>()
        val deleted = mutableListOf<Pair<String, Long?>>()
        var refuse: String? = null
        var goesUp: (String) -> AttachmentOutcome = { AttachmentOutcome.Stored(StoredUpload("up/$it", "https://files.test/$it")) }
        var hold: CompletableDeferred<Unit>? = null
        var link: (List<String>) -> VariationEvidenceLink = { VariationEvidenceLink(linked = it.toSet()) }
        var removal: VariationSave = VariationSave.Saved("v1")
        var mayDelete = true
        override suspend fun checkBeforeCopy(kind: String, fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult? = null
        override suspend fun check(kind: String, source: UploadSource): UploadCheckResult = refuse?.let { UploadCheckResult.Refused(it) } ?: UploadCheckResult.Allowed("image/jpeg")
        override suspend fun upload(session: Session, place: AttachmentPlace, source: UploadSource, stallMs: Long?, onSent: (Long) -> Unit): AttachmentOutcome {
            assertEquals(60_000L, stallMs)
            hold?.await()
            sent += place to source.fileName
            // One that went from the phone meanwhile has none.
            if (source.file.exists()) bytes += source.file.readText()
            return goesUp(source.fileName)
        }
        override fun takeBack(session: Session, files: List<StoredUpload>) { back += files.map { it.path } }
        override suspend fun remove(session: Session, path: String, uploadedAtMs: Long?): Boolean { deleted += path to uploadedAtMs; return mayDelete }
        override suspend fun linkEvidence(session: Session, variationId: String, files: List<VariationEvidenceFile>, jobId: String?): VariationEvidenceLink {
            linked += variationId to files.map { it.storagePath }
            return link(files.map { it.storagePath })
        }
        override suspend fun removeEvidence(session: Session, variationId: String, evidenceId: String, jobId: String?): VariationSave { removed += variationId to evidenceId; return removal }
    }
    private val files = Files()
    private val redraw = FakeRedraw()
    private fun photo(name: String) = UploadSource(File.createTempFile("evidence", ".jpg").apply { deleteOnExit(); writeBytes(byteArrayOf(1, 2, 3)) }, name, "image/jpeg", photo = true)

    private val VariationEditorController.ui get() = editor.value!!
    private fun test(work: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) { work() }

    // MARK: - Opening

    @Test fun aNewVariationShowsTheNextNumberAndAnEmptyForm() = test {
        val c = controller()
        c.openNew()
        assertEquals("VO-002", c.ui.number)
        assertEquals(VariationNumberNote.NEXT, c.ui.numberNote)
        assertEquals("The rulebook's name", c.ui.jobName)
        assertEquals(listOf("no", "m", "box", "kg"), c.ui.units)
        assertEquals("no", c.ui.materialComposer.unit)
        assertEquals("the rulebook's list with the organisation's own", listOf("Electrician", "Plumber", "Roofer"), c.ui.trades)
        assertFalse("no heading yet", c.ui.canSave)
        c.setHeading("  ")
        assertFalse(c.ui.canSave)
        c.setHeading("Extra lighting")
        assertTrue(c.ui.canSave)
    }

    /** The boxes show the page's own copy: each letter is in it at once, before anything else runs, so none typed fast is lost. */
    @Test fun lettersTypedFastAreAllKept() = runTest {
        val c = controller()
        c.openNew()
        runCurrent()
        for (n in 1.."Extra lighting".length) {
            val letters = "Extra lighting".take(n)
            c.setHeading(letters)
            assertEquals(letters, c.ui.heading)
            c.setDescription(letters)
            assertEquals(letters, c.ui.description)
        }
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

    @Test fun aNumberTypedJustBeforeSaveIsTheOneSaved() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        val hold = CompletableDeferred<Unit>()
        rules.hold = hold
        c.setNumber("EX-9")
        assertEquals("EX-9" to VariationNumberNote.OWN, c.ui.number to c.ui.numberNote)
        c.useNextNumber()
        assertFalse("no number until the rulebook has answered", c.ui.canSave)
        c.setNumber("EX-9")
        c.save()
        assertTrue("Save asks the rulebook for a line not added first", saving.added.isEmpty())
        hold.complete(Unit)
        assertEquals("EX-9", saving.added.single().form.voNumber)
    }

    /** The rulebook's name for the job comes with its row; until then nothing is put together from the header's. */
    @Test fun withoutTheRulebooksNameForTheJobNothingCanBeAdded() = test {
        val noName = page.copy(jobStoredName = null)
        assertFalse(VariationEditorController.canAdd(noName))
        val c = controller(noName)
        c.openNew()
        assertNull(c.editor.value)
        assertTrue(VariationEditorController.canAdd(page))
        assertFalse(VariationEditorController.canAdd(page.copy(allowed = false)))
    }

    /** Row 1783: whether the tracker is on, and its prefix, are not known. Before, that counted as off, and VO-002 could be given without the job's prefix. */
    @Test fun nothingIsNumberedUntilTheJobsTrackerWasRead() = test {
        val failed = page.copy(trackerUnread = NotRead.FAILED)
        assertFalse(VariationEditorController.canAdd(failed))
        controller(failed).let { it.openNew(); assertNull(it.editor.value) }
        // Not here yet (a phone without a signal, a job that never had a tracker): the form opens, and Save waits.
        val waiting = page.copy(trackerUnread = NotRead.WAITING)
        assertTrue(VariationEditorController.canAdd(waiting))
        val offline = controller(waiting)
        offline.openNew()
        offline.setHeading("Extra lighting")
        assertEquals(listOf(null, NotRead.WAITING, false, false), offline.ui.let { listOf(it.number, it.trackerUnread, it.rulesUnavailable, it.canSave) })
        offline.save()
        assertEquals(0, saving.added.size)
        offline.setPage(page)
        assertEquals(listOf("VO-002", null, true), offline.ui.let { listOf(it.number, it.trackerUnread, it.canSave) })
        offline.cancel()
        // A form open since before Android closed the app: what was typed stays, with no number and no Save.
        val before = controller()
        before.openNew()
        before.setHeading("Extra lighting")
        val c = controller(page.copy(trackerUnread = NotRead.FAILED))
        c.reopen(before.filled()!!)
        assertEquals(listOf("Extra lighting", null, NotRead.FAILED, false, false), c.ui.let { listOf(it.heading, it.number, it.trackerUnread, it.rulesUnavailable, it.canSave) })
        c.save()
        assertEquals(0, saving.added.size)
        c.setPage(page.copy(trackerEnabled = true))
        assertEquals(listOf("VO-002", VariationNumberNote.NEXT_IN_TRACKER, null, true), c.ui.let { listOf(it.number, it.numberNote, it.trackerUnread, it.canSave) })
    }

    /** One that has its number already is saved whatever the tracker says. */
    @Test fun anEditDoesNotWaitForTheTracker() = test {
        saving.opens = VariationOpened.Ready(json("""{"id":"v1","voNumber":"VO-001","heading":"Wall","description":"","parentName":"J-1"}"""))
        val c = controller(page.copy(trackerUnread = NotRead.FAILED))
        c.openEdit("v1")
        assertNull(c.ui.trackerUnread)
        assertEquals("VO-001", c.ui.number)
        assertTrue(c.ui.canSave)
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

    @Test fun missingUnitsAreStillSaidWhenTheConnectionComesBack() = test {
        rules.silent = setOf("VARIATION_MATERIAL_UNITS")
        saving.online.value = false
        val c = controller()
        c.openNew()
        assertTrue(c.ui.rulesUnavailable)
        saving.online.value = true
        assertTrue("the number is there, the units are not", c.ui.rulesUnavailable)
        rules.silent = emptySet()
        c.retry()
        assertFalse(c.ui.rulesUnavailable)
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
        c.setOperatives("2")
        c.setHours("4,5")
        assertEquals(9.0, c.ui.figures.composerHours!!, 0.0)
        c.commitLabour()
        assertEquals(json("""{"id":"N1","trade":"Electrician","operatives":2,"hoursEach":4.5,"hours":9.0}"""), c.ui.labour.single())
        assertEquals(9.0, c.ui.figures.labourHours!!, 0.0)
        assertEquals(mapOf("N1" to "crew of 2"), c.ui.figures.crewTexts)
        assertEquals("ready for the next one", LabourComposer(open = true, hours = "8"), c.ui.labourComposer)
    }

    /** Half day, Full day and Day + 2 (P592): the page's, and gone when the page has none any more. */
    @Test fun theHoursButtonsAreThePagesAndEachSetsItsHours() = test {
        val c = controller()
        c.openNew()
        runCurrent()
        assertEquals(shortcuts, c.ui.hourShortcuts)
        c.openLabour()
        for ((button, typed) in shortcuts.zip(listOf("3.75", "8", "11"))) {
            c.setHours(numberInput(button.hours))
            assertEquals(button.label, typed, c.ui.labourComposer.hours)
        }
        c.setPage(page.copy(fullDayHours = 0.0, hourShortcuts = emptyList()))
        assertEquals(emptyList<VariationHourShortcut>(), c.ui.hourShortcuts)
        assertEquals("what was typed stays", "11", c.ui.labourComposer.hours)
        c.openLabour()
        assertEquals("no full day known: an empty box, never 0 (`variationNewLabourHours`)", "", c.ui.labourComposer.hours)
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
    }

    @Test fun theOperativesBoxIsClearedAndTypedAgain() = test {
        val c = controller()
        c.openNew()
        c.chooseTrade("Electrician")
        c.setHours("2")
        for (typed in listOf("", " ", "0", "-1", "1.5", "two", "99999999999")) {
            c.setOperatives(typed)
            assertEquals("shown as typed", typed, c.ui.labourComposer.operatives)
            assertFalse("'$typed' is nobody", c.ui.labourComposer.canCommit)
            assertNull(c.ui.figures.composerHours)
            c.commitLabour()
            assertTrue(c.ui.labour.isEmpty())
        }
        c.setOperatives("4")
        assertEquals(8.0, c.ui.figures.composerHours!!, 0.0)
        c.bumpOperatives(1)
        assertEquals("5", c.ui.labourComposer.operatives)
        c.setOperatives("")
        c.bumpOperatives(-1)
        assertEquals("never below one", "1", c.ui.labourComposer.operatives)
    }

    @Test fun aDoubleTapAddsOneLine() = test {
        val c = controller()
        c.openNew()
        fun twice(add: () -> Unit) {
            val hold = CompletableDeferred<Unit>()
            rules.hold = hold
            add()
            add()
            rules.hold = null
            hold.complete(Unit)
        }
        c.openLabour(); c.chooseTrade("Electrician")
        twice(c::commitLabour)
        assertEquals(1, c.ui.labour.size)
        c.setMaterial(MaterialComposer("Cable", "1", "m"))
        twice(c::commitMaterial)
        assertEquals(1, c.ui.materials.size)
        c.setCustom(VariationCostInput(name = "Skip", cost = "150"))
        twice(c::commitCustom)
        assertEquals(1, c.ui.customLines.size)
        c.setSubcontractor(VariationCostInput(name = "Acme", cost = "150"))
        twice(c::commitSubcontractor)
        assertEquals(1, c.ui.subcontractorLines.size)
    }

    @Test fun aLineOfAClosedFormNeverReachesTheNextOne() = test {
        val c = controller()
        c.openNew()
        c.chooseTrade("Electrician")
        val hold = CompletableDeferred<Unit>()
        rules.hold = hold
        c.commitLabour()
        c.cancel()
        rules.hold = null
        c.openNew()
        hold.complete(Unit)
        assertTrue(c.ui.labour.isEmpty())
    }

    /** iOS `commitLabour`: "Add" asks first; "Add separate" is a line of its own, as typed. */
    @Test fun aTradeAddedTwiceAsksThenIsTwoLines() = test {
        val c = controller()
        c.openNew()
        c.chooseTrade("Electrician")
        c.commitLabour()
        c.addSeparateLabour()
        c.mergeLabour()
        assertEquals("neither button is there yet", 1, c.ui.labour.size)
        c.chooseTrade("Electrician")
        c.commitLabour()
        assertEquals("N1", c.ui.labourComposer.duplicateOf)
        assertEquals("N1", c.ui.sameTradeLine!!.id)
        assertEquals("nothing is added until one is chosen", 1, c.ui.labour.size)
        assertEquals("`variationLabourTwinWarning`", VariationTwinWarning("Electrician is there", " at 8.0."), c.ui.figures.twinWarning)
        c.commitLabour()
        assertEquals("nor by Done on the keyboard", 1, c.ui.labour.size)
        // The hours can still be changed, as on the iPhone and the website: the question stays.
        c.setHours("3")
        assertEquals("N1", c.ui.labourComposer.duplicateOf)
        assertEquals("the line that is there, not the hours being typed", VariationTwinWarning("Electrician is there", " at 8.0."), c.ui.figures.twinWarning)
        c.addSeparateLabour()
        assertNull(c.ui.figures.twinWarning)
        assertEquals(listOf("Electrician" to 8.0, "Electrician" to 3.0), c.ui.labour.map { it.text("trade") to it.number("hours") })
        assertEquals("ready for the next one", LabourComposer(open = true, hours = "8"), c.ui.labourComposer)
        c.removeLabour("N1")
        assertEquals("only the line that was removed", listOf(3.0), c.ui.labour.map { it.number("hours") })
    }

    @Test fun aTradeAddedTwiceIsMergedIntoTheLineThatIsThere() = test {
        val c = controller()
        c.openNew()
        c.chooseTrade("Electrician")
        c.commitLabour()
        c.chooseTrade("Plumber")
        c.commitLabour()
        c.chooseTrade("Electrician")
        c.setOperatives("2")
        c.setHours("4")
        c.commitLabour()
        c.mergeLabour()
        assertEquals("in its place", listOf("N1" to 16.0, "N2" to 8.0), c.ui.labour.map { it.id to it.number("hours") })
        assertEquals(1.0, c.ui.labour.first().number("operatives")!!, 0.0)
        assertEquals(VariationToast.Merged("Electrician", "16 written"), c.ui.toast)
        assertEquals("the box closes", LabourComposer(open = false, hours = "8"), c.ui.labourComposer)
        assertEquals(24.0, c.ui.figures.labourHours!!, 0.0)
    }

    /** A quarter hour is written by the rulebook (`variationHoursText`), never rounded to one decimal on this phone. */
    @Test fun everyHoursFigureIsWrittenByTheRulebook() = test {
        val c = controller()
        c.openNew()
        c.chooseTrade("Electrician")
        c.setOperatives("3")
        c.setHours("7.25")
        assertEquals("on the Add button", "21.75 written", c.ui.figures.hoursTexts[c.ui.figures.composerHours])
        c.commitLabour()
        val line = c.ui.labour.single()
        assertEquals("the total and the line", "21.75 written", c.ui.figures.hoursTexts[c.ui.figures.labourHours])
        assertEquals("21.75 written", c.ui.figures.hoursTexts[line.number("hours")])
        assertEquals("each, as the question about the same trade says it", "7.25 written", c.ui.figures.hoursTexts[line.number("hoursEach")])
        rules.silent = setOf("variationHoursText")
        c.setHours("7.5")
        assertTrue("no answer is a dash, never a figure of its own", c.ui.figures.hoursTexts.isEmpty())
    }

    @Test fun aLineRemovedWhileItIsMergedLosesNothingTyped() = test {
        val c = controller()
        c.openNew()
        c.chooseTrade("Electrician")
        c.commitLabour()
        c.chooseTrade("Electrician")
        c.setHours("3")
        c.commitLabour()
        val hold = CompletableDeferred<Unit>()
        rules.hold = hold
        c.mergeLabour()
        c.removeLabour("N1")
        rules.hold = null
        hold.complete(Unit)
        assertTrue(c.ui.labour.isEmpty())
        assertEquals("what was typed stays, to add", LabourComposer(open = true, trade = "Electrician", hours = "3"), c.ui.labourComposer)
        assertEquals("not said to be merged", VariationToast.Removed("Electrician"), c.ui.toast)
        c.undo()
        assertEquals("and Undo still brings the line back as it was", listOf("N1" to 8.0), c.ui.labour.map { it.id to it.number("hours") })
    }

    @Test fun theQuestionGoesWithAnotherTradeOrTheLineItIsAbout() = test {
        val c = controller()
        c.openNew()
        c.chooseTrade("Electrician")
        c.commitLabour()
        c.chooseTrade("Electrician")
        c.commitLabour()
        c.chooseTrade("Plumber")
        assertNull(c.ui.labourComposer.duplicateOf)
        c.chooseTrade("Electrician")
        c.commitLabour()
        c.removeLabour("N1")
        assertNull(c.ui.labourComposer.duplicateOf)
        assertEquals("what was typed stays", "Electrician", c.ui.labourComposer.trade)
        c.commitLabour()
        assertEquals("nothing to ask about", 1, c.ui.labour.size)
        // A line being changed to its own or another line's trade is never asked about.
        c.chooseTrade("Plumber")
        c.commitLabour()
        c.editLabour(c.ui.labour.last().id)
        c.chooseTrade("Electrician")
        c.commitLabour()
        assertEquals(listOf("Electrician", "Electrician"), c.ui.labour.map { it.text("trade") })
    }

    @Test fun noAnswerForTheSameTradeAddsNothing() = test {
        val c = controller()
        c.openNew()
        c.chooseTrade("Electrician")
        rules.silent = setOf("variationLabourTwin")
        c.commitLabour()
        assertEquals(VariationEditorError.Rules, c.ui.error)
        assertTrue(c.ui.labour.isEmpty())
        rules.silent = setOf("variationLabourMergedLine")
        c.commitLabour()
        assertNull("said no longer", c.ui.error)
        c.chooseTrade("Electrician")
        rules.silent = setOf("variationLabourTwinWarning")
        c.commitLabour()
        assertEquals("no question without its words", VariationEditorError.Rules, c.ui.error)
        assertNull(c.ui.sameTradeLine)
        rules.silent = setOf("variationLabourMergedLine")
        c.commitLabour()
        c.mergeLabour()
        assertEquals(VariationEditorError.Rules, c.ui.error)
        assertEquals("the line is as it was, and the question still there", listOf(8.0), c.ui.labour.map { it.number("hours") })
        assertEquals("N1", c.ui.labourComposer.duplicateOf)
    }

    /** A new variation stores who added it, and no rule says what to store for a person with no name and no email (P596). */
    @Test fun withoutANameSaveIsOffOnANewVariationOnly() = test {
        saving.opens = VariationOpened.Ready(json("""{"id":"v1","voNumber":"VO-001","heading":"Wall","description":"","parentName":"J-1"}"""))
        val c = controller(session = session.copy(email = "s@x.test", user = JsonObject(emptyMap())))
        c.openNew()
        c.setHeading("Extra lighting")
        runCurrent()
        assertTrue(c.ui.noName)
        assertFalse(c.ui.canSave)
        c.save()
        assertTrue(saving.added.isEmpty())
        c.cancel()
        c.openEdit("v1")
        assertFalse(c.ui.noName)
        assertTrue("an edit stores the person's id only", c.ui.canSave)
    }

    /** iOS `focusedField`: hours after a trade, the quantity after a picked name or a refusal, the name after an add. */
    @Test fun theCursorGoesWhereTheIphonePutsIt() = test {
        val c = controller()
        c.openNew()
        assertNull("no keyboard when the form opens", c.ui.focus)
        c.chooseTrade("Plumber")
        assertEquals(VariationEditorField.HOURS, c.ui.focus)
        c.focused()
        assertNull("asked for once", c.ui.focus)
        c.pickMaterial(VariationMaterialHit("Cable", "m"))
        assertEquals(VariationEditorField.MATERIAL_QUANTITY, c.ui.focus)
        c.focused()
        c.setMaterial(MaterialComposer("Cable", "0", "m"))
        c.commitMaterial()
        assertEquals("a refused quantity", VariationEditorField.MATERIAL_QUANTITY, c.ui.focus)
        c.focused()
        c.setMaterial(MaterialComposer("Cable", "1", "m"))
        c.commitMaterial()
        assertEquals("ready for the next material", VariationEditorField.MATERIAL_NAME, c.ui.focus)
        c.focused()
        c.editMaterial("N1")
        assertEquals(VariationEditorField.MATERIAL_NAME, c.ui.focus)
    }

    @Test fun anOldLineIsEditedAsOnePersonForItsHours() = test {
        val old = json("""{"id":"L0","trade":"Plasterer","hours":3}""")
        saving.opens = VariationOpened.Ready(json("""{"id":"v1","voNumber":"VO-001","heading":"Wall","description":"","parentName":"J-1"}""").let { JsonObject(it + ("labour" to JsonArray(listOf(old)))) })
        val c = controller()
        c.openEdit("v1")
        assertEquals("untouched, exactly as stored", listOf(old), c.ui.labour)
        c.editLabour("L0")
        assertEquals(LabourComposer(true, "Plasterer", "1", "3", editId = "L0"), c.ui.labourComposer)
        assertEquals(VariationEditorField.HOURS, c.ui.focus)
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

    /** Web `VariationsWorkspace.saveEdit`: the organisation's list gets a typed trade with the variation, never before it. */
    @Test fun aTypedTradeIsOfferedFirstAndGoesToTheListWithTheVariation() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        c.addTrade(" Glazier ")
        assertEquals("Glazier", c.ui.labourComposer.trade)
        assertEquals(listOf("Glazier", "Electrician", "Plumber", "Roofer"), c.ui.trades)
        assertEquals(1, c.ui.typedTrades)
        c.commitLabour()
        c.addTrade("electrician")
        c.addTrade("ROOFER")
        c.addTrade("glazier")
        assertEquals("used as typed", "glazier", c.ui.labourComposer.trade)
        assertEquals("not listed twice", listOf("Glazier", "Electrician", "Plumber", "Roofer"), c.ui.trades)
        assertNull(c.ui.error)
        assertTrue("nothing before the variation is saved", saving.savedNow.isEmpty())
        c.save()
        assertEquals("the last one is not added yet", open("labour glazier 8.0"), c.ui.error)
        assertTrue("and no trade is saved for it", saving.savedNow.isEmpty())
        c.cancelLabour()
        c.save()
        assertNull("the form closes", c.editor.value)
        assertEquals("the one on a line, not those only typed", listOf("Glazier"), saving.savedNow)
        assertNull(c.alert.value)
    }

    @Test fun aFormGivenUpOrRefusedSavesNoTrade() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        c.addTrade("Glazier")
        c.commitLabour()
        saving.answer = VariationSave.Failed("Not saved")
        c.save()
        assertEquals(VariationEditorError.Words("Not saved"), c.ui.error)
        c.cancel()
        assertTrue(saving.savedNow.isEmpty())
        c.openNew()
        assertEquals("not a trade typed on the next form", 0, c.ui.typedTrades)
        assertEquals(listOf("Electrician", "Plumber", "Roofer"), c.ui.trades)
    }

    @Test fun aTypedTradeIsSavedWhenThePageIsLeftDuringTheSave() = test {
        val pageScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + Job())
        val c = controller(scope = pageScope)
        c.openNew()
        c.setHeading("Extra lighting")
        c.addTrade("Glazier")
        c.commitLabour()
        val hold = CompletableDeferred<Unit>()
        saving.hold = hold
        c.save()
        pageScope.cancel()
        assertTrue(saving.savedNow.isEmpty())
        hold.complete(Unit)
        assertEquals(listOf("Glazier"), saving.savedNow)
    }

    /** iOS `tradeChips`: the first five of the list, and up to six with a trade typed here. */
    @Test fun theChipsAreTheFirstOfTheList() {
        val list = List(9) { "T$it" }
        assertEquals(list.take(5), VariationEditorUi(null, "", null, VariationNumberNote.NEXT, trades = list).tradeChips)
        for (typed in listOf(1, 3)) assertEquals(list.take(6), VariationEditorUi(null, "", null, VariationNumberNote.NEXT, trades = list, typedTrades = typed).tradeChips)
    }

    @Test fun aTradeThatIsNotAddedToTheListIsSaidAndTheVariationStaysSaved() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        c.addTrade("Glazier")
        c.commitLabour()
        saving.tradeAnswer = VariationSave.Offline("Connect to the internet to change this")
        c.save()
        assertNull("saved, so the form closes", c.editor.value)
        assertEquals("Glazier", saving.added.single().form.labour.single().text("trade"))
        assertEquals(VariationAlert(VariationAlert.About.TRADE, VariationEditorError.TradeNotAdded), c.alert.value)
    }

    /** Once the page has closed: a trade that was not added is no "Change not saved", as the variation is saved (iOS "Trade not added"). */
    @Test fun afterThePageTheTradeIsSaidUnderItsOwnTitle() {
        fun late(about: VariationAlert.About, error: VariationEditorError) = VariationAlert(about, error).lateReason(said = { "words" }, named = { "title $it" })
        val refused = VariationEditorError.Words("No permission.")
        assertEquals(LateReason.Warning(R.string.variation_editor_trade_not_added_title, "words"), late(VariationAlert.About.TRADE, VariationEditorError.TradeNotAdded))
        assertEquals(LateReason.Warning(R.string.variation_saved_title, "words"), late(VariationAlert.About.SAVED, refused))
        assertEquals(LateReason.Words("words", "title ${R.string.variation_editor_save_variation}"), late(VariationAlert.About.SAVE, refused))
        assertEquals(LateReason.NoRules("title ${R.string.variation_status_failed}"), late(VariationAlert.About.STATUS, VariationEditorError.Rules))
        assertNull(late(VariationAlert.About.EDIT, refused))
        val files = VariationAlert(VariationAlert.About.SAVE, VariationEditorError.SavedWithoutFiles(1, null), VariationNamed("VO-002", "Station Road"))
        assertEquals("which variation goes with it", LateReason.Words("VO-002 on Station Road", "Save"), files.lateReason(said = { "${it.of?.number} on ${it.of?.jobName}" }, named = { "Save" }))
    }

    @Test fun withoutTheRulesTheTradesSaySoUntilTryAgain() = test {
        rules.silent = setOf("variationTradeOptions")
        val c = controller()
        c.openNew()
        assertTrue(c.ui.tradesUnavailable)
        assertTrue("never a list of its own", c.ui.trades.isEmpty())
        c.addTrade("Glazier")
        assertEquals("a typed one is still used", "Glazier", c.ui.labourComposer.trade)
        rules.silent = emptySet()
        c.retry()
        assertFalse(c.ui.tradesUnavailable)
        assertEquals("and offered once there is a list", listOf("Glazier", "Electrician", "Plumber", "Roofer"), c.ui.trades)
    }

    @Test fun savedTradesThatCannotBeReadLeaveTheStandardOnes() = test {
        saving.trades = null
        val c = controller()
        c.openNew()
        assertEquals(listOf("Electrician", "Plumber"), c.ui.trades)
        assertFalse(c.ui.tradesUnavailable)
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
        rules.silent = setOf("variationMaterialQuantityTyped")
        c.setMaterial(MaterialComposer(" Cable ", " ", "m"))
        c.commitMaterial()
        assertEquals(VariationEditorError.Rules, c.ui.error)
        assertTrue(c.ui.materials.isEmpty())
        rules.silent = emptySet()
        // A blank quantity is 1 (`variationMaterialQuantityTyped`).
        c.commitMaterial()
        assertEquals(json("""{"id":"N1","name":"Cable","quantity":"1m","unit":"m"}"""), c.ui.materials.single())
        assertNull(c.ui.error)
        assertEquals("the unit stays for the next one", MaterialComposer(unit = "m"), c.ui.materialComposer)
        c.editMaterial("N1")
        assertEquals(MaterialComposer("Cable", "3", "box", "N1"), c.ui.materialComposer)
        c.removeMaterial("N1")
        assertEquals("its composer closes with it", MaterialComposer(unit = "box"), c.ui.materialComposer)
    }

    /** An old line whose quantity is a text and no number: a blank box is refused, never saved as 1 (rulebook 1.190.0, point 27). */
    @Test fun anOldQuantityInWordsNeedsANumber() = test {
        val c = controller()
        c.openNew()
        c.setMaterial(MaterialComposer("Cable", "as needed", ""))
        c.commitMaterial()
        c.editMaterial("N1")
        assertEquals(MaterialComposer("Cable", "as needed", "box", "N1", storedText = "as needed"), c.ui.materialComposer)
        c.setMaterial(c.ui.materialComposer.copy(quantity = " "))
        c.commitMaterial()
        assertEquals(VariationEditorError.Words("Too small."), c.ui.error)
        assertEquals("as needed", c.ui.materials.single().text("quantity"))
        c.setMaterial(c.ui.materialComposer.copy(quantity = "2"))
        c.commitMaterial()
        assertEquals("2box", c.ui.materials.single().text("quantity"))
        assertNull(c.ui.error)
        c.setMaterial(MaterialComposer("Clips", " ", "no"))
        c.commitMaterial()
        assertEquals("a new line left blank is still 1", "1no", c.ui.materials.last().text("quantity"))
    }

    /** `variationMaterialSuggestions`: each with the unit it starts with; without an answer that is said, until Try again, and the name can still be typed. */
    @Test fun aPickedMaterialBringsItsUnit() = test {
        val c = controller()
        c.openNew()
        c.setCatalogue(listOf(json("""{"name":"Clips","defaultUnit":"Box"}"""), json("""{"name":"Cable","defaultUnit":"Drum"}""")))
        c.setMaterial(MaterialComposer("C", "", "m"))
        assertEquals(listOf(VariationMaterialHit("Clips", "unit of Box"), VariationMaterialHit("Cable", "unit of Drum")), c.ui.suggestions)
        c.pickMaterial(c.ui.suggestions.first())
        assertEquals(MaterialComposer("Clips", "", "unit of Box"), c.ui.materialComposer)
        assertFalse(c.ui.suggestionsUnavailable)
        rules.silent = setOf("variationMaterialSuggestions")
        c.setMaterial(MaterialComposer("Ca", "", "m"))
        assertEquals(emptyList<VariationMaterialHit>(), c.ui.suggestions)
        assertTrue("never told as no suggestions", c.ui.suggestionsUnavailable)
        rules.silent = emptySet()
        c.retry()
        assertFalse(c.ui.suggestionsUnavailable)
        assertEquals("the typed name stays", "Ca", c.ui.materialComposer.name)
        assertTrue(c.ui.suggestions.isNotEmpty())
        rules.silent = setOf("variationMaterialSuggestions")
        c.setMaterial(MaterialComposer("Cab", "", "m"))
        assertTrue(c.ui.suggestionsUnavailable)
        c.commitMaterial()
        assertEquals("a typed one is still added", "Cab", c.ui.materials.last().text("name"))
        assertFalse(c.ui.suggestionsUnavailable)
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

    /** A cost from before with parts of a penny does not stop another change to its line (`moneyFieldValue`, iOS `costValue`); the rule stores whole pennies, as on the iPhone. */
    @Test fun anOldCostWithPartsOfAPennyDoesNotStopItsDescriptionChanging() = test {
        assertEquals(listOf("8", "12.5", "18.375", "18.3755"), listOf(8.0, 12.5, 18.375, 18.3755).map(::costText))
        val old = JsonObject(mapOf("id" to JsonPrimitive("C1"), "name" to JsonPrimitive("Skip"), "quantity" to JsonPrimitive(1), "cost" to JsonPrimitive(18.375)))
        val kept = VariationCostInput(id = "C1", name = "Skip", cost = costText(18.375), storedCost = old.number("cost"))
        val c = controller()
        c.openNew()
        c.setCustom(kept.copy(description = "Eight yard"))
        c.commitCustom()
        assertEquals(null, c.ui.error)
        assertEquals(18.38, c.ui.customLines.single().number("cost"))
        c.editCustom("C1")
        assertEquals("the line opens with its stored cost beside its text", "18.38" to 18.38, c.ui.customComposer.let { it.cost to it.storedCost })
        c.setCustom(c.ui.customComposer.copy(cost = "18.376"))
        c.commitCustom()
        assertEquals("once changed it is read as typed", VariationEditorError.Words("Type the amount like 1250."), c.ui.error)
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
        assertNotNull("open until it is saved", c.editor.value)
        saving.hold!!.complete(Unit)
        assertNull(c.editor.value)
        val sent = saving.added.single()
        assertEquals(VariationJob("j1", "projects", "The rulebook's name"), sent.job)
        assertEquals("NEW-1", sent.id)
        assertEquals("VO-002", sent.form.voNumber)
        assertEquals("Extra lighting" to "In the hall", sent.form.heading to sent.form.description)
        assertEquals("N1", sent.form.labour.single().id)
        assertEquals(Triple(listOf(stored), "VO-", 3), Triple(sent.existing, sent.prefix, sent.padding))
    }

    @Test fun savingAgainIsTheSameVariationWithTheSameNumber() = test {
        saving.answer = VariationSave.Failed("The network connection was lost.")
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        c.save()
        // It was saved after all: the page shows it before the person tries again.
        c.setPage(page.copy(exportRows = listOf(stored, json("""{"id":"new-1","voNumber":"VO-002"}"""))))
        assertEquals("its own number is not another one", "VO-002", c.ui.number)
        saving.answer = VariationSave.Saved("NEW-1")
        c.save()
        assertEquals(listOf("NEW-1" to "VO-002", "NEW-1" to "VO-002"), saving.added.map { it.id to it.form.voNumber })
        assertNull(c.editor.value)
        c.openNew()
        c.setHeading("Another one")
        c.save()
        assertEquals("the next form is another variation", "NEW-2", saving.added.last().id)
    }

    /** The first save went in, its answer was lost, and somebody removed it. Failed before: every press was refused. */
    @Test fun whatWasSavedAndRemovedMeanwhileIsAddedAsANewOne() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        for (answer in listOf(VariationSave.Failed("The network connection was lost."), VariationSave.Refused("It is gone.", removed = true))) {
            saving.answer = answer
            c.save()
        }
        assertEquals("said once, with what was typed", VariationEditorError.Words("It is gone.") to "Extra lighting", c.ui.error to c.ui.heading)
        saving.answer = VariationSave.Saved("NEW-2")
        c.save()
        assertEquals("a new id only after that answer", listOf("NEW-1", "NEW-1", "NEW-2"), saving.added.map { it.id })
        assertNull(c.editor.value)
    }

    @Test fun cancelWhileSavingClosesTheFormAndAFailureIsStillSaid() = test {
        val hold = CompletableDeferred<Unit>()
        saving.hold = hold
        saving.answer = VariationSave.Failed("No permission.")
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        c.save()
        c.cancel()
        assertNull(c.editor.value)
        c.openNew()
        hold.complete(Unit)
        assertEquals(VariationAlert(VariationAlert.About.SAVE, VariationEditorError.Words("No permission.")), c.alert.value)
        assertNull("not the new form's", c.ui.error)
        assertFalse(c.ui.busy)
    }

    @Test fun aSaveOnItsWayOutlivesThePage() = test {
        val hold = CompletableDeferred<Unit>()
        saving.hold = hold
        val pageScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + Job())
        val c = controller(scope = pageScope)
        c.openNew()
        c.setHeading("Extra lighting")
        c.save()
        pageScope.cancel()
        assertEquals(0, saving.finished)
        hold.complete(Unit)
        assertEquals(1, saving.finished)
    }

    /** Somebody's changed access takes the page with the form open while Save is on its way, and the save is refused: it is said over the app. Before, on a form that was gone. */
    @Test fun aSaveRefusedAfterThePageHasGoneIsStillSaid() = test {
        saving.answer = VariationSave.Refused("No permission.")
        val hold = CompletableDeferred<Unit>()
        saving.hold = hold
        val pageScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + Job())
        val c = controller(scope = pageScope)
        c.openNew()
        c.setHeading("Extra lighting")
        c.save()
        pageScope.cancel()
        assertNull(c.alert.value)
        hold.complete(Unit)
        assertEquals(VariationAlert(VariationAlert.About.SAVE, VariationEditorError.Words("No permission.")), c.alert.value)
    }

    @Test fun aRefusedSaveStaysOpenWithTheReason() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        val reasons = listOf(
            VariationSave.Refused("VO-002 is already used.") to VariationEditorError.Words("VO-002 is already used."),
            VariationSave.Failed("No permission.") to VariationEditorError.Words("No permission."),
            VariationSave.Offline("Offline.") to VariationEditorError.Words("Offline."),
            VariationSave.NoName to VariationEditorError.NoName,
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
        assertEquals(listOf(VariationEvidenceRow("e1", "photo.jpg")), c.ui.evidence)
        c.save()
        assertNull(c.editor.value)
        assertEquals(row to "Wall", saving.edited.single().let { it.first to it.second.heading })
        assertTrue(saving.added.isEmpty())
    }

    @Test fun aVariationThatCannotBeOpenedSaysSo() = test {
        val hold = CompletableDeferred<Unit>()
        saving.openHold = hold
        val c = controller()
        c.openEdit("v1")
        assertEquals("Edit shows it is on its way", "v1", c.opening.value)
        hold.complete(Unit)
        assertNull(c.opening.value)
        assertNull(c.editor.value)
        assertEquals(VariationAlert(VariationAlert.About.EDIT, VariationEditorError.NotRead), c.alert.value)
        c.dismissAlert()
        assertNull(c.alert.value)
    }

    /** The page closed while a variation was still being read: Edit is not greyed out at the next visit, and the late answer changes nothing. */
    @Test fun aVariationStillBeingReadIsForgottenWhenThePageCloses() = test {
        val late = CompletableDeferred<Unit>()
        saving.openHold = late
        val c = controller()
        c.openEdit("v1")
        c.cancel()
        assertNull(c.opening.value)
        val now = CompletableDeferred<Unit>()
        saving.openHold = now
        c.openEdit("v1")
        late.complete(Unit)
        assertEquals("the one asked for now is still on its way", "v1", c.opening.value)
        assertNull(c.alert.value)
        now.complete(Unit)
        assertNull(c.opening.value)
    }

    // MARK: - Evidence

    private val VariationEditorController.names get() = ui.evidence.map { it.name to it.queued }

    @Test fun pickedFilesWaitForSaveThenGoOnTheNewVariation() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        val (wall, roof) = photo("wall.jpg") to photo("roof.jpg")
        c.pickEvidence(wall)
        c.pickEvidence(roof)
        assertEquals(listOf("wall.jpg" to true, "roof.jpg" to true), c.names)
        assertTrue("nothing goes up before Save", files.sent.isEmpty())
        saving.answer = VariationSave.Saved("NEW-1")
        c.save()
        assertNull(c.editor.value)
        assertEquals(listOf("wall.jpg", "roof.jpg").map { AttachmentPlace.Variation("j1") to it }, files.sent)
        assertEquals(listOf("NEW-1" to listOf("up/wall.jpg", "up/roof.jpg")), files.linked)
        assertFalse("this phone's copies are deleted", listOf(wall, roof).any { it.file.exists() || redraw.of(it).exists() })
        assertTrue(files.back.isEmpty())
    }

    /** A photo with the place it was taken goes up without it, a HEIC's too, as a JPEG; one the phone can't read is refused. */
    @Test fun aPhotoGoesUpWithoutThePlaceItWasTaken() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        listOf("wall.heic", "roof.png").forEach { c.pickEvidence(photoWithPlace(it)) }
        redraw.unreadable = { true }
        val broken = photoWithPlace("door.heic")
        c.pickEvidence(broken)
        assertEquals(VariationEditorError.Words("This photo could not be read."), c.ui.error)
        assertEquals(listOf("wall.jpg" to true, "roof.jpg" to true), c.names)
        assertFalse(broken.file.exists())
        saving.answer = VariationSave.Saved("NEW-1")
        c.save()
        assertEquals(listOf("wall.jpg", "roof.jpg"), files.sent.map { it.second })
        assertEquals("both photos were read", 2, files.bytes.size)
        assertTrue(files.bytes.none { PLACE in it })
    }

    @Test fun aVariationThatIsNotSavedSendsNoFiles() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        val wall = photo("wall.jpg")
        c.pickEvidence(wall)
        saving.answer = VariationSave.Failed("No permission.")
        c.save()
        assertEquals(VariationEditorError.Words("No permission."), c.ui.error)
        assertTrue(files.sent.isEmpty())
        assertTrue("kept to try again with", redraw.of(wall).exists())
        c.cancel()
        assertFalse(wall.file.exists() || redraw.of(wall).exists())
    }

    /** While its photos go up nothing changes on the form: it closes once they are up, and what was typed then was never sent. */
    @Test fun nothingIsTypedThatWillNotBeSentWhileTheFilesGoUp() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        c.setDescription("Level 4")
        c.openLabour(); c.chooseTrade("Electrician"); c.commitLabour()
        c.setMaterial(MaterialComposer("Cable", "1", "m")); c.commitMaterial()
        c.setCustom(VariationCostInput(name = "Skip", cost = "150")); c.commitCustom()
        c.setSubcontractor(VariationCostInput(name = "Acme", cost = "150")); c.commitSubcontractor()
        c.pickEvidence(photo("wall.jpg"))
        saving.answer = VariationSave.Saved("NEW-1")
        saving.opens = VariationOpened.Ready(json("""{"id":"NEW-1","voNumber":"VO-002","heading":"Extra lighting"}"""))
        val hold = CompletableDeferred<Unit>()
        files.hold = hold
        c.save()
        assertTrue(c.ui.busy)
        val before = c.ui
        listOf<Pair<String, () -> Unit>>(
            "heading" to { c.setHeading("late") }, "description" to { c.setDescription("late") }, "number" to { c.setNumber("EX-9") }, "next number" to c::useNextNumber,
            "labour" to c::openLabour, "labour cancelled" to c::cancelLabour, "trade" to { c.chooseTrade("Plumber") }, "own trade" to { c.addTrade("Dry liner") },
            "operatives" to { c.setOperatives("7") }, "one more" to { c.bumpOperatives(1) }, "hours" to { c.setHours("7") }, "half an hour more" to { c.bumpHours(0.5) },
            "labour added" to c::commitLabour, "labour edited" to { c.editLabour(c.ui.labour[0].text("id")!!) }, "labour removed" to { c.removeLabour(c.ui.labour[0].text("id")!!) },
            "material" to { c.setMaterial(MaterialComposer("Late", "1", "m")) }, "suggestion" to { c.pickMaterial(VariationMaterialHit("Late", "m")) }, "material added" to c::commitMaterial,
            "material edited" to { c.editMaterial(c.ui.materials[0].text("id")!!) }, "material removed" to { c.removeMaterial(c.ui.materials[0].text("id")!!) }, "material cancelled" to c::cancelMaterial,
            "custom" to { c.setCustom(VariationCostInput(name = "Late", cost = "1")) }, "custom edited" to { c.editCustom(c.ui.customLines[0].text("id")!!) }, "custom removed" to { c.removeCustom(c.ui.customLines[0].text("id")!!) },
            "firm" to { c.setSubcontractor(VariationCostInput(name = "Late", cost = "1")) }, "firm edited" to { c.editSubcontractor(c.ui.subcontractorLines[0].text("id")!!) }, "firm removed" to { c.removeSubcontractor(c.ui.subcontractorLines[0].text("id")!!) },
        ).forEach { (what, late) ->
            late()
            assertEquals("$what: not on the form, as it would not be sent", before, c.ui)
        }
        files.goesUp = { AttachmentOutcome.Failed() }
        hold.complete(Unit)
        assertEquals("the form stays, with what was typed", listOf("Extra lighting", "Level 4"), listOf(c.ui.heading, c.ui.description))
        assertEquals(VariationEditorError.SavedWithoutFiles(1, null), c.ui.error)
        c.setHeading("Extra lighting, level 4")
        c.removeCustom(c.ui.customLines[0].text("id")!!)
        files.goesUp = { AttachmentOutcome.Stored(StoredUpload("up/$it", "u")) }
        c.save()
        assertNull(c.editor.value)
        assertEquals("and it can be changed again", "Extra lighting, level 4" to 0, saving.edited.single().second.let { it.heading to it.customLines.size })
    }

    /** "Undo" of a line taken off just before Save: it would put the line back on a form that has gone without it. */
    @Test fun undoWaitsWhileTheFormIsBeingSaved() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        c.setMaterial(MaterialComposer("Cable", "1", "m")); c.commitMaterial()
        c.removeMaterial(c.ui.materials.single().text("id")!!)
        saving.answer = VariationSave.Failed("No permission.")
        val hold = CompletableDeferred<Unit>()
        saving.hold = hold
        c.save()
        c.undo()
        assertTrue(c.ui.materials.isEmpty())
        hold.complete(Unit)
        c.undo()
        assertEquals("after a failed save it is there again", 1, c.ui.materials.size)
    }

    /** "Add" and at once Save: the line the rulebook was still making goes with the variation; one it refuses keeps the form open. */
    @Test fun aLineAddedJustBeforeSaveGoesWithIt() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        fun addThenSave(add: () -> Unit = c::commitMaterial) {
            val hold = CompletableDeferred<Unit>()
            rules.hold = hold
            add()
            c.save()
            assertTrue(saving.added.isEmpty())
            rules.hold = null
            hold.complete(Unit)
        }
        c.setMaterial(MaterialComposer("Cable", "0", "m"))
        addThenSave()
        assertEquals(VariationEditorError.Words("Too small."), c.ui.error)
        assertFalse(c.ui.busy)
        assertEquals("what was typed stays", "Cable" to "0", c.ui.materialComposer.let { it.name to it.quantity })
        assertTrue(saving.added.isEmpty())
        c.setMaterial(MaterialComposer("Cable", "1", "m"))
        c.openLabour(); c.chooseTrade("Electrician"); c.commitLabour()
        c.chooseTrade("Electrician")
        addThenSave(c::commitLabour)
        assertTrue("Add separate or Merge is asked first", c.ui.sameTradeLine != null && !c.ui.busy && saving.added.isEmpty())
        c.chooseTrade("")
        addThenSave()
        assertNull(c.editor.value)
        assertEquals(listOf("Cable"), saving.added.single().form.materials.map { it.text("name") })
    }

    // MARK: - A line typed but not added (rulebook 1.201.0, row 1786)

    private fun open(words: String) = VariationEditorError.OpenLine(words)

    /** Failed before: the variation was saved without those lines, and nothing said so. */
    @Test fun aLineTypedButNotAddedStopsSaveUntilItIsAddedOrCleared() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        c.openLabour(); c.chooseTrade("Electrician"); c.setOperatives("2")
        c.setMaterial(MaterialComposer("Cable", "0", "m"))
        c.setCustom(VariationCostInput(name = "Skip"))
        c.setSubcontractor(VariationCostInput(name = "Acme", quoteNumber = "Q-9"))
        assertNull("only once Save is pressed", c.ui.error)
        c.save()
        assertEquals("in the page's order", open("labour Electrician 16.0, material Cable+, custom Skip, subcontractor Acme+"), c.ui.error)
        assertTrue("nothing saved, and Save can be pressed again", saving.added.isEmpty() && c.ui.canSave)
        assertEquals("what was typed stays", listOf("Electrician", "Cable", "Skip", "Acme"), c.ui.run { listOf(labourComposer.trade, materialComposer.name, customComposer.name, subcontractorComposer.name) })
        c.commitLabour()
        assertEquals("added: the next one is named", open("material Cable+, custom Skip, subcontractor Acme+"), c.ui.error)
        c.commitMaterial()
        assertEquals("why it was not added", VariationEditorError.Words("Too small."), c.ui.error)
        c.setMaterial(c.ui.materialComposer.copy(quantity = "5"))
        c.commitMaterial()
        assertEquals(open("custom Skip, subcontractor Acme+"), c.ui.error)
        c.setCustom(VariationCostInput())
        c.setSubcontractor(VariationCostInput())
        assertNull("cleared", c.ui.error)
        c.setMaterial(MaterialComposer("Clips", "", "no"))
        assertNull("not named before Save is pressed again", c.ui.error)
        c.save()
        assertEquals(open("material Clips"), c.ui.error)
        assertTrue(saving.added.isEmpty())
        c.setMaterial(MaterialComposer(unit = "no"))
        c.save()
        assertNull(c.editor.value)
        assertEquals(listOf("Electrician") to listOf("Cable"), saving.added.single().form.let { form -> form.labour.map { it.text("trade") } to form.materials.map { it.text("name") } })
    }

    /** A cost, a quantity or a description without a name; the quantity a new box opens with is not one, nor is a card that is not shown. */
    @Test fun whatWasTypedWithoutANameCountsToo() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        for (box in listOf(VariationCostInput(cost = "5"), VariationCostInput(quantity = "2"), VariationCostInput(description = "Eight yard"))) {
            c.setCustom(box)
            c.save()
            assertEquals("$box", open("custom +"), c.ui.error)
        }
        c.cancelCustom()
        c.setSubcontractor(VariationCostInput(quoteNumber = "Q-9"))
        c.setMaterial(MaterialComposer(quantity = "3", unit = "no"))
        c.save()
        assertEquals(open("material +, subcontractor +"), c.ui.error)
        c.cancelMaterial()
        c.setPage(page.copy(canSeeCosts = false))
        assertNull("that card is not shown any more", c.ui.error)
        c.setPage(page)
        c.cancelSubcontractor()
        c.openLabour()
        c.save()
        assertNull("an empty labour box holds no line", c.editor.value)
        assertEquals(1, saving.added.size)
    }

    @Test fun aLineOpenedToChangeIsNamedOnlyOnceItIsChanged() = test {
        val row = json(
            """{"id":"v1","voNumber":"VO-001","heading":"Wall","labour":[{"id":"L1","trade":"Plumber","hours":3}],"materials":[{"id":"M1","name":"Cable","quantity":"3m"}],
            "customLines":[{"id":"C1","name":"Skip","quantity":2,"cost":150}],"subcontractorLines":[{"id":"S1","name":"Acme","quantity":1,"cost":99.5}]}""",
        )
        saving.opens = VariationOpened.Ready(row)
        val c = controller()
        fun opened() {
            c.openEdit("v1")
            c.editLabour("L1"); c.editMaterial("M1"); c.editCustom("C1"); c.editSubcontractor("S1")
        }
        opened()
        c.save()
        assertNull("opened and left as they were", c.editor.value)
        assertEquals(1, saving.edited.size)
        opened()
        c.setHours("4")
        c.setMaterial(c.ui.materialComposer.copy(unit = "kg"))
        c.setCustom(c.ui.customComposer.copy(cost = "160"))
        c.setSubcontractor(c.ui.subcontractorComposer.copy(name = "Bolt"))
        c.save()
        assertEquals(open("labour Plumber 4.0*, material Cable+*, custom Skip+*, subcontractor Bolt+*"), c.ui.error)
        // The line that is open is removed: its box is emptied.
        c.removeLabour("L1"); c.removeMaterial("M1"); c.removeCustom("C1")
        assertEquals(open("subcontractor Bolt+*"), c.ui.error)
        c.removeSubcontractor("S1")
        assertNull(c.ui.error)
        assertEquals("nothing saved meanwhile", 1, saving.edited.size)
        c.save()
        assertEquals(emptyList<JsonObject>(), saving.edited.last().second.run { labour + materials + customLines + subcontractorLines })
    }

    @Test fun noAnswerForALineNotAddedSavesNothing() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        rules.silent = setOf("variationOpenLineMessage")
        c.save()
        assertEquals(VariationEditorError.Rules, c.ui.error)
        rules.silent = setOf("variationLabourLineFields")
        c.chooseTrade("Electrician")
        c.save()
        assertEquals("its hours are not known", VariationEditorError.Rules, c.ui.error)
        assertTrue(saving.added.isEmpty() && c.ui.canSave)
        rules.silent = emptySet()
        c.cancelLabour()
        c.save()
        assertEquals(1, saving.added.size)
    }

    /** Closed while the rulebook answered: what was not saved is said over the page. */
    @Test fun aSaveStoppedAfterTheFormClosedIsStillSaid() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        c.setMaterial(MaterialComposer("Cable", "1", "m"))
        val wall = photo("wall.jpg")
        c.pickEvidence(wall)
        val hold = CompletableDeferred<Unit>()
        rules.hold = hold
        c.save()
        c.cancel()
        rules.hold = null
        hold.complete(Unit)
        assertEquals(VariationAlert(VariationAlert.About.SAVE, open("material Cable+")), c.alert.value)
        assertTrue(saving.added.isEmpty())
        assertFalse("its photo does not stay on the phone", wall.file.exists() || redraw.of(wall).exists())
    }

    /** A photo does not add the line: it is still named (web `saveStopped`). */
    @Test fun aPhotoPickedAfterTheStopKeepsTheLineNamed() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        c.setMaterial(MaterialComposer("Cable", "1", "m"))
        c.save()
        c.pickEvidence(photo("wall.jpg"))
        assertEquals(open("material Cable+") to 1, c.ui.error to c.ui.evidence.size)
    }

    /** Rulebook 1.201.0: somebody removed the variation while it was being edited here (`VariationEditorTest` has the save itself). */
    @Test fun anEditOfAVariationRemovedMeanwhileStaysOpenWithWhatWasTyped() = test {
        saving.opens = VariationOpened.Ready(json("""{"id":"v1","voNumber":"VO-001","heading":"Wall","description":"d","materials":[{"id":"M1","name":"Cable","quantity":"3m"}]}"""))
        val c = controller()
        c.openEdit("v1")
        c.setHeading("Wall and roof")
        c.openLabour(); c.chooseTrade("Electrician"); c.commitLabour()
        saving.answer = VariationSave.Refused("It is gone.")
        c.save()
        assertEquals(1, saving.edited.size)
        assertEquals(VariationEditorError.Words("It is gone."), c.ui.error)
        assertEquals(listOf("v1", "Wall and roof", 1, 1, false), c.ui.run { listOf(editingId, heading, labour.size, materials.size, busy) })
        assertTrue("never as a new one", saving.added.isEmpty())
    }

    /** The number is the one the form had at Save, also when the rulebook has none to give once the line added just before is there. */
    @Test fun theNumberOfThePressIsSavedWithALineAddedJustBefore() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        c.setMaterial(MaterialComposer("Cable", "1", "m"))
        assertEquals("VO-002", c.ui.number)
        val hold = CompletableDeferred<Unit>()
        rules.hold = hold
        c.commitMaterial()
        c.save()
        rules.silent = setOf("nextVariationNumber")
        rules.hold = null
        hold.complete(Unit)
        assertEquals("VO-002" to listOf("Cable"), saving.added.single().form.let { form -> form.voNumber to form.materials.map { it.text("name") } })
    }

    /** iOS: "The variation was saved. One file did not upload.", and the form stays open on the saved variation. */
    @Test fun aFileThatDoesNotGoUpKeepsTheFormOpenOnTheSavedVariation() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        listOf("wall.jpg", "roof.jpg").forEach { c.pickEvidence(photo(it)) }
        saving.answer = VariationSave.Saved("NEW-1")
        saving.opens = VariationOpened.Ready(json("""{"id":"NEW-1","voNumber":"VO-002","heading":"Extra lighting"}"""))
        files.goesUp = { if (it == "roof.jpg") AttachmentOutcome.Failed() else AttachmentOutcome.Stored(StoredUpload("up/$it", "u")) }
        c.save()
        assertEquals(VariationEditorError.SavedWithoutFiles(1, null), c.ui.error)
        assertEquals("NEW-1" to VariationNumberNote.FIXED, c.ui.editingId to c.ui.numberNote)
        assertEquals(listOf("wall.jpg" to false, "roof.jpg" to true), c.names)
        assertTrue(c.ui.canSave)
        // Save again: an edit of the same variation, and only the file that is missing.
        files.goesUp = { AttachmentOutcome.Stored(StoredUpload("up/$it", "u")) }
        saving.answer = VariationSave.Unchanged
        c.save()
        assertNull(c.editor.value)
        assertEquals(1 to 1, saving.added.size to saving.edited.size)
        assertEquals("NEW-1" to listOf("up/roof.jpg"), files.linked.last())
    }

    /** While its file did not go up somebody else gave the variation a line and a heading: Save again takes neither off, and keeps what this form saved as its own. */
    @Test fun whatSomebodyElseSavedWhileTheFileWaitedIsNotTakenOff() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        c.pickEvidence(photo("roof.jpg"))
        saving.answer = VariationSave.Saved("NEW-1")
        saving.opens = VariationOpened.Ready(json("""{"id":"NEW-1","voNumber":"VO-002","heading":"Theirs","labour":[{"id":"L9","trade":"Painter"}]}"""))
        files.goesUp = { AttachmentOutcome.Failed() }
        c.save()
        files.goesUp = { AttachmentOutcome.Stored(StoredUpload("up/$it", "u")) }
        c.save()
        val (base, form) = saving.edited.single()
        assertEquals("as this form saved it", "Extra lighting" to JsonArray(emptyList()), base.text("heading") to base["labour"])
        assertEquals("the same: nothing to save", form.heading to form.labour, base.text("heading") to emptyList<JsonObject>())
        assertEquals("VO-002", base.text("voNumber"))
    }

    @Test fun whyAFileIsNotOnTheSavedVariation() = test {
        val c = controller()
        saving.answer = VariationSave.Saved("NEW-1")
        fun saveOne(): VariationEditorError? {
            c.openNew()
            c.setHeading("Extra lighting")
            c.pickEvidence(photo("wall.jpg"))
            c.save()
            return c.ui.error
        }
        files.goesUp = { AttachmentOutcome.Refused("Photos and PDFs only.") }
        assertEquals(VariationEditorError.SavedWithoutFiles(1, VariationEditorError.Words("Photos and PDFs only.")), saveOne())
        files.goesUp = { AttachmentOutcome.Stored(StoredUpload("up/$it", "u")) }
        // Over the limit: deleted again and off the form.
        files.link = { VariationEvidenceLink(notLinked = it.toSet(), overLimit = 1) }
        assertEquals(VariationEditorError.SavedWithoutFiles(1, VariationEditorError.EvidenceOverLimit(3, 1)), saveOne())
        assertEquals(listOf("up/wall.jpg"), files.back)
        assertTrue(c.ui.evidence.isEmpty())
        // Not known: nothing is deleted, and Save again only puts it on.
        files.link = { VariationEvidenceLink(problem = VariationSave.Failed("Offline.")) }
        assertEquals(VariationEditorError.SavedWithoutFiles(1, VariationEditorError.Words("Offline.")), saveOne())
        assertEquals(1, files.back.size)
        val sent = files.sent.size
        files.link = { VariationEvidenceLink(linked = it.toSet()) }
        c.save()
        assertNull(c.editor.value)
        assertEquals(sent, files.sent.size)
    }

    /** "Stop waiting" (known issue #1131): Save is there again without the photo, which is not added when it comes after all. */
    @Test fun aPhotoOnItsWayCanBeLetGo() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        val slow = CompletableDeferred<Unit>()
        var wanted: Boolean? = null
        c.bringEvidence { stillWanted -> slow.await(); wanted = stillWanted() }
        assertFalse(c.ui.canSave)
        c.stopWaiting()
        assertFalse(c.ui.checkingFiles)
        slow.complete(Unit)
        assertEquals(false, wanted)
        assertTrue(c.ui.evidence.isEmpty())
        c.pickEvidence(photo("roof.jpg"))
        assertEquals(listOf("roof.jpg" to true), c.names)
    }

    @Test fun noMoreThanTheRulebooksLimit() = test {
        val c = controller()
        c.openNew()
        assertEquals(3, c.ui.evidenceLimit)
        c.pickEvidence(photo("1.jpg"))
        assertEquals("two more fit", 2, c.evidenceRoom(5))
        assertEquals(VariationToast.EvidenceRoom(2), c.ui.toast)
        c.pickEvidence(photo("2.jpg"))
        c.pickEvidence(photo("3.jpg"))
        val extra = photo("4.jpg")
        c.pickEvidence(extra)
        assertEquals(3, c.ui.evidence.size)
        assertEquals(VariationToast.EvidenceFull(3), c.ui.toast)
        assertFalse(extra.file.exists() || redraw.of(extra).exists())
        assertEquals(0, c.evidenceRoom(1))
    }

    @Test fun aRefusedFileSaysTheRulebooksWords() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        files.refuse = "Files must be 10 MB or smaller."
        c.pickEvidence(photo("big.jpg"))
        assertEquals(VariationEditorError.Words("Files must be 10 MB or smaller."), c.ui.error)
        assertTrue(c.ui.evidence.isEmpty())
        assertTrue(c.ui.canSave)
        val copied = CompletableDeferred<Unit>()
        c.bringEvidence { copied.await() }
        assertFalse("Save waits for a file being copied", c.ui.canSave)
        copied.complete(Unit)
        assertTrue(c.ui.canSave)
    }

    /** Files on their way when the form closes are not the next form's: it neither waits for them nor gets them. */
    @Test fun aFileOnItsWayIsForgottenWithItsForm() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        val copied = CompletableDeferred<Unit>()
        var wanted: Boolean? = null
        c.bringEvidence { stillWanted -> copied.await(); wanted = stillWanted() }
        c.cancel()
        c.openNew()
        c.setHeading("Extra sockets")
        assertTrue(c.ui.canSave)
        copied.complete(Unit)
        assertEquals(false, wanted)
        assertTrue(c.ui.canSave)
        c.bringEvidence { stillWanted -> wanted = stillWanted(); c.pickEvidence(photo("wall.jpg")) }
        assertEquals(true, wanted)
        assertEquals(1, c.ui.evidence.size)
        assertTrue(c.ui.canSave)
    }

    @Test fun aStoredFileIsTakenOffAtOnceAndPutBackWhenThatFails() = test {
        saving.opens = VariationOpened.Ready(json("""{"id":"v1","heading":"Wall","evidence":[{"id":"e1","fileName":"a.jpg","storagePath":"s/a","uploadedAtMs":5},{"id":"e2","fileName":"b.jpg","storagePath":"s/b"}]}"""))
        val c = controller()
        c.openEdit("v1")
        files.removal = VariationSave.Failed("No permission.")
        c.removeEvidence("e1")
        assertEquals(listOf("e1", "e2"), c.ui.evidence.map { it.id })
        assertEquals(VariationEditorError.FileNotRemoved(VariationEditorError.Words("No permission.")), c.ui.error)
        assertTrue("its file is not touched", files.deleted.isEmpty())
        files.removal = VariationSave.Saved("v1")
        c.removeEvidence("e1")
        assertEquals(listOf("e2"), c.ui.evidence.map { it.id })
        assertEquals(listOf("v1" to "e1", "v1" to "e1"), files.removed)
        assertEquals(listOf<Pair<String, Long?>>("s/a" to 5L), files.deleted)
        assertNull(c.ui.evidenceNotice)
        files.mayDelete = false
        c.removeEvidence("e2")
        assertEquals("The file is kept.", c.ui.evidenceNotice)
        // A file picked here only leaves the form.
        val wall = photo("wall.jpg")
        c.pickEvidence(wall)
        c.removeEvidence(c.ui.evidence.single().id)
        assertEquals(3, files.removed.size)
        assertFalse(wall.file.exists() || redraw.of(wall).exists())
    }

    /** As the save itself: closing the form does not stop files on their way, and what went wrong is said over the page, with which variation and job. */
    @Test fun closingTheFormWhileFilesGoUpLetsThemFinish() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        val wall = photo("wall.jpg")
        c.pickEvidence(wall)
        saving.answer = VariationSave.Saved("NEW-1")
        files.hold = CompletableDeferred()
        files.link = { VariationEvidenceLink(notLinked = it.toSet(), problem = VariationSave.Failed("No permission.")) }
        c.save()
        assertTrue(c.ui.busy)
        c.cancel()
        assertTrue("still being sent", redraw.of(wall).exists())
        files.hold!!.complete(Unit)
        assertEquals(1, files.linked.size)
        assertEquals(listOf("up/wall.jpg"), files.back)
        assertFalse(wall.file.exists() || redraw.of(wall).exists())
        assertEquals(VariationAlert(VariationAlert.About.SAVE, VariationEditorError.SavedWithoutFiles(1, VariationEditorError.Words("No permission.")), VariationNamed("VO-002", "The rulebook's name")), c.alert.value)
    }

    /**
     * The photo is refused, and the form closed (or the page gone with a changed access) while the saved variation is read again
     * for it: it is said over the page, with the variation and its job. Before, nothing was said and the photo was gone.
     */
    @Test fun closingTheFormWhileTheVariationIsReadAgainStillSaysWhichFilesFailed() = test {
        files.goesUp = { AttachmentOutcome.Refused("No permission.") }
        for (pageGoes in listOf(false, true)) {
            val pageScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + Job())
            val c = controller(scope = pageScope)
            c.openNew()
            c.setHeading("Extra lighting")
            c.pickEvidence(photo("wall.jpg"))
            val hold = CompletableDeferred<Unit>()
            saving.openHold = hold
            c.save()
            assertTrue("being read again", c.ui.busy)
            if (pageGoes) pageScope.cancel() else c.cancel()
            assertNull(c.alert.value)
            hold.complete(Unit)
            assertEquals(
                "the page goes: $pageGoes",
                VariationAlert(VariationAlert.About.SAVE, VariationEditorError.SavedWithoutFiles(1, VariationEditorError.Words("No permission.")), VariationNamed("VO-002", "The rulebook's name")),
                c.alert.value,
            )
            pageScope.cancel()
        }
    }

    // MARK: - When Android closes the app (known issue #810)

    /** The form of a new app opened as [before] left it, or null. */
    private fun TestScope.again(before: VariationEditorController, page: VariationsPage = this@VariationEditorControllerTest.page): VariationEditorController {
        val kept = before.filled()
        return controller(page).apply { kept?.let { reopen(it, "This file could not be read.") } }
    }

    @Test fun aNewVariationComesBackAsItWasLeft() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        c.setDescription("Second floor")
        c.setNumber("EX-9")
        c.addTrade("Scaffolder")
        c.setOperatives("2")
        c.setHours("4")
        c.commitLabour()
        c.chooseTrade("Plumber")
        c.setMaterial(MaterialComposer("Cable", "5", "m"))
        c.commitMaterial()
        c.setMaterial(MaterialComposer("Clips", "", "box"))
        c.setCustom(VariationCostInput(name = "Skip", cost = "80"))
        c.setSubcontractor(VariationCostInput(name = "Sparks Ltd", cost = "120"))
        c.commitSubcontractor()
        val wall = photo("wall.jpg")
        val roof = photo("roof.jpg")
        c.pickEvidence(wall)
        c.pickEvidence(roof)

        val back = again(c)
        // Where the cursor was asked to go is a moment, not something typed.
        assertEquals("every box, line and file", c.ui.copy(suggestions = emptyList(), toast = null, focus = null), back.ui.copy(suggestions = emptyList(), toast = null))
        assertEquals(listOf("Scaffolder", "Electrician", "Plumber", "Roofer"), back.ui.trades)
        assertTrue("saved with the variation, not before", saving.savedNow.isEmpty())
        // One of the photos is gone from the phone: only that one is left out, and the form says so.
        redraw.of(roof).delete()
        val without = again(c)
        assertEquals(listOf("wall.jpg" to true), without.names)
        assertEquals(VariationEditorError.Words("This file could not be read."), without.ui.error)
        back.save()
        assertEquals("the lines not added yet", open("labour Plumber 8.0, material Clips, custom Skip+"), back.ui.error)
        back.cancelLabour(); back.cancelMaterial(); back.cancelCustom()
        back.save()
        assertEquals("the id it had, so a save whose reply was lost is not made twice", "NEW-1", saving.added.single().id)
        assertEquals("the trade typed before Android closed the app", listOf("Scaffolder"), saving.savedNow)
        assertEquals("EX-9", saving.added.single().form.voNumber)
        assertEquals(listOf("wall.jpg", "roof.jpg"), files.sent.map { it.second })
    }

    /** The next number is asked for again: another variation may have taken the one it showed. */
    @Test fun aNewVariationComesBackWithTheNextNumberOfNow() = test {
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        assertEquals("VO-002", c.ui.number)
        val back = again(c, page.copy(exportRows = listOf(stored, stored)))
        assertEquals("VO-003" to VariationNumberNote.NEXT, back.ui.number to back.ui.numberNote)
    }

    /** An edit is saved over what it was opened on, so what somebody else changed since is seen as a change. */
    @Test fun anEditKeepsWhatItWasOpenedOn() = test {
        val row = json("""{"id":"v1","voNumber":"VO-001","heading":"Wall","description":"d","parentName":"J-1","evidence":[{"id":"e1","fileName":"photo.jpg"}]}""")
        saving.opens = VariationOpened.Ready(row)
        val c = controller()
        c.openEdit("v1")
        c.setHeading("Wall and roof")
        saving.opens = VariationOpened.Ready(JsonObject(row + ("heading" to JsonPrimitive("Somebody else's"))))
        val back = again(c)
        assertEquals(listOf("v1", "VO-001", "Wall and roof"), back.ui.run { listOf(editingId, number, heading) })
        assertEquals(VariationNumberNote.FIXED to listOf(VariationEvidenceRow("e1", "photo.jpg")), back.ui.numberNote to back.ui.evidence)
        back.save()
        assertEquals(row to "Wall and roof", saving.edited.single().let { (opened, form) -> opened to form.heading })
    }

    @Test fun nothingComesBackOfAClosedFormOneBeingSavedOrAPageNotTheirs() = test {
        val c = controller()
        assertNull("no form", c.filled())
        c.openNew()
        c.setHeading("Extra lighting")
        assertNull("may not see variations any more", again(c, page.copy(allowed = false)).editor.value)
        val open = controller()
        open.openNew()
        open.reopen(c.filled()!!)
        assertEquals("an open form stays", "", open.ui.heading)
        val closed = controller()
        closed.reopen("not a form")
        assertNull(closed.editor.value)
        saving.hold = CompletableDeferred()
        c.save()
        assertNull("it could be saved twice", c.filled())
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
        assertEquals("the page's job, for one that is only in the settings copies", listOf<String?>("j1"), saving.jobs)
        assertFalse(c.statusBusy.value)
        assertEquals(VariationAlert(VariationAlert.About.STATUS, VariationEditorError.Words("No permission.")), c.alert.value)
    }

    /** Known issue #1582: the job's log had no room left. The save went through, and the page says the copy did not update. */
    @Test fun aSaveWithoutItsLogSaysSo() = test {
        val note = "The copy did not update."
        val said = VariationAlert(VariationAlert.About.SAVED, VariationEditorError.Words(note))
        val c = controller()
        c.openNew()
        c.setHeading("Extra lighting")
        saving.answer = VariationSave.Saved("NEW-1", note)
        c.save()
        assertNull("saved, so the form closes", c.editor.value)
        assertEquals(said, c.alert.value)
        c.dismissAlert()
        c.setStatus("v1", "submitted")
        assertEquals(said, c.alert.value)
        c.dismissAlert()
        // The variation's own save had room; its file's did not.
        saving.answer = VariationSave.Saved("NEW-1")
        files.link = { VariationEvidenceLink(linked = it.toSet(), copyNote = note) }
        c.openNew()
        c.setHeading("Extra lighting")
        c.pickEvidence(photo("wall.jpg"))
        c.save()
        assertNull(c.editor.value)
        assertEquals(said, c.alert.value)
        c.dismissAlert()
        saving.opens = VariationOpened.Ready(json("""{"id":"v1","heading":"Wall","evidence":[{"id":"e1","fileName":"a.jpg","storagePath":"s/a"}]}"""))
        c.openEdit("v1")
        files.removal = VariationSave.Saved("v1", note)
        c.removeEvidence("e1")
        assertTrue(c.ui.evidence.isEmpty())
        assertEquals(said, c.alert.value)
    }

    /** Its photo did not arrive either: both are said, one after the other when both are over the page. */
    @Test fun aSaveWithoutItsLogNorItsFilesSaysBoth() = test {
        val said = VariationAlert(VariationAlert.About.SAVED, VariationEditorError.Words("The copy did not update."))
        val notSent = VariationEditorError.SavedWithoutFiles(1, VariationEditorError.Words("No permission."))
        saving.answer = VariationSave.Saved("NEW-1", "The copy did not update.")
        files.goesUp = { AttachmentOutcome.Refused("No permission.") }
        val c = controller()
        fun fill() { c.openNew(); c.setHeading("Extra lighting"); c.pickEvidence(photo("wall.jpg")) }
        fill()
        c.save()
        assertEquals("on the form, which stays", notSent, c.ui.error)
        assertEquals(said, c.alert.value)
        c.dismissAlert()
        assertNull(c.alert.value)
        c.cancel()

        // The form was closed while it saved.
        fill()
        saving.hold = CompletableDeferred()
        c.save()
        c.cancel()
        saving.hold!!.complete(Unit)
        assertEquals(VariationAlert(VariationAlert.About.SAVE, notSent, VariationNamed("VO-002", "The rulebook's name")), c.alert.value)
        c.dismissAlert()
        assertEquals(said, c.alert.value)
        c.dismissAlert()
        assertNull(c.alert.value)
    }

    @Test fun numbersAsTyped() {
        assertEquals(listOf("8", "2.5", "0.125", "10", "0"), listOf(8.0, 2.5, 0.125, 10.0, 0.0).map(::numberInput))
        // As Swift's "%.3f": a half goes to the even digit ("0.062" on the iPhone, not "0.063").
        assertEquals(listOf("12.25", "12.75", "0.062"), listOf(12.25, 12.75, 0.0625).map(::numberInput))
        assertEquals(listOf(2.5, null, null), listOf(" 2,5 ", "", "two").map(::typedNumber))
    }
}
