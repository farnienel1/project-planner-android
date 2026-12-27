package us.projectplanner.android.ui.materials

import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.ReadState
import us.projectplanner.android.data.fromServer
import us.projectplanner.android.rulebook.materialCategoryChips
import us.projectplanner.android.ui.components.ServerWaitState
import us.projectplanner.android.ui.components.followServerAnswer
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import us.projectplanner.android.ui.files.FilledFor
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.data.CatalogueEditing
import us.projectplanner.android.data.CatalogueItemInput
import us.projectplanner.android.data.CatalogueSave
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.constantText
import us.projectplanner.android.rulebook.materialOrderUnitDetails
import us.projectplanner.android.rulebook.materialOrderUnits
import us.projectplanner.android.rulebook.text

/**
 * One order unit button: `MATERIAL_ORDER_UNITS` with its `MATERIAL_ORDER_UNIT_DETAILS` label, hint and measures, and
 * whether its quantity may have a decimal point ([decimalQuantity]: the quantity's keyboard, as iOS; the rulebook checks
 * the quantity itself).
 */
data class UnitOption(val unit: String, val label: String, val hint: String?, val measures: List<String>, val decimalQuantity: Boolean = false)

/**
 * The order units in the rulebook's order (`MATERIAL_ORDER_UNITS`) with their `MATERIAL_ORDER_UNIT_DETAILS` label, hint
 * and measures, for the catalogue editor and Add material. Null without an answer.
 */
