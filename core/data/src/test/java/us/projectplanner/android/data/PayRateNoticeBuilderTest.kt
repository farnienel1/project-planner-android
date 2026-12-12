package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument

/*
 * The Manage Users pay-rate notice's inputs (parity A55) with a stand-in engine. The canned answers only echo or name
 * what they were given; who is listed is whatever `usersMissingPayRate` is canned to answer, so these tests check what
 * Kotlin sends and how it reads the answer, never the rule. The real rule runs on the emulator (core/rulebook
 * PeopleRulesTest.selfEmployedPeopleWithNoRateAreListed, core/data PeopleDataTest).
 */

private fun s(v: String) = JsonPrimitive(v)
private fun obj(vararg pairs: Pair<String, JsonElement>) = JsonObject(pairs.toMap())

/** Answers by function name; a name it does not know gets no answer. Records each call's arguments. */
private class PayRateCanned(val answers: Map<String, (JsonArray) -> JsonElement>) : RulebookEngine {
    val calls = mutableListOf<Pair<String, JsonArray>>()
    override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
    override suspend fun start() = Unit
    override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = one(function, args)
    override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { one(it.function, it.args) }
    private fun one(function: String, args: JsonArray): RuleAnswer {
        calls += function to args
        return answers[function]?.let { RuleAnswer.Value(it(args)) } ?: RuleAnswer.NoAnswer("not canned")
    }
    fun argsOf(function: String) = calls.last { it.first == function }.second
    fun named(function: String) = calls.count { it.first == function }
}

private const val MESSAGE = "Set a day rate or hourly rate — self-employed people are paid from it."
private const val ZONE = "Europe/London"

/** Parsed users rows (`parseUserDocument`) as the lists hold them. Sam's pay is on his profile, filed under his invite id. */
private val sam = obj("id" to s("sam"), "email" to s("sam@x.test"), "displayName" to s("Sam Self"), "formerUserIds" to JsonArray(listOf(s("inv-sam"))), "employmentType" to s("self_employed"))
private val pia = obj("id" to s("pia"), "email" to s("pia@x.test"), "displayName" to s("Pia Paye"), "formerUserIds" to JsonArray(emptyList()), "employmentType" to s("paye"))

private val samStored = StoredDocument("sam", obj("firstName" to s("Sam"), "employmentType" to s("self_employed")))
private val piaStored = StoredDocument("pia", obj("firstName" to s("Pia"), "employmentType" to s("paye")))

private val samProfile = obj("subjectId" to s("inv-sam"), "fields" to obj("payBasis" to s("day"), "dayRate" to JsonPrimitive(0)))

private fun rules(missing: List<String>): Map<String, (JsonArray) -> JsonElement> = mapOf(
    "overlayPayProfile" to { a -> if (a[1] is JsonObject) JsonObject(a[0].jsonObject + a[1].jsonObject["fields"]!!.jsonObject) else a[0] },
    "parseUserDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0]) + ("read" to JsonPrimitive(true))) },
    "usersMissingPayRate" to { _ -> JsonArray(missing.map(::s)) },
    "PAY_RATE_REQUIRED_MESSAGE" to { _ -> s(MESSAGE) },
)

class PayRateNoticeBuilderTest {
    private val leave = obj("daysPerYear" to JsonPrimitive(28))

    private suspend fun notice(engine: PayRateCanned, profiles: RosterPayProfiles, active: List<JsonObject> = listOf(sam, pia), stored: List<StoredDocument> = listOf(samStored, piaStored)) =
        PayRateNoticeBuilder(engine, ZONE).notice(active, stored, profiles, leave)

    @Test fun withPrivatePayOffTheListedRowsGoInAsRead() = runTest {
        val engine = PayRateCanned(rules(listOf("sam")))
        assertEquals(PayRateNotice.Shown(listOf(sam), MESSAGE), notice(engine, RosterPayProfiles.Off))
        assertEquals(JsonArray(listOf(JsonArray(listOf(sam, pia)))), engine.argsOf("usersMissingPayRate"))
        // Nothing is laid over or read again: the users documents hold the pay.
        assertEquals(0, engine.named("overlayPayProfile"))
        assertEquals(0, engine.named("parseUserDocument"))
    }

