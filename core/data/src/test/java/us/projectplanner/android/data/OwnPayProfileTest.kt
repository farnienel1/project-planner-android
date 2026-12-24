package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/**
 * Which pay a person's own timesheet is priced from ([OwnPayProfile]). `personPayProfileIds` and `personPayProfile` answer
 * here as in the rulebook's fixture (CrossPlatformContract.json, person U-1 with INVITE-1 and INVITE-2 before); the real
 * rules are tested on the emulator (`TimesheetSignRulesTest`).
 */
class OwnPayProfileTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private val person = json("""{"id":"U-1","formerUserIds":["INVITE-1","INVITE-2"]}""")
    private fun profile(id: String, rate: Int) = json("""{"subjectId":"$id","fields":{"payBasis":"day","dayRate":$rate}}""")

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "personPayProfileIds" to { a -> JsonArray(listOf(a[0].jsonObject.getValue("id")) + a[0].jsonObject.getValue("formerUserIds").jsonArray) },
        "personPayProfile" to { a ->
            val ids = listOf("U-1", "INVITE-1", "INVITE-2")
            ids.firstNotNullOfOrNull { id -> a[1].jsonArray.firstOrNull { it.jsonObject["subjectId"]?.jsonPrimitive?.content == id } } ?: JsonNull
        },
        "payProfilePath" to { a -> JsonPrimitive("organizations/${a[0].jsonPrimitive.content}/payProfiles/${a[1].jsonPrimitive.content}") },
        "parsePayProfileDocument" to { a -> JsonObject(mapOf("subjectId" to a[0], "fields" to a[1])) },
    )

    /** Pay profile documents by id; [refused] ids fail, [cached] ids come only from the phone. Anything else is not stored. */
    private class Profiles(val stored: Map<String, JsonObject> = emptyMap(), val refused: Set<String> = emptySet(), val cached: Set<String> = emptySet()) : PlannedListener {
        val read = mutableListOf<String>()
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = error("not read")
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = error("not read")
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = error("not read")
        override fun listenDocument(path: String): Flow<PlannedRows> {
            val id = path.removePrefix("organizations/org1/payProfiles/")
            read += id
            if (id in refused) return flowOf(PlannedRows(emptyList(), fromCache = false, failedSources = 1))
            return flowOf(PlannedRows(listOfNotNull(stored[id]?.let { StoredDocument(id, it) }), fromCache = id in cached, failedSources = 0))
        }
    }

    private suspend fun pay(listener: Profiles, roster: RosterPayProfiles, rules: Map<String, (JsonArray) -> JsonElement> = this.rules) =
        OwnPayProfile(CannedEngine(rules), listener, "org1").read(person, roster).toList()

    private fun read(vararg profiles: JsonObject) = RosterPayProfiles.Read(profiles.associateBy { it.getValue("subjectId").jsonPrimitive.content })
    private val waiting = OwnPay(null, loaded = false)
    private val rate200 = json("""{"payBasis":"day","dayRate":200}""")

    @Test fun theirOwnProfileCountsAndNothingElseIsRead() = runTest {
        val listener = Profiles(refused = setOf("INVITE-1", "INVITE-2"))
        assertEquals(listOf(OwnPay(profile("U-1", 250), loaded = true)), pay(listener, read(profile("U-1", 250))))
        assertTrue(listener.read.isEmpty())
    }

    @Test fun payStoredOnlyUnderAFormerLoginIdIsUsed() = runTest {
        val listener = Profiles(mapOf("INVITE-1" to rate200))
        assertEquals(listOf(waiting, OwnPay(profile("INVITE-1", 200), loaded = true)), pay(listener, read()))
        assertEquals(listOf("U-1", "INVITE-1", "INVITE-2"), listener.read)
    }

    /** The security rules refuse a former id's document: the pay may be there, so it is not loaded, never "no pay". */
    @Test fun aRefusedOrCachedReadIsNotLoaded() = runTest {
        assertEquals(listOf(waiting), pay(Profiles(refused = setOf("INVITE-1")), read()))
        assertEquals(listOf(waiting), pay(Profiles(mapOf("INVITE-1" to rate200), cached = setOf("INVITE-1")), read()))
        // INVITE-2's profile counts only if INVITE-1 has none, which nobody knows.
        assertEquals(listOf(waiting), pay(Profiles(mapOf("INVITE-2" to rate200), refused = setOf("INVITE-1")), read()))
        // Refused after the one that counts: it could not change the answer.
        assertEquals(listOf(waiting, OwnPay(profile("INVITE-1", 200), loaded = true)), pay(Profiles(mapOf("INVITE-1" to rate200), refused = setOf("INVITE-2")), read()))
    }

    @Test fun noProfileAnywhereIsLoadedOnceTheServerSaysSo() = runTest {
        assertEquals(listOf(waiting, OwnPay(null, loaded = true)), pay(Profiles(), read()))
    }

    @Test fun theRostersOwnStateDecidesFirst() = runTest {
        val listener = Profiles(mapOf("U-1" to rate200))
        assertEquals("private pay is off: the pay is on the person", listOf(OwnPay(null, loaded = true)), pay(listener, RosterPayProfiles.Off))
        assertEquals(listOf(waiting), pay(listener, RosterPayProfiles.Loading))
        assertEquals(listOf(waiting), pay(listener, RosterPayProfiles.Unavailable(offline = true)))
        assertEquals(listOf(null), pay(listener, RosterPayProfiles.RulesUnavailable))
        assertTrue(listener.read.isEmpty())
    }

    @Test fun noAnswerIsNoPay() = runTest {
        for (rule in listOf("personPayProfileIds", "personPayProfile", "payProfilePath")) assertEquals(rule, listOf(null), pay(Profiles(), read(), rules - rule))
        val parse = pay(Profiles(mapOf("INVITE-1" to rate200)), read(), rules - "parsePayProfileDocument")
        assertEquals(listOf(waiting, null), parse)
    }
}
