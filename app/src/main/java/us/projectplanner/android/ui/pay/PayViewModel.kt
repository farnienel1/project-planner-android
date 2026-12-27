package us.projectplanner.android.ui.pay

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import us.projectplanner.android.R
import us.projectplanner.android.data.BookingHours
import us.projectplanner.android.data.BookingHoursAsked
import us.projectplanner.android.data.BookingRemoval
import us.projectplanner.android.data.BookingRemovalAsked
import us.projectplanner.android.data.HoursTyped
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.data.ManagerAction
import us.projectplanner.android.data.ManagerBookingEditor
import us.projectplanner.android.data.ManagerLabourLine
import us.projectplanner.android.data.ManagerSaveOutcome
import us.projectplanner.android.data.ManagerSheetRequest
import us.projectplanner.android.data.ManagerTimesheetSaver
import us.projectplanner.android.data.NoteUi
import us.projectplanner.android.data.OwnEntriesRequest
import us.projectplanner.android.data.OwnEntryOutcome
import us.projectplanner.android.data.OwnEntryRef
import us.projectplanner.android.data.OwnSheetEntries
import us.projectplanner.android.data.OwnSignRequest
import us.projectplanner.android.data.OwnRevisionOutcome
import us.projectplanner.android.data.OwnTimesheetEntriesSaver
import us.projectplanner.android.data.OwnNote
import us.projectplanner.android.data.OwnTimesheetNotes
import us.projectplanner.android.data.OwnTimesheetRevisions
import us.projectplanner.android.data.OwnTimesheetSaver
import us.projectplanner.android.data.NotSavedNotice
import us.projectplanner.android.data.NoticePages
import us.projectplanner.android.data.PayData
import us.projectplanner.android.data.PayLoad
import us.projectplanner.android.data.PayeClaimEditor
import us.projectplanner.android.data.PayeClaims
import us.projectplanner.android.data.PersonalAuditsPage
import us.projectplanner.android.data.PersonalSiteAuditData
import us.projectplanner.android.data.ReviewerChangesUndo
import us.projectplanner.android.data.ScheduleHoursChoice
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.EntryReviewOutcome
import us.projectplanner.android.data.FetchMode
import us.projectplanner.android.data.organizationLogoUrl
import us.projectplanner.android.data.AmountEditOutcome
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetEntry
import us.projectplanner.android.data.SignPage
import us.projectplanner.android.data.TimesheetEntryReviewer
import us.projectplanner.android.data.TimesheetEntryAmountEditor
import us.projectplanner.android.data.TimesheetEntryKinds
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.TimesheetAmountEditLists
import us.projectplanner.android.rulebook.englishDayKeyText
import us.projectplanner.android.rulebook.payeCustomRange
import us.projectplanner.android.rulebook.payeRangeButtonLabel
import us.projectplanner.android.ui.feedback.FeedbackDecision
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import us.projectplanner.android.ui.nav.OpenPages
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.pay.claims.AuditCopyPdf
import us.projectplanner.android.ui.pay.claims.ClaimEvidencePhotoMaker
import us.projectplanner.android.ui.pay.claims.ClaimFormController
import us.projectplanner.android.ui.pay.claims.ClaimFormWork
import us.projectplanner.android.ui.pay.claims.ClaimReportPages
import us.projectplanner.android.ui.pay.claims.ClaimReportPdf
import us.projectplanner.android.ui.pay.claims.ClaimWords
import us.projectplanner.android.ui.pay.claims.ClaimsController
import us.projectplanner.android.ui.pay.claims.OwnEntryFormWork
import us.projectplanner.android.ui.pay.claims.PayeClaimFormWork
import us.projectplanner.android.ui.pay.claims.startAgain
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.schedulewizard.HoursReview
import us.projectplanner.android.ui.schedulewizard.WizardHoursSheet
import us.projectplanner.android.ui.schedulewizard.WizardHoursSheetInput
import us.projectplanner.android.ui.session.PageSends
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.site.SiteAuditReportController
import us.projectplanner.android.ui.site.SiteAuditReportImages
import java.io.File
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import us.projectplanner.android.data.RevisionOutcome
import us.projectplanner.android.data.TimesheetNotSaved
import us.projectplanner.android.data.TimesheetRevisions
import us.projectplanner.android.data.startedAgain

/**
 * The pay pages' data for the session: one [PayData] (its listeners shared by every pay page) and one state per open
 * page. Every answer is the rulebook's; this only turns it into [PageState] for the shared page parts.
 */
