package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * The leave entitlement on Edit user (parity A64): what [UserEditor] checks and writes. The canned answers are the
 * packed rulebook 1.165.0's for the same inputs; the real engine is asked by `LeaveEntitlementRulesTest` on the emulator.
 */
class UserEditorLeaveTest {
    private class RecordingEngine(val answers: Map<String, (JsonArray) -> JsonElement>) : RulebookEngine {
        val calls = mutableListOf<RuleCall>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            this.calls += c
            answers[c.function]?.let { RuleAnswer.Value(it(c.args)) } ?: RuleAnswer.NoAnswer("not canned")
        }
        fun called(function: String) = calls.any { it.function == function }
    }

    private object NoListener : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private val notAYear = "The leave year must be 12 months: it ends the month before it starts."

    private val tooMany = "Enter a valid annual leave allowance (a positive number of days, up to 365)."

    private val answers: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + mapOf(
        "lineManagerRequiredError" to { _ -> JsonNull },
        // As the rulebook (1.188.0): 0 to 365 as typed, blank or words the company's days, anything else refused.
        "addUserLeaveDaysCheck" to { a ->
            val typed = a[0].jsonPrimitive.content.replace(',', '.').toDoubleOrNull()
            val days = if (typed == null) a[1].jsonObject.getValue("daysPerYear") else JsonPrimitive(typed).takeIf { typed in 0.0..365.0 }
            JsonObject(mapOf("days" to (days ?: JsonNull), "message" to if (days == null) JsonPrimitive(tooMany) else JsonNull))
        },
        "parseAnnualLeaveDefaults" to { a -> JsonObject(mapOf("daysPerYear" to ((a[0] as? JsonObject)?.get("daysPerYear") ?: JsonPrimitive(25)))) },
        "validateLeaveYearMonths" to { a -> if (a == JsonArray(listOf(JsonPrimitive(4), JsonPrimitive(3)))) JsonNull else JsonPrimitive(notAYear) },
        // The builder: what is given and differs is set, null takes the field off.
        "userProfileWriteFields" to { a ->
            val next = a[1].jsonObject
            JsonObject(mapOf(
                "set" to JsonObject(next.filterValues { it != JsonNull }),
                "remove" to JsonArray(next.filterValues { it == JsonNull }.keys.map(::JsonPrimitive)),
            ))
        },
    )

    private val stored = json("""{"id":"U1","firstName":"Rae","email":"rae@x.test","isActive":true,"organizationId":"org1","employmentStartDate":"2026-05-11"}""")
    /** As `parseUserDocument` gives a person who stores no figure of their own: the organisation's. */
    private val person = json("""{"id":"U1","firstName":"Rae","email":"rae@x.test","isActive":true,"organizationId":"org1",
        "annualLeaveDaysPerYear":25,"annualLeaveYearStartMonth":1,"annualLeaveYearEndMonth":12,"annualLeaveCarriesOver":false,"employmentStartDayKey":"2026-05-11"}""")
    private val admin = json("""{"id":"a1","role":"admin"}""")
    private val session = Session("a1", "a@x.test", "org1", "Org", "Europe/London", "admin", admin, admin)

    private fun loaded(entitlement: LeaveEntitlement? = LeaveEntitlement.of(person)) = EditUserState.Ready(
        summary = PersonState.Ready(person, "Operative", "", "active", "", "—", ProfilePay.Hidden, emptyList(), false, 0, false),
        stored = stored, person = person, roster = listOf(person), storedRoster = listOf(stored), members = null,
        level = "operative", isSelf = false, viewerIsAdmin = true, ghost = false, superAdmin = false, canEdit = true,
        sections = EditUserSections(true, true, true, true, true, true, true, trade = true),
        canChangeLineManager = true, canWriteName = true, permissionRows = emptyList(), candidates = emptyList(),
        selectedLineManagerIds = emptyList(), hasNoLineManager = true,
        lineManagerOptions = LineManagerOptions(required = false, allowsNoLineManager = true, noLineManagerLabel = "", noLineManagerHelp = ""),
        outOfSyncMessage = null, repairLevel = null,
        allowance = AllowanceToggle("t", "d", "n", on = true), sensitive = SensitiveFields.HeldByAdmin(""), active = true,
        lineManagerLockedMessage = "", adminLockedMessage = "", nameRefusedMessage = "",
        onlineOnlyMessage = "", pendingSyncLabel = "", offline = false, entitlement = entitlement,
    )

    private val sink = FakeSink()
    private val engine = RecordingEngine(answers)
    private suspend fun save(change: LeaveEntitlementChange, engine: RecordingEngine = this.engine, loaded: EditUserState.Ready = loaded()) =
        UserEditor(engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), NoListener, MutableStateFlow(true), readWaitMillis = 1_000)
            .save(session, UserEdit(loaded, leave = change))

    private fun written() = (sink.batches.single().single() as SinkOp.UpdateDoc).also { assertEquals("users/U1", it.path) }.fields - setOf("updatedAt", "updatedBy", "updatedFrom")

    @Test fun thePersonsFiguresAreReadFromTheParsedRecord() {
        assertEquals(LeaveEntitlement(25.0, 1, 12, carriesOver = false, startDayKey = "2026-05-11"), LeaveEntitlement.of(person))
        assertNull("no figure from the reader: nothing to edit", LeaveEntitlement.of(json("""{"id":"U1"}""")))
    }

    @Test fun onlyWhatChangedIsWritten() = runTest {
        assertEquals(UserEditSave.Saved(), save(LeaveEntitlementChange(daysText = "22,5")))
        assertEquals(setOf("annualLeaveDaysPerYear"), written().keys)
        assertFalse("the months were not touched", engine.called("validateLeaveYearMonths"))
    }

    @Test fun aLeaveYearTheCarryOverAndTheStartDateAreSavedTogether() = runTest {
        assertEquals(UserEditSave.Saved(), save(LeaveEntitlementChange(startMonth = 4, endMonth = 3, carriesOver = true, startDay = Answered("2026-06-01"))))
        val next = engine.calls.last { it.function == "userProfileWriteFields" }.args
        assertEquals("the stored record decides what differs", stored, next[0])
        assertEquals(json("""{"annualLeaveYearStartMonth":4,"annualLeaveYearEndMonth":3,"annualLeaveCarriesOver":true,"employmentStartDate":"2026-06-01"}"""), next[1])
    }

    @Test fun aClearedStartDateIsTakenOff() = runTest {
        assertEquals(UserEditSave.Saved(), save(LeaveEntitlementChange(startDay = Answered(null))))
        assertEquals(mapOf("employmentStartDate" to "DELETE"), written())
    }

    @Test fun aDaysFigureThatIsNotOneIsRefusedBeforeAnyWrite() = runTest {
        for (typed in listOf("-3", "366", "400")) assertEquals(typed, UserEditSave.Refused(tooMany), save(LeaveEntitlementChange(daysText = typed)))
        assertTrue(sink.written.isEmpty())
    }

    /** 1.188.0 (point 136): a person may have 0 days, which this page refused before. */
    @Test fun noDaysAtAllIsAllowedForAPerson() = runTest {
        assertEquals(UserEditSave.Saved(), save(LeaveEntitlementChange(daysText = "0")))
        assertEquals(mapOf("annualLeaveDaysPerYear" to 0.0), written().mapValues { (it.value as Number).toDouble() })
    }

    /** An emptied box is the company's days, as they are stored now and not as the person was given them. */
    @Test fun nothingTypedIsTheCompanysDays() = runTest {
        for (typed in listOf("", "abc")) {
            val company = loaded().copy(leaveDefaults = json("""{"daysPerYear":31}"""))
            assertEquals(UserEditSave.Saved(), save(LeaveEntitlementChange(daysText = typed), loaded = company))
            assertEquals(JsonPrimitive(31), engine.calls.last { it.function == "userProfileWriteFields" }.args[1].jsonObject["annualLeaveDaysPerYear"]?.let { JsonPrimitive(it.jsonPrimitive.content.toDouble().toInt()) })
        }
    }

    @Test fun monthsThatAreNotAYearAreRefusedWithTheRulebooksWords() = runTest {
        assertEquals(UserEditSave.Refused(notAYear), save(LeaveEntitlementChange(startMonth = 4)))
        assertEquals(listOf(JsonPrimitive(4), JsonPrimitive(12)), engine.calls.last { it.function == "validateLeaveYearMonths" }.args.toList())
        assertTrue(sink.written.isEmpty())
    }

    @Test fun noAnswerFromTheRulesWritesNothing() = runTest {
        for (missing in listOf("addUserLeaveDaysCheck", "parseAnnualLeaveDefaults", "validateLeaveYearMonths")) {
            val out = save(LeaveEntitlementChange(daysText = "28", startMonth = 4, endMonth = 3), RecordingEngine(answers - missing))
            assertEquals(missing, UserEditSave.RulesUnavailable, out)
        }
        assertEquals("a page that never offered the editor saves none of it", UserEditSave.RulesUnavailable, save(LeaveEntitlementChange(daysText = "28"), loaded = loaded(entitlement = null)))
        assertTrue(sink.written.isEmpty())
    }
}
