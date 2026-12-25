package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.StoredDocument

/**
 * Known issue #734: whether somebody at home in another company is active in this one ([activeHere]), from their
 * membership and `organizationMemberActive`. The real rule is asked on the emulator (`OrganizationRosterRulesTest`), the
 * whole page in `PeopleDataTest`, and through the security rules in `PeopleOvertimeRulesEmulatorTest`.
 */
class EditUserActiveHereTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    /** Turned off in their own company. */
    private val vic = json("""{"id":"V1","organizationId":"org2","role":"operative","isActive":false}""")
    private val company = json("""{"creatorUserId":"a1","members":{"V1":"operative"}}""")
    private val session = Session("a1", "a@x.test", "org1", "Org", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))

    /** What the rule was asked, in order. */
    private val asked = mutableListOf<JsonObject>()
    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "organizationMemberActive" to { a ->
            val input = a[0].jsonObject.also { asked += it }
            val off = (input["membership"] as? JsonObject)?.get("accountActive") == JsonPrimitive(false)
            JsonObject(mapOf("member" to JsonPrimitive(true), "active" to JsonPrimitive(!off)))
        },
    )

    private fun membership(vararg documents: StoredDocument, fromCache: Boolean = false, failed: Int = 0) =
        MembershipRead.Read(PlannedRows(documents.toList(), fromCache, failed))
    private fun here(accountActive: Boolean) = StoredDocument("org1", json("""{"role":"operative","accountActive":$accountActive}"""))

    private suspend fun ask(read: MembershipRead, mayRead: Boolean = true, offline: Boolean = false, answers: Map<String, (JsonArray) -> JsonElement> = rules) =
        activeHere(CannedEngine(answers), session, vic, company, mayRead, read, offline)

    @Test fun theMembershipOfThisCompanySaysIt() = runTest {
        assertEquals(ActiveHere.Known(true), ask(membership(here(accountActive = true))))
        assertEquals(ActiveHere.Known(false), ask(membership(here(accountActive = false))))
        assertEquals("the phone's own copy is what the app shows until the server answers", ActiveHere.Known(false), ask(membership(here(accountActive = false), fromCache = true)))
        val input = asked.first()
        assertEquals(JsonPrimitive("org1") to JsonPrimitive("V1"), input["organizationId"] to input["userId"])
        assertEquals(company to vic, input["organization"] to input["user"])
    }

    @Test fun noMembershipOfItsOwnIsAnAnswerOnceTheServerHasGivenIt() = runTest {
        assertEquals(ActiveHere.Known(true), ask(membership()))
        assertEquals(JsonNull, asked.single()["membership"])
    }

    @Test fun nothingIsGuessedWhileItIsNotKnown() = runTest {
        val loading = ActiveHere.Waiting(EditUserState.Loading)
        val unavailable = ActiveHere.Waiting(EditUserState.RulesUnavailable)
        assertEquals(loading, ask(MembershipRead.NotAsked))
        assertEquals(loading, ask(MembershipRead.Unread))
        assertEquals("the phone has none; the server may", loading, ask(membership(fromCache = true)))
        assertEquals("offline", unavailable, ask(membership(fromCache = true), offline = true))
        assertEquals("refused or failed", unavailable, ask(membership(fromCache = true, failed = 1)))
        assertTrue(asked.isEmpty())
        assertEquals("no answer from the rules", unavailable, ask(membership(), answers = emptyMap()))
    }

    /** Who may is `editUserAccess`'s answer (`PeopleDataTest`): not a manager with Operatives. */
    @Test fun aViewerWhoMayNotReadItIsNotTold() = runTest {
        assertEquals(ActiveHere.NotTold, ask(MembershipRead.NotAsked, mayRead = false))
        assertTrue(asked.isEmpty())
    }
}
