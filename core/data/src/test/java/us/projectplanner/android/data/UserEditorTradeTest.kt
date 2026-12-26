package us.projectplanner.android.data

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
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
import us.projectplanner.android.data.write.cannedTaxNumberChange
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
 * `editUserTradeError` and writes it with `userProfileWriteFields` (null when cleared). After every save that wrote the
 * profile or Active, the person's own roster row follows the record as saved (`linkedRosterRowFor` and
 * `linkedRosterRowProfileFields`, actor `staff`; RULEBOOK §11), and a copy that did not go through says so. The canned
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

    /** The jobs are never read from the server: the deactivation's jobs step fails (`JOBS_UNREAD`). */
    private class JobsNeverRead : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = flow { awaitCancellation() }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private class FakeReads(var row: StoredRowRead) : LinkedRowReads {
        val claimReads = mutableListOf<List<String>>()
        override suspend fun emailClaims(organizationId: String, emails: List<String>): LinkedRowClaims {
            claimReads += emails
            return LinkedRowClaims.Read(emptyMap())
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
        // Deactivate (web `setUserActive`): nothing blocks it, the users document only, no job to leave.
        "lineManagerChangeBlock" to { _ -> json("""{"blocked":false,"reports":[],"message":null}""") },
        "userActiveWrites" to { a -> json("""{"w":[{"path":"users/U1","kind":"userProfile","fields":{"isActive":${a[0].jsonObject["isActive"]}}}]}""")["w"]!! },
        "changeRemovesJobManager" to { _ -> JsonPrimitive(false) },
        // VAT / UTR, written whole to the private document.
        "sensitiveProfileDocPath" to { _ -> JsonPrimitive("users/U1/private/taxIds") },
        cannedTaxNumberChange,
    )

    private val stored = json("""{"id":"U1","firstName":"Rae","surname":"One","email":"rae@x.test","isActive":true,"role":"operative","organizationId":"org1","permissions":{"operativeMode":true},"tradeTypePreset":"Electrician"}""")
    private val person = json("""{"id":"U1","firstName":"Rae","surname":"One","email":"rae@x.test","isActive":true,"organizationId":"org1","permissions":{"operativeMode":true},"tradeTypePreset":"Electrician","tradeTypeCustom":null}""")
    private val row = json("""{"id":"op1","firstName":"Rae","lastName":"One","email":"rae@x.test","isActive":true,"tradeTypePreset":"Electrician"}""")
    private val admin = json("""{"id":"a1","email":"a@x.test","role":"admin","permissions":{"adminAccess":true}}""")

    private val session = Session(
        uid = "a1", email = "a@x.test", organizationId = "org1", organizationName = "Org", timeZone = "Europe/London",
        permissionLevel = "admin", user = admin, userDocument = admin,
    )

    private fun loaded(
        linkedRow: LinkedRowInputs? = LinkedRowInputs(this.person, listOf(this.person), listOf(row), privatePay = true),
        trade: Boolean = true,
        person: JsonObject = this.person,
    ) =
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

    private fun editor(copier: Boolean = true, engine: RecordingEngine = this.engine, listener: PlannedListener = NoListener(), accounts: UserDeleteReads = AddressReads()): UserEditor {
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        return UserEditor(
            engine, writer, listener, MutableStateFlow(true), readWaitMillis = 1_000,
            rowCopier = if (copier) LinkedRowCopier(engine, writer, reads) else null, reads = accounts,
        )
    }

    /** The rulebook's answers for a mobile alone: `mobileNumber` on the profile, `phone` on the row; null takes either off. */
    private val mobileEngine = RecordingEngine(answers + cannedIdentityRules + mapOf<String, (JsonArray) -> JsonElement>(
        "linkedRosterRowProfileFields" to { a ->
            val mobile = a[0].jsonObject.getValue("user").jsonObject["mobileNumber"] ?: JsonNull
            if (mobile == JsonNull) write(emptyMap(), listOf("phone")) else write(mapOf("phone" to mobile.jsonPrimitive.content))
        },
    ))

    /** RULEBOOK §11: a changed mobile goes on the person's profile, then onto their own Operatives row. */
    @Test fun aChangedMobileIsSavedOnTheProfileThenOnTheirRow() = runTest {
        assertEquals(UserEditSave.Saved(), editor(engine = mobileEngine).save(session, UserEdit(loaded(), mobile = " 07700 900123 ")))
        // 1.182.0 (P776): `personIdentityWrites` is given the number as typed and sets the claim on their email with it.
        assertEquals(listOf("users/U1", "organizations/org1/userEmails/rae@x.test", "organizations/org1/operatives/op1"), sink.written.map { it.first })
        assertEquals("only the mobile, without the spaces around it", setOf("mobileNumber", "updatedAt", "updatedBy", "updatedFrom"), sink.written.first().second.keys)
        assertFalse("nothing else of the person is asked about", mobileEngine.called("userProfileWriteFields"))
        assertEquals("07700 900123", sink.written.first().second["mobileNumber"])
        assertEquals("07700 900123", sink.written.last().second["phone"])
        assertFalse("the trade was not touched", mobileEngine.called("editUserTradeError"))
    }

    /** Cleared: the builders are told null, never an empty text. */
    @Test fun aClearedMobileComesOffBoth() = runTest {
        val before = JsonObject(person + ("mobileNumber" to JsonPrimitive("07700 900123")))
        assertEquals(UserEditSave.Saved(), editor(engine = mobileEngine).save(session, UserEdit(loaded(person = before), mobile = "  ")))
        assertEquals("DELETE", sink.written.first { it.first == "users/U1" }.second["mobileNumber"])
        assertEquals(JsonNull, mobileEngine.args("linkedRosterRowProfileFields")[0].jsonObject.getValue("user").jsonObject["mobileNumber"])
        assertEquals(listOf("users/U1", "organizations/org1/userEmails/rae@x.test", "organizations/org1/operatives/op1"), sink.written.map { it.first })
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

    @Test fun withoutTheRowsInputsTheProfileIsSavedAndTheSaveSaysTheRowWasNot() = runTest {
        // RULEBOOK §11: the rows not read (or no copier) is never a clean save.
        val noRows = editor().save(session, UserEdit(loaded(linkedRow = null), trade = TradePick("Other", "Estimator")))
        assertEquals(UserEditSave.SavedRowNotUpdated(null), noRows)
        val noCopier = editor(copier = false).save(session, UserEdit(loaded(), trade = TradePick("Other", "Estimator")))
        assertEquals(UserEditSave.SavedRowNotUpdated(null), noCopier)
        assertEquals(listOf("users/U1", "users/U1"), sink.written.map { it.first })
        assertTrue(!engine.called("linkedRosterRowFor"))
    }

    @Test fun aFailedRowCopyIsReportedAfterTheProfileSaved() = runTest {
        reads.row = StoredRowRead.Failed("Missing or insufficient permissions.")
        val out = editor().save(session, UserEdit(loaded(), trade = TradePick("Other", "Estimator")))
        assertEquals(UserEditSave.SavedRowNotUpdated("Missing or insufficient permissions."), out)
        assertEquals(listOf("users/U1"), sink.written.map { it.first })
    }

    @Test fun aTradeAndActiveOffInOneSaveCopyTheRowAsSavedAfterBoth() = runTest {
        // Before the fix the copy ran from the trade alone, before Active: it wrote the old Active onto the row.
        val out = editor().save(session, UserEdit(loaded(), trade = TradePick("Other", "Estimator"), active = false))
        assertEquals(UserEditSave.Saved(), out)
        val user = engine.args("linkedRosterRowProfileFields")[0].jsonObject["user"]!!.jsonObject
        assertEquals(JsonPrimitive(false), user["isActive"])
        assertEquals(JsonPrimitive("Estimator"), user["tradeTypeCustom"])
        assertEquals(
            "the profile, then Active, then the row",
            listOf("users/U1", "users/U1", "organizations/org1/operatives/op1"),
            sink.written.map { it.first },
        )
    }

    @Test fun activeOffAloneStillCopiesTheRow() = runTest {
        // Before the fix only a trade change copied the row: deactivating left it active (§11's warning).
        val out = editor().save(session, UserEdit(loaded(), active = false))
        assertEquals(UserEditSave.Saved(), out)
        assertTrue(!engine.called("editUserTradeError"))
        val input = engine.args("linkedRosterRowProfileFields")[0].jsonObject
        assertEquals("staff", input["actor"]!!.jsonPrimitive.content)
        assertEquals(JsonPrimitive(false), input["user"]!!.jsonObject["isActive"])
        assertEquals(listOf("users/U1", "organizations/org1/operatives/op1"), sink.written.map { it.first })
    }

    /** Known issue #1564: a colleague turned them off or on while this save ran. Their entry gets the status they have now, never the page's. */
    @Test fun theirRowGetsTheStatusTheyHaveNow() = runTest {
        val reader = "parseUserDocument" to { a: JsonArray -> JsonObject(mapOf<String, JsonElement>("isActive" to JsonPrimitive(true)) + a[1].jsonObject + ("id" to a[0])) }
        fun with(on: Boolean, of: JsonObject) = JsonObject(of + ("isActive" to JsonPrimitive(on)))
        val account = JsonObject(stored - "id")
        val trade = TradePick("Other", "Estimator")
        for ((page, now, expected) in listOf(Triple(true, with(false, account), false), Triple(false, with(true, account), true), Triple(false, JsonObject(account - "isActive"), true))) {
            val engine = RecordingEngine(answers + reader)
            val out = editor(engine = engine, accounts = AddressReads(documents = mapOf("users/U1" to now)))
                .save(session, UserEdit(loaded(linkedRow = LinkedRowInputs(with(page, person), listOf(person), listOf(row), privatePay = true)), trade = trade))
            assertEquals(UserEditSave.Saved(), out)
            val copied = engine.args("linkedRosterRowProfileFields")[0].jsonObject.getValue("user").jsonObject
            assertEquals(JsonPrimitive(expected) to JsonPrimitive("Other"), copied["isActive"] to copied["tradeTypePreset"])
        }
        // What this save itself changed stands, whichever read is the newer.
        val off = RecordingEngine(answers + reader)
        assertEquals(UserEditSave.Saved(), editor(engine = off, accounts = AddressReads(documents = mapOf("users/U1" to account))).save(session, UserEdit(loaded(), active = false)))
        assertEquals(JsonPrimitive(false), off.args("linkedRosterRowProfileFields")[0].jsonObject.getValue("user").jsonObject["isActive"])
        // Not read: saved, and the entry is said not to be; the next Save tries it again.
        sink.written.clear()
        assertEquals(UserEditSave.SavedRowNotUpdated("offline"), editor(engine = RecordingEngine(answers + reader), accounts = AddressReads(failing = setOf("users/U1"))).save(session, UserEdit(loaded(), trade = trade)))
        assertEquals(listOf("users/U1"), sink.written.map { it.first })
    }

    @Test fun aFailedCopyStillSavesVatAndUtrAndSaysTheRowWasNotUpdated() = runTest {
        // Before the fix a failed copy returned at once: VAT and UTR were never written.
        reads.row = StoredRowRead.Failed("Missing or insufficient permissions.")
        val out = editor().save(session, UserEdit(loaded(), trade = TradePick("Other", "Estimator"), sensitive = "GB123" to "999"))
        assertEquals(UserEditSave.SavedRowNotUpdated("Missing or insufficient permissions."), out)
        assertEquals(listOf("users/U1"), sink.written.map { it.first })
        assertEquals("GB123", sink.committed.single().single().also { assertEquals("users/U1/private/taxIds", it.first) }.second!!["vatNumber"])
    }

    @Test fun aSecondSaveCopiesTheRowAgain() = runTest {
        // Before the fix nothing was left to save once the trade was stored, so the row could never catch up.
        reads.row = StoredRowRead.Failed("Missing or insufficient permissions.")
        val editor = editor()
        assertEquals(UserEditSave.SavedRowNotUpdated("Missing or insufficient permissions."), editor.save(session, UserEdit(loaded(), trade = TradePick("Other", "Estimator"))))
        reads.row = StoredRowRead.Found(row)
        val retry = UserEdit(loaded(), retryRow = true)
        assertTrue(retry.hasChanges)
        assertEquals(UserEditSave.Saved(), editor.save(session, retry))
        assertEquals(listOf("users/U1", "organizations/org1/operatives/op1"), sink.written.map { it.first })
    }

    @Test fun noTradeChangeAsksNothingAboutTheTradeButStillCopiesTheRow() = runTest {
        editor().save(session, UserEdit(loaded(), annualLeaveEnabled = false))
        assertTrue(!engine.called("editUserTradeError"))
        // RULEBOOK §11: every profile save, not only a trade change.
        assertTrue(engine.called("linkedRosterRowFor"))
    }

    @Test fun aDeactivationWhoseJobsStepFailsStillTakesTheRowOffActive() = runTest {
        // Second review of #372 (Medium): the jobs step ran inside Active and returned before the row copy, so the
        // person's Operatives entry stayed active.
        val leavesJobs = RecordingEngine(answers + ("changeRemovesJobManager" to { _ -> JsonPrimitive(true) }))
        val out = editor(engine = leavesJobs, listener = JobsNeverRead()).save(session, UserEdit(loaded(), active = false))
        assertTrue("$out", out is UserEditSave.Failed && out.partly && !out.rowNotUpdated)
        assertEquals(JsonPrimitive(false), leavesJobs.args("linkedRosterRowProfileFields")[0].jsonObject["user"]!!.jsonObject["isActive"])
        assertEquals(listOf("users/U1", "organizations/org1/operatives/op1"), sink.written.map { it.first })
    }

    @Test fun aRefusedVatSaveAfterAFailedCopySaysTheRowWasLeft() = runTest {
        reads.row = StoredRowRead.Failed("Missing or insufficient permissions.")
        val refuses = RecordingEngine(answers + ("sensitiveProfileChangeFields" to { _ -> json("""{"ok":false,"error":"Enter a valid UTR."}""") }))
        val out = editor(engine = refuses).save(session, UserEdit(loaded(), trade = TradePick("Other", "Estimator"), sensitive = "GB123" to "x"))
        assertEquals(UserEditSave.Failed("Enter a valid UTR.", partly = true, rowNotUpdated = true), out)
    }

    @Test fun someoneWithNoRosterRowIsNeverToldItWasNotUpdated() = runTest {
        // Second review of #372 (Low 2): not in operative mode, so there is no row to copy, read or not.
        val manager = JsonObject(person + ("permissions" to json("""{"operativeMode":false,"manager":true}""")))
        assertEquals(UserEditSave.Saved(), editor().save(session, UserEdit(loaded(linkedRow = null, person = manager), annualLeaveEnabled = false)))
        assertTrue(!engine.called("linkedRosterRowFor"))
    }

    @Test fun aRowCopyTheServerHasNotConfirmedIsNotDone() = runTest {
        // Second review of #372 (Low 3): as every other write of this editor, unconfirmed is not saved.
        sink.onUpdate = { path -> if ("/operatives/" in path) sink.answerAtOnce = null }
        val out = editor().save(session, UserEdit(loaded(), trade = TradePick("Other", "Estimator")))
        assertEquals(UserEditSave.SavedRowNotUpdated(UserEditor.NOT_CONFIRMED), out)
    }

    @Test fun aCachedOrFailedReadOfTheRowsIsNotLoaded() {
        // Review of #372 (L2): before, a failed or cached read of the `operatives` rows passed as "no row of theirs".
        val served = Live.Rows(listOf(row), fromCache = false, failedSources = 0)
        val people = Live.Rows(listOf(person), fromCache = false, failedSources = 0)
        assertEquals(LinkedRowInputs(person, listOf(person), listOf(row), privatePay = true), linkedRowInputs(person, people, served, privatePay = true))
        assertEquals(null, linkedRowInputs(person, people, Live.Rows(emptyList(), fromCache = false, failedSources = 1), true))
        assertEquals(null, linkedRowInputs(person, people, Live.Rows(listOf(row), fromCache = true, failedSources = 0), true))
        assertEquals(null, linkedRowInputs(person, Live.Rows(listOf(person), fromCache = true, failedSources = 0), served, true))
        assertEquals(null, linkedRowInputs(person, people, null, true))
        assertEquals(null, linkedRowInputs(person, people, Live.RulesUnavailable, true))
        // `privatePay` with no answer: pay is never guessed onto the row.
        assertEquals(null, linkedRowInputs(person, people, served, null))
    }

    @Test fun aSaveThatWroteNothingCopiesNothing() = runTest {
        // Only the private VAT / UTR document: the profile is untouched, so the row is not asked about.
        editor().save(session, UserEdit(loaded(), sensitive = "GB123" to "999"))
        assertTrue(!engine.called("linkedRosterRowFor"))
    }
}
