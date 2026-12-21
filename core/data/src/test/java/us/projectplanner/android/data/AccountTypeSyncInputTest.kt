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
                "sameEmailUserIds" to JsonArray(emptyList()),
            )),
            AccountTypeSyncInput.subject(reader()),
        )
    }

    @Test fun theSameEmailIdsGoOnTheSubject() {
        // 1.132.0 row 5 (P165): the rule reads the `members` entry under one of these when the person's id has none.
        val ids = JsonArray(listOf(JsonPrimitive("U1-old")))
        assertEquals(ids, AccountTypeSyncInput.subject(reader(), ids)["sameEmailUserIds"])
    }

    @Test fun theSameEmailIdsAreTheFoldsByPerson() {
        val folded = listOf(
            JsonObject(mapOf("id" to JsonPrimitive("U1"), "sameEmailUserIds" to JsonArray(listOf(JsonPrimitive("U1-old"))))),
            JsonObject(mapOf("id" to JsonPrimitive("U2"))),
        )
        assertEquals(
            mapOf("U1" to JsonArray(listOf(JsonPrimitive("U1-old"))), "U2" to JsonArray(emptyList())),
            AccountTypeSyncInput.sameEmailIds(folded),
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
                "sameEmailUserIds" to JsonArray(emptyList()),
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
        assertEquals(AccountTypeSyncInput.Members(mapOf("U1" to "admin", "U2" to "manager")), AccountTypeSyncInput.members(org))
    }

    @Test fun noMembersMapIsAbsentAndNoDocumentIsNone() {
        // 1.132.0 row 5: no `members` map is passed as absent (the rule then flags nobody), as iOS passes nil; before
        // this an empty map was passed, which listed every admin.
        assertEquals(AccountTypeSyncInput.Members(null), AccountTypeSyncInput.members(JsonObject(mapOf("name" to JsonPrimitive("Test Org")))))
        assertEquals(AccountTypeSyncInput.Members(null), AccountTypeSyncInput.members(JsonObject(mapOf("members" to JsonArray(emptyList())))))
        assertEquals(AccountTypeSyncInput.Members(emptyMap()), AccountTypeSyncInput.members(JsonObject(mapOf("members" to JsonObject(emptyMap())))))
        assertNull(AccountTypeSyncInput.members(null))
    }
}
