package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Viewer, switch and organisation-day wrappers (ReadPlanRules.kt) against the real packed rulebook; expected values
 * are node's answers. (`ReadPlanRulesTest` in src/test checks the query plans without the engine.)
 */
@RunWith(AndroidJUnit4::class)
class ReadPlanEngineTest {
    private val engine get() = TestEngine.engine

    @Test fun permissionsAndIdsAreTheRulebooks() = runTest {
        val operative = answered(engine.effectivePermissions(objOf("""{"role":"operative"}""")))
        assertEquals(listOf(true, true, false, false), listOf("operativeMode", "projects", "manager", "adminAccess").map { operative[it] == JsonPrimitive(true) })
        val roster = arrOf("""[{"id":"sam","email":"sam@example.test"},{"id":"sam-old","email":"SAM@example.test"}]""")
        assertEquals(listOf("sam", "sam-old"), engine.personIdSet(objOf("""{"id":"sam","email":"sam@example.test"}"""), roster))
        assertEquals(
            listOf("u1", "old1", "alias", "op7"),
            engine.bookingIdsForAccount(
                objOf("""{"id":"u1","formerIds":["old1"],"aliasIds":["U1","alias"],"email":"sam@example.test"}"""),
                arrOf("""[{"id":"op7","email":"SAM@example.test"},{"id":"op8","email":"lee@example.test"}]"""),
            ),
        )
    }

