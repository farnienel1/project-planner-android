package us.projectplanner.android.ui.schedule

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow

/**
 * What a booking page does when it closes itself ([closed]: its view model's, null until then): [handled] puts it back
 * to null, then [act] closes the page. Placed after the effect that starts the page's visit ([PageVisit]).
 *
 * The value is read as this runs, not as the page was drawn: a save that ended after the person had left has set it, and
 * the page opened since is first drawn with it. Starting the new visit has cleared it by the time this runs, so that
 * page stays open.
 */
@Composable
internal fun <T : Any> WhenClosed(closed: StateFlow<T?>, handled: () -> Unit, act: (T) -> Unit) {
    val drawn by closed.collectAsStateWithLifecycle()
    LaunchedEffect(drawn) {
        val now = closed.value ?: return@LaunchedEffect
        handled()
        act(now)
    }
}
