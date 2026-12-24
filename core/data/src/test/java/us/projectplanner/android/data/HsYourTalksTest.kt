package us.projectplanner.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which week's talks the operative Toolbox tab shows (parity A54). The weeks and their talks are the rulebook's. */
class HsYourTalksTest {
    private val talks = HsYourTalks(
        "Your talks", "No talks this week", "", listOf(HsTalkWeek("2026-12-07", "7 Dec 2026", listOf("I3")), HsTalkWeek("2026-11-30", "30 Nov 2026", listOf("I2", "I1"))),
        "2026-12-07", listOf("I3"),
    )

    @Test fun itOpensOnTheRulebooksWeek() {
        assertEquals("2026-12-07", talks.shownWeek(null))
        assertEquals(listOf("I3"), talks.issueIds(null))
    }

    @Test fun aChipShowsItsWeek() {
        assertEquals("2026-11-30", talks.shownWeek("2026-11-30"))
        assertEquals(listOf("I2", "I1"), talks.issueIds("2026-11-30"))
    }

    @Test fun aWeekThatIsGoneFallsBackToTheFirst() {
        assertEquals("2026-12-07", talks.shownWeek("2026-01-05"))
        assertEquals(listOf("I3"), talks.issueIds("2026-01-05"))
    }

    @Test fun talksWithNoStoredWeekShowWithoutChips() {
        val undated = HsYourTalks(first = listOf("I9"))
        assertNull(undated.shownWeek(null))
        assertEquals(listOf("I9"), undated.issueIds(null))
    }
}
