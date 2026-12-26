package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Edit user's access and the Add user form's wrappers (PeopleFormRules.kt; rulebook 1.128.0, web P226, P227, P229–P231)
 * against the real packed rulebook. Expected values are node's answers for the same inputs.
 */
@RunWith(AndroidJUnit4::class)
class PeopleFormRulesTest {
    private val engine get() = TestEngine.engine

    private val admin = objOf("""{"id":"a1","email":"a@x.test","role":"admin","permissions":{"adminAccess":true},"adminAccess":true,"organizationId":"o1"}""")
    private val creator = objOf("""{"id":"c1","email":"c@x.test","role":"manager","permissions":{"manager":true},"manager":true,"organizationId":"o1"}""")
    private val operativesManager = objOf("""{"id":"m1","email":"m@x.test","role":"manager","permissions":{"manager":true,"operatives":true},"manager":true,"operatives":true,"organizationId":"o1"}""")
    private val manager = objOf("""{"id":"m2","email":"m2@x.test","role":"manager","permissions":{"manager":true},"manager":true,"organizationId":"o1"}""")
    private val operative = objOf("""{"id":"o9","email":"o@x.test","role":"operative","permissions":{"operativeMode":true},"operativeMode":true,"organizationId":"o1","assignedManagerUserIds":["m1"]}""")
    private val ghost = objOf("""{"id":"g1","email":"","role":"operative","permissions":{"operativeMode":true},"operativeMode":true,"organizationId":"o1","ghost":true}""")

    @Test fun anAdminEditsAManagerAndEverySectionShows() = runTest {
        val access = answered(engine.editUserAccess(admin, manager, "c1", "o1"))
        assertTrue(access.canEdit)
        assertEquals(EditUserSections(true, true, true, true, true, true, true, trade = true), access.sections)
    }

    @Test fun theCreatorCountsAsTheSuperAdminWithoutTheFlag() = runTest {
        val byAdmin = answered(engine.editUserAccess(admin, creator, "c1", "o1"))
        assertFalse(byAdmin.canEdit)
        assertEquals(EditUserSections.NONE, byAdmin.sections)
        val self = answered(engine.editUserAccess(creator, creator, "c1", "o1"))
        assertTrue(self.canEdit)
        assertFalse("never their own line manager", self.sections.lineManagers)
        assertFalse(self.sections.permissions)
        assertFalse(self.sections.changeUserType)
        assertFalse("never deactivates themself", self.sections.activeAction)
    }

    @Test fun anOperativesManagerEditsOperativesOnly() = runTest {
        val onOperative = answered(engine.editUserAccess(operativesManager, operative, "c1", "o1"))
        assertTrue(onOperative.canEdit)
        assertEquals(EditUserSections(false, true, false, true, false, true, false, trade = true), onOperative.sections)
        assertFalse(answered(engine.editUserAccess(operativesManager, manager, "c1", "o1")).canEdit)
    }

    /** RULEBOOK 1.33.0 §11: the line manager of an operative they invited is theirs to change until that person joins. */
    @Test fun anOperativesManagerChangesTheLineManagerOfTheirOwnOpenInvitation() = runTest {
        suspend fun sections(viewer: JsonObject, target: JsonObject, invitation: SentInvitation?) =
            answered(engine.editUserAccess(viewer, target, "c1", "o1", invitation)).sections
        val own = SentInvitation(accepted = false, invitedBy = "M1")
        assertEquals("the ids compare without case", EditUserSections(true, true, false, true, false, true, false, trade = true), sections(operativesManager, operative, own))
        assertFalse("they have joined", sections(operativesManager, operative, own.copy(accepted = true)).lineManagers)
        assertFalse("somebody else's invitation", sections(operativesManager, operative, own.copy(invitedBy = "a1")).lineManagers)
        assertFalse("no invitation", sections(operativesManager, operative, null).lineManagers)
        assertEquals("a manager without Operatives", EditUserSections.NONE, sections(manager, operative, own.copy(invitedBy = "m2")))
        assertEquals("not an operative", EditUserSections.NONE, sections(operativesManager, manager, own))
    }

    @Test fun anOperativeEditsNobodyAndAGhostHasNoChangeUserType() = runTest {
        assertFalse(answered(engine.editUserAccess(operative, manager, "c1", "o1")).canEdit)
        val onGhost = answered(engine.editUserAccess(admin, ghost, null, "o1"))
        assertTrue(onGhost.canEdit)
        assertFalse(onGhost.sections.changeUserType)
        assertFalse(onGhost.sections.sensitive)
        assertFalse(onGhost.sections.permissions)
    }

