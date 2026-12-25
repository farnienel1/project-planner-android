package us.projectplanner.android.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** [LateRefusals]: what waits to be said as "Change not saved", and to whom. */
class LateRefusalsTest {
    @Test fun aSaveRefusedAfterItsPageWasLeftIsSaidOnlyToWhoeverAskedForIt() {
        var signedIn: String? = "u1"
        val refusals = LateRefusals(signedInUid = { signedIn })
        refusals.refusedFor("u1")
        assertEquals(1, refusals.pending.value)
        refusals.shown()
        signedIn = "u2"
        refusals.refusedFor("u1")
        signedIn = null
        refusals.refusedFor("u1")
        assertEquals(0, refusals.pending.value)
    }
}
