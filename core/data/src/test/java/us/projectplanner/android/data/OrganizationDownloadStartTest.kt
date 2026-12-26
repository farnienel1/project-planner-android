package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Known issue #97 a: where the session's booking download starts ([OrganizationData.downloadStart]) when the rulebook
 * gives no answer for moving it back to a day a screen needs. The earlier download stays (as iOS
 * `noteScheduleNeedsDate`), [OrganizationData.downloadStartUnanswered] says so, and
 * [OrganizationData.retryDownloadStart] asks again. Plumbing only: the rulebook's answers are canned in the shapes the
 * packed rulebook gives (`bookingLoadStart`'s own rule is checked on the emulator by `ReadPlanEngineTest` and
 * `MyProfileFiguresWeekTest` (core:data)). The canned zone is UTC, so a day starts at its UTC midnight.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OrganizationDownloadStartTest {
    private val now = Instant.parse("2026-12-09T09:00:41Z").toEpochMilli()
    private val session = Session("u1", "ann@test.example", "org-1", "TEST", "UTC", "operative", JsonObject(emptyMap()), JsonObject(emptyMap()))

    private fun dayStart(key: String) = LocalDate.parse(key).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    /** Day keys, day starts and `bookingLoadStart` canned; [missing] functions answer nothing. */
    private class DayEngine(private val monday: String?) : RulebookEngine {
        val missing = mutableSetOf<String>()
        val asked = mutableMapOf<String, Int>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            asked[c.function] = (asked[c.function] ?: 0) + 1
            if (c.function in missing) return@map RuleAnswer.NoAnswer("turned off: ${c.function}")
            val first = c.args.getOrNull(0)
            val answer: JsonElement? = when (c.function) {
                "dayKeyInOrganizationZone" -> JsonPrimitive((first as JsonPrimitive).content.take(10))
                "addCalendarDayKeys" -> JsonPrimitive(LocalDate.parse((first as JsonPrimitive).content).plusDays((c.args[1] as JsonPrimitive).content.toLong()).toString())
                "organizationWeekDayKeys" -> monday?.let { JsonObject(mapOf("startDayKey" to JsonPrimitive(it))) }
                "organizationDayStartMs" -> JsonPrimitive(LocalDate.parse((first as JsonPrimitive).content).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
                // The packed rule's shape: restart earlier when a needed day is before what is loaded.
                "bookingLoadStart" -> {
                    val ask = first as JsonObject
                    // Its full history answer, whatever is loaded (node, 1.145.0).
                    if ("fullHistory" in ask) return@map RuleAnswer.Value(JsonObject(mapOf("startDayKey" to JsonNull, "reload" to JsonPrimitive(false))))
                    val loaded = (ask["loadedFromDayKey"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    val earliest = (ask["neededDayKeys"] as JsonArray).map { (it as JsonPrimitive).content }.min()
                    val reload = loaded != null && earliest < loaded
                    JsonObject(mapOf(
                        "startDayKey" to JsonPrimitive(if (loaded == null || reload) earliest else loaded),
                        "reload" to JsonPrimitive(reload),
                    ))
                }
                else -> null
            }
            answer?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("not canned: ${c.function}")
        }
    }

    private object NoListener : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    /** [monday]: `organizationWeekDayKeys`' first day; null gives no answer for the week, so the start is today. */
    private inner class Rig(scope: TestScope, monday: String? = null) {
        val engine = DayEngine(monday)
        val needed = MutableStateFlow<List<String>>(emptyList())
        val org = OrganizationData(engine, NoListener, session, flowOf(null), needed, scope.backgroundScope, nowMs = { now })
        val starts = mutableListOf<DownloadStart>()

        init {
            scope.backgroundScope.launch { org.downloadStart.collect { starts += it } }
        }
    }

    @Test fun noAnswerForAMoveBackKeepsTheDownloadSaysSoAndTryAgainMovesIt() = runTest {
        val r = Rig(this)
        runCurrent()
        assertEquals("from today", DownloadStart.From(dayStart("2026-12-09")), r.starts.last())
        assertFalse(r.org.downloadStartUnanswered.value)

        r.engine.missing += "bookingLoadStart"
        r.needed.value = listOf("2026-12-07")
        runCurrent()
        assertEquals("the earlier download stays, as on iOS", DownloadStart.From(dayStart("2026-12-09")), r.starts.last())
        assertTrue("a screen waiting for Monday can say so", r.org.downloadStartUnanswered.value)

        r.engine.missing.clear()
        r.org.retryDownloadStart()
        runCurrent()
        assertEquals("try again moves it back", DownloadStart.From(dayStart("2026-12-07")), r.starts.last())
        assertFalse(r.org.downloadStartUnanswered.value)
    }

    @Test fun noAnswerForTheNewStartsMomentIsTheSame() = runTest {
        val r = Rig(this)
        runCurrent()
        r.engine.missing += "organizationDayStartMs"
        r.needed.value = listOf("2026-12-07")
        runCurrent()
        assertEquals(DownloadStart.From(dayStart("2026-12-09")), r.starts.last())
        assertTrue(r.org.downloadStartUnanswered.value)

        r.engine.missing.clear()
        r.org.retryDownloadStart()
        runCurrent()
        assertEquals(DownloadStart.From(dayStart("2026-12-07")), r.starts.last())
        assertFalse(r.org.downloadStartUnanswered.value)
    }

    @Test fun tryAgainWithNothingToMoveChangesNothing() = runTest {
        val r = Rig(this)
        runCurrent()
        val emitted = r.starts.size
        val asked = r.engine.asked.getValue("bookingLoadStart")
        r.org.retryDownloadStart()
        runCurrent()
        assertEquals("the rulebook is asked again", asked + 1, r.engine.asked.getValue("bookingLoadStart"))
        assertEquals("no new download", emitted, r.starts.size)
        assertFalse(r.org.downloadStartUnanswered.value)
    }

    @Test fun noAnswerBeforeAnyDownloadIsStillRulesUnavailableAndTryAgainStartsIt() = runTest {
        val r = Rig(this)
        r.engine.missing += "bookingLoadStart"
        runCurrent()
        assertEquals(DownloadStart.RulesUnavailable, r.starts.last())
        assertFalse("not started: the lists themselves say so", r.org.downloadStartUnanswered.value)

        r.engine.missing.clear()
        r.org.retryDownloadStart()
        runCurrent()
        assertEquals(DownloadStart.From(dayStart("2026-12-09")), r.starts.last())
    }

    /**
     * Known issue #97 (6). iOS `launchScheduleLowerBound` puts this week's Monday to `bookingLoadStart` at launch. Fails
     * without the fix: the download started today, and My Profile's hours waited for a second one from Monday.
     */
    @Test fun theFirstDownloadStartsAtTheWeeksMondaySoTheProfileCardNeedsNoSecondOne() = runTest {
        val r = Rig(this, monday = "2026-12-07")
        runCurrent()
        assertEquals(listOf(DownloadStart.Loading, DownloadStart.From(dayStart("2026-12-07"))), r.starts)
        r.needed.value = listOf("2026-12-07")
        runCurrent()
        assertEquals("My Profile asks for nothing new", 2, r.starts.size)
        r.needed.value = listOf("2026-12-01")
        runCurrent()
        assertEquals("a page that looks further back still moves it", DownloadStart.From(dayStart("2026-12-01")), r.starts.last())
    }

    /** RULEBOOK §1 "history screens ask for the full archive" (a job's Active users). */
    @Test fun aHistoryScreenRestartsTheDownloadWholeOnceAndItStaysWhole() = runTest {
        val r = Rig(this)
        runCurrent()
        assertEquals(DownloadStart.From(dayStart("2026-12-09")), r.starts.last())

        r.org.needWholeBookingHistory()
        runCurrent()
        assertEquals("the whole collection", DownloadStart.From(null), r.starts.last())
        val emitted = r.starts.size
        r.org.needWholeBookingHistory()
        r.needed.value = listOf("2026-12-07")
        runCurrent()
        assertEquals("already whole: no second download", emitted, r.starts.size)
        assertFalse(r.org.downloadStartUnanswered.value)
    }

    @Test fun noAnswerForTheWholeHistoryKeepsTheDownloadAndOpeningThePageAgainAsksAgain() = runTest {
        val r = Rig(this)
        runCurrent()
        r.engine.missing += "bookingLoadStart"
        r.org.needWholeBookingHistory()
        runCurrent()
        assertEquals(DownloadStart.From(dayStart("2026-12-09")), r.starts.last())
        assertTrue(r.org.downloadStartUnanswered.value)

        r.engine.missing.clear()
        r.org.needWholeBookingHistory()
        runCurrent()
        assertEquals(DownloadStart.From(null), r.starts.last())
        assertFalse(r.org.downloadStartUnanswered.value)
    }
}
