package us.projectplanner.android.ui.pay

import us.projectplanner.android.ui.session.PageSends
import us.projectplanner.android.data.LateRefusals
import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import us.projectplanner.android.data.BookingHours
import us.projectplanner.android.data.DocumentRead
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.EntryReviewRequest
import us.projectplanner.android.data.ManagerAction
import us.projectplanner.android.data.ManagerBookingEditor
import us.projectplanner.android.data.ManagerSheetRequest
import us.projectplanner.android.data.ManagerTimesheetSaver
import us.projectplanner.android.data.NoteDraft
import us.projectplanner.android.data.NoteDrafts
import us.projectplanner.android.data.ObjectStore
import us.projectplanner.android.data.OrganizationData
import us.projectplanner.android.data.OwnEntriesRequest
import us.projectplanner.android.data.OwnEntryFormData
import us.projectplanner.android.data.OwnEntryRef
import us.projectplanner.android.data.OwnEntryWords
import us.projectplanner.android.data.OwnLabourInputs
import us.projectplanner.android.data.OwnSheetEntries
import us.projectplanner.android.data.OwnTimesheetEntriesSaver
import us.projectplanner.android.data.OwnTimesheetNotes
import us.projectplanner.android.data.OwnTimesheetRevisions
import us.projectplanner.android.data.OwnTimesheetSaver
import us.projectplanner.android.data.PayData
import us.projectplanner.android.data.PayeClaimEditor
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.PlannedRows
import us.projectplanner.android.data.ReviewerChangesUndo
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetEntry
import us.projectplanner.android.data.SheetReview
import us.projectplanner.android.data.SheetReviewer
import us.projectplanner.android.data.StorageUploader
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.data.TimesheetEntryAmountEditor
import us.projectplanner.android.data.TimesheetEntryDecisions
import us.projectplanner.android.data.TimesheetEntryReviewer
import us.projectplanner.android.data.TimesheetNotSaved
import us.projectplanner.android.data.TimesheetRevisions
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.pictures.ShadowNoFirebase
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.ReviewedBooking
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.TimesheetAmountEditLists
import us.projectplanner.android.ui.endAll
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackEvent
import us.projectplanner.android.ui.feedback.FeedbackHaptic
import us.projectplanner.android.ui.feedback.FeedbackPlaying

