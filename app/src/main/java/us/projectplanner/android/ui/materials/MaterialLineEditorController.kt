package us.projectplanner.android.ui.materials

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.MaterialLineEditing
import us.projectplanner.android.data.MaterialLineInput
import us.projectplanner.android.data.MaterialLineSave
import us.projectplanner.android.data.MaterialSuggestion
import us.projectplanner.android.data.MaterialSuggestionPool
import us.projectplanner.android.data.MaterialSuggestions
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.ReadState
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.fromServer
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.constantText
import us.projectplanner.android.rulebook.materialCategoryChips
import us.projectplanner.android.rulebook.materialNoDateText
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.ServerWaitState
import us.projectplanner.android.ui.components.followServerAnswer
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import us.projectplanner.android.ui.files.FilledFor
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled

/**
 * What Add material / Edit material holds while the person types (iOS `MaterialsAddWithCatalogueSheet`'s `@State`):
 * the search text, the matched catalogue item, the item details, the quantity and unit as typed, the day and the notes.
 */
@Serializable
data class MaterialLineForm(
    /** The day needed; empty for a stored line that has none, which is saved without one unless a day is picked. */
    val dayKey: String,
    /** The MATERIAL search field (iOS `query`). */
    val query: String = "",
    /** The catalogue item matched (iOS `selectedCatalogue`); only a catalogue prediction is ever matched. */
    val selected: MaterialSuggestion? = null,
    /** iOS `prefersCustomEntry`: the predictions are hidden after "Use … as custom item" or a past material. */
    val prefersCustom: Boolean = false,
    /** iOS `editMatchedLineItemDetails`: the ⚙ on the matched card shows the item details to change on this line. */
    val editMatched: Boolean = false,
    val name: String = "",
    val category: String = "Other",
    val brand: String = "",
    val productCode: String = "",
    val size: String = "",
    val websiteURL: String = "",
    val notes: String = "",
    val quantity: String = "1",
    val orderUnit: String = "Each",
    val contentAmount: String = "",
    val contentMeasure: String? = null,
) {
    /** iOS `resolvedName`: the matched item's name, else the item name typed. */
    val resolvedName: String get() = selected?.name ?: name.trim()

    /**
     * Save is greyed out without a name or a quantity (iOS `canSave`). Whether the quantity may be saved is the
     * rulebook's `materialQuantityError`, asked on Save (iOS also greys out a quantity of 0 in Swift; here the rulebook
     * says why instead).
     */
    val canSave: Boolean get() = resolvedName.isNotEmpty() && quantity.isNotBlank()

    /** iOS: the predictions show while nothing is matched, something is typed and no custom entry was chosen. */
    val showsSuggestions: Boolean get() = selected == null && query.isNotBlank() && !prefersCustom

    /** iOS: ITEM DETAILS shows with nothing matched, or after the matched card's ⚙. */
    val showsDetails: Boolean get() = selected == null || editMatched

    /**
     * The line to save, as iOS `save()` resolves its fields: with a matched item its name, category, brand, code and
     * size (the typed ones instead after ⚙, each falling back to the item's when left blank); with none, what was typed
     * (category "Other" when blank). Notes as typed; blank texts are left out. Form plumbing only: what is stored is
     * `materialLineFields`' answer.
     */
    fun input(status: String): MaterialLineInput {
        val item = selected
        val override = item != null && editMatched
        val brand = brand.trim()
        val code = productCode.trim()
        val size = size.trim()
        val itemBrand = item?.brand?.ifEmpty { null }
        return MaterialLineInput(
            name = resolvedName,
            dayKey = dayKey,
            quantity = quantity,
            orderUnit = orderUnit,
            contentAmount = contentAmount,
            contentMeasure = contentMeasure,
            catalogueItemId = item?.catalogueItemId,
            brand = if (override) brand.ifEmpty { null } ?: itemBrand else itemBrand ?: brand.ifEmpty { null },
            productCode = if (override) code.ifEmpty { null } ?: item?.productCode else item?.productCode ?: code.ifEmpty { null },
            size = if (override) size.ifEmpty { null } ?: item?.size else item?.size ?: size.ifEmpty { null },
            category = if (item != null && !editMatched) item.category?.trim()?.ifEmpty { null } ?: OTHER
            else category.trim().ifEmpty { OTHER },
            websiteURL = websiteURL.trim().ifEmpty { null },
            notes = notes.ifEmpty { null },
            status = status,
        )
    }

    companion object {
        /** iOS's category for none ("Other"); the reader's word for it too (`parseMaterialCatalogueDocument`). */
        const val OTHER = "Other"
    }
}

