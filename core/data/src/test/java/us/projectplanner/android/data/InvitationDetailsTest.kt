package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.cannedMemberDetails
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.LineManagerOptions

/**
 * What an admin typed when somebody of another company was invited, filled in on Edit user (RULEBOOK §11, 1.195.0). Canned
 * answers; the real `memberDetailsFromInvitation` is asked on the emulator (core/rulebook).
 */
class InvitationDetailsTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val admin = json("""{"id":"a1","role":"admin"}""")
    private val session = Session("a1", "a@x.test", "org1", "Org", "Europe/London", "admin", admin, admin)
    private val away = json("""{"id":"U1","firstName":"Sam","organizationId":"org2"}""")
    private val here = json("""{"id":"U1","firstName":"Sam","organizationId":"org1"}""")
    private val membership = "users/U1/orgMemberships/org1"
    private val documents = mapOf(
        membership to json("""{"invitationId":"inv1"}"""),
        "invitations/inv1" to json("""{"organizationId":"org1","email":"sam@x.test","tradeTypePreset":"Electrician","annualLeaveEnabled":false,"annualLeaveDaysPerYear":28}"""),
    )
    private val answers: Map<String, (JsonArray) -> JsonElement> = cannedMemberDetails + mapOf<String, (JsonArray) -> JsonElement>(
        "parseUserDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
        "hasAnnualLeaveAllowance" to { a -> JsonPrimitive(a[0] != JsonPrimitive(false)) },
    )

    private fun loaded(person: JsonObject = away, canEdit: Boolean = true, admin: Boolean = true) = EditUserState.Ready(
        summary = PersonState.Ready(person, "Operative", "", "active", "", "—", ProfilePay.Hidden, emptyList(), false, 0, false),
        stored = person, person = person, roster = listOf(person), storedRoster = listOf(person), members = null,
        level = "operative", isSelf = false, viewerIsAdmin = true, ghost = false, superAdmin = false, canEdit = canEdit,
        sections = EditUserSections(true, true, true, true, true, true, adminMembershipWrite = admin, trade = true),
        canChangeLineManager = true, canWriteName = true, permissionRows = emptyList(), candidates = emptyList(),
        selectedLineManagerIds = emptyList(), hasNoLineManager = true,
        lineManagerOptions = LineManagerOptions(required = false, allowsNoLineManager = true, noLineManagerLabel = "", noLineManagerHelp = ""),
        outOfSyncMessage = null, repairLevel = null, allowance = AllowanceToggle("t", "d", "n", on = true), sensitive = SensitiveFields.HeldByAdmin(""),
        active = true, lineManagerLockedMessage = "", adminLockedMessage = "", nameRefusedMessage = "", onlineOnlyMessage = "", pendingSyncLabel = "", offline = false,
    )

    private fun details(reads: AddressReads = AddressReads(documents = documents), rules: Map<String, (JsonArray) -> JsonElement> = answers) = InvitationDetails(CannedEngine(rules), reads)

    @Test fun whatWasTypedWhenTheyWereInvitedIsFilledIn() = runTest {
        val page = loaded()
        val fill = details().read(session, page)!!
        assertEquals(json("""{"tradeTypePreset":"Electrician","annualLeaveEnabled":false,"annualLeaveDaysPerYear":28}"""), fill.details)
        assertEquals("FROM INVITATION", fill.message)
        val shown = details().filledIn(session, page, fill)!!
        assertEquals(Triple("Electrician", "", false), Triple(shown.tradePreset, shown.tradeCustom, shown.allowance.on))
        assertEquals(fill, shown.fromInvitation)
        assertEquals("what is stored stays as it is, for the save", away, shown.stored)
        assertEquals(JsonPrimitive("Sam"), shown.person["firstName"])
    }

    /** The page may start from the account, or from one that says nothing of these: what is filled in shows on both. */
    @Test fun aDetailTheAccountHasTooIsShown() = runTest {
        val leave = json("""{"annualLeaveDaysPerYear":25,"annualLeaveYearStartMonth":1,"annualLeaveYearEndMonth":12,"annualLeaveCarriesOver":false}""")
        val page = loaded(JsonObject(away + leave + ("tradeTypePreset" to JsonPrimitive("Electrician"))))
        val fill = details().read(session, page)!!
        val shown = details().filledIn(session, page.copy(person = JsonObject(away + leave), entitlement = LeaveEntitlement(25.0, 1, 12, carriesOver = true, startDayKey = null)), fill)!!
        assertEquals("Electrician", shown.tradePreset)
        assertEquals("the company's carry-over stays", LeaveEntitlement(28.0, 1, 12, carriesOver = true, startDayKey = null), shown.entitlement)
    }

    /** What the record has already is not filled in again; once an admin saved a detail there, nothing is. */
    @Test fun onlyWhatTheRecordDoesNotHave() = runTest {
        val record = "organizations/org1/memberDetails/U1"
        val own = details(AddressReads(documents = documents + (record to json("""{"mobileNumber":"0712"}""")))).read(session, loaded())!!
        assertTrue("mobileNumber" !in own.details)
        assertNull(details(AddressReads(documents = documents + (record to json("""{"tradeTypePreset":"Plumber"}""")))).read(session, loaded()))
    }

    @Test fun nobodyElseIsLookedUp() = runTest {
        val reads = AddressReads(documents = documents)
        for (page in listOf(loaded(here), loaded(canEdit = false), loaded(admin = false))) assertNull(details(reads).read(session, page))
        assertTrue(reads.opened.isEmpty())
    }

    /** Whatever could not be read, or has no answer, fills nothing in. */
    @Test fun withoutAReadOrAnAnswerNothingIsFilledIn() = runTest {
        for (path in listOf("organizations/org1/memberDetails/U1", membership, "invitations/inv1")) {
            assertNull(path, details(AddressReads(documents = documents, failing = setOf(path))).read(session, loaded()))
            assertNull(path, details(AddressReads(documents = documents, refused = setOf(path))).read(session, loaded()))
        }
        assertNull(details(AddressReads(documents = documents + (membership to json("{}")))).read(session, loaded()))
        assertNull(details(AddressReads(documents = documents + (membership to json("""{"invitationId":"a/b"}""")))).read(session, loaded()))
        for (missing in listOf("detailsKeptHere", "memberDetailsFromInvitation", "MEMBER_DETAILS_FROM_INVITATION_MESSAGE")) {
            assertNull(missing, details(rules = answers - missing).read(session, loaded()))
        }
        val fill = details().read(session, loaded())!!
        for (missing in listOf("parseUserDocument", "hasAnnualLeaveAllowance")) assertNull(missing, details(rules = answers - missing).filledIn(session, loaded(), fill))
    }
}
