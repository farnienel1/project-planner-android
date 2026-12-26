package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.PermissionToggleRow
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text

/**
 * A toggle, the trade, the leave settings and the mobile belong to the person's own company (RULEBOOK §11, 1.174.0, 1.179.0): Edit user asks
 * `homeCompanyEditRefusal` with the fields the save would write on `users/{uid}`, before it sends anything. A refusal, or
 * no answer, writes nothing of that save. The canned answer follows the contract's samples; the real rulebook answers all
 * of them on the emulator (`UserEditRulesTest`).
 */
class UserEditorHomeCompanyTest {
    private companion object {
        val STAMP = setOf("updatedAt", "updatedBy", "updatedFrom")
    }

    /** [company]: the open company's document as the server has it now; null: it cannot be read. [accounts]: users documents, by id. */
    private class Listener(private val company: JsonObject? = null, private val accounts: Map<String, PlannedRows> = emptyMap()) : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = when {
            path != "organizations/org1" -> accounts[path.removePrefix("users/")]?.let { flowOf(it) } ?: emptyFlow()
            company == null -> flowOf(PlannedRows(emptyList(), fromCache = true, failedSources = 1))
            else -> flowOf(PlannedRows(listOf(StoredDocument("org1", company)), fromCache = false, failedSources = 0))
        }
    }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val here = "users/U1/orgMemberships/org1"
    private val record = "organizations/org1/memberDetails/U1"
    private val refused = UserEditSave.Refused("Change this in Sam's own company.")

    /** What `homeCompanyEditRefusal` was asked, in order. */
    private val asked = mutableListOf<JsonObject>()

    /** The person's own company as each other rule was given it, by the rule's name. */
    private val homeGiven = mutableMapOf<String, JsonElement?>()

    /** As the rulebook's builders: `users/U1` only in the person's own company, their membership here always. */
    private fun accountOrMembership(home: JsonElement?, account: String, membership: String) =
        if (home == JsonPrimitive("org1")) account else membership

    private val answers: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + cannedAccountRules + cannedStatusHere + mapOf(
        "homeCompanyEditRefusal" to { a ->
            asked += a[0].jsonObject
            cannedWriteRules.getValue("homeCompanyEditRefusal")(a)
        },
        // The rulebook's words (1.194.0), as `PeopleRulesTest` has them from the real one.
        "COMPANY_DETAILS_UNREAD_MESSAGE" to { _ -> JsonPrimitive("This company's details could not be read, so nothing was changed. Try again.") },
        "SUPER_ADMIN_NOT_DEACTIVATED_MESSAGE" to { _ -> JsonPrimitive("The Super Admin cannot be deactivated.") },
        // By the role when it names a level, else by the toggles.
        "organizationLevelFor" to { a ->
            val membership = a[0].jsonObject.getValue("membership").jsonObject
            val role = (membership["role"] as? JsonPrimitive)?.content?.takeIf { it in setOf("admin", "manager", "operative") }
            val admin = "adminAccess" in membership.getValue("permissions").jsonObject
            JsonObject(mapOf("level" to JsonPrimitive(role ?: if (admin) "admin" else "operative")))
        },
        "lineManagerRequiredError" to { _ -> JsonNull },
        "editUserTradeError" to { _ -> JsonNull },
        "addUserLeaveDaysCheck" to { a -> JsonObject(mapOf("days" to JsonPrimitive(a[0].jsonPrimitive.content.toDouble()), "message" to JsonNull)) },
        "parseAnnualLeaveDefaults" to { _ -> JsonObject(mapOf("daysPerYear" to JsonPrimitive(25))) },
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
        "memberNameWriterManagesOperative" to { _ -> JsonPrimitive(false) },
        "personIdentityWrites" to { a ->
            homeGiven["personIdentityWrites"] = a[0].jsonObject["homeOrganizationId"]
            // The rule asks `homeCompanyEditRefusal` of what changes on the account itself.
            cannedPersonIdentityWrites { question ->
                asked += question[0].jsonObject
                cannedWriteRules.getValue("homeCompanyEditRefusal")(question)
            }.invoke(a)
        },
        "lineManagerChanged" to { _ -> JsonPrimitive(true) },
        "memberLineManagerWriteFields" to { _ -> json("""{"assignedManagerUserIds":["m2"],"assignedManagerUserId":"m2","hasNoLineManager":false}""") },
        "memberLineManagerPath" to { _ -> JsonPrimitive("organizations/org1/memberLineManagers/U1") },
        "orgLineManagerEditTarget" to { a ->
            val input = a[0].jsonObject
            homeGiven["orgLineManagerEditTarget"] = input["homeOrganizationId"]
            JsonPrimitive(if (input["homeOrganizationId"] == input["organizationId"]) "users" else "record")
        },
        "accountTypeChangeWrites" to { a ->
            val home = a[0].jsonObject.getValue("person").jsonObject["organizationId"]
            homeGiven["accountTypeChangeWrites"] = home
            val write = accountOrMembership(
                home,
                """{"path":"users/U1","kind":"userProfile","fields":{"role":"operative"}}""",
                """{"path":"users/U1/orgMemberships/org1","kind":"membership","role":"operative","permissions":{"operativeMode":true}}""",
            )
            json("""{"ok":true,"role":"operative","writes":[$write],"note":null}""")
        },
        "lineManagerChangeBlock" to { _ -> json("""{"blocked":false,"reports":[],"message":null}""") },
        "userActiveWrites" to { a ->
            val home = a[0].jsonObject.getValue("person").jsonObject["organizationId"]
            homeGiven["userActiveWrites"] = home
            homeGiven["userActiveWrites roster"] = a[0].jsonObject.getValue("roster").jsonArray.single().jsonObject["organizationId"]
            val write = accountOrMembership(
                home,
                """{"path":"users/U1","kind":"userProfile","fields":{"isActive":false}}""",
                """{"path":"users/U1/orgMemberships/org1","kind":"membership","fields":{"accountActive":false}}""",
            )
            Json.parseToJsonElement("[$write]")
        },
        "changeRemovesJobManager" to { _ -> JsonPrimitive(false) },
    )

    private val leaveYear = """"annualLeaveDaysPerYear":25,"annualLeaveYearStartMonth":1,"annualLeaveYearEndMonth":12,"annualLeaveCarriesOver":false"""
    private val home = json("""{"id":"U1","firstName":"Sam","surname":"Lee","isActive":true,"role":"operative","organizationId":"org1",$leaveYear}""")
    private val away = JsonObject(home + ("organizationId" to JsonPrimitive("org2")))
    private val noCompany = JsonObject(home - "organizationId")
    /** The signed-in person's own row in a second company (`organizationSessionUser`): the open company, their own beside it. */
    private val sessionCopy = JsonObject(home + ("homeOrganizationId" to JsonPrimitive("org2")))
    private val admin = json("""{"id":"a1","role":"admin"}""")
    private val session = Session("a1", "a@x.test", "org1", "Org", "Europe/London", "admin", admin, admin)

    private val members = json("""{"a1":"admin","U1":"operative"}""")
    private fun loaded(person: JsonObject, repairLevel: String? = null, isSelf: Boolean = false, linkedRow: LinkedRowInputs? = null) = EditUserState.Ready(
        summary = PersonState.Ready(person, "Operative", "", "active", "", "—", ProfilePay.Hidden, emptyList(), false, 0, false),
        stored = person, person = person, roster = listOf(person), storedRoster = listOf(person), members = members, creatorUserId = "a1",
        level = "operative", isSelf = isSelf, viewerIsAdmin = true, ghost = false, superAdmin = false, canEdit = true,
        sections = EditUserSections(true, true, true, true, true, true, true, trade = true),
        canChangeLineManager = true, canWriteName = true, permissionRows = emptyList(), candidates = emptyList(),
        selectedLineManagerIds = emptyList(), hasNoLineManager = true,
        lineManagerOptions = LineManagerOptions(required = false, allowsNoLineManager = true, noLineManagerLabel = "", noLineManagerHelp = ""),
        outOfSyncMessage = null, repairLevel = repairLevel,
        allowance = AllowanceToggle("t", "d", "n", on = true), sensitive = SensitiveFields.HeldByAdmin(""), active = true,
        lineManagerLockedMessage = "", adminLockedMessage = "", nameRefusedMessage = "",
        onlineOnlyMessage = "", pendingSyncLabel = "", offline = false, entitlement = LeaveEntitlement.of(person), linkedRow = linkedRow,
    )

    private val sink = FakeSink()
    private fun editor(rules: Map<String, (JsonArray) -> JsonElement> = answers, reads: UserDeleteReads = AddressReads(), company: JsonObject? = null, accounts: Map<String, PlannedRows> = emptyMap()): UserEditor {
        val engine = CannedEngine(rules)
        return UserEditor(engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), Listener(company, accounts), MutableStateFlow(true), readWaitMillis = 1_000, reads = reads)
    }
    private suspend fun save(edit: UserEdit, rules: Map<String, (JsonArray) -> JsonElement> = answers): UserEditSave = editor(rules).save(session, edit)

    /** The settings of the account, one save each, and the fields each would write. */
    private fun settings(person: JsonObject): Map<UserEdit, Set<String>> = mapOf(
        UserEdit(loaded(person), toggles = mapOf("materials" to true)) to setOf("materials", "permissions.materials"),
        UserEdit(loaded(person), trade = TradePick("Other", "Estimator")) to setOf("tradeTypePreset", "tradeTypeCustom"),
        UserEdit(loaded(person), annualLeaveEnabled = false) to setOf("annualLeaveEnabled"),
        UserEdit(loaded(person), leave = LeaveEntitlementChange(daysText = "28")) to setOf("annualLeaveDaysPerYear"),
        UserEdit(loaded(person), leave = LeaveEntitlementChange(carriesOver = true)) to setOf("annualLeaveCarriesOver"),
        UserEdit(loaded(person), leave = LeaveEntitlementChange(startDay = Answered("2026-06-01"))) to setOf("employmentStartDate"),
    )

    /** 1.195.0: this company's own record of them has these, never their account. One batch; the record says who wrote it. */
    @Test fun aDetailOfAnotherCompanysPersonGoesOnThisCompanysRecord() = runTest {
        for ((edit, fields) in (settings(away) + settings(sessionCopy)).filterValues { "materials" !in it }) {
            sink.batches.clear()
            assertEquals("$fields", UserEditSave.Saved(), save(edit))
            val op = sink.batches.single().single() as SinkOp.SetDoc
            assertEquals(record, op.path)
            assertTrue("one that is not there is made", op.merge)
            assertEquals(fields + STAMP, op.fields.keys)
            assertEquals(listOf("a1", "android", "SERVER_TIME"), listOf(op.fields["updatedBy"], op.fields["updatedFrom"], op.fields["updatedAt"]))
        }
        assertEquals("nothing of the account is left to ask of", emptyList<Any>(), asked)
        assertTrue(sink.written.none { it.first == "users/U1" })
    }

    /** What is compared is the record as it is now: a detail as it stands there writes nothing, whatever the account says. */
    @Test fun aDetailIsComparedWithTheRecordAndNeverWithTheAccount() = runTest {
        val kept = AddressReads(documents = mapOf(record to json("""{"annualLeaveDaysPerYear":28.0,"employmentStartDate":"2026-05-11"}""")))
        val page = loaded(JsonObject(away + ("employmentStartDate" to JsonPrimitive("2020-01-01"))))
        assertEquals(UserEditSave.Saved(), editor(reads = kept).save(session, UserEdit(page, leave = LeaveEntitlementChange(daysText = "28"))))
        assertEquals(emptyList<Any>(), sink.written)
        assertEquals(UserEditSave.Saved(), editor(reads = kept).save(session, UserEdit(page, leave = LeaveEntitlementChange(startDay = Answered(null)))))
        assertEquals("cleared: taken off the record", record to "DELETE", sink.written.single().let { it.first to it.second["employmentStartDate"] })
    }

    /** The record could not be read: a detail is not saved, in the rulebook's words, and what is not a detail is. */
    @Test fun noDetailIsSavedWhileTheRecordIsNotRead() = runTest {
        for (reads in listOf(AddressReads(failing = setOf(record)), AddressReads(refused = setOf(record)))) {
            val details = settings(away).filterValues { "materials" !in it }.keys + UserEdit(loaded(away), mobile = "") +
                UserEdit(loaded(away), leave = LeaveEntitlementChange(startDay = Answered(null)))
            for (edit in details.filter { it.hasChanges }) {
                val out = editor(reads = reads).save(session, edit.copy(name = NameEdit("Samira", "Lee"), loaded = loaded(JsonObject(away + ("employmentStartDate" to JsonPrimitive("2026-05-11"))))))
                assertEquals(UserEditSave.Refused("NOT LOADED"), out)
            }
            assertEquals(emptyList<Any>(), sink.written)
            assertEquals(UserEditSave.Saved(), editor(reads = reads).save(session, UserEdit(loaded(away), name = NameEdit("Samira", "Lee"))))
            assertEquals(listOf("organizations/org1/memberNames/U1"), sink.written.map { it.first })
            sink.written.clear()
        }
    }

    /** Only an admin of this company sets these: anybody else's save is refused in the rulebook's words, and nothing of it goes out. */
    @Test fun aDetailIsNotAManagersToChange() = runTest {
        for ((edit, fields) in settings(away)) {
            val page = loaded(away).let { it.copy(viewerIsAdmin = false, sections = it.sections.copy(adminMembershipWrite = false)) }
            assertEquals(refused, save(edit.copy(loaded = page)))
            assertEquals(fields, asked.last().getValue("changedFields").jsonArray.map { it.jsonPrimitive.content }.toSet())
        }
        assertEquals(emptyList<Any>(), sink.written)
    }

    /** What is on the account stays their own company's: with it in the save, the name, the level, Active and the details are not sent either. */
    @Test fun nothingElseOfARefusedSaveIsWritten() = runTest {
        val edit = UserEdit(
            loaded(away, repairLevel = "operative").copy(canChangeEmail = true), email = "new@x.test", toggles = mapOf("materials" to true), annualLeaveEnabled = false,
            active = false, name = NameEdit("Samira", "Lee"),
        )
        assertEquals("the name as it was typed, as on the web", UserEditSave.Refused("Change this in Samira's own company."), save(edit))
        assertEquals(emptyList<Any>(), sink.written)
    }

    // MARK: - 1.195.0: their toggles are on their membership here

    private fun toggled(person: JsonObject = away, materials: Boolean = true) = UserEdit(
        loaded(person).copy(permissionRows = listOf(toggle("materials", !materials), toggle("siteAudit", true))),
        toggles = mapOf("materials" to materials, "siteAudit" to true),
    )
    private fun toggle(field: String, on: Boolean) = PermissionToggleRow(field, field, "", visible = true, editable = true, value = on, note = null)
    private val bothToggles = "permissionsWriteMap" to { a: JsonArray -> JsonObject(listOf("materials", "siteAudit").associateWith { a[0].jsonObject[it] ?: JsonPrimitive(false) }) }
    private fun membership(text: String?) = AddressReads(documents = if (text == null) emptyMap() else mapOf(here to json(text)))

    @Test fun aToggleOfAnotherCompanysPersonGoesOnTheirMembershipHere() = runTest {
        // The account says the opposite of the page: what changed is what differs from the page.
        val edit = toggled(JsonObject(away + mapOf("materials" to JsonPrimitive(true), "siteAudit" to JsonPrimitive(false))))
        assertEquals(UserEditSave.Saved(), editor(answers + bothToggles, membership("""{"role":"operative","permissions":{"materials":false}}""")).save(session, edit))
        val op = sink.batches.single().single() as SinkOp.UpdateDoc
        assertEquals(here to mapOf("permissions.materials" to true, "updatedAt" to "SERVER_TIME"), op.path to op.fields)
        assertEquals("the account's own toggles are not in it", emptyList<Any>(), asked)
    }

    /** A role and no toggle at all: those of its level hold only while there is none, so every one goes on as the page shows it. */
    @Test fun aMembershipWithNoToggleGetsEveryOne() = runTest {
        assertEquals(UserEditSave.Saved(), editor(answers + bothToggles, membership("""{"role":"operative"}""")).save(session, toggled()))
        assertEquals(mapOf("permissions.materials" to true, "permissions.siteAudit" to true, "updatedAt" to "SERVER_TIME"), sink.written.single().second)
        // One kept beside the map is one of its own; so is the change alone on a role that names no level.
        for (stored in listOf("""{"role":"operative","materials":false}""", """{"role":"member"}""")) {
            sink.written.clear()
            assertEquals(UserEditSave.Saved(), editor(answers + bothToggles, membership(stored)).save(session, toggled()))
            assertEquals(stored, listOf("permissions.materials"), sink.written.single().second.keys.filter { it.startsWith("permissions") })
        }
    }

    @Test fun aMissingMembershipIsMadeWhole() = runTest {
        assertEquals(UserEditSave.Saved(), editor(answers + bothToggles, membership(null)).save(session, toggled()))
        val op = sink.batches.single().single() as SinkOp.SetDoc
        assertEquals(here, op.path)
        assertEquals(
            mapOf("organizationId" to "org1", "role" to "operative", "accountActive" to true, "status" to "active", "permissions" to mapOf("materials" to true, "siteAudit" to true),
                "acceptedAt" to "SERVER_TIME", "updatedAt" to "SERVER_TIME"),
            op.fields,
        )
    }

    /** The membership could not be read, or the rules have no answer: nothing of the save goes out. */
    @Test fun aToggleIsNotSavedOnAGuess() = runTest {
        val edit = toggled().copy(name = NameEdit("Samira", "Lee"))
        val said = "This company's details could not be read, so nothing was changed. Try again."
        for (reads in listOf(AddressReads(failing = setOf(here)), AddressReads(refused = setOf(here)))) assertEquals(UserEditSave.Failed(said), editor(answers + bothToggles, reads).save(session, edit))
        for (rule in listOf("orgMembershipWriteFields", "ORG_MEMBERSHIP_PERMISSION_KEYS", "organizationLevelFor", "detailsKeptHere", "memberDetailsPath", "memberDetailsWrites"))
            assertEquals(rule, UserEditSave.RulesUnavailable, editor(answers + bothToggles - rule, membership("""{"role":"operative"}""")).save(session, edit.copy(annualLeaveEnabled = false)))
        assertEquals(emptyList<Any>(), sink.written)
    }

    // MARK: - 1.195.0: what the invitation said, saved by an admin

    private val typed = json("""{"tradeTypePreset":"Electrician","annualLeaveDaysPerYear":28,"mobileNumber":"07700 900111"}""")

    /** Filled in on the page and saved with it: what was changed there wins, and somebody else's detail set since stops the rest. */
    @Test fun theInvitationsDetailsAreSavedUnlessSomebodySetOneSince() = runTest {
        val edit = UserEdit(loaded(away), fromInvitation = typed, mobile = "07700 900222")
        assertTrue(edit.hasChanges)
        assertEquals(UserEditSave.Saved(), save(edit))
        assertEquals(
            mapOf("tradeTypePreset" to "Electrician", "annualLeaveDaysPerYear" to 28L, "mobileNumber" to "07700 900222"),
            sink.written.single().also { assertEquals(record, it.first) }.second - STAMP,
        )
        sink.written.clear()
        val since = AddressReads(documents = mapOf(record to json("""{"annualLeaveDaysPerYear":20}""")))
        assertEquals(UserEditSave.Saved(), editor(reads = since).save(session, edit))
        assertEquals(mapOf("mobileNumber" to "07700 900222"), sink.written.single().second - STAMP)
        sink.written.clear()
        assertEquals(UserEditSave.Refused("NOT LOADED"), editor(reads = AddressReads(failing = setOf(record))).save(session, edit.copy(mobile = null)))
        assertEquals(emptyList<Any>(), sink.written)
    }

    @Test fun whatEachCompanyKeepsForItselfIsStillSaved() = runTest {
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(away), name = NameEdit("Samira", "Lee"))))
        assertEquals(listOf("organizations/org1/memberNames/U1"), sink.written.map { it.first })
        assertTrue("nothing of the account changes, so there is nothing to ask", asked.isEmpty())
    }

    /** Every rule is given the company their account names, so nothing of the account is written from the second company. */
    @Test fun theSignedInPersonInASecondCompanyIsNeverTakenToBeAtHomeThere() = runTest {
        val edits = listOf(
            UserEdit(loaded(sessionCopy), name = NameEdit("Samira", "Lee")),
            UserEdit(loaded(sessionCopy), lineManagers = LineManagerPick(listOf("m2"), none = false)),
            UserEdit(loaded(sessionCopy), active = false),
            UserEdit(loaded(sessionCopy, repairLevel = "operative")),
        )
        for (edit in edits) assertEquals(UserEditSave.Saved(), save(edit))
        val rules = listOf("personIdentityWrites", "orgLineManagerEditTarget", "userActiveWrites", "userActiveWrites roster", "accountTypeChangeWrites")
        assertEquals(rules.associateWith { JsonPrimitive("org2") }, homeGiven)
        assertEquals(
            listOf("organizations/org1/memberNames/U1", "organizations/org1/memberLineManagers/U1", "users/U1/orgMemberships/org1", "users/U1/orgMemberships/org1"),
            sink.written.map { it.first },
        )
    }

    /** Change user type: this company's member list and the membership here, with the rulebook's note. The account is not written. */
    @Test fun theUserTypeOfAnotherCompanysPersonChangesInThisCompanyOnly() = runTest {
        val plan = "accountTypeChangeWrites" to { a: JsonArray ->
            homeGiven["accountTypeChangeWrites"] = a[0].jsonObject.getValue("person").jsonObject["organizationId"]
            json(
                """{"ok":true,"role":"manager","note":"HERE ONLY","writes":[
                    {"path":"organizations/org1","kind":"organizationMember","fields":{"members.U1":"manager"}},
                    {"path":"users/U1/orgMemberships/org1","kind":"membership","role":"manager","permissions":{"manager":true}}]}""",
            )
        }
        assertEquals(UserEditSave.Saved("HERE ONLY"), editor(answers + plan).changeType(session, loaded(away), "manager", emptyMap()))
        assertEquals(JsonPrimitive("org2"), homeGiven["accountTypeChangeWrites"])
        val (list, membership) = sink.written.also { assertEquals(2, it.size) }
        assertEquals("organizations/org1" to "manager", list.first to list.second["members.U1"])
        assertEquals("users/U1/orgMemberships/org1" to "manager", membership.first to membership.second["role"])
    }

    /**
     * The rule keeps the toggles as they are stored, so it is given the ones their membership here holds: never those of the page,
     * where an admin's are all on, which were then written as their own for the switches the page does not show.
     */
    @Test fun aChangeOfTypeKeepsWhatTheirMembershipHolds() = runTest {
        val given = mutableListOf<JsonObject>()
        val plan = "accountTypeChangeWrites" to { a: JsonArray ->
            given += a[0].jsonObject
            json("""{"ok":true,"role":"manager","note":null,"writes":[{"path":"organizations/org1","kind":"organizationMember","fields":{"members.U1":"manager"}}]}""")
        }
        val read = """"weeklyReports":true,"operatives":true,"timesheetSelfSign":false"""
        val admin = JsonObject(away + json("""{"role":"admin","isSuperAdmin":false,$read,"permissions":{$read}}"""))
        val held = json("""{"weeklyReports":false,"timesheetSelfSign":true}""")
        for ((page, toggles) in listOf(loaded(admin).copy(togglesHeld = held) to held, loaded(admin).copy(togglesHeld = json("{}")) to json("{}"))) {
            assertEquals(UserEditSave.Saved(), editor(answers + plan).changeType(session, page, "manager", mapOf("projects" to true)))
            val asked = given.last()
            val person = asked.getValue("person").jsonObject
            assertEquals(toggles, JsonObject(person.filterKeys { it in setOf("weeklyReports", "operatives", "timesheetSelfSign") }))
            assertEquals(toggles, person["permissions"])
            assertEquals("the level and the company as before", listOf("U1", "org2", "admin", "false"), listOf("id", "organizationId", "role", "isSuperAdmin").map { person.getValue(it).jsonPrimitive.content })
            assertEquals("only what was tapped", json("""{"projects":true}"""), asked["permissions"])
        }
        // Somebody of this company: as stored on their account.
        val own = JsonObject(admin + ("organizationId" to JsonPrimitive("org1")))
        assertEquals(UserEditSave.Saved(), editor(answers + plan).changeType(session, loaded(own), "manager", emptyMap()))
        assertEquals(own, given.last()["person"])
    }

    /** VAT and UTR are one document, their own company's: refused with no rule to ask, before anything of the save is sent. */
    @Test fun theTaxNumbersOfAnotherCompanysPersonAreNotSent() = runTest {
        val theirs = loaded(away, repairLevel = "operative").copy(sensitive = SensitiveFields.OtherCompanys)
        assertEquals(UserEditSave.RulesUnavailable, save(UserEdit(theirs, name = NameEdit("Samira", "Lee"), sensitive = "GB123" to "999")))
        assertEquals(emptyList<Any>(), sink.written)
    }

    /** An account that names no company: the copy says so with a null, and the open company is never taken for it. */
    @Test fun aCopyWhoseAccountNamesNoCompanyHasNoHome() {
        assertEquals(JsonNull, homeOrganizationOf(JsonObject(home + ("homeOrganizationId" to JsonNull))))
        assertEquals(JsonPrimitive("org1"), homeOrganizationOf(home))
        assertEquals(null, homeOrganizationOf(noCompany))
    }

    // MARK: - 1.179.0 (P796): the mobile, and their row on this company's Operatives list

    /** 1.195.0: their number here is this company's: an admin's to change, and their own. It is none of the identity rule's. */
    @Test fun theMobileOfAnotherCompanysPersonIsThisCompanysOwn() = runTest {
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(away), mobile = " 07700 900123 ", name = NameEdit("Sam", "Leigh"))))
        assertEquals(listOf(listOf("organizations/org1/memberNames/U1", record)), sink.batches.map { ops -> ops.map { it.path } })
        assertEquals("07700 900123", sink.written.last().second["mobileNumber"])
        assertEquals(emptyList<Any>(), asked)
        // Taken off: only where this company has one.
        sink.written.clear()
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(away), mobile = "")))
        assertEquals(emptyList<Any>(), sink.written)
        val kept = AddressReads(documents = mapOf(record to json("""{"mobileNumber":"07700 900123"}""")))
        assertEquals(UserEditSave.Saved(), editor(reads = kept).save(session, UserEdit(loaded(away), mobile = "")))
        assertEquals("DELETE", sink.written.single().second["mobileNumber"])

        // The person themself, in the second company: the rule knows them by their id.
        sink.written.clear()
        assertEquals(UserEditSave.Saved(), editor().save(session.copy(uid = "U1"), UserEdit(loaded(sessionCopy, isSelf = true), mobile = "07700 900123")))
        assertEquals("07700 900123" to "U1", sink.written.single().also { assertEquals(record, it.first) }.second.let { it["mobileNumber"] to it["updatedBy"] })
    }

    /** 1.187.0: the email too. The page asks before it is typed, and the save asks again of what it would write. */
    @Test fun theEmailOfAnotherCompanysPersonIsNotTypedHere() = runTest {
        val rules = CannedEngine(answers)
        assertEquals(Answered("Change this in Sam's own company."), emailRefusal(rules, session, away, "Sam"))
        assertEquals(listOf(JsonPrimitive("email")), asked.last().getValue("changedFields").jsonArray.toList())
        assertEquals("theirs to change here", Answered(null), emailRefusal(rules, session, home, "Sam"))
        assertEquals("no company named", Answered(null), emailRefusal(rules, session, noCompany, "Sam"))
        assertEquals("no answer is not a yes", null, emailRefusal(CannedEngine(answers - "homeCompanyEditRefusal"), session, away, "Sam"))
    }

    private class Rows : LinkedRowReads {
        var row: StoredRowRead = StoredRowRead.Found(JsonObject(emptyMap()))
        override suspend fun emailClaims(organizationId: String, emails: List<String>): LinkedRowClaims = LinkedRowClaims.Read(emptyMap())
        override suspend fun storedRow(organizationId: String, rowId: String): StoredRowRead = row
    }

    /** Their Operatives row gets their name and number, by the rule that is given both companies. Their status here is never in that copy (1.191.0). */
    @Test fun theCopyOnTheirRowNeverSaysTheirStatus() = runTest {
        val given = mutableListOf<JsonObject>()
        val rules = answers + mapOf<String, (JsonArray) -> JsonElement>(
            "linkedRosterRowFor" to { _ -> json("""{"id":"op1","data":{}}""") },
            "linkedRosterRowProfileFields" to { a ->
                given += a[0].jsonObject
                json("""{"set":{"firstName":"Sam"},"remove":[]}""")
            },
        )
        // Off in their own company; on in this one, as the page has it.
        val account = JsonObject(away + mapOf("isActive" to JsonPrimitive(false), "email" to JsonPrimitive("sam@x.test"), "permissions" to json("""{"operativeMode":true}""")))
        val page = loaded(account, linkedRow = LinkedRowInputs(account, listOf(account), listOf(json("""{"id":"op1","email":"sam@x.test"}""")), privatePay = false))
            .copy(person = JsonObject(account + ("isActive" to JsonPrimitive(true))), active = true)
        val engine = CannedEngine(rules)
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        val rows = Rows()
        val editor = UserEditor(engine, writer, Listener(), MutableStateFlow(true), readWaitMillis = 1_000, rowCopier = LinkedRowCopier(engine, writer, rows), reads = AddressReads())

        assertEquals(UserEditSave.Saved(), editor.save(session, UserEdit(page, name = NameEdit("Samira", "Lee"))))
        assertEquals(listOf(JsonPrimitive("org1"), JsonPrimitive("org2"), JsonNull), given.last().let { listOf(it["organizationId"], it["homeOrganizationId"], it["activeHere"]) })
        assertEquals("their account as it is stored, with what was saved", listOf(JsonPrimitive(false), JsonPrimitive("Samira")), given.last().getValue("user").jsonObject.let { listOf(it["isActive"], it["firstName"]) })
        assertEquals("not made private by us", JsonPrimitive(false), given.last()["privatePay"])

        // `lineManagerChangeBlock` and `userActiveWrites` are canned for turning off.
        assertEquals(UserEditSave.Saved(), editor.save(session, UserEdit(page, active = false)))
        assertEquals(JsonNull, given.last()["activeHere"])

        // The copy did not go through: it is made again when asked, and says no status either.
        rows.row = StoredRowRead.Failed("Missing or insufficient permissions.")
        assertTrue(editor.save(session, UserEdit(page, active = false)) is UserEditSave.SavedRowNotUpdated)
        rows.row = StoredRowRead.Found(JsonObject(emptyMap()))
        assertEquals(UserEditSave.Saved(), editor.save(session, UserEdit(page.copy(active = false), retryRow = true, retryActive = true)))
        assertEquals(JsonNull, given.last()["activeHere"])
        assertTrue("their account is never written", sink.written.none { it.first == "users/U1" })
    }

    // MARK: - 1.191.0: their status here goes on this company's own entries for them

    private fun row(id: String, isActive: Boolean, userId: String = "U1") = StoredDocument(id, json("""{"userId":"$userId","isActive":$isActive}"""))
    private fun entries(membership: JsonObject = json("""{"role":"operative","accountActive":true}"""), failing: Set<String> = emptySet(), refused: Set<String> = emptySet()) = AddressReads(
        operatives = listOf(row("op1", true), row("op2", false), row("op3", true, userId = "U2")), managers = listOf(row("mg1", true)),
        documents = mapOf(here to membership), failing = failing, refused = refused,
    )

    /** What went out in the batch after the status itself: each document and its fields without the write stamp. */
    private fun turned() = sink.batches.last().map { op -> op as SinkOp.UpdateDoc; op.path to op.fields - setOf("updatedAt", "updatedBy", "updatedFrom") }

    @Test fun deactivateTurnsOffTheirEntriesAndNotesWhichInOneBatch() = runTest {
        assertEquals(UserEditSave.Saved(), editor(reads = entries()).save(session, UserEdit(loaded(away), active = false)))
        assertEquals("the status here first", here to false, sink.written.first().let { it.first to it.second["accountActive"] })
        assertEquals("then their entries and the note, in one batch", listOf(3), sink.batches.map { it.size })
        assertEquals(
            listOf(
                "organizations/org1/managers/mg1" to mapOf("isActive" to false),
                "organizations/org1/operatives/op1" to mapOf("isActive" to false),
                here to mapOf("entriesTurnedOff" to listOf("managers/mg1", "operatives/op1")),
            ),
            turned(),
        )
        val (entry, note) = sink.batches.last().map { (it as SinkOp.UpdateDoc).fields }.let { it.first() to it.last() }
        assertEquals(listOf("a1", "android", "SERVER_TIME"), listOf(entry["updatedBy"], entry["updatedFrom"], entry["updatedAt"]))
        assertEquals(setOf("entriesTurnedOff", "updatedAt"), note.keys)
    }

    @Test fun reactivateTurnsOnWhatDeactivateTurnedOffAndNothingElse() = runTest {
        val off = AddressReads(
            operatives = listOf(row("op1", false), row("op2", false)), managers = listOf(row("mg1", false)),
            documents = mapOf(here to json("""{"role":"operative","accountActive":false,"entriesTurnedOff":["operatives/op1"]}""")),
        )
        assertEquals(UserEditSave.Saved(), editor(reads = off).save(session, UserEdit(loaded(away).copy(active = false), active = true)))
        assertEquals(listOf("organizations/org1/operatives/op1" to mapOf("isActive" to true), here to mapOf<String, Any?>("entriesTurnedOff" to "DELETE")), turned())
    }

    /** A save that leaves the status alone reads and turns nothing; nor does one of this company's own people, or of an account that names none. */
    @Test fun nobodyElsesEntriesAreTurned() = runTest {
        val named = entries()
        assertEquals(UserEditSave.Saved(), editor(reads = named).save(session, UserEdit(loaded(away), name = NameEdit("Samira", "Lee"))))
        assertEquals("the name looks the lists through; whose entries they are is not asked", listOf("organizations/org1/operatives", "organizations/org1/managers"), named.asked.map { it.first })
        assertFalse(here in named.opened)
        val reads = entries()
        for (person in listOf(home, noCompany)) assertEquals(UserEditSave.Saved(), editor(reads = reads).save(session, UserEdit(loaded(person), active = false)))
        assertEquals(emptyList<Any>(), reads.asked)
        assertTrue(sink.written.none { "/operatives/" in it.first || "/managers/" in it.first })
    }

    /** Whoever may not read their membership writes the entries, with no note. */
    @Test fun aMembershipThatMayNotBeReadHasNoNote() = runTest {
        assertEquals(UserEditSave.Saved(), editor(reads = entries(refused = setOf(here))).save(session, UserEdit(loaded(away), active = false)))
        assertEquals(listOf("organizations/org1/managers/mg1", "organizations/org1/operatives/op1"), turned().map { it.first })
    }

    /** Something could not be read: the status here stands, no entry is touched, the page says so, and Try again finishes it. */
    @Test fun entriesThatCannotBeReadAreFinishedByTryAgain() = runTest {
        for (gone in listOf("operatives", "managers", "userEmails", here)) {
            sink.written.clear()
            val out = editor(reads = entries(failing = setOf(gone))).save(session, UserEdit(loaded(away), active = false))
            assertTrue("$gone: $out", out is UserEditSave.SavedRowNotUpdated)
            assertEquals("$gone: the status alone", listOf(here), sink.written.map { it.first })
        }
        assertEquals("no entry was touched", emptyList<Any>(), sink.batches)
        assertEquals(UserEditSave.Saved(), editor(reads = entries()).save(session, UserEdit(loaded(away).copy(active = false), retryRow = true, retryActive = true)))
        assertEquals("the entries, not the status again", listOf(3), sink.batches.map { it.size })
    }

    /** Somebody of another company is not only an operative here: a save that fails later still says their entries are not updated, so Try again stays. */
    @Test fun aSaveThatFailsLaterKeepsSayingTheirEntriesAreNotUpdated() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("unavailable"))
        suspend fun saved(edit: UserEdit) = editor(reads = entries()).save(session, edit) as UserEditSave.Failed
        val edit = UserEdit(loaded(away).copy(active = false), name = NameEdit("Samira", "Lee"))
        assertTrue(saved(edit.copy(retryRow = true, retryActive = true)).rowNotUpdated)
        assertFalse("nothing was left behind", saved(edit).rowNotUpdated)
    }

    // MARK: - 1.191.0: who made the company is known first

    /** The company's document has not been read by the page: it is read now, and without it nothing of the save goes out. */
    @Test fun nothingChangesWhileNobodyKnowsWhoMadeTheCompany() = runTest {
        val unread = loaded(away).copy(creatorUserId = null, members = null)
        val said = "This company's details could not be read, so nothing was changed. Try again."
        assertEquals(UserEditSave.Failed(said), save(UserEdit(unread, active = false)))
        assertEquals(UserEditSave.Failed(said), save(UserEdit(unread.copy(repairLevel = "operative"))))
        assertEquals(UserEditSave.Failed(said), editor().changeType(session, unread, "manager", emptyMap()))
        val nobodys = loaded(noCompany).copy(creatorUserId = null, members = null)
        assertEquals(UserEditSave.Failed(said), editor().changeType(session, nobodys, "manager", emptyMap()))
        assertEquals(emptyList<Any>(), sink.written)
        // Read now: it goes on.
        val company = JsonObject(mapOf("creatorUserId" to JsonPrimitive("a1"), "members" to members))
        assertEquals(UserEditSave.Saved(), editor(company = company).save(session, UserEdit(unread, active = false)))
        assertEquals(listOf(here), sink.written.map { it.first })
    }

    /** The creator of this company, whose own company is another one, stays on; the mark of their own company says nothing here. */
    @Test fun theSuperAdminHereIsNotTurnedOff() = runTest {
        assertEquals(UserEditSave.Refused("The Super Admin cannot be deactivated."), save(UserEdit(loaded(away).copy(creatorUserId = "U1"), active = false)))
        assertEquals(emptyList<Any>(), sink.written)
        val marked = JsonObject(away + ("isSuperAdmin" to JsonPrimitive(true)))
        assertEquals(UserEditSave.Saved(), save(UserEdit(loaded(marked), active = false)))
        assertEquals(listOf(here), sink.written.map { it.first })
        assertEquals(UserEditSave.RulesUnavailable, save(UserEdit(loaded(away), active = false), answers - "isSuperAdminHere"))
    }

    // MARK: - 1.191.0: an account that names no company

    /** The rule is given a blank company, who made this one and its list; what it writes goes in the one batch with the rest of the save. */
    @Test fun theLevelOfAnAccountThatNamesNoCompanyIsSavedWithTheRest() = runTest {
        val given = mutableListOf<JsonObject>()
        val plan = "accountTypeChangeWrites" to { a: JsonArray ->
            given += a[0].jsonObject
            json("""{"ok":true,"role":"operative","note":null,"writes":[
                {"path":"organizations/org1","kind":"organizationMember","fields":{"members.U1":"operative"}},
                {"path":"$here","kind":"membership","role":"operative","permissions":{"operativeMode":true}}]}""")
        }
        val edit = UserEdit(loaded(noCompany, repairLevel = "operative"), toggles = mapOf("materials" to true))
        assertEquals(UserEditSave.Saved(), save(edit, answers + plan))
        assertEquals("one batch", listOf(listOf("users/U1", "organizations/org1", here)), sink.batches.map { ops -> ops.map { it.path } })
        val asked = given.single()
        assertTrue("never the open company in its place: ${asked["person"]}", asked.getValue("person").jsonObject.text("organizationId").isNullOrBlank())
        assertEquals(listOf(JsonPrimitive("a1"), members), listOf(asked["creatorUserId"], asked["members"]))
        // Refused: neither the level nor the toggle is stored.
        sink.batches.clear()
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        val out = save(edit, answers + plan)
        assertTrue("$out", out is UserEditSave.Failed && !out.partly)
        assertEquals(1, sink.batches.size)
    }

    /**
     * 1.197.0 (P950): every account once, and `accountNamesNoCompany` on the row of a second one only when it was read and names
     * none: the page's row says it for those on the roster, the account itself for the others on the same email.
     */
    @Test fun theRuleIsToldOfASecondAccountThatNamesNoCompany() = runTest {
        val given = mutableListOf<JsonObject>()
        val plan = "accountTypeChangeWrites" to { a: JsonArray ->
            given += a[0].jsonObject
            json("""{"ok":true,"role":"manager","note":null,"writes":[{"path":"organizations/org1","kind":"organizationMember","fields":{"members.U1":"manager"}}]}""")
        }
        val marked = json("""{"id":"U2","email":"sam@x.test","accountNamesNoCompany":true}""")
        val notKnown = json("""{"id":"U3","email":"sam@x.test"}""")
        val sam = JsonObject(home + mapOf("email" to JsonPrimitive("sam@x.test"), "sameEmailUserIds" to JsonArray(listOf("U2", "U3", "U4", "U5", "U6", "U7").map(::JsonPrimitive))))
        fun read(id: String, company: String?) = PlannedRows(
            listOf(StoredDocument(id, JsonObject(json("""{"email":"sam@x.test"}""") + listOfNotNull(company?.let { "organizationId" to JsonPrimitive(it) })))), fromCache = false, failedSources = 0,
        )
        val refused = read("U6", null).copy(fromCache = true, failedSources = 1, refused = true)
        val accounts = mapOf("U4" to read("U4", null), "U5" to read("U5", "org1"), "U6" to refused, "U7" to PlannedRows(emptyList(), fromCache = false, failedSources = 0))
        val page = loaded(sam).copy(storedRoster = listOf(sam, marked, notKnown))
        val rules = answers + plan + ("isSuperAdminAccount" to { _: JsonArray -> JsonPrimitive(false) })
        assertEquals(UserEditSave.Saved(), editor(rules, accounts = accounts).changeType(session, page, "manager", emptyMap()))
        val roster = given.single().getValue("roster").jsonArray.map { it.jsonObject }
        assertEquals("each once; one refused or gone is not guessed at", listOf("U1", "U2", "U3", "U4", "U5"), roster.map { it.text("id") })
        assertEquals(mapOf<String?, JsonElement?>("U2" to JsonPrimitive(true), "U4" to JsonPrimitive(true)), roster.filter { "accountNamesNoCompany" in it }.associate { it.text("id") to it["accountNamesNoCompany"] })
        assertEquals(listOf("org1", null, null, null, "org1"), roster.map { it.text("organizationId") })
        // Without an answer nothing is changed.
        sink.written.clear()
        assertEquals(UserEditSave.RulesUnavailable, editor(rules - "documentOrganizationId", accounts = accounts).changeType(session, page, "manager", emptyMap()))
        assertEquals(emptyList<Any>(), sink.written)
    }

    /** Whatever is saved of them here, the status on the account of another company's person is not sent (1.191.0, point 4). */
    @Test fun noSaveSendsTheStatusOfAnotherCompanysAccount() = runTest {
        for (active in listOf(null, false)) for (level in listOf(null, "operative")) {
            save(UserEdit(loaded(away, repairLevel = level), name = NameEdit("Samira", "Lee"), lineManagers = LineManagerPick(listOf("m2"), none = false), active = active))
        }
        assertTrue(sink.written.isNotEmpty())
        assertEquals(emptyList<Any>(), sink.written.filter { "isActive" in it.second })
    }

    // MARK: - The order in the person's own company

    @Test fun aHalfSavedUserTypeIsFinishedFirstThenTheProfile() = runTest {
        val edit = UserEdit(loaded(home, repairLevel = "operative"), toggles = mapOf("materials" to true))
        assertEquals(UserEditSave.Saved(), save(edit))
        val (type, profile) = sink.written.also { assertEquals(2, it.size) }
        assertEquals("users/U1", type.first)
        assertEquals("operative", type.second["role"])
        assertTrue("the toggle is not in the first", "materials" !in type.second)
        assertEquals("users/U1", profile.first)
        assertEquals(true, profile.second["materials"])
        assertTrue("role" !in profile.second)
    }

    @Test fun aUserTypeThatIsRefusedSendsNoProfile() = runTest {
        val edit = UserEdit(loaded(home, repairLevel = "operative"), toggles = mapOf("materials" to true))
        // Refused by the rulebook: nothing is sent at all.
        val no = "accountTypeChangeWrites" to { _: JsonArray -> json("""{"ok":false,"reason":"super_admin","message":"NOT THEM"}""") }
        assertEquals(UserEditSave.Refused("NOT THEM"), save(edit, answers + no))
        assertEquals(emptyList<Any>(), sink.written)
        // Refused by the server: the type batch was sent, the profile never is.
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        val out = save(edit)
        assertTrue("$out", out is UserEditSave.Failed && !out.partly)
        assertEquals("operative", sink.written.single().second["role"])
    }

    /**
     * 1.196.0, as web `EditUserProfile`: a ghost with stray manager or admin flags can be saved. Their user type is never put
     * right on the way: `accountTypeChangeWrites` refuses a ghost, and the whole save would go with it.
     */
    @Test fun aGhostWithStrayFlagsCanBeSaved() = runTest {
        val noGhost = answers + mapOf(
            "accountTypeChangeWrites" to { _: JsonArray -> json("""{"ok":false,"reason":"invalid","message":"NO APP LOGIN"}""") },
            "rosterPeople" to { a: JsonArray -> JsonObject(mapOf("people" to a[0], "aliasToCanonicalId" to JsonObject(emptyMap()))) },
            "accountTypeSyncState" to { _: JsonArray -> json("""{"inSync":false,"level":"manager","membersRole":"operative","repair":"manager"}""") },
            "ACCOUNT_TYPE_OUT_OF_SYNC_MESSAGE" to { _: JsonArray -> JsonPrimitive("OUT OF SYNC") },
        )
        val list = AccountTypeSyncInput.Members(mapOf("a1" to "admin", "U1" to "operative"))
        suspend fun repair(person: JsonObject) = typeRepair(CannedEngine(noGhost), person, "U1", listOf(person), "org1", list)
        for (flag in listOf("manager", "adminAccess")) {
            val ghost = JsonObject(home + mapOf("ghost" to JsonPrimitive(true), flag to JsonPrimitive(true)))
            assertEquals(flag, TypeRepair(null, null), repair(ghost))
            val page = loaded(ghost, repairLevel = repair(ghost)!!.level).copy(ghost = true)
            assertEquals(flag, UserEditSave.Saved(), save(UserEdit(page, trade = TradePick("Other", "Estimator")), noGhost))
        }
        assertEquals("anybody else's is still finished on Save", TypeRepair("OUT OF SYNC", "manager"), repair(home))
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
        // Of somebody of another company nothing of this is on the account (1.195.0): asked instead is where it goes.
        for ((person, needed) in listOf(home to listOf("homeCompanyEditRefusal", "detailsKeptHere"), away to listOf("detailsKeptHere", "orgMembershipWriteFields"))) {
            val edit = UserEdit(loaded(person, repairLevel = "operative"), toggles = mapOf("materials" to true), active = false)
            for (missing in needed) assertEquals(missing, UserEditSave.RulesUnavailable, save(edit, answers - missing))
        }
        for (missing in listOf("detailsKeptHere", "memberDetailsPath", "organizationDetailsPerson", "memberDetailsWrites")) {
            assertEquals(missing, UserEditSave.RulesUnavailable, save(UserEdit(loaded(away), trade = TradePick("Other", "Estimator")), answers - missing))
        }
        assertEquals(emptyList<Any>(), sink.written)
    }
}
