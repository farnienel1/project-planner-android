package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Delete user wrappers (UserDeleteRules.kt, parity A55, A56; RULEBOOK §11) against the real packed rulebook 1.132.0.
 * Expected values are node's answers for the same inputs.
 */
@RunWith(AndroidJUnit4::class)
class UserDeleteRulesTest {
    private val engine get() = TestEngine.engine

    private val admin = objOf("""{"isSuperAdmin":false,"isAdmin":true,"isManager":false,"isOperativeMode":false}""")
    private val operativeRole = objOf("""{"isSuperAdmin":false,"isAdmin":false,"isManager":false,"isOperativeMode":true}""")

    private fun person(id: String, email: String, role: JsonObject) = userDeletePerson(objOf("""{"id":"$id","email":"$email"}"""), role)

    @Test fun whoMayDeleteIsTheRulebooks() = runTest {
        val a = person("a1", "a@x.test", admin)
        assertEquals(Answered<String>(null), engine.userDeleteRefusal(a, person("o1", "o1@x.test", operativeRole), emptyList(), "a1", false))
        assertEquals(Answered("self"), engine.userDeleteRefusal(a, a, emptyList(), "zz", false))
        assertEquals(Answered("creator"), engine.userDeleteRefusal(a, person("c1", "c@x.test", operativeRole), emptyList(), "c1", false))
        val messages = answered(engine.userDeleteRefusalMessages())
        assertEquals("You cannot delete your own account here.", messages["self"])
    }

    @Test fun thePlanStartsWithTheAccountBatch() = runTest {
        val input = objOf(
            """{"orgId":"org1","user":{"id":"o1","email":"o1@x.test","role":{"isSuperAdmin":false,"isAdmin":false,"isManager":false,"isOperativeMode":true},"formerUserIds":[],"sameEmailUserIds":[],"ghost":false},
               "actorUserId":"a1","platform":"android","roster":[],"bookings":[],"managerSiteBookings":[],"operativeRows":[],"managerRows":[],
               "invitations":[{"id":"inv1","email":"o1@x.test"}],"listedInMembers":true,"actorManagesOperatives":false,
               "nowIso":"2026-12-21T10:00:00.000Z","tz":"Europe/London","formerPerson":null,"formerRows":{}}""",
        )
        val steps = answered(engine.userDeleteWrites(input))
        assertEquals(listOf("account", "invitations"), steps.map { it.step })
        val account = steps[0].writes
        assertEquals("users/o1", account[0].path)
        assertEquals(UserDeleteWrite.DELETE, account[0].op)
        val members = account.single { it.op == UserDeleteWrite.UPDATE }
        assertEquals(listOf("members.o1"), members.deleteFields)
        assertTrue(account.single { it.path == "organizations/org1/memberNames/o1" }.optional)
        assertEquals("invitations/inv1", steps[1].writes.single().path)
    }

    @Test fun formerPersonRecords() = runTest {
        assertEquals(true, engine.formerPersonRecordNeeded(mapOf("bookings" to 0, "leaveRecords" to null)))
        assertEquals(false, engine.formerPersonRecordNeeded(mapOf("bookings" to 0, "leaveRecords" to 0)))
        val record = answered(engine.formerPersonRecordFields(formerPersonUserSource("o1", objOf("""{"firstName":"Olly","surname":"Operative","email":"O1@x.test"}""")), "a1")).value!!
        val fields = record["fields"] as JsonObject
        assertEquals(JsonPrimitive("Olly Operative"), fields["displayName"])
        assertEquals(JsonPrimitive("o1@x.test"), fields["email"])
        assertEquals(JsonArray(listOf(JsonPrimitive("deletedAt"))), record["serverTimestampFields"])
        assertNull(answered(engine.formerPersonRecordFields(formerPersonRowSource("r1", objOf("{}")), "")).value)
        val row = formerPersonRowSource("r1", objOf("""{"email":"x@y.test","userId":"u1"}"""))
        assertEquals(JsonArray(listOf(JsonNull, JsonPrimitive("u1"), JsonNull)), row["linkedIds"])
    }

    @Test fun invitationLookups() = runTest {
        assertEquals(
            listOf(listOf("organizationId" to "org1", "email" to "O1@x.test"), listOf("organizationId" to "org1", "email" to "o1@x.test")),
            engine.invitationListConstraints("org1", "O1@x.test", listOf("a1"), actorManagesOperatives = false),
        )
        assertEquals(true, engine.invitationReadErrorIsSkippable("permission-denied"))
        assertFalse(answered(engine.invitationReadErrorIsSkippable("unavailable")))
    }
}
