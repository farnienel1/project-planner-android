package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.parseUserDocument

/** Whose pay-rate history Edit user asks for, by the real rulebook (`personRateHistoryIds`, `rateHistoryQueryPlan`; parity A56, known issue #1563). */
@RunWith(AndroidJUnit4::class)
class EditUserRateHistoryRulesTest {
    private val engine get() = TestEngine.engine

    private suspend fun person(id: String, rest: String): JsonObject =
        engine.parseUserDocument(id, Json.parseToJsonElement("""{"organizationId":"org1","isActive":true,$rest}""").jsonObject, null, "Europe/London")!!

    /** Oli has two accounts on one email. His line manager, pay being private, reads the rates filed under both, and nobody else's. */
    @Test fun aLineManagerReadsTheRatesOfBothAccounts() = runTest {
        val operative = """"role":"operative","permissions":{"operativeMode":true},"assignedManagerUserIds":["m1"],"assignedManagerUserId":"m1""""
        val mia = person("m1", """"email":"m@x.test","role":"manager","permissions":{"manager":true,"operatives":true}""")
        val roster = listOf(mia, person("o1", """"email":"o@x.test",$operative"""), person("o2", """"email":"O@x.test",$operative"""), person("p1", """"email":"p@x.test",$operative"""))
        val session = Session("m1", "m@x.test", "org1", "Org", "Europe/London", "manager", mia, mia)
        val users = Live.Rows(roster, fromCache = false, failedSources = 0)
        val plan = rateHistoryPlan(engine, session, "o1", users, Live.Rows(emptyList(), fromCache = false, failedSources = 0), privatePay = true)!!
        assertEquals(listOf("userId" to "m1", "userId" to "o1", "userId" to "o2"), plan.queries.map { it as PlannedQuery.Where }.map { it.field to it.values.single() })
        assertEquals("a refusal of the second account's is none", listOf("o2"), plan.queries.filter { (it as PlannedQuery.Where).skipRefused }.map { (it as PlannedQuery.Where).values.single() })
        assertEquals(listOf("o1", "o2"), plan.ids.userIds)
    }
}
