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
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.EmploymentTerms
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.PayAmount
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * Pay, employment type and name on Edit user (parity A56): what [UserEditor] checks and writes. The canned answers are
 * the packed rulebook 1.167.0's for the same inputs; the real engine is asked by `EditUserPayRulesTest` on the emulator.
 */
class UserEditorPayTest {
    private class RecordingEngine(val answers: Map<String, (JsonArray) -> JsonElement>) : RulebookEngine {
        val calls = mutableListOf<RuleCall>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            this.calls += c
            answers[c.function]?.let { RuleAnswer.Value(it(c.args)) } ?: RuleAnswer.NoAnswer("not canned")
        }
    }

    private object NoListener : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private val required = "Set a day rate or hourly rate — self-employed people are paid from it."
    private val notLoaded = "Pay history could not be loaded. Check your connection and save again."
    private val payKeys = setOf("payBasis", "dayRate", "hourlyRate", "employmentType", "employmentTypeTransitionFrom", "employmentTypeEffectiveAt")

    private fun kept(from: JsonObject, keep: (String) -> Boolean) = JsonObject(from.filterKeys(keep))

    private val answers: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + mapOf(
        "lineManagerRequiredError" to { _ -> JsonNull },
        "payRateRequiredError" to { a ->
            val input = a[0].jsonObject
            val none = (input["dayRate"] ?: JsonNull) == JsonNull && (input["hourlyRate"] ?: JsonNull) == JsonNull
            if (input["employmentType"] == JsonPrimitive("self_employed") && none) JsonPrimitive(required) else JsonNull
        },
        "dayKeyInOrganizationZone" to { _ -> JsonPrimitive("2026-12-24") },
        "organizationDayStartMs" to { a -> JsonPrimitive(mapOf("2027-01-04" to 1799020800000L).getValue(a[0].jsonPrimitive.content)) },
        "applyEmploymentTypeChange" to { a ->
            val at = if (a[0].jsonObject["effectiveAt"] == JsonPrimitive("immediate")) "2026-12-24T00:00:00.000Z" else "2027-01-04T00:00:00.000Z"
            json("""{"employmentType":"paye","employmentTypeTransitionFrom":"self_employed","employmentTypeEffectiveAt":"$at"}""")
        },
        "payRateChangeWrites" to { a ->
            val input = a[0].jsonObject
            val day = input.getValue("effectiveDayKey").jsonPrimitive.content
            val at = if (day == "2026-12-25") 1798156800000L else 1798070400000L
            val next = input.getValue("nextProfile").jsonObject
            val rate = next.getValue("rate")
            val basis = if (rate == JsonNull) JsonNull else next.getValue("payBasis")
            if (input["history"] == JsonNull) JsonObject(mapOf("ok" to JsonPrimitive(false), "reason" to JsonPrimitive("history_not_loaded"), "message" to JsonPrimitive(notLoaded)))
            else {
                val row = json("""{"userId":"U1","operativeId":"","dayRate":$rate,"payBasis":$basis,"effectiveAtMs":$at,"effectiveDayKey":"$day"}""")
                JsonObject(mapOf("ok" to JsonPrimitive(true), "rows" to JsonArray(listOf(row))))
            }
        },
        // The builder: what is given and differs is set, null takes a stored field off.
        "userProfileWriteFields" to { a ->
            val before = a[0].jsonObject
            val next = a[1].jsonObject
            JsonObject(mapOf(
                "set" to JsonObject(next.filter { (key, value) -> value != JsonNull && before[key] != value }),
                "remove" to JsonArray(next.filter { (key, value) -> value == JsonNull && key in before }.keys.map(::JsonPrimitive)),
            ))
        },
        "sharedDocumentPayWrite" to { a ->
            if (a[1].jsonObject["privatePay"] == JsonPrimitive(true)) kept(a[0].jsonObject) { it !in payKeys } else a[0]
        },
        "payProfileWriteFieldsFromProfileWrite" to { a ->
            val pay = kept(a[1].jsonObject) { it in payKeys }
            if (pay.isEmpty()) JsonNull else JsonObject(mapOf("userId" to a[0]) + pay)
        },
        "payProfilePath" to { a -> JsonPrimitive("organizations/${a[0].jsonPrimitive.content}/payProfiles/${a[1].jsonPrimitive.content}") },
        "PAY_RATE_HISTORY_COLLECTION" to { _ -> JsonPrimitive("operativeDayRateHistory") },
        "memberNameValidationError" to { a -> if (a[0].jsonObject["firstName"] == JsonPrimitive("")) JsonPrimitive("Enter a first name.") else JsonNull },
        "memberNameEditPlan" to { a ->
            val input = a[0].jsonObject
            JsonObject(mapOf("writeEntry" to JsonPrimitive(true), "writeAccount" to JsonPrimitive(input["homeOrganizationId"] == input["organizationId"])))
        },
        "memberNameWriteFields" to { a ->
            val input = a[0].jsonObject
            fun trimmed(key: String) = JsonPrimitive(input.getValue(key).jsonPrimitive.content.trim())
            JsonObject(mapOf("firstName" to trimmed("firstName"), "surname" to trimmed("surname"), "updatedBy" to input.getValue("writerUserId"), "updatedFrom" to input.getValue("platform")))
        },
        "memberNamePath" to { a -> JsonPrimitive("organizations/${a[0].jsonPrimitive.content}/memberNames/${a[1].jsonPrimitive.content}") },
    )

    private val stored = json("""{"id":"U1","firstName":"Rae","surname":"Lee","lastName":"Lee","name":"Rae Lee","displayName":"Rae Lee","isActive":true,"organizationId":"org1","payBasis":"day","dayRate":200,"employmentType":"self_employed"}""")
    private val admin = json("""{"id":"a1","role":"admin"}""")
    private val session = Session("a1", "a@x.test", "org1", "Org", "Europe/London", "admin", admin, admin)

    private fun pay(
        canChange: Boolean = true, privatePay: Boolean = false, amount: Double? = 200.0, basis: String = "day", history: List<JsonObject>? = emptyList(),
    ) = EditPay(
        terms = EmploymentTerms("self_employed"), employmentDate = "Effective immediately", amount = PayAmount(amount, basis), canChange = canChange,
        privatePay = privatePay, record = stored, currencySymbol = "£", saveNote = "", history = history,
    )

    private fun loaded(pay: EditPay? = pay(), stored: JsonObject = this.stored, canWriteName: Boolean = true) = EditUserState.Ready(
        summary = PersonState.Ready(stored, "Operative", "", "active", "", "—", ProfilePay.Hidden, emptyList(), false, 0, false),
        stored = stored, person = stored, roster = listOf(stored), storedRoster = listOf(stored), members = null,
        level = "operative", isSelf = false, viewerIsAdmin = true, ghost = false, superAdmin = false, canEdit = true,
        sections = EditUserSections(true, true, true, true, true, true, true, trade = true),
        canChangeLineManager = true, canWriteName = canWriteName, permissionRows = emptyList(), candidates = emptyList(),
        selectedLineManagerIds = emptyList(), hasNoLineManager = true,
        lineManagerOptions = LineManagerOptions(required = false, allowsNoLineManager = true, noLineManagerLabel = "", noLineManagerHelp = ""),
        outOfSyncMessage = null, repairLevel = null,
        allowance = AllowanceToggle("t", "d", "n", on = true), sensitive = SensitiveFields.HeldByAdmin(""), active = true,
        lineManagerLockedMessage = "", adminLockedMessage = "", nameRefusedMessage = "Only an admin can change this name.",
        onlineOnlyMessage = "", pendingSyncLabel = "", offline = false, pay = pay,
    )

    private val sink = FakeSink()
    private val engine = RecordingEngine(answers)
    private suspend fun save(edit: UserEdit, engine: RecordingEngine = this.engine) =
        UserEditor(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), NoListener, MutableStateFlow(true), readWaitMillis = 1_000,
            nowMs = { 1798110000000L }, newId = { "row1" },
        ).save(session, edit)

    private val metadata = setOf("updatedAt", "updatedBy", "updatedFrom")
    private fun op(path: String): SinkOp = sink.batches.single().single { it.path == path }
    private fun updated(path: String) = (op(path) as SinkOp.UpdateDoc).fields - metadata
    private fun set(path: String) = (op(path) as SinkOp.SetDoc).fields - metadata
    private fun Map<String, Any?>.number(key: String) = (getValue(key) as Number).toDouble()
    private val profilePath = "organizations/org1/payProfiles/U1"
    private val historyPath = "organizations/org1/operativeDayRateHistory/row1"

    @Test fun aNewRateGoesToThePersonTheirPayProfileAndTheHistoryAtOnce() = runTest {
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(), pay = EditPayChange(rate = Answered(220.0), rateStartDay = "2026-12-25"), checksRate = true)))
        assertEquals(setOf("users/U1", profilePath, historyPath), sink.batches.single().map { it.path }.toSet())
        assertEquals(setOf("dayRate"), updated("users/U1").keys)
        assertEquals(220.0, updated("users/U1").number("dayRate"), 0.0)
        assertTrue("other pay fields of the profile stay", (op(profilePath) as SinkOp.SetDoc).merge)
        assertEquals("U1", set(profilePath)["userId"])
        assertEquals(220.0, set(profilePath).number("dayRate"), 0.0)
        val row = set(historyPath)
        assertEquals(setOf("userId", "operativeId", "dayRate", "payBasis", "effectiveAt", "createdAt"), row.keys)
        assertEquals("TIMESTAMP(1798156800000)", row["effectiveAt"])
        assertEquals("SERVER_TIME", row["createdAt"])
        assertEquals("day", row["payBasis"])
    }

    @Test fun theHistoryIsAskedForWithWhatTheServerHasAndTheStoredRate() = runTest {
        val rows = listOf(json("""{"id":"r0","userId":"U1","dayRate":180,"effectiveDayKey":"2026-05-11"}"""))
        save(UserEdit(loaded(pay(history = rows)), pay = EditPayChange(rate = Answered(220.0))))
        val input = engine.calls.single { it.function == "payRateChangeWrites" }.args[0].jsonObject
        assertEquals(JsonArray(rows), input["history"])
        assertEquals("no day chosen: today in the organisation's zone", JsonPrimitive("2026-12-24"), input["effectiveDayKey"])
        assertEquals("200.0", input.getValue("previousProfile").jsonObject.getValue("rate").toString())
        assertEquals(JsonNull, input["operativeId"])
    }

    /** RULEBOOK §8 `privatePay`: the shared document then holds no pay at all. */
    @Test fun withPrivatePayTheRateNeverTouchesTheSharedDocument() = runTest {
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(pay(privatePay = true)), pay = EditPayChange(rate = Answered(220.0)))))
        assertEquals(setOf(profilePath, historyPath), sink.batches.single().map { it.path }.toSet())
    }

    @Test fun aClearedRateComesOffBothDocuments() = runTest {
        val change = EditPayChange(employmentType = "paye", rate = Answered(null))
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(), pay = change, checksRate = true)))
        val person = updated("users/U1")
        assertEquals("DELETE", person["dayRate"])
        assertEquals("DELETE", person["payBasis"])
        assertEquals("DELETE", set(profilePath)["dayRate"])
        assertEquals(null, set(historyPath)["dayRate"])
        assertTrue("the clearing is a row of its own", "dayRate" in set(historyPath))
    }

    @Test fun anHourlyRateIsWrittenAsOne() = runTest {
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(pay(amount = 25.0, basis = "hourly")), pay = EditPayChange(rate = Answered(30.0)))))
        val person = updated("users/U1")
        assertEquals("hourly", person["payBasis"])
        assertEquals(30.0, person.number("hourlyRate"), 0.0)
        assertEquals("saving an hourly rate removes the day rate", "DELETE", person["dayRate"])
    }

    @Test fun theEmploymentTypeIsWrittenWithTheDayItStarts() = runTest {
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(), pay = EditPayChange(employmentType = "paye", employmentStartDay = "2027-01-04"), checksRate = true)))
        val expected = mapOf("employmentType" to "paye", "employmentTypeTransitionFrom" to "self_employed", "employmentTypeEffectiveAt" to "TIMESTAMP(1799020800000)")
        assertEquals(expected, updated("users/U1"))
        assertEquals(expected + ("userId" to "U1"), set(profilePath))
        assertEquals("no rate changed: no history row", 2, sink.batches.single().size)
        val input = engine.calls.single { it.function == "applyEmploymentTypeChange" }.args[0].jsonObject
        assertEquals(JsonPrimitive("self_employed"), input["previousType"])
        assertEquals("1799020800000", input["effectiveAt"].toString())
    }

    @Test fun aSelfEmployedPersonWithNoRateIsRefusedWhateverElseChanged() = runTest {
        val noRate = loaded(pay(amount = null))
        assertEquals(UserEditSave.Refused(required, rateField = true), save(UserEdit(noRate, annualLeaveEnabled = false, checksRate = true)))
        assertEquals(UserEditSave.Refused(required, rateField = true), save(UserEdit(loaded(), pay = EditPayChange(rate = Answered(null)), checksRate = true)))
        assertTrue(sink.written.isEmpty())
        assertEquals("Deactivate and Reactivate are not that save", UserEditSave.Saved(), save(UserEdit(noRate, annualLeaveEnabled = false)))
    }

    @Test fun aViewerWhoMayNotSetTheirPayIsNotHeldUpByIt() = runTest {
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(pay(canChange = false, amount = null)), annualLeaveEnabled = false, checksRate = true)))
        assertFalse(engine.calls.any { it.function == "payRateRequiredError" })
    }

    @Test fun aHistoryThatDidNotLoadRefusesTheRate() = runTest {
        assertEquals(UserEditSave.Refused(notLoaded), save(UserEdit(loaded(pay(history = null)), pay = EditPayChange(rate = Answered(220.0)))))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun payTheViewerMayNotChangeIsNeverWritten() = runTest {
        for (pay in listOf(null, pay(canChange = false))) {
            assertEquals(UserEditSave.RulesUnavailable, save(UserEdit(loaded(pay), pay = EditPayChange(rate = Answered(220.0)))))
        }
        assertTrue(sink.written.isEmpty())
    }

    @Test fun theNameGoesToThisCompanysEntryAndTheAccountAtHome() = runTest {
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(), name = NameEdit(" Ray ", "Lee"))))
        val entry = (op("organizations/org1/memberNames/U1") as SinkOp.SetDoc)
        assertFalse("the entry is written whole", entry.merge)
        assertEquals(mapOf("firstName" to "Ray", "surname" to "Lee", "updatedBy" to "a1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"), entry.fields)
        assertEquals(mapOf("firstName" to "Ray", "name" to "Ray Lee", "displayName" to "Ray Lee"), updated("users/U1"))
    }

    @Test fun inAnotherCompanyOnlyItsOwnEntryChanges() = runTest {
        val visitor = JsonObject(stored + ("organizationId" to JsonPrimitive("org2")))
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(stored = visitor), name = NameEdit("Ray", "Lee"))))
        assertEquals("organizations/org1/memberNames/U1", sink.batches.single().single().path)
    }

    @Test fun aNameThatIsRefusedOrNotTheirsToChangeWritesNothing() = runTest {
        assertEquals(UserEditSave.Refused("Enter a first name."), save(UserEdit(loaded(), name = NameEdit("", "Lee"))))
        assertEquals(UserEditSave.Refused("Only an admin can change this name."), save(UserEdit(loaded(canWriteName = false), name = NameEdit("Ray", "Lee"))))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun noAnswerFromTheRulesWritesNothing() = runTest {
        val all = UserEdit(
            loaded(), pay = EditPayChange(employmentType = "paye", employmentStartDay = "2027-01-04", rate = Answered(220.0)), name = NameEdit("Ray", "Lee"), checksRate = true,
        )
        val needed = listOf(
            "payRateRequiredError", "dayKeyInOrganizationZone", "organizationDayStartMs", "applyEmploymentTypeChange", "payRateChangeWrites",
            "userProfileWriteFields", "sharedDocumentPayWrite", "payProfileWriteFieldsFromProfileWrite", "payProfilePath", "PAY_RATE_HISTORY_COLLECTION",
            "memberNameValidationError", "memberNameEditPlan", "memberNameWriteFields", "memberNamePath",
        )
        for (missing in needed) assertEquals(missing, UserEditSave.RulesUnavailable, save(all, RecordingEngine(answers - missing)))
        assertTrue(sink.written.isEmpty())
        assertEquals(UserEditSave.Saved(), save(all))
    }
}
