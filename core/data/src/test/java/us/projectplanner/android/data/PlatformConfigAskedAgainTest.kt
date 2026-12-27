package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlatformConfigAskedAgainTest {
    private val kept = PlatformConfigSnapshot(JsonObject(emptyMap()), fromCache = true, failed = false)
    private val read = kept.copy(fromCache = false)
    private val refused = PlatformConfigSnapshot(null, fromCache = true, failed = true)

    /**
     * A refused read is told, and the document is asked for again after 2, 4 and 8 seconds; before, never while the app was open.
     * The phone's own copy is told once: not again before each refusal, or the update gate would come and go with it.
     */
    @Test fun aRefusedReadIsAskedAgainWithoutThePhonesCopyComingAndGoing() = runTest {
        var asked = 0
        val answers = flow {
            asked++
            emit(kept)
            emit(if (asked < 4) refused else read)
            // As a listener: open until it is let go.
            awaitCancellation()
        }
        assertEquals(listOf(kept, refused, refused, refused, read), answers.askedAgain().take(5).toList())
        assertEquals(14_000L, currentTime)
    }
}
