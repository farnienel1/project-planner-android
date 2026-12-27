package us.projectplanner.android.data

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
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
import us.projectplanner.android.rulebook.RateVisitor
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument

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

    /** Answers only the person's pay copy: [copy], what the server says of `operativeProfiles/U1`. */
    private class PayCopyListener(private val copy: Flow<PlannedRows>) : PlannedListener {
        val read = mutableListOf<String>()
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> {
            read += path
            return if (path == "organizations/org1/operativeProfiles/U1") copy else emptyFlow()
        }
    }

    private val noCopy = PlannedRows(emptyList(), fromCache = false, failedSources = 0)
    private fun copyOf(text: String) = PlannedRows(listOf(StoredDocument("U1", json(text))), fromCache = false, failedSources = 0)

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private val required = "Set a day rate or hourly rate — self-employed people are paid from it."
    private val notLoaded = "Pay history could not be loaded. Check your connection and save again."
    private val payKeys = setOf("payBasis", "dayRate", "hourlyRate", "employmentType", "employmentTypeTransitionFrom", "employmentTypeEffectiveAt")

    private fun kept(from: JsonObject, keep: (String) -> Boolean) = JsonObject(from.filterKeys(keep))

    /** The builders: what is given and differs is set, null takes a stored field off. */
    private fun partial(before: JsonObject, next: JsonObject) = JsonObject(mapOf(
        "set" to JsonObject(next.filter { (key, value) -> value != JsonNull && before[key] != value }),
        "remove" to JsonArray(next.filter { (key, value) -> value == JsonNull && key in before }.keys.map(::JsonPrimitive)),
    ))

    private val answers: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + cannedIdentityRules + mapOf(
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
        "exclusiveRates" to { a ->
            val input = a[0].jsonObject
            val other = if (input["payBasis"] == JsonPrimitive("hourly")) "dayRate" else "hourlyRate"
            JsonObject(input + (other to JsonNull))
        },
        "userProfileWriteFields" to { a -> partial(a[0].jsonObject, a[1].jsonObject) },
        // `userId` only on a new document; the basis and both amounts go together (`PAY_WRITE_GROUP`).
        "operativeProfileWriteFields" to { a ->
            val before = a[0] as? JsonObject
            val next = a[1].jsonObject
            when {
                before == null -> partial(JsonObject(emptyMap()), next)
                next.all { (key, value) -> (before[key] ?: JsonNull) == value } -> partial(before, JsonObject(emptyMap()))
                else -> JsonObject(mapOf(
                    "set" to JsonObject(next.filter { (key, value) -> key != "userId" && value != JsonNull }),
                    "remove" to JsonArray(next.filter { (key, value) -> value == JsonNull && key in before }.keys.map(::JsonPrimitive)),
                ))
            }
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
    )

    private val stored = json("""{"id":"U1","firstName":"Rae","surname":"Lee","lastName":"Lee","name":"Rae Lee","displayName":"Rae Lee","isActive":true,"organizationId":"org1","payBasis":"day","dayRate":200,"employmentType":"self_employed"}""")
    private val admin = json("""{"id":"a1","role":"admin"}""")
    private val session = Session("a1", "a@x.test", "org1", "Org", "Europe/London", "admin", admin, admin)

    private fun pay(
        canChange: Boolean = true, privatePay: Boolean = false, amount: Double? = 200.0, basis: String = "day", history: List<JsonObject>? = emptyList(),
    ) = EditPay(
        terms = EmploymentTerms("self_employed"), employmentDate = "Effective immediately", amount = PayAmount(amount, basis), rateShown = amount, canChange = canChange,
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
    private suspend fun save(edit: UserEdit, engine: RecordingEngine = this.engine, listener: PlannedListener = PayCopyListener(flowOf(noCopy))) =
        UserEditor(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), listener, MutableStateFlow(true), readWaitMillis = 1_000,
            nowMs = { 1798110000000L }, newId = { "row1" }, reads = AddressReads(),
        ).save(session, edit)

    private val metadata = setOf("updatedAt", "updatedBy", "updatedFrom")
    private fun op(path: String): SinkOp = sink.batches.single().single { it.path == path }
    private fun updated(path: String) = (op(path) as SinkOp.UpdateDoc).fields - metadata
    private fun set(path: String) = (op(path) as SinkOp.SetDoc).fields - metadata
    private fun Map<String, Any?>.number(key: String) = (getValue(key) as Number).toDouble()
    private val profilePath = "organizations/org1/payProfiles/U1"
    private val historyPath = "organizations/org1/operativeDayRateHistory/row1"
    private val copyPath = "organizations/org1/operativeProfiles/U1"

    @Test fun aNewRateGoesToThePersonTheirPayProfileAndTheHistoryAtOnce() = runTest {
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(), pay = EditPayChange(rate = Answered(220.0), rateStartDay = "2026-12-25"), checksRate = true)))
        assertEquals(setOf("users/U1", profilePath, historyPath, copyPath), sink.batches.single().map { it.path }.toSet())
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
        assertEquals(setOf(profilePath, historyPath, copyPath), sink.batches.single().map { it.path }.toSet())
    }

    /**
     * 1.189.0: the pay of somebody whose own company is another one is this company's, on its own records, their account not
     * written, not even with who changed it and when. [EditPay.privatePay] is `payKeptInCompanyProfile`'s answer, true for them
     * with the switch off too (`PayInCompanyRulesTest`). Were it ever false the whole save is refused, the name with it.
     */
    @Test fun thePayOfAnotherCompanysPersonGoesToThisCompanysRecordsAlone() = runTest {
        val visitor = JsonObject(stored + ("organizationId" to JsonPrimitive("org2")))
        val change = EditPayChange(employmentType = "paye", rate = Answered(220.0))
        val off = UserEdit(loaded(pay(privatePay = false), stored = visitor), pay = change, name = NameEdit("Ray", "Lee"))
        assertEquals(UserEditSave.Refused("Change this in Ray's own company."), save(off))
        assertTrue(sink.batches.isEmpty() && sink.written.isEmpty())

        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(pay(privatePay = true), stored = visitor), pay = change)))
        assertEquals(setOf(profilePath, historyPath, copyPath), sink.batches.single().map { it.path }.toSet())
        assertEquals(220.0, set(profilePath).number("dayRate"), 0.0)
        assertEquals("paye", set(profilePath)["employmentType"])
        // The rule is asked with the pay itself, before `sharedDocumentPayWrite` takes it off the account's write.
        val asked = engine.calls.last { it.function == "homeCompanyEditRefusal" }.args[0].jsonObject
        assertEquals(listOf(JsonPrimitive(true), JsonPrimitive(false)), listOf(asked["privatePay"], asked["isSelf"]))
        assertTrue(JsonPrimitive("dayRate") in (asked.getValue("changedFields") as JsonArray))
    }

    /**
     * 1.181.0 (P811): somebody whose own company is another one, with no rate here. A new name is saved: the rate check is told
     * whose person it is and what the page opened with. The first rate typed is this company's alone, with nothing before it.
     */
    @Test fun withNoRateHereYetANewNameIsSavedAndTheFirstRateHasNoneBeforeIt() = runTest {
        val visitor = JsonObject(stored + ("organizationId" to JsonPrimitive("org2")))
        // As `payEditorStartingValues` answers for them: the account without the other company's rate.
        val page = loaded(
            pay(privatePay = true, amount = null).copy(
                record = JsonObject(visitor - setOf("payBasis", "dayRate")), rateVisitor = RateVisitor("org1", JsonPrimitive("org2"), "self_employed", "day", null),
            ),
            stored = visitor,
        )
        val untouched = "payRateRequiredError" to { a: JsonArray ->
            val visit = a[1].jsonObject
            val touched = a[0] != visit["opened"] || visit["homeOrganizationId"] == visit["organizationId"]
            if (touched) answers.getValue("payRateRequiredError")(a) else JsonNull
        }
        val rules = RecordingEngine(answers + untouched)
        assertEquals(UserEditSave.Saved(), save(UserEdit(page, name = NameEdit("Ray", "Lee"), checksRate = true), rules))
        assertEquals(listOf("organizations/org1/memberNames/U1"), sink.batches.single().map { it.path })
        assertEquals(
            json("""{"organizationId":"org1","homeOrganizationId":"org2","opened":{"employmentType":"self_employed","payBasis":"day","dayRate":null}}"""),
            rules.calls.single { it.function == "payRateRequiredError" }.args[1],
        )

        sink.batches.clear()
        // The amount that is on their account: it is written here all the same, and never as the rate before.
        assertEquals(UserEditSave.Saved(), save(UserEdit(page, pay = EditPayChange(rate = Answered(200.0)), checksRate = true), rules))
        assertEquals(JsonNull, rules.calls.single { it.function == "payRateChangeWrites" }.args[0].jsonObject.getValue("previousProfile").jsonObject["rate"])
        assertEquals(setOf(profilePath, historyPath, copyPath), sink.batches.single().map { it.path }.toSet())
        assertEquals("day", set(profilePath)["payBasis"])
        assertEquals(200.0, set(profilePath).number("dayRate"), 0.0)
    }

    /** 1.189.0: nobody has chosen their type here. It is written once somebody has, self-employed too, and never on its own. */
    @Test fun aTypeNobodyHasChosenHereIsWrittenOnlyOnceSomebodyChooses() = runTest {
        val visitor = JsonObject(stored + ("organizationId" to JsonPrimitive("org2")))
        val page = loaded(
            pay(privatePay = true, amount = null).copy(
                record = JsonObject(visitor - setOf("payBasis", "dayRate", "employmentType")), typeNotSet = "Not set", employmentDate = "Not set",
                rateVisitor = RateVisitor("org1", JsonPrimitive("org2"), "", "day", null),
            ),
            stored = visitor,
        )
        val chooseFirst = "Choose PAYE or self-employed. The rate is saved together with it."
        val rules = RecordingEngine(answers + mapOf<String, (JsonArray) -> JsonElement>(
            "payRateRequiredError" to { a -> if (a[0].jsonObject["employmentType"] == JsonPrimitive("") && a[0].jsonObject["dayRate"] != JsonNull) JsonPrimitive(chooseFirst) else JsonNull },
            "applyEmploymentTypeChange" to { a -> json("""{"employmentType":${a[0].jsonObject["nextType"]},"employmentTypeTransitionFrom":null,"employmentTypeEffectiveAt":null}""") },
        ))
        assertEquals(UserEditSave.Refused(chooseFirst, rateField = true), save(UserEdit(page, pay = EditPayChange(rate = Answered(200.0)), checksRate = true), rules))
        assertTrue(sink.batches.isEmpty() && sink.written.isEmpty())

        // Their name alone: no pay is written, and so no type.
        assertEquals(UserEditSave.Saved(), save(UserEdit(page, name = NameEdit("Ray", "Lee"), checksRate = true), rules))
        assertEquals(listOf("organizations/org1/memberNames/U1"), sink.batches.single().map { it.path })

        sink.batches.clear()
        assertEquals(UserEditSave.Saved(), save(UserEdit(page, pay = EditPayChange(employmentType = "self_employed", rate = Answered(200.0)), checksRate = true), rules))
        assertEquals(setOf(profilePath, historyPath, copyPath), sink.batches.single().map { it.path }.toSet())
        assertEquals("self_employed", set(profilePath)["employmentType"])
        assertEquals(200.0, set(profilePath).number("dayRate"), 0.0)
    }

    /** 1.189.0 (7c): their pay here could not be read. What it would start from is not known, so nothing of the page is saved. */
    @Test fun whileTheirPayHereCouldNotBeReadNothingIsSaved() = runTest {
        val unread = "This person's pay here could not be read. Check your connection and try again."
        val page = loaded(pay = null, stored = JsonObject(stored + ("organizationId" to JsonPrimitive("org2")))).copy(payNotRead = unread)
        for (edit in listOf(UserEdit(page, name = NameEdit("Ray", "Lee")), UserEdit(page, active = false), UserEdit(page, pay = EditPayChange(rate = Answered(200.0))))) {
            assertEquals(UserEditSave.Refused(unread), save(edit))
        }
        assertTrue(sink.batches.isEmpty() && sink.written.isEmpty())
        // Refused is another thing: the page opens without their pay, and the rest is saved.
        assertEquals(UserEditSave.Saved(), save(UserEdit(page.copy(payNotRead = null), name = NameEdit("Ray", "Lee"), checksRate = true)))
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

    /** RULEBOOK "Atomic saves": the person's pay copy goes in the same batch, new or against what the server has. */
    @Test fun thePayCopyFollowsTheRateInTheSameBatch() = runTest {
        val change = UserEdit(loaded(), pay = EditPayChange(rate = Answered(220.0)))
        assertEquals(UserEditSave.Saved(), save(change))
        val created = op(copyPath) as SinkOp.SetDoc
        assertFalse("a new one is written whole", created.merge)
        assertEquals(setOf("userId", "payBasis", "dayRate"), (created.fields - metadata).keys)
        assertEquals("U1", created.fields["userId"])
        assertEquals("day", created.fields["payBasis"])
        assertEquals(220.0, created.fields.number("dayRate"), 0.0)
        assertTrue("with the write metadata", created.fields.keys.containsAll(metadata))
    }

    @Test fun aStoredPayCopyChangesOnlyItsPay() = runTest {
        val hourly = UserEdit(loaded(pay(amount = 25.0, basis = "hourly")), pay = EditPayChange(rate = Answered(30.0)))
        val stored = copyOf("""{"userId":"U1","payBasis":"day","dayRate":200,"assignedManagerUserId":"m1"}""")
        assertEquals(UserEditSave.Saved(), save(hourly, listener = PayCopyListener(flowOf(stored))))
        val copy = updated(copyPath)
        assertEquals(setOf("payBasis", "hourlyRate", "dayRate"), copy.keys)
        assertEquals("hourly", copy["payBasis"])
        assertEquals(30.0, copy.number("hourlyRate"), 0.0)
        assertEquals("DELETE", copy["dayRate"])
    }

    @Test fun aPayCopyThatAlreadySaysSoIsNotWritten() = runTest {
        val stored = copyOf("""{"userId":"U1","payBasis":"day","dayRate":220.0}""")
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(), pay = EditPayChange(rate = Answered(220.0))), listener = PayCopyListener(flowOf(stored))))
        assertFalse(sink.batches.single().any { it.path == copyPath })
    }

    /** A copy the server refused or did not answer for is never "there is none": nothing at all is saved. */
    @Test fun aPayCopyThatCannotBeReadSavesNothing() = runTest {
        val change = UserEdit(loaded(), pay = EditPayChange(rate = Answered(220.0)), annualLeaveEnabled = false)
        val failed = PlannedRows(emptyList(), fromCache = true, failedSources = 1)
        val cached = PlannedRows(emptyList(), fromCache = true, failedSources = 0)
        for (read in listOf(failed, cached)) {
            assertEquals(UserEditSave.Failed(UserEditor.PAY_COPY_UNREAD), save(change, listener = PayCopyListener(flow { emit(read); awaitCancellation() })))
        }
        assertTrue(sink.written.isEmpty())
    }

    @Test fun thePayCopyIsLeftAloneWhenNoRateChanges() = runTest {
        val listener = PayCopyListener(flowOf(noCopy))
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(), pay = EditPayChange(employmentType = "paye"), checksRate = true), listener = listener))
        assertEquals(emptyList<String>(), listener.read)
        assertFalse(sink.batches.single().any { it.path == copyPath })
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

    /**
     * 1.201.0 (§4.4): a change planned from 4 January and taken back before it counts stores no change. The rule is told of the
     * stored one, and both its fields come off the person's record and their pay profile (merged, so what is not taken off stays);
     * where this company keeps their pay on the profile alone, off that.
     */
    @Test fun aPlannedChangeTakenBackComesOffThePersonAndTheirPayProfile() = runTest {
        val planned = JsonObject(stored + mapOf(
            "employmentTypeTransitionFrom" to JsonPrimitive("paye"), "employmentTypeEffectiveAt" to json("""{"seconds":1799020800,"nanoseconds":0}"""),
        ))
        val rules = RecordingEngine(answers + ("applyEmploymentTypeChange" to { _: JsonArray ->
            json("""{"employmentType":"paye","employmentTypeTransitionFrom":null,"employmentTypeEffectiveAt":null}""")
        }))
        val back = mapOf("employmentType" to "paye", "employmentTypeTransitionFrom" to "DELETE", "employmentTypeEffectiveAt" to "DELETE")
        for (privatePay in listOf(false, true)) {
            sink.batches.clear()
            val pay = pay(privatePay = privatePay).copy(terms = EmploymentTerms("self_employed", "paye", 1799020800000L), record = planned)
            assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(pay, stored = planned), pay = EditPayChange(employmentType = "paye"), checksRate = true), rules))
            assertEquals(if (privatePay) listOf(profilePath) else listOf("users/U1", profilePath), sink.batches.single().map { it.path })
            if (!privatePay) assertEquals(back, updated("users/U1"))
            assertEquals(back + ("userId" to "U1"), set(profilePath))
            assertTrue((op(profilePath) as SinkOp.SetDoc).merge)
            val asked = rules.calls.last { it.function == "applyEmploymentTypeChange" }.args[0].jsonObject
            assertEquals(listOf("\"paye\"", "1799020800000", "\"immediate\""), listOf("previousTransitionFrom", "previousEffectiveAt", "effectiveAt").map { asked[it].toString() })
        }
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
            "payRateRequiredError", "dayKeyInOrganizationZone", "organizationDayStartMs", "applyEmploymentTypeChange", "payRateChangeWrites", "exclusiveRates", "operativeProfileWriteFields",
            "userProfileWriteFields", "sharedDocumentPayWrite", "payProfileWriteFieldsFromProfileWrite", "payProfilePath", "PAY_RATE_HISTORY_COLLECTION",
            "memberNameValidationError", "memberNameWriterManagesOperative", "personIdentityWrites", "homeCompanyEditRefusal",
        )
        for (missing in needed) assertEquals(missing, UserEditSave.RulesUnavailable, save(all, RecordingEngine(answers - missing)))
        assertTrue(sink.written.isEmpty())
        assertEquals(UserEditSave.Saved(), save(all))
    }
}
