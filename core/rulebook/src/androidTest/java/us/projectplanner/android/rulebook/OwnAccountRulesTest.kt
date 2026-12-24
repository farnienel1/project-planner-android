package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The own-account write builders (OwnAccountRules.kt, WorksListRules.kt; wave 3 slice 1) answer from the real packed
 * rulebook: RULEBOOK §1, §12, §13, §14, §21.
 */
@RunWith(AndroidJUnit4::class)
class OwnAccountRulesTest {
    private val engine get() = TestEngine.engine

    /** As iOS `PlannerUIInitials.from`: a single word gives its first two letters (known issue #167). */
    @Test fun initialsAreTwoWordsLettersOrOneWordsFirstTwo() = runTest {
        assertEquals(
            mapOf("Ann Marie Lee" to "AM", "Madonna" to "MA", " " to "?"),
            engine.nameInitials(listOf("Ann Marie Lee", "Madonna", " ", "Madonna")),
        )
    }

    /** As iOS `OrganizationDocumentAbbreviation.display` (the Organisation settings hub's letters, known issue #741). */
    @Test fun threeLettersForAnOrganisation() = runTest {
        assertEquals(
            mapOf("Sarah James Electrical" to "SJE", "Acme Build" to "AB", "Planner" to "PLA", "A B C D" to "ABC"),
            engine.nameInitials(listOf("Sarah James Electrical", "Acme Build", "Planner", "A B C D"), max = 3),
        )
    }

    @Test fun aNewMobileNumberIsTheOnlyFieldSet() = runTest {
        val before = JsonObject(mapOf("mobileNumber" to JsonPrimitive("0700"), "firstName" to JsonPrimitive("Ann")))
        val answer = engine.userProfileWriteFields(before, JsonObject(mapOf("mobileNumber" to JsonPrimitive("0712"))))
        assertNotNull(answer)
        assertEquals(JsonObject(mapOf("mobileNumber" to JsonPrimitive("0712"))), answer!!["set"])
        assertEquals(JsonArray(emptyList()), answer["remove"])
    }

    @Test fun aClearedMobileNumberIsRemovedOnlyWhenStored() = runTest {
        val stored = JsonObject(mapOf("mobileNumber" to JsonPrimitive("0700")))
        val cleared = engine.userProfileWriteFields(stored, JsonObject(mapOf("mobileNumber" to JsonNull)))
        assertEquals(JsonArray(listOf(JsonPrimitive("mobileNumber"))), cleared!!["remove"])
        val none = engine.userProfileWriteFields(JsonObject(emptyMap()), JsonObject(mapOf("mobileNumber" to JsonNull)))
        assertEquals(JsonArray(emptyList()), none!!["remove"])
        assertEquals(JsonObject(emptyMap()), none["set"])
    }

    @Test fun billingDetailsAreTrimmedAndCarryTheWriter() = runTest {
        val answer = engine.sensitiveProfileWriteFields(utrNumber = " 12345 ", vatNumber = "", updatedByUserId = "u1")
        assertEquals(
            SensitiveProfileWrite.Fields(JsonObject(mapOf(
                "utrNumber" to JsonPrimitive("12345"),
                "vatNumber" to JsonPrimitive(""),
                "updatedByUserId" to JsonPrimitive("u1"),
            ))),
            answer,
        )
    }

    @Test fun theFieldsKeptOnlyInThePrivateDocumentAreVatAndUtr() = runTest {
        assertEquals(setOf("utrNumber", "vatNumber"), engine.sensitiveProfileFields()?.toSet())
    }

    @Test fun aValueOverTheMaximumIsRefused() = runTest {
        val max = engine.sensitiveValueMax()
        assertEquals(20, max)
        assertEquals(
            SensitiveProfileWrite.Refused("too_long"),
            engine.sensitiveProfileWriteFields(utrNumber = "1".repeat(21), vatNumber = "", updatedByUserId = "u1"),
        )
        assertEquals(
            SensitiveProfileWrite.Refused("missing_user"),
            engine.sensitiveProfileWriteFields(utrNumber = "1", vatNumber = "", updatedByUserId = " "),
        )
    }

    @Test fun notificationSwitchesAreDottedAndUnknownKeysDropped() = runTest {
        assertEquals(
            JsonObject(mapOf("notificationPreferences.materialOrderCutOff" to JsonPrimitive(false))),
            engine.userNotificationPreferenceFieldPatch(mapOf("materialOrderCutOff" to false, "notAKey" to true)),
        )
    }

    @Test fun thePasswordRuleIsTheRulebooks() = runTest {
        assertEquals(Answered("Password must be at least 8 characters."), engine.passwordPolicyError("short", "ann@example.com"))
        assertEquals(Answered<String>(null), engine.passwordPolicyError("long-enough", "ann@example.com"))
        // The platform owner's developer account needs 10.
        assertEquals(Answered("Password must be at least 10 characters."), engine.passwordPolicyError("ninechars", "info@projectplanner.us"))
        assertEquals(Answered<String>(null), engine.passwordPolicyError("ninechars", null))
    }

    @Test fun aTickAddsAtTheEndAndAnUntickRemovesWithoutCase() = runTest {
        assertEquals(listOf("j1", "j2"), engine.myWorksPicksAfterToggle(listOf("j1"), "j2", picked = true))
        assertEquals(listOf("j2"), engine.myWorksPicksAfterToggle(listOf("J1", "j2"), "j1", picked = false))
        assertEquals(listOf("j1"), engine.myWorksPicksAfterToggle(listOf("j1"), "J1", picked = true).let { it?.map(String::lowercase) })
    }

    @Test fun theMyListWriteIsThatKindsIdsAndUpdatedAt() = runTest {
        val fields = engine.myWorksPicksWriteFields("smallWorks", listOf("a", "A", "b"))
        assertNotNull(fields)
        assertEquals(JsonArray(listOf(JsonPrimitive("a"), JsonPrimitive("b"))), fields!!["smallWorks"])
        assertNull(fields["projects"])
        assertTrue("updatedAt" in fields)
    }

    // `myWorksEmptyActionLabel(kind)`: "Choose small works" for smallWorks, else "Choose projects" (myWorks.ts).
    @Test fun theEmptyMyListButtonLabelIsTheRulebooks() = runTest {
        assertEquals("Choose projects", engine.myWorksEmptyActionLabel("projects"))
        assertEquals("Choose small works", engine.myWorksEmptyActionLabel("smallWorks"))
    }
}
