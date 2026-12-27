package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlatformConfigAskedAgainTest {
    /** A refused read is told, and the document is asked for again after 2, 4 and 8 seconds; before, never while the app was open. */
    @Test fun aRefusedReadIsAskedAgain() = runTest {
        var asked = 0
        val answers = flow {
            asked++
            if (asked < 4) {
                emit("refused")
                throw IllegalStateException("PERMISSION_DENIED")
            }
            emit("read")
        }
        assertEquals(listOf("refused", "refused", "refused", "read"), answers.askedAgain().toList())
        assertEquals(14_000L, currentTime)
    }
}
