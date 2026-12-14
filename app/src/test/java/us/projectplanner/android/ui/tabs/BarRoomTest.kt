package us.projectplanner.android.ui.tabs

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * How the bottom bar shares its width (BarRoom.kt). Layout only, no rule. **Logic only**: the needs below are made-up
 * inputs, roughly what Roboto Medium's metrics give for each name's widest word at 10 dp [Guessing]: "Operatives"
 * 53.5, "Contractors" 59, "Wholesalers" 61 at normal text, "Operatives" 58.5 at the largest; short names take the
 * 48 dp touch target. They prove nothing about which spacing a real phone gets: that is
 * `MainTabsTest.theDefaultBarKeepsIosSpacingAt412And360DpAtNormalText` and `barNamesStayWhole…`, on the emulator.
 */
class BarRoomTest {
    private val touch = 48.dp
    private val defaults = listOf(touch, touch, touch, 53.5.dp, touch) // Home, Projects, Small Works, Manage Operatives, More
    private val defaultsLargest = listOf(touch, touch, touch, 58.5.dp, touch)
    private val widest = listOf(touch, 61.dp, 59.dp, 53.5.dp, touch) // Home, Wholesalers, Sub Contractors, Manage Operatives, More

    @Test fun equalSharesAreIosSpacing() {
        // 412 dp: (412 − 24 − 20 − 48) / 5 = 64 dp each; 360 dp: 53.6; 320 dp: 45.6.
        assertEquals(64f, BarSpacing.Regular.share(412.dp, 5).value, 0.001f)
        assertEquals(53.6f, BarSpacing.Regular.share(360.dp, 5).value, 0.001f)
        // Compact: 320 dp: (320 − 12 − 8 − 8) / 5 = 58.4; 360 dp: 66.4.
        assertEquals(58.4f, BarSpacing.Compact.share(320.dp, 5).value, 0.001f)
        assertEquals(66.4f, BarSpacing.Compact.share(360.dp, 5).value, 0.001f)
    }

    @Test fun aWidePhoneKeepsIosSpacing() {
        assertEquals(BarSpacing.Regular, barSpacing(412.dp, listOf(defaults)))
        assertEquals(BarSpacing.Regular, barSpacing(412.dp, listOf(widest)))
    }

    @Test fun aNameThatWouldNotFitMakesTheBarCompact() {
        // F1 on #189: at 360 dp the regular share (53.6) fits the default names at normal text (unchanged), but not
        // "Operatives" at the largest text (58.5) or "Wholesalers": tighter, from the room, not a fixed 360 dp line.
        assertEquals(BarSpacing.Regular, barSpacing(360.dp, listOf(defaults)))
        assertEquals(BarSpacing.Compact, barSpacing(360.dp, listOf(defaultsLargest)))
        assertEquals(BarSpacing.Compact, barSpacing(360.dp, listOf(widest)))
        // 320 dp: even the touch target needs it, as before.
        assertEquals(BarSpacing.Compact, barSpacing(320.dp, listOf(defaults)))
    }

    @Test fun anyRowOnScreenDecides() {
        val editRow = listOf(61.dp, 59.dp, 53.5.dp, touch, touch)
        assertEquals(BarSpacing.Regular, barSpacing(412.dp, listOf(defaults, listOf(touch, touch))))
        assertEquals(BarSpacing.Compact, barSpacing(380.dp, listOf(defaults, listOf(touch, touch), editRow)))
    }

    @Test fun equalSharesWhileEveryNameFits() {
        assertEquals(listOf(65, 65, 64, 64, 64), shareBarRoom(322, listOf(48, 48, 48, 54, 48)))
    }

    @Test fun byNeedWhenAnEqualShareIsTooSmall() {
        // A 320 dp phone at 2.75 px/dp with the widest names: 292 dp of room = 803 px; needs 132, 171, 163, 149, 132.
        val widths = shareBarRoom(803, listOf(132, 171, 163, 149, 132))
        assertEquals(803, widths.sum())
        assertEquals(listOf(132 + 12, 171 + 11, 163 + 11, 149 + 11, 132 + 11), widths)
    }

    @Test fun inProportionWhenEvenTheNeedsDoNotFit() {
        val widths = shareBarRoom(100, listOf(60, 60))
        assertEquals(listOf(50, 50), widths)
        assertEquals(100, shareBarRoom(100, listOf(70, 50, 30)).sum())
    }

    @Test fun namesThatOnlyFitWithoutGapsMakeTheBarTight() {
        // 320 dp, compact: 292 dp of room with the four 2 dp gaps, 300 dp without.
        assertEquals(292f, BarSpacing.Compact.room(320.dp, 5).value, 0.001f)
        assertEquals(300f, BarSpacing.Tight.room(320.dp, 5).value, 0.001f)
        val fitsWithGaps = listOf(66.dp, 63.dp, 57.dp, 52.dp, touch) // 286
        val onlyWithout = listOf(68.dp, 66.dp, 59.dp, 54.dp, touch) // 295
        assertEquals(BarSpacing.Compact, barSpacing(320.dp, listOf(fitsWithGaps)))
        assertEquals(BarSpacing.Tight, barSpacing(320.dp, listOf(defaults, listOf(touch, touch), onlyWithout)))
    }

    @Test fun noTabsNoWidths() {
        assertEquals(emptyList<Int>(), shareBarRoom(100, emptyList()))
    }
}
