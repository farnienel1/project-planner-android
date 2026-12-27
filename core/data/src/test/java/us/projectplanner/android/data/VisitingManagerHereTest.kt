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
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedReasons
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.VisitingManagerAccess

/**
 * A manager with Operatives whose own company is another one (rulebook 1.201.1, P968): what `visitingOperativesManagerAccess` is told
 * ([visitingManagerHere]), and that their Save on Edit user writes this company's own name for the person and nothing else
 * ([saveNameHere]). The real rule is asked on the emulator (`HomeQuickActionRulesTest`, `PeopleDataTest`).
 */
class VisitingManagerHereTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    // MARK: - What the rule is told

    private val viewer = json("""{"id":"vic","role":"manager","organizationId":"org1","homeOrganizationId":"org2"}""")

    private suspend fun told(person: String): JsonArray {
        val asked = mutableListOf<JsonArray>()
        val rules = mapOf<String, (JsonArray) -> JsonElement>("visitingOperativesManagerAccess" to { a -> asked += a; json("""{"visiting":true,"editsName":true,"editsQualifications":false}""") })
        assertEquals(VisitingManagerAccess(visiting = true, editsName = true, editsQualifications = false), CannedEngine(rules).visitingManagerHere(viewer, json(person), "boss", "org1"))
        return asked.single()
    }

    @Test fun theRuleIsToldTheOpenCompanyOfSomebodyWhoseAccountNamesNone() = runTest {
        val options = json("""{"organizationId":"org1","creatorUserId":"boss"}""")
        val away = """{"id":"o1","role":"operative","organizationId":"org3"}"""
        assertEquals("as the list has them", JsonArray(listOf(viewer, json(away), options)), told(away))
        assertEquals(JsonPrimitive("org1"), told("""{"id":"o1","role":"operative","accountNamesNoCompany":true}""")[1].jsonObject["organizationId"])
        assertNull("not read is not known", told("""{"id":"o1","role":"operative"}""")[1].jsonObject["organizationId"])
    }

    @Test fun halfAnAnswerIsNone() = runTest {
        for (answer in listOf("""{"visiting":true}""", """{"visiting":true,"editsName":"yes","editsQualifications":true}""")) {
            assertNull(CannedEngine(mapOf("visitingOperativesManagerAccess" to { _ -> json(answer) })).visitingManagerHere(viewer, viewer, null, "org1"))
        }
        assertNull(CannedEngine(emptyMap()).visitingManagerHere(viewer, viewer, null, "org1"))
    }

    // MARK: - What the page is

    private val olly = json("""{"id":"o1","firstName":"Olly","surname":"Operative","role":"operative","organizationId":"org1"}""")
    private val both = VisitingManagerAccess(visiting = true, editsName = true, editsQualifications = true)

    private fun loaded(visitor: VisitingManagerAccess = both, canEdit: Boolean = false) = EditUserState.Ready(
        summary = PersonState.Ready(olly, "Operative", "", "active", "", "—", ProfilePay.Hidden, emptyList(), false, 0, false),
        stored = olly, person = olly, roster = listOf(olly), storedRoster = listOf(olly), members = null,
        level = "operative", isSelf = false, viewerIsAdmin = false, ghost = false, superAdmin = false, canEdit = canEdit,
        sections = EditUserSections.NONE, canChangeLineManager = false, canWriteName = true, permissionRows = emptyList(), candidates = emptyList(),
        selectedLineManagerIds = emptyList(), hasNoLineManager = false,
        lineManagerOptions = LineManagerOptions(required = true, allowsNoLineManager = false, noLineManagerLabel = "", noLineManagerHelp = ""),
        outOfSyncMessage = null, repairLevel = null,
        allowance = AllowanceToggle("t", "d", "n", on = true), sensitive = SensitiveFields.HeldByAdmin(""), active = true,
        lineManagerLockedMessage = "", adminLockedMessage = "", nameRefusedMessage = "NOT YOURS TO CHANGE",
        onlineOnlyMessage = "", pendingSyncLabel = "", offline = false, visitor = visitor,
    )

    @Test fun onlyWhatTheRuleOpensIsOpen() {
        fun of(page: EditUserState.Ready) = listOf(page.onlyNameAndQualifications, page.editsName, page.opensForEdit)
        assertEquals(listOf(true, true, true), of(loaded()))
        assertEquals("somebody they may not change: view only, as before", listOf(false, false, false), of(loaded(VisitingManagerAccess(true, false, false))))
        assertEquals("everybody else's page is as it was", listOf(false, true, true), of(loaded(VisitingManagerAccess.NONE, canEdit = true)))
    }

    // MARK: - Save

    private object NoListener : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private val path = "organizations/org1/memberNames/o1"
    private val session = Session("vic", "vic@x.test", "org1", "Org", "Europe/London", "manager", json("{}"), json("""{"role":"manager","homeOrganizationId":"org2"}"""))
    private val answers: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + cannedReasons + mapOf(
        "memberNameValidationError" to { a -> if (a.single().jsonObject["firstName"]!!.jsonPrimitive.content.isBlank()) JsonPrimitive("Enter a first name.") else JsonNull },
        "memberNamePath" to { a -> JsonPrimitive("organizations/${a[0].jsonPrimitive.content}/memberNames/${a[1].jsonPrimitive.content}") },
        "memberNameWriteFields" to { a ->
            val name = a.single().jsonObject
            JsonObject(mapOf("firstName" to name.getValue("firstName"), "surname" to name.getValue("surname"), "updatedBy" to name.getValue("writerUserId"), "updatedFrom" to name.getValue("platform")))
        },
        "parseMemberNameDocuments" to { a ->
            JsonObject((a.single() as JsonArray).associate { it.jsonObject.getValue("id").jsonPrimitive.content.lowercase() to it.jsonObject.getValue("data") })
        },
    )
    private val sink = FakeSink()

    private suspend fun save(edit: UserEdit, rules: Map<String, (JsonArray) -> JsonElement> = answers, online: Boolean = true): UserEditSave {
        val engine = CannedEngine(rules)
        return UserEditor(engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), NoListener, MutableStateFlow(online), readWaitMillis = 1_000).save(session, edit)
    }

    private fun assertNothingWritten() = assertTrue(sink.committed.flatten().isEmpty() && sink.committedUpdates.isEmpty() && sink.committedMerges.isEmpty() && sink.batches.isEmpty() && sink.written.isEmpty())

    @Test fun saveWritesTheNameUsedHereAndNothingElse() = runTest {
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(), name = NameEdit("Oliver", "Operative"))))
        val fields = mapOf("firstName" to "Oliver", "surname" to "Operative", "updatedBy" to "vic", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME")
        assertEquals(listOf(path to fields), sink.committed.flatten())
        assertTrue("no account, entry, pay or email claim", sink.committedUpdates.isEmpty() && sink.committedMerges.isEmpty() && sink.batches.isEmpty() && sink.written.isEmpty())
    }

    /** RULEBOOK §1: a colleague corrected the surname while the page was open, and only the first name was typed. */
    @Test fun thePartNobodyChangedStaysAsItIsStoredNow() = runTest {
        sink.docs[path] = json("""{"firstName":"Olly","surname":"Operator"}""")
        save(UserEdit(loaded(), name = NameEdit("Oliver", "Operative")))
        assertEquals("Oliver" to "Operator", sink.committed.flatten().single().second!!.let { it["firstName"] to it["surname"] })
    }

    @Test fun aNameThatIsRefusedIsNotSaved() = runTest {
        assertEquals(UserEditSave.Refused("Enter a first name."), save(UserEdit(loaded(), name = NameEdit(" ", "Operative"))))
        assertEquals(UserEditSave.Refused("NOT YOURS TO CHANGE"), save(UserEdit(loaded(VisitingManagerAccess(true, editsName = false, editsQualifications = true)), name = NameEdit("Oliver", "Operative"))))
        sink.transactionErrors += Refusal("permission-denied")
        assertEquals("the server's refusal, in the page's words", UserEditSave.Refused("NOT YOURS TO CHANGE"), save(UserEdit(loaded(), name = NameEdit("Oliver", "Operative"))))
        sink.transactionErrors += Refusal("unavailable")
        assertEquals(UserEditSave.Failed("Check your connection and try again."), save(UserEdit(loaded(), name = NameEdit("Oliver", "Operative"))))
        assertNothingWritten()
    }

    /** Nothing but the name is on their page: a save that brings more is not from it, and none of it is written. */
    @Test fun nothingElseIsSavedForThem() = runTest {
        val name = NameEdit("Oliver", "Operative")
        for (more in listOf(
            UserEdit(loaded(), name = name, active = false), UserEdit(loaded(), name = name, mobile = "07700 900001"), UserEdit(loaded(), name = name, email = "o@x.test"),
            UserEdit(loaded(), name = name, toggles = mapOf("materials" to true)), UserEdit(loaded(), name = name, lineManagers = LineManagerPick(listOf("m1"), none = false)), UserEdit(loaded(), active = false),
        )) assertEquals(UserEditSave.RulesUnavailable, save(more))
        assertNothingWritten()
    }

    @Test fun offlineOrWithoutAnAnswerNothingIsSaved() = runTest {
        val edit = UserEdit(loaded(), name = NameEdit("Oliver", "Operative"))
        assertEquals(UserEditSave.Offline, save(edit, online = false))
        for (rule in listOf("memberNameValidationError", "memberNamePath", "memberNameWriteFields")) assertEquals(rule, UserEditSave.RulesUnavailable, save(edit, answers - rule))
        assertNothingWritten()
        sink.docs[path] = json("""{"firstName":"Olly","surname":"Operator"}""")
        assertEquals(UserEditSave.RulesUnavailable, save(edit, answers - "parseMemberNameDocuments"))
        sink.holdTransactions = true
        assertEquals("not confirmed is not saved", UserEditSave.Failed(UserEditor.NOT_CONFIRMED), save(edit))
        assertFalse(sink.committed.flatten().any { it.first == path })
    }
}
