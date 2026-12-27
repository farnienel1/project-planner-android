package us.projectplanner.android.ui.files

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

/** Copying a picked file into the app: slow is waited for, silence is not, and nobody is held by a read that hangs. */
@OptIn(ExperimentalCoroutinesApi::class)
class PickedFilesTest {
    @get:Rule val temp = TemporaryFolder()

    /** A big photo on a slow line takes far longer than the limit, and is never cut off while more of it comes. */
    @Test fun theLimitCountsFromWhatCameLast() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val whole = unlessItHangs(firstMs = 5_000, quietMs = 1_000, io) { moreCame ->
            delay(4_000)
            repeat(100) {
                moreCame()
                delay(900)
            }
            "whole"
        }
        assertEquals("whole", whole)
        assertEquals(94_000L, currentTime)
    }

    /** The phone's clock with the app frozen by Android from [from] until ten minutes in: what is due meanwhile happens when it goes on. */
    @OptIn(InternalCoroutinesApi::class)
    private fun TestScope.frozenFrom(from: Long): CoroutineDispatcher {
        val clock = StandardTestDispatcher(testScheduler)
        return object : CoroutineDispatcher(), Delay {
            private fun due(ms: Long): Long = if (currentTime + ms in from..600_000L) 600_000L - currentTime else ms
            override fun dispatch(context: CoroutineContext, block: Runnable) = clock.dispatch(context, block)
            override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) =
                clock.scheduleResumeAfterDelay(due(timeMillis), continuation)
            override fun invokeOnTimeout(timeMillis: Long, block: Runnable, context: CoroutineContext): DisposableHandle =
                clock.invokeOnTimeout(due(timeMillis), block, context)
        }
    }

    /** The app in the background is frozen by Android for ten minutes while a cloud photo is on its way: it still comes. */
    @Test fun aFrozenAppDoesNotCountAsAPhotoGoneQuiet() = runTest {
        val phone = frozenFrom(1_000)
        val whole = withContext(phone) {
            unlessItHangs(firstMs = 20_000, quietMs = 10_000, phone) { moreCame ->
                delay(3_000)
                delay(4_000)
                moreCame()
                delay(9_000)
                "whole"
            }
        }
        assertEquals("whole", whole)
        assertEquals(613_000L, currentTime)
    }

    /** Frozen in the last step before it is given up: the limit is heard first when the app goes on, and the photo's bytes wait already. */
    @Test fun aFreezeInTheLastStepStillTakesWhatCame() = runTest {
        val phone = frozenFrom(16_000)
        val whole = withContext(phone) {
            unlessItHangs(firstMs = 20_000, quietMs = 10_000, phone) { moreCame ->
                delay(17_000)
                moreCame()
                delay(9_000)
                "whole"
            }
        }
        assertEquals("whole", whole)
        assertEquals(609_000L, currentTime)
    }

    @Test fun aFreezeInTheLastStepStillTakesTheFinishedCopy() = runTest {
        val phone = frozenFrom(16_000)
        val whole = withContext(phone) { unlessItHangs(firstMs = 20_000, quietMs = 10_000, phone) { delay(17_000); "whole" } }
        assertEquals("whole", whole)
        assertEquals(600_000L, currentTime)
    }

    @Test fun whatIsADayOldIsCleared() = runBlocking {
        val now = System.currentTimeMillis()
        for ((name, age) in listOf("old" to 25, "new" to 1)) File(temp.root, name).apply { writeText(name) }.setLastModified(now - age * 60 * 60 * 1000L)
        File(temp.root, "kept").apply { writeText("kept") }.keepForPage()
        clearDayOld { temp.root }
        assertEquals(listOf("kept", "new"), temp.root.list().orEmpty().sorted())
        clearDayOld { File(temp.root, "none") }
    }

    @Test fun whatGoesQuietIsGivenUp() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        assertNull("nothing ever came", unlessItHangs(firstMs = 5_000, quietMs = 1_000, io) { delay(60_000); "late" })
        assertEquals(5_000L, currentTime)
        assertNull("it stopped half-way", unlessItHangs(firstMs = 5_000, quietMs = 1_000, io) { moreCame -> moreCame(); delay(60_000); "late" })
        assertEquals(6_000L, currentTime)
        assertNull("it could not be read", unlessItHangs<String>(firstMs = 5_000, quietMs = 1_000, io) { null })
        assertEquals(6_000L, currentTime)
    }

    @Test fun aFileIsCopiedWholeOrNotAtAll() = runBlocking {
        val bytes = ByteArray(300_000) { it.toByte() }
        val copy = copyWhole({ bytes.inputStream() }) { File(temp.root, "copy") }
        assertArrayEquals(bytes, copy!!.readBytes())
        copy.delete()
        val broken = object : InputStream() {
            private var given = false
            override fun read(): Int = throw IOException("gone")
            override fun read(b: ByteArray, off: Int, len: Int): Int = if (given) throw IOException("gone") else 10.also { given = true }
        }
        assertNull(copyWhole({ broken }) { File(temp.root, "copy") })
        assertNull("the picker's file is gone", copyWhole({ null }) { File(temp.root, "copy") })
        assertEquals("no part is left behind", emptyList<String>(), temp.root.list().orEmpty().toList())
    }

    /** A cloud drive that stops answering: Cancel goes on at once, and what it had copied is gone, also once the drive answers. */
    @Test fun cancelDoesNotWaitForAReadThatHangs() = runBlocking {
        val half = CountDownLatch(1)
        val answer = CountDownLatch(1)
        val ended = CountDownLatch(1)
        val drive = object : InputStream() {
            private var given = false
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (!given) return 10.also { given = true }
                half.countDown()
                answer.await()
                ended.countDown()
                return 10
            }
        }
        val file = File(temp.root, "copy")
        try {
            val copying = launch(Dispatchers.Default) { copyWhole({ drive }) { file } }
            withContext(Dispatchers.IO) { half.await() }
            withTimeout(10_000) { copying.cancelAndJoin() }
            assertFalse(file.exists())
        } finally {
            answer.countDown()
        }
        withContext(Dispatchers.IO) { ended.await() }
        assertFalse(file.exists())
    }

    /** Known issue #1131: a drive that hangs in opening the file is told to stop. Failed before: it kept its thread until it answered. */
    @Test fun aDriveThatHangsWhileItIsAskedIsToldToStop() = runBlocking {
        val asked = CountDownLatch(1)
        val told = CountDownLatch(1)
        val ended = CountDownLatch(1)
        val opening = launch(Dispatchers.Default) {
            copyWhole({ asked.countDown(); told.await(); ended.countDown(); throw IOException("told to stop") }, letGo = told::countDown) { File(temp.root, "copy") }
        }
        withContext(Dispatchers.IO) { asked.await() }
        withTimeout(10_000) { opening.cancelAndJoin() }
        assertTrue("its thread is free", withContext(Dispatchers.IO) { ended.await(10, TimeUnit.SECONDS) })
        assertEquals("no part is left behind", emptyList<String>(), temp.root.list().orEmpty().toList())
    }

    /** Told once it is given up, and never one that has answered. */
    @Test fun onlyADriveThatIsGivenUpIsToldToStop() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        var told = 0
        assertNull(unlessItHangs(firstMs = 5_000, quietMs = 1_000, io, letGo = { told++ }) { delay(60_000); "late" })
        assertEquals(1, told)
        assertEquals("whole", unlessItHangs(firstMs = 5_000, quietMs = 1_000, io, letGo = { told++ }) { delay(1_000); "whole" })
        assertNull(unlessItHangs<String>(firstMs = 5_000, quietMs = 1_000, io, letGo = { told++ }) { null })
        assertEquals(1, told)
    }
}