/** A stored line as Edit material opens it: the line as read, and its stored editor. */
@Serializable
data class MaterialLineOpened(
    val id: String,
    val input: MaterialLineInput,
    val editedBy: String?,
    val editedByUserId: String?,
)

/** The sheet (iOS `MaterialsAddWithCatalogueSheet`): Add material, or Edit material for [opened]. */
data class MaterialLineEditorUi(
    val opened: MaterialLineOpened?,
    val form: MaterialLineForm,
    /** Null: the rulebook gave no units ("Couldn't load the rules — try again" with Try again). */
    val units: List<UnitOption>?,
    /** The predictions for the search text, best first. */
    val suggestions: List<MaterialSuggestion> = emptyList(),
    /** The predictions had no rulebook answer: "Couldn't load the rules — try again" where they would be. */
    val suggestionsUnavailable: Boolean = false,
    /** The catalogue was not read ([NotRead]): nothing found in it is not "No items match". */
    val catalogueUnread: NotRead? = null,
    /** Offline: the rulebook's `OFFLINE_ONLINE_ONLY_MESSAGE`, and Save is greyed out (iOS `OfflinePolicy.isEnabled`). */
    val blocked: String? = null,
    /** A save is on its way: Save is greyed out. */
    val busy: Boolean = false,
    /** Saved on this phone, waiting for the server (known issue #128): the sheet stays, Save greyed out. */
    val serverWait: ServerWaitState? = null,
    /** The categories already used that fit what is typed (`materialCategoryChips`), under Category. */
    val categoryChips: List<String> = emptyList(),
    /** An item was picked with no units to fit it to (still being read, or not answered): it is fitted once they are here. */
    val pickedUnfitted: Boolean = false,
    /** "No date" (`MATERIAL_NO_DATE_TEXT`), in place of the day of a stored line that has none; empty for every other. */
    val noDateText: String = "",
) {
    val unit: UnitOption? get() = units?.firstOrNull { it.unit == form.orderUnit }

    /** A save is on its way, or waiting for the server: not the units alone still being read, when [units] is empty. */
    val saving: Boolean get() = busy && units?.isEmpty() != true || serverWait != null
    val saveEnabled: Boolean get() = form.canSave && !busy && serverWait == null && blocked == null && units != null
}

/** What the materials page tells the person after a write (iOS alerts). */
sealed interface MaterialLineAlert {
    /** iOS "Could not save" with the reason; [item] names the material once its sheet has closed. */
    data class SaveFailed(val message: String, val item: String? = null) : MaterialLineAlert

    /** iOS "Could Not Delete Material" with the reason; [item] names the line, as several may be on their way at once. */
    data class DeleteFailed(val message: String, val item: String) : MaterialLineAlert

    /** iOS "Duplicate material" (Cancel / Add anyway): [message] is `materialCatalogueDuplicateMessage`. */
    data class Duplicate(val message: String) : MaterialLineAlert

    /**
     * No rulebook answer: "Couldn't load the rules — try again". Try again repeats the action; [retry] null (the sheet that
     * asked has closed, nothing to repeat) shows the words and the [item] with OK only.
     */
    data class RulesUnavailable(val retry: (() -> Unit)?, val item: String? = null) : MaterialLineAlert
}

