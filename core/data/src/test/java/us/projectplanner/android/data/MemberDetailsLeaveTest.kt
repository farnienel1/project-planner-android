package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.MemberDetailsRead
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/**
 * The annual leave of somebody whose own company is another one (RULEBOOK §4.4, 1.195.0): this company's leave settings of
 * them and the type it chose, with private pay on or off, and no figure before both are read. Everybody else: as before.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MemberDetailsLeaveTest {
    private val session = Session("ann", "ann@test.example", "org-1", "Acme", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
    private val defaults = figuresObj("daysPerYear" to 25, "startMonth" to 4, "endMonth" to 3, "carriesOver" to true)
    private val ann = figuresObj("id" to "ann", "organizationId" to "org-1", "annualLeaveCarriesOver" to false, "annualLeaveStored" to figuresObj("carriesOver" to null))
    private fun sam(read: MemberDetailsRead, carriesOver: Boolean? = null) = withDetailsRead(
        figuresObj("id" to "sam", "organizationId" to "org-2", "annualLeaveEnabled" to true, "annualLeaveCarriesOver" to (carriesOver == true), "annualLeaveStored" to figuresObj("carriesOver" to carriesOver)),
        read,
    )

    private val asked = mutableListOf<JsonElement>()
    private val rules = CannedEngine(cannedMemberDetails + mapOf<String, (JsonArray) -> JsonElement>(
        "annualLeaveEmploymentInput" to { a -> asked += a[0]; figuresObj("employmentType" to "paye") },
        "securitySwitchOn" to { a -> JsonPrimitive((a[0] as? JsonObject)?.get("privatePay") == JsonPrimitive(true)) },
        "payProfilePath" to { a -> JsonPrimitive("organizations/org-1/payProfiles/" + (a[1] as JsonPrimitive).content) },
        "PAY_PROFILES_COLLECTION" to { _ -> JsonPrimitive("payProfiles") },
        "parsePayProfileDocument" to { a -> figuresObj("subjectId" to a[0], "fields" to a[1]) },
    ))

    private val shown = LeaveBalance.Shown(figuresObj("remaining" to 3), JsonObject(emptyMap()), null)
    private suspend fun balance(person: JsonObject?, engine: CannedEngine = rules, computed: () -> Unit = {}) =
        LeaveBalanceInputs.decide(engine, person, null, mapOf("onDayKey" to JsonPrimitive("2026-12-08")), HolidayStatus.Loaded, LeaveAdjustments.Rows(emptyList(), failed = false)) { computed(); shown }

    /** Everything else is there: the figure still waits for this company's leave settings of them, and without them there is none. */
    @Test fun noFigureBeforeTheirSettingsHereAreRead() = runTest {
        assertEquals(LeaveBalance.Loading, balance(sam(MemberDetailsRead.Loading)) { error("no figure is worked out") })
        assertEquals(LeaveBalance.DetailsNotRead("Details not loaded."), balance(sam(MemberDetailsRead.Failed)) { error("no figure is worked out") })
        assertEquals(shown, balance(sam(MemberDetailsRead.Loaded)))
        assertEquals("at home here", shown, balance(ann))
        assertNull("no answer from the rulebook", balance(sam(MemberDetailsRead.Failed), CannedEngine(emptyMap())))
    }

    /** What the row says before they are read is never "no allowance" or "no timesheets". */
    @Test fun theirRowNeverHasTheReadersDefaultsBeforeThey() {
        assertFalse("annualLeaveEnabled" in sam(MemberDetailsRead.Loading))
        assertFalse("annualLeaveEnabled" in sam(MemberDetailsRead.Failed))
        assertEquals(JsonPrimitive(true), sam(MemberDetailsRead.Loaded)["annualLeaveEnabled"])
        assertEquals("nothing of it for anybody else", ann, withDetailsRead(ann, null))
    }

    /** The Team list: nobody's figure waits for somebody else's record, and the rules are given whose company is whose. */
    @Test fun theTeamsBalances() = runTest {
        val people = listOf(ann, sam(MemberDetailsRead.Loading), sam(MemberDetailsRead.Loaded), sam(MemberDetailsRead.Loaded, carriesOver = false))
        val pay = people.map { LeavePayRecord.On(null, privatePay = false) }
        val bases = TeamLeave.bases(rules, people, pay, defaults, "2026-12-08", "Europe/London", people.map { leaveCompanies(session, it) })!!
        assertEquals(listOf(true, false, true, true), bases.map { it != null })
        val companies = asked.map { (it as JsonObject).let { ask -> ask["organizationId"] to ask["homeOrganizationId"] } }
        val theirs = JsonPrimitive("org-1") to JsonPrimitive("org-2")
        assertEquals(listOf(null to null, theirs, theirs, theirs), companies)
        assertEquals("not set here: the company's own; set here: that; at home here: as stored", listOf(false, null, true, false), bases.map { (it?.get("carriesOver") as? JsonPrimitive)?.content?.toBoolean() })
    }

    private class Listener : PlannedListener {
        val asked = mutableListOf<String>()
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            val ids = (queries.single() as PlannedQuery.Documents).ids
            asked += ids
            return flowOf(PlannedRows(ids.map { StoredDocument(it, figuresObj("employmentType" to "paye")) }, fromCache = false, failedSources = 0, sources = ids.map { SourceAnswer.Server }))
        }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = error("not asked")
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = error("not asked")
        override fun listenDocument(path: String): Flow<PlannedRows> {
            asked += path.substringAfterLast('/')
            return flowOf(PlannedRows(listOf(StoredDocument(path.substringAfterLast('/'), figuresObj("employmentType" to "paye"))), fromCache = false, failedSources = 0))
        }
    }

    private fun TestScope.records(listener: Listener, privatePay: Boolean) =
        LeavePayRecords(rules, listener, "org-1", flowOf(PlatformConfigSnapshot(figuresObj("privatePay" to privatePay), fromCache = false, failed = false)), backgroundScope, waitMs = 1_000)

    /** The type this company chose is on its pay profile of them, with private pay off too; nobody else's is read then. */
    @Test fun theirTypeHereIsReadWithPrivatePayOffToo() = runTest {
        val listener = Listener()
        val off = records(listener, privatePay = false)
        assertEquals(LeavePayRecord.Off, off.payRecord(listOf("ann")).first { it != LeavePayRecord.Loading })
        assertEquals(emptyList<String>(), listener.asked)
        val one = off.payRecord(listOf("sam"), elsewhere = true).first { it != LeavePayRecord.Loading } as LeavePayRecord.On
        assertEquals(listOf(false, true, listOf("sam")), listOf(one.privatePay, one.profile != null, listener.asked))
        listener.asked.clear()
        val team = off.payRecords(listOf(listOf("ann"), listOf("sam")), listOf(false, true)).first { it[1] != LeavePayRecord.Loading }
        assertEquals(LeavePayRecord.Off, team[0])
        assertEquals(false to true, (team[1] as LeavePayRecord.On).let { it.privatePay to (it.profile != null) })
        assertEquals("nobody else's", listOf("sam"), listener.asked)
        // On: everybody's, as before.
        assertEquals(LeavePayRecord.On::class, records(Listener(), privatePay = true).payRecord(listOf("ann")).first { it != LeavePayRecord.Loading }::class)
    }

    /** What the rule is asked of anybody else is what it was asked before, word for word. */
    @Test fun nobodyElsesInputChanges() {
        val before = JsonObject(mapOf("person" to ann, "payProfile" to JsonNull, "privatePay" to JsonPrimitive(true), "payProfileRead" to JsonPrimitive(true)))
        assertEquals(before, LeaveBalanceInputs.employmentInput(LeavePayRecord.On(null), ann, leaveCompanies(session, ann)))
    }
}
