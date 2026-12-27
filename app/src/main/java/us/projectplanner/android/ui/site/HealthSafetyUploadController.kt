package us.projectplanner.android.ui.site

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import us.projectplanner.android.data.DailyOverviewInput
import us.projectplanner.android.data.HEALTH_SAFETY_UPLOAD_KIND
import us.projectplanner.android.data.HsNewDocument
import us.projectplanner.android.data.HsUploadOutcome
import us.projectplanner.android.data.PickChecks
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StaffTradeType
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.dayKeyTextEach
import us.projectplanner.android.rulebook.healthSafetyCategoryTexts
import us.projectplanner.android.rulebook.healthSafetyIssuableText
import us.projectplanner.android.rulebook.staffTradeTypes
import us.projectplanner.android.rulebook.toolboxTalkPicker
import us.projectplanner.android.rulebook.uploadAllowedHint
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.files.FilledFile
import us.projectplanner.android.ui.files.PreparedPick
import us.projectplanner.android.ui.files.preparePick
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled
import us.projectplanner.android.ui.orgsettings.LogoRedraw
import java.util.Locale
import java.util.UUID

/** Which of the three upload pages is open (iOS `HSRamsUploadSheet`, `HSOtherDocumentUploadSheet`, `HSUploadTalkSheet`). */
enum class HsUploadKind { Rams, Other, Talk }

/** iOS `HSOtherDocumentUploadSheet`'s two categories, as stored. */
internal val HS_DOCUMENT_CATEGORIES = listOf("trade", "site_wide")

/** Why a picked file was not taken. */
sealed interface HsPickProblem {
    /** The rulebook's words (`uploadAllowed`). */
    data class Refused(val message: String) : HsPickProblem
    data object RulesUnavailable : HsPickProblem
    /** The picked file could not be read. */
    data object Unreadable : HsPickProblem
    /** A photo the phone cannot read or draw again: never uploaded as picked (iOS `StorageUploadPolicy.photoReadFailedMessage`). */
    data object PhotoUnreadable : HsPickProblem
    /** A toolbox talk takes a PDF only (iOS picks `.pdf`). */
    data object PdfNeeded : HsPickProblem
}

/**
 * What was typed and picked. [id] is the new row's, made once, so Save pressed again after a lost answer adds nothing
 * twice. [trade] is the choice's stored value ("" for none); [reviewDay] null is today, as iOS's picker starts.
 */
data class HsUploadForm(
    val kind: HsUploadKind,
    val id: String,
    val title: String = "",
    val trade: String? = null,
    val category: String = HS_DOCUMENT_CATEGORIES.first(),
    val issuableToClient: Boolean = true,
    val purpose: String = "",
    val reviewDay: String? = null,
    val file: UploadSource? = null,
    /** The picked file is being copied and checked. */
    val reading: Boolean = false,
    val problem: HsPickProblem? = null,
) {
    /** iOS: Publish and Save need only the title; Save to library needs all four parts. */
    val complete: Boolean get() = title.isNotBlank() && !reading && (kind != HsUploadKind.Talk || (file != null && purpose.isNotBlank()))
}

/** How a save ended. [closed]: the page had been cancelled by then, so a save past stopping is told as one. */
data class HsUploadEnd(val kind: HsUploadKind, val outcome: HsUploadOutcome, val closed: Boolean = false)

/** The page's rulebook answers. */
data class HsUploadPage(
    /** `uploadAllowedHint('health_safety')`: what may be picked. */
    val hint: String,
    /** The trades to choose from, as stored and as shown; empty for the page whose trade is typed. */
    val trades: List<StaffTradeType>,
    /** The review date chosen, or today on the organisation's calendar. */
    val reviewDay: String,
    val reviewText: String,
    /** "Add H&S Document": the categories as stored and as shown (`healthSafetyCategoryText`), and the switch's label. */
    val categories: List<StaffTradeType> = emptyList(),
    val issuableLabel: String = "",
)

