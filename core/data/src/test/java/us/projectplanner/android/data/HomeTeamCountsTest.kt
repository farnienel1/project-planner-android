package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/**
 * Home's "Invite your team" count (RULEBOOK 1.141.0 §33, P35) is the rulebook's: `rosterPeople` of the users, then
 * `onboardingTeamCount`. The answers are the packed 1.143.0 rulebook's for exactly these inputs (run with node; the
 * `onboardingTeamCount` ones are the contract's ruleCalls "the creator under a former id is not their own team", "the
 * creator kept under another id by the roster fold" and "the roster has not loaded"), and an input the pack was not
 * asked gets no answer, so the test also checks what Android passes. The real engine runs them on the emulator
 * (core/rulebook `HomeRules141Test`).
 */
class HomeTeamCountsTest {
    private fun j(text: String): JsonElement = Json.parseToJsonElement(text)

    /** One users document standing for whatever the users listener gave; `rosterPeople` answers for it below. */
    private val users = listOf(j("""{"id":"u-any"}""") as JsonObject)

    private fun engine(rosterPeople: String?, teamCounts: Map<String, String>): CannedEngine = CannedEngine(buildMap {
        if (rosterPeople != null) put("rosterPeople") { args: JsonArray ->
            assertEquals(JsonArray(listOf(JsonArray(users))), args)
            j(rosterPeople)
        }
        put("onboardingTeamCount") { args: JsonArray ->
            val asked = args.single().toString()
            j(teamCounts[asked] ?: error("onboardingTeamCount was asked something the pack was not: $asked"))
        }
    })

    private val formerId = """{"roster":[{"id":"UID-PAT-2","email":"pat@site.test","formerUserIds":["UID-PAT"]},{"id":"UID-SAM","email":"sam@site.test"}],"creatorUserId":"uid-pat","userIdAliases":{}}"""
    private val folded = """{"roster":[{"id":"UID-PAT-2"}],"creatorUserId":"UID-PAT","userIdAliases":{"UID-PAT":"UID-PAT-2"}}"""
    private val notLoaded = """{"roster":null,"creatorUserId":"UID-PAT","userIdAliases":null}"""

    @Test fun theCreatorUnderAFormerIdIsLeftOut() = runTest {
        val engine = engine(
            """{"people":[{"id":"UID-PAT-2","email":"pat@site.test","formerUserIds":["UID-PAT"]},{"id":"UID-SAM","email":"sam@site.test"}],"userIdAliases":{}}""",
            mapOf(formerId to "1"),
        )
        assertEquals(Team.Counts(people = 1, pendingInvites = 0), teamCounts(engine, Live.Rows(users, false, 0), "uid-pat"))
    }

    @Test fun theCreatorKeptUnderAnotherIdByTheFoldIsLeftOut() = runTest {
        val engine = engine("""{"people":[{"id":"UID-PAT-2"}],"userIdAliases":{"UID-PAT":"UID-PAT-2"}}""", mapOf(folded to "0"))
        assertEquals(Team.Counts(people = 0, pendingInvites = 0), teamCounts(engine, Live.Rows(users, false, 0), "UID-PAT"))
    }

    @Test fun aRosterOnlyFromThePhonesCacheIsNotLoadedYet() = runTest {
        // iOS `organizationUsersFinishedLoadOrganizationId`: the roster is passed as not loaded, and the rulebook answers null.
        val engine = engine(rosterPeople = null, teamCounts = mapOf(notLoaded to "null"))
        assertEquals(Team.Counts(people = null, pendingInvites = null), teamCounts(engine, Live.Rows(users, true, 0), "UID-PAT"))
        assertFalse("nothing folded before the server answered", "rosterPeople" in engine.calls)
    }

    @Test fun noAnswerIsCouldntLoadTheRulesNeverACount() = runTest {
        val rows = Live.Rows(users, false, 0)
        // No rosterPeople answer, or one without its people or its fold.
        assertEquals(Team.RulesUnavailable, teamCounts(engine(null, emptyMap()), rows, "UID-PAT"))
        assertEquals(Team.RulesUnavailable, teamCounts(engine("""{"userIdAliases":{}}""", emptyMap()), rows, "UID-PAT"))
        assertEquals(Team.RulesUnavailable, teamCounts(engine("""{"people":[]}""", emptyMap()), rows, "UID-PAT"))
        // No onboardingTeamCount answer.
        val silent = CannedEngine(mapOf("rosterPeople" to { _: JsonArray -> j("""{"people":[],"userIdAliases":{}}""") }))
        assertEquals(Team.RulesUnavailable, teamCounts(silent, rows, "UID-PAT"))
        assertTrue("onboardingTeamCount" in silent.calls)
        // The users list itself had no answer.
        assertEquals(Team.RulesUnavailable, teamCounts(engine(null, emptyMap()), Live.RulesUnavailable, "UID-PAT"))
    }

    @Test fun aCountThatIsNotANumberIsNoAnswer() = runTest {
        val engine = engine("""{"people":[{"id":"UID-PAT-2"}],"userIdAliases":{"UID-PAT":"UID-PAT-2"}}""", mapOf(folded to "\"0\""))
        assertEquals(Team.RulesUnavailable, teamCounts(engine, Live.Rows(users, false, 0), "UID-PAT"))
    }
}
