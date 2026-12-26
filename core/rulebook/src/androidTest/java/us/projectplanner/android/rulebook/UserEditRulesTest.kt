package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Edit user, Change user type and the line managers picker wrappers (UserEditRules.kt, parity A56, A60) against the
 * real packed rulebook 1.124.0. Expected values are node's answers for the same inputs.
 */
@RunWith(AndroidJUnit4::class)
class UserEditRulesTest {
    private val engine get() = TestEngine.engine

    private val stored = objsOf(
        """[{"id":"a1","email":"a@x.test","firstName":"Ada","surname":"Admin","organizationId":"org1","role":"admin","permissions":{"adminAccess":true,"manager":true}},
           {"id":"m1","email":"m1@x.test","firstName":"Mia","surname":"Manager","organizationId":"org1","role":"manager","permissions":{"manager":true},"hasNoLineManager":true},
           {"id":"o1","email":"o1@x.test","firstName":"Olly","surname":"Operative","organizationId":"org1","role":"operative","permissions":{"operativeMode":true,"materials":true},"assignedManagerUserIds":["m1"],"isActive":true}]""",
    )
    private val admin get() = stored[0]
    private val manager get() = stored[1]
    private val operative get() = stored[2]

    private suspend fun parsed(doc: JsonObject): JsonObject =
        answered(engine.parseUserDocument((doc["id"] as JsonPrimitive).content, doc, null, "Europe/London"))

    @Test fun anOperativesRowsAreMaterialsAndSiteAudit() = runTest {
        val rows = answered(engine.permissionToggleRows("operative", operative, "edit"))
        assertEquals(listOf("materials", "siteAudit"), rows.filter { it.visible && it.editable }.map { it.field })
        assertTrue(rows.first { it.field == "materials" }.value)
        val map = answered(engine.permissionsWriteMap(JsonObject(operative + ("siteAudit" to JsonPrimitive(true))), "operative"))
        assertEquals(JsonPrimitive(true), map["operativeMode"])
        assertEquals(JsonPrimitive(false), map["adminAccess"])
    }

    @Test fun theLineManagerPickerIsTheRulebooks() = runTest {
        val roster = stored.map { parsed(it) }
        val person = parsed(operative)
        assertEquals(listOf("a1", "m1"), answered(engine.lineManagerCandidates(person, roster)).map { it.id })
        assertEquals(listOf("m1"), engine.lineManagerSelectedIds(person, roster))
        val options = answered(engine.lineManagerOptions(person))
        assertTrue(options.required)
        assertFalse(options.allowsNoLineManager)
        assertEquals("No line manager", options.noLineManagerLabel)
        assertEquals(false, engine.canChangeLineManager(manager, operative, isCreate = false))
        assertEquals(true, engine.canChangeLineManager(admin, operative, isCreate = false))
    }

    @Test fun whereALineManagerIsWritten() = runTest {
        assertEquals(Answered("users"), engine.orgLineManagerEditTarget("org1", JsonPrimitive("org1")))
        assertEquals(Answered("record"), engine.orgLineManagerEditTarget("org1", JsonPrimitive("org2")))
        assertEquals(Answered<String>(null), engine.orgLineManagerEditTarget("org1", null))
        assertEquals("organizations/org1/memberLineManagers/o1", engine.memberLineManagerPath("org1", "o1"))
        val fields = answered(engine.memberLineManagerWriteFields(listOf("m2"), hasNoLineManager = false, writerUserId = "a1"))
        assertEquals(JsonPrimitive("m2"), fields["assignedManagerUserId"])
        assertEquals(JsonPrimitive("android"), fields["updatedFrom"])
    }