/**
 * Rulebook 1.190.0 (point 41): the server has the sheet, but somebody else changed the same thing, so this save of it was not
 * kept ([TimesheetNotSaved]). The page says what; the phone must not play "saved". The savers are the app's own; the rulebook's
 * answers are stand-ins. On Robolectric, for the view model's words and folders.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, shadows = [ShadowNoFirebase::class])
class PayViewModelNotKeptTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    /** The next saves cannot keep the entry they change. */
    private var lost = false

    /** Somebody signed the sheet, and their line manager has not yet. */
    private val stored = json("""{"userId":"sam","exportedAtStored":false,"expenseEntries":[{"id":"e1","title":"Parking","amount":12.5,"managerDecision":"pending","managerRevisedAmount":null}]}""")

    private val answers: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "syncWriteAllowed" to { JsonPrimitive(true) },
        "writeMetadataFields" to { a -> JsonObject(mapOf("updatedBy" to a[0], "updatedFrom" to a[1])) },
        "EDIT_OF_MISSING_DOCUMENT_MESSAGE" to { JsonPrimitive("It has gone.") },
        "offlineAvailability" to { JsonPrimitive("onlineOnly") },
        "timesheetDocumentSubjectId" to { JsonPrimitive("sam") },
        "timesheetLoadedSheet" to { a -> a[0] },
        "parseTimesheetStatusFields" to { a -> a[0] },
        "isTimesheetExported" to { JsonPrimitive(false) },
        "isTimesheetManagerSigned" to { JsonPrimitive(false) },
        "isTimesheetFullySigned" to { JsonPrimitive(false) },
        "isTimesheetAwaitingSignOff" to { JsonPrimitive(true) },
        "timesheetLineReviewActionsAllowed" to { JsonPrimitive(true) },
        "timesheetSnapshotReady" to { json("""{"ready":true,"failed":false,"message":null}""") },
        "parsePayrollTimePolicyState" to { json("{}") },
        "timesheetPayrollLines" to { json("""{"lines":[],"calculationFailed":false}""") },
        "personSignatureName" to { JsonPrimitive("Pat Lee") },
        "signedTimesheetChangeForPeriod" to { JsonNull },
        "signedTimesheetActions" to { json("""{"personMaySignAgain":false,"lineManagerMayCounterSign":true,"mayExport":true,"mayGenerateInvoice":true,"rebuildSnapshot":false}""") },
        "timesheetLateExtrasDecidable" to { JsonPrimitive(false) },
        "timesheetMakeChangesAction" to { JsonNull },
        "timesheetRevisionReviewerMayEditBookings" to { JsonPrimitive(false) },
        "timesheetSnapshotStep" to { json("""{"collectLines":false,"rebuildSnapshot":false,"refreshSignedMoney":false}""") },
        "timesheetSignedSnapshot" to { JsonNull },
        "canEditTimesheetEntry" to { json("""{"allowed":true,"message":null}""") },
        "timesheetOwnerEntriesNext" to { a -> JsonObject(mapOf("sheet" to a[0].jsonObject.getValue("sheet"), "signatureRemoved" to JsonPrimitive(false))) },
        "timesheetSavePlan" to { json(if (lost) """{"action":"none","notSaved":[{"kind":"expense","title":"Parking","what":"decision"}]}""" else """{"action":"none"}""") },
    )

    private val unanswered = mutableSetOf<String>()
    private val engine = object : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            answers[function]?.let { RuleAnswer.Value(it(args)) } ?: RuleAnswer.NoAnswer("not canned: $function").also { unanswered += function }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private object Listener : PlannedListener {
        /** Try again, as the pay pages hear it. */
        val asks = MutableSharedFlow<Unit>()
        override val retryAsks: Flow<Unit> get() = asks
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    /** Holds the one sheet. The plan writes nothing over it here. */
    private val sink = object : WriteSink {
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = "TIMESTAMP($epochMs)"
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun errorCode(error: Throwable): String? = null
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = onComplete(runCatching {
            body(object : TransactionScope {
                override fun read(path: String): JsonObject? = stored.takeIf { path == "organizations/org1/settings/t1" }
                override fun set(path: String, fields: Map<String, Any?>) = error("not here")
                override fun update(path: String, fields: Map<String, Any?>) = error("not here")
                override fun setMerge(path: String, fields: Map<String, Any?>) = error("not here")
                override fun delete(path: String) = error("not here")
            })
        }.exceptionOrNull())
    }

    private object Store : ObjectStore {
        override suspend fun put(path: String, file: java.io.File, contentType: String) = error("not here")
        override suspend fun delete(path: String) = error("not here")
    }

    private object Reader : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead = DocumentRead.Missing
        override suspend fun serverOnly(path: String): DocumentRead = DocumentRead.Missing
    }

    private object Drafts : NoteDrafts {
        override fun put(key: String, draft: NoteDraft) = Unit
        override fun get(key: String): NoteDraft? = null
        override fun remove(key: String) = Unit
        override fun clear() = Unit
    }

    private val models = mutableListOf<PayViewModel>()

    /** The pay pages as [uid] has them open, with the one [TimesheetNotSaved] the savers and the view model share. */
    private fun model(uid: String): PayViewModel {
        val app = RuntimeEnvironment.getApplication()
        val session = Session(uid, "$uid@example.test", "org1", "Acme", "Europe/London", "manager", json("""{"id":"$uid"}"""), json("{}"))
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val writer = FirestoreWriter(engine, sink, PendingWrites())
        val gate = OfflineGate(engine)
        val online = MutableStateFlow(true)
        val notSaved = TimesheetNotSaved(engine)
        val uploader = StorageUploader(engine, Store)
        val entries = OwnTimesheetEntriesSaver(engine, writer, uploader, gate, online, scope, notSaved = notSaved)
        val undo = ReviewerChangesUndo(engine, writer, gate, online, scope)
        return PayViewModel(
            PayeClaimEditor(engine, writer, NewRecordSaver(engine, writer, scope), Reader, uploader, gate, online),
            TimesheetEntryReviewer(engine, writer, gate, online, notSaved = notSaved),
            TimesheetEntryAmountEditor(engine, writer, gate, online, notSaved = notSaved),
            OwnTimesheetSaver(engine, writer, gate, online, scope),
            ManagerTimesheetSaver(engine, writer, gate, online, scope, notSaved = notSaved),
            ManagerBookingEditor(engine, writer, gate, online, ReplaySessionContext(), scope),
            undo,
            TimesheetRevisions(engine, writer, gate, online, scope, undo),
            entries,
            OwnTimesheetRevisions(engine, writer, gate, online, scope),
            OwnTimesheetNotes(entries, Drafts, scope),
            notSaved,
            StoredFileFetcher(engine, { error("not here") }, { _, _ -> error("not here") }, { app.cacheDir }),
            LateRefusals(),
            PageSends(MutableStateFlow(uid), uid, Dispatchers.Unconfined),
            app,
        ).also { model ->
            models += model
            model.open(session, engine, Listener, openPages = null) {
                PayData(engine, OrganizationData(engine, Listener, session, flowOf(null), flowOf(emptyList()), scope), Listener, session, scope)
            }
        }
    }

    private val played = mutableListOf<String>()
    private val before = Feedback.player

    @Before fun listen() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        Feedback.player = object : FeedbackPlaying {
            override fun play(event: FeedbackEvent) { played += event.name }
            override fun playHaptic(haptic: FeedbackHaptic) { played += haptic.name }
            override fun soundsEnabled() = true
        }
    }

    @After fun reset() {
        Feedback.player = before
        endAll(models)
        Dispatchers.resetMain()
    }

    /** What is played as [save] is done three times, and the second of them was not kept; [done] waits for its end. */
    private fun playedFor(model: PayViewModel, done: suspend (PayViewModel) -> Unit, save: (PayViewModel) -> Unit): List<String> = runBlocking {
        for (kept in listOf(true, false, true)) {
            lost = !kept
            save(model)
            withTimeout(10_000) { done(model) }
        }
        played
    }

    private val who = SheetReviewer(reviewer = true, subjectSelfSigned = false)

    /** A report asked for on Past PAYE payruns is not shared by itself at the next visit of the page. */
    @Test fun aReportAskedForGoesWithItsPage() {
        val model = model("pat")
        model.overtimeSharing.value = OvertimeReportSharing(OvertimeReportShare(json("{}"), "2026-10-26", "2026-11-25"))
        model.startAgain()
        assertEquals("another page closed", "2026-10-26", model.overtimeSharing.value.report?.start)
        model.savedReports.startAgain()
        assertEquals(OvertimeReportSharing(), model.overtimeSharing.value)
    }

    @Test fun aDecisionThatWasNotKeptIsNotToldAsSaved() {
        val parking = SheetEntry("e1", "Parking", "", "2026-12-04", "£12.50", "pending", kind = "expense")
        val sheet = SheetDetail(
            documentId = "t1", personName = "Sam", startDayKey = "2026-11-30", endDayKey = "2026-12-06", revisionLabel = "", exists = true, bucket = "awaiting",
            operativeSigned = true, operativeSignedBy = "Sam", operativeSignedDayKey = "2026-12-07", managerSigned = false, managerSignedBy = "", managerSignedDayKey = null,
            payVisible = true, priceWork = emptyList(), expenses = listOf(parking), labourTotal = null, extrasTotal = null, total = null, managerNote = null,
            review = SheetReview(who, canDecide = true, request = EntryReviewRequest("t1", "sam", listOf("sam"), "2026-11-30", "2026-12-06", who, shown = stored)),
        )
        val played = playedFor(model("mia"), done = { it.review.first { ui -> ui.busy == null } }) { it.decide(sheet, parking, TimesheetEntryDecisions.APPROVED) }
        assertEquals("$unanswered", listOf("SUCCESS", "ACTION_REFUSED", "SUCCESS"), played)
    }

    /** Sam's sheet, as the line manager has it open. */
    private fun managersRequest(): ManagerSheetRequest {
        val inputs = OwnLabourInputs(
            person = json("""{"id":"sam"}"""), payProfile = null, aliasUserIds = null, roster = listOf(json("""{"id":"sam"}""")), bookings = emptyList(), managerSiteBookings = emptyList(),
            operatives = emptyList(), jobs = emptyList(), payRateHistory = emptyList(), organization = json("{}"), bookingsLoaded = true, bookingsFailed = false,
            bookingsFromServer = true, payProfileLoaded = true, rateHistoryLoaded = true,
        )
        return ManagerSheetRequest("t1", "sam", listOf("sam"), "2026-11-30", "2026-12-06", inputs, who, stored)
    }

    @Test fun aLineManagersSaveThatWasNotKeptIsNotToldAsSaved() {
        val request = managersRequest()
        val approve = ManagerAction.Decide(TimesheetAmountEditLists.EXPENSES, "e1", TimesheetEntryDecisions.APPROVED)
        val played = playedFor(model("mia"), done = { it.review.first { ui -> ui.busy == null } }) { it.managerSave(request, "expense:e1", approve) }
        assertEquals("$unanswered", listOf("SUCCESS", "ACTION_REFUSED", "SUCCESS"), played)
    }

    /** Try again under "Couldn't load the rules" on Edit Hours is the page's own (known issue #1894): the rulebook is asked once more. */
    @Test fun tryAgainReachesTheHoursSheet() = runBlocking {
        val session = Session("mia", "mia@example.test", "org1", "Acme", "Europe/London", "manager", json("""{"id":"mia"}"""), json("{}"))
        val hours = BookingHours(
            lineId = "l1", dayKey = "2026-12-02", subtitle = "Wed 2 Dec", overtimeLine = false, start = "07:30", end = "16:00", breakRemoved = false, slotKnown = true, rate = null,
            customSlot = "CUSTOM_HOURS", organizationRate = 1.5, note = "", currency = "GBP", policy = json("{}"), policyState = json("{}"), organization = json("{}"),
            booking = ReviewedBooking("bookings", "b1"), stored = json("{}"), linesInput = json("{}"),
        )
        val sheet = model("mia").hoursSheet(engine, session, managersRequest(), hours)
        withTimeout(10_000) { sheet.ui.first { it.rulesUnavailable } }
        unanswered.clear()
        Listener.asks.emit(Unit)
        assertTrue("$unanswered", "isWeekendDayKey" in unanswered)
    }

    @Test fun aDeletionThatWasNotKeptIsNotToldAsSaved() {
        val entries = OwnSheetEntries(
            request = OwnEntriesRequest("t1", "sam", listOf("sam"), "2026-11-30", "2026-12-06", selfSigned = false, shown = stored),
            mayAdd = true, mayAddLate = false, mayEdit = true, lockedMessage = null, changeWarning = null,
            words = OwnEntryWords("", "Delete this entry?", "Edit", "Delete", ""), late = emptyList(), starts = emptyMap(),
            form = OwnEntryFormData(json("{}"), emptyList(), emptyList(), "2026-12-11"),
        )
        val played = playedFor(model("sam"), done = { it.ownEntries.first { ui -> !ui.busy } }) { it.deleteEntry(entries, OwnEntryRef("expense", "e1")) }
        assertEquals("$unanswered", listOf("TIMESHEET_SAVED", "ACTION_REFUSED", "TIMESHEET_SAVED"), played)
    }
}
