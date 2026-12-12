package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The inputs of `accountTypeSyncState`, built as iOS `AppUser.accountTypeSubject` and `organizationMembersSnapshot` build them. */
class AccountTypeSyncInputTest {
    private fun reader(vararg extra: Pair<String, Any?>): JsonObject {
        val base = mapOf(
            "id" to JsonPrimitive("U1"),
            "email" to JsonPrimitive("u1@example.test"),
            "displayName" to JsonPrimitive("Una One"),
            "organizationId" to JsonPrimitive("org-a"),
            "role" to JsonPrimitive("manager"),
            "isSuperAdmin" to JsonPrimitive(false),
            "employmentType" to JsonPrimitive("paye"),
            "permissions" to JsonObject(mapOf(
                "adminAccess" to JsonPrimitive(false),
                "manager" to JsonPrimitive(true),
                "operativeMode" to JsonPrimitive(false),
                "projects" to JsonPrimitive(true),
            )),
        )
        return JsonObject(base + extra.associate { (k, v) -> k to (v as? kotlinx.serialization.json.JsonElement ?: JsonNull) })
    }

    @Test fun theSubjectIsThePermissionSubjectWithIdAndOrganisation() {
        val toggles = mapOf(
            "adminAccess" to JsonPrimitive(false),
            "manager" to JsonPrimitive(true),
            "operativeMode" to JsonPrimitive(false),
            "projects" to JsonPrimitive(true),
        )
        assertEquals(
            JsonObject(toggles + mapOf(
                "permissions" to JsonObject(toggles),
                "role" to JsonPrimitive("manager"),
                "isSuperAdmin" to JsonPrimitive(false),
                "employmentType" to JsonPrimitive("paye"),
                "id" to JsonPrimitive("U1"),
                "organizationId" to JsonPrimitive("org-a"),
            )),
            AccountTypeSyncInput.subject(reader()),
        )
    }

    @Test fun onlyTrueOrFalseTogglesArePassed() {
        val subject = AccountTypeSyncInput.subject(reader("permissions" to JsonObject(mapOf(
            "adminAccess" to JsonPrimitive(true),
            "note" to JsonPrimitive("yes"),
            "list" to JsonArray(emptyList()),
        ))))
        assertEquals(JsonObject(mapOf("adminAccess" to JsonPrimitive(true))), subject["permissions"])
        assertEquals(JsonPrimitive(true), subject["adminAccess"])
        assertNull(subject["note"])
        assertNull(subject["list"])
    }

    @Test fun anEmptyRoleOrEmploymentIsLeftOutAndSuperAdminDefaultsToFalse() {
        val subject = AccountTypeSyncInput.subject(JsonObject(mapOf(
            "id" to JsonPrimitive("U2"),
            "role" to JsonPrimitive(""),
            "employmentType" to JsonNull,
        )))
        assertEquals(
            JsonObject(mapOf(
                "permissions" to JsonObject(emptyMap()),
                "isSuperAdmin" to JsonPrimitive(false),
                "id" to JsonPrimitive("U2"),
            )),
            subject,
        )
    }

    @Test fun theDisplayFieldsAreNotPassed() {
        val subject = AccountTypeSyncInput.subject(reader())
        assertNull(subject["email"])
        assertNull(subject["displayName"])
    }

    @Test fun membersKeepsOnlyTextRoles() {
        val org = JsonObject(mapOf(
            "name" to JsonPrimitive("Test Org"),
            "members" to JsonObject(mapOf(
                "U1" to JsonPrimitive("admin"),
                "U2" to JsonPrimitive("manager"),
                "U3" to JsonObject(mapOf("role" to JsonPrimitive("admin"))),
                "U4" to JsonPrimitive(true),
            )),
        ))
        assertEquals(mapOf("U1" to "admin", "U2" to "manager"), AccountTypeSyncInput.members(org))
    }

    @Test fun noMembersFieldIsAnEmptyMapAndNoDocumentIsNone() {
        assertEquals(emptyMap<String, String>(), AccountTypeSyncInput.members(JsonObject(mapOf("name" to JsonPrimitive("Test Org")))))
        assertNull(AccountTypeSyncInput.members(null))
    }
}
