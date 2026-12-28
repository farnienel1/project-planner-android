package us.projectplanner.android.ui.components

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag

/** A page's pull to refresh: [refreshing] shows the indicator, [onRefresh] runs on a pull (iOS `.refreshable`). */
data class PageRefresh(val refreshing: Boolean, val onRefresh: () -> Unit)

/**
 * iOS `.refreshable` on a scrolling page: [content] (one scrolling list) with Material's pull-to-refresh indicator.
 * Without [refresh] the page is drawn as before. Drawing only: what a refresh does is the screen's.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PPRefreshBox(refresh: PageRefresh?, tag: String, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    if (refresh == null) {
        Box(modifier, content = content)
        return
    }
    PullToRefreshBox(
        isRefreshing = refresh.refreshing,
        onRefresh = refresh.onRefresh,
        modifier = modifier.testTag("$tag.refreshable"),
    ) {
        val finger = remember { OnlyAFingerPulls() }
        Box(
            Modifier.fillMaxSize().nestedScroll(finger).pointerInput(finger) {
                awaitPointerEventScope { while (true) finger.touches(awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }) }
            },
            content = content,
        )
    }
}

/**
 * Material keeps a pull until the finger lets go. A scroll without a finger (TalkBack, Switch Access, a keyboard) never lets go: past
 * the top the indicator stayed over the page's title, and the next scroll down only took the pull back and moved nothing. What such
 * a scroll has left over at the top ends here.
 */
private class OnlyAFingerPulls : NestedScrollConnection {
    private var down = false
    private var letGoAt: Long? = null

    fun touches(now: Boolean) {
        if (down && !now) letGoAt = SystemClock.uptimeMillis()
        down = now
    }

    /** The last movements of a quick pull are handed on a moment after the finger has left. */
    private fun aFinger() = down || letGoAt?.let { SystemClock.uptimeMillis() - it < 300 } == true

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (source != NestedScrollSource.UserInput || aFinger() || available.y <= 0f) Offset.Zero else Offset(0f, available.y)
}