@HiltViewModel
class PayViewModel @Inject constructor(
    private val editor: PayeClaimEditor,
    private val reviewer: TimesheetEntryReviewer,
    private val amountEditor: TimesheetEntryAmountEditor,
    private val ownSaver: OwnTimesheetSaver,
    private val managerSaver: ManagerTimesheetSaver,
    private val bookingEditor: ManagerBookingEditor,
    private val changesUndo: ReviewerChangesUndo,
    private val revisions: TimesheetRevisions,
    private val entriesSaver: OwnTimesheetEntriesSaver,
    private val ownRevisions: OwnTimesheetRevisions,
    private val ownNotes: OwnTimesheetNotes,
    private val notSaved: TimesheetNotSaved,
    private val fetcher: StoredFileFetcher,
    private val lateRefusals: LateRefusals,
    private val sends: PageSends,
    @ApplicationContext private val context: Context,
) : ViewModel(), StartsAgain {
    private var data: PayData? = null
    private var opened: String? = null
    private val states = HashMap<String, StateFlow<PageState<Any?>>>()
    private var engine: RulebookEngine? = null
    private var session: Session? = null
    private var listener: PlannedListener? = null
    private var audits: PersonalSiteAuditData? = null
    private val claimControllers = HashMap<String, ClaimsController>()
    private val claimForms = HashMap<String, Pair<PayeClaimFormWork, ClaimFormController>>()
    private val reviewSaves = ReviewSaves(viewModelScope, Feedback::saved)
    private val reviewState = reviewSaves.state

    /** The Review Timesheet ✓ / ✕ in progress and the last refusal's words (A67). */
    val review: StateFlow<SheetReviewUi> = reviewState.asStateFlow()

    private val removalState = MutableStateFlow(BookingRemovalUi())

    /** ✕ on a labour line of the sheet under review: the open question, or what came of it. */
    val removal: StateFlow<BookingRemovalUi> = removalState.asStateFlow()

    private val hoursState = MutableStateFlow<LineHoursSheet?>(null)

    /** Counts the visits of a sheet ([startAgain]): a question or a sheet asked for on one that has closed never opens over the next. */
    private var visits = 0

    /** The sheets and claims lists the open pages show ([shows]). */
    private val shown = ShownPages()
    private var openPages: OpenPages? = null

    /** ⚙ on a labour line of the sheet under review: its open Edit Hours sheet. */
    val hoursSheet: StateFlow<LineHoursSheet?> = hoursState.asStateFlow()

    private val signState = MutableStateFlow(SheetSignUi())

    /** Signing your own timesheet: the save in progress and the last refusal's words (A65). */
    val signing: StateFlow<SheetSignUi> = signState.asStateFlow()

    private val correctionState = MutableStateFlow(SheetCorrectionUi())

    /** Starting an update to your own exported timesheet: what is running and the last refusal's words (A65). */
    val correcting: StateFlow<SheetCorrectionUi> = correctionState.asStateFlow()

    private val versionState = MutableStateFlow<VersionToOpen?>(null)

    /** Another version of a pay run, for the timesheet page it was asked on ([OpensVersion]). */
    val versionToOpen: StateFlow<VersionToOpen?> = versionState.asStateFlow()

    /** It has taken that page's place. */
    fun versionOpened() {
        versionState.value = null
    }

    private val entryForms: OwnEntryForms = OwnEntryForms(
        viewModelScope,
        engine = { engine },
        noAnswer = { context.getString(R.string.engine_failed) },
        work = { entries, entry, start ->
            val engine = engine
            val session = session
            if (engine == null || session == null) null
            else OwnEntryFormWork(
                engine, entriesSaver, session, entries.request, entry, start, entries.form,
                unconfirmed = context.getString(R.string.pay_entry_unconfirmed),
                onSaved = { removed -> entrySaved(entries.request, removed) },
                lastSaveLost = { notSaved.lastSaveLost(session, entries.request.documentId) },
            )
        },
        controller = ::claimFormController,
    )
    private val entriesState: MutableStateFlow<OwnEntriesUi> = entryForms.entries

    private fun entrySaved(request: OwnEntriesRequest, signatureRemoved: String?) =
        entriesState.update { it.saved(request.documentId, signatureRemoved, request.warned) }

    /** Changing the price work and expenses of your own timesheet: what is running and the last answer's words (A65). */
    val ownEntries: StateFlow<OwnEntriesUi> = entriesState.asStateFlow()

    /** The notes to the line manager this phone holds, by sheet ([noteOf], A65). */
    val notes: StateFlow<Map<String, NoteUi>> get() = ownNotes.shown

    fun noteOf(note: OwnNote, held: Map<String, NoteUi>): NoteUi? = session?.let { held[OwnTimesheetNotes.key(it, note.request)] }

    fun noteShown(note: OwnNote) { session?.let { ownNotes.opened(it, note) } }

    /** Over the text on the page: the stored one, unless this phone held one already. */
    fun noteTyped(note: OwnNote, text: String) { session?.let { ownNotes.typed(it, note.request, seen = note.stored, text = text) } }

    fun noteRetry(note: OwnNote) { session?.let { ownNotes.retry(it, note.request) } }

    fun noteKeepMine(note: OwnNote) { session?.let { ownNotes.keepMine(it, note.request) } }

    fun noteDropMine(note: OwnNote) { session?.let { ownNotes.dropMine(it, note.request) } }

    private val entryFormState: MutableStateFlow<OwnEntryForm?> = entryForms.form

    /** The open Add / Edit form of the person's own timesheet; kept here so it outlives a rotation or the camera. */
    val entryForm: StateFlow<OwnEntryForm?> = entryFormState.asStateFlow()

    /** Finds the timesheet or payrun a notice names; set by [open]. */
    internal lateinit var noticePages: NoticePages
        private set

    val online: StateFlow<Boolean> get() = entriesSaver.online

    init {
        // Claim picks left by a process that was killed mid-form (a day old or more).
        viewModelScope.launch(Dispatchers.IO) {
            val dayAgo = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            claimFolder().listFiles()?.filter { it.lastModified() < dayAgo }?.forEach { it.delete() }
        }
    }

    fun open(session: Session, shared: SessionDataViewModel) {
        open(session, shared.engine, shared.listener, shared.openPages) {
            PayData(shared.engine, shared.organization(session), shared.listener, session, viewModelScope, platformConfig = shared.platformConfigSnapshots, bankHolidays = shared.bankHolidays, needDays = { shared.need("teamTimesheets", it) })
        }
    }

    /** [open], from what it takes of the session's data; [payData] makes the pay pages' own, once a session. */
    internal fun open(session: Session, engine: RulebookEngine, listener: PlannedListener, openPages: OpenPages?, payData: () -> PayData) {
        val key = "${session.uid}/${session.organizationId}"
        if (opened == key) return
        opened = key
        states.clear()
        claimControllers.clear()
        claimForms.values.forEach { (_, form) -> form.close() }
        claimForms.clear()
        reviewSaves.clear()
        removalState.value = BookingRemovalUi()
        hoursState.value?.sheet?.cancel()
        signState.value = SheetSignUi()
        correctionState.value = SheetCorrectionUi()
        versionState.value = null
        closeEntryForm()
        entriesState.value = OwnEntriesUi()
        overtimeSharing.value = OvertimeReportSharing()
        shown.clear()
        this.openPages = openPages
        this.engine = engine
        this.session = session
        this.listener = listener
        data = payData()
        noticePages = NoticePages(engine, session, data!!, listener)
        audits = PersonalSiteAuditData(engine, listener, session, viewModelScope)
    }

    /** The viewer's temporary folder (`cache/viewer`, shared through `ViewerFileProvider`; swept hourly). */
    fun viewerFolder(): File = File(context.cacheDir, "viewer")

    /**
     * Claim evidence picked but not uploaded yet (`cache/claims`): its own folder, so the viewer's one-hour sweep of
     * `cache/viewer` never removes a pick while its form is open. The form deletes its picks when it closes.
     */
    fun claimFolder(): File = File(context.cacheDir, "claims").apply { mkdirs() }

    /** The page of [visit] shows the sheet or claims list [id]: once that page closes, what was said and left unsent there goes ([startAgain]). */
    fun shows(visit: String, id: String) = shown.add(visit, id)

    /** The claim list's controller for [key] (a page and its arguments), kept while the pay pages are open. */
    fun claims(key: String): ClaimsController = claimControllers.getOrPut(key) {
        val session = session ?: error("PayViewModel.open first")
        val engine = engine ?: error("PayViewModel.open first")
        val listener = listener ?: error("PayViewModel.open first")
        val brands = PayReportBrands(engine, SiteAuditReportImages(engine, fetcher)) {
            organizationLogoUrl(engine, listener, session.organizationId, SiteAuditReportController.LOGO_TIMEOUT_MS)
        }
        val pdf = ClaimReportPdf(
            engine, session.timeZone,
            fetch = { fetcher.fetch(it, FetchMode.Document) },
            brand = { brands.load(it, right = ClaimReportPages.MARGIN + ClaimReportPages.WIDTH, maxWidth = ClaimReportPages.WIDTH / 2) },
            folder = ::viewerFolder,
        )
        ClaimsController(engine, editor, session, viewModelScope, pdf) { lateRefusals.refusedFor(session, it) }
    }

    /** The saved overtime report being shared from Past PAYE payruns, kept here so a turned phone goes on with it, until the page closes ([savedReports]). */
    internal val overtimeSharing = MutableStateFlow(OvertimeReportSharing())

    /** The PDF of a saved overtime report on Past PAYE payruns; null when it could not be made ([OvertimeReportMaker.make]). */
    suspend fun overtimeReportPdf(report: OvertimeReportShare): File? {
        val engine = engine ?: return null
        val brand = PayReportBrands.overtime(engine, fetcher, listener ?: return null, session?.organizationId ?: return null)
        return OvertimeReportMaker(engine, brand, folder = { OvertimeReportPdf.folder(context) }).make(report)
    }

    /**
     * The Add / Edit form of the page [key], kept here (as [claims]) so it and a save in progress outlive a rotation or
     * the camera recreating the activity. [claims] is the page's latest state.
     */
    fun claimForm(key: String, kind: String, claims: PayeClaims): ClaimFormController =
        claimForms.getOrPut(key) {
            val work = PayeClaimFormWork(engine ?: error("PayViewModel.open first"), editor, session ?: error("PayViewModel.open first"), kind, claims)
            work to claimFormController(work)
        }.let { (work, form) ->
            work.claims = claims
            form
        }

    private fun claimFormController(work: ClaimFormWork): ClaimFormController {
        val engine = engine ?: error("PayViewModel.open first")
        val session = session ?: error("PayViewModel.open first")
        val photos = ClaimEvidencePhotoMaker(engine, work::checkEvidence, session.timeZone, ::claimFolder, context.getString(R.string.pay_claims_photo_unreadable))
        return ClaimFormController(
            work, viewModelScope,
            prepare = photos::prepare,
            photoName = { context.getString(R.string.pay_claims_photo_name, it) },
            fileNotChecked = context.getString(R.string.pay_claims_file_not_checked),
            sends = sends.turn(session, work.sendKind),
            late = { lateRefusals.refusedFor(session, it) },
        )
    }

    /**
     * Custom date range's two days in order (`payeCustomRange(start, end)`, G71; iOS `CanonicalBusinessEngine.payeCustomRange`).
     * Null when the engine had no answer; a null value when the rulebook refused the days.
     */
    suspend fun customRange(start: String, end: String): Answered<Pair<String, String>>? = engine?.payeCustomRange(start, end)

    /** A day of Custom date range in the rulebook's words, "17 Dec 2026" (`englishDayKeyText` `dayShortMonthYear`); null with no answer. */
    suspend fun dayText(dayKey: String): String? = engine?.englishDayKeyText(dayKey, "dayShortMonthYear")?.takeIf(String::isNotBlank)

    /** The words on Custom date range's button, "View Price work" (`payeRangeButtonLabel`); null with no answer. */
    suspend fun rangeButtonLabel(kind: String): String? = engine?.payeRangeButtonLabel(kind)?.takeIf(String::isNotBlank)

    /** The rulebook's claim words for [kind]; null when the engine had no answer. */
    suspend fun claimWords(kind: String): ClaimWords? = engine?.let { ClaimWords.load(it, kind) }

    /** The signed-in person's personal site audits (for "Add site audit": only audits that already exist, owner Q36). */
    fun personalAudits(): Flow<SiteState<PersonalAuditsPage>> = audits?.page ?: error("PayViewModel.open first")

    /**
     * The session and engine "Create Personal Site Audit" opens with from a claim's "Add site audit" list (wave 5 Q36,
     * wave 7 slice 1). Null before [open].
     */
    fun auditCreateContext(): Pair<Session, RulebookEngine>? {
        val session = session ?: return null
        val engine = engine ?: return null
        return session to engine
    }

    /** Makes the frozen PDF copy of a personal site audit. */
    fun auditCopy(): AuditCopyPdf {
        val session = session ?: error("PayViewModel.open first")
        return AuditCopyPdf(engine ?: error("PayViewModel.open first"), fetcher, session.timeZone, ::claimFolder)
    }

    /**
     * A reviewer's ✓ or ✕ on one price work or expense entry of [sheet] ([TimesheetEntryReviewer], or [managerSave] with the
     * labour on the page), online only. One at a time ([ReviewSaves]); the page redraws from the listener once it is written.
     * A refusal's words stay until the next decision.
     */
    fun decide(sheet: SheetDetail, entry: SheetEntry, decision: String) {
        sheet.manager?.let { return managerSave(it.request, SheetReviewUi.key(entry), ManagerAction.Decide(amountList(entry), entry.id, decision)) }
        val session = session ?: return
        reviewSaves.save(sheet.documentId, SheetReviewUi.key(entry)) {
            val request = sheet.review?.request ?: return@save ReviewAnswer(context.getString(R.string.engine_failed))
            when (val outcome = reviewer.decide(session, request, entry.kind, entry.id, decision)) {
                EntryReviewOutcome.Saved -> kept(session, sheet.documentId, wrote = true)
                EntryReviewOutcome.AlreadySaved -> kept(session, sheet.documentId, wrote = false)
                is EntryReviewOutcome.Offline -> ReviewAnswer(outcome.message)
                EntryReviewOutcome.RulesUnavailable -> ReviewAnswer(context.getString(R.string.engine_failed))
                is EntryReviewOutcome.Gone -> ReviewAnswer(outcome.message)
                is EntryReviewOutcome.Changed -> ReviewAnswer(outcome.message, closes = true)
                EntryReviewOutcome.NoLongerDecidable -> ReviewAnswer(context.getString(R.string.pay_review_not_now))
                is EntryReviewOutcome.Failed -> ReviewAnswer(outcome.message)
            }
        }
    }

    /** The server has it: "saved", unless somebody else changed the same thing, so it was not kept ([notSaved] says what). */
    private fun kept(session: Session, documentId: String, wrote: Boolean): ReviewAnswer =
        ReviewAnswer(null, wrote = wrote, feedback = FeedbackDecision.save(succeeded = !notSaved.lastSaveLost(session, documentId)))

    /**
     * A reviewer's new amount on one price work or expense entry of [sheet] ([TimesheetEntryAmountEditor]:
     * `timesheetReviewAmountEdit` then `timesheetSavePlan`, online only). One save at a time, as [decide]; the rule's
     * refusal words stay until the next save. Its box closes as [managerSave]'s.
     */
    fun editAmount(sheet: SheetDetail, entry: SheetEntry, text: String) {
        sheet.manager?.let { return managerSave(it.request, SheetReviewUi.key(entry), ManagerAction.Amount(amountList(entry), entry.id, text)) }
        val session = session ?: return
        reviewSaves.save(sheet.documentId, SheetReviewUi.key(entry)) {
            val request = sheet.review?.request ?: return@save ReviewAnswer(context.getString(R.string.engine_failed))
            when (val outcome = amountEditor.edit(session, request, entry.kind, entry.id, text)) {
                AmountEditOutcome.Saved -> kept(session, sheet.documentId, wrote = true)
                AmountEditOutcome.AlreadySaved -> kept(session, sheet.documentId, wrote = false)
                is AmountEditOutcome.Offline -> ReviewAnswer(outcome.message)
                AmountEditOutcome.RulesUnavailable -> ReviewAnswer(context.getString(R.string.engine_failed))
                is AmountEditOutcome.Gone -> ReviewAnswer(outcome.message)
                is AmountEditOutcome.Refused -> ReviewAnswer(outcome.message)
                is AmountEditOutcome.Changed -> ReviewAnswer(outcome.message, closes = true)
                AmountEditOutcome.NoLongerDecidable -> ReviewAnswer(context.getString(R.string.pay_review_amount_not_now))
                AmountEditOutcome.SignedCopyNeeded -> ReviewAnswer(context.getString(R.string.pay_review_amount_signed_copy))
                is AmountEditOutcome.Failed -> ReviewAnswer(outcome.message)
            }
        }
    }

    /** The reviewer opened a ⚙ box or the Sign Off page on the sheet [documentId] (again): as [signOpened]. */
    fun reviewOpened(documentId: String) {
        reviewState.value = reviewState.value.opened(documentId)
    }

    /** The person opened the sheet [documentId] to sign it (again): the last refusal's words are answered, unless they ask whether it was saved. */
    fun signOpened(documentId: String) {
        signState.value = signState.value.opened(documentId)
    }

    /**
     * A reviewer's save on the sheet of [request] ([ManagerTimesheetSaver]: signing off, ✓ on a labour line, and ✓ ✕ ⚙ on an
     * entry or a late extra), online only, one at a time ([ReviewSaves]). [key] names what is saving; a refusal's words stay
     * until the next save. What it was pressed in closes ([SheetReviewUi.closed]) once the server has it, or when the sheet
     * changed since that opened ([ManagerSaveOutcome.Changed]), so the new figures are looked at first.
     */
    fun managerSave(request: ManagerSheetRequest, key: String, action: ManagerAction) {
        val session = session ?: return
        val signing = action is ManagerAction.SignOff
        reviewSaves.save(request.documentId, key) {
            val outcome = managerSaver.save(session, request, action)
            if (isLeftUnsaid(action, outcome)) return@save ReviewAnswer(null, feedback = null)
            val message = managerWords(
                outcome,
                notNow = when (action) {
                    is ManagerAction.SignOff -> R.string.pay_manager_sign_not_now
                    is ManagerAction.Amount -> R.string.pay_review_amount_not_now
                    else -> R.string.pay_review_not_now
                },
                unconfirmed = if (signing) R.string.pay_manager_sign_unconfirmed else R.string.pay_manager_save_unconfirmed,
            )
            ReviewAnswer(
                message,
                wrote = outcome == ManagerSaveOutcome.Saved,
                closes = outcome == ManagerSaveOutcome.Saved || outcome == ManagerSaveOutcome.AlreadySaved || outcome is ManagerSaveOutcome.Changed,
                asksWhetherSaved = outcome == ManagerSaveOutcome.Unconfirmed,
                feedback = FeedbackOutcomes.timesheetReview(action, outcome, lost = notSaved.lastSaveLost(session, request.documentId)),
            )
        }
    }

    /** What the reviewer is told of [outcome]; null: nothing. */
    private fun managerWords(outcome: ManagerSaveOutcome, notNow: Int, unconfirmed: Int): String? = when (outcome) {
        ManagerSaveOutcome.Saved, ManagerSaveOutcome.AlreadySaved, ManagerSaveOutcome.Busy -> null
        is ManagerSaveOutcome.BookingChanged -> outcome.message
        is ManagerSaveOutcome.Offline -> outcome.message
        ManagerSaveOutcome.RulesUnavailable -> context.getString(R.string.engine_failed)
        is ManagerSaveOutcome.NotLoaded -> outcome.message
        is ManagerSaveOutcome.Refused -> outcome.message
        is ManagerSaveOutcome.Changed -> outcome.message
        is ManagerSaveOutcome.Gone -> outcome.message
        ManagerSaveOutcome.NotNow -> context.getString(notNow)
        ManagerSaveOutcome.DecisionsPending -> context.getString(R.string.pay_review_pending_lines)
        is ManagerSaveOutcome.Failed -> outcome.message
        ManagerSaveOutcome.Unconfirmed -> context.getString(unconfirmed)
    }

    /** ✕ on a labour line: the rulebook's question before the booking changes ([ManagerBookingEditor.ask]), or why it cannot. */
    fun askRemoval(request: ManagerSheetRequest, line: ManagerLabourLine) {
        val session = session ?: return
        if (reviewSaves.busy(request.documentId)) return
        reviewState.value = SheetReviewUi(documentId = request.documentId, busy = lineKey(line))
        val visit = visits
        viewModelScope.launch {
            val asked = bookingEditor.ask(session, request, line)
            reviewState.value = SheetReviewUi(documentId = request.documentId)
            if (visit != visits) return@launch
            removalState.value = BookingRemovalUi(
                documentId = request.documentId, request = request,
                removal = (asked as? BookingRemovalAsked.Ask)?.removal,
                notice = (asked as? BookingRemovalAsked.No)?.let { removalWords(it.outcome) },
            )
        }
    }

    /** The reviewer agreed to the open question: the booking changes ([ManagerBookingEditor.remove]). */
    fun removeBooking() {
        val session = session ?: return
        val open = removalState.value
        val request = open.request ?: return
        val removal = open.removal ?: return
        if (reviewSaves.busy(request.documentId)) return
        removalState.value = BookingRemovalUi()
        reviewState.value = SheetReviewUi(documentId = request.documentId, busy = lineKey(removal.lineId))
        viewModelScope.launch {
            val outcome = bookingEditor.remove(session, request, removal)
            Feedback.saved(FeedbackOutcomes.reviewBookings(outcome))
            reviewState.value = SheetReviewUi(documentId = request.documentId)
            removalState.value = BookingRemovalUi(documentId = request.documentId, notice = removalWords(outcome))
        }
    }

    /** Cancel changes, agreed to ([ReviewerChangesUndo]). Make changes ends ([SheetReviewUi.closed]) once everything is back as it was. */
    fun cancelChanges(request: ManagerSheetRequest) {
        val session = session ?: return
        if (reviewSaves.busy(request.documentId)) return
        reviewState.value = SheetReviewUi(documentId = request.documentId, busy = CANCEL_KEY)
        viewModelScope.launch {
            val outcome = changesUndo.cancel(session, request)
            Feedback.saved(FeedbackOutcomes.reviewBookings(outcome))
            val undone = outcome is ManagerSaveOutcome.BookingChanged && outcome.complete
            reviewState.value = SheetReviewUi(documentId = request.documentId, closed = CANCEL_KEY.takeIf { undone })
            removalState.value = BookingRemovalUi(documentId = request.documentId, notice = removalWords(outcome))
        }
    }

    /** "Correct this timesheet" on an exported sheet ([TimesheetRevisions.create]): the revision takes the place of the page [visit]. */
    fun createRevision(request: ManagerSheetRequest, visit: String) = revise(request, visit) { revisions.create(it, request) }

    /** "Save changes and send" on a draft revision ([TimesheetRevisions.send]). */
    fun sendRevision(request: ManagerSheetRequest) = revise(request, visit = null) { revisions.send(it, request) }

    /** "Cancel revision", agreed to ([TimesheetRevisions.cancel]): the version it corrected takes the place of the page [visit]. */
    fun cancelRevision(request: ManagerSheetRequest, previousId: String, visit: String) = revise(request, visit) { revisions.cancel(it, request, previousId) }

    private fun revise(request: ManagerSheetRequest, visit: String?, act: suspend (Session) -> RevisionOutcome) {
        val session = session ?: return
        if (reviewSaves.busy(request.documentId)) return
        reviewState.value = SheetReviewUi(documentId = request.documentId, busy = REVISION_KEY)
        viewModelScope.launch {
            val outcome = act(session)
            Feedback.saved(FeedbackOutcomes.timesheetRevision(outcome))
            reviewState.value = SheetReviewUi(documentId = request.documentId)
            when (outcome) {
                is RevisionOutcome.Open -> {
                    outcome.message?.let { removalState.value = BookingRemovalUi(documentId = outcome.documentId, notice = it) }
                    visit?.let { versionState.value = VersionToOpen(it, outcome.documentId) }
                }
                is RevisionOutcome.Told -> removalState.value = BookingRemovalUi(documentId = request.documentId, notice = outcome.message)
                is RevisionOutcome.Stopped -> removalState.value = BookingRemovalUi(
                    documentId = request.documentId,
                    notice = managerWords(outcome.outcome, notNow = R.string.pay_manager_revision_not_now, unconfirmed = R.string.pay_manager_booking_unconfirmed),
                )
            }
        }
    }

    /** The question was turned down, or the notice was read. */
    fun closeRemoval() {
        removalState.value = BookingRemovalUi()
    }

    /** ⚙ on a labour line: its booking's hours ([ManagerBookingEditor.hours]) on the Edit Hours sheet, or why they cannot be changed. */
    fun editHours(request: ManagerSheetRequest, line: ManagerLabourLine) {
        val session = session ?: return
        val engine = engine ?: return
        // One of another sheet, not saved once its page had closed, gives way to this one.
        if (reviewSaves.busy(request.documentId) || hoursState.value?.let { it.documentId == request.documentId || it.saving } == true) return
        val key = lineKey(line)
        reviewState.value = SheetReviewUi(documentId = request.documentId, busy = key)
        val visit = visits
        viewModelScope.launch {
            val asked = bookingEditor.hours(session, request, line)
            reviewState.value = SheetReviewUi(documentId = request.documentId)
            if (visit != visits) return@launch
            when (asked) {
                is BookingHoursAsked.No -> removalState.value = BookingRemovalUi(documentId = request.documentId, notice = removalWords(asked.outcome))
                is BookingHoursAsked.Open -> {
                    hoursState.value?.sheet?.cancel()
                    hoursState.value = LineHoursSheet(request.documentId, hoursSheet(engine, session, request, asked.hours))
                }
            }
        }
    }

    /** The Edit Hours sheet itself, listening to the pay pages' Try again ([PayData.asked]). */
    internal fun hoursSheet(engine: RulebookEngine, session: Session, request: ManagerSheetRequest, hours: BookingHours): WizardHoursSheet {
        fun typed(choice: ScheduleHoursChoice) = HoursTyped(choice.start.orEmpty(), choice.end.orEmpty(), choice.breakRemoved, choice.rate)
        val input = WizardHoursSheetInput(
            dayKeys = listOf(hours.dayKey),
            policies = mapOf(hours.dayKey to hours.policy),
            policyState = hours.policyState,
            organization = hours.organization,
            weekendNotes = emptyList(),
            customWord = hours.customSlot,
            opening = hours.start to hours.end,
            initial = ScheduleHoursChoice(hours.customSlot, hours.start, hours.end, hours.breakRemoved, hours.rate),
            personName = null,
            review = HoursReview(
                subtitle = hours.subtitle,
                note = hours.note,
                overtimeLine = hours.overtimeLine,
                revised = { bookingEditor.preview(session, hours, typed(it)) },
                save = { choice ->
                    val outcome = bookingEditor.saveHours(session, request, hours, typed(choice))
                    Feedback.saved(FeedbackOutcomes.reviewBookings(outcome))
                    if (outcome is ManagerSaveOutcome.BookingChanged) {
                        // Saved: the sheet closes, and the page says where the change went (iOS `reviewBookingNotice`).
                        removalState.value = BookingRemovalUi(documentId = request.documentId, notice = outcome.message)
                        null
                    } else if (outcome == ManagerSaveOutcome.Busy) context.getString(R.string.pay_manager_booking_busy)
                    else removalWords(outcome)
                },
            ),
        )
        return WizardHoursSheet(engine, session.timeZone, viewModelScope, input, data?.asked) { hoursState.value = null }
    }

    private fun removalWords(outcome: ManagerSaveOutcome): String? =
        managerWords(outcome, notNow = R.string.pay_manager_booking_not_now, unconfirmed = R.string.pay_manager_booking_unconfirmed)

    private fun amountList(entry: SheetEntry): String =
        if (entry.kind == TimesheetEntryKinds.PRICE_WORK) TimesheetAmountEditLists.PRICE_WORK else TimesheetAmountEditLists.EXPENSES

    /**
     * The person signs the sheet [page] showed them, with [drawing] (base64 PNG): [OwnTimesheetSaver], online only, one
     * press at a time; the save and its notice finish in the app's scope when the page goes. The answer closes the Sign
     * Timesheet page ([SheetSignUi.closesPage]) once the server has the signature, or when what they sign for changed since they opened it
     * ([SignOutcome.Changed]), so the drawing goes and the next one is made under the figures the sheet shows now. Any
     * other refusal keeps the page and its drawing; its words stay until the page is opened again.
     */
    fun sign(page: SignPage, drawing: String) {
        val session = session ?: return
        if (signState.value.saving) return
        val sheetId = page.request.documentId
        signState.value = SheetSignUi(documentId = sheetId, saving = true)
        viewModelScope.launch {
            val outcome = ownSaver.sign(session, page.request, page.shown, drawing)
            val answer = SignAnswer.of(sheetId, outcome, context::getString)
            Feedback.play(FeedbackOutcomes.timesheetSign(outcome))
            signState.value = answer.ui
        }
    }

    /**
     * The person's own signed copy, frozen with no labour lines, is saved built again ([OwnTimesheetSaver.rebuildSignedCopy]).
     * Nobody pressed anything, so nothing is held back meanwhile; only a refusal's words show, as on the iPhone.
     */
    fun rebuildOwnSignedCopy(request: OwnSignRequest) {
        val session = session ?: return
        viewModelScope.launch {
            val refused = ownSaver.rebuildSignedCopy(session, request) ?: return@launch
            // A signature being saved, and what is already said on this sheet, stay.
            if (signState.value.saving || signState.value.forSheet(request.documentId) != SheetSignUi()) return@launch
            signState.value = SheetSignUi(request.documentId, message = SignAnswer.of(request.documentId, refused, context::getString).ui.message)
        }
    }

    /**
     * "Correct this timesheet" on the exported sheet [sheetId]: makes the update to its latest version [exportedId]
     * ([OwnTimesheetRevisions], online only) or finds it open already. It takes the place of the page [visit], to be signed as any
     * sheet.
     */
    fun startRevision(sheetId: String, exportedId: String, visit: String) {
        val session = session ?: return
        if (correctionState.value.busy) return
        correctionState.value = SheetCorrectionUi(sheetId, busy = true)
        viewModelScope.launch {
            val outcome = ownRevisions.start(session, exportedId)
            Feedback.saved(FeedbackOutcomes.ownRevision(outcome))
            correctionState.value = SheetCorrectionUi.of(sheetId, outcome, context::getString)
            if (outcome is OwnRevisionOutcome.Open) versionState.value = VersionToOpen(visit, outcome.documentId)
        }
    }

    /**
     * Opens the form that adds ([edit] null) or changes one entry of the person's own sheet. Its words are read first: with
     * no answer the sheet says so and no form opens.
     */
    fun openEntry(entries: OwnSheetEntries, kind: String, late: Boolean, edit: OwnEntryRef? = null) =
        // A new entry's id is made once, as iOS (`UUID().uuidString`; `NEW_DOCUMENT_ID_FORM`).
        entryForms.open(entries, edit ?: OwnEntryRef(kind, UUID.randomUUID().toString().uppercase(Locale.ROOT), late), isNew = edit == null)

    /** [OwnEntryForms.reopen]. */
    fun reopenEntry(entries: OwnSheetEntries, filled: String) = entryForms.reopen(entries, filled)

    /** [OwnEntryForms.giveUp]. */
    fun dropWaitingEntry() = entryForms.giveUp()

    /** [OwnEntryForms.goneRead]. */
    fun entryGoneRead() = entryForms.goneRead()

    /**
     * Every timesheet and claims page has closed: the forms and the question left open on them go, as the iPhone's sheets do.
     * One being saved stays until its answer has come, and that answer until its own sheet or list has been open again: another
     * page that opens and closes meanwhile takes nothing of it along.
     */
    override fun startAgain() {
        visits++
        val closed = shown.closed(open = openPages?.visits().orEmpty())
        claimForms.forEach { (key, held) -> if (key in closed && held.second.ui.value?.saving == null) held.second.close() }
        entryForms.pageClosed(closed)
        // What a save said was read on the page, as on the iPhone; not where it asks whether the save was made ([SheetSignUi.opened]).
        signState.value.documentId?.takeIf { it in closed }?.let(::signOpened)
        reviewState.value.documentId?.takeIf { it in closed }?.let(::reviewOpened)
        correctionState.update { if (it.busy || it.documentId !in closed) it else SheetCorrectionUi() }
        claimControllers.startAgain(closed)
        hoursState.value?.pagesClosed(closed)
        // The question, not what an answer said: that is still to be read.
        if (reviewState.value.busy == null && removalState.value.notice == null) closeRemoval()
    }

    /** [OwnEntryForms.close]. */
    fun closeEntryForm() = entryForms.close()

    /** The saved reports on Past PAYE payruns start again once that page has closed ([startAgain] is the timesheets' and claims'). */
    val savedReports = object : StartsAgain {
        override fun startAgain() {
            overtimeSharing.value = OvertimeReportSharing()
            claimControllers.startAgain(claimControllers.keys.filterTo(HashSet()) { it.startsWith(SAVED_CLAIM_REPORTS) })
        }
    }

    /** Deletes one entry of the person's own sheet, once they confirmed ([OwnTimesheetEntriesSaver.delete]). */
    fun deleteEntry(entries: OwnSheetEntries, entry: OwnEntryRef) {
        val session = session ?: return
        if (entriesState.value.busy) return
        val sheetId = entries.request.documentId
        entriesState.update { it.next(sheetId).copy(busy = true) }
        viewModelScope.launch {
            val outcome = entriesSaver.delete(session, entries.request, entry)
            val message = when (outcome) {
                is OwnEntryOutcome.Saved -> null
                is OwnEntryOutcome.Offline -> outcome.message
                OwnEntryOutcome.RulesUnavailable -> context.getString(R.string.engine_failed)
                is OwnEntryOutcome.Refused -> outcome.message ?: context.getString(R.string.pay_claims_delete_failed)
                is OwnEntryOutcome.Failed -> outcome.message?.takeIf(String::isNotBlank) ?: context.getString(R.string.pay_claims_delete_failed)
                OwnEntryOutcome.Unconfirmed -> context.getString(R.string.pay_entry_unconfirmed)
                OwnEntryOutcome.AlreadySaving -> null
            }
            Feedback.play(FeedbackOutcomes.entryDeleted(outcome, lost = notSaved.lastSaveLost(session, sheetId)))
            if (outcome is OwnEntryOutcome.Saved) entrySaved(entries.request, outcome.message)
            else entriesState.update { it.next(sheetId).copy(message = message) }
        }
    }

    /** The timesheet page: the sheet [documentId] of [personId] ([PayData.sheet]). */
    fun sheet(documentId: String, personId: String, start: String?, end: String?): StateFlow<PageState<SheetDetail>> =
        state("sheet|$documentId|$personId|$start|$end") { it.sheet(documentId, personId, start, end) }.also { reviewSaves.page(documentId, it) }

    /** What saves of the sheet [documentId] could not keep, until it is closed ([closeNotSaved]) or saved (rulebook 1.190.0, point 41). */
    fun notSaved(documentId: String): Flow<NotSavedNotice?> = session?.let { notSaved.notice(it, documentId) } ?: flowOf(null)

    fun closeNotSaved(documentId: String) {
        session?.let { notSaved.close(it, documentId) }
    }

    /** The live state of one page, made once per [key] (a page and its arguments). */
    @Suppress("UNCHECKED_CAST")
    fun <T> state(key: String, make: (PayData) -> Flow<PayLoad<T>>): StateFlow<PageState<T>> =
        states.getOrPut(key) {
            val source = data ?: error("PayViewModel.open first")
            make(source).startedAgain(source.asked) { it == PayLoad.RulesUnavailable }.map { it.page() }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)
        } as StateFlow<PageState<T>>
}

