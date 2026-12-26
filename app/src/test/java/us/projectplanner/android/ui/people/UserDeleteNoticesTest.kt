package us.projectplanner.android.ui.people

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UserDeleteResult

/** A delete's notice is told once, to the account that deleted, in the organisation it deleted in. */
class UserDeleteNoticesTest {
    private fun session(uid: String, organizationId: String) =
        Session(uid, null, organizationId, "Test Org", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))

    private val deleter = session("a1", "orgA")

    @Test
    fun onlyWhoDeletedIsToldAndOnlyInThatOrganisation() = runTest {
        val notices = UserDeleteNotices()
        notices.post(deleter, "NOTICE")
        assertNull(notices.first(session("a1", "orgB")).first())
        assertNull(notices.first(session("a2", "orgA")).first())
        assertEquals("NOTICE", notices.first(deleter).first()?.text)
    }

    /** Two deletes before either was told (the app lock was up, or another alert): each is told, also in the same words. */
    @Test
    fun eachIsToldOnceInTurn() = runTest {
        val notices = UserDeleteNotices()
        notices.post(deleter, "NOTICE")
        notices.post(deleter, "NOTICE")
        val first = notices.first(deleter).first()!!
        notices.shown(first.id)
        // A second tap on the same OK.
        notices.shown(first.id)
        val second = notices.first(deleter).first()!!
        assertEquals("NOTICE", second.text)
        notices.shown(second.id)
        assertNull(notices.first(deleter).first())
    }

    /** What the server said once the press had ended: a refusal names who it was about, and is no "Deleted". Nothing left is not told. */
    @Test
    fun aLateAnswerIsToldAsWhatItIs() = runTest {
        val said = listOf(UserDeleteResult.Deleted("LEFT", complete = false), UserDeleteResult.Failed("REFUSED"), UserDeleteResult.Unknown("NOT KNOWN"), UserDeleteResult.Deleted()).map { result ->
            val notices = UserDeleteNotices()
            notices.late(deleter, "Olly Operative", result)
            notices.first(deleter).first()?.let { it.text to it.end }
        }
        assertEquals(listOf("LEFT" to UserDeleteNotices.End.DELETED, "Olly Operative\nREFUSED" to UserDeleteNotices.End.NOT_DELETED, "NOT KNOWN" to UserDeleteNotices.End.UNKNOWN, null), said)
    }
}
