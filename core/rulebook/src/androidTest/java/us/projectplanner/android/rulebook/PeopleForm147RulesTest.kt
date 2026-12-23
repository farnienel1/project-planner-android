package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Rulebook 1.147.0's Edit user and Add user answers (P282, P285) against the real packed rulebook: who is shown as the
 * Super Admin (`editUserAccess(...).targetIsSuperAdmin`) and when an invite needs a trade (`inviteNeedsTrade`).
 * Expected values are node's answers for the same inputs.
 */
@RunWith(AndroidJUnit4::class)
class PeopleForm147RulesTest {
    private val engine get() = TestEngine.engine

    private val admin = objOf("""{"id":"a1","email":"a@x.test","role":"admin","permissions":{"adminAccess":true},"adminAccess":true,"organizationId":"o1"}""")
    private val creator = objOf("""{"id":"c1","email":"c@x.test","role":"manager","permissions":{"manager":true},"manager":true,"organizationId":"o1"}""")
    private val manager = objOf("""{"id":"m2","email":"m2@x.test","role":"manager","permissions":{"manager":true},"manager":true,"organizationId":"o1"}""")
    private val flagged = objOf("""{"id":"s1","email":"s@x.test","role":"admin","isSuperAdmin":true,"permissions":{"adminAccess":true},"adminAccess":true,"organizationId":"o1"}""")
    private val operative = objOf("""{"id":"o9","email":"o@x.test","role":"operative","permissions":{"operativeMode":true},"operativeMode":true,"organizationId":"o1"}""")

    private suspend fun shownAsSuperAdmin(viewer: JsonObject, target: JsonObject, creatorId: String?): Boolean {
        val access = engine.editUserAccess(viewer, target, creatorId, "o1")
        assertNotNull("editUserAccess answered", access)
        return access!!.targetIsSuperAdmin
    }

    @Test fun theCreatorIsShownAsTheSuperAdminWithoutTheFlag() = runTest {
        // Before 1.147.0 Edit user asked `isSuperAdminAccount`, which says no for a creator with no `isSuperAdmin` stored.
        assertEquals(false, engine.isSuperAdminAccount(creator))
        assertTrue(shownAsSuperAdmin(admin, creator, "c1"))
        assertTrue("ids compared without case", shownAsSuperAdmin(admin, creator, "C1"))
        assertTrue("on their own page too", shownAsSuperAdmin(creator, creator, "c1"))
        assertTrue("whoever looks", shownAsSuperAdmin(operative, creator, "c1"))
    }

    @Test fun aPersonMarkedSuperAdminIsShownAsTheSuperAdmin() = runTest {
        assertTrue(shownAsSuperAdmin(admin, flagged, "c1"))
        assertTrue(shownAsSuperAdmin(admin, flagged, null))
    }

    @Test fun anyoneElseIsNot() = runTest {
        assertFalse(shownAsSuperAdmin(admin, manager, "c1"))
        assertFalse("no creator named: only the flag counts", shownAsSuperAdmin(admin, creator, null))
    }

    @Test fun operativesAndManagersNeedATradeAndAnAdminNever() = runTest {
        assertEquals(true, engine.inviteNeedsTrade("operative"))
        assertEquals(true, engine.inviteNeedsTrade("manager"))
        assertEquals(false, engine.inviteNeedsTrade("admin"))
    }
}
