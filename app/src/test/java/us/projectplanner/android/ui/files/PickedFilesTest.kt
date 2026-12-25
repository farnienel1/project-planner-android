package us.projectplanner.android.ui.files

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch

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
}
