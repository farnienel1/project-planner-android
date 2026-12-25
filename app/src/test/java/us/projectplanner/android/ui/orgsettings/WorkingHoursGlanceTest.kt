package us.projectplanner.android.ui.orgsettings

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.HoursGlance
import java.util.Locale

/** "Week at a glance" and the day's bar (parity A72), and the hub's "Since" month (A70): what the draft shows as text. */
class WorkingHoursGlanceTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    /** The packed rulebook's default policy (`payrollTimePolicyTimeline`). */
    private val policy = json(
        """{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,
        "saturday":{"allHoursAtMultiplierMode":false,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"13:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true},
        "sunday":{"allHoursAtMultiplierMode":true,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"16:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":false}}""",
    )
    private val glance = HoursGlance(weekdayPaid = "8", saturdayCountsAs = "7.25", sundayCountsAs = "8")

    @Test fun theThreeLinesFollowTheDraft() {
        val week = HoursGlanceText.week(policy, glance)
        assertEquals(GlanceLine.Weekday("07:30", "16:00", "8h", "1.5"), week.weekday)
        assertEquals(GlanceLine.Window("07:30", "13:00", "7.25h", "2", unpaidLunch = false), week.saturday)
        assertEquals(GlanceLine.EveryHour("2", unpaidLunch = true), week.sunday)
        val same = JsonObject(policy + ("sunday" to json("""{"sameAsSaturday":true}""")))
        assertEquals(GlanceLine.SameAsSaturday, HoursGlanceText.week(same, glance).sunday)
    }

    /** The first, the middle and the last keep their places on the bar. */
    @Test fun inLargeTextTheBarHasEveryOtherHour() {
        assertEquals(listOf("05:00", "09:00", "13:00", "17:00", "21:00"), axisHours(1.3f))
        assertEquals(listOf("05:00", "13:00", "21:00"), axisHours(2f))
    }

    @Test fun aFigureTheRulebookDidNotGiveIsADash() {
        val week = HoursGlanceText.week(policy, HoursGlance())
        assertEquals("—", (week.weekday as GlanceLine.Weekday).paid)
        assertEquals("—", (week.saturday as GlanceLine.Window).flat)
    }

    @Test fun aHalfTypedTimeDrawsNoDayAndShowsNoPaidHours() {
        for ((field, value) in listOf("standardDayStart" to "7", "standardDayEnd" to "24:00", "breakWindowStart" to "", "standardDayEnd" to "07:00")) {
            val draft = JsonObject(policy + (field to kotlinx.serialization.json.JsonPrimitive(value)))
            assertNull("$field $value", HoursGlanceText.bar(draft))
            assertEquals("—", (HoursGlanceText.week(draft, glance).weekday as GlanceLine.Weekday).paid)
        }
        assertEquals(DayBar(450, 960, 720, 750), HoursGlanceText.bar(policy))
    }

    /** iOS writes these with `String(format:)`, the same on every phone; a Polish phone would write "1,5". */
    @Test fun aFigureHasAFullStopWhateverThePhonesLanguage() {
        val phones = Locale.getDefault()
        try {
            for (language in listOf("en-GB", "pl-PL", "ar-EG")) {
                Locale.setDefault(Locale.forLanguageTag(language))
                assertEquals(language, listOf("1.5", "28", "2"), listOf(1.5, 28.0, 2.0).map(::oneDecimalText))
            }
        } finally {
            Locale.setDefault(phones)
        }
    }

    @Test fun sinceIsTheMonthAndTheShortYear() {
        assertEquals("Sep '26", sinceMonth("2026-09-30"))
        assertEquals("Jan '05", sinceMonth("2005-01-01"))
        assertNull(sinceMonth(null))
        assertNull(sinceMonth("2026"))
    }
}