    @Test fun withPrivatePayOnEachStoredDocumentGetsItsProfileThenIsReadBack() = runTest {
        val engine = PayRateCanned(rules(listOf("sam")))
        val read = RosterPayProfiles.Read(mapOf("inv-sam" to samProfile))
        assertEquals(PayRateNotice.Shown(listOf(sam), MESSAGE), notice(engine, read))
        // Sam's profile is found under his former id; Pia has none (JSON null, so the stored document stays).
        val overlays = engine.calls.filter { it.first == "overlayPayProfile" }.map { it.second }
        assertEquals(listOf(JsonArray(listOf(samStored.data, samProfile)), JsonArray(listOf(piaStored.data, JsonNull))), overlays)
        // Read back by the users reader with the organisation's leave defaults and zone, as the roster reader does.
        val parsed = engine.calls.filter { it.first == "parseUserDocument" }.map { it.second }
        assertEquals(
            listOf(
                JsonArray(listOf(s("sam"), JsonObject(samStored.data + mapOf("payBasis" to s("day"), "dayRate" to JsonPrimitive(0))), obj("timeZone" to s(ZONE), "annualLeaveDefaults" to leave))),
                JsonArray(listOf(s("pia"), piaStored.data, obj("timeZone" to s(ZONE), "annualLeaveDefaults" to leave))),
            ),
            parsed,
        )
        val roster = (engine.argsOf("usersMissingPayRate")[0] as JsonArray).map { it.jsonObject }
        assertEquals(listOf("sam", "pia"), roster.map { (it["id"] as JsonPrimitive).content })
        assertEquals(JsonPrimitive(0), roster[0]["dayRate"])
    }

    @Test fun theNamesFollowTheListOrderAndOnlyListedPeopleShow() = runTest {
        // The rulebook answers ids; a trimmed id that is nobody on the list is not shown.
        val engine = PayRateCanned(rules(listOf("pia", "sam", "ghost-elsewhere")))
        assertEquals(PayRateNotice.Shown(listOf(sam, pia), MESSAGE), notice(engine, RosterPayProfiles.Off))
        assertEquals(PayRateNotice.Hidden, notice(PayRateCanned(rules(listOf("ghost-elsewhere"))), RosterPayProfiles.Off))
    }

    @Test fun nobodyMissingIsNoNoticeAndTheMessageIsNotAsked() = runTest {
        val engine = PayRateCanned(rules(emptyList()))
        assertEquals(PayRateNotice.Hidden, notice(engine, RosterPayProfiles.Off))
        assertEquals(0, engine.named("PAY_RATE_REQUIRED_MESSAGE"))
    }

    @Test fun nobodyActiveAsksNothing() = runTest {
        val engine = PayRateCanned(rules(listOf("sam")))
        assertEquals(PayRateNotice.Hidden, notice(engine, RosterPayProfiles.Off, active = emptyList()))
        assertEquals(PayRateNotice.Hidden, notice(engine, RosterPayProfiles.Read(emptyMap()), active = emptyList()))
        assertTrue(engine.calls.isEmpty())
    }

    @Test fun untilThePayIsKnownNothingIsListed() = runTest {
        val engine = PayRateCanned(rules(listOf("sam")))
        assertEquals(PayRateNotice.Loading, notice(engine, RosterPayProfiles.Loading))
        // A stored document the users reader already has, but the stored listener not yet: wait, never read as no rate.
        assertEquals(PayRateNotice.Loading, notice(engine, RosterPayProfiles.Read(emptyMap()), stored = listOf(piaStored)))
        assertTrue(engine.calls.isEmpty())
    }

    @Test fun profilesThatCouldNotBeReadHideTheNotice() = runTest {
        // Unlike iOS (which drops only the failed people in Swift), nobody is listed: a stripped users document is
        // never read as "no rate".
        val engine = PayRateCanned(rules(listOf("sam")))
        assertEquals(PayRateNotice.Hidden, notice(engine, RosterPayProfiles.Unavailable(offline = true)))
        assertEquals(PayRateNotice.Hidden, notice(engine, RosterPayProfiles.Unavailable(offline = false)))
        assertTrue(engine.calls.isEmpty())
    }

    @Test fun noAnswerAnywhereIsRulesUnavailable() = runTest {
        assertEquals(PayRateNotice.RulesUnavailable, notice(PayRateCanned(rules(listOf("sam"))), RosterPayProfiles.RulesUnavailable))
        val read = RosterPayProfiles.Read(mapOf("inv-sam" to samProfile))
        for (gone in listOf("overlayPayProfile", "parseUserDocument", "usersMissingPayRate", "PAY_RATE_REQUIRED_MESSAGE")) {
            assertEquals(gone, PayRateNotice.RulesUnavailable, notice(PayRateCanned(rules(listOf("sam")) - gone), read))
        }
        assertEquals(PayRateNotice.RulesUnavailable, notice(PayRateCanned(rules(listOf("sam")) - "usersMissingPayRate"), RosterPayProfiles.Off))
        // An answer that is not a list of ids is no answer.
        val odd = rules(listOf("sam")) + ("usersMissingPayRate" to { _: JsonArray -> obj("ids" to JsonArray(listOf(s("sam")))) })
        assertEquals(PayRateNotice.RulesUnavailable, notice(PayRateCanned(odd), RosterPayProfiles.Off))
    }
}
