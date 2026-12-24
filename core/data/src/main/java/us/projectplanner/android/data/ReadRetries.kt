package us.projectplanner.android.data

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Says each time somebody presses Retry on a page whose read failed: the live reads that failed are attached again at once
 * ([listenerReattachTriggers]) instead of after their wait. One that works is never touched.
 */
class ReadRetries {
    private val events = MutableSharedFlow<Unit>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val asked: SharedFlow<Unit> = events.asSharedFlow()

    fun ask() {
        events.tryEmit(Unit)
    }
}
