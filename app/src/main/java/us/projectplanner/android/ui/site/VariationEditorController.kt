package us.projectplanner.android.ui.site

import java.util.UUID
import kotlin.math.max
import kotlin.math.round
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.VariationEvidenceFile
import us.projectplanner.android.data.VariationFormInput
import us.projectplanner.android.data.VariationJob
import us.projectplanner.android.data.VariationOpened
import us.projectplanner.android.data.VariationSave
import us.projectplanner.android.data.VariationSaving
import us.projectplanner.android.data.VariationsPage
import us.projectplanner.android.data.variationActorName
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.VariationCostInput
import us.projectplanner.android.rulebook.VariationHourShortcut
import us.projectplanner.android.rulebook.VariationOpenLine
import us.projectplanner.android.rulebook.VariationTwinWarning
import us.projectplanner.android.rulebook.currencySymbol
import us.projectplanner.android.rulebook.formatMoneyEach
import us.projectplanner.android.rulebook.nextVariationNumber
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.variationCostLineError
import us.projectplanner.android.rulebook.variationCostLineFields
import us.projectplanner.android.rulebook.variationCostValue
import us.projectplanner.android.rulebook.variationEvidenceMaxFiles
import us.projectplanner.android.rulebook.variationHoursText
import us.projectplanner.android.rulebook.variationHoursTextEach
import us.projectplanner.android.rulebook.variationLabourLineFields
import us.projectplanner.android.rulebook.variationLabourMergedLine
import us.projectplanner.android.rulebook.variationLabourTextEach
import us.projectplanner.android.rulebook.variationLabourTwin
import us.projectplanner.android.rulebook.variationLabourTwinWarning
import us.projectplanner.android.rulebook.variationLineTotalEach
import us.projectplanner.android.rulebook.variationMaterialLineFields
import us.projectplanner.android.rulebook.variationMaterialQuantity
import us.projectplanner.android.rulebook.variationMaterialQuantityError
import us.projectplanner.android.rulebook.variationMaterialQuantityTyped
import us.projectplanner.android.rulebook.variationMaterialSuggestions
import us.projectplanner.android.rulebook.variationMaterialUnits
import us.projectplanner.android.rulebook.variationOpenLineMessage
import us.projectplanner.android.rulebook.variationTotalsEach
import us.projectplanner.android.rulebook.variationTradeOptions
import us.projectplanner.android.ui.components.swiftDecimals
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import us.projectplanner.android.ui.files.ComingFiles
import us.projectplanner.android.ui.files.FilledFile
import us.projectplanner.android.ui.files.PickResult
import us.projectplanner.android.ui.files.PickedFile
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled

/** Beside the number (iOS `voNumberNote`): "next in tracker", "next number", "your number" or "fixed". */
enum class VariationNumberNote { NEXT_IN_TRACKER, NEXT, OWN, FIXED }

/** iOS `LabourComposerState`. [operatives] and [hours] (each) are as typed, so either box can be cleared and typed again. */
@Serializable
data class LabourComposer(
    val open: Boolean = false,
    val trade: String = "",
    val operatives: String = "1",
    val hours: String = "",
    val editId: String? = null,
    /** The line with this trade already (`variationLabourTwin`): the box asks "Add separate" or "Merge" until one is chosen. */
    val duplicateOf: String? = null,
) {
    /** The people typed; null while the box is empty or holds no whole number of at least one. */
    val crew: Int? get() = operatives.trim().toIntOrNull()?.takeIf { it >= 1 }
    val hoursEach: Double get() = typedNumber(hours) ?: 0.0

    /** iOS `canCommit`: a trade, at least one person and some hours. */
    val canCommit: Boolean get() = trade.isNotBlank() && crew != null && hoursEach > 0
}

/** iOS `MaterialComposerState`. */
@Serializable
data class MaterialComposer(
    val name: String = "", val quantity: String = "", val unit: String = "", val editId: String? = null,
    /** The quantity of the line being edited when it is a text and no number ("1-"): a blank box is then refused, never 1. */
    val storedText: String? = null,
)

/** A catalogue name to pick, with the unit it starts with (`variationMaterialUnitFor`); null without a rulebook answer. */
data class VariationMaterialHit(val name: String, val unit: String)

/** One line as the editor's cards show it. */
data class VariationEditLine(val id: String, val title: String, val detail: String, val figure: String)

/** What the rulebook works out from the form; every figure null until (or unless) it answers: the screen shows "—". */
data class VariationFigures(
    /** `variationTotals.labourHours` of the lines. */
    val labourHours: Double? = null,
    /** `variationLabourText` ("2 × 4h = 8h") of each line with a crew, by line id. */
    val crewTexts: Map<String, String> = emptyMap(),
    /** `variationLabourLineFields.hours` of the labour item being typed. */
    val composerHours: Double? = null,
    /** These hours and those of every labour line, as the rulebook writes them (`variationHoursText`): "8", "7.25". */
    val hoursTexts: Map<Double, String> = emptyMap(),
    /** What the box over "Add separate" and "Merge" says of [VariationEditorUi.sameTradeLine] (`variationLabourTwinWarning`). */
    val twinWarning: VariationTwinWarning? = null,
    /** `variationTotals.customTotal` and `.subcontractorTotal`, in money. */
    val customTotal: String? = null,
    val subcontractorTotal: String? = null,
    /** "2 × £10.00 = £20.00" of each cost line (`variationLineTotal`, `formatMoney`), by line id. */
    val costTexts: Map<String, String> = emptyMap(),
    /** `variationLineTotal` of the custom and the subcontractor line being typed, in money. */
    val customComposerTotal: String? = null,
    val subcontractorComposerTotal: String? = null,
)

/** The red line above Save variation. */
sealed interface VariationEditorError {
    /** The rulebook's or the server's own words. */
    data class Words(val text: String) : VariationEditorError

    /** `variationOpenLineMessage`: Save was stopped, for a line typed but not added. It goes once that line is added or cleared. */
    data class OpenLine(val text: String) : VariationEditorError

    /** iOS `VariationCrewHours.unavailableMessage`. */
    data object Hours : VariationEditorError

    /** "Couldn't load the rules — try again". */
    data object Rules : VariationEditorError

    /** The person has no name and no email to store with it (P596, known issue #519). */
    data object NoName : VariationEditorError

    /** The variation could not be read to edit it. */
    data object NotRead : VariationEditorError

    /** The variation is saved but [count] of its new files are not on it, and [why] when there is an answer. */
    data class SavedWithoutFiles(val count: Int, val why: VariationEditorError?) : VariationEditorError

    /** Inside [SavedWithoutFiles]: [count] files were over the rulebook's [limit]. */
    data class EvidenceOverLimit(val limit: Int, val count: Int) : VariationEditorError

    /** iOS "Could not remove this file.", and why. */
    data class FileNotRemoved(val why: VariationEditorError) : VariationEditorError

    /** The variation is saved, but a trade typed on it is not on the company's list (iOS `VariationTrades.notAddedMessage`). */
    data object TradeNotAdded : VariationEditorError
}

/**
 * The alert over the page: [error] of a status, of a variation that did not open to edit, or of a save whose form was closed.
 * [About.SAVED]: it did go through, and [error] is what to know of it ([VariationSave.Saved.copyNote]); [About.TRADE]: so did it,
 * and only the trade typed on it did not. [of]: the variation whose files did not all arrive, which its closed form no longer names.
 */
data class VariationAlert(val about: About, val error: VariationEditorError, val of: VariationNamed? = null) {
    enum class About { STATUS, EDIT, SAVE, SAVED, TRADE }
}

/** Which variation: its number and its job's name, as its form had them. */
data class VariationNamed(val number: String, val jobName: String)

/** iOS `VariationUndoNotice`: five seconds at the foot of the form. */
sealed interface VariationToast {
    data class Removed(val name: String) : VariationToast
    data class Updated(val name: String) : VariationToast

    /** "Merge": the line that was there, with both lines' [hours] (`variationHoursText`). */
    data class Merged(val trade: String, val hours: String?) : VariationToast

