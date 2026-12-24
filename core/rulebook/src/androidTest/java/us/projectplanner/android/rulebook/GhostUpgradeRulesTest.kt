package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** Give app access (GhostUpgradeRules.kt, parity A56) against the real packed rulebook (web `ghostOperatives.ts`). */
@RunWith(AndroidJUnit4::class)
class GhostUpgradeRulesTest {
    private val engine get() = TestEngine.engine

    private val people = objsOf(
        """[{"id":"a1","email":"a@x.test","organizationId":"org1","role":"admin","permissions":{"adminAccess":true},"isActive":true},
           {"id":"m1","email":"m1@x.test","organizationId":"org1","role":"manager","permissions":{"manager":true,"operatives":true},"isActive":true},
           {"id":"g1","firstName":"Gus","surname":"Ghost","organizationId":"org1","role":"operative","ghost":true,"email":"","isActive":true,
            "payBasis":"day","dayRate":180,"assignedManagerUserIds":["m1"],"inviteEmailHint":"old@x.test"}]""",
    )
    private val admin get() = people[0]
    private val manager get() = people[1]
    private val ghost get() = people[2]

    @Test fun anAdminMayGiveAGhostAppAccessOnce() = runTest {
        assertEquals(true, engine.canUpgradeGhost(admin, ghost))
        assertEquals(false, engine.canUpgradeGhost(manager, ghost))
        assertEquals(false, engine.canUpgradeGhost(admin, manager))
        assertEquals(false, engine.canUpgradeGhost(admin, JsonObject(ghost + ("email" to JsonPrimitive("gus@x.test")))))
        assertEquals("Give app access", answered(engine.ghostUpgradeWords()).label)
    }

    @Test fun theEmailIsCheckedInTheRulebooksWords() = runTest {
        assertEquals(Answered<String>(null), engine.ghostUpgradeRefusalMessage(admin, ghost, "gus@x.test"))
        assertEquals(true, !engine.ghostUpgradeRefusalMessage(admin, ghost, "gus")?.value.isNullOrBlank())
        assertEquals(true, !engine.ghostUpgradeRefusalMessage(admin, ghost, "")?.value.isNullOrBlank())
        assertEquals("Only an admin can give a ghost app access.", engine.ghostUpgradeRefusalMessage(manager, ghost, "gus@x.test")?.value)
    }

    @Test fun theWritesAreTheGhostTheInvitationAndTheClaim() = runTest {
        val plan = answered(engine.ghostUpgradeWrites(admin, "org1", "g1", ghost, " Gus@X.test ", "i1", "a1", "a1"))
        assertEquals("users/g1", plan.userPath)
        assertEquals("gus@x.test", plan.userSet.text("email"))
        assertEquals("android", plan.userSet.text("updatedFrom"))
        assertEquals(listOf("inviteEmailHint"), plan.userRemove)
        assertEquals("invitations/i1", plan.invitationPath)
        assertEquals("operative", plan.invitation.text("role"))
        assertEquals("Gus", plan.invitation.text("firstName"))
        assertEquals("organizations/org1/userEmails/gus@x.test", plan.claimPath)
        assertEquals("g1", plan.claim.text("userId"))
        assertNull(engine.ghostUpgradeWrites(manager, "org1", "g1", ghost, "gus@x.test", "i1", "a1", "a1"))
    }
}
