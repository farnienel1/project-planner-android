package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** The offline wrappers (OfflineRules.kt) answer from the real packed rulebook (RULEBOOK §2). */
@RunWith(AndroidJUnit4::class)
class OfflineRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun eachActionHasTheRulebooksAvailability() = runTest {
        assertEquals(OfflineAvailability.ALLOWED_OFFLINE, engine.offlineAvailability("booking.create"))
        assertEquals(OfflineAvailability.ALLOWED_OFFLINE, engine.offlineAvailability("notifications.own_toggles"))
        assertEquals(OfflineAvailability.ONLINE_ONLY, engine.offlineAvailability("users.pay_rate"))
        assertEquals(OfflineAvailability.READ_ONLY_OFFLINE, engine.offlineAvailability("view.warnings"))
        assertEquals(OfflineAvailability.ONLINE_ONLY, engine.offlineAvailability("not.an.action"))
    }

    /** 1.124.0 (RULEBOOK §36): P59 My list and P39 mark read allowed offline; P57 own leave cancel and slot change online only. */
    @Test fun theIdsAddedIn1_124_0() = runTest {
        assertEquals(OfflineAvailability.ALLOWED_OFFLINE, engine.offlineAvailability("works.my_list"))
        assertEquals(OfflineAvailability.ALLOWED_OFFLINE, engine.offlineAvailability("notifications.mark_read"))
        assertEquals(OfflineAvailability.ONLINE_ONLY, engine.offlineAvailability("annual_leave.cancel_request"))
        assertEquals(OfflineAvailability.ONLINE_ONLY, engine.offlineAvailability("annual_leave.change_slot"))
    }

    @Test fun lastUpdatedIsInTheOrganisationsZone() = runTest {
        // 24 Oct 2026 13:05 UTC is 14:05 in London (summer time until 25 Oct).
        assertEquals("Last updated 24 Oct 2026, 14:05", engine.offlineLastUpdatedLabel("2026-10-24T13:05:00Z", "Europe/London"))
        assertNull(engine.offlineLastUpdatedLabel("", "Europe/London"))
    }

    @Test fun thePendingSyncLabel() = runTest {
        assertEquals("Pending sync", engine.offlinePendingSyncLabel())
    }
}
