package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/*
 * The Manage Users pay-rate notice's inputs (parity A55) with a stand-in engine. The canned answers only echo or name
 * what they were given; who is listed is whatever `organizationUsersMissingPayRate` is canned to answer, so these tests check
 * what Kotlin sends and how it reads the answer, never the rule. The real rule runs on the emulator (core/rulebook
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

private val samProfile = obj("subjectId" to s("inv-sam"), "fields" to obj("payBasis" to s("day"), "dayRate" to JsonPrimitive(0)))

private fun rules(missing: List<String>): Map<String, (JsonArray) -> JsonElement> = mapOf(
    "organizationUsersMissingPayRate" to { _ -> JsonArray(missing.map(::s)) },
    "PAY_RATE_REQUIRED_MESSAGE" to { _ -> s(MESSAGE) },
    "ownCompanyIsAnother" to { a -> a[0].jsonObject.let { JsonPrimitive((it["homeOrganizationId"] ?: JsonNull) !in listOf(JsonNull, it["organizationId"])) } },
    "personPayProfileIds" to { a -> JsonArray(listOf(a[0].jsonObject.getValue("id"))) },
    "personPayProfile" to { a -> a[1].jsonArray.firstOrNull { it.jsonObject["subjectId"] == a[0].jsonObject["id"] } ?: JsonNull },
    // In the real shape for somebody of another company: only what this company's profile says.
    "payEditorStartingValues" to { a -> obj("employmentType" to ((a[1] as? JsonObject)?.getValue("fields")?.jsonObject?.get("employmentType") ?: JsonNull)) },
    "employmentTypeNotChosen" to { a -> JsonPrimitive((a[0].jsonObject["employmentType"] ?: JsonNull) == JsonNull) },
)

class PayRateNoticeBuilderTest {
    /** Ada, signed in to org1. */
    private fun ada(document: JsonObject = obj("organizationId" to s("org1"))) =
        Session("ada", "ada@x.test", "org1", "Acme", ZONE, "admin", obj("id" to s("ada")), document)

    private suspend fun notice(engine: PayRateCanned, profiles: RosterPayProfiles, active: List<JsonObject> = listOf(sam, pia), session: Session = ada()) =
        PayRateNoticeBuilder(engine, session).notice(active, profiles)

    private fun asked(privatePay: Boolean, roster: List<JsonObject>, profiles: List<JsonObject> = emptyList(), otherCompanyPayRead: Boolean = privatePay) = JsonArray(listOf(obj(
        "organizationId" to s("org1"), "privatePay" to JsonPrimitive(privatePay), "roster" to JsonArray(roster), "payProfiles" to JsonArray(profiles),
        "otherCompanyPayRead" to JsonPrimitive(otherCompanyPayRead),
    )))

    @Test fun withPrivatePayOffTheListedRowsGoInAsRead() = runTest {
        val engine = PayRateCanned(rules(listOf("sam")))
        assertEquals(PayRateNotice.Shown(listOf(sam), MESSAGE), notice(engine, RosterPayProfiles.Off))
        assertEquals(asked(privatePay = false, roster = listOf(sam, pia)), engine.argsOf("organizationUsersMissingPayRate"))
    }

    /** This company's pay records go beside the rows: the rule lays Sam's, kept under his invite id, over him itself. */
    @Test fun withPrivatePayOnTheRecordsGoInBesideTheRows() = runTest {
        val engine = PayRateCanned(rules(listOf("sam")))
        assertEquals(PayRateNotice.Shown(listOf(sam), MESSAGE), notice(engine, RosterPayProfiles.Read(mapOf("inv-sam" to samProfile))))
        assertEquals(asked(privatePay = true, roster = listOf(sam, pia), profiles = listOf(samProfile)), engine.argsOf("organizationUsersMissingPayRate"))
        // Switched on with nobody's record there yet is still on.
        notice(engine, RosterPayProfiles.Read(emptyMap()))
        assertEquals(asked(privatePay = true, roster = listOf(sam, pia)), engine.argsOf("organizationUsersMissingPayRate"))
    }

    /** Ada's own company is org2 (P811): her row has the open one, so the rule is told hers from the session. */
    @Test fun theSignedInPersonIsSentWithTheirOwnCompany() = runTest {
        val row = obj("id" to s("ada"), "organizationId" to s("org1"))
        val engine = PayRateCanned(rules(listOf("ada")))
        val session = ada(obj("organizationId" to s("org1"), "homeOrganizationId" to s("org2")))
        assertEquals("the row on the notice stays the list's", PayRateNotice.Shown(listOf(row), MESSAGE, typeNotSet = true), notice(engine, RosterPayProfiles.Off, listOf(row, sam), session))
        assertEquals(asked(privatePay = false, roster = listOf(JsonObject(row + ("organizationId" to s("org2"))), sam)), engine.argsOf("organizationUsersMissingPayRate"))
    }

    /** Vi's own company is org2; this one pays her from its own profile, private pay on or off (1.189.0). */
    private val vi = obj("id" to s("vi"), "organizationId" to s("org2"), "employmentType" to s("self_employed"), "dayRate" to JsonPrimitive(200))
    private fun viHere(vararg fields: Pair<String, JsonElement>) = obj("subjectId" to s("vi"), "fields" to obj(*fields))

    @Test fun anotherCompanysPeopleAreListedOnlyOnceTheirPayHereIsReallyRead() = runTest {
        val engine = PayRateCanned(rules(listOf("vi")))
        val record = viHere("employmentType" to s("self_employed"))
        suspend fun visitors(pay: VisitorsPay) = PayRateNoticeBuilder(engine, ada()).notice(listOf(sam, vi), RosterPayProfiles.Off, pay)
        visitors(VisitorsPay.Known(mapOf("vi" to record), read = true))
        assertEquals(asked(privatePay = false, listOf(sam, vi), listOf(record), otherCompanyPayRead = true), engine.argsOf("organizationUsersMissingPayRate"))
        // Offline, refused or failed: what the phone holds is not said to be all there is.
        visitors(VisitorsPay.Known(mapOf("vi" to record), read = false))
        assertEquals(asked(privatePay = false, listOf(sam, vi), otherCompanyPayRead = false), engine.argsOf("organizationUsersMissingPayRate"))
        assertEquals(PayRateNotice.Loading, visitors(VisitorsPay.Loading))
        assertEquals(PayRateNotice.RulesUnavailable, visitors(VisitorsPay.RulesUnavailable))
    }

    /** "1 person needs a pay rate", not "1 self-employed person", while nobody has chosen the type of one of them here. */
    @Test fun somebodyWhoseTypeNobodyHasChosenHereIsNotCalledSelfEmployed() = runTest {
        suspend fun typeNotSet(listed: String, vararg fields: Pair<String, JsonElement>) = (PayRateNoticeBuilder(PayRateCanned(rules(listOf(listed))), ada())
            .notice(listOf(sam, vi), RosterPayProfiles.Off, VisitorsPay.Known(mapOf("vi" to viHere(*fields)), read = true)) as PayRateNotice.Shown).typeNotSet
        assertEquals(true, typeNotSet("vi"))
        assertEquals(false, typeNotSet("vi", "employmentType" to s("self_employed")))
        assertEquals("only of those listed", false, typeNotSet("sam"))
        for (gone in listOf("ownCompanyIsAnother", "personPayProfileIds", "personPayProfile", "payEditorStartingValues", "employmentTypeNotChosen")) {
            assertEquals(gone, PayRateNotice.RulesUnavailable, PayRateNoticeBuilder(PayRateCanned(rules(listOf("vi")) - gone), ada()).notice(listOf(vi), RosterPayProfiles.Off, VisitorsPay.Known(emptyMap(), read = true)))
        }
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
        for (waiting in listOf(RosterPayProfiles.Loading, RosterPayProfiles.SwitchLoading)) assertEquals(PayRateNotice.Loading, notice(engine, waiting))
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
        for (gone in listOf("organizationUsersMissingPayRate", "PAY_RATE_REQUIRED_MESSAGE")) {
            assertEquals(gone, PayRateNotice.RulesUnavailable, notice(PayRateCanned(rules(listOf("sam")) - gone), read))
        }
        assertEquals(PayRateNotice.RulesUnavailable, notice(PayRateCanned(rules(listOf("sam")) - "organizationUsersMissingPayRate"), RosterPayProfiles.Off))
        // An answer that is not a list of ids is no answer.
        val odd = rules(listOf("sam")) + ("organizationUsersMissingPayRate" to { _: JsonArray -> obj("ids" to JsonArray(listOf(s("sam")))) })
        assertEquals(PayRateNotice.RulesUnavailable, notice(PayRateCanned(odd), RosterPayProfiles.Off))
    }
}
