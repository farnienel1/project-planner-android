package us.projectplanner.android.ui.dates

import java.util.TimeZone
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The day pickers' day keys (AGENTS.md rule 0): Material's picker gives the picked calendar day as its UTC midnight;
 * [PickedDay] reads it back in UTC only, then the rulebook (`pageDayKey` = `addCalendarDayKeys(key, 0)`) takes it, and
 * Date Overview's ends are the rulebook's (`dayKeyInOrganizationZone`, `dateOverviewPickerRange`).
 */
class PickedDayTest {
    /** The picker's millis for a day, written out (UTC midnight), so the test does no date maths of its own. */
    private val dec12Utc = 1_797_033_600_000L // 2026-12-12T00:00:00Z
    private val day = 86_400_000L

    /** Runs [block] with the JVM's default zone set to [zone]: the phone's zone must never move a picked day. */
    private inline fun <T> inPhoneZone(zone: String, block: () -> T): T {
        val before = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        try {
            return block()
        } finally {
            TimeZone.setDefault(before)
        }
    }

    @Test fun thePickersMillisAreTheDayTheyName() {
        assertEquals("2026-12-12", PickedDay.dayKey(dec12Utc))
        assertEquals("2026-12-13", PickedDay.dayKey(dec12Utc + day))
        assertEquals("2026-12-11", PickedDay.dayKey(dec12Utc - day))
        assertEquals(dec12Utc, PickedDay.utcMillis("2026-12-12"))
        assertEquals("2028-02-29", PickedDay.dayKey(PickedDay.utcMillis("2028-02-29")!!))
    }

    @Test fun aPickedDayAcrossTheUtcBoundaryStaysTheDayPicked() {
        // UTC midnight is the previous evening in Honolulu (UTC−10) and late on the same day in Kiritimati (UTC+14): read
        // in either phone zone it would be 11 or 12 December; read in UTC it is the 12th, the day tapped.
        for (zone in listOf("Pacific/Honolulu", "Pacific/Kiritimati", "Pacific/Auckland", "Europe/London", "America/Los_Angeles")) {
            inPhoneZone(zone) {
                assertEquals(zone, "2026-12-12", PickedDay.dayKey(dec12Utc))
                assertEquals(zone, dec12Utc, PickedDay.utcMillis("2026-12-12"))
                // The last millisecond of the UTC day is still that day; the next one is the next day.
                assertEquals(zone, "2026-12-12", PickedDay.dayKey(dec12Utc + day - 1))
                assertEquals(zone, "2026-12-13", PickedDay.dayKey(dec12Utc + day))
            }
        }
    }

    @Test fun textThatIsNotADayHasNoMillis() {
        assertNull(PickedDay.utcMillis("garbage"))
        assertNull(PickedDay.utcMillis("2026-02-30"))
        assertNull(PickedDay.utcMillis(""))
        assertEquals(2026, PickedDay.year("2026-12-12"))
        assertNull(PickedDay.year("garbage"))
    }

    @Test fun aPickedDayGoesThroughTheRulebooksPageDayKey() = runTest {
        val engine = CannedDays()
        assertEquals("2026-12-12", PickedDay.pick(engine, dec12Utc))
        // `pageDayKey`: `addCalendarDayKeys(key, 0)`, then read back as itself.
        assertEquals(listOf("addCalendarDayKeys(2026-12-12|0)", "addCalendarDayKeys(2026-12-12|0)"), engine.asked)
    }

    @Test fun noRulebookAnswerPicksNothing() = runTest {
        val engine = CannedDays(silent = true)
        assertNull(PickedDay.pick(engine, dec12Utc))
        assertNull(PickedDay.dateOverviewBounds(engine, "2026-12-12T10:30:00.000Z", "Europe/London"))
    }

    @Test fun dateOverviewsEndsAreTheRulebooksAroundTheOrganisationsToday() = runTest {
        val engine = CannedDays()
        val london = PickedDay.dateOverviewBounds(engine, "2026-12-12T10:30:00.000Z", "Europe/London")!!
        assertEquals(DayPickerBounds("2026-12-12", "2025-12-12", "2027-12-12"), london)
        assertEquals(
            listOf(
                "dayKeyInOrganizationZone(2026-12-12T10:30:00.000Z|Europe/London)",
                "dateOverviewPickerRange(2026-12-12)",
            ),
            engine.asked,
        )
        assertEquals(2025..2027, london.years)
    }

    /** Known issue #86 (1): a calendar year, not 365 days, where a 29 February lies between. */
    @Test fun aYearWithA29FebruaryIsStillAWholeYear() = runTest {
        val canned = CannedDays()
        for ((today, first, last) in listOf(Triple("2027-03-01", "2026-03-01", "2028-03-01"), Triple("2028-02-29", "2027-02-28", "2029-02-28"))) {
            val engine = object : us.projectplanner.android.rulebook.RulebookEngine by canned {
                override suspend fun call(function: String, args: kotlinx.serialization.json.JsonArray, memo: Boolean) =
                    if (function == "dayKeyInOrganizationZone") us.projectplanner.android.rulebook.RuleAnswer.Value(kotlinx.serialization.json.JsonPrimitive(today)) else canned.call(function, args, memo)
            }
            assertEquals(DayPickerBounds(today, first, last), PickedDay.dateOverviewBounds(engine, "${today}T12:00:00.000Z", "Europe/London"))
        }
    }

    @Test fun noAnswerForTheRangeIsNoRange() = runTest {
        val engine = CannedDays().apply { missing += "dateOverviewPickerRange" }
        assertNull(PickedDay.dateOverviewBounds(engine, "2026-12-12T10:30:00.000Z", "Europe/London"))
    }

    @Test fun anOrganisationInAFarZoneHasItsOwnToday() = runTest {
        // 11:30 UTC on 12 December is already the 13th in Auckland, whatever the phone's zone.
        val engine = CannedDays()
        val auckland = inPhoneZone("Pacific/Honolulu") {
            PickedDay.dateOverviewBounds(engine, "2026-12-12T11:30:00.000Z", "Pacific/Auckland")
        }!!
        assertEquals(DayPickerBounds("2026-12-13", "2025-12-13", "2027-12-13"), auckland)
        // Midnight UTC is still the 11th in Honolulu.
        val honolulu = PickedDay.dateOverviewBounds(engine, "2026-12-12T00:00:00.000Z", "Pacific/Honolulu")!!
        assertEquals("2026-12-11", honolulu.todayKey)
        // A day picked there is still the calendar day tapped (no zone moves it); the organisation's today only sets the ends.
        assertEquals("2026-12-12", PickedDay.pick(engine, dec12Utc, auckland))
    }

    @Test fun aDayOutsideTheEndsIsNotOffered() = runTest {
        val bounds = DayPickerBounds("2026-12-12", "2025-12-12", "2027-12-12")
        val first = PickedDay.utcMillis("2025-12-12")!!
        val last = PickedDay.utcMillis("2027-12-12")!!
        assertTrue(bounds.allows(first))
        assertTrue(bounds.allows(last))
        assertTrue(bounds.allows(last + day - 1))
        assertFalse(bounds.allows(first - 1))
        assertFalse(bounds.allows(last + day))
        val engine = CannedDays()
        assertNull("a day past the end is not picked", PickedDay.pick(engine, last + day, bounds))
        assertEquals("2027-12-12", PickedDay.pick(engine, last, bounds))
    }
}
