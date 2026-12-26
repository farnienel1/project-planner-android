package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the rules that name a job's managers are given ([jobManagerRoster]); `JobEditRulesTest` asks the real ones. */
class JobManagerRosterTest {
    private fun row(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { (key, value) -> key to JsonPrimitive(value) })

    /**
     * Everyone on the company's roster is given as its own: the rule leaves out a row that names another company, so a manager whose
     * own company is another one had no name on the job pages, the lists and Edit job.
     */
    @Test fun everyoneIsGivenAsThisCompanys() {
        val own = row("id" to "u1", "firstName" to "Ann", "organizationId" to "org-1")
        val vera = row("id" to "v1", "firstName" to "Vera", "organizationId" to "org-2")
        val none = row("id" to "n1")
        val managers = listOf(row("id" to "m1"))
        val roster = jobManagerRoster(managers, listOf(own, vera, none), "org-1")
        assertEquals(managers, roster.getValue("managers").jsonArray.map { it.jsonObject })
        assertEquals(listOf(own, row("id" to "v1", "firstName" to "Vera", "organizationId" to "org-1"), row("id" to "n1", "organizationId" to "org-1")), roster.getValue("users").jsonArray.map { it.jsonObject })
        assertEquals(JsonPrimitive("org-1"), roster["organizationId"])
    }
}
