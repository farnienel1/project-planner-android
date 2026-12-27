package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * `accountTypeSyncState` and `ACCOUNT_TYPE_OUT_OF_SYNC_MESSAGE` against the real packed script (parity A55, RULEBOOK
 * §11 1.12.2). iOS: `CanonicalBusinessEngine.accountTypeSyncState` / `accountTypeOutOfSyncMessage`, the same cases as
 * iOS `Rulebook1130Tests.testAccountTypeSyncStateFindsAPartlySavedType` plus a few more. Every expected value was
 * checked in node against the packed `canonical-business.js` (rulebook 1.122.2).
 */
@RunWith(AndroidJUnit4::class)
class AccountTypeSyncStateRulesTest {
    private val engine get() = TestEngine.engine

    /** As iOS `managerSubject`: the level flags at the top level and under `permissions`. */
    private fun subject(
        id: String = "U1",
        organizationId: String = "ORG-A",
        role: String = "manager",
        flags: Map<String, Boolean> = mapOf("adminAccess" to false, "manager" to true, "operativeMode" to false),
    ): JsonObject {
        val toggles = flags.mapValues { JsonPrimitive(it.value) }
        return JsonObject(
            toggles + mapOf<String, JsonElement>(
                "permissions" to JsonObject(toggles),
                "role" to JsonPrimitive(role),
                "isSuperAdmin" to JsonPrimitive(false),
                "id" to JsonPrimitive(id),
                "organizationId" to JsonPrimitive(organizationId),
            ),
        )
    }

    private val admin = subject(role = "admin", flags = mapOf("adminAccess" to true))
    private val operative = subject(role = "operative", flags = mapOf("operativeMode" to true, "manager" to false))

    @Test fun aPartlySavedTypeIsFound() = runTest {
        assertEquals(AccountTypeSyncState(false, "manager", "admin", "manager"), engine.accountTypeSyncState(subject(), "org-a", mapOf("u1" to "admin")))
        assertEquals(AccountTypeSyncState(false, "operative", "manager", "operative"), engine.accountTypeSyncState(operative, "org-a", mapOf("U1" to "manager")))
    }

    @Test fun theSameTypeIsInSync() = runTest {
        assertEquals(AccountTypeSyncState(true, "manager", "manager", null), engine.accountTypeSyncState(subject(), "org-a", mapOf("U1" to "manager")))
    }

    /** 1.200.0 (§11): somebody who joined by an invitation has no entry, an admin too; a membership that says otherwise still counts. */
    @Test fun noMembersEntryAloneIsNoMismatch() = runTest {
        assertEquals(AccountTypeSyncState(true, "manager", null, null), engine.accountTypeSyncState(subject(), "org-a", emptyMap()))
        assertEquals(AccountTypeSyncState(true, "admin", null, null), engine.accountTypeSyncState(admin, "org-a", emptyMap()))
        assertEquals(AccountTypeSyncState(false, "admin", null, "admin"), engine.accountTypeSyncState(admin, "org-a", emptyMap(), membershipRole = "manager"))
    }

    @Test fun noMembersMapFlagsNobody() = runTest {
        // 1.132.0 row 5: `members` left out (the organisation stores no map), as iOS passes nil. Checked in node (1.132.0).
        assertEquals(AccountTypeSyncState(true, null, null, null), engine.accountTypeSyncState(admin, "org-a", null))
        assertEquals(listOf(true, true), engine.accountTypeSyncStates(listOf(admin, subject()), "org-a", null)!!.map { it.inSync })
    }

    @Test fun aSameEmailIdsEntryIsReadWhenTheIdHasNone() = runTest {
        // 1.132.0 row 5 (P165): `members` keyed under a same-email id. Checked in node (1.132.0).
        val withOld = JsonObject(subject() + ("sameEmailUserIds" to JsonArray(listOf(JsonPrimitive("U1-old")))))
        assertEquals(AccountTypeSyncState(true, "manager", null, null), engine.accountTypeSyncState(subject(), "org-a", mapOf("u1-old" to "admin")))
        assertEquals(AccountTypeSyncState(false, "manager", "admin", "manager"), engine.accountTypeSyncState(withOld, "org-a", mapOf("u1-old" to "admin")))
        // The person's own entry comes first.
        assertEquals(AccountTypeSyncState(true, "manager", "manager", null), engine.accountTypeSyncState(withOld, "org-a", mapOf("U1" to "manager", "u1-old" to "admin")))
    }

    @Test fun anotherCompanysProfileIsNotCompared() = runTest {
        assertEquals(AccountTypeSyncState(true, null, null, null), engine.accountTypeSyncState(subject(organizationId = "ORG-B"), "org-a", mapOf("u1" to "admin")))
    }

    @Test fun aMembershipRoleIsComparedWhenGiven() = runTest {
        assertEquals(
            AccountTypeSyncState(false, "manager", "manager", "manager"),
            engine.accountTypeSyncState(subject(), "org-a", mapOf("u1" to "manager"), membershipRole = "operative"),
        )
    }

    @Test fun manyPeopleAreAskedInOrder() = runTest {
        val members = mapOf("U1" to "admin", "U2" to "manager")
        val answers = engine.accountTypeSyncStates(listOf(subject(id = "U1"), subject(id = "U2"), subject(id = "U3")), "org-a", members)!!
        assertEquals(listOf(false, true, true), answers.map { it.inSync })
        assertEquals(emptyList<AccountTypeSyncState>(), engine.accountTypeSyncStates(emptyList(), "org-a", members))
    }

    @Test fun theMessageIsTheRulebooks() = runTest {
        assertEquals(
            "This person's user type was only partly saved. Press Save to finish it on every record.",
            engine.accountTypeOutOfSyncMessage(),
        )
    }
}
