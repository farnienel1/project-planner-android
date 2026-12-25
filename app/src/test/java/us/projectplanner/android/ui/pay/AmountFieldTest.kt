package us.projectplanner.android.ui.pay

import org.junit.Assert.assertEquals
import org.junit.Test

/** The ⚙ box's opening text (`AmountEditSheet`). The amount is the rulebook's `roundPennies` already: 22.13 for 22.125, 22.14 for 22.135. */
class AmountFieldTest {
    @Test fun theBoxOpensWithTwoDecimalsOrEmpty() {
        assertEquals(listOf("22.13", "22.14", "1.00", "12.50", "0.00", ""), listOf(22.13, 22.14, 1.0, 12.5, 0.0, null).map(::amountField))
    }
}
