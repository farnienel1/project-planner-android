package us.projectplanner.android.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** Edit user with no organisation document yet: it waits for the server, and never forever. */
class EditUserOrganizationWaitTest {
    @Test
    fun onlyTheCacheHasAnsweredAndTheServerMayStill() {
        assertEquals(EditUserState.Loading, withoutOrganization(fromCache = true, failedSources = 0, offline = false))
    }

    @Test
    fun offlineWithNoCachedCopyItEndsInTheRulesFailure() {
        assertEquals(EditUserState.RulesUnavailable, withoutOrganization(fromCache = true, failedSources = 0, offline = true))
    }

    @Test
    fun aFailedReadEndsInTheRulesFailure() {
        assertEquals(EditUserState.RulesUnavailable, withoutOrganization(fromCache = true, failedSources = 1, offline = false))
    }

    @Test
    fun theServerAnsweredWithNoDocument() {
        assertEquals(EditUserState.RulesUnavailable, withoutOrganization(fromCache = false, failedSources = 0, offline = false))
    }
}
