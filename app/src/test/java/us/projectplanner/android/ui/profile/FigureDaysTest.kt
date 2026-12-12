package us.projectplanner.android.ui.profile

import org.junit.Assert.assertEquals
import org.junit.Test

/** The figures card's days number (iOS `MyProfileFiguresCard.daysText`): display only, one decimal, no ".0". */
class FigureDaysTest {
    @Test fun wholeDaysHaveNoDecimal() {
        assertEquals("23", figureDays(23.0))
        assertEquals("1", figureDays(1.0))
        assertEquals("10", figureDays(10.0))
        assertEquals("0", figureDays(0.0))
        assertEquals("0", figureDays(-0.0))
    }

    @Test fun partDaysShowOneDecimalRoundedHalfUp() {
        assertEquals("2.5", figureDays(2.5))
        assertEquals("2.3", figureDays(2.25))
        assertEquals("0.2", figureDays(0.15))
        assertEquals("1", figureDays(0.96))
        assertEquals("-1.5", figureDays(-1.5))
    }
}
