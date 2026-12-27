package us.projectplanner.android.ui.leave

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import us.projectplanner.android.data.AnnualLeaveAdjustedNotices
import us.projectplanner.android.data.AnnualLeaveAdjuster
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.LeaveAdjustBasis
import us.projectplanner.android.data.NoticeReport
import us.projectplanner.android.data.PersonLeaveBooker
import us.projectplanner.android.data.PersonLeaveReads
import us.projectplanner.android.data.PersonLeaveState
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.LeavePageList
import us.projectplanner.android.rulebook.LeavePersonPageLists
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.components.PageState

/**
 * "Adjust leave for this year" when the answer to a Save was lost or late (RULEBOOK §1 "A save whose answer was lost",
 * 1.186.0): what the form shows, what the next press does, and what is left after the form or its page has closed. The
 * rulebook's two functions are stand-ins that name what they were told; core/rulebook LostAnswerRulesTest runs them.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PersonLeaveAdjustTest {
    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    private var notices = 0
    private var lateRefusals = 0
    /** What the server is said to have, when it is looked at. */
    private var outcome = "notSaved"
    /** A rule whose call throws. */
    private var broken: String? = null

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "syncWriteAllowed" to { _ -> JsonPrimitive(true) },
        "writeMetadataFields" to { a -> JsonObject(mapOf("updatedBy" to a[0], "updatedFrom" to a[1])) },
        "offlineAvailability" to { _ -> JsonPrimitive("allowedOffline") },
        "annualLeaveAdjustmentValidationError" to { _ -> JsonNull },
        "annualLeaveAdjustmentCreateFields" to { a -> JsonObject(a[0].jsonObject.filterKeys { it in setOf("userId", "days", "reason", "yearKey", "createdBy") }) },
        "ANNUAL_LEAVE_ADJUSTMENTS_COLLECTION" to { _ -> JsonPrimitive("annualLeaveAdjustments") },
        "annualLeaveAdjustmentSuccessMessage" to { _ -> JsonPrimitive("Annual leave adjusted for Ollie Op.") },
        // With a kept answer the server's copy is compared; else the test says what the look came to.
        "newRecordSaveOutcome" to { a ->
            val read = a[0].jsonObject.getValue("read").jsonObject
            val sent = a[0].jsonObject.getValue("sent").jsonObject
            val stored = read["fields"] as? JsonObject
            JsonPrimitive(if (stored == null) outcome else if (stored["days"] == sent["days"] && stored["reason"] == sent["reason"]) "saved" else "otherSaved")
        },
        "annualLeaveAdjustmentSaveMessage" to { a ->
            val told = a[0].jsonObject
            fun on(key: String) = told[key] == JsonPrimitive(true)
            val what = told.getValue("outcome").jsonPrimitive.content
            if (what == "saved" && !on("kept") && !on("typedSince")) JsonNull
            else JsonPrimitive(listOfNotNull(what, "kept".takeIf(::on), "typedSince".takeIf(::on)).joinToString(" "))
        },
    )

    private inner class Engine : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            if (function == broken) throw IllegalStateException("null cannot be cast to non-null type kotlin.String")
            else rules[function]?.let { RuleAnswer.Value(it(args)) } ?: RuleAnswer.NoAnswer("not canned: $function")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
    }

    /** Holds every write until the test answers it. */
    private class Sink : WriteSink {
        val sets = mutableListOf<Pair<String, Map<String, Any?>>>()
        var answer: ((Throwable?) -> Unit)? = null
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = "TIMESTAMP($epochMs)"
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) {
            sets += path.substringAfterLast('/') to fields
            answer = onComplete
        }
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun errorCode(error: Throwable): String? = "permission-denied"
    }

    private val sink = Sink()
    private val refusal = IllegalStateException("refused")

    private val none = JsonObject(emptyMap())
    private val balance = JsonObject(mapOf(
        "hasAllowance" to JsonPrimitive(true), "remaining" to JsonPrimitive(20), "shownTaken" to JsonPrimitive(5), "shownPending" to JsonPrimitive(0), "carriedForward" to JsonPrimitive(0),
        "allowance" to JsonPrimitive(25), "startDayKey" to JsonPrimitive("2026-01-01"), "endDayKey" to JsonPrimitive("2026-12-31"),
    ))
    private val person: PersonLeaveState = PersonLeaveState.Ready(
        person = JsonObject(mapOf("id" to JsonPrimitive("ollie"), "displayName" to JsonPrimitive("Ollie Op"))), canOpenReport = false, todayKey = "2026-12-24", monthKey = "2026-12",
        dayKinds = emptyMap(), records = emptyList(), bankHolidays = emptyMap(), bankHolidayStatus = HolidayStatus.Loaded, fromCache = false, failedSources = 0,
        balance = shownBalance(balance), adjust = LeaveAdjustBasis("o1", "lee", "ollie", "2026-01-01", none, "Lee Manager", "", none), dayColours = emptyMap(),
        lists = LeavePageList("", "", emptyList()).let { LeavePersonPageLists(booked = it, pending = it, upcomingBooked = it) }, recordWords = emptyMap(),
    )

    private var ids = 0

    /** The app's one saver of new records: a page that is opened again finds its form's document in it. */
    private fun TestScope.adjuster(): AnnualLeaveAdjuster {
        val engine = Engine()
        val records = NewRecordSaver(engine, FirestoreWriter(engine, sink, PendingWrites()), backgroundScope, newId = { "N${++ids}" }, waitMillis = WAIT)
        return AnnualLeaveAdjuster(engine, records, MutableStateFlow(true), AnnualLeaveAdjustedNotices { notices++; NoticeReport() }, backgroundScope) { lateRefusals++ }
    }

    private fun TestScope.page(adjuster: AnnualLeaveAdjuster): PersonLeaveViewModel {
        val engine = Engine()
        val model = PersonLeaveViewModel(adjuster, PersonLeaveBooker(engine, FirestoreWriter(engine, sink, PendingWrites()), MutableStateFlow(true), scope = backgroundScope))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.ui.collect {} }
        model.open(object : PersonLeaveReads {
            override val asked: Flow<Unit>? = null
            override fun state(personId: String, monthOffset: Int): Flow<PersonLeaveState> = flow { emit(person); awaitCancellation() }
        }, "ollie")
        return model
    }

    private fun PersonLeaveViewModel.form() = ((ui.value as PageState.Ready).value as PersonLeavePage.Shown).adjust!!

    private fun TestScope.press(model: PersonLeaveViewModel, why: String = "Long service", wait: Boolean = false) {
        model.openAdjust()
        model.adjustReason(why)
        model.saveAdjust()
        runCurrent()
        if (wait) advanceTimeBy(WAIT + 1)
        runCurrent()
    }

    private fun TestScope.serverAnswers(error: Throwable?) {
        sink.answer!!(error)
        runCurrent()
    }

    @Test fun aSaveClosesTheFormAndTheNextOneIsNew() = runTest(UnconfinedTestDispatcher()) {
        val model = page(adjuster())
        press(model)
        assertTrue(model.form().saving)
        serverAnswers(null)
        assertEquals(AdjustDone.Adjusted(null, "Annual leave adjusted for Ollie Op."), model.done.value)
        assertFalse(model.form().open)
        assertEquals("", model.reason)
        model.doneShown()
        press(model)
        assertEquals(listOf("N1", "N2"), sink.sets.map { it.first })
        assertEquals(1, notices)
    }

    /** Refused, and the server says it is not there: the rulebook's words as the form's error, and nothing is kept. */
    @Test fun notSavedKeepsTheFormWithItsError() = runTest(UnconfinedTestDispatcher()) {
        val model = page(adjuster())
        press(model)
        serverAnswers(refusal)
        assertEquals("notSaved", model.form().error)
        assertNull(model.form().told)
        assertEquals("Long service", model.reason)
        press(model)
        assertEquals(listOf("N1", "N2"), sink.sets.map { it.first })
        assertEquals("the form said it itself", 0 to 0, notices to lateRefusals)
    }

    /** The error's own words are for developers: the form says its own sentence. */
    @Test fun aSaveThatThrowsSaysNothingOfTheErrorsOwn() = runTest(UnconfinedTestDispatcher()) {
        broken = "annualLeaveAdjustmentCreateFields"
        val model = page(adjuster())
        press(model)
        assertNull(model.form().error)
        assertTrue(model.form().notSaved)
        assertFalse(model.form().saving)
        assertTrue(sink.sets.isEmpty())
    }

    /** Nobody can tell: no error, the form stays usable, and the second press writes the same document. */
    @Test fun notKnownYetIsNoErrorAndTheSecondPressIsTheSameDocument() = runTest(UnconfinedTestDispatcher()) {
        outcome = "unknown"
        val model = page(adjuster())
        press(model)
        serverAnswers(refusal)
        assertEquals("unknown" to null, model.form().told to model.form().error)
        assertTrue(model.form().open)
        assertFalse(model.form().saving)
        press(model)
        assertNull("the words go while it saves again", model.form().told)
        serverAnswers(null)
        assertEquals(AdjustDone.Adjusted(null, "Annual leave adjusted for Ollie Op."), model.done.value)
        assertEquals(listOf("N1", "N1"), sink.sets.map { it.first })
    }

    /** The answer comes while the form is still open and unchanged: it closes as if it had come at once. */
    @Test fun aLateAnswerOnTheOpenFormShowsAsUsual() = runTest(UnconfinedTestDispatcher()) {
        val model = page(adjuster())
        press(model, wait = true)
        assertEquals("unknown", model.form().told)
        serverAnswers(null)
        assertEquals(AdjustDone.Adjusted(null, "Annual leave adjusted for Ollie Op."), model.done.value)
        model.doneShown()
        press(model)
        assertEquals("seen: a new document", listOf("N1", "N2"), sink.sets.map { it.first })
    }

    /** Something else was typed by then: the form stays open with it, and says what was saved. */
    @Test fun aLateAnswerLeavesWhatWasTypedSince() = runTest(UnconfinedTestDispatcher()) {
        val model = page(adjuster())
        press(model, wait = true)
        model.adjustReason("Bought days")
        serverAnswers(null)
        assertNull(model.done.value)
        assertEquals("saved typedSince", model.form().told)
        assertEquals(true to "Bought days", model.form().open to model.reason)
        // Said, so seen: Save adds what is typed now, as a new document.
        model.saveAdjust()
        runCurrent()
        assertEquals(listOf("N1" to "Long service", "N2" to "Bought days"), sink.sets.map { it.first to it.second["reason"] })
    }

    /** Closed with Cancel before the answer came: the next press is told, and adds nothing. */
    @Test fun aLateAnswerToAFormThatWasClosedGoesToTheNextPress() = runTest(UnconfinedTestDispatcher()) {
        val model = page(adjuster())
        press(model, wait = true)
        model.cancelAdjust()
        serverAnswers(null)
        assertNull("nothing over a closed form", model.done.value)
        assertEquals("the admins are told all the same", 1, notices)
        press(model, why = "Bought days")
        assertEquals(AdjustDone.EarlierSaved("otherSaved kept"), model.done.value)
        assertFalse(model.form().open)
        assertEquals("nothing was written", listOf("N1"), sink.sets.map { it.first })
        // Not read yet: it is told again. Once read, the next press is a new adjustment.
        press(model)
        assertEquals(AdjustDone.EarlierSaved("saved kept"), model.done.value)
        model.doneShown()
        press(model)
        assertEquals(listOf("N1", "N2"), sink.sets.map { it.first })
        assertEquals(1, notices)
    }

    /** The same after the whole page was left and opened again. */
    @Test fun aLateAnswerToAPageThatWasLeftGoesToTheNextPress() = runTest(UnconfinedTestDispatcher()) {
        val adjuster = adjuster()
        val left = page(adjuster)
        press(left)
        left.startAgain()
        serverAnswers(null)
        val again = page(adjuster)
        press(again)
        // Whichever page shows it first: never a second document.
        assertEquals(AdjustDone.EarlierSaved("saved kept"), again.done.value)
        assertEquals(listOf("N1"), sink.sets.map { it.first })
    }

    /** Not saved after all, and the form is gone: the app-wide alert says it, and the next press is new. */
    @Test fun aLateRefusalToAClosedFormIsToldOverTheApp() = runTest(UnconfinedTestDispatcher()) {
        val model = page(adjuster())
        press(model, wait = true)
        model.cancelAdjust()
        serverAnswers(refusal)
        assertEquals(0 to 1, notices to lateRefusals)
        press(model)
        assertEquals(listOf("N1", "N2"), sink.sets.map { it.first })
    }

    /** The page was left while it saved, it was not saved, and Save is pressed on the form again: somebody sees that answer. */
    @Test fun aSaveAfterThePageWasLeftIsSeenAgain() = runTest(UnconfinedTestDispatcher()) {
        val model = page(adjuster())
        press(model)
        model.startAgain()
        serverAnswers(refusal)
        assertEquals("kept, to try again", "notSaved" to "Long service", model.form().error to model.reason)
        press(model, wait = true)
        assertEquals("unknown", model.form().told)
        serverAnswers(null)
        assertEquals("the open form shows it", AdjustDone.Adjusted(null, "Annual leave adjusted for Ollie Op."), model.done.value)
    }

    private companion object {
        const val WAIT = 1_000L
    }
}
