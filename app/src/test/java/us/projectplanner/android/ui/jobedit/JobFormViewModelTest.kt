package us.projectplanner.android.ui.jobedit

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.ClientEditing
import us.projectplanner.android.data.ClientInput
import us.projectplanner.android.data.ClientSave
import us.projectplanner.android.data.FormManager
import us.projectplanner.android.data.JobCreatedNotices
import us.projectplanner.android.data.JobEditor
import us.projectplanner.android.data.JobFormContext
import us.projectplanner.android.data.JobFormInput
import us.projectplanner.android.data.JobFormState
import us.projectplanner.android.data.JobSaveOutcome
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.JobFormProgress
import us.projectplanner.android.rulebook.JobManagerCandidate
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.endAll
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.nav.SessionModels

/**
 * The form's presentation (iOS `applyMutualExclusion`, `pickerRows`, `applyingPicks`). The required count, its message
 * and whether Save may be pressed are `jobFormRequiredProgress`'s answer (rulebook 1.128.0, P222), shown as given.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class JobFormViewModelTest {
    private val mo = JobManagerCandidate("u-mo", listOf("u-mo"), "mo@example.com", "Mo Manager", "manager")
    private val al = JobManagerCandidate("u-al", listOf("u-al"), "al@example.com", "Al Admin", "admin")
    private val former = FormManager(id = "old-id", candidateId = null, name = "Fay Former", email = "fay@example.com", note = "Former manager — no longer a manager")
    private val moOnForm = FormManager(id = "MO-STORED", candidateId = "u-mo", name = "Mo Manager", email = "mo@example.com", note = null)

    private val full = JobFormInput(
        jobNumber = "P-1", siteName = "High Street", addressLine1 = "1 High St", townCity = "London", postcode = "SW1X 9HR",
        startDayKey = "2027-01-01", endDayKey = "2027-01-15", clientId = "c1", managers = listOf(moOnForm),
    )

    private fun context(job: JsonObject? = null, collection: String = "projects") = JobFormContext(
        collection = collection, job = job, canChangeManagers = true, candidates = listOf(mo, al), assigned = emptyList(),
        clients = listOf(JsonObject(mapOf("id" to JsonPrimitive("c1"), "name" to JsonPrimitive("Acme")))),
        jobTypes = listOf("CAT A"), today = "2027-01-01", openedType = "",
    )

    private val complete = RequiredCheck.Answer(JobFormProgress(emptyList(), 7, 7, null, true))
    private val incomplete = RequiredCheck.Answer(
        JobFormProgress(listOf("siteName", "managers"), 5, 7, "Fill the 7 required fields to continue", false),
    )

    private fun present(required: RequiredCheck, job: JsonObject? = null, input: JobFormInput = full, baseline: JobFormInput? = null, offline: String? = null) =
        JobFormViewModel.present(
            JobFormState.Ready(context(job)), input, 14, "0 months, 14 days", required, offline, busy = false, refusals = JobFormRefusals(), baseline = baseline,
        ) as JobFormUi.Ready

    /** Known issue #1410: the managers sheet said there is nobody to choose of a people list this phone never read. */
    @Test fun peopleThatWereNotReadAreToldToTheManagersSheet() {
        val ui = JobFormViewModel.present(
            JobFormState.Ready(context().copy(candidates = emptyList(), candidatesUnread = NotRead.WAITING, clientsUnread = NotRead.FAILED, jobTypesUnread = NotRead.WAITING)), full, 14, "0 months, 14 days", incomplete, null,
            busy = false, refusals = JobFormRefusals(), baseline = null,
        ) as JobFormUi.Ready
        assertEquals(NotRead.WAITING, ui.candidatesUnread)
        assertEquals("the menus say it too", NotRead.FAILED to NotRead.WAITING, ui.clientsUnread to ui.jobTypesUnread)
    }

    @Test fun theCountAndMessageAreTheRulebooks() {
        val ui = present(incomplete)
        assertEquals(5, ui.requiredFilled)
        assertEquals(7, ui.requiredTotal)
        assertEquals("Fill the 7 required fields to continue", ui.requiredMessage)
        assertFalse(ui.canSave)
        assertFalse(ui.rulesUnanswered)
    }

    @Test fun aCompleteCreateMaySave() {
        val ui = present(complete)
        assertTrue(ui.canSave)
        assertNull(ui.requiredMessage)
    }

    @Test fun withoutTheRulebooksAnswerSaveStaysGreyed() {
        val asking = present(RequiredCheck.Asking)
        assertFalse(asking.canSave)
        assertEquals(0, asking.requiredTotal)
        val none = present(RequiredCheck.NoAnswer)
        assertFalse(none.canSave)
        assertTrue(none.rulesUnanswered)
    }

    @Test fun anEditSavesOnlyAChange() {
        val job = JsonObject(mapOf("id" to JsonPrimitive("job1")))
        assertFalse(present(complete, job = job, baseline = full).canSave)
        assertTrue(present(complete, job = job, baseline = full.copy(siteName = "Old")).canSave)
        assertEquals("0 months, 14 days", present(complete, job = job).durationText)
    }

    @Test fun offlineNothingSaves() {
        assertFalse(present(complete, offline = "Connect to the internet to change this").canSave)
    }

    @Test fun switchingToAPinKeepsTheAddressAsideAndBringsItBack() {
        val (pinMode, kept) = JobFormViewModel.switchLocation(full, pin = true, backup = null)
        assertTrue(pinMode.usesPin)
        assertEquals("", pinMode.addressLine1)
        assertEquals("", pinMode.postcode)
        assertEquals(full, kept)
        val (back, _) = JobFormViewModel.switchLocation(pinMode, pin = false, backup = kept)
        assertFalse(back.usesPin)
        assertEquals("1 High St", back.addressLine1)
        assertEquals("SW1X 9HR", back.postcode)
    }

    @Test fun switchingBackFromASetPinClearsItAndLeavesTheAddressEmpty() {
        val pinned = full.copy(usesPin = true, addressLine1 = "", townCity = "", postcode = "", latitude = 51.5, longitude = -0.1)
        val (back, _) = JobFormViewModel.switchLocation(pinned, pin = false, backup = full)
        assertNull(back.latitude)
        assertNull(back.longitude)
        assertEquals("", back.addressLine1)
    }

    @Test fun pickRowsListTheFormFirstThenCandidatesOnce() {
        val rows = JobFormViewModel.pickerRows(listOf(moOnForm, former), listOf(mo, al))
        assertEquals(listOf("u-mo", "old-id", "u-al"), rows.map { it.key })
        assertEquals("Former manager — no longer a manager", rows[1].note)
    }

    @Test fun applyingPicksKeepsTheStoredSpellingAndAddsNewOnesInListOrder() {
        val picked = JobFormViewModel.applyingPicks(listOf(moOnForm, former), listOf(mo, al), setOf("u-mo", "u-al"))
        assertEquals(listOf("MO-STORED", "u-al"), picked.map { it.id })
        assertEquals("u-al", picked[1].candidateId)
    }

    @Test fun untickingEveryoneLeavesNoManagers() {
        assertTrue(JobFormViewModel.applyingPicks(listOf(moOnForm), listOf(mo), emptySet()).isEmpty())
    }

    /** The job document and the form's checks are the rulebook's since 1.128.0 (web P222–P224): the ways in are on. */
    @Test fun theWaysInAreOnNowTheRulebookBuildsTheJob() {
        assertTrue(JobEditFlags.ENABLED)
    }

    /** A new job's id is made in the save: a second tap, while it saves or while the page closes, makes no second job. */
    @Test fun aSecondTapOnSaveMakesOneJob() = runTest {
        val saving = JobFormSaving()
        var saves = 0
        val first = async { saving.once { saves++; delay(100); JobSaveOutcome.Saved } }
        runCurrent()
        assertTrue(saving.busy.value)
        assertNull("while it saves", saving.once { saves++; JobSaveOutcome.Saved })
        assertEquals(JobSaveOutcome.Saved, first.await())
        assertTrue(saving.closed.value)
        assertNull("while the page closes", saving.once { saves++; JobSaveOutcome.Saved })
        assertEquals(1, saves)
    }

    @Test fun aSaveThatFailedCanBePressedAgain() = runTest {
        val saving = JobFormSaving()
        assertEquals(JobSaveOutcome.Failed("no answer"), saving.once { JobSaveOutcome.Failed("no answer") })
        assertFalse(saving.closed.value)
        assertFalse(saving.busy.value)
        assertEquals(JobSaveOutcome.PendingSync(null), saving.once { JobSaveOutcome.PendingSync(null) })
        assertTrue(saving.closed.value)
    }

    /** The page goes to the reason at each refusal, so the same reason twice has to be told apart. */
    @Test fun theSameRefusalTwiceIsTwoRefusals() {
        val changed = JobSaveOutcome.Refused("Somebody else changed this job.")
        val once = JobFormRefusals().after(changed)
        assertEquals(JobFormRefusals(JobFormError.Message("Somebody else changed this job."), 1), once)
        assertEquals("saving again takes the reason away", JobFormRefusals(null, 1), once.cleared())
        assertEquals(once.copy(count = 2), once.cleared().after(changed))
        assertEquals(JobFormRefusals(JobFormError.Failed(null), 2), once.cleared().after(JobSaveOutcome.Failed(null)))
        assertEquals("a save is no refusal", once.cleared(), once.cleared().after(JobSaveOutcome.Saved))
    }

    @Test fun aSaveThatBreaksOffCanBePressedAgain() = runTest {
        val saving = JobFormSaving()
        assertTrue(runCatching { saving.once { error("broken off") } }.isFailure)
        assertFalse(saving.busy.value)
        assertFalse(saving.closed.value)
        assertEquals(JobSaveOutcome.Saved, saving.once { JobSaveOutcome.Saved })
    }

    /** Known issue #817: after one saved job, "New project" and Edit closed at once for the rest of the session. */
    @Test fun openedAgainAfterASaveTheFormStaysOpen() = runTest {
        for (route in listOf(Routes.JOB_CREATE, Routes.JOB_EDIT)) {
            val pages = SessionModels(::JobFormSaving)
            val first = pages.open(route, "id" to "p1", "kind" to "projects")
            first.once { JobSaveOutcome.Saved }
            assertTrue(first.closed.value)
            pages.nav.back()
            assertFalse("$route would close at once", pages.open(route, "id" to "p1", "kind" to "projects").closed.value)
        }
    }

    /** Known issue #817: each visit's form went on reading the organisation's lists until sign-out. */
    @Test fun oncePageClosesTheFormReadsNothingMore() = runTest(UnconfinedTestDispatcher()) {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val engine = NoAnswers()
        val editor = JobEditor(
            engine, FirestoreWriter(engine, NoWrites, PendingWrites()), OfflineGate(engine), MutableStateFlow(true),
            JobCreatedNotices { error("nothing is saved here") }, backgroundScope,
        )
        val model = JobFormViewModel(editor, NoClients)
        try {
            val pageOpen = MutableStateFlow(true)
            val states = MutableStateFlow<JobFormState>(JobFormState.Loading)
            model.readWhile(pageOpen, states, engine)
            backgroundScope.launch { model.ui.collect {} }
            assertEquals(1, states.subscriptionCount.value)
            states.value = JobFormState.NotAllowed
            val shown = model.ui.value
            assertFalse(shown is JobFormUi.Loading)
            pageOpen.value = false
            assertEquals("closed: nothing is read", 0, states.subscriptionCount.value)
            states.value = JobFormState.Loading
            assertEquals(shown, model.ui.value)
        } finally {
            endAll(listOf(model))
            Dispatchers.resetMain()
        }
    }

    /** Known issue #792. Fails without the fix: the form's first day had no answer, and Try again never asked for it. */
    @Test fun aFormThatCouldNotStartStartsOnTryAgain() = runTest(UnconfinedTestDispatcher()) {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val engine = NoAnswers()
        val editor = JobEditor(
            engine, FirestoreWriter(engine, NoWrites, PendingWrites()), OfflineGate(engine), MutableStateFlow(true),
            JobCreatedNotices { error("nothing is saved here") }, backgroundScope,
        )
        val model = JobFormViewModel(editor, NoClients)
        val retries = ReadRetries()
        try {
            model.readWhile(MutableStateFlow(true), MutableStateFlow<JobFormState>(JobFormState.Ready(context())), engine, retries.asked)
            backgroundScope.launch { model.ui.collect {} }
            assertEquals(JobFormUi.RulesUnavailable, model.ui.value)
            engine.texts["jobFormDefaultEndDay"] = "2027-01-15"
            retries.askAndWait()
            runCurrent()
            assertFalse("${model.ui.value}", model.ui.value == JobFormUi.RulesUnavailable)
        } finally {
            endAll(listOf(model))
            Dispatchers.resetMain()
        }
    }

    /** And so do the words on its Save, while what is on the form stays. */
    @Test fun saveIsAskedAboutAgainOnTryAgain() = runTest(UnconfinedTestDispatcher()) {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val engine = NoAnswers().apply { texts["jobFormDefaultEndDay"] = "2027-01-15" }
        val editor = JobEditor(
            engine, FirestoreWriter(engine, NoWrites, PendingWrites()), OfflineGate(engine), MutableStateFlow(true),
            JobCreatedNotices { error("nothing is saved here") }, backgroundScope,
        )
        val model = JobFormViewModel(editor, NoClients)
        val retries = ReadRetries()
        try {
            model.readWhile(MutableStateFlow(true), MutableStateFlow<JobFormState>(JobFormState.Ready(context())), engine, retries.asked)
            backgroundScope.launch { model.ui.collect {} }
            model.edit { it.copy(siteName = "High Street") }
            runCurrent()
            assertTrue((model.ui.value as JobFormUi.Ready).rulesUnanswered)
            engine.progress = JsonObject(mapOf(
                "missing" to JsonArray(listOf(JsonPrimitive("managers"))), "filled" to JsonPrimitive(6), "total" to JsonPrimitive(7),
                "firstError" to JsonPrimitive("Please assign at least one manager"), "complete" to JsonPrimitive(false),
            ))
            retries.askAndWait()
            runCurrent()
            val shown = model.ui.value as JobFormUi.Ready
            assertFalse(shown.rulesUnanswered)
            assertEquals("Please assign at least one manager", shown.requiredMessage)
            assertEquals("High Street", shown.input.siteName)
        } finally {
            endAll(listOf(model))
            Dispatchers.resetMain()
        }
    }

    /** Somebody at the form of [job] (null: a new project), who gets [kept] back. [states]: what is read for it. */
    private fun TestScope.opened(
        engine: NoAnswers, job: JsonObject? = null, kept: String? = null, uid: String = "u1", company: String = "org1",
        states: Flow<JobFormState> = MutableStateFlow(JobFormState.Ready(context(job))),
    ): JobFormViewModel {
        val editor = JobEditor(
            engine, FirestoreWriter(engine, NoWrites, PendingWrites()), OfflineGate(engine), MutableStateFlow(true),
            JobCreatedNotices { error("nothing is saved here") }, backgroundScope,
        )
        return JobFormViewModel(editor, NoClients).also { model ->
            models += model
            // As the page: what was kept is given back as it is drawn, before it opens.
            kept?.let(model::reopen)
            assertEquals("it waits", kept, model.filled())
            model.session = Session(uid, "a@x.test", company, "Org", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
            model.readWhile(MutableStateFlow(true), states, engine)
            backgroundScope.launch { model.ui.collect {} }
        }
    }

    private val models = mutableListOf<JobFormViewModel>()

    private fun keeps(test: suspend TestScope.(NoAnswers) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            test(NoAnswers().apply { texts["jobFormDefaultEndDay"] = "2027-01-15" })
        } finally {
            endAll(models)
            Dispatchers.resetMain()
        }
    }

    private fun JobFormViewModel.shown() = (ui.value as JobFormUi.Ready).input

    /** Android closed the app behind the phone's maps: a new job's form was empty again (finding of 27 Dec). */
    @Test fun aNewJobComesBackAsItWasTyped() = keeps { engine ->
        val first = opened(engine)
        assertNull("nobody has touched it", first.filled())
        first.edit { full }
        first.locationMode(pin = true)
        first.edit { it.copy(latitude = 51.5, longitude = -0.1) }
        val kept = first.filled()!!
        val again = opened(engine, kept = kept)
        assertEquals(first.shown(), again.shown())
        assertEquals("and once more", kept, again.filled())
        again.edit { it.copy(latitude = null, longitude = null) }
        again.locationMode(pin = false)
        assertEquals("the address put aside for the pin too", "1 High St", again.shown().addressLine1)
        // The phone was only turned: the open form stays.
        again.reopen(kept)
        assertEquals("1 High St", again.shown().addressLine1)
    }

    /** New client was back before the form under it: New small works then showed its first client, and the job was saved under that one. */
    @Test fun aClientMadeBeforeNewSmallWorksIsThereIsChosenOnIt() = keeps { chosenOnceThere(it, "smallWorks") }

    @Test fun aClientMadeBeforeNewProjectIsThereIsChosenOnIt() = keeps { chosenOnceThere(it, "projects") }

    private fun TestScope.chosenOnceThere(engine: NoAnswers, collection: String) {
        val ready = JobFormState.Ready(context(collection = collection))
        val states = MutableStateFlow<JobFormState>(JobFormState.Loading)
        val untouched = opened(engine, states = states)
        untouched.clientMade("c9")
        states.value = ready
        assertEquals("c9", untouched.shown().clientId)
        untouched.edit { it.copy(clientId = "c1") }
        states.value = JobFormState.Ready(ready.context.copy(jobTypes = listOf("CAT B")))
        assertEquals("chosen once: another pick stays", "c1", untouched.shown().clientId)

        val kept = opened(engine, states = MutableStateFlow(ready)).also { it.edit { full } }.filled()!!
        val filledIn = opened(engine, kept = kept, states = MutableStateFlow(JobFormState.Loading))
        filledIn.clientMade("c9")
        // Closed again before the form was there: the client is on what is kept.
        val again = opened(engine, kept = filledIn.filled(), states = MutableStateFlow(ready))
        assertEquals(full.copy(clientId = "c9"), again.shown())
        assertNotEquals("theirs alone", "c9", opened(engine, kept = filledIn.filled(), uid = "u2", states = MutableStateFlow(ready)).shown().clientId)
    }

    /** An edit goes on from the job it was opened on, as a form left open does: what somebody else changed since is not written back. */
    @Test fun anEditComesBackOnTheJobItWasOpenedOnAndIsNotKeptOnceSaved() = keeps { engine ->
        fun job(town: String) = JsonObject(mapOf("id" to JsonPrimitive("job1"), "siteName" to JsonPrimitive("High Street"), "townCity" to JsonPrimitive(town)))
        val first = opened(engine, job("London"))
        first.edit { it.copy(siteName = "High Road") }
        val again = opened(engine, job("Leeds"), kept = first.filled())
        assertEquals("High Road" to "London", again.shown().run { siteName to townCity })
        engine.texts["offlineAvailability"] = "onlineOnly"
        engine.progress = JsonObject(mapOf(
            "missing" to JsonArray(emptyList()), "filled" to JsonPrimitive(7), "total" to JsonPrimitive(7), "firstError" to JsonNull, "complete" to JsonPrimitive(true),
        ))
        engine.saved = JsonObject(mapOf(
            "set" to JsonObject(emptyMap()), "remove" to JsonArray(emptyList()), "timestampFields" to JsonArray(emptyList()), "serverTimeFields" to JsonArray(emptyList()),
            "changed" to JsonPrimitive(false),
        ))
        val answers = CompletableDeferred<Unit>().also { engine.slow = it }
        again.save()
        assertNull("not while it is saved: it could be saved twice", again.filled())
        answers.complete(Unit)
        assertEquals("London", (engine.stored?.get("townCity") as? JsonPrimitive)?.content)
        assertTrue(again.closed.value)
        assertNull("nor once it is saved", again.filled())
    }

    /**
     * As a task's form (known issue #1735): what is typed while the job is being saved would be lost, as the page then closes with
     * what was on it when Save was pressed. So nothing is taken until the answer. Fails without the cure.
     */
    @Test fun nothingIsTypedOverAJobThatIsBeingSaved() = keeps { engine ->
        val model = opened(engine)
        model.edit { full }
        engine.texts["offlineAvailability"] = "onlineOnly"
        val answers = CompletableDeferred<Unit>().also { engine.slow = it }
        model.save()
        runCurrent()
        assertTrue((model.ui.value as JobFormUi.Ready).busy)
        model.edit { it.copy(description = "typed while it saves") }
        model.postcode("N1 1AA")
        model.locationMode(pin = true)
        runCurrent()
        assertEquals(full, model.shown())
        // No answer for the new job: it is not saved, and the form can be typed in again.
        answers.complete(Unit)
        runCurrent()
        assertFalse(model.closed.value)
        assertFalse((model.ui.value as JobFormUi.Ready).busy)
        model.edit { it.copy(description = "typed after") }
        runCurrent()
        assertEquals("typed after", model.shown().description)
    }

    @Test fun aKeptJobGoesToNobodyElseAndOneThatCannotBeReadIsDropped() = keeps { engine ->
        val kept = opened(engine).also { it.edit { full } }.filled()!!
        val others = listOf(opened(engine, kept = kept, uid = "u2"), opened(engine, kept = kept, company = "org2"), opened(engine, kept = "not a form"), opened(engine, kept = """{"input":{}}"""))
        for (other in others) {
            assertEquals("", other.shown().siteName)
            assertNull(other.filled())
        }
    }

    /** No answers but [texts], [progress] (`jobFormRequiredProgress`) and [saved] (`jobSaveFields`). */
    private class NoAnswers : RulebookEngine {
        val texts = mutableMapOf<String, String>()
        var saved: JsonObject? = null
        /** The job [saved] was asked with, as it was opened. */
        var stored: JsonObject? = null
        var slow: CompletableDeferred<Unit>? = null
        var progress: JsonObject? = null
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            slow?.await()
            val answer = when (function) {
                "jobFormRequiredProgress" -> progress
                "jobSaveFields" -> saved.also { stored = args[0] as? JsonObject }
                else -> texts[function]?.let { JsonPrimitive(it) }
            }
            return answer?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("not canned: $function")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
    }

    private object NoClients : ClientEditing {
        override val connection = MutableStateFlow(true)
        override suspend fun blocked(): ClientSave? = null
        override fun newClientId() = "NEW"
        override suspend fun create(session: Session, user: JsonObject, id: String, input: ClientInput) = error("not here")
        override suspend fun edit(session: Session, user: JsonObject, opened: JsonObject, input: ClientInput) = error("not here")
        override suspend fun delete(session: Session, user: JsonObject, id: String) = error("not here")
    }

    private object NoWrites : WriteSink {
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = "TIMESTAMP($epochMs)"
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun errorCode(error: Throwable): String? = null
    }
}
