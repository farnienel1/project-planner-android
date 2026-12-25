package us.projectplanner.android.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class SwiftDecimalsTest {
    /** Swift's `String(format:)` rounds the exact number, a half to the even digit; Java's own makes these "12.3" and "0.063". */
    @Test fun aHalfGoesToTheEvenDigit() {
        assertEquals(listOf("12.2", "12.8", "0.1", "22.5", "3.0"), listOf(12.25, 12.75, 0.0625, 22.5, 3.0).map { swiftDecimals(it, 1) })
        assertEquals(listOf("12.250", "12.750", "0.062", "0.125"), listOf(12.25, 12.75, 0.0625, 0.125).map { swiftDecimals(it, 3) })
    }

    /** 0.15 is held as a little less than itself and 0.35 too, so neither is a half: "0.1" and "0.3", as on the iPhone. */
    @Test fun theExactNumberIsRounded() {
        assertEquals(listOf("0.1", "0.3", "0.5"), listOf(0.15, 0.35, 0.45).map { swiftDecimals(it, 1) })
    }
}
