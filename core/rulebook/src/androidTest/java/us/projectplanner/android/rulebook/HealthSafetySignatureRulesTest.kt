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

    /** 1.198.0: the picture is in the entry alone, never in the row of the array. */
    @Test fun aSignatureIsOneMapEntryAndTheSameRowWithoutThePicture() = runTest {
        val write = engine.healthSafetySignatureWriteFields(
            objOf("""{"issueId":"I1","userId":"U1","signatureId":"S1","status":"signed","readConfirmed":true,"signatureImageBase64":" img ","signedAt":1000}"""),
        )!!
        assertEquals(listOf("signatureRecords", "i1__u1"), write.fieldPath)
        assertEquals(
            objOf("""{"id":"S1","issueId":"I1","userId":"U1","status":"signed","readConfirmed":true,"signatureImageBase64":"img","signedAt":1000}"""),
            write.value,
        )
        assertEquals(JsonObject(write.value - "signatureImageBase64"), write.arrayRow)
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
        assertEquals("no picture of its own", emptyList<String>(), removal.deletePaths)
    }

    /** 1.198.0: a picture kept as a document of its own goes in the same save. */
    @Test fun aRemovedSignaturesPictureIsNamedToo() = runTest {
        val picture = "healthSafety_projects_P1_signature_i1__u1"
        val stored = objOf(
            """{"signatures":[{"issueId":"I1","userId":"U1","status":"signed","signatureImageId":"$picture"},{"issueId":"I2","userId":"U1"}],
               "signatureRecords":{"i1__u1":{"issueId":"I1","userId":"U1","signatureImageId":"$picture"}}}""",
        )
        assertEquals(listOf("settings/$picture"), engine.healthSafetySignatureRemovalWrites(stored, listOf("I1" to null))!!.deletePaths)
        assertEquals("another talk's", emptyList<String>(), engine.healthSafetySignatureRemovalWrites(stored, listOf("I2" to "u1"))!!.deletePaths)
    }

    @Test fun howASignatureIsDrawn() = runTest {
        assertEquals(HealthSafetySignatureImageSpec(maxWidth = 280, maxHeight = 90, levels = 4, maxBase64Length = 6000), engine.healthSafetySignatureImageSpec())
    }

    @Test fun whereASignaturesPictureIs() = runTest {
        val picture = "healthSafety_projects_P1_signature_i1__u1"
        val parsed = engine.parseHealthSafetyDocument(
            objOf("""{"issues":[{"id":"I1","talkId":"T1"}],"signatures":[{"id":"S1","issueId":"I1","userId":"U1","status":"signed","signatureImageId":"$picture"}]}"""), "p1", "Europe/London",
        )!!["signatures"]!!.jsonArray.single().jsonObject
        assertEquals("the reader gives the picture's id", JsonPrimitive(picture), parsed["signatureImageId"])
        assertEquals(
            listOf(
                HealthSafetySignaturePicture(path = "settings/$picture"),
                HealthSafetySignaturePicture(base64 = "aW5r"),
                HealthSafetySignaturePicture(), HealthSafetySignaturePicture(), HealthSafetySignaturePicture(),
            ),
            engine.healthSafetySignaturePictures(listOf(
                parsed,
                objOf("""{"status":"signed","issueId":"I1","signatureImageBase64":"aW5r"}"""),
                objOf("""{"status":"pending","issueId":"I1","signatureImageBase64":"aW5r"}"""),
                objOf("""{"status":"signed","issueId":"I1"}"""),
                // Another talk's picture is not theirs.
                objOf("""{"status":"signed","issueId":"I2","signatureImageId":"$picture"}"""),
            )),
        )
    }

    /** RULEBOOK §39: nobody has signed it; one person, only while it has not gone out. */
    @Test fun aTalkIsTakenBackOnlyWhileNobodyHasSignedIt() = runTest {
        val now = 1_797_811_200_000L
        val issues = listOf(objOf("""{"id":"i1"}"""), objOf("""{"id":"I2"}"""), objOf("""{"id":"I3","publishAtMs":${now + 1}}"""))
        val signatures = listOf(
            objOf("""{"id":"S1","issueId":"I1","userId":"U1","status":"signed","signatureImageBase64":"aW5r"}"""),
            objOf("""{"id":"S2","issueId":"I2","userId":"U1","status":"pending"}"""), objOf("""{"id":"S3","issueId":"I3","userId":"U1","status":"pending"}"""),
        )
        assertEquals(listOf("signed", null, null), engine.toolboxTalkTakeBackRefusals(issues, signatures, now))
        assertEquals(listOf("signed", "sent", null), engine.toolboxTalkTakeBackRefusals(issues, signatures, now, "U1"))
    }

    @Test fun theWordsOfTakingATalkBackAndOfAFullPage() = runTest {
        assertEquals(
            ToolboxTakeBackCopy(
                remove = "Remove", cancelTalk = "Cancel Toolbox Talk",
                removeQuestion = "Remove this toolbox talk?", removeText = "Nobody it was sent to is asked to sign it any more. This cannot be undone.",
                cancelQuestion = "Cancel this toolbox talk?", cancelText = "It does not go out, and nobody is asked to sign it. This cannot be undone.",
                personQuestion = "Remove from this talk?", personText = "will not be asked to sign it.", keep = "Keep",
                refusals = mapOf(
                    "signed" to "Somebody has signed this talk, so it stays.",
                    "sent" to "This talk has been sent, so nobody can be taken off it.",
                ),
                notSaved = "This was not saved. Check your connection, then try again.",
            ),
            engine.toolboxTakeBackCopy(),
        )
        assertEquals("This job's Health & Safety page is full. Nothing was saved. Please contact support.", engine.healthSafetyPageFullMessage())
    }

    @Test fun nothingToRemoveIsAnEmptyAnswer() = runTest {
        val removal = engine.healthSafetySignatureRemovalWrites(objOf("""{"signatures":[]}"""), listOf("I9" to null))!!
        assertEquals(emptyList<List<String>>(), removal.removeFieldPaths)
        assertNull(removal.signatures)
    }
}
