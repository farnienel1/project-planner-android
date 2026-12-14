package us.projectplanner.android.ui.tabs

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * How the bottom bar shares its width between its tabs. Layout only: no rule (which tabs exist comes from the
 * rulebook's `navigationPages`, unchanged).
 *
 * Each tab needs room for the widest word of its name at the smallest size the name is ever drawn (10 dp as drawn,
 * iOS's fixed 10 pt, `ContentView.swift:946–950`), and never less than a 48 dp touch target. The bar keeps iOS's
 * look ([BarSpacing.Regular], each tab an equal share) whenever every tab's share is enough; otherwise its padding and
 * gaps are tighter ([BarSpacing.Compact]), and if an equal share is still too small for one name, each tab gets the
 * room its name needs and the rest is shared equally ([shareBarRoom]; `MainTabs.kt` `TabRow` drops the gaps between
 * tabs when the names need that room too). This is decided from the room each tab gets,
 * not from the phone's width: a 360 dp phone gave each tab 53.6 dp, less than the 58.4 dp of a 320 dp one (review
 * finding F1 on #189, known issue #136).
 */
internal enum class BarSpacing(val side: Dp, val inset: Dp, val gap: Dp) {
    /** iOS `ContentView.bottomBar` (`ContentView.swift:878–928`): HStack spacing 12, side padding 10; the bar 12. */
    Regular(side = 12.dp, inset = 10.dp, gap = 12.dp),

    /** Tighter padding and gaps, so each tab has more room (as on a 320 dp phone before). */
    Compact(side = 6.dp, inset = 4.dp, gap = 2.dp),
    ;

    /** Each tab's width when [count] tabs share a bar [width] wide equally. */
    fun share(width: Dp, count: Int): Dp = (width - side * 2 - inset * 2 - gap * (count - 1)) / count
}

/** The smallest width a tab may have: a 48 dp touch target (Android's and Material's minimum). */
internal val MinTabWidth = 48.dp

/**
 * [BarSpacing.Regular] when, in each row of tabs on screen ([rows]: each tab's need, in order), every tab's equal share
 * of a bar [width] wide is at least what it needs; otherwise [BarSpacing.Compact]. One choice for the whole bar, so
 * its rows line up.
 */
internal fun barSpacing(width: Dp, rows: List<List<Dp>>): BarSpacing =
    if (rows.all { row -> row.isEmpty() || row.max() <= BarSpacing.Regular.share(width, row.size) }) {
        BarSpacing.Regular
    } else {
        BarSpacing.Compact
    }

/**
 * Each tab's width, in pixels, from the row's [room] (its width less the gaps) and each tab's [needs]:
 *
 * 1. Equal shares when each share is at least every tab's need (how the bar always looked).
 * 2. Otherwise each tab gets its need, and what is left is shared equally.
 * 3. If even the needs don't fit, each tab gets a share of the room in proportion to its need (a name may then be
 *    split; not reached by any name today, see known issue #136).
 */
internal fun shareBarRoom(room: Int, needs: List<Int>): List<Int> {
    val count = needs.size
    if (count == 0) return emptyList()
    val available = room.coerceAtLeast(0)
    if (needs.all { it <= available / count }) return evenly(available, count)
    val total = needs.sum()
    val spare = available - total
    if (spare >= 0) return needs.zip(evenly(spare, count), Int::plus)
    val widths = needs.map { (it.toLong() * available / total).toInt() }
    return widths.zip(evenly(available - widths.sum(), count), Int::plus)
}

/** [room] in [count] parts that differ by at most one pixel and add up to [room]. */
private fun evenly(room: Int, count: Int): List<Int> = List(count) { room / count + if (it < room % count) 1 else 0 }
