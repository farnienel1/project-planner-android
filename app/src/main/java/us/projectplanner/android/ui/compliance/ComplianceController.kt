package us.projectplanner.android.ui.compliance

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapLatest
import us.projectplanner.android.R
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import us.projectplanner.android.data.ComplianceActions
import us.projectplanner.android.data.ComplianceEditor
import us.projectplanner.android.data.ComplianceEntryView
import us.projectplanner.android.data.ComplianceOutcome
import us.projectplanner.android.data.CompliancePage
import us.projectplanner.android.data.ComplianceSectionView
import us.projectplanner.android.data.ComplianceShareLinkRow
import us.projectplanner.android.data.ComplianceShareResult
import us.projectplanner.android.data.ComplianceSharer
import us.projectplanner.android.data.ComplianceZipItem
import us.projectplanner.android.data.ComplianceZipOutcome
import us.projectplanner.android.data.ComplianceZipper
import us.projectplanner.android.data.FileLinkUnreachable
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.ComplianceShareLink
import us.projectplanner.android.rulebook.OrgComplianceDetails
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.orgComplianceDocTypeLabel
import us.projectplanner.android.rulebook.orgComplianceExpiryDayText
import us.projectplanner.android.rulebook.orgComplianceShareLinksHeading
import us.projectplanner.android.rulebook.safeExternalUrl
import us.projectplanner.android.ui.files.FilledFile
import us.projectplanner.android.ui.files.PickedFacts
import us.projectplanner.android.ui.files.PreparedPick
import us.projectplanner.android.ui.files.preparePick
import us.projectplanner.android.ui.orgsettings.LogoRedraw
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled
import us.projectplanner.android.ui.files.whileWanted
import java.io.File

/** What the form is doing (iOS `OrgComplianceFormMode`). */
@Serializable
sealed interface ComplianceFormMode {
    val section: ComplianceSectionView

    @Serializable
    data class Add(override val section: ComplianceSectionView) : ComplianceFormMode

    @Serializable
    data class Edit(override val section: ComplianceSectionView, val entry: ComplianceEntryView) : ComplianceFormMode

    @Serializable
    data class Replace(override val section: ComplianceSectionView, val entry: ComplianceEntryView) : ComplianceFormMode

    /** Add and Replace take a file; Edit details does not. */
    val needsFile: Boolean get() = this !is Edit
}

/** A file picked for the form: the copy to upload (of a photo: its redraw) and the name the picker gave. */
data class PickedComplianceFile(val source: UploadSource, val name: String)

/** A problem the form or the page shows. The screen words each one. */
sealed interface ComplianceProblem {
    /** The rulebook's own words (a form check, a file refusal, a full section, "removed on another device", offline). */
    data class Words(val text: String) : ComplianceProblem

    /** "Couldn't load the rules — try again". */
    data object RulesUnavailable : ComplianceProblem

    /** Add or Replace without a file: iOS "Choose a file.". */
    data object ChooseFile : ComplianceProblem

    /** The save failed: why, after the page's own sentence ([us.projectplanner.android.data.NotSaved]), else iOS "This document could not be saved. Try again.". */
    data class SaveFailed(val message: String?) : ComplianceProblem

    /** The zip could not be written on this phone (no space left): web "The zip could not be made.", with what helps. */
    data object ZipFailed : ComplianceProblem

    /** More ticked than the zip takes: iOS / web "Choose up to N documents.". */
    data class ZipTooMany(val max: Int) : ComplianceProblem

    /** iOS / web "{title} could not be downloaded.". */
    data class ZipNotDownloaded(val title: String) : ComplianceProblem

    /** Web "{title} could not be opened." (the link was not one `safeExternalUrl` accepts). */
    data class ZipCannotOpen(val title: String) : ComplianceProblem

    /** A photo the phone cannot read or draw again: never uploaded as picked (iOS `StorageUploadPolicy.photoReadFailedMessage`). */
    data object PhotoUnreadable : ComplianceProblem

    /** View: no link `safeExternalUrl` accepts, or no app to open it: iOS "This file cannot be opened.". */
    data object FileCannotOpen : ComplianceProblem

    /** View: no connection, or no answer in time. */
    data object FileNoConnection : ComplianceProblem
}

