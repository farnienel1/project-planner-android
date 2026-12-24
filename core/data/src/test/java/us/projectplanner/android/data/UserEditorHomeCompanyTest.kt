package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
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
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.PlannedQuery

/**
 * A toggle, the trade and the leave settings belong to the person's own company (RULEBOOK §11, 1.174.0): Edit user asks
 * `homeCompanyEditRefusal` with the fields the save would write on `users/{uid}`, before it sends anything. A refusal, or
 * no answer, writes nothing of that save. The canned answer follows the contract's samples; the real rulebook answers all
 * of them on the emulator (`UserEditRulesTest`).
 */
class UserEditorHomeCompanyTest {
    private object NoListener : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val refused = UserEditSave.Refused("Change this in Sam's own company.")

    /** What `homeCompanyEditRefusal` was asked, in order. */
    private val asked = mutableListOf<JsonObject>()

    private val answers: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + mapOf(
        "homeCompanyEditRefusal" to { a ->
            asked += a[0].jsonObject
            cannedWriteRules.getValue("homeCompanyEditRefusal")(a)
        },
        "lineManagerRequiredError" to { _ -> JsonNull },
        "editUserTradeError" to { _ -> JsonNull },
        "addUserLeaveDays" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.toDouble()) },
        "permissionsWriteMap" to { a -> JsonObject(mapOf("materials" to (a[0].jsonObject["materials"] ?: JsonPrimitive(false)))) },
        // What is given and differs is set; null takes a stored field off.
        "userProfileWriteFields" to { a ->
            val (before, next) = a.map { it.jsonObject }
            JsonObject(mapOf(
                "set" to JsonObject(next.filter { (key, value) -> value != JsonNull && before[key] != value }),
                "remove" to JsonArray(next.filter { (key, value) -> value == JsonNull && key in before }.keys.map(::JsonPrimitive)),
            ))
        },
        "memberNameValidationError" to { _ -> JsonNull },
        "memberNameEditPlan" to { a ->
            val input = a[0].jsonObject
            JsonObject(mapOf("writeEntry" to JsonPrimitive(true), "writeAccount" to JsonPrimitive(input["homeOrganizationId"] == input["organizationId"])))
        },
        "memberNameWriteFields" to { a -> JsonObject(a[0].jsonObject.filterKeys { it == "firstName" || it == "surname" }) },
        "memberNamePath" to { _ -> JsonPrimitive("organizations/org1/memberNames/U1") },
        // Each of these would be written if the save were not refused first.
        "accountTypeChangeWrites" to { _ -> json("""{"ok":true,"role":"operative","writes":[{"path":"users/U1","kind":"userProfile","fields":{"role":"operative"}}],"note":null}""") },
        "lineManagerChangeBlock" to { _ -> json("""{"blocked":false,"reports":[],"message":null}""") },
        "userActiveWrites" to { a -> json("""{"w":[{"path":"users/U1","kind":"userProfile","fields":{"isActive":${a[0].jsonObject["isActive"]}}}]}""")["w"]!! },
        "changeRemovesJobManager" to { _ -> JsonPrimitive(false) },
    )

    private val leaveYear = """"annualLeaveDaysPerYear":25,"annualLeaveYearStartMonth":1,"annualLeaveYearEndMonth":12,"annualLeaveCarriesOver":false"""
    private val home = json("""{"id":"U1","firstName":"Sam","surname":"Lee","isActive":true,"role":"operative","organizationId":"org1",$leaveYear}""")
    private val away = JsonObject(home + ("organizationId" to JsonPrimitive("org2")))
    private val noCompany = JsonObject(home - "organizationId")
    private val admin = json("""{"id":"a1","role":"admin"}""")
    private val session = Session("a1", "a@x.test", "org1", "Org", "Europe/London", "admin", admin, admin)

    private fun loaded(person: JsonObject, repairLevel: String? = null) = EditUserState.Ready(
        summary = PersonState.Ready(person, "Operative", "", "active", "", "—", ProfilePay.Hidden, emptyList(), false, 0, false),
        stored = person, person = person, roster = listOf(person), storedRoster = listOf(person), members = null,
        level = "operative", isSelf = false, viewerIsAdmin = true, ghost = false, superAdmin = false, canEdit = true,
        sections = EditUserSections(true, true, true, true, true, true, true, trade = true),
        canChangeLineManager = true, canWriteName = true, permissionRows = emptyList(), candidates = emptyList(),
        selectedLineManagerIds = emptyList(), hasNoLineManager = true,
        lineManagerOptions = LineManagerOptions(required = false, allowsNoLineManager = true, noLineManagerLabel = "", noLineManagerHelp = ""),
        outOfSyncMessage = null, repairLevel = repairLevel,
        allowance = AllowanceToggle("t", "d", "n", on = true), sensitive = SensitiveFields.HeldByAdmin(""), active = true,
        lineManagerLockedMessage = "", adminLockedMessage = "", nameRefusedMessage = "",
        onlineOnlyMessage = "", pendingSyncLabel = "", offline = false, entitlement = LeaveEntitlement.of(person),
    )

    private val sink = FakeSink()
    private suspend fun save(edit: UserEdit, rules: Map<String, (JsonArray) -> JsonElement> = answers): UserEditSave {
        val engine = CannedEngine(rules)
        return UserEditor(engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), NoListener, MutableStateFlow(true), readWaitMillis = 1_000).save(session, edit)
    }

    /** The settings of the account, one save each, and the fields each would write. */
    private fun settings(person: JsonObject): Map<UserEdit, Set<String>> = mapOf(
        UserEdit(loaded(person), toggles = mapOf("materials" to true)) to setOf("materials", "permissions.materials"),
        UserEdit(loaded(person), trade = TradePick("Other", "Estimator")) to setOf("tradeTypePreset", "tradeTypeCustom"),
        UserEdit(loaded(person), annualLeaveEnabled = false) to setOf("annualLeaveEnabled"),
        UserEdit(loaded(person), leave = LeaveEntitlementChange(daysText = "28")) to setOf("annualLeaveDaysPerYear"),
        UserEdit(loaded(person), leave = LeaveEntitlementChange(carriesOver = true)) to setOf("annualLeaveCarriesOver"),
        UserEdit(loaded(person), leave = LeaveEntitlementChange(startDay = Answered("2026-06-01"))) to setOf("employmentStartDate"),
    )

    @Test fun aSettingOfAnotherCompanysPersonIsRefusedInTheRulebooksWords() = runTest {
        for ((edit, fields) in settings(away)) {
            assertEquals("$fields", refused, save(edit))
            val input = asked.last()
            assertEquals(JsonPrimitive("org1"), input["organizationId"])
            assertEquals(JsonPrimitive("org2"), input["homeOrganizationId"])
            assertEquals(JsonPrimitive("Sam"), input["firstName"])
            assertEquals(fields, input.getValue("changedFields").jsonArray.map { it.jsonPrimitive.content }.toSet())
        }
        assertEquals("nothing is written", emptyList<Any>(), sink.written)
    }

    /** Clearing the start date changes it too: a field taken off is one of the fields the save would write. */
    @Test fun aClearedStartDateIsRefusedToo() = runTest {
        val started = JsonObject(away + ("employmentStartDate" to JsonPrimitive("2026-05-11")))
        assertEquals(refused, save(UserEdit(loaded(started), leave = LeaveEntitlementChange(startDay = Answered(null)))))
        assertTrue(sink.written.isEmpty())
    }

    /** The half-saved user type, this company's name and Active are all in the save: none of them goes out. */
    @Test fun nothingElseOfARefusedSaveIsWritten() = runTest {
        val edit = UserEdit(loaded(away, repairLevel = "operative"), toggles = mapOf("materials" to true), active = false, name = NameEdit("Samira", "Lee"))
        assertEquals("the name as it was typed, as on the web", UserEditSave.Refused("Change this in Samira's own company."), save(edit))
        assertEquals(emptyList<Any>(), sink.written)
    }

    @Test fun whatEachCompanyKeepsForItselfIsStillSaved() = runTest {
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(away), name = NameEdit("Samira", "Lee"))))
        assertEquals(listOf("organizations/org1/memberNames/U1"), sink.written.map { it.first })
        assertTrue("nothing of the account changes, so there is nothing to ask", asked.isEmpty())
    }

    @Test fun inTheirOwnCompanyAndWithNoCompanyOnTheAccountTheSaveGoesOn() = runTest {
        for (person in listOf(home, noCompany)) {
            sink.written.clear()
            for ((edit, fields) in settings(person)) {
                assertEquals("$fields", UserEditSave.Saved(), save(edit))
                val (path, sent) = sink.written.last()
                assertEquals("users/U1", path)
                assertEquals(fields, sent.keys - setOf("updatedAt", "updatedBy", "updatedFrom"))
            }
        }
    }

    @Test fun noAnswerFromTheRulesWritesNothing() = runTest {
        for (person in listOf(home, away)) {
            val edit = UserEdit(loaded(person, repairLevel = "operative"), toggles = mapOf("materials" to true), active = false)
            assertEquals(UserEditSave.RulesUnavailable, save(edit, answers - "homeCompanyEditRefusal"))
        }
        assertEquals(emptyList<Any>(), sink.written)
    }
}
