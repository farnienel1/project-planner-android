package us.projectplanner.android.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.LeaveTeamRow
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text

/**
 * The Team page's rows and balances (parity A62): the right records go to the rulebook, its answers are matched to the
 * right people, and a figure is never made up for somebody whose records are missing. The engine is canned; the real
 * answers are checked on the emulator (`LeaveTeamBalanceRulesTest`, `LeaveDisplayRulesTest`).
 */
class TeamLeaveTest {
    private class Canned(val answers: Map<String, (JsonArray) -> JsonElement?>) : RulebookEngine {
        val asked = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            asked += c.function to c.args
            answers[c.function]?.invoke(c.args)?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("canned: ${c.function}")
        }
    }

    private fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) -> k to when (v) {
        null -> JsonNull
        is JsonElement -> v
        is Number -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        else -> JsonPrimitive(v.toString())
    } })

    private fun JsonArray.input() = this[0] as JsonObject

    private val ollie = obj("id" to "ollie", "email" to "o@x.test")
    private val bob = obj("id" to "bob", "formerUserIds" to JsonArray(listOf(JsonPrimitive("bob-invite"), JsonPrimitive(" "))))
    private val catalogue = obj("id" to "op-9", "name" to "Cat Coe")

    private fun rowNamed(name: String) = obj("displayName" to name, "subtitle" to "", "tradeLabel" to "General", "firstNameSort" to name, "surnameSort" to "")

    /** An account goes with the `operatives` row the rulebook says is theirs; a person with no account is their own row. */
    @Test fun eachPersonsRowIsAskedWithTheirOwnRecords() = runTest {
        val engine = Canned(mapOf(
            "leaveOperativeRowIdForAccount" to { a -> if ((a.input()["account"] as JsonObject).text("id") == "ollie") JsonPrimitive("op-1") else JsonNull },
            "annualLeaveTeamPersonRow" to { a -> rowNamed(listOf("user", "operative").joinToString("+") { (a.input()[it] as? JsonObject)?.text("id") ?: "none" }) },
        ))
        val rows = TeamLeave.rows(engine, listOf(ollie, catalogue, bob), listOf(ollie, bob), listOf(obj("id" to "op-1"), catalogue))!!
        assertEquals(listOf("ollie" to "ollie+op-1", "op-9" to "none+op-9", "bob" to "bob+none"), rows.map { it.id to it.row.displayName })
        assertNull(TeamLeave.rows(Canned(emptyMap()), listOf(ollie), listOf(ollie), emptyList()))
    }

    /** Only people with an account have a balance; adjustments are read only where the rulebook allows it. */
    @Test fun whoseRecordsAreRead() = runTest {
        val engine = Canned(mapOf(
            "canViewAnnualLeaveAdjustments" to { a -> JsonPrimitive((a[1] as JsonObject).text("id") == "ollie") },
            "personPayProfileIds" to { a -> JsonArray(listOfNotNull(a.input()["id"], JsonPrimitive("bob-invite").takeIf { "formerUserIds" in a.input() })) },
        ))
        assertEquals(
            listOf(TeamBalanceSubject("ollie", listOf("ollie"), "ollie"), TeamBalanceSubject("bob", listOf("bob", "bob-invite"), null)),
            TeamLeave.subjects(engine, obj("id" to "mia"), listOf(ollie, catalogue, bob), listOf(ollie, bob)),
        )
    }

    private val subjects = listOf("ollie", "bob", "amy").map { TeamBalanceSubject(it, listOf(it), it) }
    private val base = mapOf<String, JsonElement>("onDayKey" to JsonPrimitive("2026-12-08"))
    private val noRows = LeaveAdjustments.Rows(emptyList(), failed = false)

    private fun balance(remaining: Double?, taken: Double, allowance: Double = 25.0) = obj(
        "hasAllowance" to (remaining != null), "remaining" to (remaining ?: 0.0), "taken" to taken, "usedThisYear" to taken + 1,
        "allowanceBeforeAdjustments" to 25.0, "allowance" to if (remaining != null) allowance else 0.0,
    )

    private fun balancesEngine(answers: List<JsonObject>): Canned {
        val next = answers.iterator()
        return Canned(mapOf(
            "annualLeaveBalance" to { _ -> next.next() },
            "leaveAllowanceDaysText" to { a -> JsonPrimitive("d${(a[0] as JsonPrimitive).content}") },
        ))
    }

    private suspend fun balances(
        engine: RulebookEngine,
        adjustments: List<LeaveAdjustments> = subjects.map { noRows },
        holidays: List<HolidayStatus?> = subjects.map { HolidayStatus.Loaded },
        bases: List<Map<String, JsonElement>?> = subjects.map { base },
    ) = TeamLeave.balances(engine, subjects, adjustments, bases, holidays, emptyMap(), emptyList())

    /** The row's figure is what is left, or what was taken without an allowance; the total is the rulebook's, adjustments in it (P676). */
    @Test fun theFiguresAreTheRulebooks() = runTest {
        val got = balances(balancesEngine(listOf(balance(12.5, 10.5), balance(null, 3.0), balance(-2.0, 28.0, allowance = 26.0))))!!
        assertEquals(
            mapOf(
                "ollie" to TeamPersonBalance(true, 12.5, 10.5, 25.0, "d12.5", "d25.0"),
                "bob" to TeamPersonBalance(false, null, 3.0, null, "d4.0", null),
                "amy" to TeamPersonBalance(true, -2.0, 28.0, 26.0, "d-2.0", "d26.0"),
            ),
            got.byPerson,
        )
        assertEquals(true, got.settled)
        assertEquals(false, got.missing)
    }

    /** An answer that leaves the allowance out is no answer: never worked out from the other figures. */
    @Test fun aBalanceWithNoAllowanceFigureIsNoAnswer() = runTest {
        val without = JsonObject(balance(12.5, 10.5) - "allowance")
        assertNull(balances(balancesEngine(listOf(without, balance(null, 3.0), balance(1.0, 1.0)))))
    }

    /** Never a figure while the pay record is on its way, nor without the bank holidays or the adjustments; one person's gap is theirs alone. */
    @Test fun aMissingRecordGivesNoFigure() = runTest {
        val two = listOf(balance(1.0, 1.0), balance(2.0, 2.0))
        val waiting = balances(balancesEngine(two), bases = listOf(base, null, base))!!
        assertEquals(setOf("ollie", "amy"), waiting.byPerson.keys)
        assertEquals(listOf(false, false), listOf(waiting.settled, waiting.missing))
        val loading = balances(balancesEngine(two), adjustments = listOf(noRows, LeaveAdjustments.Loading, noRows))!!
        assertEquals(listOf(false, false), listOf(loading.settled, loading.missing))
        val holidays = balances(balancesEngine(two), holidays = listOf(HolidayStatus.Loaded, HolidayStatus.Missing, HolidayStatus.Loaded))!!
        assertEquals(true, holidays.missing)
        // Held rows after a failure are out of date: no figure either.
        assertEquals(true, balances(balancesEngine(two), adjustments = listOf(noRows, LeaveAdjustments.Rows(emptyList(), failed = true), noRows))!!.missing)
    }

    /** A pay record that could not be read is the rulebook's to answer: its null is a balance with no `employment` (#30). */
    @Test fun anUnreadPayRecordStillHasItsFigures() = runTest {
        val engine = Canned(mapOf("annualLeaveEmploymentInput" to { a -> if (a.input()["payProfileRead"] == JsonPrimitive(false)) JsonNull else obj("employmentType" to "paye") }))
        val pay = listOf(LeavePayRecord.Unread, LeavePayRecord.On(null), LeavePayRecord.Loading)
        val bases = TeamLeave.bases(engine, listOf(ollie, bob, ollie), pay, obj(), "2026-12-08", "Europe/London")!!
        assertEquals(listOf(false, true, null), bases.map { it?.containsKey("employment") })
    }

    @Test fun noAnswerIsNoBalances() = runTest {
        assertNull(balances(Canned(emptyMap())))
        assertNull(balances(balancesEngine(emptyList()), adjustments = subjects.map { LeaveAdjustments.RulesUnavailable }))
    }

    private class Listener(val answer: (List<PlannedQuery>) -> Flow<PlannedRows>) : PlannedListener {
        val asked = mutableListOf<List<PlannedQuery>>()
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            asked += queries
            return answer(queries)
        }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = error("not asked")
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = error("not asked")
        override fun listenDocument(path: String): Flow<PlannedRows> = error("not asked")
    }

    private fun payEngine() = Canned(mapOf(
        "PAY_PROFILES_COLLECTION" to { _ -> JsonPrimitive("payProfiles") },
        "ANNUAL_LEAVE_ADJUSTMENTS_COLLECTION" to { _ -> JsonPrimitive("annualLeaveAdjustments") },
        "securitySwitchOn" to { _ -> JsonPrimitive(true) },
        "parsePayProfileDocument" to { a -> obj("userId" to (a[0] as JsonPrimitive).content) },
        "parseAnnualLeaveAdjustmentDocument" to { a -> JsonObject(mapOf("id" to a[0]) + (a[1] as JsonObject)) },
    ))

    private val switches = flowOf(PlatformConfigSnapshot(obj("privatePay" to true), fromCache = false, failed = false))

    /**
     * Everybody's pay record in one listener: a refusal is that person's only, and a former id's record counts, but never
     * instead of a current one that could not be read. A former id the rules refuse has none stored.
     */
    @Test fun payRecordsComeInOneListener() = runTest {
        val listener = Listener { _ ->
            flowOf(PlannedRows(listOf(StoredDocument("bob-invite", obj()), StoredDocument("fay-old", obj())), fromCache = true, failedSources = 0, sources = listOf(
                SourceAnswer.Server, SourceAnswer.Server, SourceAnswer.Server, SourceAnswer.Refused, SourceAnswer.Waiting,
                SourceAnswer.Server, SourceAnswer.Refused, SourceAnswer.Refused, SourceAnswer.Server, SourceAnswer.Server, SourceAnswer.Failed,
            )))
        }
        val records = LeavePayRecords(payEngine(), listener, "org", switches, backgroundScope, waitMs = 1_000)
        val people = listOf(listOf("ollie"), listOf("bob", "bob-invite"), listOf("amy"), listOf("dan"), listOf("eve", "eve-old"), listOf("fay", "fay-old"), listOf("gus", "gus-old"))
        val first = records.payRecords(people).first { it[0] != LeavePayRecord.Loading }
        assertEquals(LeavePayRecord.On(null), first[0])
        assertEquals("bob-invite", (first[1] as LeavePayRecord.On).profile!!.text("userId"))
        assertEquals(LeavePayRecord.Unread, first[2])
        assertEquals(LeavePayRecord.Loading, first[3])
        assertEquals("an old login's refusal: none there", LeavePayRecord.On(null), first[4])
        assertEquals("the current one was not read", LeavePayRecord.Unread, first[5])
        assertEquals("the old one failed for another reason", LeavePayRecord.Unread, first[6])
        // Still nothing after the wait: not read.
        assertEquals(LeavePayRecord.Unread, records.payRecords(people).first { it[3] != LeavePayRecord.Loading }[3])
        assertEquals(1, listener.asked.first().size)
    }

    @Test fun adjustmentsComeInOneListenerAndOnlyWhereAllowed() = runTest {
        val listener = Listener { _ ->
            flow {
                emit(PlannedRows(listOf(StoredDocument("a1", obj("userId" to "ollie"))), fromCache = true, failedSources = 1, sources = listOf(SourceAnswer.Server, SourceAnswer.Refused)))
                delay(10_000)
            }
        }
        val records = LeavePayRecords(payEngine(), listener, "org", switches, backgroundScope, waitMs = 1_000)
        val got = records.adjustmentsEach(listOf("ollie", null, "amy")).first { it[0] is LeaveAdjustments.Rows }
        assertEquals(listOf(listOf("a1"), emptyList(), emptyList()), got.map { rows -> (rows as LeaveAdjustments.Rows).rows.map { it.text("id") } })
        assertEquals(listOf(false, false, true), got.map { (it as LeaveAdjustments.Rows).failed })
        assertEquals(listOf(listOf("ollie"), listOf("amy")), listener.asked.single().map { (it as PlannedQuery.Where).values })
    }
}