/**
 * The sheets and claims lists each open page shows, by the visit of the page ([us.projectplanner.android.ui.nav.Page.visit]): a page
 * can take another one's place in one step, and what the new one shows has not closed then.
 */
internal class ShownPages {
    private val byVisit = HashMap<String, MutableSet<String>>()

    fun add(visit: String, id: String) {
        byVisit.getOrPut(visit) { HashSet() }.add(id)
    }

    /** What the pages showed that have closed since this was last asked, now that the visits [open] are the open ones. */
    fun closed(open: Set<String>): Set<String> = (byVisit.keys - open).flatMapTo(HashSet()) { byVisit.remove(it).orEmpty() }

    fun clear() = byVisit.clear()
}

/** A rulebook load as the shared page state. */
fun <T> PayLoad<T>.page(): PageState<T> = when (this) {
    PayLoad.Loading -> PageState.Loading
    PayLoad.RulesUnavailable -> PageState.RulesUnavailable
    is PayLoad.Ready -> PageState.Ready(value, offline, unread)
}

/** The version [documentId] of a pay run, to take the place of the timesheet page it was asked on: [visit] is that page's (`Page.visit`). */
data class VersionToOpen(val visit: String, val documentId: String)

/** The Edit Hours sheet open over the sheet [documentId]. */
class LineHoursSheet(val documentId: String, val sheet: WizardHoursSheet) {
    val saving: Boolean get() = sheet.ui.value.review?.saving == true