    /** No room for another file. */
    data class EvidenceFull(val limit: Int) : VariationToast

    /** More files were picked than still fit. */
    data class EvidenceRoom(val room: Int) : VariationToast
}

/** The fields the form moves the keyboard to by itself (iOS `focusedField`). */
enum class VariationEditorField { HOURS, MATERIAL_NAME, MATERIAL_QUANTITY }

/** The form (iOS `VariationEditorSheet`): New variation, or Edit variation for [editingId]. */
data class VariationEditorUi(
    val editingId: String?,
    /** The job's name: as a new variation stores it ([VariationsPage.jobStoredName]), or as the one being edited has it. */
    val jobName: String,
    /** The number shown and saved: typed, else the next one; null while the rulebook has not answered, or with [trackerUnread]. */
    val number: String?,
    val numberNote: VariationNumberNote,
    /** A new one, and the job's tracker was not read ([VariationsPage.trackerUnread]): its next number is not known, and Save is off. */
    val trackerUnread: NotRead? = null,
    val heading: String = "",
    val description: String = "",
    /** Lines as the rulebook's builders made them, or as `variationSaveRow` read them while nobody touched them. */
    val labour: List<JsonObject> = emptyList(),
    val materials: List<JsonObject> = emptyList(),
    val customLines: List<JsonObject> = emptyList(),
    val subcontractorLines: List<JsonObject> = emptyList(),
    /** The files on it, then the ones picked here. */
    val evidence: List<VariationEvidenceRow> = emptyList(),
    /** `VARIATION_EVIDENCE_MAX_FILES`. */
    val evidenceLimit: Int? = null,
    /** `FILE_KEPT_ON_REMOVE_COPY`, after a file was taken off but not deleted. */
    val evidenceNotice: String? = null,
    /** A picked file is being copied or checked: Save waits for it. */
    val checkingFiles: Boolean = false,
    val labourComposer: LabourComposer = LabourComposer(),
    val materialComposer: MaterialComposer = MaterialComposer(),
    val customComposer: VariationCostInput = VariationCostInput(),
    val subcontractorComposer: VariationCostInput = VariationCostInput(),
    /** `VARIATION_MATERIAL_UNITS`. */
    val units: List<String> = emptyList(),
    /** The [typedTrades] trades typed on this form, then the list to pick from (`variationTradeOptions`). */
    val trades: List<String> = emptyList(),
    val typedTrades: Int = 0,
    /** No rulebook answer for the trades: "Couldn't load the rules — try again" stands in their place. */
    val tradesUnavailable: Boolean = false,
    /** Catalogue names for the material being typed, best first. */
    val suggestions: List<VariationMaterialHit> = emptyList(),
    /** No rulebook answer for those names: "Couldn't load the rules — try again" stands in their place; the name can still be typed. */
    val suggestionsUnavailable: Boolean = false,
    /** The organisation's subcontractors (id, name), A to Z. */
    val firms: List<Pair<String, String>> = emptyList(),
    val fullDayHours: Double? = null,
    /** The buttons under "Hours each" ([VariationsPage.hourShortcuts]). */
    val hourShortcuts: List<VariationHourShortcut> = emptyList(),
    val canSeeCosts: Boolean = false,
    val currencySymbol: String = "",
    val figures: VariationFigures = VariationFigures(),
    val error: VariationEditorError? = null,
    val toast: VariationToast? = null,
    val busy: Boolean = false,
    /** Offline: the rulebook's words, and Save is greyed out. */
    val blocked: String? = null,
    /** A new variation stores who added it, and this person has no name and no email ([variationActorName]): Save is off. */
    val noName: Boolean = false,
    /** No rulebook answer for the form: "Couldn't load the rules — try again" with Try again. */
    val rulesUnavailable: Boolean = false,
    /** The field the keyboard goes to next (iOS `focusedField`), until the form has put it there; never on opening the form. */
    val focus: VariationEditorField? = null,
) {
    /** iOS `canSave` (a heading, nothing on its way), online, with a number and the person's name to save. */
    val canSave: Boolean get() = heading.isNotBlank() && !busy && !checkingFiles && blocked == null && !noName && !rulesUnavailable && number != null && trackerUnread == null

    /** iOS `tradeChips`: the typed ones and the first five of the list, six at most. */
    val tradeChips: List<String> get() = trades.take(minOf(typedTrades + 5, 6))

    /** The line the labour box asks about ([LabourComposer.duplicateOf]). */
    val sameTradeLine: JsonObject? get() = labour.firstOrNull { it.id == labourComposer.duplicateOf }

    val customRows: List<VariationEditLine> get() = customLines.map { VariationEditLine(it.id, it.text("name").orEmpty(), it.text("description").orEmpty(), figures.costTexts[it.id] ?: DASH) }
    val subcontractorRows: List<VariationEditLine> get() = subcontractorLines.map { VariationEditLine(it.id, it.text("name").orEmpty(), it.text("quoteNumber").orEmpty(), figures.costTexts[it.id] ?: DASH) }

    companion object {
        const val DASH = "—"
    }
}

internal val JsonObject.id: String get() = text("id").orEmpty()

internal fun JsonObject.number(name: String): Double? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