/**
 * The state behind "Upload RAMS", "Add H&S Document" and "Upload Toolbox Talk" (parity A54). Every list, day and refusal
 * is the rulebook's; this only holds what was typed and picked and hands it to `HealthSafetyUploads`. One per Health &
 * Safety page. Unlike the iPhone the page stays open until the save is answered, so nothing typed is lost to a failure.
 *
 * The trades: a RAMS takes General and `STAFF_TRADE_TYPES` (iOS `StaffTradeType.pickerCases`), or none; a talk takes the
 * talk library's own (`toolboxTalkPicker`'s chips), so it is filed under a group that is there.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HealthSafetyUploadController(
    private val engine: RulebookEngine,
    private val timeZone: String,
    private val scope: CoroutineScope,
    private val uploads: Uploads,
    /** Draws a picked photo again, so where it was taken does not go up with it ([preparePick]). */
    private val redraw: LogoRedraw,
    private val discard: (UploadSource) -> Unit = { it.file.delete() },
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase(Locale.ROOT) },
    /** Runs the upload and its save: one that outlives the page ([pageGone]). */
    private val sendScope: CoroutineScope = scope,
) {
    /** What the page asks of `HealthSafetyUploads` for its job. */
    interface Uploads {
        val picks: PickChecks
        suspend fun isPdf(contentType: String): Boolean?
        suspend fun save(document: HsNewDocument, file: UploadSource?): HsUploadOutcome
    }

    private val _form = MutableStateFlow<HsUploadForm?>(null)

    /** The open page; null while none is. */
    val form: StateFlow<HsUploadForm?> = _form

    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving

    private val _outcome = MutableStateFlow<HsUploadEnd?>(null)

    /** The last save the page still has to word (an alert); null when there is nothing to say. */
    val outcome: StateFlow<HsUploadEnd?> = _outcome

    private var saveJob: Job? = null

    /** The pick the open page waits for ([pickStarted]'s answer); null once it was given up ([stopWaiting]). */
    private var coming: String? = null
    private var picks = 0

    /** The page is gone for good ([pageGone]): nobody tries the open form again. */
    private var gone = false

    private data class Fixed(val hint: String, val trades: List<StaffTradeType>, val categories: List<StaffTradeType> = emptyList(), val issuableLabel: String = "")

    private suspend fun askFixed(kind: HsUploadKind): Fixed? {
        val hint = engine.uploadAllowedHint(HEALTH_SAFETY_UPLOAD_KIND) ?: return null
        val trades = when (kind) {
            HsUploadKind.Other -> {
                val shown = engine.healthSafetyCategoryTexts(HS_DOCUMENT_CATEGORIES) ?: return null
                return Fixed(hint, emptyList(), HS_DOCUMENT_CATEGORIES.zip(shown, ::StaffTradeType), engine.healthSafetyIssuableText() ?: return null)
            }
            HsUploadKind.Rams -> listOf(StaffTradeType(GENERAL, GENERAL)) + (engine.staffTradeTypes() ?: return null)
            HsUploadKind.Talk -> talkTrades() ?: return null
        }
        return Fixed(hint, trades)
    }

    /** The library's chips without the first ("All"): General, then its trades in order. */
    private suspend fun talkTrades(): List<StaffTradeType>? =
        engine.toolboxTalkPicker(NO_TALKS, NO_TALKS, "", null)?.trades?.drop(1)?.takeIf { it.isNotEmpty() }?.map { StaffTradeType(it, it) }

    val page: StateFlow<PageState<HsUploadPage>> = _form.filterNotNull().map { it.kind to it.reviewDay }.distinctUntilChanged()
        .mapLatest { (kind, reviewDay) ->
            val fixed = askFixed(kind) ?: return@mapLatest PageState.RulesUnavailable
            val day = reviewDay ?: today() ?: return@mapLatest PageState.RulesUnavailable
            val text = engine.dayKeyTextEach(listOf(day))?.singleOrNull() ?: return@mapLatest PageState.RulesUnavailable
            PageState.Ready(HsUploadPage(fixed.hint, fixed.trades, day, text, fixed.categories, fixed.issuableLabel))
        }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    private suspend fun today(): String? = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(nowMs()), timeZone)

    /** Not while a cancelled page's save is still ending: its end belongs to that page only. */
    fun open(kind: HsUploadKind) {
        if (_form.value == null && !_saving.value) _form.value = HsUploadForm(kind, newId())
    }

    /** The form as the page keeps it for when Android closes the app (known issue #810): its file by where the copy is. */
    @Serializable
    private data class Filled(
        val kind: HsUploadKind,
        val id: String,
        val title: String,
        val trade: String?,
        val category: String,
        val issuableToClient: Boolean,
        val purpose: String,
        val reviewDay: String?,
        val file: FilledFile?,
    )

    /** What is in the form, for `KeepFilledForm`; null while none is open, and while it is saved. */
    fun filled(): String? = _form.value?.takeIf { !_saving.value }?.run {
        Filled(kind, id, title, trade, category, issuableToClient, purpose, reviewDay, file?.let { FilledFile.of(it) }).asFilled()
    }

    /** [filled] back after Android closed the app, with the id it had: a save whose answer was lost adds nothing twice. An open form stays. */
    fun reopen(filled: String) {
        if (_form.value != null || _saving.value) return
        _form.value = readFilled<Filled>(filled)?.run {
            val copy = file?.source()
            // Its copy gone from the phone: said on the page, to pick it again.
            val gone = HsPickProblem.Unreadable.takeIf { file != null && copy == null }
            HsUploadForm(kind, id, title, trade, category, issuableToClient, purpose, reviewDay, copy, problem = gone)
        }
    }

    fun edit(change: (HsUploadForm) -> HsUploadForm) {
        if (!_saving.value) _form.update { it?.let(change) }
    }

    /**
     * A file was chosen and is being copied; the one before stays until the new one is taken. Answers this pick's own mark,
     * for [wanted], [pickFailed] and [picked], so a file never lands on a page opened since, nor on this one once it stopped
     * waiting for it. Null: no page takes it.
     */
    fun pickStarted(): String? {
        edit { it.copy(reading = true, problem = null) }
        val open = _form.value?.takeIf { it.reading } ?: return null
        return "${open.id}/${++picks}".also { coming = it }
    }

    /** Whether the open page still waits for [pick]: a copy nobody waits for is stopped. */
    fun wanted(pick: String): Boolean = _form.value?.reading == true && pick == coming

    /** "Stop waiting": what was typed and the file from before stay, and the one on its way is deleted when it comes after all. */
    fun stopWaiting() {
        coming = null
        edit { it.copy(reading = false) }
    }

    /** The file of [pick] could not be taken, before its copy was made. */
    fun pickFailed(pick: String, problem: HsPickProblem) {
        if (wanted(pick)) edit { it.copy(reading = false, problem = problem) }
    }

    /** The copy of [pick], made ready to upload ([preparePick]: checked, a photo drawn again); a talk's must be a PDF. */
    suspend fun picked(pick: String, source: UploadSource) {
        val open = _form.value?.takeIf { wanted(pick) } ?: return discard(source)
        val made = preparePick(source, uploads.picks, redraw)
        val ready = (made as? PreparedPick.Ready)?.source
        val problem = try {
            problemWith(made, open.kind)
        } catch (e: CancellationException) {
            ready?.let(discard)
            throw e
        }
        var replaced: UploadSource? = ready
        _form.update { form ->
            // The page was closed, another opened, or it stopped waiting, while the file was checked and drawn.
            replaced = ready
            if (form == null || !form.reading || pick != coming) return@update form
            if (problem != null) return@update form.copy(reading = false, problem = problem)
            replaced = form.file
            form.copy(file = ready, reading = false, problem = null)
        }
        replaced?.let(discard)
    }

    private suspend fun problemWith(made: PreparedPick, kind: HsUploadKind): HsPickProblem? = when (made) {
        is PreparedPick.Refused -> HsPickProblem.Refused(made.message)
        PreparedPick.Unreadable -> if (kind == HsUploadKind.Talk) HsPickProblem.PdfNeeded else HsPickProblem.PhotoUnreadable
        PreparedPick.RulesUnavailable -> HsPickProblem.RulesUnavailable
        is PreparedPick.Ready -> if (kind != HsUploadKind.Talk) null else when (uploads.isPdf(made.contentType)) {
            true -> null
            false -> HsPickProblem.PdfNeeded
            null -> HsPickProblem.RulesUnavailable
        }
    }

    /** Publish RAMS, Save document or Save to library. [onOutcome] hears every answer (feedback). */
    fun save(onOutcome: (HsUploadOutcome) -> Unit = {}) {
        val form = _form.value ?: return
        val page = (page.value as? PageState.Ready)?.value ?: return
        if (!form.complete || !_saving.compareAndSet(expect = false, update = true)) return
        saveJob = sendScope.launch {
            try {
                val outcome = uploads.save(document(form, page), form.file)
                val stored = outcome == HsUploadOutcome.Saved || outcome == HsUploadOutcome.AlreadySaved
                // Cancelled too late to stop the save: only what may be stored is told, never "not saved".
                val closed = _form.value?.id != form.id
                if (stored) _form.update { open -> open?.takeIf { it.id != form.id } }
                if (stored || closed || gone) form.file?.let(discard)
                if (closed && !stored && outcome != HsUploadOutcome.Unconfirmed) return@launch
                onOutcome(outcome)
                if (closed || outcome != HsUploadOutcome.Saved) _outcome.value = HsUploadEnd(form.kind, outcome, closed)
            } catch (e: CancellationException) {
                form.file?.let(discard)
                throw e
            } finally {
                _saving.value = false
            }
        }
    }

    private fun document(form: HsUploadForm, page: HsUploadPage): HsNewDocument {
        val title = form.title.trim()
        val trade = form.trade?.trim()?.ifEmpty { null }
        return when (form.kind) {
            HsUploadKind.Rams -> HsNewDocument.Rams(form.id, title, trade ?: GENERAL, page.reviewDay)
            HsUploadKind.Other -> HsNewDocument.Other(form.id, title, trade, form.category, form.issuableToClient)
            HsUploadKind.Talk -> {
                // iOS starts on General, which a talk stores as no trade at all.
                val general = page.trades.first().value
                val chosen = trade ?: general
                HsNewDocument.Talk(form.id, title, chosen, chosen.takeIf { it != general }, form.purpose.trim())
            }
        }
    }

    /**
     * Back or Cancel: an upload that is still going is stopped and its file deleted again. Once the row is on its way to
     * the server it can't be, and [outcome] says that it was saved.
     */
    fun close() {
        val form = _form.value ?: return
        _form.value = null
        if (_saving.value) saveJob?.cancel() else form.file?.let(discard)
    }

    /**
     * The page is gone, perhaps because another of the person's companies opened: what is being saved goes on to its end for the
     * job it was opened on (iOS `addUploadedTalk`, whose `Task` carries on; known issue #1392), and nothing more is said of it.
     */
    fun pageGone() {
        gone = true
        if (!_saving.value) close()
    }

    fun dismissOutcome() {
        _outcome.value = null
    }

    private companion object {
        /** iOS and web store this word for a document of no one trade. */
        const val GENERAL = "General"
        val NO_TALKS = JsonArray(emptyList())
    }
}
