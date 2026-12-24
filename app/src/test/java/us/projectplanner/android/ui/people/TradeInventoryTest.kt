package us.projectplanner.android.ui.people

import org.junit.Assert.assertEquals
import org.junit.Test

/** The trades offered while an "Other" trade is typed, as iOS `TradeTypeInventory.suggestions` (known issue #151). */
class TradeInventoryTest {
    private fun of(typed: String, vararg before: String) = TradeInventory.suggestions(typed, before.toList())

    @Test fun theTradesThatHoldWhatIsTyped() {
        assertEquals(listOf("AC Engineer", "Commissioning Engineer", "Gas Engineer"), of(" ENGIN "))
        assertEquals("typed on this phone before", listOf("Sprinkler Fitter", "Steel Fixer"), of("fi", "Sprinkler Fitter").filter { it.startsWith("S") })
        assertEquals("one trade once, whatever its case", listOf("Plumber"), of("plum", "PLUMBER", " plumber "))
    }

    @Test fun sixAtMostAndNoneForAnEmptyBoxOrAWholeTrade() {
        assertEquals(6, of("e").size)
        assertEquals(emptyList<String>(), of("  "))
        assertEquals(emptyList<String>(), of("roofer"))
        assertEquals(emptyList<String>(), of("zz"))
    }
}
