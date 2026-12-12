package us.projectplanner.android.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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
        content = content,
    )
}
