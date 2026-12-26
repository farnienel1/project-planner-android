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
        *otherCompanyAnswers,
        "personPayProfileIds" to { a -> JsonArray(listOf(a[0].jsonObject.getValue("id")) + a[0].jsonObject.getValue("formerUserIds").jsonArray) },
        "personPayProfile" to { a ->
            val ids = listOf("U-1", "INVITE-1", "INVITE-2")
            ids.firstNotNullOfOrNull { id -> a[1].jsonArray.firstOrNull { it.jsonObject["subjectId"]?.jsonPrimitive?.content == id } } ?: JsonNull
        },
        "payProfilePath" to { a -> JsonPrimitive("organizations/${a[0].jsonPrimitive.content}/payProfiles/${a[1].jsonPrimitive.content}") },
        "parsePayProfileDocument" to { a -> JsonObject(mapOf("subjectId" to a[0], "fields" to a[1])) },
    )

    /**
     * Pay profile documents by id, as `FirestorePlannedListener` gives them: [refused] and [failed] ids fail (also "from
     * cache"), but one refused and asked for as an old login's is "none stored"; [cached] ids come only from the phone.
     * Anything else is not stored. [asOldLogin]: the ids asked for that way.
     */
    private class Profiles(
        val stored: Map<String, JsonObject> = emptyMap(), val refused: Set<String> = emptySet(), val cached: Set<String> = emptySet(), val failed: Set<String> = emptySet(),
    ) : PlannedListener {
        val read = mutableListOf<String>()
        val asOldLogin = mutableListOf<String>()
        override fun listenOldLoginDocument(path: String): Flow<PlannedRows> {
            val id = path.removePrefix("organizations/org1/payProfiles/")
            asOldLogin += id
            if (id !in refused) return listenDocument(path)
            read += id
            return flowOf(PlannedRows(emptyList(), fromCache = false, failedSources = 0))
        }
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = error("not read")
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = error("not read")
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = error("not read")
        override fun listenDocument(path: String): Flow<PlannedRows> {
            val id = path.removePrefix("organizations/org1/payProfiles/")
            read += id
            if (id in refused || id in failed) return flowOf(PlannedRows(emptyList(), fromCache = true, failedSources = 1, refused = id in refused))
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

    /**
     * Mia manages this person, so their pay was asked for among other people's ([RosterPayProfiles.Read.answered]). The server
     * answered that nothing is stored under the id they have now: only the ids from before are looked at. Not answered for,
     * refused or never asked for, it is asked for alone, and a refusal is never "no pay".
     */
    @Test fun whatTheRostersReadDidNotAnswerForIsNeverNoPay() = runTest {
        val here = Profiles(mapOf("INVITE-1" to rate200))
        assertEquals(listOf(waiting, OwnPay(profile("INVITE-1", 200), loaded = true)), pay(here, RosterPayProfiles.Read(emptyMap(), answered = setOf("M-1", "U-1"))))
        assertEquals("answered already", listOf("INVITE-1", "INVITE-2"), here.read)
        for (answered in listOf(setOf("M-1"), emptySet()))
            assertEquals(listOf(waiting, OwnPay(null, loaded = false, refused = true)), pay(Profiles(refused = setOf("U-1")), RosterPayProfiles.Read(emptyMap(), answered)))
    }

    /** As web's `payStripReady.test.ts`: a former id the security rules refuse has no profile, and the next one counts. */
    @Test fun aRefusedFormerIdHasNoProfile() = runTest {
        assertEquals(listOf(waiting, OwnPay(null, loaded = true)), pay(Profiles(refused = setOf("INVITE-1")), read()))
        assertEquals(listOf(waiting, OwnPay(null, loaded = true)), pay(Profiles(refused = setOf("INVITE-1", "INVITE-2")), read()))
        assertEquals(listOf(waiting, OwnPay(profile("INVITE-2", 200), loaded = true)), pay(Profiles(mapOf("INVITE-2" to rate200), refused = setOf("INVITE-1")), read()))
        assertEquals(listOf(waiting, OwnPay(profile("INVITE-1", 200), loaded = true)), pay(Profiles(mapOf("INVITE-1" to rate200), refused = setOf("INVITE-2")), read()))
    }

    /** Only their old logins are asked for as such: a refusal there is an answer and is not asked for again (#731). */
    @Test fun oldLoginsAreAskedForAsOldLogins() = runTest {
        val listener = Profiles(refused = setOf("INVITE-1"))
        pay(listener, read())
        assertEquals(listOf("INVITE-1", "INVITE-2"), listener.asOldLogin)
    }

    /** A former id whose read failed is not refused: pay may be there (web `readOwnPayProfile`: `failed`). */
    @Test fun aFormerIdThatFailedIsNotLoaded() = runTest {
        assertEquals(listOf(waiting), pay(Profiles(failed = setOf("INVITE-1")), read()))
        assertEquals(listOf(waiting), pay(Profiles(mapOf("INVITE-2" to rate200), failed = setOf("INVITE-1")), read()))
    }

    /** Their own id refused, or any id only the phone answered for: pay may be there, so it is not loaded. */
    @Test fun anOwnIdRefusedOrACachedReadIsNotLoaded() = runTest {
        val refused = OwnPay(null, loaded = false, refused = true)
        assertEquals(listOf(waiting, refused), pay(Profiles(refused = setOf("U-1")), read()))
        assertEquals(listOf(waiting, refused), pay(Profiles(mapOf("INVITE-1" to rate200), refused = setOf("U-1")), read()))
        assertEquals(listOf(waiting), pay(Profiles(mapOf("INVITE-1" to rate200), cached = setOf("INVITE-1")), read()))
        assertEquals(listOf(waiting), pay(Profiles(mapOf("INVITE-2" to rate200), cached = setOf("INVITE-1")), read()))
        assertEquals(listOf(waiting), pay(Profiles(cached = setOf("INVITE-1", "INVITE-2")), read()))
    }

    /** RULEBOOK §8 (1.189.0): refused and failed are kept apart, since a page shows nothing of the one and says the other could not be read. */
    @Test fun anOwnIdThatFailedIsNotTakenForRefused() = runTest {
        assertEquals(listOf(waiting, OwnPay(null, loaded = false, failed = true)), pay(Profiles(failed = setOf("U-1")), read()))
        assertEquals(listOf(waiting, OwnPay(null, loaded = false, failed = true)), pay(Profiles(mapOf("INVITE-1" to rate200), failed = setOf("U-1")), read()))
    }

    /** The switch off: this company keeps only the pay of people from another company on a profile ([RosterPayProfiles.Read.kept]). */
    @Test fun withPrivatePayOffOnlySomebodyOfAnotherCompanyHasAProfile() = runTest {
        fun roster(kept: Set<String>, waiting: Boolean = false, answered: Set<String> = kept) = RosterPayProfiles.Read(emptyMap(), answered, kept, waiting)
        val listener = Profiles(mapOf("U-1" to rate200))
        assertEquals("their pay is on their users document", listOf(OwnPay(null, loaded = true)), pay(listener, roster(setOf("V-1"))))
        assertEquals("the server may still answer", listOf(waiting), pay(listener, roster(setOf("U-1"), waiting = true, answered = emptySet())))
        assertTrue(listener.read.isEmpty())
        assertEquals("none stored here", listOf(waiting, OwnPay(null, loaded = true)), pay(Profiles(), roster(setOf("U-1"))))
        assertEquals("refused", listOf(waiting, OwnPay(null, loaded = false, refused = true)), pay(Profiles(refused = setOf("U-1")), roster(setOf("U-1"), answered = emptySet())))
    }

    @Test fun noProfileAnywhereIsLoadedOnceTheServerSaysSo() = runTest {
        assertEquals(listOf(waiting, OwnPay(null, loaded = true)), pay(Profiles(), read()))
    }

    @Test fun theRostersOwnStateDecidesFirst() = runTest {
        val listener = Profiles(mapOf("U-1" to rate200))
        assertEquals("private pay is off: the pay is on the person", listOf(OwnPay(null, loaded = true)), pay(listener, RosterPayProfiles.Off))
        assertEquals(listOf(waiting), pay(listener, RosterPayProfiles.Loading))
        assertEquals(listOf(waiting), pay(listener, RosterPayProfiles.SwitchLoading))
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