    /** What is left once the pages of the sheets [closed] have closed: one being saved, and one whose save failed after its own page had, with what was chosen. */
    internal fun afterClosing(closed: Set<String>): LineHoursSheet? = takeIf { documentId !in closed || saving }

    /** The pages of the sheets [closed] have closed: this one with them, unless [afterClosing] leaves it. */
    internal fun pagesClosed(closed: Set<String>) {
        if (afterClosing(closed) == null) sheet.cancel()
    }
}

/** The start of the key ([PayViewModel.claims]) of the saved claim reports on Past PAYE payruns. */
internal const val SAVED_CLAIM_REPORTS = "claimReports|"

/** ✕ on a labour line of the sheet [documentId]: the question that is open ([removal]), or what to tell the reviewer ([notice]). */
data class BookingRemovalUi(
    val documentId: String? = null,
    val request: ManagerSheetRequest? = null,
    val removal: BookingRemoval? = null,
    val notice: String? = null,
) {
    /** This state on the page of [sheetId]: empty when it belongs to another sheet. */
    fun forSheet(sheetId: String): BookingRemovalUi = if (documentId == sheetId) this else BookingRemovalUi()
}

/**
 * Review Timesheet's save state for the sheet [documentId]: the entry being saved ([key]) and the last refusal's words.
 * Another sheet's page ignores it ([forSheet]).
 */
data class SheetReviewUi(
    val documentId: String? = null,
    val busy: String? = null,
    val message: String? = null,
    /** The entry the last ⚙ save was for ([key]): its refusal shows in that entry's open box. */
    val entryKey: String? = null,
    /** [message] says the last save may or may not have been made: it stays until the next one. */
    val asksWhetherSaved: Boolean = false,
    /** What the last save closed ([rememberReviewOpen]): the box of this entry ([key]), the Sign Off page ([SIGN_KEY]), or Make changes ([CANCEL_KEY]). */
    val closed: String? = null,
) {
    /** This state on the page of [sheetId]: empty when it belongs to another sheet. */
    fun forSheet(sheetId: String): SheetReviewUi = if (documentId == sheetId) this else SheetReviewUi()

    /** A ⚙ box, the Sign Off page or Make changes of the sheet [sheetId] is opened (again): the last refusal is answered, as [SheetSignUi.opened]. */
    fun opened(sheetId: String): SheetReviewUi = if (documentId == sheetId && busy == null && !asksWhetherSaved) SheetReviewUi() else this

    companion object {
        fun key(entry: SheetEntry): String = "${entry.kind}:${entry.id}"
    }
}
