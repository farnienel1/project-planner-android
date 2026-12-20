package us.projectplanner.android.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A dragged quick action lands where iOS `HomeView.reorderQuickAction(fromId:toId:)` puts it: taken out, then put back
 * just before the tile it was dropped on. Ids only; which tiles show is the rulebook's (`homeQuickActionLayout`).
 */
class HomeQuickActionsMoveTest {
    private val ids = listOf("a", "b", "c", "d")

    @Test fun movingForwardLandsBeforeTheTarget() {
        assertEquals(listOf("b", "a", "c", "d"), HomeQuickActionsViewModel.reordered(ids, "a", "c"))
        assertEquals(listOf("b", "c", "a", "d"), HomeQuickActionsViewModel.reordered(ids, "a", "d"))
    }

    @Test fun movingBackLandsBeforeTheTarget() {
        assertEquals(listOf("d", "a", "b", "c"), HomeQuickActionsViewModel.reordered(ids, "d", "a"))
        assertEquals(listOf("a", "c", "b", "d"), HomeQuickActionsViewModel.reordered(ids, "c", "b"))
    }

    @Test fun anUnknownTileOrItselfChangesNothing() {
        assertEquals(ids, HomeQuickActionsViewModel.reordered(ids, "a", "a"))
        assertEquals(ids, HomeQuickActionsViewModel.reordered(ids, "x", "a"))
        assertEquals(ids, HomeQuickActionsViewModel.reordered(ids, "a", "x"))
    }

    @Test fun talkBacksWordsReadTheTileOnOneLine() {
        assertEquals("Qualifications", spokenTitle("Qualifi-\ncations"))
        assertEquals("Small works", spokenTitle("Small\nworks"))
    }
}
