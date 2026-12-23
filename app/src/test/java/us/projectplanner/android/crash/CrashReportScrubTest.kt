package us.projectplanner.android.crash

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.PrintWriter
import java.io.StringWriter

/** No personal data in crash reports (owner's request of 23 Dec 2026): the reporter gets errors without their messages. */
class CrashReportScrubTest {
    private val email = "jane.doe@example.com"
    private val uid = "Xy7uQ2abcUID123"
    private val amount = "£1,234.56"

    private class ParseFailure(text: String) : Exception("Unexpected text: $text")

    private fun text(t: Throwable) = StringWriter().also { t.printStackTrace(PrintWriter(it)) }.toString()

    @Test fun noMessageOfTheErrorItsCausesOrSuppressedErrorsIsKept() {
        val root = IllegalArgumentException("Key $uid was already used")
        val middle = ParseFailure("$email owes $amount").apply { initCause(root) }
        val error = IllegalStateException("Couldn't save $amount for $email", middle).apply {
            addSuppressed(RuntimeException("token of $uid"))
        }
        val copy = CrashReportScrub.withoutMessages(error)
        val printed = text(copy)
        listOf(email, uid, amount).forEach { assertFalse("$it in $printed", printed.contains(it)) }

        // The same classes (or, with no plain constructor, the class's name alone) and the same stack traces.
        assertEquals(IllegalStateException::class.java, copy.javaClass)
        assertNull(copy.message)
        assertArrayEquals(error.stackTrace, copy.stackTrace)
        val middleCopy = copy.cause!!
        assertEquals(CrashReportScrub.Unnamed::class.java, middleCopy.javaClass)
        assertEquals(ParseFailure::class.java.name, middleCopy.message)
        assertArrayEquals(middle.stackTrace, middleCopy.stackTrace)
        assertEquals(IllegalArgumentException::class.java, middleCopy.cause!!.javaClass)
        assertNull(middleCopy.cause!!.message)
        assertEquals(RuntimeException::class.java, copy.suppressed.single().javaClass)
        assertNull(copy.suppressed.single().message)
    }

    @Test fun anErrorThatIsItsOwnCauseChainEndsWithoutLooping() {
        val a = IllegalStateException("a $email")
        val b = IllegalStateException("b $uid", a)
        a.addSuppressed(b)
        val copy = CrashReportScrub.withoutMessages(b)
        assertTrue(copy.cause!!.suppressed.single() === copy)
        assertFalse(text(copy).contains(email))
    }
}