    /** The many-at-once wrapper gives each person the answer [editUserAccess] gives alone, in order. */
    @Test fun manyPeopleAtOnceAreAnsweredAsEachAlone() = runTest {
        val targets = listOf(admin, creator, operativesManager, manager, operative, ghost)
        for (viewer in listOf(admin, creator, operativesManager, operative)) {
            val each = targets.map { answered(engine.editUserAccess(viewer, it, "c1", "o1")).canEdit }
            assertEquals(each, engine.mayEditUsers(viewer, targets, "c1", "o1"))
        }
        assertEquals("an admin, on the creator and on an operative", listOf(false, true), engine.mayEditUsers(admin, listOf(creator, operative), "c1", "o1"))
        assertEquals(emptyList<Boolean>(), engine.mayEditUsers(admin, emptyList(), "c1", "o1"))
    }

    private fun ruleCalls(function: String): List<JsonObject> =
        TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == function }

    private fun JsonObject.textOrNull(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    /**
     * Every contract case of `editUserAccess`, its whole answer through the wrapper: `sections.trade` (1.146.0, P303), and with
     * `organizationId` no VAT and UTR of somebody whose own company is another one (`sections.sensitive`, 1.187.0).
     */
    @Test fun whoMayEditWhomAndEverySectionIsTheContracts() = runTest {
        val cases = ruleCalls("editUserAccess")
        assertTrue("with a company open", cases.count { it.getValue("args").jsonArray[2].jsonObject.textOrNull("organizationId") != null } >= 3)
        var checked = 0
        for (case in cases) {
            val args = case.getValue("args").jsonArray
            // 1.147.0's "no viewer" case is for the Super Admin card (P282, not built here); Android always has a viewer.
            if (args[0] is JsonNull) continue
            val (viewer, target, options) = args.map { it.jsonObject }
            checked++
            val access = answered(engine.editUserAccess(viewer, target, options.textOrNull("creatorUserId"), options.textOrNull("organizationId")))
            val expected = case.getValue("expected").jsonObject
            val sections = expected.getValue("sections").jsonObject
            fun section(key: String) = sections.getValue(key).jsonPrimitive.boolean
            val want = EditUserAccess(
                canEdit = expected.getValue("canEdit").jsonPrimitive.boolean,
                sections = EditUserSections(
                    lineManagers = section("lineManagers"), allowance = section("allowance"), sensitive = section("sensitive"), permissions = section("permissions"),
                    changeUserType = section("changeUserType"), activeAction = section("activeAction"), adminMembershipWrite = section("adminMembershipWrite"), trade = section("trade"),
                ),
                targetIsSuperAdmin = expected.getValue("targetIsSuperAdmin").jsonPrimitive.boolean,
            )
            assertEquals(case.getValue("name").jsonPrimitive.content, want, access)
        }
        assertTrue("checked $checked", checked >= 12)
    }

    /** 1.146.0 (P303): `editUserTradeError` through the wrapper, for every contract case. */
    @Test fun theTradeCheckIsTheContracts() = runTest {
        val cases = ruleCalls("editUserTradeError")
        assertEquals(4, cases.size)
        for (case in cases) {
            val (before, after) = case.getValue("args").jsonArray.map { it.jsonObject }
            val answer = answered(engine.editUserTradeError(
                before.textOrNull("tradeTypePreset"), before.textOrNull("tradeTypeCustom"),
                after.textOrNull("tradeTypePreset"), after.textOrNull("tradeTypeCustom"),
            ))
            val expected = case.getValue("expected").let { if (it is JsonNull) null else it.jsonPrimitive.content }
            assertEquals(case.getValue("name").jsonPrimitive.content, expected, answer.value)
        }
        assertEquals("Please choose a trade type. If you select Other, enter the trade name.", engine.editUserTradeRequiredMessage())
    }

    @Test fun theTradeListAndItsCheck() = runTest {
        val trades = answered(engine.staffTradeTypes())
        assertEquals(25, trades.size)
        assertEquals(StaffTradeType("Electrician", "Electrician"), trades.first())
        assertEquals(StaffTradeType("Other", "Other"), trades.last())
        assertEquals(false, engine.staffTradeComplete("Other", ""))
        assertEquals(true, engine.staffTradeComplete("Other", "Rigger"))
        assertEquals(false, engine.staffTradeComplete("", ""))
        assertEquals(true, engine.staffTradeComplete("Electrician", ""))
    }

    @Test fun theDetailsStepIsTheIPhonesCheck() = runTest {
        assertEquals("[A-Z0-9a-z._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,64}", engine.inviteEmailPattern())
        assertEquals(false, engine.inviteEmailValid("a@b"))
        assertEquals(true, engine.inviteEmailValid("a@b.co"))
        assertEquals(true, engine.inviteEmailValid("  a@b.co  "))
        assertEquals(false, engine.inviteEmailValid("o'n@b.co"))
        assertEquals("First name and surname are required.", answered(engine.inviteDetailsError("", "", "", "operative", "", "")).value)
        assertEquals("Enter a valid email address.", answered(engine.inviteDetailsError("N", "M", "a@b", "operative", "", "")).value)
        assertEquals("Trade is required.", answered(engine.inviteDetailsError("N", "M", "a@b.co", "operative", "", "")).value)
        assertNull("an admin is asked for no trade", answered(engine.inviteDetailsError("N", "M", "a@b.co", "admin", "", "")).value)
        assertNull(answered(engine.inviteDetailsError("N", "M", "a@b.co", "manager", "Electrician", "")).value)
        assertEquals(true, engine.inviteNeedsTrade("operative"))
        assertEquals(true, engine.inviteNeedsTrade("manager"))
        assertEquals(false, engine.inviteNeedsTrade("admin"))
    }

    @Test fun leaveDaysAndTheStartingLineManager() = runTest {
        // 1.188.0 (point 136): 0 is allowed and more than 365 is refused; before, 0 gave the company's days and 400 was cut to 366.
        assertEquals(LeaveDaysCheck.Days(25.0), engine.addUserLeaveDaysCheck("", 25.0))
        assertEquals(LeaveDaysCheck.Days(0.0), engine.addUserLeaveDaysCheck("0", 25.0))
        assertEquals(LeaveDaysCheck.Days(40.0), engine.addUserLeaveDaysCheck("40", 25.0))
        assertEquals(LeaveDaysCheck.Refused("Enter a valid annual leave allowance (a positive number of days, up to 365)."), engine.addUserLeaveDaysCheck("400", 25.0))
        assertEquals(LeaveDaysCheck.Days(2.5), engine.addUserLeaveDaysCheck("2,5", 25.0))
        assertEquals(listOf("m1"), engine.addUserDefaultLineManagers(operativesManager, "operative", ghost = false))
        assertEquals(listOf("m1"), engine.addUserDefaultLineManagers(operativesManager, "manager", ghost = true))
        // 1.132.0 (owner decisions 20 Dec, web / iPhone alignment row 1): an admin adding an operative starts as its line manager too.
        assertEquals(listOf("a1"), engine.addUserDefaultLineManagers(admin, "operative", ghost = false))
    }

    @Test fun thePlaceholderIsTheRulebooksWholeDocument() = runTest {
        val invitation = answered(
            engine.invitationCreateFields(
                objOf("""{"email":"N@x.com","organizationId":"o1","invitedBy":"a1","firstName":"Nia","surname":"New","employmentType":"self_employed","permissions":{"operativeMode":true},"role":"operative","createdAt":null,"assignedManagerUserIds":["m1"],"hasNoLineManager":false,"payBasis":"day","dayRate":150,"tradeTypePreset":"Electrician","timesheetsEnabled":true,"annualLeaveEnabled":true,"annualLeaveDaysPerYear":25}"""),
            ),
        )
        val plan = answered(engine.invitePlaceholderUserCreateFields(invitation, "u1")) as InvitePlaceholder.Fields
        assertEquals("users/u1", plan.path)
        assertEquals("u1", plan.documentId)
        assertEquals(listOf("createdAt", "updatedAt"), plan.serverTimeFields)
        assertTrue(plan.withWriteMetadata)
        assertEquals(JsonPrimitive("operative"), plan.set["role"])
        assertEquals(JsonPrimitive(false), plan.set["passwordSet"])
        assertEquals(JsonPrimitive("Electrician"), plan.set["tradeTypePreset"])
        assertEquals(JsonPrimitive("m1"), plan.set["assignedManagerUserId"])
        assertEquals(InvitePlaceholder.Refused(listOf("missing_id")), engine.invitePlaceholderUserCreateFields(invitation, ""))
    }

    @Test fun operativeAddedGoesToTheAdminsNeverTheAdder() = runTest {
        val roster = objsOf(
            """[{"id":"a1","email":"a@x.test","role":"admin","permissions":{"adminAccess":true},"adminAccess":true,"organizationId":"o1","isActive":true},
               {"id":"m1","email":"m@x.test","role":"manager","permissions":{"manager":true,"operatives":true},"manager":true,"organizationId":"o1","isActive":true}]""",
        )
        val person = objOf("""{"id":"u1","firstName":"Nia","surname":"New","email":"n@x.com"}""")
        val rows = answered(engine.operativeCreatedNotices(person, "o1", "m1", "m@x.test", roster))
        assertEquals(1, rows.size)
        val row = rows.single()
        assertEquals(JsonPrimitive("a1"), row["userId"])
        assertEquals(JsonPrimitive("operative_created"), row["type"])
        assertEquals(JsonPrimitive("Operative added"), row["title"])
        assertEquals(JsonPrimitive("Nia New was added as an operative."), row["message"])
        assertEquals(JsonPrimitive("u1"), row["relatedId"])
        assertEquals(emptyList<Any>(), answered(engine.operativeCreatedNotices(person, "o1", "a1", "a@x.test", roster)))
    }
}