/**
 * Add material, Edit material and a line's Delete (iOS `MaterialsAddWithCatalogueSheet`, `AdminManagerMaterialsView` /
 * `OperativeMaterialsPanel` `deleteMaterial`). It keeps what is typed and passes it to [MaterialLineEditing]; every
 * rule (online only, the quantity and content checks, the stored fields) is the rulebook's, asked there. The predictions
 * are [MaterialSuggestions]' (`materialIdentityKey`, `rankMaterialRecords`), the units the rulebook's
 * `MATERIAL_ORDER_UNITS` / `MATERIAL_ORDER_UNIT_DETAILS`.
 *
 * Unlike iOS, whose sheet closes when the server answers too, a refusal keeps the sheet and what was typed (as iOS),
 * and a save waiting longer than 15 s stays on the sheet with the waiting note (known issue #128).
 */
class MaterialLineEditorController(
    private val engine: RulebookEngine,
    private val editing: MaterialLineEditing,
    private val suggestions: MaterialSuggestions,
    private val scope: CoroutineScope,
    private val session: Session,
    private val jobId: String,
    /** A line was saved for this day (iOS posts `reloadMaterials` with it): the page goes to it. */
    private val onSaved: (String) -> Unit = {},
    /** The collection of the job, `projects` or `smallWorks`, for whose managers are told; null when not known. */
    private val jobKind: String? = null,
    /** Somebody pressed Try again ([us.projectplanner.android.data.PlannedListener.retryAsks]). */
    asked: Flow<Unit>? = null,
) {
    private val _editor = MutableStateFlow<MaterialLineEditorUi?>(null)
    /** Non-null while the sheet is open. */
    val editor: StateFlow<MaterialLineEditorUi?> = _editor

    private val _alert = MutableStateFlow<MaterialLineAlert?>(null)
    val alert: StateFlow<MaterialLineAlert?> = _alert

    /** The material last saved: what an alert of a sheet that is still open is about, which does not name it. */
    private var saving: String? = null

    /** What was not saved or deleted, for the app to say once the page has closed ([us.projectplanner.android.ui.nav.SaysWhatFailed]). */
    val failed: Flow<LateReason?> = _alert.map { it?.late() }

    /** [failed] until its OK. Not "Duplicate material", which was asked and not answered. */
    val unread: Flow<LateReason?> = _alert.map { alert -> alert.takeIf { it !is MaterialLineAlert.Duplicate }?.late() }

    private fun MaterialLineAlert.late(): LateReason = when (this) {
        is MaterialLineAlert.SaveFailed -> LateReason.Words(message, item ?: saving)
        is MaterialLineAlert.DeleteFailed -> LateReason.Words(message, item)
        is MaterialLineAlert.Duplicate -> LateReason.Words(message, saving)
        is MaterialLineAlert.RulesUnavailable -> LateReason.NoRules(item ?: saving)
    }

    private val _deleting = MutableStateFlow<Set<String>>(emptySet())
    /** The lines whose delete is on its way. */
    val deleting: StateFlow<Set<String>> = _deleting

    /** Counts sheets opened and closed, so a late answer is shown only on the sheet that saved (known issue #128). */
    private var sheet = 0

    /** The predictions' pool as last given ([setPool]); null without a rulebook answer. */
    private var pool: MaterialSuggestionPool? = MaterialSuggestionPool.Empty
    private var catalogueUnread: NotRead? = null
    private var ranking: Job? = null

    init {
        // The suggestions had no answer: ranked again as typed (a pool with none is built again where it is made).
        if (asked != null) scope.launch { asked.collect { if (_editor.value?.suggestionsUnavailable == true) rank() } }
    }

    /** The catalogue as last read ([setCatalogue]): what a typed material is checked against and joins. */
    private var catalogue: ReadState<List<JsonObject>> = ReadState.Loading
    private var usedCategories: List<String> = emptyList()
    private var chips: Job? = null

    /** The catalogue's items, and every category the catalogue and the job's past lines use, given again as they change. */
    fun setCatalogue(state: ReadState<List<JsonObject>>, usedCategories: List<String>) {
        catalogue = state
        this.usedCategories = usedCategories
        suggestCategories()
    }

    /** iOS `categorySuggestions`, the rulebook's `materialCategoryChips`; no answer shows none. */
    private fun suggestCategories() {
        chips?.cancel()
        val typed = _editor.value?.form?.category ?: return
        val used = usedCategories
        chips = scope.launch {
            val shown = engine.materialCategoryChips(used, typed).orEmpty()
            _editor.update { it?.copy(categoryChips = shown) }
        }
    }
    private var watching: Job? = null

    /** Add (iOS "Add" / "Add material"): 1 Each, nothing in one, on the day shown (iOS `MaterialQuantityDraft.newLine`). */
    fun openNew(dayKey: String) = open(null, MaterialLineForm(dayKey = dayKey))

    /**
     * A line's card (iOS `editingMaterial = material`): the sheet filled with the line as stored. A line from the
     * catalogue is matched to its item once the catalogue is read, with its details open (iOS
     * `editMatchedLineItemDetails = true`); a line without one is a custom entry (iOS `prefersCustomEntry = true`).
     */
    fun openEdit(opened: MaterialLineOpened) {
        val line = opened.input
        open(
            opened,
            MaterialLineForm(
                dayKey = line.dayKey,
                query = line.name,
                name = line.name,
                category = line.category.trim().ifEmpty { MaterialLineForm.OTHER },
                brand = line.brand.orEmpty(),
                productCode = line.productCode.orEmpty(),
                size = line.size.orEmpty(),
                websiteURL = line.websiteURL.orEmpty(),
                notes = line.notes.orEmpty(),
                quantity = line.quantity,
                orderUnit = line.orderUnit,
                contentAmount = line.contentAmount,
                contentMeasure = line.contentMeasure,
                prefersCustom = line.catalogueItemId == null,
            ),
        )
    }

    private fun open(opened: MaterialLineOpened?, form: MaterialLineForm, pickedUnfitted: Boolean = false) {
        sheet++
        _editor.value = MaterialLineEditorUi(opened, form, units = emptyList(), busy = true, pickedUnfitted = pickedUnfitted)
        val mine = sheet
        watching?.cancel()
        watching = scope.launch {
            val noDate = if (form.dayKey.isEmpty()) engine.materialNoDateText() else ""
            // No answer to either is "Couldn't load the rules — try again" in the units' place, and Save waits for it.
            val units = if (noDate == null) null else materialUnitOptions(engine)
            // Another sheet was opened meanwhile: a late answer never puts this line's id under what is typed in that one.
            if (sheet != mine) return@launch
            // The fields can be typed in while the units are read: what was typed is kept, never the form as opened.
            _editor.update { ui ->
                ui ?: return@update null
                // A stored line keeps its unit and measure as stored; an item picked meanwhile is fitted as [pick] fits it,
                // also when it has the stored line's own unit and measure.
                val shown = if (units != null && (opened == null || ui.pickedUnfitted)) fit(ui.form, units) else ui.form
                MaterialLineEditorUi(opened, match(shown, opened), units = units, pickedUnfitted = ui.pickedUnfitted && units == null, noDateText = noDate.orEmpty())
            }
            rank()
            suggestCategories()
            // iOS greys Save out offline (`OfflinePolicy.isEnabled(.saveMaterialLine, isOnline:)`); asked again on each change.
            editing.connection.collect {
                val blocked = when (val b = editing.blocked()) {
                    null -> null
                    is MaterialLineSave.OnlineOnly -> b.message
                    else -> null
                }
                _editor.update { it?.copy(blocked = blocked) }
            }
        }
    }

    private val filledFor = FilledFor.of(session, jobId)

    /** The sheet as the job's page keeps it for when Android closes the app: [opened] is the line as the sheet opened it. */
    @Serializable
    private data class Filled(val of: FilledFor, val opened: MaterialLineOpened?, val form: MaterialLineForm, val pickedUnfitted: Boolean)

    /** The open sheet for `KeepFilledForm`; null while none is, and while it is being saved. */
    fun filled(): String? = _editor.value?.takeUnless { it.saving }?.let { Filled(filledFor, it.opened, it.form, it.pickedUnfitted).asFilled() }

    /** [filled] back after Android closed the app; a sheet already open stays. */
    fun reopen(filled: String) {
        val before = readFilled<Filled>(filled)?.takeIf { it.of == filledFor } ?: return
        if (_editor.value == null) open(before.opened, before.form, before.pickedUnfitted)
    }

    /** Try again after the units did not load. */
    fun retryUnits() {
        val current = _editor.value ?: return
        open(current.opened, current.form, current.pickedUnfitted)
    }

    /**
     * The predictions' pool (the catalogue and the job's past lines), given again whenever either changes. Null: no
     * rulebook answer. An opened catalogue line is matched to its item as soon as the item is there. [catalogueUnread]: the
     * catalogue is not in it, because it was not read.
     */
    fun setPool(pool: MaterialSuggestionPool?, catalogueUnread: NotRead? = null) {
        this.pool = pool
        this.catalogueUnread = catalogueUnread
        _editor.update { ui -> ui?.copy(form = match(ui.form, ui.opened)) }
        rank()
    }

    /** iOS edit `onAppear`: a line whose `catalogueItemId` is in the catalogue shows that item matched, details open. */
    private fun match(form: MaterialLineForm, opened: MaterialLineOpened?): MaterialLineForm {
        val id = opened?.input?.catalogueItemId ?: return form
        if (form.selected != null || form.prefersCustom || form.query != opened.input.name) return form
        val item = pool?.suggestions?.firstOrNull { it.fromCatalogue && it.catalogueItemId == id } ?: return form
        return form.copy(selected = item, prefersCustom = false, editMatched = true)
    }

    /** The search text changed (iOS `onChange(of: query)`): a cleared search shows the predictions again. */
    fun search(text: String) {
        _editor.update { ui -> ui?.copy(form = ui.form.copy(query = text, prefersCustom = if (text.isBlank()) false else ui.form.prefersCustom)) }
        rank()
    }

    private fun rank() {
        ranking?.cancel()
        val ui = _editor.value ?: return
        val query = ui.form.query
        val current = pool
        ranking = scope.launch {
            val ranked = if (current == null) null else suggestions.rank(query, current)
            _editor.update { it?.copy(suggestions = ranked.orEmpty(), suggestionsUnavailable = ranked == null, catalogueUnread = catalogueUnread) }
        }
    }

    /**
     * A prediction tapped (iOS `applySuggestion`): a catalogue item is matched; a past material fills the details as a
     * custom entry. Either way the name, brand, code, size and category are copied, and the quantity is 1 in the item's
     * unit with what is in one.
     */
    fun pick(suggestion: MaterialSuggestion) = _editor.update { ui ->
        ui ?: return@update null
        val form = ui.form.copy(
            selected = if (suggestion.fromCatalogue) suggestion else null,
            prefersCustom = !suggestion.fromCatalogue,
            editMatched = false,
            query = suggestion.name,
            name = suggestion.name,
            brand = suggestion.brand,
            productCode = suggestion.productCode.orEmpty(),
            size = suggestion.size.orEmpty(),
            category = suggestion.category ?: MaterialLineForm.OTHER,
            quantity = "1",
            orderUnit = suggestion.orderUnit,
            contentAmount = suggestion.contentAmount,
            contentMeasure = suggestion.contentMeasure,
        )
        // While the units are still being read there is nothing to fit to: [open] fits it once they are.
        val units = ui.units?.takeIf { it.isNotEmpty() }
        ui.copy(form = if (units != null) fit(form, units) else form, pickedUnfitted = units == null)
    }.also { suggestCategories() }

    /** "Use “…” as custom item" (iOS): nothing matched, the search text becomes the item name. */
    fun useAsCustom() = _editor.update { ui ->
        ui ?: return@update null
        val text = ui.form.query.trim()
        ui.copy(form = ui.form.copy(selected = null, query = text, name = text, prefersCustom = true))
    }

    /** The matched card's ✕ (iOS): unmatched, the item's name kept as a custom entry. */
    fun clearMatch() = _editor.update { ui ->
        val item = ui?.form?.selected ?: return@update ui
        ui.copy(form = ui.form.copy(selected = null, query = item.name, name = item.name, prefersCustom = true, editMatched = false))
    }

    /** The matched card's ⚙ (iOS): shows or hides the item details for this line. */
    fun toggleDetails() = _editor.update { ui -> ui?.copy(form = ui.form.copy(editMatched = !ui.form.editMatched)) }

    /** A text field changed (item name, category, manufacturer, code, size, website, quantity, what's in one, notes). */
    fun change(form: MaterialLineForm) {
        val before = _editor.value?.form?.category
        _editor.update { it?.copy(form = form) }
        if (before != form.category) suggestCategories()
    }

    /** An order unit picked: the measure kept only when the new unit offers it (iOS `fitMeasureToUnit`). */
    fun selectUnit(unit: String) = _editor.update { ui ->
        val units = ui?.units ?: return@update ui
        ui.copy(form = fit(ui.form.copy(orderUnit = unit), units))
    }

    fun selectMeasure(measure: String) = _editor.update { it?.copy(form = it.form.copy(contentMeasure = measure)) }

    /** DATE NEEDED picked (an organisation day). */
    fun pickDay(dayKey: String) = _editor.update { it?.copy(form = it.form.copy(dayKey = dayKey)) }

    /**
     * Cancel and back: closes the sheet, also while a save is on its way, which carries on (iOS's Cancel is never greyed
     * out; owner decision 17 Nov: a save never sticks on "Saving…"). A late refusal still says so. "Duplicate material" goes
     * with its sheet: "Add anyway" would have nothing to add.
     */
    fun cancel() {
        if (_alert.value is MaterialLineAlert.Duplicate) _alert.value = null
        close()
    }

    private fun close() {
        sheet++
        watching?.cancel()
        ranking?.cancel()
        _editor.value = null
    }

    /** Save (greyed out while there is no name or quantity, offline, or a save is on its way, as iOS). */
    fun save() = save(addAnyway = false)

    /** "Duplicate material" › "Add anyway". */
    fun addAnyway() {
        _alert.value = null
        save(addAnyway = true)
    }

    private fun save(addAnyway: Boolean) {
        val ui = _editor.value ?: return
        if (!ui.saveEnabled) return
        _editor.value = ui.copy(busy = true)
        val mine = sheet
        scope.launch {
            val opened = ui.opened
            // Once started, the save finishes even if the sheet and its page close (Cancel, then Back) meanwhile.
            val result = withContext(NonCancellable) {
                if (opened == null) editing.add(session, jobId, ui.form.input(DRAFT), catalogue.fromServer(), addAnyway, jobKind)
                else editing.update(
                    session, jobId, opened.id, ui.form.input(opened.input.status), opened.input, opened.editedBy to opened.editedByUserId,
                    catalogue.fromServer(),
                )
            }
            if (sheet != mine) return@launch showClosedLate(result, item = ui.form.resolvedName)
            _editor.update { it?.copy(busy = false) }
            showSave(result, mine, item = ui.form.resolvedName)
        }
    }

    /** [mine] is the sheet that saved [item]: a late answer changes only that sheet, never one opened since. */
    private suspend fun showSave(result: MaterialLineSave, mine: Int, item: String) {
        saving = item
        Feedback.saved(FeedbackOutcomes.materialLine(result))
        when (result) {
            is MaterialLineSave.WaitingForServer -> {
                _editor.update { it?.copy(serverWait = ServerWaitState.WAITING) }
                val late = followServerAnswer(result.confirmation) {
                    if (sheet == mine) _editor.update { it?.copy(serverWait = ServerWaitState.NOT_CONFIRMED) }
                }
                val stillOpen = sheet == mine && _editor.value != null
                if (stillOpen) {
                    _editor.update { it?.copy(serverWait = null) }
                    showSave(late, mine, item)
                } else showClosedLate(late, item)
            }
            MaterialLineSave.Saved, MaterialLineSave.NothingToSave, MaterialLineSave.PendingSync -> if (sheet == mine) {
                val day = _editor.value?.form?.dayKey
                close()
                // A line still without a day is on none: the page stays where it is.
                if (result == MaterialLineSave.Saved && !day.isNullOrEmpty()) onSaved(day)
            }
            is MaterialLineSave.Duplicate -> _alert.value = MaterialLineAlert.Duplicate(result.message)
            is MaterialLineSave.Invalid -> _alert.value = MaterialLineAlert.SaveFailed(result.message)
            is MaterialLineSave.OnlineOnly -> _alert.value = MaterialLineAlert.SaveFailed(result.message)
            is MaterialLineSave.Failed -> _alert.value = MaterialLineAlert.SaveFailed(result.message)
            MaterialLineSave.RulesUnavailable -> _alert.value = MaterialLineAlert.RulesUnavailable(::save)
            MaterialLineSave.NotAllowed -> notAllowed(::save) { MaterialLineAlert.SaveFailed(it) }
        }
    }

    /**
     * An answer for a sheet closed meanwhile: anything that is not saved still says so, and names the [item], with nothing
     * to repeat (a duplicate has no sheet to "Add anyway" from). A save needs nothing.
     */
    private suspend fun showClosedLate(answer: MaterialLineSave, item: String) {
        val late = if (answer is MaterialLineSave.WaitingForServer) followServerAnswer(answer.confirmation) {} else answer
        if (late is MaterialLineSave.Saved || late is MaterialLineSave.NothingToSave || late is MaterialLineSave.PendingSync) return
        Feedback.saved(FeedbackOutcomes.materialLine(late))
        when (late) {
            is MaterialLineSave.Duplicate -> _alert.value = MaterialLineAlert.SaveFailed(late.message, item)
            is MaterialLineSave.Invalid -> _alert.value = MaterialLineAlert.SaveFailed(late.message, item)
            is MaterialLineSave.OnlineOnly -> _alert.value = MaterialLineAlert.SaveFailed(late.message, item)
            is MaterialLineSave.Failed -> _alert.value = MaterialLineAlert.SaveFailed(late.message, item)
            MaterialLineSave.NotAllowed -> notAllowed(retry = null, item) { MaterialLineAlert.SaveFailed(it, item) }
            else -> _alert.value = MaterialLineAlert.RulesUnavailable(retry = null, item)
        }
    }

    /**
     * A line's Delete (iOS context menu, no question first). Another line's may still be on its way, as iOS `deleteMaterial`;
     * a delete that did not go through names its line, [item].
     */
    fun delete(id: String, item: String) {
        if (id in _deleting.value) return
        _deleting.update { it + id }
        scope.launch {
            // Once started, the delete finishes even if the page is left meanwhile (as iOS, whose `Task` goes on).
            val result = withContext(NonCancellable) { editing.delete(session, id) }
            _deleting.update { it - id }
            Feedback.saved(FeedbackOutcomes.materialLine(result))
            when (result) {
                MaterialLineSave.Saved, MaterialLineSave.NothingToSave, MaterialLineSave.PendingSync, is MaterialLineSave.WaitingForServer -> Unit
                is MaterialLineSave.OnlineOnly -> _alert.value = MaterialLineAlert.DeleteFailed(result.message, item)
                is MaterialLineSave.Invalid -> _alert.value = MaterialLineAlert.DeleteFailed(result.message, item)
                is MaterialLineSave.Duplicate -> _alert.value = MaterialLineAlert.DeleteFailed(result.message, item)
                is MaterialLineSave.Failed -> _alert.value = MaterialLineAlert.DeleteFailed(result.message, item)
                MaterialLineSave.RulesUnavailable -> _alert.value = MaterialLineAlert.RulesUnavailable({ delete(id, item) }, item)
                MaterialLineSave.NotAllowed -> notAllowed({ delete(id, item) }, item) { MaterialLineAlert.DeleteFailed(it, item) }
            }
        }
    }

    /**
     * The writer refused the write for this person (`syncWriteAllowed`): the alert says why in the rulebook's words
     * (`OFFLINE_SYNC_RESULT_DETAIL_PERMISSION`); without an answer, "Couldn't load the rules — try again".
     */
    private suspend fun notAllowed(retry: (() -> Unit)?, item: String? = null, alert: (String) -> MaterialLineAlert) {
        // Also once the page's model has gone: the app says it then.
        val words = withContext(NonCancellable) { engine.constantText(CatalogueEditorController.PERMISSION_MESSAGE) }
        _alert.value = if (words != null) alert(words) else MaterialLineAlert.RulesUnavailable(retry, item)
    }

    fun dismissAlert() {
        _alert.value = null
    }

    /** Try again on "Couldn't load the rules — try again": closes the alert and repeats the action. */
    fun retryAlert() {
        val alert = _alert.value as? MaterialLineAlert.RulesUnavailable ?: return
        _alert.value = null
        alert.retry?.invoke()
    }

    companion object {
        /** A new line's status (iOS `MaterialItem(status: .draft)`; `MATERIAL_WORKFLOW_STATUSES`). */
        const val DRAFT = "draft"

        /**
         * The measure as iOS `MaterialQuantityDraft.fitMeasureToUnit` keeps it: nothing in one when the unit offers no
         * measure; the first offered measure when none is picked or the picked one is not offered (iOS shows the first
         * measure when none is picked, and saves it with an amount).
         */
        internal fun fit(form: MaterialLineForm, units: List<UnitOption>): MaterialLineForm {
            val offered = units.firstOrNull { it.unit == form.orderUnit }?.measures.orEmpty()
            return when {
                offered.isEmpty() -> form.copy(contentAmount = "", contentMeasure = null)
                form.contentMeasure == null || form.contentMeasure !in offered -> form.copy(contentMeasure = offered.first())
                else -> form
            }
        }
    }
}

