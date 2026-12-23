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
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StaffTradeType

/**
 * The trade on Edit user (1.146.0, P303, parity A60, known issue #150): [UserEditor] checks a changed trade with
 * `editUserTradeError`, writes it with `userProfileWriteFields` (null when cleared) and then copies it onto the person's
 * own roster row (`linkedRosterRowFor` and `linkedRosterRowProfileFields`, actor `staff`; RULEBOOK §11). The canned
 * answers are web's golden record of 1.146.0 (`lib/testing/r1146Golden.json`, `trade`) for the same changes and the
 * contract's `editUserTradeError` cases; the real engine is tested on the emulator (`PeopleFormRulesTest`).
 */
class UserEditorTradeTest {
    private class RecordingEngine(val answers: Map<String, (JsonArray) -> JsonElement>) : RulebookEngine {
        val calls = mutableListOf<RuleCall>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            this.calls += c
            answers[c.function]?.let { RuleAnswer.Value(it(c.args)) } ?: RuleAnswer.NoAnswer("not canned")
        }
        fun args(function: String): JsonArray = calls.last { it.function == function }.args
        fun called(function: String) = calls.any { it.function == function }
    }

    private class NoListener : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private class FakeReads(var row: StoredRowRead) : LinkedRowReads {
        val claimReads = mutableListOf<List<String>>()
        override suspend fun emailClaims(organizationId: String, emails: List<String>): Map<String, String>? {
            claimReads += emails
            return emptyMap()
        }
        override suspend fun storedRow(organizationId: String, rowId: String): StoredRowRead = row
    }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val required = "Please choose a trade type. If you select Other, enter the trade name."
    private fun write(set: Map<String, String>, remove: List<String> = emptyList()) = JsonObject(mapOf(
        "set" to JsonObject(set.mapValues { JsonPrimitive(it.value) }),
        "remove" to JsonArray(remove.map(::JsonPrimitive)),
    ))

    /** The golden record's answers, by the trade passed (`r1146Golden.json` `trade`, stored "Electrician/"). */
    private val answers: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + mapOf(
        "lineManagerRequiredError" to { _ -> JsonNull },
        // The contract: "Other with no name" and "cleared" are refused; a complete trade is not.
        "editUserTradeError" to { a ->
            val after = a[1].jsonObject
            val preset = (after["tradeTypePreset"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            val custom = (after["tradeTypeCustom"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            if (preset.isEmpty() || (preset == "Other" && custom.isEmpty())) JsonPrimitive(required) else JsonNull
        },
        "userProfileWriteFields" to { a ->
            val next = a[1].jsonObject
            when {
                "tradeTypePreset" !in next -> write(mapOf("annualLeaveEnabled" to "false"))
                // "Electrician/ -> Other/Estimator"
                (next["tradeTypePreset"] as? JsonPrimitive)?.content == "Other" -> write(mapOf("tradeTypePreset" to "Other", "tradeTypeCustom" to "Estimator"))
                // "Electrician/ -> /" (only reached when the check is skipped)
                else -> write(emptyMap(), listOf("tradeTypePreset"))
            }
        },
        "linkedRosterRowFor" to { _ -> json("""{"id":"op1","data":{}}""") },
        "linkedRosterRowProfileFields" to { _ -> write(mapOf("tradeTypePreset" to "Other", "tradeTypeCustom" to "Estimator")) },
    )

    private val stored = json("""{"id":"U1","firstName":"Rae","surname":"One","email":"rae@x.test","isActive":true,"role":"operative","organizationId":"org1","permissions":{"operativeMode":true},"tradeTypePreset":"Electrician"}""")
    private val person = json("""{"id":"U1","firstName":"Rae","surname":"One","email":"rae@x.test","isActive":true,"organizationId":"org1","permissions":{"operativeMode":true},"tradeTypePreset":"Electrician","tradeTypeCustom":null}""")
    private val row = json("""{"id":"op1","firstName":"Rae","lastName":"One","email":"rae@x.test","isActive":true,"tradeTypePreset":"Electrician"}""")
    private val admin = json("""{"id":"a1","email":"a@x.test","role":"admin","permissions":{"adminAccess":true}}""")

    private val session = Session(
        uid = "a1", email = "a@x.test", organizationId = "org1", organizationName = "Org", timeZone = "Europe/London",
        permissionLevel = "admin", user = admin, userDocument = admin,
    )

    private fun loaded(linkedRow: LinkedRowInputs? = LinkedRowInputs(person, listOf(person), listOf(row), privatePay = true), trade: Boolean = true) =
        EditUserState.Ready(
            summary = PersonState.Ready(person, "Operative", "", "active", "Electrician", "—", ProfilePay.Hidden, emptyList(), false, 0, false),
            stored = stored, person = person, roster = listOf(person), storedRoster = listOf(stored), members = null,
            level = "operative", isSelf = false, viewerIsAdmin = true, ghost = false, superAdmin = false, canEdit = true,
            sections = EditUserSections(true, true, true, true, true, true, true, trade = trade),
            canChangeLineManager = true, canWriteName = true, permissionRows = emptyList(), candidates = emptyList(),
            selectedLineManagerIds = emptyList(), hasNoLineManager = true,
            lineManagerOptions = LineManagerOptions(required = false, allowsNoLineManager = true, noLineManagerLabel = "", noLineManagerHelp = ""),
            outOfSyncMessage = null, repairLevel = null,
            allowance = AllowanceToggle("t", "d", "n", on = true), sensitive = SensitiveFields.HeldByAdmin("Held by admin"), active = true,
            lineManagerLockedMessage = "LOCKED", adminLockedMessage = "", nameRefusedMessage = "",
            onlineOnlyMessage = "ONLINE ONLY", pendingSyncLabel = "Pending sync", offline = false,
            tradePreset = "Electrician", tradeCustom = "",
            tradeTypes = listOf(StaffTradeType("Electrician", "Electrician"), StaffTradeType("Other", "Other")),
            linkedRow = linkedRow,
        )

    private val sink = FakeSink()
    private val reads = FakeReads(StoredRowRead.Found(row))
    private val engine = RecordingEngine(answers)

    private fun editor(copier: Boolean = true): UserEditor {
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        return UserEditor(
            engine, writer, NoListener(), MutableStateFlow(true), readWaitMillis = 1_000,
            rowCopier = if (copier) LinkedRowCopier(engine, writer, reads) else null,
        )
    }

    @Test fun aChangedTradeIsCheckedSavedOnTheProfileThenCopiedOntoTheRow() = runTest {
        val out = editor().save(session, UserEdit(loaded(), trade = TradePick("Other", " Estimator ")))
        assertEquals(UserEditSave.Saved(), out)

        // `editUserTradeError(before, after)`: the stored trade and the one picked (it trims for itself).
        val (before, after) = engine.args("editUserTradeError").map { it.jsonObject }
        assertEquals(json("""{"tradeTypePreset":"Electrician","tradeTypeCustom":null}"""), before)
        assertEquals(json("""{"tradeTypePreset":"Other","tradeTypeCustom":" Estimator "}"""), after)
        // `userProfileWriteFields(stored, next)`: the trade as typed, without the spaces around it.
        val next = engine.args("userProfileWriteFields")[1].jsonObject
        assertEquals(json("""{"tradeTypePreset":"Other","tradeTypeCustom":"Estimator"}"""), next)

        // 1. The profile: the builder's fields, with the write metadata.
        val profile = sink.batches.single().single() as SinkOp.UpdateDoc
        assertEquals("users/U1", profile.path)
        assertEquals(
            mapOf("tradeTypePreset" to "Other", "tradeTypeCustom" to "Estimator", "updatedBy" to "a1", "updatedFrom" to "android"),
            profile.fields - "updatedAt",
        )
        // 2. Then the person's own row, found and filled by the rulebook as a staff save.
        val rowFor = engine.args("linkedRosterRowFor")[0].jsonObject
        assertEquals("staff", rowFor["actor"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, rowFor["signedInEmail"])
        assertEquals(listOf(listOf("rae@x.test")), reads.claimReads)
        val fieldsInput = engine.args("linkedRosterRowProfileFields")[0].jsonObject
        assertEquals("staff", fieldsInput["actor"]!!.jsonPrimitive.content)
        assertEquals(JsonPrimitive(true), fieldsInput["privatePay"])
        assertEquals(JsonPrimitive("Estimator"), fieldsInput["user"]!!.jsonObject["tradeTypeCustom"])
        val (rowPath, rowFields) = sink.written.last()
        assertEquals("organizations/org1/operatives/op1", rowPath)
        assertEquals(
            mapOf("tradeTypePreset" to "Other", "tradeTypeCustom" to "Estimator", "updatedBy" to "a1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"),
            rowFields,
        )
        assertEquals("the profile first, then the row", listOf("users/U1", "organizations/org1/operatives/op1"), sink.written.map { it.first })
    }

    @Test fun anIncompleteChangedTradeIsRefusedWithTheRulebooksWordsAndNothingIsWritten() = runTest {
        assertEquals(UserEditSave.Refused(required), editor().save(session, UserEdit(loaded(), trade = TradePick("Other", "  "))))
        assertEquals(UserEditSave.Refused(required), editor().save(session, UserEdit(loaded(), trade = TradePick("", ""))))
        assertTrue(sink.written.isEmpty())
        assertTrue(!engine.called("userProfileWriteFields"))
    }

    @Test fun aClearedTradeGoesToTheBuilderAsNull() = runTest {
        // Never reached through the page (the check refuses it); the builder still gets null, never "".
        val noCheck = RecordingEngine(answers + ("editUserTradeError" to { _ -> JsonNull }))
        val writer = FirestoreWriter(noCheck, sink, PendingWrites(), waitMillis = 1_000)
        val editor = UserEditor(noCheck, writer, NoListener(), MutableStateFlow(true), 1_000, LinkedRowCopier(noCheck, writer, reads))
        editor.save(session, UserEdit(loaded(), trade = TradePick("", "")))
        assertEquals(json("""{"tradeTypePreset":null,"tradeTypeCustom":null}"""), noCheck.args("userProfileWriteFields")[1].jsonObject)
        assertEquals(mapOf("tradeTypePreset" to "DELETE"), (sink.batches.single().single() as SinkOp.UpdateDoc).fields.filterKeys { it == "tradeTypePreset" })
    }

    @Test fun withoutTheRowsInputsNothingIsWritten() = runTest {
        assertEquals(UserEditSave.RulesUnavailable, editor().save(session, UserEdit(loaded(linkedRow = null), trade = TradePick("Other", "Estimator"))))
        assertEquals(UserEditSave.RulesUnavailable, editor(copier = false).save(session, UserEdit(loaded(), trade = TradePick("Other", "Estimator"))))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aFailedRowCopyIsReportedAfterTheProfileSaved() = runTest {
        reads.row = StoredRowRead.Failed("Missing or insufficient permissions.")
        val out = editor().save(session, UserEdit(loaded(), trade = TradePick("Other", "Estimator")))
        assertEquals(UserEditSave.Failed("Missing or insufficient permissions.", partly = true), out)
        assertEquals(listOf("users/U1"), sink.written.map { it.first })
    }

    @Test fun noTradeChangeAsksNothingAboutTheTrade() = runTest {
        editor().save(session, UserEdit(loaded(), annualLeaveEnabled = false))
        assertTrue(!engine.called("editUserTradeError"))
        assertTrue(!engine.called("linkedRosterRowFor"))
    }
}
