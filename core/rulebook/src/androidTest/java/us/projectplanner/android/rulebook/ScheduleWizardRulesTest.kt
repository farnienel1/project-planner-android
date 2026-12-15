package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Schedule booking wizard's wrappers (ScheduleWizardRules.kt, S5) answer from the real packed rulebook (1.124.0).
 * Each expected answer is the one node printed from the same packed script (15 Dec).
 */
@RunWith(AndroidJUnit4::class)
class ScheduleWizardRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test fun theQuickChipsAreTheRulebooks() = runTest {
        assertEquals(
            listOf(
                ScheduleQuickSelectOption("today", 1, "Today"),
                ScheduleQuickSelectOption("next3", 3, "Next 3 working days"),
                ScheduleQuickSelectOption("next5", 5, "Next 5 working days"),
            ),
            engine.scheduleQuickSelectOptions(),
        )
    }

    @Test fun quickSelectSkipsWeekendsAndBankHolidays() = runTest {
        assertEquals(
            listOf("2026-12-24", "2026-12-29", "2026-12-30", "2026-12-31", "2027-01-01"),
            engine.scheduleQuickSelectDays("2026-12-24", 5, listOf("2026-12-25", "2026-12-28")),
        )
        // "Today" on a Saturday is the Monday after.
        assertEquals(listOf("2026-12-21"), engine.scheduleQuickSelectDays("2026-12-19", 1, emptyList()))
    }

    @Test fun peopleListsAreTheRulebooks() = runTest {
        val listed = engine.listedCurrentLabourPeople(listOf(obj("""{"id":"a","name":"A"}"""), obj("""{"id":"d","name":"Deleted user"}""")))
        assertEquals(listOf("a"), listed?.map { it.text("id") })
        assertEquals(
            listOf(true, false),
            engine.isBookablePeople(listOf(obj("""{"id":"a","isActive":true}"""), obj("""{"id":"c","isActive":false}"""))),
        )
        assertEquals(
            listOf(true, true, false),
            engine.personSignUpPendingEach(listOf(obj("""{"id":"p","status":"pending"}"""), obj("""{"id":"q","passwordSet":false}"""), obj("""{"id":"r","status":"active"}"""))),
        )
        assertEquals(emptyList<Boolean>(), engine.isBookablePeople(emptyList()))
    }

    @Test fun aWeekdayAndAWeekendDayMix() = runTest {
        assertEquals(true, engine.bookingDaysMixWeekdayAndWeekend(listOf("2026-12-18", "2026-12-19"), zone))
        assertEquals(false, engine.bookingDaysMixWeekdayAndWeekend(listOf("2026-12-19", "2026-12-20"), zone))
        assertEquals(
            "Weekends cannot be booked alongside Weekdays. Make your weekday booking first then weekend separately.",
            engine.weekendWeekdayMixMessage(),
        )
    }

    @Test fun theLateRefusalWords() = runTest {
        assertEquals("Change not saved", engine.lateRefusalTitle())
        assertEquals("This change couldn't be saved. Please check the booking and try again.", engine.lateRefusalMessage())
    }
}
