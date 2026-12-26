package us.projectplanner.android.data

import java.util.TimeZone
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * Launch checklist 6.6 for the shared "today" clock ([organizationMidnights]): Home, Daily Overview, the works lists,
 * the job page, leave, pay and Organisation settings move on to the next day at the **organisation's** midnight, asked
 * of the rulebook (`dayKeyInOrganizationZone`, `addCalendarDayKeys`, `organizationDayStartMs`; iOS
 * `OrganizationRulebookContext.dayKey` / `date(fromDayKey:)`), never at the phone's midnight. The phone's zone is set
 * to Kiritimati (UTC+14) and Pago Pago (UTC−11); the organisation is in Europe/London.
 */
class OrganizationMidnightsPhoneZoneTest {
    /** 2026-12-11T23:30:00Z: 23:30 on 11 Dec in London (GMT); 13:30 on 12 Dec in Kiritimati; 12:30 on 11 Dec in Pago Pago. */
    private val lateOn11th = 1_797_031_800_000L

    /** 2026-12-12T00:00:00Z: London's midnight starting 12 Dec (GMT in December). */
    private val londonMidnight = 1_797_033_600_000L

    /** The rulebook's answers for a London organisation at these moments (hand-checked: London is on GMT in December). */
    private class LondonDays : RulebookEngine {
        val asked = mutableListOf<String>()
        private val answers = mapOf(
            "dayKeyInOrganizationZone(2026-12-11T23:30:00Z|Europe/London)" to JsonPrimitive("2026-12-11"),
            "addCalendarDayKeys(2026-12-11|1)" to JsonPrimitive("2026-12-12"),
            "organizationDayStartMs(2026-12-12|Europe/London)" to JsonPrimitive(1_797_033_600_000L),
            "dayKeyInOrganizationZone(2026-12-12T00:00:00Z|Europe/London)" to JsonPrimitive("2026-12-12"),
            "addCalendarDayKeys(2026-12-12|1)" to JsonPrimitive("2026-12-13"),
            "organizationDayStartMs(2026-12-13|Europe/London)" to JsonPrimitive(1_797_120_000_000L),
        )
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            val key = "$function(${args.joinToString("|") { (it as JsonPrimitive).content }})"
            asked += key
            return answers[key]?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("not canned: $key")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
    }

    @Test fun todayMovesOnAtTheOrganisationsMidnightInEveryPhoneZone() {
        for (phone in listOf("Pacific/Kiritimati", "Pacific/Pago_Pago")) {
            val before = TimeZone.getDefault()
            TimeZone.setDefault(TimeZone.getTimeZone(phone))
            try {
                runTest {
                    val engine = LondonDays()
                    val start = testScheduler.currentTime
                    val ticks = organizationMidnights(engine, "Europe/London") { lateOn11th + (testScheduler.currentTime - start) }
                        .take(2).toList()
                    // Now, then London's midnight half an hour later; not Kiritimati's (10:30 later) or Pago Pago's (11:30 later).
                    assertEquals(phone, listOf(lateOn11th, londonMidnight), ticks)
                    // Every question named the organisation's zone and a UTC moment; none used the phone's zone.
                    assertEquals(
                        phone,
                        listOf(
                            "dayKeyInOrganizationZone(2026-12-11T23:30:00Z|Europe/London)",
                            "addCalendarDayKeys(2026-12-11|1)",
                            "organizationDayStartMs(2026-12-12|Europe/London)",
                        ),
                        engine.asked.take(3),
                    )
                }
            } finally {
                TimeZone.setDefault(before)
            }
        }
    }

    /** Known issue #1548: `delay` stands still while the phone sleeps; used again after midnight, today moves on within a minute. */
    @Test fun aPhoneThatSleptThroughMidnightMovesOnWithinAMinute() = runTest {
        var slept = 0L
        val ticks = mutableListOf<Long>()
        backgroundScope.launch { organizationMidnights(LondonDays(), "Europe/London") { lateOn11th + testScheduler.currentTime + slept }.take(2).collect(ticks::add) }
        advanceTimeBy(5 * 60_000L)
        assertEquals(listOf(lateOn11th), ticks)
        // Seven hours in a pocket, then a minute in the hand.
        slept = 7 * 60 * 60_000L
        advanceTimeBy(61_000L)
        assertEquals(2, ticks.size)
    }

    @Test fun theMomentSentToTheRulebookIsUtcWhateverThePhonesZone() {
        for (phone in listOf("Pacific/Kiritimati", "Pacific/Pago_Pago", "Europe/London")) {
            val before = TimeZone.getDefault()
            TimeZone.setDefault(TimeZone.getTimeZone(phone))
            try {
                assertEquals(phone, "2026-12-11T23:30:00Z", DailyOverviewInput.iso(lateOn11th))
            } finally {
                TimeZone.setDefault(before)
            }
        }
    }
}
