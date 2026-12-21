package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Signing a toolbox talk (parity A54) against the real packed rulebook: the wrappers ToolboxSigner calls. Expected
 * values are web lib/canonical recordsDocuments.ts and offlinePolicy.ts (and canonical.test.ts "1.8.0 signatures").
 */
@RunWith(AndroidJUnit4::class)
class HealthSafetySignatureRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun aSignatureIsOneMapEntryAndTheSameRow() = runTest {
        val write = engine.healthSafetySignatureWriteFields(
            objOf("""{"issueId":"I1","userId":"U1","signatureId":"S1","status":"signed","readConfirmed":true,"signatureImageBase64":" img ","signedAt":1000}"""),
        )!!
        assertEquals(listOf("signatureRecords", "i1__u1"), write.fieldPath)
        assertEquals(
            objOf("""{"id":"S1","issueId":"I1","userId":"U1","status":"signed","readConfirmed":true,"signatureImageBase64":"img","signedAt":1000}"""),
            write.value,
        )
        assertEquals(write.value, write.arrayRow)
    }

    @Test fun withoutAStoredRowTheKeyIsTheId() = runTest {
        val write = engine.healthSafetySignatureWriteFields(objOf("""{"issueId":"I.1","userId":"User A","status":"signed","signedAt":5}"""))!!
        assertEquals(listOf("signatureRecords", "i_1__user_a"), write.fieldPath)
        assertEquals(JsonPrimitive("i_1__user_a"), write.value["id"])
        assertEquals(JsonPrimitive(true), write.value["readConfirmed"])
    }

    @Test fun noIssueOrPersonNoWrite() = runTest {
        assertNull(engine.healthSafetySignatureWriteFields(objOf("""{"issueId":"","userId":"U1"}""")))
    }

    @Test fun signingIsAllowedOfflineWithTheRulebooksLabel() = runTest {
        assertEquals(OfflineAvailability.ALLOWED_OFFLINE, engine.offlineAvailability("health_safety.sign_toolbox_talk"))
        assertEquals("Signed — will sync when online", engine.healthSafetySignedOfflineLabel())
    }

    @Test fun aCompleteIssueIsWrittenInItsStoredWord() = runTest {
        val stored = objOf("""{"issues":[{"id":"I1","title":"Ladders","status":"awaiting","recipientUserIds":["u1"]}]}""")
        val next = objOf("""{"issues":[{"id":"I1","title":"Ladders","status":"complete","recipientUserIds":["u1"]}]}""")
        val answer = engine.healthSafetyDocumentWriteFields(stored, next) as JsonObject
        val issues = answer["set"]!!.jsonObject["issues"]!!.jsonArray
        assertEquals(JsonPrimitive("completed"), (issues.single() as JsonObject)["status"])
        assertEquals(JsonPrimitive("Ladders"), (issues.single() as JsonObject)["title"])
        // Nothing changed: nothing to write.
        val same = engine.healthSafetyDocumentWriteFields(stored, stored) as JsonObject
        assertEquals(null, (same["set"] as? JsonObject)?.get("issues") as? JsonArray)
    }

    @Test fun removingTheLastIssueWritesTheEmptyListOnlyWhenNamed() = runTest {
        val stored = objOf("""{"issues":[{"id":"I1","title":"Ladders","status":"awaiting"}]}""")
        val next = objOf("""{"issues":[]}""")
        // An empty list without a deliberate removal is an empty or failed load: not written.
        val unnamed = engine.healthSafetyDocumentWriteFields(stored, next) as JsonObject
        assertEquals(null, (unnamed["set"] as? JsonObject)?.get("issues"))
        val named = engine.healthSafetyDocumentWriteFields(stored, next, objOf("""{"issues":["I1"]}""")) as JsonObject
        assertEquals(JsonArray(emptyList()), named["set"]!!.jsonObject["issues"])
    }

    @Test fun removingAnIssueRemovesItsSignaturesOnly() = runTest {
        val stored = objOf(
            """{"signatures":[{"issueId":"I1","userId":"u1","status":"signed"},{"issueId":"I2","userId":"u2","status":"pending"}],
               "signatureRecords":{"i1__u1":{"issueId":"I1","userId":"u1","status":"signed"},"i2__u2":{"issueId":"I2","userId":"u2"}}}""",
        )
        val removal = engine.healthSafetySignatureRemovalWrites(stored, listOf("I1" to null))!!
        assertEquals(listOf(listOf("signatureRecords", "i1__u1")), removal.removeFieldPaths)
        assertEquals(objOf("""{"x":[{"issueId":"I2","userId":"u2","status":"pending"}]}""")["x"], removal.signatures)
    }

    @Test fun nothingToRemoveIsAnEmptyAnswer() = runTest {
        val removal = engine.healthSafetySignatureRemovalWrites(objOf("""{"signatures":[]}"""), listOf("I9" to null))!!
        assertEquals(emptyList<List<String>>(), removal.removeFieldPaths)
        assertNull(removal.signatures)
    }
}