internal suspend fun materialUnitOptions(engine: RulebookEngine): List<UnitOption>? {
    val units = engine.materialOrderUnits() ?: return null
    val details = engine.materialOrderUnitDetails() ?: return null
    return units.map { unit ->
        val detail = details[unit] as? JsonObject
        UnitOption(
            unit = unit,
            label = detail?.text("label") ?: unit,
            hint = detail?.text("hint"),
            measures = (detail?.get("measures") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty(),
            decimalQuantity = (detail?.get("decimalQuantity") as? JsonPrimitive)?.booleanOrNull == true,
        )
    }
}

/** The editor sheet (iOS `MaterialCatalogueEditorSheet`): New material, or Edit material for [editingId]. */
data class CatalogueEditorUi(
    val editingId: String?,
    val input: CatalogueItemInput,
    /** The item as the sheet opened it (Edit only): "What's in one" is checked only when it changed. */
    val opened: CatalogueItemInput?,
    /** Null: the rulebook gave no units ("Couldn't load the rules — try again" with Try again). */
    val units: List<UnitOption>?,
    /** `materialContentError`'s sentence after a Save, shown in red under "What's in one". */
    val contentError: String? = null,
    /** A save is on its way: Save is greyed out. */
    val busy: Boolean = false,
    /** Saved on this phone, waiting for the server (known issue #128): the sheet stays, Save greyed out, Cancel closes it. */
    val serverWait: ServerWaitState? = null,
    /** "Category suggestions" (`materialCategoryChips`): the categories already used that fit what is typed. */
    val categoryChips: List<String> = emptyList(),
) {
    val unit: UnitOption? get() = units?.firstOrNull { it.unit == input.orderUnit }

    /** A save is on its way, or waiting for the server: not the units alone still being read, when [units] is empty. */
    val saving: Boolean get() = busy && units?.isEmpty() != true || serverWait != null

    /** Save is greyed out while the name is blank, without the units, or while a save is on its way or waiting. */
    val saveEnabled: Boolean get() = !busy && serverWait == null && input.name.isNotBlank() && units != null
}

/** What the catalogue tells the person after a write (iOS alerts). */
sealed interface CatalogueAlert {
    /** iOS "Could not save material" with the reason; [item] names it once its sheet has closed. */
    data class SaveFailed(val message: String, val item: String? = null) : CatalogueAlert

    /** iOS "Could not delete material" with the reason. */
    data class DeleteFailed(val message: String) : CatalogueAlert

    /** iOS "Duplicate material" (Cancel / Add anyway): [message] is `materialCatalogueDuplicateMessage`. */
    data class Duplicate(val message: String) : CatalogueAlert

    /**
     * No rulebook answer: "Couldn't load the rules — try again". Try again repeats the action; [retry] null (the sheet that
     * asked has closed, nothing to repeat) shows the words and the [item] with OK only.
     */
    data class RulesUnavailable(val retry: (() -> Unit)?, val item: String? = null) : CatalogueAlert
}

/**
 * The catalogue's editor sheet and Remove (iOS `MaterialCatalogueRootView`'s sheets, `MaterialCatalogueEditorSheet`,
 * `MaterialCatalogueDetailView`). It keeps what is typed and passes it to [CatalogueEditing]; every rule (who may, what
 * is in one, the stored fields, online only) is the rulebook's, asked there. The units and their words are the
 * rulebook's `MATERIAL_ORDER_UNITS` / `MATERIAL_ORDER_UNIT_DETAILS`.
 *
 * Unlike iOS, whose sheet closes as Save is tapped and reports a failure afterwards, the sheet stays open until the save
 * has answered, so a refusal leaves what was typed in place (known issue #68).
 */
class CatalogueEditorController(
    private val engine: RulebookEngine,
    private val editing: CatalogueEditing,
    private val scope: CoroutineScope,
    private val session: Session,
    /** The item whose page this is; null on the list. */
    record: String? = null,
) {
    private val _editor = MutableStateFlow<CatalogueEditorUi?>(null)
    /** Non-null while the editor sheet is open. */
    val editor: StateFlow<CatalogueEditorUi?> = _editor

    /** Counts sheets opened and closed, so a late server answer is shown only on the sheet that saved (known issue #128). */
    private var sheet = 0

    private val _alert = MutableStateFlow<CatalogueAlert?>(null)
    val alert: StateFlow<CatalogueAlert?> = _alert

    /** The item last saved or removed: what an alert that does not name it is about. */
    private var changing: String? = null

    /** What was not saved or removed, for the app to say once the page has closed ([us.projectplanner.android.ui.nav.SaysWhatFailed]). */
    val failed: Flow<LateReason?> = combine(_alert, _editor) { alert, sheet -> alert?.late() ?: sheet?.contentError?.let { LateReason.Words(it, changing) } }

    /** The alert, until its OK. Not "Duplicate material", which was asked and not answered. */
    val unread: Flow<LateReason?> = _alert.map { alert -> alert.takeIf { it !is CatalogueAlert.Duplicate }?.late() }

    /** [failed] is said over the app instead. */
    fun failedTold() {
        if (_alert.value != null) _alert.value = null else _editor.update { it?.copy(contentError = null) }
    }

    private fun CatalogueAlert.late(): LateReason = when (this) {
        is CatalogueAlert.SaveFailed -> LateReason.Words(message, item ?: changing)
        is CatalogueAlert.DeleteFailed -> LateReason.Words(message, changing)
        is CatalogueAlert.Duplicate -> LateReason.Words(message, changing)
        is CatalogueAlert.RulesUnavailable -> LateReason.NoRules(item ?: changing)
    }

    private val _confirmRemove = MutableStateFlow(false)
    /** iOS "Remove from catalogue?" (Remove / Cancel) is showing. */
    val confirmRemove: StateFlow<Boolean> = _confirmRemove

    private val _removing = MutableStateFlow(false)
    /** A remove is on its way. */
    val removing: StateFlow<Boolean> = _removing

    private val _removed = MutableStateFlow(false)
    /**
     * The item was removed: the detail page closes (iOS `selectedItem = nil`). A state, not a callback, so the
     * controller (kept by the view model) never holds the screen.
     */
    val removed: StateFlow<Boolean> = _removed

    /** The catalogue as last read ([setCatalogue]): a new item is saved against it, and its categories are suggested. */
    private var catalogue: ReadState<List<JsonObject>> = ReadState.Loading
    private var chips: Job? = null

    /** The catalogue's items (`parseMaterialCatalogueDocument` rows), given again whenever they change. */
    fun setCatalogue(state: ReadState<List<JsonObject>>) {
        catalogue = state
        suggestCategories()
    }

    /** iOS `categorySuggestions`, the rulebook's `materialCategoryChips`; no answer shows none. */
    private fun suggestCategories() {
        chips?.cancel()
        val typed = _editor.value?.input?.category ?: return
        val used = (catalogue as? ReadState.Ready)?.value.orEmpty().mapNotNull { it.text("category") }
        chips = scope.launch {
            val shown = engine.materialCategoryChips(used, typed).orEmpty()
            _editor.update { it?.copy(categoryChips = shown) }
        }
    }

    /**
     * "Add item": an empty New material sheet (iOS `MaterialQuantityDraft.newLine`: Each, nothing in one; iOS shows and
     * saves the unit's first measure when none is picked, so the first measure is picked here).
     */
    fun openNew() = open(null, CatalogueItemInput(), fitNew = true)

    /**
     * Detail › "Edit": the sheet filled with the item exactly as stored ([input] from [catalogueItemInput]), never fitted
     * to its unit (iOS `onAppear`: `quantityDraft = originalQuantity = item.effectiveQuantityModel`). A stored Drum
     * holding "100 pcs" stays as stored on a rename; changing what is in one asks `materialContentError`.
     */
    fun openEdit(id: String, input: CatalogueItemInput) = open(id, input, fitNew = false)

    /** [input] is the item as stored (or an empty new one), [typed] what the fields show: the same, but on [retryUnits]. */
    private fun open(id: String?, input: CatalogueItemInput, fitNew: Boolean, typed: CatalogueItemInput = input) {
        sheet++
        val stored = if (id != null) input else null
        _editor.value = CatalogueEditorUi(id, typed, opened = stored, units = emptyList(), busy = true)
        val mine = sheet
        scope.launch {
            val units = units()
            // Cancelled, or another opened, while the units were read.
            if (sheet != mine) return@launch
            // The fields can be typed in while the units are read: what was typed is kept, never the item as opened.
            _editor.update { ui ->
                val now = ui?.input ?: return@update null
                CatalogueEditorUi(id, if (fitNew && units != null) fit(now, units) else now, opened = stored, units = units)
            }
            suggestCategories()
        }
    }

    private val filledFor = FilledFor.of(session, record)

    /** The sheet as the page keeps it for when Android closes the app: [opened] is the item as the sheet opened it. */
    @Serializable
    private data class Filled(val of: FilledFor, val id: String?, val opened: CatalogueItemInput?, val typed: CatalogueItemInput)

    /** The open sheet for `KeepFilledForm`; null while none is, and while it is being saved. */
    fun filled(): String? = _editor.value?.takeUnless { it.saving }?.let { Filled(filledFor, it.editingId, it.opened, it.input).asFilled() }

    /** [filled] back after Android closed the app; a sheet already open stays. */
    fun reopen(filled: String) {
        val before = readFilled<Filled>(filled)?.takeIf { it.of == filledFor } ?: return
        if (_editor.value == null) open(before.id, before.opened ?: before.typed, fitNew = before.id == null, typed = before.typed)
    }

    /** Try again after the units did not load, with what was typed kept. */
    fun retryUnits() {
        val current = _editor.value ?: return
        open(current.editingId, current.opened ?: current.input, fitNew = current.editingId == null, typed = current.input)
    }

    /** A text field changed (name, category, brand, code, what's in one, size). */
    fun change(input: CatalogueItemInput) {
        val before = _editor.value?.input?.category
        // Why the last save was refused goes once it is being put right.
        _editor.update { it?.copy(input = input, contentError = null) }
        if (before != input.category) suggestCategories()
    }

    /** An order unit button: the measure kept only when the new unit offers it (iOS `fitMeasureToUnit`). */
    fun selectUnit(unit: String) = _editor.update { ui ->
        val units = ui?.units ?: return@update ui
        ui.copy(input = fit(ui.input.copy(orderUnit = unit), units), contentError = null)
    }

    fun selectMeasure(measure: String) = _editor.update { it?.copy(input = it.input.copy(contentMeasure = measure), contentError = null) }

    /**
     * Cancel and back: closes the sheet, also while a save is on its way, which carries on (iOS's Cancel is never greyed
     * out; owner decision 17 Nov: a save never sticks on "Saving…"). A late refusal still says so. "Duplicate material" goes
     * with its sheet: "Add anyway" would have nothing to add.
     */
    fun cancel() {
        if (_alert.value is CatalogueAlert.Duplicate) _alert.value = null
        sheet++
        _editor.value = null
    }

    /** Save (greyed out while the name is blank, as iOS). */
    fun save() = save(addAnyway = false)

    /** "Duplicate material" › "Add anyway". */
    fun addAnyway() {
        _alert.value = null
        save(addAnyway = true)
    }

    private fun save(addAnyway: Boolean) {
        val ui = _editor.value ?: return
        // [serverWait]: the save has gone and the server has not answered; another would add the item twice.
        if (!ui.saveEnabled) return
        _editor.value = ui.copy(busy = true, contentError = null)
        val mine = sheet
        scope.launch {
            // Once started, the save finishes even if the sheet and its page close (Cancel, then Back) meanwhile.
            val result = withContext(NonCancellable) {
                if (ui.editingId == null) editing.create(session, ui.input, catalogue.fromServer(), addAnyway)
                else editing.update(session, ui.editingId, ui.input, ui.opened ?: ui.input)
            }
            if (sheet != mine) return@launch showClosedLate(result, item = ui.input.name.trim())
            _editor.update { it?.copy(busy = false) }
            showSave(result, mine, item = ui.input.name.trim())
        }
    }

    /** [mine] is the sheet that saved [item]: a late answer changes only that sheet, never one opened since. */
    private suspend fun showSave(result: CatalogueSave, mine: Int, item: String) {
        changing = item
        // iOS `EditMaterialView` / `MaterialsCatalogueFlow`: `Feedback.saved(true)` / `saved(false)`.
        Feedback.saved(FeedbackOutcomes.catalogue(result))
        when (result) {
            is CatalogueSave.WaitingForServer -> {
                // Owner decision 17 Nov: stay on the sheet with the amber note, red after about 90 s.
                _editor.update { it?.copy(serverWait = ServerWaitState.WAITING) }
                val late = followServerAnswer(result.confirmation) {
                    if (sheet == mine) _editor.update { it?.copy(serverWait = ServerWaitState.NOT_CONFIRMED) }
                }
                // The waiting sheet is still open: not cancelled, and no other sheet opened since.
                val stillOpen = sheet == mine && _editor.value != null
                if (stillOpen) _editor.update { it?.copy(serverWait = null) }
                if (stillOpen) showSave(late, mine, item) else showClosedLate(late, item)
            }
            CatalogueSave.Saved, CatalogueSave.NothingToSave, CatalogueSave.PendingSync -> _editor.value = null
            is CatalogueSave.Invalid -> _editor.update { it?.copy(contentError = result.message) }
            is CatalogueSave.Duplicate -> _alert.value = CatalogueAlert.Duplicate(result.message)
            CatalogueSave.RulesUnavailable -> _alert.value = CatalogueAlert.RulesUnavailable(::save)
            is CatalogueSave.OnlineOnly -> _alert.value = CatalogueAlert.SaveFailed(result.message)
            CatalogueSave.NotAllowed -> notAllowed(::save) { CatalogueAlert.SaveFailed(it) }
            is CatalogueSave.Failed -> _alert.value = CatalogueAlert.SaveFailed(result.message)
        }
    }

    /**
     * A late answer for a sheet closed meanwhile (known issue #128): anything that is not saved still says so in an
     * alert (with its refusal feedback), as Organisation settings show a late refusal. A late save needs nothing, no
     * feedback either: the person has left the sheet, and iOS, whose sheet closes on Save, plays nothing later. There is
     * no sheet to retry from, so the alert names the [item] and has OK only.
     */
    private suspend fun showClosedLate(answer: CatalogueSave, item: String) {
        val late = if (answer is CatalogueSave.WaitingForServer) followServerAnswer(answer.confirmation) {} else answer
        // What to show after the refusal feedback; a late save returns before any.
        val show: suspend () -> Unit = when (late) {
            CatalogueSave.Saved, CatalogueSave.NothingToSave, CatalogueSave.PendingSync -> return
            is CatalogueSave.Invalid -> { { _alert.value = CatalogueAlert.SaveFailed(late.message, item) } }
            is CatalogueSave.Duplicate -> { { _alert.value = CatalogueAlert.SaveFailed(late.message, item) } }
            is CatalogueSave.OnlineOnly -> { { _alert.value = CatalogueAlert.SaveFailed(late.message, item) } }
            is CatalogueSave.Failed -> { { _alert.value = CatalogueAlert.SaveFailed(late.message, item) } }
            CatalogueSave.RulesUnavailable -> { { _alert.value = CatalogueAlert.RulesUnavailable(retry = null, item) } }
            CatalogueSave.NotAllowed -> { { notAllowed(retry = null, item) { CatalogueAlert.SaveFailed(it, item) } } }
            // Never a second wait: listed so every answer has one.
            is CatalogueSave.WaitingForServer -> { {} }
        }
        Feedback.saved(FeedbackOutcomes.catalogue(late))
        show()
    }

    /** Detail › "Remove from catalogue": asks first. */
    fun askRemove() {
        _confirmRemove.value = true
    }

    fun cancelRemove() {
        _confirmRemove.value = false
    }

    /** "Remove": deletes the item; once deleted, [removed] turns true and the detail page closes. */
    fun remove(id: String) {
        _confirmRemove.value = false
        if (_removing.value) return
        _removing.value = true
        scope.launch {
            // Once started, the remove finishes even if the page goes meanwhile.
            val result = withContext(NonCancellable) { editing.delete(session, id) }
            changing = (catalogue as? ReadState.Ready)?.value?.firstOrNull { it.text("id") == id }?.text("name")
            _removing.value = false
            Feedback.saved(FeedbackOutcomes.catalogue(result))
            when (result) {
                CatalogueSave.Saved, CatalogueSave.NothingToSave, CatalogueSave.PendingSync -> _removed.value = true
                CatalogueSave.RulesUnavailable -> _alert.value = CatalogueAlert.RulesUnavailable({ remove(id) })
                is CatalogueSave.OnlineOnly -> _alert.value = CatalogueAlert.DeleteFailed(result.message)
                is CatalogueSave.Invalid -> _alert.value = CatalogueAlert.DeleteFailed(result.message)
                is CatalogueSave.Duplicate -> _alert.value = CatalogueAlert.DeleteFailed(result.message)
                CatalogueSave.NotAllowed -> notAllowed({ remove(id) }) { CatalogueAlert.DeleteFailed(it) }
                is CatalogueSave.Failed -> _alert.value = CatalogueAlert.DeleteFailed(result.message)
                // A delete is a transaction, never waiting for the server; listed so every answer has one.
                is CatalogueSave.WaitingForServer -> _removed.value = true
            }
        }
    }

    fun dismissAlert() {
        _alert.value = null
    }

    /** Try again on "Couldn't load the rules — try again": closes the alert and repeats the action. */
    fun retryAlert() {
        val alert = _alert.value as? CatalogueAlert.RulesUnavailable ?: return
        _alert.value = null
        alert.retry?.invoke()
    }

    /**
     * `canManageMaterialCatalogue` said no between opening and saving: the alert says why in the rulebook's words
     * (`OFFLINE_SYNC_RESULT_DETAIL_PERMISSION`, "you no longer have permission"); without an answer, "Couldn't load the
     * rules — try again" with Try again ([retry]).
     */
    private suspend fun notAllowed(retry: (() -> Unit)?, item: String? = null, alert: (String) -> CatalogueAlert) {
        // Also once the page's model has gone: the app says it then.
        val words = withContext(NonCancellable) { engine.constantText(PERMISSION_MESSAGE) }
        _alert.value = if (words != null) alert(words) else CatalogueAlert.RulesUnavailable(retry, item)
    }

    private suspend fun units(): List<UnitOption>? = materialUnitOptions(engine)

    companion object {
        /** The rulebook's words for a change refused because the person may no longer make it. */
        const val PERMISSION_MESSAGE = "OFFLINE_SYNC_RESULT_DETAIL_PERMISSION"

        /**
         * The measure as iOS `MaterialQuantityDraft.fitMeasureToUnit` keeps it: nothing in one when the unit offers no
         * measure; the first offered measure when none is picked or the picked one is not offered.
         */
        internal fun fit(input: CatalogueItemInput, units: List<UnitOption>): CatalogueItemInput {
            val offered = units.firstOrNull { it.unit == input.orderUnit }?.measures.orEmpty()
            return when {
                offered.isEmpty() -> input.copy(contentAmount = "", contentMeasure = null)
                input.contentMeasure == null || input.contentMeasure !in offered -> input.copy(contentMeasure = offered.first())
                else -> input
            }
        }
    }
}

/**
 * The editor's fields for a stored item (a `parseMaterialCatalogueDocument` row), as iOS fills the sheet: brand as stored
 * (`materialBrandStored`, which the reader applied), code and size or blank, category, the order unit and what is in one
 * as the reader's quantity model gives them (the amount as the rulebook printed it).
 */
fun catalogueItemInput(row: JsonObject): CatalogueItemInput = CatalogueItemInput(
    name = row.text("name").orEmpty(),
    category = row.text("category").orEmpty(),
    brand = row.text("brand").orEmpty(),
    productCode = row.text("productCode").orEmpty(),
    orderUnit = row.text("orderUnit") ?: "Each",
    contentAmount = (row["contentAmount"] as? JsonPrimitive)?.takeUnless { it.isString || it.content == "null" }?.content.orEmpty(),
    contentMeasure = row.text("contentMeasure"),
    size = row.text("size").orEmpty(),
)