    private fun contract(function: String): List<JsonObject> =
        TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == function }.also { assertTrue(function, it.isNotEmpty()) }

    /** `ownCompanyIsAnother` (1.179.0, P796): every sample of the contract. */
    @Test fun whetherTheirOwnCompanyIsAnotherIsTheContracts() = runTest {
        for (sample in contract("ownCompanyIsAnother")) {
            val input = sample.getValue("input").jsonObject
            val answer = engine.ownCompanyIsAnother(input.getValue("organizationId").jsonPrimitive.content, input["homeOrganizationId"])
            assertEquals(sample.getValue("name").jsonPrimitive.content, sample.getValue("expected").jsonPrimitive.boolean, answer)
        }
    }

    /** The words the page has when it holds a change back itself (1.194.0): the same as the rulebook's own refusal. */
    @Test fun whyNothingWasChangedIsTheRulebooksWords() = runTest {
        assertEquals("The Super Admin cannot be deactivated.", engine.textConstant("SUPER_ADMIN_NOT_DEACTIVATED_MESSAGE"))
        assertEquals("This company's details could not be read, so nothing was changed. Try again.", engine.textConstant("COMPANY_DETAILS_UNREAD_MESSAGE"))
    }

    /** Every `homeCompanyEditRefusal` sample of the contract (1.174.0, 1.179.0, 1.187.0's email, RULEBOOK §11), through Android's wrapper. */
    @Test fun aSettingOfThePersonsOwnCompanyIsRefusedElsewhere() = runTest {
        val samples = contract("homeCompanyEditRefusal")
        assertTrue("the email's", samples.count { sample -> sample.getValue("input").jsonObject.getValue("changedFields").jsonArray.any { it.jsonPrimitive.content == "email" } } >= 3)
        for (sample in samples) {
            val input = sample.getValue("input").jsonObject
            val answer = engine.homeCompanyEditRefusal(
                input.getValue("organizationId").jsonPrimitive.content,
                input["homeOrganizationId"],
                input.getValue("changedFields").jsonArray.map { it.jsonPrimitive.content },
                input["firstName"]?.jsonPrimitive?.contentOrNull,
                privatePay = input["privatePay"]?.jsonPrimitive?.booleanOrNull,
                isSelf = input["isSelf"]?.jsonPrimitive?.booleanOrNull == true,
            )
            assertEquals(sample.getValue("name").jsonPrimitive.content, Answered(sample.getValue("expected").jsonPrimitive.contentOrNull), answer)
        }
    }

    @Test fun deactivatingALineManagerIsBlockedNamingTheirReports() = runTest {
        val block = answered(engine.lineManagerChangeBlock(manager, stored, personAccessChange("deactivate")))
        assertTrue(block.blocked)
        assertEquals(listOf("Olly Operative"), block.reports)
        assertFalse(answered(engine.lineManagerChangeBlock(operative, stored, personAccessChange("deactivate"))).blocked)
        assertEquals(true, engine.changeRemovesJobManager(manager, personAccessChange("deactivate")))
        assertEquals(false, engine.changeRemovesJobManager(operative, personAccessChange("level", "manager")))
    }

    /** Known issue #150 (4): the admins' notice when a person comes off their jobs. */
    @Test fun aManagerOffTheirJobsHasTheRulebooksNotice() = runTest {
        assertEquals("job_manager_removed", engine.jobManagerRemovedNoticeType())
        val two = answered(engine.jobManagerRemovedNoticeText("Mia Manager", 2))
        assertEquals("Manager removed from jobs", two.title)
        assertEquals("Mia Manager is no longer a manager and was removed from 2 jobs. Those jobs may have no manager now.", two.message)
        assertTrue(answered(engine.jobManagerRemovedNoticeText("", 1)).message.startsWith("A manager is no longer a manager and was removed from 1 job."))
    }

    @Test fun activeAndTypeChangesAreTheBuildersWrites() = runTest {
        val roster = stored.map { JsonObject(it.filterKeys { k -> k in setOf("id", "email", "organizationId") }) }
        val active = answered(engine.userActiveWrites("org1", roster[2], false, roster))
        assertEquals(listOf("users/o1", "users/o1/orgMemberships/org1"), active.map { it.path })
        assertEquals(listOf("userProfile", "membership"), active.map { it.kind })
        val plan = engine.accountTypeChangeWrites(operative, "manager", "org1", roster, objOf("""{"operatives":true}"""), objOf("""{"a1":"admin","m1":"manager","o1":"operative"}"""), "a1")
        plan as AccountTypeChange.Plan
        assertEquals("manager", plan.role)
        assertEquals(listOf("userProfile", "organizationMember", "membership"), plan.writes.map { it.kind })
        val refused = engine.accountTypeChangeWrites(operative, "boss", "org1", emptyList(), null, null, "a1")
        assertEquals(AccountTypeChange.Refused("invalid", "Choose a user type."), refused)
    }

    private fun samples(function: String): List<JsonObject> = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == function }
    private fun JsonObject.textOrNull(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

    /** 1.191.0: the level of somebody of another company, of the company's creator, and of an account that names no company. */
    @Test fun aLevelInACompanyThatIsNotTheirOwnIsTheContracts() = runTest {
        val all = samples("accountTypeChangeWrites").filter { it.textOrNull("name")!!.startsWith("1.191.0") }
        assertTrue(all.size >= 5)
        for (one in all) {
            val input = one.getValue("input").jsonObject
            val want = one.getValue("expected").jsonObject
            val answer = engine.accountTypeChangeWrites(
                input.getValue("person").jsonObject, input.textOrNull("kind")!!, input.textOrNull("organizationId")!!, emptyList(), null, input["members"] as? JsonObject, input.textOrNull("creatorUserId"),
            )
            val name = one.textOrNull("name")
            if (!want.getValue("ok").jsonPrimitive.boolean) assertEquals(name, AccountTypeChange.Refused(want.textOrNull("reason")!!, want.textOrNull("message")!!), answer)
            else assertEquals(
                name, want.getValue("writes").jsonArray.map { it.jsonObject }.map { it.textOrNull("path") to (it["fields"] ?: JsonObject(emptyMap())) },
                (answer as AccountTypeChange.Plan).writes.map { it.path to it.fields },
            )
        }
    }

    /** 1.191.0: the account of somebody of another company is not written when Super Admin is passed on. */
    @Test fun theTransferLeavesAnotherCompanysAccountAlone() = runTest {
        val one = samples("superAdminTransferWrites").first { "own company is another one" in it.textOrNull("name")!! }
        val input = one.getValue("input").jsonObject
        val here = input.textOrNull("organizationId")!!
        // The outgoing one's row as the app has it: it names the open company, their own beside it.
        val roster = input.getValue("roster").jsonArray.map { it.jsonObject }.map { JsonObject(it + mapOf("homeOrganizationId" to it.getValue("organizationId"), "organizationId" to JsonPrimitive(here))) }
        val writes = answered(engine.superAdminTransferWrites(here, input.textOrNull("fromUserId")!!, input.textOrNull("toUserId")!!, input.textOrNull("previousCreatorUserId"), roster)).value!!
        assertEquals(one.getValue("expected").jsonArray.map { it.jsonObject }.map { it.textOrNull("path") to it["fields"] }, writes.map { it.path to it.fields })
    }

    /** The 1.197.0 samples of [function], the last ones it has: each is one input object. */
    private fun namingNoCompany(function: String): List<JsonObject> = samples(function).filter { it.textOrNull("name")!!.startsWith("1.197.0") }

    /** 1.197.0 (P950): never to an account that names no company, and of the others that name none only the one who passes it on is written. */
    @Test fun theTransferLeavesAnAccountThatNamesNoCompanyAlone() = runTest {
        val all = namingNoCompany("superAdminTransferWrites")
        assertEquals(4, all.size)
        for (one in all) {
            val input = one.getValue("args").jsonArray[0].jsonObject
            val writes = answered(engine.superAdminTransferWrites(
                input.textOrNull("organizationId")!!, input.textOrNull("fromUserId")!!, input.textOrNull("toUserId")!!, input.textOrNull("previousCreatorUserId"),
                input.getValue("roster").jsonArray.map { it.jsonObject },
            )).value
            assertEquals(one.textOrNull("name"), (one["expected"] as? JsonArray)?.map { it.jsonObject }?.map { it.textOrNull("path") to it["fields"] }, writes?.map { it.path to it.fields })
        }
        assertEquals("one of them is refused", 1, all.count { it["expected"] !is JsonArray })
    }

    /** 1.197.0 (P950): of a second account that names no company only its entry on this company's list follows the level. */
    @Test fun theLevelOfASecondAccountThatNamesNoCompanyIsOnTheListAlone() = runTest {
        val all = namingNoCompany("accountTypeChangeWrites")
        assertEquals(listOf("admin", "operative"), all.map { it.getValue("args").jsonArray[0].jsonObject.textOrNull("kind") })
        for (one in all) {
            val input = one.getValue("args").jsonArray[0].jsonObject
            val answer = engine.accountTypeChangeWrites(
                input.getValue("person").jsonObject, input.textOrNull("kind")!!, input.textOrNull("organizationId")!!, input.getValue("roster").jsonArray.map { it.jsonObject },
                input["permissions"] as? JsonObject, input["members"] as? JsonObject, input.textOrNull("creatorUserId"),
            ) as AccountTypeChange.Plan
            assertEquals(
                one.textOrNull("name"),
                one.getValue("expected").jsonObject.getValue("writes").jsonArray.map { it.jsonObject }.map { it.textOrNull("path") to (it["fields"] ?: JsonObject(emptyMap())) },
                answer.writes.map { it.path to it.fields },
            )
            assertFalse("users/ann-2" in answer.writes.map { it.path })
            assertTrue("members.ann-2" in answer.writes.single { it.path == "organizations/ORG" }.fields)
        }
    }

    /** iOS `UserStore.transferSuperAdmin`: the organisation, the new Super Admin and the outgoing one, for one batch. */
    @Test fun theTransferIsOneBatch() = runTest {
        val founder = JsonObject(admin + ("isSuperAdmin" to JsonPrimitive(true)))
        val next = objOf("""{"id":"b1","email":"b@x.test","firstName":"Bea","surname":"Boss","organizationId":"org1","role":"admin","isActive":true,"permissions":{"adminAccess":true}}""")
        val writes = answered(engine.superAdminTransferWrites("org1", "a1", "b1", "a1", listOf(founder, next, manager, operative))).value!!
        assertEquals(
            listOf(
                "organization organizations/org1", "userProfile users/b1", "membership users/b1/orgMemberships/org1",
                "userProfile users/a1", "membership users/a1/orgMemberships/org1",
            ),
            writes.map { "${it.kind} ${it.path}" },
        )
        assertEquals(objOf("""{"creatorUserId":"b1","members.b1":"admin"}"""), writes[0].fields)
        assertEquals(JsonPrimitive(true), writes[1].fields["isSuperAdmin"])
        assertEquals(JsonPrimitive(true), writes[1].fields["permissions.timesheetSelfSign"])
        assertEquals(JsonPrimitive(false), writes[3].fields["isSuperAdmin"])
        assertEquals("they stay an administrator", JsonPrimitive(true), writes[3].fields["adminAccess"])
        // Ada has no line manager, so she keeps approving her own leave and timesheets.
        assertEquals(JsonPrimitive(true), writes[4].fields["permissions.annualLeaveSelfBook"])
        // To themself, or to nobody: refused.
        val refused = Answered<List<PathWrite>>(null)
        assertEquals(refused, engine.superAdminTransferWrites("org1", "a1", "a1", "a1", listOf(founder)))
        assertEquals(refused, engine.superAdminTransferWrites("org1", "a1", "", null, listOf(founder)))
        // 1.196.0: never to a ghost, as their stored row says they are one.
        assertEquals(refused, engine.superAdminTransferWrites("org1", "a1", "b1", "a1", listOf(founder, JsonObject(next + ("ghost" to JsonPrimitive(true))))))
    }

    /** 1.196.0: who can be made an administrator and the Super Admin in one step, as web's samples have it and as the reader gives them. */
    @Test fun whoCanBeMadeAnAdministratorAndTheSuperAdmin() = runTest {
        for (function in listOf("superAdminPromotable", "superAdminSuccessors")) for (sample in contract(function)) {
            val args = sample.getValue("args").jsonArray
            val (people, me) = args[0].jsonArray.map { it.jsonObject } to args[1].jsonPrimitive.content
            val org = args.getOrNull(2)?.let { it as? JsonObject }?.text("organizationId") ?: continue
            val given = if (function == "superAdminPromotable") engine.superAdminPromotable(people, me, org) else engine.superAdminSuccessors(people, me, org)
            assertEquals("$function ${sample["name"]}", sample["expected"], JsonArray(answered(given)))
        }
        suspend fun person(id: String, more: String) =
            parsed(objOf("""{"id":"$id","email":"$id@x.test","firstName":"$id","organizationId":"org1","isActive":true,"passwordSet":true,$more}"""))
        val boss = person("boss", """"role":"admin","permissions":{"adminAccess":true}""")
        val roster = listOf(
            parsed(admin), boss, person("mel", """"role":"operative""""), person("gus", """"role":"operative","ghost":true"""),
            person("gabe", """"role":"admin","ghost":true,"permissions":{"adminAccess":true}"""),
        )
        assertEquals(listOf("boss"), answered(engine.superAdminSuccessors(roster, "a1", "org1")).map { it.text("id") })
        val members = answered(engine.superAdminPromotable(roster, "a1", "org1"))
        assertEquals(listOf("mel"), members.map { it.text("id") })
        val first = contract("superAdminChangeQuestion").single { "args" in it }
        val asked = answered(engine.superAdminChangeQuestions(listOf(first.getValue("args").jsonArray[0].jsonObject), makeAdmin = true)).single()
        assertEquals(first.getValue("expected").jsonObject.text("message"), asked.message)
        assertTrue(answered(engine.superAdminChangeQuestions(members)).single().message != answered(engine.superAdminChangeQuestions(members, makeAdmin = true)).single().message)
    }

    @Test fun superAdminAllowanceAndNames() = runTest {
        assertEquals(true, engine.isSuperAdminAccount(objOf("""{"isSuperAdmin":true}""")))
        assertEquals(true, engine.hasAnnualLeaveAllowance(null))
        assertEquals(false, engine.hasAnnualLeaveAllowance(false))
        assertEquals(JsonPrimitive("Annual leave allowance"), answered(engine.annualLeaveAllowanceCopy())["toggleTitle"])
        assertEquals(false, engine.canWriteMemberName("m1", "o1", writerIsAdmin = false, writerManagesOperative = false))
    }

    /** Only the Super Admin, on their own page; the company's creator is one with nothing stored. */
    @Test fun changeSuperAdminIsOfferedToTheSuperAdminAlone() = runTest {
        val flagged = JsonObject(admin + ("isSuperAdmin" to JsonPrimitive(true)))
        assertEquals(true, engine.canChangeSuperAdmin(flagged, flagged, null, "org1"))
        assertEquals(true, engine.canChangeSuperAdmin(admin, admin, "a1", "org1"))
        assertEquals(false, engine.canChangeSuperAdmin(admin, admin, "b1", "org1"))
        assertEquals(false, engine.canChangeSuperAdmin(flagged, manager, "a1", "org1"))
        // 1.191.0: the mark is their own company's; in another one only who made it.
        assertEquals(false, engine.canChangeSuperAdmin(flagged, flagged, "b1", "org2"))
        assertEquals(true, engine.canChangeSuperAdmin(admin, admin, "a1", "org2"))
    }

    /** By name since 1.188.0 (point 129): another administrator who has signed up and is active. */
    @Test fun whoMayTakeOverIsTheRulebooks() = runTest {
        suspend fun person(id: String, more: String) =
            parsed(objOf("""{"id":"$id","email":"$id@x.test","firstName":"$id","surname":"X","organizationId":"org1","role":"admin","permissions":{"adminAccess":true},$more}"""))
        val roster = listOf(
            parsed(admin), parsed(manager), parsed(operative), person("z1", """"isActive":true,"passwordSet":true"""), person("b1", """"isActive":true,"passwordSet":true"""),
            person("c1", """"isActive":false,"passwordSet":true"""), person("d1", """"isActive":true,"passwordSet":false"""),
        )
        assertEquals(listOf("b1", "z1"), answered(engine.superAdminSuccessors(roster, "a1", "org1")).map { it.text("id") })
        assertEquals(emptyList<JsonObject>(), engine.superAdminSuccessors(listOf(parsed(admin)), "a1", "org1"))
        // 1.179.0 (P796): an administrator here whose account is another company's, as the reader gives them.
        val visitor = JsonObject(person("v1", """"isActive":true,"passwordSet":true""") + ("organizationId" to JsonPrimitive("org2")))
        assertEquals(listOf("b1", "z1"), answered(engine.superAdminSuccessors(roster + visitor, "a1", "org1")).map { it.text("id") })
        val sample = contract("superAdminSuccessors").single { it.text("name") == "1.179.0: nobody whose own company is another one" }
        val (people, me, options) = sample.getValue("args").jsonArray
        val left = answered(engine.superAdminSuccessors(people.jsonArray.map { it.jsonObject }, me.jsonPrimitive.content, options.jsonObject.text("organizationId")!!))
        assertEquals(sample["expected"], JsonArray(left))
        assertEquals("You need another administrator first.", engine.superAdminSuccessorEmptyMessage())
    }

    /** 1.188.0, point 129: by name, somebody without one by email; 130: what is asked before it passes to them. */
    @Test fun whoMayTakeOverIsByNameAndEachIsAskedAbout() = runTest {
        val samples = contract("superAdminSuccessors").filter { "by email" in it.text("name")!! }
        assertEquals(2, samples.size)
        for (sample in samples) {
            val args = sample.getValue("args").jsonArray
            val given = answered(engine.superAdminSuccessors(args[0].jsonArray.map { it.jsonObject }, args[1].jsonPrimitive.content, args.getOrNull(2)?.jsonObject?.text("organizationId") ?: ""))
            assertEquals("${sample["name"]}", sample["expected"], JsonArray(given))
        }
        // As the page asks: the rows its reader gives keep their names.
        suspend fun person(id: String, first: String) =
            parsed(objOf("""{"id":"$id","email":"$id@x.test","firstName":"$first","organizationId":"org1","role":"admin","permissions":{"adminAccess":true},"isActive":true,"passwordSet":true}"""))
        val next = answered(engine.superAdminSuccessors(listOf(parsed(admin), person("b1", "Zoe"), person("z1", "Bea")), "a1", "org1"))
        assertEquals(listOf("z1", "b1"), next.map { it.text("id") })

        val questions = contract("superAdminChangeQuestion")
        assertEquals(3, questions.size)
        // The third is of somebody made an administrator by the same press: whoCanBeMadeAnAdministratorAndTheSuperAdmin.
        for (sample in questions.filter { "args" !in it }) {
            val expected = sample.getValue("expected").jsonObject
            val question = answered(engine.superAdminChangeQuestions(listOf(sample.getValue("input").jsonObject))).single()
            assertEquals("${sample["name"]}", listOf("title", "message", "cancel", "confirm").map { expected.text(it) }, listOf(question.title, question.message, question.cancel, question.confirm))
        }
        val asked = answered(engine.superAdminChangeQuestions(next)).map { it.message.substringBefore(" will become") }
        assertEquals(listOf("Bea", "Zoe"), asked)
        assertEquals(emptyList<SuperAdminQuestion>(), engine.superAdminChangeQuestions(emptyList()))
    }
}
