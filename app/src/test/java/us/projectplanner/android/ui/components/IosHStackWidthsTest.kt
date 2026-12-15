package us.projectplanner.android.ui.components

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [iosHStackWidths], the arithmetic of [IosHStack], on the user timesheet row (InvoicingView.swift:5240–5260): avatar,
 * words, `Spacer()` (at least 8, as in an `HStack`), the "REV N" + status group (a nested `HStack(spacing: 4)`), chevron, 12 apart. Widths are the
 * ones CI measured on the phone, rounded to whole units.
 */
class IosHStackWidthsTest {
    private val rowKinds = listOf(null, null, Kind.Spacer, Kind.ShrinksTo, null)
    private val rowIdeal = listOf(40, 117, 0, 130, 8)
    private val rowNarrowest = listOf(40, 35, 8, 71, 8)

    private val groupKinds = listOf(null, Kind.ShrinksTo)
    private val groupIdeal = listOf(46, 80)
    private val groupNarrowest = listOf(30, 45)

    @Test fun whenEachItemGetsAtLeastItsIdealAsItsShareAllAreWholeAndTheSpacerTakesTheRest() {
        // 400 less 4 gaps, the spacer's 8, the avatar and the chevron leaves 296: half (148) covers the group's 130.
        val widths = iosHStackWidths(rowKinds, rowIdeal, rowNarrowest, maxWidth = 400, gap = 12)
        assertArrayEquals(intArrayOf(40, 117, 57, 130, 8), widths)
        assertEquals(400, widths.sum() + 4 * 12)
    }

    @Test fun roomLeftOverIsNeverGivenBackToAnEarlierItem() {
        // SwiftUI's single pass: 351 leaves 247, the group (less flexible) is offered half (123) and keeps it although
        // the words then leave 7 over; that goes to the spacer, not back to the group.
        val widths = iosHStackWidths(rowKinds, rowIdeal, rowNarrowest, maxWidth = 351, gap = 12)
        assertArrayEquals(intArrayOf(40, 117, 15, 123, 8), widths)
        assertEquals(351, widths.sum() + 4 * 12)
    }

    @Test fun whenTheRowIsTooNarrowTheLeastFlexibleIsOfferedAnEqualShareFirst() {
        // 315 less 4 gaps, the spacer's 8, the avatar and the chevron leaves 211: the group (less flexible) is offered half.
        val widths = iosHStackWidths(rowKinds, rowIdeal, rowNarrowest, maxWidth = 315, gap = 12)
        assertArrayEquals(intArrayOf(40, 106, 8, 105, 8), widths)
    }

    @Test fun aNestedGroupPassesAllOfItsWidthOnAndThePillTakesTheRemainder() {
        val widths = iosHStackWidths(groupKinds, groupIdeal, groupNarrowest, maxWidth = 109, gap = 4)
        assertArrayEquals(intArrayOf(46, 59), widths)
        assertEquals(109, widths.sum() + 4)
    }

    @Test fun aNestedGroupGivenItsIdealGivesEachItemItsIdeal() {
        val widths = iosHStackWidths(groupKinds, groupIdeal, groupNarrowest, maxWidth = 130, gap = 4)
        assertArrayEquals(intArrayOf(46, 80), widths)
    }

    @Test fun aShrinkableItemNeverGoesBelowItsFloor() {
        val widths = iosHStackWidths(groupKinds, groupIdeal, groupNarrowest, maxWidth = 60, gap = 4)
        assertEquals(45, widths[1])
    }

    @Test fun anUnboundedRowGivesEachItemItsIdeal() {
        val widths = iosHStackWidths(rowKinds, rowIdeal, rowNarrowest, maxWidth = Int.MAX_VALUE, gap = 12)
        assertArrayEquals(rowIdeal.toIntArray(), widths)
    }
}
