package us.projectplanner.android.ui.materials

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.CatalogueEditing
import us.projectplanner.android.data.CatalogueItemInput
import us.projectplanner.android.data.CatalogueSave
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.materialOrderUnitDetails
import us.projectplanner.android.rulebook.materialOrderUnits
import us.projectplanner.android.rulebook.text

/** One order unit button: `MATERIAL_ORDER_UNITS` with its `MATERIAL_ORDER_UNIT_DETAILS` label, hint and measures. */
data class UnitOption(val unit: String, val label: String, val hint: String?, val measures: List<String>)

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
) {
    val unit: UnitOption? get() = units?.firstOrNull { it.unit == input.orderUnit }
}

/** What the catalogue tells the person after a write (iOS alerts). */
sealed interface CatalogueAlert {
    /** iOS "Could not save material" with the reason. */
    data class SaveFailed(val message: String) : CatalogueAlert

    /** iOS "Could not delete material" with the reason. */
    data class DeleteFailed(val message: String) : CatalogueAlert

    /** No rulebook answer: "Couldn't load the rules — try again", Try again repeats the action. */
    data class RulesUnavailable(val retry: () -> Unit) : CatalogueAlert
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
) {
    private val _editor = MutableStateFlow<CatalogueEditorUi?>(null)
    /** Non-null while the editor sheet is open. */
    val editor: StateFlow<CatalogueEditorUi?> = _editor

    private val _alert = MutableStateFlow<CatalogueAlert?>(null)
    val alert: StateFlow<CatalogueAlert?> = _alert

    private val _confirmRemove = MutableStateFlow(false)
    /** iOS "Remove from catalogue?" (Remove / Cancel) is showing. */
    val confirmRemove: StateFlow<Boolean> = _confirmRemove

    private val _removing = MutableStateFlow(false)
    /** A remove is on its way. */
    val removing: StateFlow<Boolean> = _removing

    /** "Add item": an empty New material sheet (iOS `MaterialQuantityDraft.newLine`: Each, nothing in one). */
    fun openNew() = open(null, CatalogueItemInput())

    /** Detail › "Edit": the sheet filled with the item as stored ([input] from [catalogueItemInput]). */
    fun openEdit(id: String, input: CatalogueItemInput) = open(id, input)

    private fun open(id: String?, input: CatalogueItemInput) {
        _editor.value = CatalogueEditorUi(id, input, opened = null, units = emptyList(), busy = true)
        scope.launch {
            val units = units()
            val fitted = units?.let { fit(input, it) } ?: input
            _editor.value = CatalogueEditorUi(id, fitted, opened = if (id != null) fitted else null, units = units)
        }
    }

    /** Try again after the units did not load. */
    fun retryUnits() {
        val current = _editor.value ?: return
        open(current.editingId, current.opened ?: current.input)
    }

    /** A text field changed (name, category, brand, code, what's in one, size). */
    fun change(input: CatalogueItemInput) = _editor.update { it?.copy(input = input) }

    /** An order unit button: the measure kept only when the new unit offers it (iOS `fitMeasureToUnit`). */
    fun selectUnit(unit: String) = _editor.update { ui ->
        val units = ui?.units ?: return@update ui
        ui.copy(input = fit(ui.input.copy(orderUnit = unit), units))
    }

    fun selectMeasure(measure: String) = _editor.update { it?.copy(input = it.input.copy(contentMeasure = measure)) }

    /** Cancel: closes the sheet, nothing saved. */
    fun cancel() {
        if (_editor.value?.busy == true) return
        _editor.value = null
    }

    /** Save (greyed out while the name is blank, as iOS). */
    fun save() {
        val ui = _editor.value ?: return
        if (ui.busy || ui.input.name.isBlank()) return
        _editor.value = ui.copy(busy = true, contentError = null)
        scope.launch {
            val result = if (ui.editingId == null) editing.create(session, ui.input)
            else editing.update(session, ui.editingId, ui.input, ui.opened ?: ui.input)
            _editor.update { it?.copy(busy = false) }
            when (result) {
                CatalogueSave.Saved, CatalogueSave.NothingToSave, CatalogueSave.PendingSync -> _editor.value = null
                is CatalogueSave.Invalid -> _editor.update { it?.copy(contentError = result.message) }
                CatalogueSave.RulesUnavailable -> _alert.value = CatalogueAlert.RulesUnavailable(::save)
                is CatalogueSave.OnlineOnly -> _alert.value = CatalogueAlert.SaveFailed(result.message)
                CatalogueSave.NotAllowed -> _alert.value = CatalogueAlert.SaveFailed("")
                is CatalogueSave.Failed -> _alert.value = CatalogueAlert.SaveFailed(result.message)
            }
        }
    }

    /** Detail › "Remove from catalogue": asks first. */
    fun askRemove() {
        _confirmRemove.value = true
    }

    fun cancelRemove() {
        _confirmRemove.value = false
    }

    /** "Remove": deletes the item; [onRemoved] closes the detail page (iOS `selectedItem = nil`). */
    fun remove(id: String, onRemoved: () -> Unit) {
        _confirmRemove.value = false
        if (_removing.value) return
        _removing.value = true
        scope.launch {
            val result = editing.delete(session, id)
            _removing.value = false
            when (result) {
                CatalogueSave.Saved, CatalogueSave.NothingToSave, CatalogueSave.PendingSync -> onRemoved()
                CatalogueSave.RulesUnavailable -> _alert.value = CatalogueAlert.RulesUnavailable { remove(id, onRemoved) }
                is CatalogueSave.OnlineOnly -> _alert.value = CatalogueAlert.DeleteFailed(result.message)
                is CatalogueSave.Invalid -> _alert.value = CatalogueAlert.DeleteFailed(result.message)
                CatalogueSave.NotAllowed -> _alert.value = CatalogueAlert.DeleteFailed("")
                is CatalogueSave.Failed -> _alert.value = CatalogueAlert.DeleteFailed(result.message)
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
        alert.retry()
    }

    private suspend fun units(): List<UnitOption>? {
        val units = engine.materialOrderUnits() ?: return null
        val details = engine.materialOrderUnitDetails() ?: return null
        return units.map { unit ->
            val detail = details[unit] as? JsonObject
            UnitOption(
                unit = unit,
                label = detail?.text("label") ?: unit,
                hint = detail?.text("hint"),
                measures = (detail?.get("measures") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty(),
            )
        }
    }

    companion object {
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
