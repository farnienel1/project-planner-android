package us.projectplanner.android.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Known issues #734 and #878: what Edit user says of whether somebody at home in another company is active in this one
 * ([activeHere]), from the people list, which has it by `isActiveHere` (`OrganizationVisitorsTest`; the real rule,
 * `OrganizationRosterRulesTest`). The whole page is in `PeopleDataTest`, the security rules in `PeopleOvertimeRulesEmulatorTest`.
 */
class EditUserActiveHereTest {
    private fun ask(isActive: Boolean?, mayRead: Boolean = true, unread: StatusUnread? = null, offline: Boolean = false) = activeHere(isActive, mayRead, unread, offline)

    @Test fun whatTheListHasIsWhatThePageSays() {
        for (mayRead in listOf(true, false)) for (active in listOf(true, false)) assertEquals(ActiveHere.Known(active), ask(active, mayRead))
    }

    /** Who may turn them on or off: no switch at a status nobody has read, on any of these. */
    @Test fun nothingIsGuessedWhileItIsNotKnown() {
        val loading = ActiveHere.Waiting(EditUserState.Loading)
        val unavailable = ActiveHere.Waiting(EditUserState.RulesUnavailable)
        for (active in listOf(true, false)) {
            assertEquals("the server has not answered yet", loading, ask(active, unread = StatusUnread(fromCache = true, failedSources = 0)))
            assertEquals("offline", unavailable, ask(active, unread = StatusUnread(fromCache = true, failedSources = 0), offline = true))
            assertEquals("refused or failed", unavailable, ask(active, unread = StatusUnread(fromCache = true, failedSources = 1)))
        }
        assertEquals("no status on the row", unavailable, ask(null))
    }

    /** A manager with Operatives, who may not change it: the page does not say, and stays open. */
    @Test fun aViewerWhoMayNotChangeItIsNotTold() {
        assertEquals(ActiveHere.NotTold, ask(true, mayRead = false, unread = StatusUnread(fromCache = false, failedSources = 1)))
        assertEquals(ActiveHere.NotTold, ask(false, mayRead = false, unread = StatusUnread(fromCache = true, failedSources = 0), offline = true))
    }
}
