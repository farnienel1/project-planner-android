package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.LookBy
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.NewRecordOutcome
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.RulebookStamp

/**
 * The manager's annual leave adjustment with a stand-in engine. The canned answers copy web
 * lib/canonical/annualLeaveAdjustments.ts and offlinePolicy.ts for the cases used here; core/rulebook
 * AnnualLeaveAdjustmentRulesTest runs the real pack on the emulator.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AnnualLeaveAdjusterTest {
    private fun text(e: JsonElement?) = (e as? JsonPrimitive)?.takeIf { it.isString }?.content

    private var validation: String? = null
    private var createRefused = false
    /** What `annualLeaveBalance` was last given as `adjustments`. */
    private var balanceAdjustments: JsonArray? = null

    private val rules: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + mapOf(
        "annualLeaveAdjustmentValidationError" to { _ -> validation?.let(::JsonPrimitive) ?: JsonNull },
        "annualLeaveAdjustmentCreateFields" to { a ->
            val i = a[0].jsonObject
            if (createRefused) JsonNull
            else JsonObject(mapOf(
                "userId" to i["userId"]!!, "days" to i["days"]!!, "reason" to JsonPrimitive(text(i["reason"])!!.trim()),
                "yearKey" to i["yearKey"]!!, "createdBy" to i["createdBy"]!!,
            ))
        },
        "ANNUAL_LEAVE_ADJUSTMENTS_COLLECTION" to { _ -> JsonPrimitive("annualLeaveAdjustments") },
        // `annual_leave.adjust` is online only in OFFLINE_ACTIONS (1.131.0, P280).
        "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "PENDING_SYNC_MESSAGE" to { _ -> JsonPrimitive("Saved on this phone. Pending sync") },
        "annualLeaveAdjustmentLabel" to { a -> JsonPrimitive(if (a[0].jsonPrimitive.content.toDouble() < 0) "\u22121 day" else "+1 day") },
        // 2 days left before any adjustment, plus each adjustment's days.
        "annualLeaveBalance" to { a ->
            val adjustments = a[0].jsonObject["adjustments"]!!.jsonArray
            balanceAdjustments = adjustments
            JsonObject(mapOf("remaining" to JsonPrimitive(2.0 + adjustments.sumOf { it.jsonObject["days"]!!.jsonPrimitive.content.toDouble() })))
        },
        // leaveDecisions.ts (1.131.0, P281) for the cases here.
        "annualLeaveAdjustmentPreview" to { a ->
            val i = a[0].jsonObject
            val after = i["remaining"]!!.jsonPrimitive.content.toDouble() + i["days"]!!.jsonPrimitive.content.toDouble()
            JsonObject(mapOf(
                "after" to JsonPrimitive(after),
                "belowZero" to JsonPrimitive(after < 0),
                "text" to JsonPrimitive("Remaining becomes $after days."),
            ))
        },
        // lostAnswer.ts (1.186.0) for the cases here, in short.
        "annualLeaveAdjustmentSaveMessage" to { a ->
            val i = a[0].jsonObject
            val parts = listOfNotNull(text(i["outcome"]), i["storedDays"]?.let { "days ${it.jsonPrimitive.content}" }, "kept".takeIf { i[it] == JsonPrimitive(true) }, "typedSince".takeIf { i[it] == JsonPrimitive(true) })
            if (parts.first() == "saved" && parts.size == 2) JsonNull else JsonPrimitive(parts.joinToString(", "))
        },
        "parseAnnualLeaveAdjustmentDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
        "annualLeaveAdjustmentSuccessMessage" to { a -> JsonPrimitive("Annual leave adjusted for ${text(a[0])}.") },
        "annualLeaveAdjustmentTitle" to { a -> JsonPrimitive("Adjust ${text(a[0])}'s leave") },
        "ANNUAL_LEAVE_ADJUSTMENT_COPY" to { _ ->
            JsonObject(listOf("heading", "addDays", "takeOffDays", "reasonLabel", "save", "saving", "failed", "successTitle").associateWith { JsonPrimitive("w-$it") })
        },
        "LEAVE_NOTE_HINT" to { _ -> JsonPrimitive("HINT") },
        "ANNUAL_LEAVE_ADJUSTMENT_STEP_DAYS" to { _ -> JsonPrimitive(0.5) },
        "ANNUAL_LEAVE_ADJUSTMENT_MIN_DAYS" to { _ -> JsonPrimitive(0.5) },
        "ANNUAL_LEAVE_ADJUSTMENT_MAX_DAYS" to { _ -> JsonPrimitive(365) },
    )
    private val engine = CannedEngine(rules)
    private val sink = FakeSink()
    private val online = MutableStateFlow(true)
    private val told = mutableListOf<AnnualLeaveAdjustedNotice>()
    private val notices = AnnualLeaveAdjustedNotices { told += it; NoticeReport(written = 1) }
    private val lateRefusals = mutableListOf<LateLeave>()

    /**
     * The late notice is launched in the test's own scope, not `backgroundScope`: `advanceUntilIdle` runs only foreground
     * work, so a notice launched in `backgroundScope` never ran and the held-write test failed on CI (17b2eab2).
     */
    private fun TestScope.adjuster() = AnnualLeaveAdjuster(
        engine, NewRecordSaver(engine, FirestoreWriter(engine, sink, PendingWrites()), this, newId = { "ADJ-${++ids}" }, waitMillis = 1_000),
        online, notices, this, lateRefusal = { lateRefusals += it },
    )

    private fun TestScope.records(engine: RulebookEngine) = NewRecordSaver(engine, FirestoreWriter(engine, sink, PendingWrites()), this)

    private var ids = 0

    private val basis = LeaveAdjustBasis(
        organizationId = "o1",
        uid = "lee",
        subjectUserId = "sam",
        yearKey = "2026-01-01",
        actor = JsonObject(mapOf("id" to JsonPrimitive("lee"))),
        actorName = "Lee Manager",
        note = "note",
        balanceInput = JsonObject(mapOf("adjustments" to JsonArray(listOf(JsonObject(mapOf("days" to JsonPrimitive(1), "yearKey" to JsonPrimitive("2026-01-01"))))))),
    )

    @Test fun aSaveWritesTheRulebooksFieldsAndTellsTheAdmins() = runTest {
        assertEquals(
            LeaveAdjustResult.Answer(NewRecordOutcome.SAVED, JsonPrimitive(-1.0), successMessage = "Annual leave adjusted for Sam Lee."),
            adjuster().save(basis, "Sam Lee", -1.0, " Sold back "),
        )
        advanceUntilIdle()
        val (path, fields, merge) = sink.sets.single()
        assertEquals("organizations/o1/annualLeaveAdjustments/ADJ-1", path)
        assertEquals(false, merge)
        assertEquals("sam", fields["userId"])
        assertEquals("Sold back", fields["reason"])
        assertEquals("lee", fields["createdBy"])
        assertEquals("SERVER_TIME", fields["createdAt"])
        assertEquals("lee", fields["updatedBy"])
        assertEquals(listOf("ADJ-1"), told.map { it.adjustmentId })
        assertEquals("Sam Lee", told.single().personName)
        assertEquals("Lee Manager", told.single().actorName)
    }

    @Test fun aRefusedAmountOrReasonWritesNothing() = runTest {
        validation = "Add a reason for this change."
        assertEquals(LeaveAdjustResult.Refused("Add a reason for this change."), adjuster().save(basis, "Sam Lee", 1.0, ""))
        validation = null
        createRefused = true
        assertEquals(LeaveAdjustResult.NotSaved, adjuster().save(basis, "Sam Lee", 1.0, "x"))
        assertTrue(sink.written.isEmpty())
        assertTrue(told.isEmpty())
    }

    @Test fun offlineItIsOnlineOnlyAsTheRulebookSays() = runTest {
        online.value = false
        assertEquals(false, adjuster().maySaveNow())
        assertEquals(LeaveAdjustResult.OnlineOnly("Connect to the internet to change this"), adjuster().save(basis, "Sam Lee", 1.0, "x"))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun noAnswerOnceIsAskedAgainWhenTheEngineBecomesReady() = runTest {
        var answers = false
        val availabilityRule: (JsonArray) -> JsonElement = { _ -> if (answers) JsonPrimitive("onlineOnly") else JsonNull }
        val canned = CannedEngine(rules + ("offlineAvailability" to availabilityRule))
        val engineState = MutableStateFlow<EngineState>(EngineState.Starting)
        val engine = object : RulebookEngine by canned {
            override val state: StateFlow<EngineState> = engineState
        }
        val adjuster = AnnualLeaveAdjuster(engine, records(engine), online, notices, backgroundScope)
        val seen = mutableListOf<Boolean?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { adjuster.maySave.collect { seen += it } }
        assertEquals(listOf<Boolean?>(null), seen)
        answers = true
        engineState.value = EngineState.Ready(RulebookStamp("1.0.0", "sha"), startupMillis = 0)
        assertEquals(listOf<Boolean?>(null, true), seen)
    }

    @Test fun withoutAnAnswerNothingIsWritten() = runTest {
        val bare = CannedEngine(cannedWriteRules)
        val adjuster = AnnualLeaveAdjuster(bare, records(bare), online, notices, backgroundScope)
        assertEquals(LeaveAdjustResult.RulesUnavailable, adjuster.save(basis, "Sam Lee", 1.0, "x"))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aHeldWriteTellsTheAdminsOnceTheServerConfirms() = runTest {
        sink.answerAtOnce = null
        assertEquals(LeaveAdjustResult.Answer(NewRecordOutcome.UNKNOWN), adjuster().save(basis, "Sam Lee", 1.0, "x"))
        assertTrue(told.isEmpty())
        sink.finish!!.invoke(null)
        advanceUntilIdle()
        assertEquals(listOf("ADJ-1"), told.map { it.adjustmentId })
        assertTrue(lateRefusals.isEmpty())
    }

    /** Review M1: a held write the server later refuses raises the app's "Change not saved" alert and tells nobody. */
    @Test fun aLateRefusalIsReportedAndTellsNobody() = runTest {
        sink.answerAtOnce = null
        assertEquals(NewRecordOutcome.UNKNOWN, (adjuster().save(basis, "Sam Lee", 1.0, "x") as LeaveAdjustResult.Answer).outcome)
        sink.finish!!.invoke(Refusal("permission-denied"))
        advanceUntilIdle()
        assertEquals("whose leave; an adjustment has no days", listOf(LateLeave("lee", "o1", "Sam Lee")), lateRefusals)
        assertTrue(told.isEmpty())
    }

    /** A late refusal the open form said itself is not said again by the app-wide alert. */
    @Test fun aLateRefusalTheFormSaidIsNotSaidTwice() = runTest {
        sink.answerAtOnce = null
        val heard = mutableListOf<NewRecordOutcome>()
        adjuster().save(basis, "Sam Lee", 1.0, "x") { heard += it.outcome; true }
        sink.finish!!.invoke(Refusal("permission-denied"))
        advanceUntilIdle()
        assertEquals(listOf(NewRecordOutcome.NOT_SAVED) to 0, heard to lateRefusals.size)
    }

    /**
     * The form was closed before the answer came. The next press for the same person and year adds nothing: it is told the
     * days that were saved, and the admins were told of those days, not of what this press asks for.
     */
    @Test fun theNextPressGetsTheAnswerNobodySawAndAddsNothing() = runTest {
        val adjuster = adjuster()
        sink.answerAtOnce = null
        adjuster.save(basis, "Sam Lee", 1.0, "Bought")
        sink.finish!!.invoke(null)
        advanceUntilIdle()
        val answer = adjuster.save(basis, "Sam Lee", 3.0, "Bought more") as LeaveAdjustResult.Answer
        assertEquals(LeaveAdjustResult.Answer(NewRecordOutcome.OTHER_SAVED, JsonPrimitive(1.0), kept = true, successMessage = answer.successMessage), answer)
        assertEquals("otherSaved, days 1.0, kept", adjuster.message(answer, typedSince = false)?.value)
        assertEquals("otherSaved, days 1.0, kept, typedSince", adjuster.message(answer, typedSince = true)?.value)
        assertEquals(1, sink.sets.size)
        assertEquals(listOf(1.0 to "Bought"), told.map { it.days to it.reason })
        // Seen now: the next press is a new adjustment.
        answer.seen()
        sink.answerAtOnce = Result.success(Unit)
        assertEquals(false, (adjuster.save(basis, "Sam Lee", 3.0, "Bought more") as LeaveAdjustResult.Answer).kept)
        assertEquals("organizations/o1/annualLeaveAdjustments/ADJ-2", sink.sets.last().first)
    }

    /** Refused because it was already saved (the lost answer): saved, and looked for by the person it is about. */
    @Test fun aRefusalOfWhatIsSavedIsSaved() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        sink.onServer["organizations/o1/annualLeaveAdjustments/ADJ-1"] =
            JsonObject(mapOf("userId" to JsonPrimitive("sam"), "days" to JsonPrimitive(1), "reason" to JsonPrimitive("x"), "yearKey" to JsonPrimitive("2026-01-01"), "createdBy" to JsonPrimitive("lee")))
        val answer = adjuster().save(basis, "Sam Lee", 1.0, "x") as LeaveAdjustResult.Answer
        assertEquals(NewRecordOutcome.SAVED, answer.outcome)
        assertEquals(LookBy("userId", "sam"), sink.looked.single().second)
        advanceUntilIdle()
        assertEquals(1, told.size)
    }

    /**
     * "Remaining becomes" is `annualLeaveAdjustmentPreview` over the hero's own remaining (`annualLeaveBalance` of the
     * hero's input, unchanged: 2 + the stored 1 = 3) and the new days (P281).
     */
    @Test fun thePreviewIsTheRulebooksLineOverTheHerosRemaining() = runTest {
        assertEquals(LeaveAdjustPreview("\u22121 day", "Remaining becomes 2.0 days.", false), adjuster().preview(basis, -1.0))
        assertEquals(1, balanceAdjustments!!.size)
        assertEquals(LeaveAdjustPreview("\u22121 day", "Remaining becomes -1.0 days.", true), adjuster().preview(basis, -4.0))
        val silent = AnnualLeaveAdjuster(
            CannedEngine(rules - "annualLeaveAdjustmentPreview"), records(engine), online, notices, this,
        )
        assertEquals(null, silent.preview(basis, -1.0))
    }

    /** The form's words, title and steps are the rulebook's (P281); none without an answer. */
    @Test fun theFormsWordsAreTheRulebooks() = runTest {
        val words = adjuster().words("Sam Lee")!!
        assertEquals("Adjust Sam Lee's leave", words.title)
        assertEquals("w-takeOffDays", words.copy.takeOffDays)
        assertEquals(0.5, words.steps.step, 0.0)
        assertEquals(365.0, words.steps.max, 0.0)
        assertEquals("HINT", words.noteHint)
        val silent = AnnualLeaveAdjuster(
            CannedEngine(rules - "ANNUAL_LEAVE_ADJUSTMENT_COPY"), records(engine), online, notices, this,
        )
        assertEquals(null, silent.words("Sam Lee"))
    }
}
