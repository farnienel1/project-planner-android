package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * `pageDayKey` (known issue #52: Daily Overview's and My Schedule's `dayKey` page argument) against the real packed
 * script: `addCalendarDayKeys(raw, 0)`, kept only when it reads back as itself. iOS reads the same jump with
 * `CanonicalBusinessEngine.date(fromDayKey:)`, which rolls a day past the month's end on as the rulebook does.
 */
@RunWith(AndroidJUnit4::class)
class PageDayKeyRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun aDayKeyIsKept() = runTest {
        assertEquals("2026-12-08", engine.pageDayKey("2026-12-08"))
    }

    @Test fun aLooseOrRolledDayIsTheRulebooksCalendarDay() = runTest {
        assertEquals("2026-03-02", engine.pageDayKey("2026-02-30"))
        assertEquals("2026-01-05", engine.pageDayKey("2026-1-5"))
        assertEquals("2027-01-01", engine.pageDayKey("2026-13-01"))
    }

    @Test fun textThatIsNotADayGivesNone() = runTest {
        assertNull(engine.pageDayKey("garbage"))
        assertNull(engine.pageDayKey("2026-12-08T10:00"))
        assertNull(engine.pageDayKey("99999-01-01"))
        assertNull(engine.pageDayKey(""))
        assertNull(engine.pageDayKey(null))
    }

    /** 1.196.0 (Android P175): one calendar year either side of today, so a 29 February between makes it 366 days. */
    @Test fun dateOverviewsCalendarIsACalendarYearEitherSide() = runTest {
        assertEquals(DateOverviewRange("2025-12-26", "2027-12-26"), engine.dateOverviewPickerRange("2026-12-26"))
        assertEquals(DateOverviewRange("2026-03-01", "2028-03-01"), engine.dateOverviewPickerRange("2027-03-01"))
        assertEquals(DateOverviewRange("2027-02-28", "2029-02-28"), engine.dateOverviewPickerRange("2028-02-29"))
        for (notADay in listOf("garbage", "")) assertNull(notADay, engine.dateOverviewPickerRange(notADay))
    }
}