/** The form's fields as typed (iOS `OrgComplianceDocumentForm`'s state). [expiresOn] is a `YYYY-MM-DD` day. */
data class ComplianceForm(
    val mode: ComplianceFormMode,
    val docType: String,
    /** The label shown for [docType]: the section's, else `orgComplianceDocTypeLabel` for a stored type it does not list. */
    val docTypeLabel: String,
    val title: String,
    /** Typed by the person: changing the type no longer changes the name (as iOS). */
    val titleTouched: Boolean,
    val issuer: String,
    val reference: String,
    val cover: String,
    val hasExpiry: Boolean,
    val expiresOn: String,
    /** `subcontractorDocumentExpiryDateText(expiresOn)` ("31 Mar 2027"); "" until the rulebook answered. */
    val expiryText: String = "",
    val file: PickedComplianceFile? = null,
    val problem: ComplianceProblem? = null,
    val saving: Boolean = false,
    /** The file picked last is still being copied and checked: Save waits for it, so what is saved is what was picked. */
    val reading: Boolean = false,
) {
    val mayPressSave: Boolean get() = !saving && !reading

    fun details(): OrgComplianceDetails = OrgComplianceDetails(docType, title, issuer, reference, cover, expiresOn.takeIf { hasExpiry })
}

/** The page's own state beside the rulebook's [CompliancePage]. */
data class ComplianceUi(
    val form: ComplianceForm? = null,
    /** The document whose Remove is waiting for its confirm. */
    val removing: ComplianceEntryView? = null,
    /** Ticked documents (`section:id`). */
    val selected: Set<String> = emptySet(),
    val zipping: Boolean = false,
    /** The page's last problem (a View, a remove, the zip or a new share link), under the stats: one line, as iOS's `message`. */
    val problem: ComplianceProblem? = null,
    /** The stored path of the document whose link is being fetched, which can take a while: its row says so. */
    val opening: String? = null,
    /** The link of the document asked for, which `safeExternalUrl` accepted, waiting to be opened once. */
    val fileLink: String? = null,
    /** A zip ready for the share sheet, handed over once. */
    val zip: File? = null,
    /** `OFFLINE_ONLINE_ONLY_MESSAGE` while `offlineAvailability("compliance.save")` greys the changes; null when allowed. */
    val saveOffline: String? = null,
    /** The same for Download zip (`compliance.zip`). */
    val zipOffline: String? = null,
    /** The same for making and turning off a share link (`compliance.share`). */
    val shareOffline: String? = null,
    /** The offline table had no answer: every change is greyed with "Couldn't load the rules — try again". */
    val gateUnavailable: Boolean = false,
    /** A link is being made or turned off. */
    val sharing: Boolean = false,
    /** The link made last, with its address: given once, so kept only here, in memory, until the page closes. */
    val createdLink: ComplianceShareLink? = null,
    /** The links that are on (iOS "Active share links"). */
    val links: List<ComplianceShareLinkRow> = emptyList(),
    /** The links were read since the page opened: before that their number is not known, and isn't shown. */
    val linksRead: Boolean = false,
    /** The heading over [links] with how many there are (`orgComplianceShareLinksHeading`), once they were read. */
    val linksHeading: String? = null,
    /** Why the links could not be read, or one not turned off (iOS `linksError`). */
    val linksProblem: ComplianceProblem? = null,
) {
    val mayChange: Boolean get() = saveOffline == null && !gateUnavailable

    /** The zip and the links wait for each other (iOS: one `working` for both). */
    val mayZip: Boolean get() = zipOffline == null && !gateUnavailable && !zipping && !sharing
    val linksReachable: Boolean get() = shareOffline == null && !gateUnavailable
    val mayShare: Boolean get() = linksReachable && !zipping && !sharing
}

/** How long View waits for a file's link. */
private const val LINK_TIMEOUT_MS = 15_000L

/**
 * View, Upload, Edit details, Replace file, Remove, Download zip and share links on Insurance & accreditations (parity A47; iOS
 * `InsuranceAccreditationsView` and its `OrgComplianceDocumentForm`). It keeps what is typed, picked and ticked; every
 * check and write is the rulebook's, through [ComplianceEditor], [ComplianceZipper] and [ComplianceSharer]. Nothing is
 * uploaded until Save.
 */
