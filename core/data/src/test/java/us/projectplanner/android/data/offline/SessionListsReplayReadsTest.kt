package us.projectplanner.android.data.offline

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.MyProfile
import us.projectplanner.android.data.ReadViewer
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.ViewerState

/** What the replay reads of the open session (known issues #47, #50): the live lists, never a guess. */
class SessionListsReplayReadsTest {
    private val session = Session(
        uid = "u1", email = null, organizationId = "o1", organizationName = "Acme", timeZone = "Europe/London",
        permissionLevel = "manager", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )
    private val viewerJson = JsonObject(mapOf("uid" to JsonPrimitive("u1")))
    private val ready = ViewerState.Ready(ReadViewer(viewerJson, emptyList(), null, enforcedReads = false, operativeOwnLeave = false))
    private val job = JsonObject(mapOf("id" to JsonPrimitive("J-1")))
    private val manager = JsonObject(mapOf("id" to JsonPrimitive("M-1")))

    private fun reads(
        viewer: Flow<ViewerState> = flowOf(ready),
        jobs: Flow<Live?> = flowOf(Live.Rows(listOf(job), fromCache = false, failedSources = 0)),
        managers: Flow<Live> = flowOf(Live.Rows(listOf(manager), fromCache = false, failedSources = 0)),
        profile: Flow<AccountLoad<MyProfile>> = flowOf(AccountLoad.RulesUnavailable),
    ) = SessionListsReplayReads(session, viewer, jobs, managers, { profile }, waitMillis = 1_000)

    @Test fun theLoadedListsAreWhatTheReplayJudgesWith() = runTest {
        assertEquals(ReplayBookingAccess(viewerJson, listOf(job), listOf(manager)), reads().bookingAccess())
    }

    @Test fun listsStillLoadingAreWaitedForThenGivenUpOn() = runTest {
        assertNull(reads(viewer = MutableStateFlow(ViewerState.Loading)).bookingAccess())
        assertNull(reads(jobs = MutableStateFlow(null)).bookingAccess())
    }

    @Test fun aListTheRulebookCouldNotReadJudgesNothing() = runTest {
        assertNull(reads(viewer = flowOf(ViewerState.RulesUnavailable)).bookingAccess())
        assertNull(reads(jobs = flowOf(Live.RulesUnavailable)).bookingAccess())
        assertNull(reads(managers = flowOf(Live.RulesUnavailable)).bookingAccess())
        assertNull(reads().linkedRowInputs())
        assertNull(reads(profile = MutableStateFlow(AccountLoad.Loading)).linkedRowInputs())
    }
}
