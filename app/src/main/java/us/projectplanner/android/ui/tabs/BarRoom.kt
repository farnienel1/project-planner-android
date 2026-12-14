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
 * gaps are tighter ([BarSpacing.Compact]), with each tab the room its name needs and the rest shared equally when an
 * equal share is still too small ([shareBarRoom]); and if the names only fit without the gaps, there are none
 * ([BarSpacing.Tight]). This is decided from the room each tab gets, not from the phone's width: a 360 dp phone gave
 * each tab 53.6 dp, less than the 58.4 dp of a 320 dp one (review finding F1 on #189, known issue #136).
 */
internal enum class BarSpacing(val side: Dp, val inset: Dp, val gap: Dp) {
    /**
     * iOS `ContentView.bottomBar`: the bar's side padding 12 (`ContentView.swift:792`), each row's HStack spacing 12
     * and side padding 10 (`tabRow`, :878–928).
     */
    Regular(side = 12.dp, inset = 10.dp, gap = 12.dp),

    /** Tighter padding and gaps, so each tab has more room (as on a 320 dp phone before). */
    Compact(side = 6.dp, inset = 4.dp, gap = 2.dp),

    /** As [Compact], with the tabs touching (only the chosen tab has a background). */
    Tight(side = 6.dp, inset = 4.dp, gap = 0.dp),
    ;

    /** The room [count] tabs share in a bar [width] wide: the width less the padding and gaps. */
    fun room(width: Dp, count: Int): Dp = width - side * 2 - inset * 2 - gap * (count - 1)

    /** Each tab's width when [count] tabs share a bar [width] wide equally. */
    fun share(width: Dp, count: Int): Dp = room(width, count) / count
}

/** The smallest width a tab may have: a 48 dp touch target (Android's and Material's minimum). */
internal val MinTabWidth = 48.dp

/**
 * One choice for the whole bar, so its rows line up. [rows] holds each row on screen, as each tab's need in order.
 * [BarSpacing.Regular] when every tab's equal share of a bar [width] wide is at least what it needs; otherwise
 * [BarSpacing.Compact] when every row's needs fit with its gaps; otherwise [BarSpacing.Tight].
 */
internal fun barSpacing(width: Dp, rows: List<List<Dp>>): BarSpacing {
    val shown = rows.filter { it.isNotEmpty() }
    return when {
        shown.all { row -> row.max() <= BarSpacing.Regular.share(width, row.size) } -> BarSpacing.Regular
        shown.all { row -> row.fold(0.dp) { sum, need -> sum + need } <= BarSpacing.Compact.room(width, row.size) } -> BarSpacing.Compact
        else -> BarSpacing.Tight
    }
}

/**
 * Each tab's width, in pixels, from the row's [room] (its width less the gaps) and each tab's [needs]:
 *
 * 1. Equal shares when each share is at least every tab's need (how the bar always looked).
 * 2. Otherwise each tab gets its need, and what is left is shared equally.
 * 3. If even the needs don't fit, each tab gets a share of the room in proportion to its need, and a name may then be
 *    split. The tests reach no such case (every name a person can put in the bar, at 320, 360 and 412 dp, at text ×1
 *    to ×2); a phone narrower than 320 dp or a larger display size could (known issue #136).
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