/**
 * A stored line (`parseMaterialLineDocument`'s row) as Edit material opens it (iOS `onAppear` with `existingMaterial`):
 * the quantity and what is in one as the reader printed them, the brand as stored (`materialBrandStored`), the rest as
 * stored or blank.
 */
fun materialLineOpened(row: JsonObject): MaterialLineOpened {
    fun number(name: String) = (row[name] as? JsonPrimitive)?.takeUnless { it.isString || it is JsonNull }?.content.orEmpty()
    fun stored(name: String) = row.text(name)?.takeIf(String::isNotEmpty)
    return MaterialLineOpened(
        id = row.text("id").orEmpty(),
        input = MaterialLineInput(
            name = row.text("material").orEmpty(),
            dayKey = row.text("dayKey").orEmpty(),
            quantity = number("quantity").ifEmpty { "1" },
            orderUnit = row.text("orderUnit") ?: "Each",
            contentAmount = number("contentAmount"),
            contentMeasure = row.text("contentMeasure"),
            catalogueItemId = stored("catalogueItemId"),
            brand = stored("brand"),
            productCode = stored("productCode"),
            category = row.text("category").orEmpty(),
            size = stored("size"),
            websiteURL = stored("websiteURL"),
            notes = stored("notes"),
            status = row.text("status") ?: MaterialLineEditorController.DRAFT,
        ),
        editedBy = stored("editedBy"),
        editedByUserId = stored("editedByUserId"),
    )
}
