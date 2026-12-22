package us.projectplanner.android.ui.people

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A delete's notice for Manage users is kept with its organisation: another organisation never shows it. */
class UserDeleteNoticesTest {
    @Test
    fun aNoticeShowsOnlyInTheOrganisationItWasPostedIn() = runTest {
        val notices = UserDeleteNotices()
        notices.post("orgA", "NOTICE")
        assertEquals("NOTICE", notices.noticeFor("orgA").first())
        assertNull(notices.noticeFor("orgB").first())
    }

    @Test
    fun shownClearsIt() = runTest {
        val notices = UserDeleteNotices()
        notices.post("orgA", "NOTICE")
        notices.shown()
        assertNull(notices.noticeFor("orgA").first())
    }
}
