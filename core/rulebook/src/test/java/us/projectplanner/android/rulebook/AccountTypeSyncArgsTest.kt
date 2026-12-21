package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * `accountTypeSyncState` gets one object `{ person, organizationId, members?, membership? }`, as iOS
 * `CanonicalBusinessEngine.accountTypeSyncState(person:organizationId:members:membershipRole:)` builds it, and its
 * answer is read as given.
 */
class AccountTypeSyncArgsTest {
    private val person = JsonObject(mapOf("id" to JsonPrimitive("U1"), "role" to JsonPrimitive("manager")))

    @Test fun theInputIsOneObjectWithTheMembersMap() {
        assertEquals(
            JsonArray(listOf(JsonObject(mapOf(
                "person" to person,
                "organizationId" to JsonPrimitive("org-a"),
                "members" to JsonObject(mapOf("u1" to JsonPrimitive("admin"))),
            )))),
            accountTypeSyncArgs(person, "org-a", mapOf("u1" to "admin")),
        )
    }

    @Test fun aMembershipRoleIsAddedOnlyWhenGiven() {
        val args = accountTypeSyncArgs(person, "org-a", emptyMap(), membershipRole = "operative")
        val input = args.single() as JsonObject
        assertEquals(JsonObject(mapOf("role" to JsonPrimitive("operative"))), input["membership"])
        assertEquals(JsonObject(emptyMap()), input["members"])
        assertNull((accountTypeSyncArgs(person, "org-a", emptyMap()).single() as JsonObject)["membership"])
    }

    @Test fun noMembersMapLeavesMembersOut() {
        // 1.132.0 row 5: the organisation stores no `members` map, so the input has none (iOS passes nil).
        val input = accountTypeSyncArgs(person, "org-a", null).single() as JsonObject
        assertEquals(setOf("person", "organizationId"), input.keys)
    }

    @Test fun theAnswerIsReadAsGiven() {
        val stale = JsonObject(mapOf(
            "inSync" to JsonPrimitive(false),
            "level" to JsonPrimitive("manager"),
            "membersRole" to JsonPrimitive("admin"),
            "repair" to JsonPrimitive("manager"),
        ))
        assertEquals(AccountTypeSyncState(false, "manager", "admin", "manager"), accountTypeSyncStateOf(stale))
        val same = JsonObject(mapOf("inSync" to JsonPrimitive(true), "level" to JsonNull, "membersRole" to JsonNull, "repair" to JsonNull))
        assertEquals(AccountTypeSyncState(true, null, null, null), accountTypeSyncStateOf(same))
    }

    @Test fun anythingElseIsNoAnswer() {
        assertNull(accountTypeSyncStateOf(null))
        assertNull(accountTypeSyncStateOf(JsonNull))
        assertNull(accountTypeSyncStateOf(JsonObject(emptyMap())))
        assertNull(accountTypeSyncStateOf(JsonObject(mapOf("inSync" to JsonPrimitive("false")))))
    }
}