/** iOS `variationDecimal`: "2,5" reads as 2.5; null when it is not a number. */
internal fun typedNumber(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

/** iOS `variationNumberText`: a number as an input's text ("8", "2.5", "0.125"). */
internal fun numberInput(value: Double): String =
    swiftDecimals(value, 3).trimEnd('0').trimEnd('.')

/** iOS `variationCostText`: a stored cost as its box opens, in full when it has more decimals than [numberInput] shows. */
internal fun costText(value: Double): String =
    numberInput(value).let { if (it.toDoubleOrNull() == value) it else JsonPrimitive(value).content }

/**
 * The variation form and the status control of one job (iOS `VariationEditorSheet`, `VariationDetailView.applyStatus`). It
 * keeps what is typed; every line, total, number, refusal and stored field is the rulebook's, asked here or in
 * [VariationSaving].
 */
class VariationEditorController(
    private val engine: RulebookEngine,
    private val saving: VariationSaving,
    private val scope: CoroutineScope,
    private val session: Session,
    private val evidence: VariationEvidenceTools,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
) : VariationEditorActions {
    private val _editor = MutableStateFlow<VariationEditorUi?>(null)

    /** Non-null while the form is open. */
    val editor: StateFlow<VariationEditorUi?> = _editor

    private val _statusBusy = MutableStateFlow(false)

    /** A status change is on its way: the control is greyed out. */
    val statusBusy: StateFlow<Boolean> = _statusBusy

    private val _opening = MutableStateFlow<String?>(null)

    /** The variation being read for Edit: its button shows it is on its way. */
    val opening: StateFlow<String?> = _opening

    private val _alert = MutableStateFlow<VariationAlert?>(null)

    /** "Could not update status", or the variation could not be opened for editing. */
    val alert: StateFlow<VariationAlert?> = _alert

    private var page: VariationsPage? = null
    private var typedNumber: String? = null
    private var opened: JsonObject? = null

    /** The id a new variation is saved with, one for the form's life (iOS): a second Save after a lost reply is the same variation. */
    private var addingId: String? = null
    private var catalogue: List<JsonObject> = emptyList()
    private var extraTrades: List<String> = emptyList()
    private var savedTrades: List<String> = emptyList()
    private var undo: (() -> Unit)? = null
    private val sender = VariationEvidenceSender(evidence, session, { error(it) })
    private var queued: List<QueuedEvidence> = emptyList()

    /** Counts forms opened and closed, so a late answer never reaches another form. */
    private var sheet = 0
    private var watching: Job? = null
    private var working: Job? = null
    private var searching: Job? = null
    private var toasting: Job? = null
    private var lineWork: Job? = null
    private var naming: Job? = null

    /** The page as it stands: a variation that loads while the form is open moves the next number on (iOS `shownVoNumber`). */
    fun setPage(value: VariationsPage) {
        page = value
        if (_editor.value != null) {
            _editor.update { it?.copy(canSeeCosts = value.canSeeCosts, fullDayHours = value.fullDayHours, hourShortcuts = value.hourShortcuts) }
            refresh()
        }
    }

    /** "Add variation". Does nothing without the rulebook's name for the job ([canAdd]). */
    fun openNew() {
        val page = page ?: return
        val jobName = page.jobStoredName
        if (jobName == null || !canAdd(page)) return
        start(
            VariationEditorUi(
                editingId = null,
                jobName = jobName,
                number = null,
                numberNote = if (page.trackerEnabled) VariationNumberNote.NEXT_IN_TRACKER else VariationNumberNote.NEXT,
            ),
            page,
            adding = saving.newId(),
        )
        checkName()
    }

    /** Whether there is a name to store with a new variation. Without an answer the save itself says so. */
    private fun checkName() {
        val mine = sheet
        scope.launch { if (variationActorName(engine, session) == "" && sheet == mine) _editor.update { it?.copy(noName = true) } }
    }

    // MARK: - When Android closes the app

    /** The open form as the person left it. [opened] is what an edit is saved over, [addingId] what a new one is saved as. */
    @Serializable
    private data class Filled(
        val editingId: String?,
        val addingId: String?,
        val opened: JsonObject?,
        val jobName: String,
        val number: String?,
        val typedNumber: String?,
        val heading: String,
        val description: String,
        val labour: List<JsonObject>,
        val materials: List<JsonObject>,
        val customLines: List<JsonObject>,
        val subcontractorLines: List<JsonObject>,
        val evidence: List<VariationEvidenceRow>,
        val queued: List<FilledEvidence>,
        val evidenceLimit: Int?,
        val labourComposer: LabourComposer,
        val materialComposer: MaterialComposer,
        val customComposer: VariationCostInput,
        val subcontractorComposer: VariationCostInput,
        val extraTrades: List<String>,
    )

    /** A picked file waiting for Save; [stored] once it is up. */
    @Serializable
    private data class FilledEvidence(val id: String, val file: FilledFile, val contentType: String, val stored: VariationEvidenceFile?)

    /** What the page keeps for when Android closes the app; null while no form is open, or it is being saved. */
    fun filled(): String? = _editor.value?.takeIf { !it.busy }?.let { ui ->
        Filled(
            ui.editingId, addingId, opened, ui.jobName, ui.number, typedNumber, ui.heading, ui.description,
            ui.labour, ui.materials, ui.customLines, ui.subcontractorLines,
            ui.evidence, queued.map { FilledEvidence(it.id, FilledFile.of(it.file.source), it.file.contentType, it.stored) }, ui.evidenceLimit,
            ui.labourComposer, ui.materialComposer, ui.customComposer, ui.subcontractorComposer, extraTrades,
        ).asFilled()
    }

    /**
     * The form again as [filled] left it when Android closed the app, once the page is read. An edit is saved over what it was
     * opened on, as a form left open that long is. A picked file gone from the phone is left out, and [unreadable] said. An
     * open form stays.
     */
    fun reopen(filled: String, unreadable: String? = null) {
        val page = page ?: return
        if (_editor.value != null || !page.allowed) return
        val before = readFilled<Filled>(filled) ?: return
        val files = before.queued.mapNotNull { kept ->
            kept.file.source()?.let { source -> QueuedEvidence(kept.id, PickedFile(source, kept.contentType)).apply { stored = kept.stored } }
        }
        val gone = before.queued.map { it.id }.toSet() - files.map { it.id }.toSet()
        start(
            VariationEditorUi(
                editingId = before.editingId,
                jobName = before.jobName,
                // Its own number, or the next one as the rulebook gives it now.
                number = before.number.takeIf { before.editingId != null || before.typedNumber != null },
                numberNote = when {
                    before.editingId != null -> VariationNumberNote.FIXED
                    before.typedNumber != null -> VariationNumberNote.OWN
                    page.trackerEnabled -> VariationNumberNote.NEXT_IN_TRACKER
                    else -> VariationNumberNote.NEXT
                },
                heading = before.heading,
                description = before.description,
                labour = before.labour,
                materials = before.materials,
                customLines = before.customLines,
                subcontractorLines = before.subcontractorLines,
                evidence = before.evidence.filterNot { it.id in gone },
                // The photo just taken is given to the form before the rulebook has said it again.
                evidenceLimit = before.evidenceLimit,
                materialComposer = before.materialComposer,
                customComposer = before.customComposer,
                subcontractorComposer = before.subcontractorComposer,
            ),
            page,
            adding = before.addingId,
            before = before,
            files = files,
        )
        if (gone.isNotEmpty()) unreadable?.let(::evidenceFailed)
        if (before.editingId == null) checkName()
    }

    /** Detail › Edit: the form filled from the stored variation, read now. */
    fun openEdit(variationId: String) {
        val page = page ?: return
        if (_opening.value == variationId) return
        _opening.value = variationId
        val mine = ++sheet
        scope.launch {
            val read = saving.open(session, variationId, page.job.id)
            if (sheet != mine) return@launch
            _opening.value = null
            val row = when (read) {
                is VariationOpened.Ready -> read.row
                VariationOpened.RulesUnavailable -> return@launch show(VariationAlert.About.EDIT, VariationEditorError.Rules)
                VariationOpened.NotRead -> return@launch show(VariationAlert.About.EDIT, VariationEditorError.NotRead)
            }
            start(
                VariationEditorUi(
                    editingId = variationId,
                    jobName = row.text("parentName").orEmpty(),
                    number = row.text("voNumber").orEmpty(),
                    numberNote = VariationNumberNote.FIXED,
                    heading = row.text("heading").orEmpty(),
                    description = row.text("description").orEmpty(),
                    labour = row.rows("labour"),
                    materials = row.rows("materials"),
                    customLines = row.rows("customLines"),
                    subcontractorLines = row.rows("subcontractorLines"),
                    evidence = row.rows("evidence").map {
                        VariationEvidenceRow(it.id, it.text("fileName").orEmpty(), storagePath = it.text("storagePath").orEmpty(), uploadedAtMs = it.number("uploadedAtMs")?.toLong())
                    },
                ),
                page,
            )
            opened = row
        }
    }

    private fun JsonObject.rows(name: String) = (this[name] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

    private fun start(ui: VariationEditorUi, page: VariationsPage, adding: String? = null, before: Filled? = null, files: List<QueuedEvidence> = emptyList()) {
        sheet++
        _opening.value = null
        opened = before?.opened
        addingId = adding
        typedNumber = before?.typedNumber
        extraTrades = before?.extraTrades.orEmpty()
        savedTrades = emptyList()
        undo = null
        queued = files
        coming.formClosed()
        _editor.value = ui.copy(
            canSeeCosts = page.canSeeCosts, fullDayHours = page.fullDayHours, hourShortcuts = page.hourShortcuts,
            labourComposer = before?.labourComposer ?: freshLabour(page.fullDayHours, open = false),
        )
        load()
        watching?.cancel()
        watching = scope.launch { saving.online.collectLatest { refreshGate() } }
    }

    /** The form's lists: units, the currency's symbol and the organisation's trades. */
    private fun load() {
        val mine = sheet
        val currency = page?.currency.orEmpty()
        scope.launch {
            val units = engine.variationMaterialUnits()
            val symbol = engine.currencySymbol(currency)
            val limit = engine.variationEvidenceMaxFiles()
            if (sheet != mine) return@launch
            _editor.update { ui ->
                ui?.copy(
                    units = units.orEmpty(),
                    evidenceLimit = limit,
                    rulesUnavailable = ui.rulesUnavailable || units == null || limit == null,
                    currencySymbol = symbol.orEmpty(),
                    materialComposer = if (ui.materialComposer.unit.isEmpty()) ui.materialComposer.copy(unit = units?.firstOrNull().orEmpty()) else ui.materialComposer,
                )
            }
            showTrades()
            // Picker suggestions only: a list that could not be read leaves the standard trades, and any other is typed.
            val trades = saving.savedTrades(session).orEmpty()
            if (sheet != mine) return@launch
            savedTrades = trades
            showTrades()
        }
        refresh()
    }

    private suspend fun refreshGate() {
        val mine = sheet
        val gate = saving.gate()
        if (sheet != mine) return
        _editor.update {
            it?.copy(
                blocked = (gate as? ActionGate.Disabled)?.message,
                // An answer for the save alone does not bring back a number or the units.
                rulesUnavailable = gate == ActionGate.RulesUnavailable || (it.rulesUnavailable && (it.number == null || it.units.isEmpty() || it.evidenceLimit == null)),
            )
        }
    }

    /** Try again on "Couldn't load the rules — try again". */
    override fun retry() {
        _editor.update { it?.copy(rulesUnavailable = false, error = null) }
        load()
        if (_editor.value?.suggestionsUnavailable == true) search()
        scope.launch { refreshGate() }
    }

    /** The job's variations but this new one, which the page may already show after a save whose reply was lost. */
    private fun others(page: VariationsPage) = page.exportRows.filterNot { it.id.equals(addingId, ignoreCase = true) }

    /** Asks the rulebook for the number and every figure of the form as it is now; only the latest answer counts. */
    private fun refresh() {
        val ui = _editor.value ?: return
        val mine = sheet
        val page = page ?: return
        working?.cancel()
        working = scope.launch {
            val unread = page.trackerUnread.takeIf { ui.editingId == null }
            val number = when {
                ui.editingId != null -> ui.number
                unread != null -> typedNumber
                else -> typedNumber ?: engine.nextVariationNumber(others(page), page.numberPrefix, page.numberPadding)
            }
            val figures = figures(ui, page.currency)
            if (sheet != mine) return@launch
            _editor.update { now ->
                now?.copy(
                    number = number,
                    numberNote = when {
                        now.editingId != null -> VariationNumberNote.FIXED
                        typedNumber != null -> VariationNumberNote.OWN
                        page.trackerEnabled -> VariationNumberNote.NEXT_IN_TRACKER
                        else -> VariationNumberNote.NEXT
                    },
                    trackerUnread = unread,
                    rulesUnavailable = now.rulesUnavailable || (number == null && unread == null),
                    figures = figures,
                )
            }
        }
    }

    private suspend fun twinWarning(line: JsonObject, trade: String): VariationTwinWarning? =
        engine.variationLabourTwinWarning(trade.trim(), line.number("hoursEach") ?: line.number("hours"))

    private suspend fun figures(ui: VariationEditorUi, currency: String): VariationFigures {
        val totals = engine.variationTotalsEach(
            listOf(JsonObject(mapOf("labour" to JsonArray(ui.labour), "customLines" to JsonArray(ui.customLines), "subcontractorLines" to JsonArray(ui.subcontractorLines)))),
        )?.singleOrNull()
        val crews = ui.labour.filter { (it.number("operatives") ?: 1.0) > 1 }
        val crewTexts = if (crews.isEmpty()) emptyList() else engine.variationLabourTextEach(crews)
        val composer = ui.labourComposer
        val labourHours = totals?.number("labourHours")
        val composerHours = composer.crew?.takeIf { composer.open }?.let { engine.variationLabourLineFields("", composer.trade, it, composer.hoursEach) }?.number("hours")
        val hours = (listOf(labourHours, composerHours) + ui.labour.flatMap { listOf(it.number("hours"), it.number("hoursEach")) }).filterNotNull().distinct()
        val base = VariationFigures(
            labourHours = labourHours,
            crewTexts = crewTexts?.let { texts -> crews.mapIndexed { i, line -> line.id to texts[i] }.toMap() }.orEmpty(),
            composerHours = composerHours,
            hoursTexts = engine.variationHoursTextEach(hours)?.let { hours.zip(it).toMap() }.orEmpty(),
            // Without an answer the box keeps what it said: it opened with one ([commitLabour]).
            twinWarning = ui.sameTradeLine?.let { twinWarning(it, composer.trade) ?: ui.figures.twinWarning },
        )
        if (!ui.canSeeCosts || totals == null) return base
        val lines = ui.customLines + ui.subcontractorLines
        val typed = listOf(ui.customComposer, ui.subcontractorComposer).map { JsonObject(mapOf("quantity" to JsonPrimitive(it.quantity), "cost" to (engine.variationCostValue(it) ?: return base))) }
        val each = engine.variationLineTotalEach(lines + typed) ?: return base
        val amounts = listOf(totals.number("customTotal") ?: return base, totals.number("subcontractorTotal") ?: return base) + each + lines.map { it.number("cost") ?: 0.0 }
        val money = engine.formatMoneyEach(amounts, currency) ?: return base
        val lineMoney = money.subList(2, 2 + each.size)
        val costMoney = money.subList(2 + each.size, money.size)
        return base.copy(
            customTotal = money[0],
            subcontractorTotal = money[1],
            costTexts = lines.mapIndexed { i, line -> line.id to "${numberInput(line.number("quantity") ?: 1.0)} × ${costMoney[i]} = ${lineMoney[i]}" }.toMap(),
            customComposerTotal = lineMoney[lines.size],
            subcontractorComposerTotal = lineMoney[lines.size + 1],
        )
    }

    private fun change(work: (VariationEditorUi) -> VariationEditorUi) {
        _editor.update { it?.let(work) }
        refresh()
    }

    /**
     * The form is being saved. Nothing is typed or picked meanwhile: the save has the form as it was when Save was pressed, its
     * files may take minutes to go up, and the form closes once it is saved.
     */
    private val held: Boolean get() = _editor.value?.busy == true

    /** Something typed that changes no figure; nothing while [held]. */
    private fun type(work: (VariationEditorUi) -> VariationEditorUi) = _editor.update { ui -> if (ui == null || ui.busy) ui else work(ui) }

    /** Something typed or picked that the figures follow; nothing while [held]. */
    private fun pick(work: (VariationEditorUi) -> VariationEditorUi) {
        if (!held) change(work)
    }

    // MARK: - The details card

    override fun setHeading(text: String) = type { it.copy(heading = text) }
    override fun setDescription(text: String) = type { it.copy(description = text) }

    /** The "VO number" alert's Save: a blank one changes nothing (iOS). Shown at once: a Save right after it sends this number. */
    override fun setNumber(text: String) {
        if (held || _editor.value?.editingId != null || text.isBlank()) return
        typedNumber = text.trim()
        change { it.copy(number = text.trim(), numberNote = VariationNumberNote.OWN) }
    }

    /** "Use next number": no number, so no Save, until the rulebook has answered. */
    override fun useNextNumber() {
        if (held || _editor.value?.editingId != null) return
        typedNumber = null
        change { it.copy(number = null) }
    }

    // MARK: - Labour

    private fun freshLabour(fullDay: Double?, open: Boolean) = LabourComposer(open = open, hours = fullDay?.takeIf { it > 0 }?.let(::numberInput).orEmpty())

    private fun freshLabour(open: Boolean) = freshLabour(_editor.value?.fullDayHours, open)

    /** "+ Add labour item". */
    override fun openLabour() = pick { it.copy(labourComposer = freshLabour(open = true)) }

    override fun cancelLabour() = pick { it.copy(labourComposer = freshLabour(open = false)) }

    override fun chooseTrade(trade: String) = pick { it.copy(labourComposer = it.labourComposer.copy(open = true, trade = trade, duplicateOf = null), focus = VariationEditorField.HOURS) }
    override fun focused() = _editor.update { it?.copy(focus = null) }

    /**
     * "+ Custom trade": used on this line at once and offered on this form. It goes to the organisation's list with the
     * variation, never before it (web `VariationsWorkspace.saveEdit`; [saveTypedTrades]): a form given up saves nothing.
     */
    override fun addTrade(typed: String) {
        val name = typed.trim()
        if (held || name.isEmpty()) return
        chooseTrade(name)
        extraTrades = (listOf(name) + extraTrades).distinct()
        scope.launch { showTrades() }
    }

    /** The trades typed on this form that [labour] uses. One that is in the list already changes nothing there ([VariationSaving.saveTrade]). */
    private fun typedTrades(labour: List<JsonObject>): List<String> {
        val used = labour.mapNotNull { it.text("trade")?.trim() }.toSet()
        return extraTrades.filter { it in used && it !in savedTrades }
    }

    /** [trades] added to the organisation's list, once the variation is saved. One that is not is said, once for all; the variation stays. */
    private suspend fun saveTypedTrades(trades: List<String>) {
        var added = true
        for (trade in trades) if (error(saving.saveTrade(session, trade)) == null) savedTrades = savedTrades + trade else added = false
        if (!added) show(VariationAlert.About.TRADE, VariationEditorError.TradeNotAdded)
    }

    /**
     * iOS `filteredTrades`: the trades typed here first, then the rest of the list, each once whatever its capitals
     * (`variationTradeOptions`, which keeps the one it is given first: the organisation's, then the one typed earlier).
     */
    private suspend fun showTrades() {
        val mine = sheet
        val typed = extraTrades
        val options = engine.variationTradeOptions(savedTrades + typed.reversed())
        if (sheet != mine) return
        val first = typed.filter { it in options.orEmpty() }
        _editor.update { it?.copy(trades = first + options.orEmpty().minus(first.toSet()), typedTrades = first.size, tradesUnavailable = options == null) }
    }

    override fun setOperatives(text: String) = pick { it.copy(labourComposer = it.labourComposer.copy(operatives = text)) }

    /** The − and + of "Operatives"; never below one. */
    override fun bumpOperatives(by: Int) = pick {
        val composer = it.labourComposer
        it.copy(labourComposer = composer.copy(operatives = max(1, (composer.crew ?: 0) + by).toString()))
    }

    override fun setHours(text: String) = pick { it.copy(labourComposer = it.labourComposer.copy(hours = text)) }

    /** The − and + of "Hours each": half an hour at a time, to the nearest half hour (iOS `bumpHours`). */
    override fun bumpHours(by: Double) = pick {
        val composer = it.labourComposer
        it.copy(labourComposer = composer.copy(hours = numberInput(max(0.0, round((composer.hoursEach + by) * 2) / 2))))
    }

    /**
     * "Add · 8 hrs" / "Update line item". A trade that is on the variation already (`variationLabourTwin`) adds nothing yet:
     * the box asks "Add separate" ([addSeparateLabour]) or "Merge" ([mergeLabour]), as on iOS and web.
     */
    override fun commitLabour() {
        val ui = _editor.value ?: return
        val composer = ui.labourComposer
        if (!composer.canCommit || ui.sameTradeLine != null) return
        onSheet {
            if (composer.editId == null) {
                val lines = _editor.value?.labour.orEmpty()
                val twin = engine.variationLabourTwin(lines, composer.trade.trim()) ?: return@onSheet fail(VariationEditorError.Rules)
                val line = twin.value?.let { id -> lines.firstOrNull { it.id == id } }
                if (line != null) {
                    val warning = twinWarning(line, composer.trade) ?: return@onSheet fail(VariationEditorError.Rules)
                    _editor.update { ui ->
                        // Another trade picked while the rulebook answered: nothing to ask about.
                        if (ui == null || ui.labourComposer.editId != null || ui.labourComposer.trade != composer.trade) ui
                        else ui.copy(labourComposer = ui.labourComposer.copy(duplicateOf = line.id), figures = ui.figures.copy(twinWarning = warning), error = null)
                    }
                    return@onSheet
                }
            }
            putLabour(composer)
        }
    }

    /** "Add separate": a line of its own at the end, as typed. */
    override fun addSeparateLabour() {
        val ui = _editor.value ?: return
        if (!ui.labourComposer.canCommit || ui.sameTradeLine == null) return
        onSheet { putLabour(ui.labourComposer) }
    }

    /** "Merge": the line that is there takes both lines' hours, as one operative (`variationLabourMergedLine`). */
    override fun mergeLabour() {
        val ui = _editor.value ?: return
        val composer = ui.labourComposer
        val crew = composer.crew
        val existing = ui.sameTradeLine
        if (!composer.canCommit || crew == null || existing == null) return
        onSheet {
            val merged = engine.variationLabourMergedLine(existing, crew, composer.hoursEach) ?: return@onSheet fail(VariationEditorError.Rules)
            // Removed while the rulebook answered: nothing to merge into, and what was typed stays.
            if (_editor.value?.labour.orEmpty().none { it.id == existing.id }) return@onSheet
            change { now -> now.copy(labour = now.labour.map { if (it.id == existing.id) merged else it }, labourComposer = freshLabour(open = false), error = null) }
            toast(VariationToast.Merged(merged.text("trade").orEmpty(), merged.number("hours")?.let { engine.variationHoursText(it) }))
        }
    }

    /** The typed line added at the end, or put in place of the one being edited. */
    private suspend fun putLabour(composer: LabourComposer) {
        val editId = composer.editId
        val line = engine.variationLabourLineFields(editId ?: newId(), composer.trade.trim(), composer.crew ?: return, composer.hoursEach) ?: return fail(VariationEditorError.Hours)
        if (editId != null) {
            change { ui -> ui.copy(labour = ui.labour.map { if (it.id == editId) line else it }, labourComposer = freshLabour(open = false), error = null) }
            toast(VariationToast.Updated(composer.trade))
        } else {
            change { ui -> ui.copy(labour = ui.labour + line, labourComposer = freshLabour(open = true), error = null) }
        }
    }

    override fun editLabour(id: String) = pick { ui ->
        ui.labour.firstOrNull { it.id == id }?.let { ui.copy(labourComposer = labourBox(it), focus = VariationEditorField.HOURS) } ?: ui
    }

    /** The box as [line] opens in it. */
    private fun labourBox(line: JsonObject): LabourComposer {
        // The crew from the reader; an old line is one person for its hours (iOS `LabourDraft`).
        val crew = line.number("operatives")?.toInt()?.coerceAtLeast(1) ?: 1
        return LabourComposer(open = true, trade = line.text("trade").orEmpty(), operatives = crew.toString(), hours = numberInput(line.number("hoursEach") ?: line.number("hours") ?: 0.0), editId = line.id)
    }

    override fun removeLabour(id: String) = remove(id, { it.labour }, { ui, lines -> ui.copy(labour = lines) }, "trade") { ui ->
        when (id) {
            ui.labourComposer.editId -> ui.copy(labourComposer = freshLabour(open = false))
            // The line it asked about is gone: "Add" again.
            ui.labourComposer.duplicateOf -> ui.copy(labourComposer = ui.labourComposer.copy(duplicateOf = null))
            else -> ui
        }
    }

    // MARK: - Materials

    /** The catalogue to suggest from, as `parseMaterialCatalogueDocument` read it. */
    fun setCatalogue(value: List<JsonObject>) {
        catalogue = value
        search()
    }

    override fun setMaterial(value: MaterialComposer) {
        if (held) return
        val before = _editor.value?.materialComposer
        _editor.update { it?.copy(materialComposer = value) }
        if (before?.name != value.name) search()
    }

    private fun search() {
        val mine = sheet
        val query = _editor.value?.materialComposer?.name ?: return
        searching?.cancel()
        searching = scope.launch {
            val hits = engine.variationMaterialSuggestions(query, catalogue)?.map { VariationMaterialHit(it.name, it.unit) }
            if (sheet == mine) _editor.update { if (it?.materialComposer?.name == query) it.copy(suggestions = hits.orEmpty(), suggestionsUnavailable = hits == null) else it }
        }
    }

    /** A catalogue name picked, with its own unit. */
    override fun pickMaterial(hit: VariationMaterialHit) {
        if (held) return
        searching?.cancel()
        _editor.update {
            it?.copy(
                materialComposer = it.materialComposer.copy(name = hit.name, unit = hit.unit), suggestions = emptyList(), suggestionsUnavailable = false, focus = VariationEditorField.MATERIAL_QUANTITY,
            )
        }
    }

    override fun commitMaterial() {
        val composer = _editor.value?.materialComposer ?: return
        val name = composer.name.trim()
        if (name.isEmpty()) return
        onSheet {
            // A blank one is 1, unless the line had a text that is no number.
            val amount = engine.variationMaterialQuantityTyped(composer.quantity, composer.storedText) ?: return@onSheet fail(VariationEditorError.Rules)
            val refusal = engine.variationMaterialQuantityError(amount) ?: return@onSheet fail(VariationEditorError.Rules)
            refusal.value?.let { words ->
                _editor.update { it?.copy(error = VariationEditorError.Words(words), focus = VariationEditorField.MATERIAL_QUANTITY) }
                return@onSheet
            }
            val editId = composer.editId
            val line = engine.variationMaterialLineFields(editId ?: newId(), name, amount, composer.unit) ?: return@onSheet fail(VariationEditorError.Rules)
            searching?.cancel()
            change { ui ->
                ui.copy(
                    materials = if (editId != null) ui.materials.map { if (it.id == editId) line else it } else ui.materials + line,
                    materialComposer = MaterialComposer(unit = composer.unit), suggestions = emptyList(), suggestionsUnavailable = false, error = null,
                    focus = VariationEditorField.MATERIAL_NAME,
                )
            }
            if (editId != null) toast(VariationToast.Updated(name))
        }
    }

    override fun cancelMaterial() = type { it.copy(materialComposer = MaterialComposer(unit = it.materialComposer.unit), suggestions = emptyList(), suggestionsUnavailable = false) }

    override fun editMaterial(id: String) {
        val line = _editor.value?.materials?.firstOrNull { it.id == id } ?: return
        onSheet {
            val box = materialBox(line) ?: return@onSheet fail(VariationEditorError.Rules)
            searching?.cancel()
            _editor.update { ui ->
                // Removed while the rulebook answered: nothing to change.
                if (ui == null || ui.materials.none { it.id == id }) ui
                else ui.copy(materialComposer = box, suggestions = emptyList(), suggestionsUnavailable = false, focus = VariationEditorField.MATERIAL_NAME)
            }
        }
    }

    /** The box as [line] opens in it; null without an answer. */
    private suspend fun materialBox(line: JsonObject): MaterialComposer? {
        val read = engine.variationMaterialQuantity(line) ?: return null
        val amount = read.number("quantityValue")
        // A stored text that is not a number is kept as it is (iOS `MaterialDraft`).
        val stored = if (amount == null) read.text("quantity").orEmpty() else null
        return MaterialComposer(
            name = line.text("name").orEmpty(),
            quantity = amount?.let(::numberInput) ?: stored.orEmpty(),
            storedText = stored,
            unit = read.text("unit").orEmpty().ifEmpty { _editor.value?.units?.firstOrNull().orEmpty() },
            editId = line.id,
        )
    }

    override fun removeMaterial(id: String) = remove(id, { it.materials }, { ui, lines -> ui.copy(materials = lines) }, "name") { ui ->
        if (ui.materialComposer.editId == id) ui.copy(materialComposer = MaterialComposer(unit = ui.materialComposer.unit)) else ui
    }

    // MARK: - Custom items and subcontractors (only with `canSeeVariationCosts`)

    fun setFirms(value: List<Pair<String, String>>) = _editor.update { it?.copy(firms = value) }

    override fun setCustom(value: VariationCostInput) = pick { it.copy(customComposer = value) }

    /** A typed name is not the picked firm any more (iOS). */
    override fun setSubcontractor(value: VariationCostInput) = pick {
        val before = it.subcontractorComposer
        it.copy(subcontractorComposer = if (value.name != before.name && value.subcontractorId == before.subcontractorId) value.copy(subcontractorId = "") else value)
    }

    override fun commitCustom() = commitCost(subcontractor = false)
    override fun commitSubcontractor() = commitCost(subcontractor = true)

    private fun commitCost(subcontractor: Boolean) {
        val ui = _editor.value ?: return
        val typed = if (subcontractor) ui.subcontractorComposer else ui.customComposer
        onSheet {
            val refusal = engine.variationCostLineError(typed, subcontractor) ?: return@onSheet fail(VariationEditorError.Rules)
            refusal.value?.let { return@onSheet fail(VariationEditorError.Words(it)) }
            val isNew = typed.id.isEmpty()
            val line = engine.variationCostLineFields(if (isNew) typed.copy(id = newId()) else typed, subcontractor) ?: return@onSheet fail(VariationEditorError.Rules)
            fun List<JsonObject>.with(line: JsonObject) = if (any { it.id == line.id }) map { if (it.id == line.id) line else it } else this + line
            change {
                if (subcontractor) it.copy(subcontractorLines = it.subcontractorLines.with(line), subcontractorComposer = VariationCostInput(), error = null)
                else it.copy(customLines = it.customLines.with(line), customComposer = VariationCostInput(), error = null)
            }
        }
    }

    override fun editCustom(id: String) = pick { ui -> ui.customLines.firstOrNull { it.id == id }?.let { ui.copy(customComposer = costInput(it)) } ?: ui }
    override fun editSubcontractor(id: String) = pick { ui -> ui.subcontractorLines.firstOrNull { it.id == id }?.let { ui.copy(subcontractorComposer = costInput(it)) } ?: ui }
    override fun cancelCustom() = pick { it.copy(customComposer = VariationCostInput()) }
    override fun cancelSubcontractor() = pick { it.copy(subcontractorComposer = VariationCostInput()) }

    private fun costInput(line: JsonObject) = VariationCostInput(
        id = line.id, name = line.text("name").orEmpty(), description = line.text("description").orEmpty(),
        subcontractorId = line.text("subcontractorId").orEmpty(), quoteNumber = line.text("quoteNumber").orEmpty(),
        quantity = numberInput(line.number("quantity") ?: 1.0), cost = costText(line.number("cost") ?: 0.0), storedCost = line.number("cost"),
    )

    override fun removeCustom(id: String) = remove(id, { it.customLines }, { ui, lines -> ui.copy(customLines = lines) }, "name") { ui ->
        if (ui.customComposer.id == id) ui.copy(customComposer = VariationCostInput()) else ui
    }

    override fun removeSubcontractor(id: String) = remove(id, { it.subcontractorLines }, { ui, lines -> ui.copy(subcontractorLines = lines) }, "name") { ui ->
        if (ui.subcontractorComposer.id == id) ui.copy(subcontractorComposer = VariationCostInput()) else ui
    }

    // MARK: - Evidence (iOS `importPhotos`, `importFiles`, `uploadData`, `removeEvidence`)

    /** Of [count] files just picked, how many still fit; the note at the foot says so when not all do. */
    fun evidenceRoom(count: Int): Int {
        val ui = _editor.value ?: return 0
        val limit = ui.evidenceLimit ?: return 0
        val room = (limit - ui.evidence.size).coerceAtLeast(0)
        if (room == 0) toast(VariationToast.EvidenceFull(limit)) else if (count > room) toast(VariationToast.EvidenceRoom(room))
        return minOf(count, room)
    }

    /** Files being moved or copied from the phone, then checked: Save waits, and turning the phone loses none. */
    private val coming = ComingFiles(scope) { n -> _editor.update { it?.copy(checkingFiles = n > 0) } }

    fun bringEvidence(work: suspend (wanted: () -> Boolean) -> Unit) = coming.bring(work)

    /** "Stop waiting": the form goes on without the photos and files on their way. */
    override fun stopWaiting() = coming.stopWaiting()

    /** Whether a file with this name, type and size is worth copying; when not, the form says why. */
    suspend fun mayPickEvidence(name: String, type: String?, sizeBytes: Long): Boolean = when (val refused = evidence.intake.before(name, type, sizeBytes)) {
        null -> true
        else -> false.also { say(refused) }
    }

    fun evidenceFailed(message: String) = fail(VariationEditorError.Words(message))

    /** A picked file is checked by the rulebook (`uploadAllowed`) and waits for Save. */
    fun pickEvidence(source: UploadSource) {
        if (_editor.value == null) return
        val mine = sheet
        coming.bring { wanted ->
            val result = evidence.intake.take(source)
            val limit = _editor.value?.evidenceLimit
            when {
                // The form it was picked for is closed, or no longer waits for it.
                sheet != mine || !wanted() -> evidence.intake.drop(source, result)
                result !is PickResult.Ready -> {
                    say(result)
                    if (result == PickResult.RulesUnavailable) evidence.intake.drop(source)
                }
                limit == null || evidenceRoom(1) == 0 -> evidence.intake.drop(source, result)
                else -> {
                    val file = QueuedEvidence(newId(), result.file)
                    queued = queued + file
                    // A line that is not added is still named: a photo does not add it.
                    _editor.update { it?.copy(error = it.error as? VariationEditorError.OpenLine, evidence = it.evidence + VariationEvidenceRow(file.id, result.file.name, queued = true)) }
                }
            }
        }
    }

    private fun say(result: PickResult) = when (result) {
        is PickResult.Ready -> Unit
        is PickResult.Refused -> fail(VariationEditorError.Words(result.message))
        PickResult.RulesUnavailable -> fail(VariationEditorError.Rules)
    }

    /** A picked file goes at once; one on the variation comes off the stored variation at once, and is put back when that fails. */
    override fun removeEvidence(id: String) {
        val ui = _editor.value ?: return
        val index = ui.evidence.indexOfFirst { it.id == id }
        val row = ui.evidence.getOrNull(index) ?: return
        if (ui.busy) return
        _editor.update { it?.copy(evidence = it.evidence - row, evidenceNotice = null) }
        val waiting = queued.filter { it.id == id }
        queued = queued - waiting.toSet()
        sender.forget(scope, waiting)
        val variationId = ui.editingId
        if (variationId == null || (row.queued && row.storagePath.isEmpty())) return
        val mine = sheet
        scope.launch {
            val removed = withContext(NonCancellable) { sender.remove(variationId, row, page?.job?.id) }
            Feedback.saved(FeedbackOutcomes.variation(removed.result))
            when (removed) {
                is EvidenceRemoved.Off -> {
                    showCopyNote(removed.result)
                    if (removed.fileKept && sheet == mine) {
                        val kept = engine.textConstant("FILE_KEPT_ON_REMOVE_COPY")
                        if (sheet == mine) _editor.update { it?.copy(evidenceNotice = kept) }
                    }
                }
                is EvidenceRemoved.Not -> {
                    val error = VariationEditorError.FileNotRemoved(removed.error)
                    if (sheet != mine) return@launch show(VariationAlert.About.EDIT, error)
                    // A stored file goes back where it was; the one time it is a picked one, this phone's copy is gone.
                    _editor.update { it?.copy(error = error, evidence = it.evidence.toMutableList().apply { add(minOf(index, size), row.copy(queued = false)) }) }
                }
            }
        }
    }

    // MARK: - Remove, Undo and the notes at the foot

    private fun remove(
        id: String,
        lines: (VariationEditorUi) -> List<JsonObject>,
        put: (VariationEditorUi, List<JsonObject>) -> VariationEditorUi,
        nameField: String,
        clear: (VariationEditorUi) -> VariationEditorUi,
    ) {
        val ui = _editor.value?.takeIf { !it.busy } ?: return
        val index = lines(ui).indexOfFirst { it.id == id }
        val removed = lines(ui).getOrNull(index) ?: return
        change { clear(put(it, lines(it).filterNot { line -> line.id == id })) }
        toast(VariationToast.Removed(removed.text(nameField).orEmpty())) {
            change { now -> put(now, lines(now).toMutableList().apply { add(minOf(index, size), removed) }) }
        }
    }

    private fun toast(message: VariationToast, restore: (() -> Unit)? = null) {
        undo = restore
        _editor.update { it?.copy(toast = message) }
        toasting?.cancel()
        toasting = scope.launch {
            delay(TOAST_MS)
            undo = null
            _editor.update { it?.copy(toast = null) }
        }
    }

    override fun undo() {
        if (held) return
        toasting?.cancel()
        _editor.update { it?.copy(toast = null) }
        undo?.invoke()
        undo = null
    }

    private fun fail(error: VariationEditorError) = _editor.update { it?.copy(error = error) }

    /**
     * Adds, updates or opens one line, one at a time: a second tap while the rulebook is answering the first does nothing.
     * Closing the form stops it, so a late answer never reaches the next form.
     */
    private fun onSheet(work: suspend () -> Unit) {
        if (held || lineWork?.isActive == true) return
        lineWork = scope.launch { work() }
    }

    // MARK: - Save

    /** Closes the form. As on iOS a save already on its way carries on; what goes wrong with it is said over the page. */
    override fun cancel() = close()

    private fun close() {
        // A save on its way still needs them, and deletes them itself.
        if (_editor.value?.busy != true) sender.forget(scope, queued)
        queued = emptyList()
        sheet++
        listOf(watching, working, searching, toasting, lineWork, naming).forEach { it?.cancel() }
        undo = null
        opened = null
        _opening.value = null
        _editor.value = null
        coming.formClosed()
    }

    /**
     * What Save says of a line typed in a box but not added (`variationOpenLineMessage`), as web `NewVariationSheet`: every box
     * with one in it, in the page's order. A line opened to change and left as it was is not one. Null: no answer.
     */
    private suspend fun openLine(ui: VariationEditorUi): Answered<String>? {
        val open = mutableListOf<VariationOpenLine>()
        val labour = ui.labourComposer
        val changedLabour = ui.labour.firstOrNull { it.id == labour.editId }
        if (labour.open && changedLabour?.let(::labourBox)?.let { it.trade == labour.trade && it.crew == labour.crew && it.hoursEach == labour.hoursEach } != true) {
            val line = labour.crew?.let { engine.variationLabourLineFields("", labour.trade, it, labour.hoursEach) ?: return null }
            open += VariationOpenLine(VariationOpenLine.Kind.LABOUR, labour.trade, hours = line?.number("hours"), editing = changedLabour != null)
        }
        val material = ui.materialComposer
        val changedMaterial = ui.materials.firstOrNull { it.id == material.editId }
        if (changedMaterial == null || material != (materialBox(changedMaterial) ?: return null)) {
            open += VariationOpenLine(VariationOpenLine.Kind.MATERIAL, material.name, typed = material.quantity.isNotBlank(), editing = changedMaterial != null)
        }
        fun cost(kind: VariationOpenLine.Kind, box: VariationCostInput, lines: List<JsonObject>) {
            val changed = lines.firstOrNull { it.id == box.id }
            if (changed != null && box == costInput(changed)) return
            // A new box opens with a quantity of 1: nobody typed that.
            val typed = listOf(box.description, box.quoteNumber, box.cost, box.quantity.takeIf { it != VariationCostInput().quantity }.orEmpty()).any(String::isNotBlank)
            open += VariationOpenLine(kind, box.name, typed = typed, editing = changed != null)
        }
        if (ui.canSeeCosts) {
            cost(VariationOpenLine.Kind.CUSTOM, ui.customComposer, ui.customLines)
            cost(VariationOpenLine.Kind.SUBCONTRACTOR, ui.subcontractorComposer, ui.subcontractorLines)
        }
        return engine.variationOpenLineMessage(open)
    }

    /** Save pressed on form [form] saves nothing, and says why; a line that is not added is named until none is left (web `saveStopped`). */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun stopSave(form: Int, error: VariationEditorError) {
        if (sheet != form || !scope.isActive) return show(VariationAlert.About.SAVE, error)
        _editor.update { it?.copy(busy = false, error = error) }
        if (error !is VariationEditorError.OpenLine) return
        naming = scope.launch {
            _editor.filterNotNull()
                .distinctUntilChangedBy { listOf(it.labourComposer, it.materialComposer, it.customComposer, it.subcontractorComposer, it.labour, it.materials, it.customLines, it.subcontractorLines, it.canSeeCosts) }
                .mapLatest { ui ->
                    openLine(ui)?.value.also { words ->
                        // Why "Add" was refused stays until the line is right.
                        _editor.update { if (it == null || it.error != null && it.error !is VariationEditorError.OpenLine) it else it.copy(error = words?.let(VariationEditorError::OpenLine)) }
                    }
                }
                .firstOrNull { it == null }
        }
    }

    override fun save() {
        val ui = _editor.value ?: return
        val page = page ?: return
        if (!ui.canSave) return
        val base = opened
        if (ui.editingId != null && base == null || ui.editingId == null && page.trackerUnread != null) return
        naming?.cancel()
        _editor.value = ui.copy(busy = true, error = null)
        val mine = sheet
        val id = addingId
        val files = queued
        // "Add" pressed just before Save: the rulebook may still be making that line, and it belongs to this save.
        val adding = lineWork?.takeIf { it.isActive }
        var trades = typedTrades(ui.labour)
        fun stop(error: VariationEditorError) {
            // The form was closed meanwhile and left the files to this save, which sends none.
            if (sheet != mine) sender.forget(scope, files)
            stopSave(mine, error)
        }
        scope.launch {
            val now = if (adding == null) ui else withContext(NonCancellable) {
                adding.join()
                _editor.value?.takeIf { sheet == mine } ?: ui
            }
            // It was refused: the form says so and stays open with what was typed.
            if (now !== ui && now.error != null) return@launch _editor.update { it?.copy(busy = false) }
            // Before anything is checked or saved: Save left out a line that was typed but not added.
            val open = withContext(NonCancellable) { openLine(now) } ?: return@launch stop(VariationEditorError.Rules)
            open.value?.let { return@launch stop(VariationEditorError.OpenLine(it)) }
            if (now !== ui) trades = typedTrades(now.labour)
            // The number of the press: the form's is empty when the rulebook had no answer for the figures of that line.
            val form = VariationFormInput(ui.number.orEmpty(), now.heading, now.description, now.labour, now.materials, now.customLines, now.subcontractorLines)
            // To its end even when the page is left (iOS).
            val result = withContext(NonCancellable) {
                if (base != null) saving.edit(session, base, form)
                else saving.add(session, id ?: saving.newId(), VariationJob(page.job.id, page.job.kind, ui.jobName), form, page.exportRows, page.numberPrefix, page.numberPadding)
            }
            val saved = (result as? VariationSave.Saved)?.variationId ?: ui.editingId ?: id
            // The variation first, then its files (iOS `uploadQueuedEvidence`).
            val sent = if (error(result) != null || files.isEmpty() || saved == null) null
            else withContext(NonCancellable) { sender.send(saved, page.job.id, files, ui.evidenceLimit) }
            val error = error(result) ?: sent?.error
            // As iOS, a save whose files did not all arrive is not "saved".
            Feedback.saved(FeedbackOutcomes.variation(if (sent?.error != null) VariationSave.Failed("") else result))
            // Said once the form that named it has closed, when another variation may be open.
            val which = VariationNamed(form.voNumber, ui.jobName.ifBlank { page.jobStoredName.orEmpty() })
                .takeIf { error is VariationEditorError.SavedWithoutFiles && it.number.isNotBlank() && it.jobName.isNotBlank() }
            when {
                // Also when somebody's changed access took the page with the form still open: a form that is gone says nothing.
                sheet != mine || !scope.isActive -> error?.let { show(VariationAlert.About.SAVE, it, which) }
                error == null -> close()
                sent == null || saved == null -> _editor.update { it?.copy(busy = false, error = error) }
                else -> savedWithoutFiles(saved, form, sent, error, which)
            }
            // Saved by an earlier press and removed by somebody since: the next press adds what was typed as a variation of its own.
            if (sheet == mine && base == null && (result as? VariationSave.Refused)?.removed == true) {
                addingId = saving.newId()
                refresh()
            }
            showCopyNote(result, sent?.copyNote)
            if (sheet != mine) sender.forget(scope, files)
            // Last, as on web: a list that cannot be saved holds up neither the variation nor its files.
            if (error(result) == null) withContext(NonCancellable) { saveTypedTrades(trades) }
        }
    }

    /**
     * The form stays open on the variation it saved as [form], with the files that are not on it still waiting (iOS
     * `persistedVariation`). The next save is counted from [form], not from what is stored by now: a line somebody else added
     * meanwhile is not on the form, and must not go for that. Closed, or its page gone, while the variation is read again, the
     * form can say nothing: [error] is said over the page, or over the app, for [which] variation.
     */
    private suspend fun savedWithoutFiles(id: String, form: VariationFormInput, sent: EvidenceSent, error: VariationEditorError, which: VariationNamed?) {
        val mine = sheet
        // To its end also when somebody's changed access takes the page.
        val now = withContext(NonCancellable) { saving.open(session, id) } as? VariationOpened.Ready
        if (sheet != mine || !scope.isActive) return show(VariationAlert.About.SAVE, error, which)
        val gone = queued.filter { it.id in sent.linked || it.id in sent.dropped }
        queued = queued - gone.toSet()
        sender.forget(scope, gone)
        val waiting = queued.associateBy { it.id }
        // Could not be read again: Add with the same id writes nothing twice, and an edit goes on from what it saved.
        opened = (now?.row ?: opened)?.let(form::over)
        _editor.update { ui ->
            ui?.copy(
                busy = false,
                error = error,
                editingId = if (now != null) id else ui.editingId,
                numberNote = if (now != null) VariationNumberNote.FIXED else ui.numberNote,
                evidence = ui.evidence.filterNot { it.id in sent.dropped }.map { row ->
                    val stored = waiting[row.id]?.stored ?: gone.firstOrNull { it.id == row.id }?.stored
                    row.copy(queued = row.id in waiting, storagePath = stored?.storagePath ?: row.storagePath, uploadedAtMs = stored?.uploadedAtMs ?: row.uploadedAtMs)
                },
            )
        }
    }

    private fun error(result: VariationSave): VariationEditorError? = when (result) {
        is VariationSave.Saved, VariationSave.Unchanged -> null
        is VariationSave.Offline -> VariationEditorError.Words(result.message)
        is VariationSave.Refused -> VariationEditorError.Words(result.message)
        is VariationSave.Failed -> VariationEditorError.Words(result.message)
        VariationSave.NoName -> VariationEditorError.NoName
        VariationSave.RulesUnavailable -> VariationEditorError.Rules
    }

    // MARK: - The status control

    /** Open, Submitted or Closed on the detail page; Submitted has already been confirmed there. */
    fun setStatus(variationId: String, status: String) {
        if (_statusBusy.value) return
        _statusBusy.value = true
        scope.launch {
            val result = withContext(NonCancellable) { saving.setStatus(session, variationId, status, page?.job?.id) }
            Feedback.saved(FeedbackOutcomes.variation(result))
            _statusBusy.value = false
            error(result)?.let { show(VariationAlert.About.STATUS, it) }
            showCopyNote(result)
        }
    }

    /** The variation is saved, but the job's log older builds read did not update (web's "Saved, but the copy …"): said once, over the page. */
    private fun showCopyNote(result: VariationSave, ofFiles: String? = null) {
        ((result as? VariationSave.Saved)?.copyNote ?: ofFiles)?.let { show(VariationAlert.About.SAVED, VariationEditorError.Words(it)) }
    }

    /** After the one on screen: a save can have two things to say (its files, its log, a typed trade). */
    private fun show(about: VariationAlert.About, error: VariationEditorError, of: VariationNamed? = null) {
        val alert = VariationAlert(about, error, of)
        if (_alert.value == null) _alert.value = alert else if (alert != _alert.value && alert !in alertsWaiting) alertsWaiting += alert
    }

    private val alertsWaiting = ArrayDeque<VariationAlert>()

    fun dismissAlert() {
        _alert.value = alertsWaiting.removeFirstOrNull()
    }

    companion object {
        /** iOS `showUndo`: five seconds. */
        const val TOAST_MS = 5_000L

        /**
         * A new variation is saved with its job's name, whatever the rulebook answers ([VariationsPage.jobStoredName]).
         * Without an answer to store (the job's own row is not loaded) Add stays off, and so it does when the job's tracker,
         * which numbers it, could not be read. While that has not come, as on a phone without a signal that never had it, the
         * form opens: it says so, gives no number and holds Save ([VariationEditorUi.trackerUnread]).
         */
        fun canAdd(page: VariationsPage): Boolean = page.allowed && page.jobStoredName != null && page.trackerUnread != NotRead.FAILED
    }
}