class ComplianceController(
    private val engine: RulebookEngine,
    private val editor: ComplianceEditor,
    private val zipper: ComplianceZipper,
    private val sharer: ComplianceSharer,
    private val session: Session,
    private val scope: CoroutineScope,
    /** Draws a picked photo again, so where it was taken does not go up with it ([preparePick]). */
    private val redraw: LogoRedraw,
    private val io: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
) {
    private val _ui = MutableStateFlow(ComplianceUi())
    val ui: StateFlow<ComplianceUi> = _ui.asStateFlow()

    private val _failed = MutableStateFlow<LateReason?>(null)

    /**
     * A document not saved or removed, or a share link not made or turned off, for the app to say once the page has closed
     * ([us.projectplanner.android.ui.nav.SaysWhatFailed]). Not the zip, nor links that could not be read: they change nothing.
     */
    val failed: StateFlow<LateReason?> = _failed.asStateFlow()

    /** [failed] is said over the app instead. */
    fun failedTold() {
        _failed.value = null
        _ui.update { it.copy(form = it.form?.copy(problem = null), problem = null, linksProblem = null) }
    }

    /** [problem] as the app says it when no page is left, in the page's own words (`problemText`). */
    private fun late(problem: ComplianceProblem?, about: String?): LateReason? = when (problem) {
        is ComplianceProblem.Words -> LateReason.Words(problem.text, about)
        ComplianceProblem.RulesUnavailable -> LateReason.NoRules(about)
        ComplianceProblem.ChooseFile -> LateReason.Own(R.string.compliance_choose_file_first, about)
        is ComplianceProblem.SaveFailed ->
            problem.message?.takeIf { it.isNotBlank() }?.let { LateReason.Words(it, about) } ?: LateReason.Own(R.string.compliance_not_saved, about)
        ComplianceProblem.PhotoUnreadable -> LateReason.Own(R.string.upload_photo_unreadable, about)
        ComplianceProblem.ZipFailed, is ComplianceProblem.ZipTooMany, is ComplianceProblem.ZipNotDownloaded, is ComplianceProblem.ZipCannotOpen, null -> null
        ComplianceProblem.FileCannotOpen, ComplianceProblem.FileNoConnection -> null
    }

    private var saving: Job? = null
    /**
     * The file the save under way is uploading, kept until that save ends (known issue #138). iOS's save takes its own
     * copy of the picked file when Save is pressed (`save(details, file)`, `InsuranceAccreditationsView.swift:627`), so a
     * pick during the save (Choose file is never disabled, :527) only replaces the form's `file` (:606).
     */
    private var uploading: PickedComplianceFile? = null

    /** The number of the file picked last; a new form counts on too. A file still being copied for an earlier number is dropped. */
    private var picks = 0

    /** Asks the offline table again. */
    fun refreshGate() {
        scope.launch { shown(gates()) }
    }

    /** The offline table at start and whenever [online] changes, and again on a Try again ([asked]) while it had no answer. */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun watchGate(online: Flow<Boolean>, asked: Flow<Unit>?) =
        online.mapLatest { gates() }
            .startedAgain(asked) { ActionGate.RulesUnavailable in it.toList() }
            .collect { shown(it) }

    /** Of the changes, the zip and the share links. */
    private suspend fun gates(): Triple<ActionGate, ActionGate, ActionGate> = Triple(editor.gate(ComplianceActions.SAVE), zipper.gate(), sharer.gate())

    private fun shown(gates: Triple<ActionGate, ActionGate, ActionGate>) {
        val (save, zip, share) = gates
        _ui.update {
            it.copy(
                saveOffline = (save as? ActionGate.Disabled)?.message,
                zipOffline = (zip as? ActionGate.Disabled)?.message,
                shareOffline = (share as? ActionGate.Disabled)?.message,
                gateUnavailable = ActionGate.RulesUnavailable in gates.toList(),
            )
        }
    }

    // MARK: - Form

    /** Upload: the section's first type and its label as the name, no expiry (iOS). [today] is the page's day. */
    fun openAdd(section: ComplianceSectionView, today: String) {
        val first = section.documentTypes.firstOrNull()
        open(
            ComplianceForm(
                ComplianceFormMode.Add(section), first?.key.orEmpty(), first?.label.orEmpty(), first?.label.orEmpty(), titleTouched = false,
                issuer = "", reference = "", cover = "", hasExpiry = false, expiresOn = today,
            ),
        )
    }

    fun openEdit(section: ComplianceSectionView, entry: ComplianceEntryView, today: String) = open(stored(ComplianceFormMode.Edit(section, entry), entry, today))

    fun openReplace(section: ComplianceSectionView, entry: ComplianceEntryView, today: String) = open(stored(ComplianceFormMode.Replace(section, entry), entry, today))

    /** The form as it opens on [entry]; a save counts what was changed from this ([ComplianceEditor.update]). */
    private fun stored(mode: ComplianceFormMode, entry: ComplianceEntryView, today: String) = ComplianceForm(
        mode, entry.docType, mode.section.documentTypes.firstOrNull { it.key == entry.docType }?.label ?: entry.docType,
        entry.title, titleTouched = true, issuer = entry.issuer, reference = entry.reference, cover = entry.coverAmount,
        hasExpiry = entry.expiresOn != null, expiresOn = entry.expiresOn ?: today,
    )

    private fun open(form: ComplianceForm) {
        closeForm()
        picks++
        _ui.update { it.copy(form = form, problem = null) }
        refreshGate()
        expiryText(form.expiresOn)
        // A stored type the section does not list is shown as the rulebook labels it.
        if (form.mode.section.documentTypes.none { it.key == form.docType } && form.docType.isNotEmpty()) {
            scope.launch {
                val label = engine.orgComplianceDocTypeLabel(form.mode.section.key, form.docType) ?: return@launch
                _ui.update { ui -> ui.copy(form = ui.form?.takeIf { it.docType == form.docType }?.copy(docTypeLabel = label) ?: ui.form) }
            }
        }
    }

    /** The form as the page keeps it for when Android closes the app (known issue #810): what it was opened on, and its file by where the copy is. */
    @Serializable
    private data class Filled(
        val mode: ComplianceFormMode,
        val docType: String,
        val docTypeLabel: String,
        val title: String,
        val titleTouched: Boolean,
        val issuer: String,
        val reference: String,
        val cover: String,
        val hasExpiry: Boolean,
        val expiresOn: String,
        val file: FilledFile?,
    )

    /** What is in the form, for `KeepFilledForm`; null while none is open, and while it is saved. */
    fun filled(): String? = _ui.value.form?.takeIf { !it.saving }?.run {
        Filled(mode, docType, docTypeLabel, title, titleTouched, issuer, reference, cover, hasExpiry, expiresOn, file?.let { FilledFile.of(it.source) }).asFilled()
    }

    /** [filled] back after Android closed the app; [gone] is said when its file's copy has gone from the phone. An open form stays. */
    fun reopen(filled: String, gone: ComplianceProblem? = null) {
        if (_ui.value.form != null) return
        val before = readFilled<Filled>(filled) ?: return
        open(
            before.run {
                ComplianceForm(
                    mode, docType, docTypeLabel, title, titleTouched, issuer, reference, cover, hasExpiry, expiresOn,
                    file = file?.source()?.let { PickedComplianceFile(it, it.fileName) },
                )
            },
        )
        if (gone != null && before.file != null && _ui.value.form?.file == null) setFormProblem(gone)
    }

    private fun expiryText(day: String) {
        scope.launch {
            val text = engine.orgComplianceExpiryDayText(day) ?: ""
            _ui.update { ui -> ui.copy(form = ui.form?.takeIf { it.expiresOn == day }?.copy(expiryText = text) ?: ui.form) }
        }
    }

    /**
     * Edits a field; changing the type changes an untouched name to the type's label (iOS `onChange(of: docType)`).
     * Taken while saving too, as iOS's fields are never disabled (`InsuranceAccreditationsView.swift:552`; owner decision
     * 14 Dec, match the iPhone): the save already running writes the form as it was when Save was pressed.
     */
    fun edit(change: (ComplianceForm) -> ComplianceForm) {
        val before = _ui.value.form ?: return
        var after = change(before)
        if (after.docType != before.docType) {
            val type = after.mode.section.documentTypes.firstOrNull { it.key == after.docType }
            after = after.copy(docTypeLabel = type?.label ?: after.docType, title = if (!after.titleTouched && type != null) type.label else after.title)
        }
        _ui.update { it.copy(form = after.copy(problem = null)) }
        if (after.expiresOn != before.expiresOn) expiryText(after.expiresOn)
    }

    /**
     * A file was picked and is about to be copied: the form says so until [pick] or [pickFailed], given the answer (the
     * pick's number). Null: no form is open. A large file from a cloud drive takes a while, and until then nothing showed.
     * It takes the place of one still being copied, so Save never waits for a file that does not come: pick another.
     */
    fun pickStarted(): Int? {
        if (_ui.value.form == null) return null
        _ui.update { ui -> ui.copy(form = ui.form?.copy(reading = true)) }
        return ++picks
    }

    /** Whether the form still waits for the file of [pickStarted]'s answer [pickedFor]: not once it has closed, or another file was picked. */
    private fun wanted(pickedFor: Int): Boolean = pickedFor == picks && _ui.value.form != null

    /**
     * The file picked for [form] ([pickStarted]'s answer): its [facts], `uploadAllowed` on its size, its [copy], then [pick]. No
     * longer [wanted], it is let go at once ([whileWanted]) and nothing is said: it would hold a slow line beside the next one.
     */
    internal suspend fun bring(form: Int, unreadable: String, facts: suspend () -> PickedFacts?, copy: suspend (name: String) -> File?) {
        val stillWanted = { wanted(form) }
        val picked = whileWanted(stillWanted, facts) ?: return pickFailed(ComplianceProblem.Words(unreadable), form)
        picked.size?.let { size -> refusalBeforeCopy(picked.name, picked.type, size) }?.let { return pickFailed(it, form) }
        val copied = whileWanted(stillWanted) { copy(picked.name) } ?: return pickFailed(ComplianceProblem.Words(unreadable), form)
        // A file the picker gives no name keeps an empty name: `orgComplianceFileName` then names it from its stored path.
        pick(PickedComplianceFile(UploadSource(copied, picked.name, picked.type, photo = picked.type?.startsWith("image/") == true), picked.name), form)
    }

    /**
     * Before copying a picked file whose size the picker gave: why `uploadAllowed` already refuses it, e.g. over 10 MB.
     * Null: copy it.
     */
    suspend fun refusalBeforeCopy(fileName: String, declaredType: String?, sizeBytes: Long): ComplianceProblem? =
        when (val checked = editor.checkFileBeforeCopy(fileName, declaredType, sizeBytes)) {
            null, is UploadCheckResult.Allowed -> null
            is UploadCheckResult.Refused -> ComplianceProblem.Words(checked.message)
            UploadCheckResult.RulesUnavailable -> ComplianceProblem.RulesUnavailable
        }

    /**
     * Makes the picked copy ready to upload ([preparePick]: `uploadAllowed` for `org_compliance_document`, a photo drawn
     * again) and keeps it, replacing an earlier pick. A refused copy is deleted. Works while saving
     * too, as iOS (owner decision 14 Dec, Q-compliance): the earlier pick is then deleted only if the save is not
     * uploading it ([uploading]); the save deletes it when it ends (known issue #138). [pickedFor]: [pickStarted]'s answer.
     */
    fun pick(file: PickedComplianceFile, pickedFor: Int = picks) {
        scope.launch {
            val ready = when (val made = preparePick(file.source, editor.picks, redraw)) {
                is PreparedPick.Ready -> file.copy(source = made.source)
                is PreparedPick.Refused -> return@launch pickFailed(ComplianceProblem.Words(made.message), pickedFor)
                PreparedPick.Unreadable -> return@launch pickFailed(ComplianceProblem.PhotoUnreadable, pickedFor)
                PreparedPick.RulesUnavailable -> return@launch pickFailed(ComplianceProblem.RulesUnavailable, pickedFor)
            }
            val earlier = _ui.value.form?.file
            if (_ui.value.form == null || pickedFor != picks) {
                delete(ready)
                return@launch
            }
            _ui.update { ui -> ui.copy(form = ui.form?.copy(file = ready, problem = null, reading = false)) }
            earlier?.takeIf { it != ready && it != uploading }?.let(::delete)
        }
    }

    /** A pick refused, or one that could not be read (the picker's file is gone), said on the form still waiting for it ([pickedFor]). */
    fun pickFailed(problem: ComplianceProblem, pickedFor: Int = picks) {
        if (pickedFor == picks) _ui.update { ui -> ui.copy(form = ui.form?.copy(problem = problem, reading = false)) }
    }

    /**
     * Save: the rulebook's form check, then the file, then the editor's write (iOS `OrgComplianceDocumentForm.submit`).
     * The save sends the form as it was when Save was pressed, file included (iOS :614–627). Once saved the form closes
     * and every file it held goes, a newer pick included (iOS `dismiss()`, :632). A failed save keeps the form with its
     * newer pick, if any (iOS :629–630), and deletes the file it tried if the form no longer holds it.
     */
    fun save() {
        val form = _ui.value.form ?: return
        if (!form.mayPressSave) return
        _ui.update { it.copy(form = form.copy(saving = true, problem = null)) }
        _failed.value = null
        uploading = form.file
        saving = scope.launch {
            val problem = run(form)
            uploading = null
            val now = _ui.value.form?.file
            if (problem == null) {
                form.file?.let(::delete)
                now?.takeIf { it != form.file }?.let(::delete)
            } else {
                form.file?.takeIf { it != now }?.let(::delete)
            }
            _ui.update { ui ->
                val current = ui.form ?: return@update ui
                if (problem == null) ui.copy(form = null) else ui.copy(form = current.copy(saving = false, problem = problem))
            }
            _failed.value = late(problem, form.title)
        }
    }

    private suspend fun run(form: ComplianceForm): ComplianceProblem? {
        val section = form.mode.section.key
        val details = form.details()
        val today = editor.todayKey(session) ?: return ComplianceProblem.RulesUnavailable
        val check = editor.detailsError(section, details, today) ?: return ComplianceProblem.RulesUnavailable
        check.value?.let { return ComplianceProblem.Words(it) }
        val file = form.file
        if (form.mode.needsFile && file == null) return ComplianceProblem.ChooseFile
        val outcome = when (val mode = form.mode) {
            is ComplianceFormMode.Add -> editor.add(session, section, details, file!!.source, file.name)
            is ComplianceFormMode.Replace -> editor.replace(session, section, mode.entry.id, details, stored(mode, mode.entry, today).details(), file!!.source, file.name)
            is ComplianceFormMode.Edit -> editor.update(session, section, mode.entry.id, details, stored(mode, mode.entry, today).details())
        }
        Feedback.saved(FeedbackOutcomes.compliance(outcome))
        return problemOf(outcome)
    }

    /**
     * Cancel or Back (both off while saving, as iOS: `.disabled(saving)`, :586, `.interactiveDismissDisabled(saving)`,
     * :598), or a new form: a save still uploading is cancelled (the editor deletes what it uploaded); the picks are
     * deleted, the one the save was uploading included.
     */
    fun closeForm() {
        val sent = uploading
        saving?.cancel()
        saving = null
        uploading = null
        val held = _ui.value.form?.file
        held?.let(::delete)
        sent?.takeIf { it != held }?.let(::delete)
        _ui.update { it.copy(form = null) }
    }

    /**
     * The page has closed: the form, the Remove question, the ticks, the links and a zip still on its way go with it (its files can
     * take as long as they need, known issue #1547). A form being saved stays until its answer has come.
     */
    fun pageClosed() {
        visit++
        loadingLinks?.cancel()
        zipping?.cancel()
        viewing?.cancel()
        if (_ui.value.form != null && saving?.isActive != true) closeForm()
        _ui.update { it.copy(problem = null, opening = null, fileLink = null, removing = null, zipping = false, zip = null, selected = emptySet(), createdLink = null, links = emptyList(), linksRead = false, linksHeading = null, linksProblem = null) }
    }

    /** The page is gone ([scope] is cancelled): stop a save and delete the picks on this thread. */
    fun release() {
        val sent = uploading
        saving?.cancel()
        saving = null
        uploading = null
        val held = _ui.value.form?.file
        held?.source?.file?.delete()
        sent?.takeIf { it != held }?.source?.file?.delete()
        _ui.update { it.copy(form = null) }
    }

    private fun setFormProblem(problem: ComplianceProblem) = _ui.update { it.copy(form = it.form?.copy(problem = problem)) }

    private fun delete(file: PickedComplianceFile) {
        scope.launch(io) { file.source.file.delete() }
    }

    // MARK: - View

    private var viewing: Job? = null

    /**
     * "View" (iOS `open(_:)`): the file's link from Storage ([address]), in [ComplianceUi.fileLink] once the rulebook's
     * `safeExternalUrl` accepts it. Taps while a link is being fetched are ignored; closing the page stops it, so nothing opens
     * by itself at the next visit.
     */
    fun view(entry: ComplianceEntryView, address: suspend (String) -> String) {
        if (viewing?.isActive == true) return
        _ui.update { it.copy(opening = entry.path, problem = null) }
        viewing = scope.launch {
            val (link, problem) = linkOf(entry.path, address)
            _ui.update { it.copy(opening = null, fileLink = link, problem = problem ?: it.problem) }
        }
    }

    private suspend fun linkOf(path: String, address: suspend (String) -> String): Pair<String?, ComplianceProblem?> {
        val url = try {
            withTimeoutOrNull(LINK_TIMEOUT_MS) { address(path) } ?: return null to ComplianceProblem.FileNoConnection
        } catch (e: CancellationException) {
            throw e
        } catch (e: FileLinkUnreachable) {
            return null to ComplianceProblem.FileNoConnection
        } catch (e: Exception) {
            return null to ComplianceProblem.FileCannotOpen // Missing, or no access.
        }
        val safe = engine.safeExternalUrl(url) ?: return null to ComplianceProblem.RulesUnavailable
        return safe.value to if (safe.value == null) ComplianceProblem.FileCannotOpen else null
    }

    /** The link was handed to the phone; [opened] false when no app could open it. */
    fun linkHandled(opened: Boolean) = _ui.update { it.copy(fileLink = null, problem = if (opened) it.problem else ComplianceProblem.FileCannotOpen) }

    // MARK: - Remove

    fun askRemove(entry: ComplianceEntryView) = _ui.update { it.copy(removing = entry, problem = null) }

    fun cancelRemove() = _ui.update { it.copy(removing = null) }

    /** The confirm's Remove (iOS `confirmationDialog`): the editor's transaction, then the file. */
    fun confirmRemove() {
        val entry = _ui.value.removing ?: return
        _ui.update { it.copy(removing = null) }
        _failed.value = null
        scope.launch {
            val outcome = editor.remove(session, entry.section, entry.id)
            Feedback.saved(FeedbackOutcomes.compliance(outcome))
            val problem = problemOf(outcome)
            _ui.update { it.copy(problem = problem, selected = if (problem == null) it.selected - key(entry) else it.selected) }
            _failed.value = late(problem, entry.title)
        }
    }

    // MARK: - Ticks and the zip

    fun key(entry: ComplianceEntryView): String = "${entry.section}:${entry.id}"

    fun toggle(entry: ComplianceEntryView) = _ui.update {
        val k = key(entry)
        it.copy(selected = if (k in it.selected) it.selected - k else it.selected + k)
    }

    /** The ticked documents that still exist, in page order (iOS `selectedDocuments`). */
    fun chosen(page: CompliancePage): List<ComplianceEntryView> =
        page.sections.flatMap { section -> section.entries.filter { key(it) in _ui.value.selected } }

    private var zipping: Job? = null

    /** Download zip: the ticked documents through [ComplianceZipper]; a ready zip goes to the share sheet once. Closing the page stops it. */
    fun downloadZip(page: CompliancePage) {
        val chosen = chosen(page)
        if (chosen.isEmpty() || _ui.value.zipping || _ui.value.sharing) return
        _ui.update { it.copy(zipping = true, problem = null) }
        zipping = scope.launch {
            val outcome = zipper.zip(chosen.map { ComplianceZipItem(it.path, it.fileName, it.title) }, page.todayKey)
            _ui.update {
                when (outcome) {
                    is ComplianceZipOutcome.Ready -> it.copy(zipping = false, zip = outcome.file)
                    is ComplianceZipOutcome.Offline -> it.copy(zipping = false, problem = ComplianceProblem.Words(outcome.message))
                    ComplianceZipOutcome.RulesUnavailable -> it.copy(zipping = false, problem = ComplianceProblem.RulesUnavailable)
                    is ComplianceZipOutcome.TooMany -> it.copy(zipping = false, problem = ComplianceProblem.ZipTooMany(outcome.max))
                    is ComplianceZipOutcome.TooLarge -> it.copy(zipping = false, problem = ComplianceProblem.Words(outcome.message))
                    is ComplianceZipOutcome.NotDownloaded -> it.copy(zipping = false, problem = ComplianceProblem.ZipNotDownloaded(outcome.title))
                    is ComplianceZipOutcome.CannotOpen -> it.copy(zipping = false, problem = ComplianceProblem.ZipCannotOpen(outcome.title))
                    ComplianceZipOutcome.Failed -> it.copy(zipping = false, problem = ComplianceProblem.ZipFailed)
                }
            }
        }
    }

    /** The zip was handed to the share sheet. */
    fun zipShared() = _ui.update { it.copy(zip = null) }

    // MARK: - Share links

    private var loadingLinks: Job? = null

    /** Counts the page's visits: an address that comes after the page closed is not kept for the next one. */
    private var visit = 0

    /**
     * Reads the links that are on (iOS `loadLinks`): when the page opens, once the connection is back, and after a change.
     * [quiet]: only a list that came is shown, and [notOff]'s problem stays while that link is still in it. While the links
     * can't be reached the website is not asked: a list read before stays, and without one the page says why there is none.
     */
    fun loadLinks(quiet: Boolean = false, notOff: String? = null) {
        loadingLinks?.cancel()
        loadingLinks = scope.launch {
            if ((quiet || _ui.value.linksRead) && sharer.gate() != ActionGate.Enabled) return@launch
            val list = sharer.list(session)
            val heading = (list as? ComplianceShareResult.Done)?.let { engine.orgComplianceShareLinksHeading(it.value.size) }
            val result = if (list is ComplianceShareResult.Done && heading == null) ComplianceShareResult.RulesUnavailable else list
            // The list no longer has it: it was turned off after all, so there is nothing to say over the app.
            if (notOff != null && result is ComplianceShareResult.Done && result.value.none { it.id == notOff }) _failed.value = null
            _ui.update {
                when {
                    result is ComplianceShareResult.Done ->
                        it.copy(links = result.value, linksRead = true, linksHeading = heading, linksProblem = it.linksProblem?.takeIf { notOff != null && result.value.any { row -> row.id == notOff } })
                    quiet -> it
                    else -> it.copy(linksProblem = problemOf(result))
                }
            }
        }
    }

    /** Create share link (iOS `createLink`): the ticked documents, which stay ticked. What went wrong is said where the zip says it. */
    fun createLink(page: CompliancePage) {
        val chosen = chosen(page)
        if (chosen.isEmpty() || !_ui.value.mayShare) return
        _ui.update { it.copy(sharing = true, problem = null) }
        _failed.value = null
        val asked = visit
        scope.launch {
            val result = sharer.create(session, page.documents, chosen.map(::key))
            Feedback.saved(result is ComplianceShareResult.Done)
            _ui.update {
                if (result is ComplianceShareResult.Done) it.copy(sharing = false, createdLink = result.value.takeIf { visit == asked })
                else it.copy(sharing = false, problem = problemOf(result))
            }
            _failed.value = late(problemOf(result), about = null)
            if (result is ComplianceShareResult.Done) loadLinks()
            // Without a clear answer it is never said to be made, but it may be there and on: the list then has it, to turn off.
            else if (result is ComplianceShareResult.Said && result.maybeDone) loadLinks(quiet = true)
        }
    }

    /** Turn off (iOS `revoke`, which asks no question first). */
    fun turnOffLink(link: ComplianceShareLinkRow) {
        if (!_ui.value.mayShare) return
        _ui.update { it.copy(sharing = true) }
        _failed.value = null
        scope.launch {
            val result = sharer.revoke(session, link.id)
            val off = result is ComplianceShareResult.Done
            Feedback.saved(off)
            // The list read next has the number again; without an answer the heading waits for that.
            val heading = if (off) engine.orgComplianceShareLinksHeading(_ui.value.links.count { it.id != link.id }) else null
            _ui.update { ui ->
                if (off) ui.copy(sharing = false, createdLink = ui.createdLink?.takeIf { it.id != link.id }, links = ui.links.filter { it.id != link.id }, linksHeading = heading, linksProblem = null)
                else ui.copy(sharing = false, linksProblem = problemOf(result))
            }
            _failed.value = late(problemOf(result), about = null)
            if (off) loadLinks()
            // It may be off all the same: the list says so.
            else if (result is ComplianceShareResult.Said && result.maybeDone) loadLinks(quiet = true, notOff = link.id)
        }
    }

    private fun problemOf(result: ComplianceShareResult<*>): ComplianceProblem? = when (result) {
        is ComplianceShareResult.Done<*> -> null
        is ComplianceShareResult.Said -> ComplianceProblem.Words(result.message)
        ComplianceShareResult.RulesUnavailable -> ComplianceProblem.RulesUnavailable
    }

    fun dismissProblem() = _ui.update { it.copy(problem = null) }

    private fun problemOf(outcome: ComplianceOutcome): ComplianceProblem? = when (outcome) {
        ComplianceOutcome.Saved -> null
        is ComplianceOutcome.Offline -> ComplianceProblem.Words(outcome.message)
        ComplianceOutcome.RulesUnavailable -> ComplianceProblem.RulesUnavailable
        is ComplianceOutcome.Refused -> ComplianceProblem.Words(outcome.message)
        is ComplianceOutcome.Failed -> ComplianceProblem.SaveFailed(outcome.message)
    }
}
