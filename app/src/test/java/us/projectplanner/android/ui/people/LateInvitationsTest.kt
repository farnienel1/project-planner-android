package us.projectplanner.android.ui.people

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.Session

/** Invitations that failed once Edit user had been left: each told once, to who sent it, in the organisation it was sent in. */
class LateInvitationsTest {
    private val ada = Session("a1", "a@x.test", "org1", "Org", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))

    @Test
    fun eachIsToldOnceInTurn() = runTest {
        val late = LateInvitations()
        assertNull(late.first(ada).first())
        late.failed(ada, "Gus Ghost", "500")
        late.failed(ada, "Gia Ghost", "501")
        val gus = late.first(ada).first()!!
        assertEquals("Gus Ghost" to "500", gus.person to gus.why)
        late.told(gus)
        val gia = late.first(ada).first()!!
        assertEquals("Gia Ghost" to "501", gia.person to gia.why)
        late.told(gia)
        assertNull(late.first(ada).first())
    }

    @Test
    fun nobodyElseAndNoOtherOrganisationIsTold() = runTest {
        val late = LateInvitations()
        late.failed(ada, "Gus Ghost", "500")
        assertNull(late.first(ada.copy(uid = "b1")).first())
        assertNull(late.first(ada.copy(organizationId = "org2")).first())
        assertEquals("Gus Ghost", late.first(ada).first()?.person)
    }
}
