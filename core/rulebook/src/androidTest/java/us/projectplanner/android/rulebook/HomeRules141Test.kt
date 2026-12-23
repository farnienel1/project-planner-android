package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Home's 1.141.0 wrappers answer from the real packed rulebook (P35, P301): `onboardingTeamCount` (HomeCardsRules.kt),
 * `homeQuickActionOrderStorageKey` and `homeQuickActionHintStorageKey` (HomeQuickActionRules.kt), each over the
 * contract's ruleCalls and the inputs Android passes; and `homeQuickActionEligible` / `homeQuickActionChoices` now
 * asking `canOpenClients` and `canOpenJobTypes` (§35, §38). Expected values were also run with node on the 1.143.0 pack.
 */
@RunWith(AndroidJUnit4::class)
class HomeRules141Test {
    private val engine get() = TestEngine.engine

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test fun theDeviceKeysAreTheRulebooks() = runTest {
        assertEquals("homeQuickActionOrder.UID-PAT", engine.homeQuickActionOrderStorageKey("UID-PAT"))
        assertEquals("homeQuickActionCustomizeHint.UID-PAT", engine.homeQuickActionHintStorageKey("UID-PAT"))
        // No signed-in account.
        assertEquals("homeQuickActionOrder.anonymous", engine.homeQuickActionOrderStorageKey(null))
    }

    @Test fun theTeamCountLeavesTheCreatorOutUnderEveryIdTheyGoBy() = runTest {
        val roster = Json.parseToJsonElement(
            """[{"id":"UID-PAT-2","email":"pat@site.test","formerUserIds":["UID-PAT"]},{"id":"UID-SAM","email":"sam@site.test"}]""",
        ).jsonArray.map { it.jsonObject }
        assertEquals(Answered(1), engine.onboardingTeamCount(roster, "uid-pat", userIdAliases = null))
        assertEquals(Answered(1), engine.onboardingTeamCount(roster, "uid-pat", userIdAliases = JsonObject(emptyMap())))
        assertEquals(
            Answered(0),
            engine.onboardingTeamCount(listOf(obj("""{"id":"UID-PAT-2"}""")), "UID-PAT", obj("""{"UID-PAT":"UID-PAT-2"}""")),
        )
        // No creator stored: everyone counts.
        assertEquals(Answered(2), engine.onboardingTeamCount(listOf(obj("""{"id":"A"}"""), obj("""{"id":"B"}""")), null, null))
    }

    @Test fun aRosterNotLoadedYetIsAnAnsweredNull() = runTest {
        assertEquals(Answered<Int>(null), engine.onboardingTeamCount(null, "UID-PAT", null))
    }

    @Test fun theTeamCountOverTheFoldedRosterAsHomePassesIt() = runTest {
        // rosterPeople folds Ada's second account into her, and the count still leaves her out.
        val users = Json.parseToJsonElement(
            """[{"id":"ada","email":"ada@example.test","firstName":"Ada","surname":"Admin"},{"id":"ada-2","email":"ADA@example.test","firstName":"Ada","surname":"Admin"}]""",
        ).jsonArray.map { it.jsonObject }
        val roster = engine.rosterPeople(users)!!
        assertEquals(Answered(0), engine.onboardingTeamCount(roster.people, "ada", roster.userIdAliases))
        val withOllie = engine.rosterPeople(listOf(users[0], obj("""{"id":"ollie","email":"ollie@example.test"}""")))!!
        assertEquals(Answered(1), engine.onboardingTeamCount(withOllie.people, "ada", withOllie.userIdAliases))
    }

    @Test fun clientsAndJobTypesTilesFollowTheirPageRules() = runTest {
        val options = homeQuickActionOptions(profileLoading = false, organizationId = "org1")
        val admin = obj("""{"id":"a1","role":"admin"}""")
        val manager = obj("""{"id":"m1","role":"manager"}""")
        val operative = obj("""{"id":"o1","role":"operative"}""")
        assertEquals(true, engine.homeQuickActionEligible("staff-clients", admin, options))
        assertEquals(true, engine.homeQuickActionEligible("staff-job-types", admin, options))
        assertEquals(true, engine.homeQuickActionEligible("staff-clients", manager, options))
        assertEquals(false, engine.homeQuickActionEligible("staff-job-types", manager, options))
        assertEquals(false, engine.homeQuickActionEligible("staff-clients", operative, options))
        assertTrue(engine.homeQuickActionChoices(manager, options)!!.contains("staff-clients"))
        assertFalse(engine.homeQuickActionChoices(manager, options)!!.contains("staff-job-types"))
        // Before the person is known: Clients yes, Job types never.
        val loading = homeQuickActionOptions(profileLoading = true, organizationId = null)
        assertEquals(true, engine.homeQuickActionEligible("staff-clients", null, loading))
        assertEquals(false, engine.homeQuickActionEligible("staff-job-types", null, loading))
    }
}