    /**
     * Known issue #730 (P727), the contract's samples through the wrapper: in a company that is not her home one, with the
     * read's switch on, an old or linked login is left out and the Operatives rows on her email stay.
     */
    @Test fun theIdsAnOwnReadAsksForInTheOpenCompany() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }.filter { it.text("function") == "ownReadIdsForAccount" }
        assertEquals("samples in the contract", 8, samples.size)
        for (sample in samples) {
            val (account, operatives, read) = sample.getValue("args").jsonArray
            val expected = sample.getValue("expected").jsonArray.map { it.jsonPrimitive.content }
            val asked = engine.ownReadIdsForAccount(
                account.jsonObject, operatives.jsonArray, read.jsonObject.text("organizationId")!!, read.jsonObject.flag("ownReadsOnly")!!,
            )
            assertEquals(sample.text("name"), expected, asked)
        }
        val account = objOf("""{"id":"u1","email":"sam@example.test","formerIds":["old1"],"aliasIds":["alias"],"homeOrganizationId":"org1"}""")
        val operatives = arrOf("""[{"id":"op7","email":"SAM@example.test"}]""")
        assertEquals(listOf("u1", "op7"), engine.ownReadIdsForAccount(account, operatives, "org2", ownReadsOnly = true))
        assertEquals(listOf("u1", "old1", "alias", "op7"), engine.ownReadIdsForAccount(account, operatives, "org2", ownReadsOnly = false))
        assertEquals(listOf("u1", "old1", "alias", "op7"), engine.ownReadIdsForAccount(account, operatives, "org1", ownReadsOnly = true))
    }

    /** Rulebook 1.194.0 (§17, point 93), the contract's samples through the wrapper: the logins from before that the read above leaves out. */
    @Test fun theLoginsFromBeforeThatAreAskedForOneByOne() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }.filter { it.text("function") == "formerLoginReadIds" }
        assertEquals("samples in the contract", 8, samples.size)
        for (sample in samples) {
            val (account, operatives, read) = sample.getValue("args").jsonArray
            assertEquals(
                sample.text("name"), sample.getValue("expected").jsonArray.map { it.jsonPrimitive.content },
                engine.formerLoginReadIds(account.jsonObject, operatives.jsonArray, read.jsonObject.text("organizationId")!!, read.jsonObject.flag("ownReadsOnly")!!),
            )
        }
        assertTrue("one of them has a login to ask for", samples.any { it.getValue("expected").jsonArray.isNotEmpty() })
        // Each is a read of its own, and no other booking read may be refused.
        val plan = engine.bookingQueryPlan(objOf("""{"role":{"isOperativeMode":true},"uid":"u1","ids":["u1"]}"""), listOf("u1"), enforced = true, formerLoginIds = listOf("old1", "old2"))!!
        assertEquals(
            listOf(listOf("u1") to false, listOf("old1") to true, listOf("old2") to true),
            plan.filterIsInstance<PlannedQuery.Where>().filter { it.collection == "bookings" }.map { it.values to it.skipRefused },
        )
    }

    /**
     * Rulebook 1.183.0 (§17), the contract's samples through the wrapper: with `ownManagerBookingIds` somebody who does not
     * read every booking also reads the manager site bookings under those ids, and a refusal of that read is "none"; so is that
     * of a login from before, which the plan marks itself (1.194.0). Of no other.
     */
    @Test fun theBookingPlanIsTheContractsAndOnlyTheManagerDaysMayBeRefused() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }.filter { it.text("function") == "bookingQueryPlan" }
        assertEquals("samples in the contract", 24, samples.size)
        for (sample in samples) {
            val (viewer, _, options) = sample.getValue("args").jsonArray.toList()
            fun ids(name: String) = options.jsonObject[name]?.jsonArray?.map { it.jsonPrimitive.content }
            val expected = sample.getValue("expected").jsonObject.getValue("queries").jsonArray.map { it.jsonObject }.map { q ->
                PlannedQuery.Where(
                    q.text("collection")!!, q.text("field")!!, q.text("op")!!, q.getValue("values").jsonArray.map { it.jsonPrimitive.content },
                    skipRefused = q.text("collection") == "managerSiteBookings" || q.flag("mayBeRefused") == true,
                )
            }
            val asked = engine.bookingQueryPlan(viewer.jsonObject, ids("ownBookingIds")!!, options.jsonObject.flag("enforced")!!, ids("ownManagerBookingIds"), ids("formerLoginIds").orEmpty())
            assertEquals(sample.text("name"), expected, asked)
        }
        // No other id of theirs: still asked for under the login. Somebody who reads every booking reads as before.
        val operative = objOf("""{"role":{"isOperativeMode":true},"uid":"u1","ids":["u1"]}""")
        assertEquals(
            listOf(PlannedQuery.Where("managerSiteBookings", "userId", "in", listOf("u1"), skipRefused = true)),
            engine.bookingQueryPlan(operative, listOf("u1"), enforced = true, ownManagerBookingIds = emptyList())!!.filter { it.collection == "managerSiteBookings" },
        )
        val admin = objOf("""{"role":{"isAdmin":true},"uid":"u1","ids":["u1"]}""")
        assertEquals(
            listOf("bookings", "managerSiteBookings", "subcontractorBookings").map(PlannedQuery::All),
            engine.bookingQueryPlan(admin, listOf("u1"), enforced = true, ownManagerBookingIds = listOf("u1")),
        )
    }

    /** P718: whose notifications the inbox reads, in what order and how many. */
    @Test fun theInboxPlanIsMyNewest150() = runTest {
        assertEquals(
            listOf(PlannedQuery.Where("notifications", "userId", "==", listOf("U-1"), PlannedQuery.Newest("createdAt", 150))),
            engine.notificationInboxQueryPlan("U-1"),
        )
        assertEquals(emptyList<PlannedQuery>(), engine.notificationInboxQueryPlan(""))
    }

    /** Several accounts in one trip: the ids of each, in order. */
    @Test fun theIdsOfSeveralAccounts() = runTest {
        val operatives = arrOf("""[{"id":"op7","email":"SAM@example.test"},{"id":"op8","email":"lee@example.test"}]""")
        val accounts = listOf(objOf("""{"id":"u1","email":"sam@example.test"}"""), objOf("""{"id":"u2","email":"kim@example.test"}"""), objOf("""{"id":"u3","email":"lee@example.test"}"""))
        assertEquals(listOf(listOf("u1", "op7"), listOf("u2"), listOf("u3", "op8")), engine.bookingIdsForAccounts(accounts, operatives))
        assertEquals(emptyList<List<String>>(), engine.bookingIdsForAccounts(emptyList(), operatives))
    }

    @Test fun switchesAreOnForEveryoneOrTheListedOrganisations() = runTest {
        assertEquals(true, engine.securitySwitchOn(objOf("""{"enforcedReads":false,"enforcedReadsOrganizationIds":["org1"]}"""), "org1", "enforcedReads"))
        assertEquals(false, engine.securitySwitchOn(objOf("""{"privatePay":false}"""), "org1", "privatePay"))
        assertEquals(false, engine.securitySwitchOn(null, "org1", "privatePay"))
        assertEquals(true, engine.operativeOwnLeaveEnabled(objOf("""{"operativeOwnLeave":true}"""), "org9"))
        assertEquals(false, engine.operativeOwnLeaveEnabled(objOf("""{"operativeOwnLeaveOrganizationIds":["org2"]}"""), "org1"))
    }

    @Test fun bookingsReloadOnlyWhenAnEarlierDayIsNeeded() = runTest {
        assertEquals(BookingLoadStart("2026-11-20", true), engine.bookingLoadStart("2026-12-01", listOf("2026-11-20", "2026-12-05")))
        assertEquals(BookingLoadStart("2026-12-01", false), engine.bookingLoadStart("2026-12-01", listOf("2026-12-05")))
        assertEquals(BookingLoadStart(null, false), engine.bookingLoadStart(null, emptyList()))
    }

    @Test fun organisationDaysUseTheOrganisationsZone() = runTest {
        assertEquals("2026-12-07", engine.organizationWeek("2026-12-12", "Europe/London")?.let(::organizationWeekStartDayKeyOf))
        assertEquals("2026-07-01", engine.dayKeyInOrganizationZone("2026-06-30T23:30:00.000Z", "Europe/London"))
        assertEquals("2026-12-13", engine.dayKeyInOrganizationZone("2026-12-12T15:30:00.000Z", "Australia/Sydney"))
        assertEquals(1780268400000L, engine.organizationDayStartMs("2026-06-01", "Europe/London"))
        assertEquals(1780286400000L, engine.organizationDayStartMs("2026-06-01", "America/New_York"))
    }
}
