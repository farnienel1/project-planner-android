package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Putting a RAMS, a document or a company's own talk on a job, and taking one person off a scheduled talk (parity A54),
 * against the real packed rulebook: the wrappers `HealthSafetyUploads` and `ToolboxRecipientRemover` call. Expected
 * values are web lib/canonical jobFilePaths.ts, uploadPolicy.ts, offlinePolicy.ts and recordsDocuments.ts.
 */
@RunWith(AndroidJUnit4::class)
class HealthSafetyUploadRulesTest {
    private val engine get() = TestEngine.engine

    private suspend fun path(folder: HealthSafetyFolder, job: String = "P1", file: String = "Roof RAMS.PDF") =
        engine.healthSafetyJobFilePath("org1", job, folder, "u1", file, 1_796_115_600_000)

    @Test fun eachKindOfFileHasItsFolder() = runTest {
        assertEquals("organizations/org1/healthSafety/P1/rams/u1_1796115600000.pdf", path(HealthSafetyFolder.RAMS))
        assertEquals("organizations/org1/healthSafety/P1/other/u1_1796115600000.jpg", path(HealthSafetyFolder.OTHER, file = "site.jpg"))
        assertEquals("organizations/org1/healthSafety/P1/talks/u1_1796115600000.pdf", path(HealthSafetyFolder.TALKS, file = "talk.pdf"))
        assertNull("a job id that can't be a folder", path(HealthSafetyFolder.RAMS, job = "a/b"))
    }

    @Test fun aTalkNeedsThePdfTypeUploadAllowedAnswers() = runTest {
        val head = "%PDF-1.4\n".toByteArray()
        assertEquals(engine.uploadPdfContentType(), engine.uploadAllowed("health_safety", "talk.pdf", "application/pdf", 9, head)!!.contentType)
        val word = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        assertEquals("a Word file is refused, whatever iOS's sheet says", false, engine.uploadAllowed("health_safety", "a.docx", word, 9, null)!!.allowed)
    }

    @Test fun uploadingIsOnlineOnly() = runTest {
        assertEquals(OfflineAvailability.ONLINE_ONLY, engine.offlineAvailability("health_safety.upload_document"))
    }

    @Test fun aRowWithOnlyWhatThePersonGaveReadsWithTheRulebooksDefaults() = runTest {
        val at = """{"seconds":1796115600,"nanoseconds":0}"""
        val page = engine.parseHealthSafetyDocument(
            objOf(
                """{
                "ramsDocuments":[{"id":"R1","title":"Roof RAMS","uploadedAt":$at,"reviewDate":$at,"fileURL":"https://f/1","fileName":"a.pdf"}],
                "otherDocuments":[{"id":"O1","title":"COSHH","category":"site_wide","issuableToClient":true,"uploadedAt":$at}],
                "talks":[{"id":"T1","title":"Ours","category":"Roofing","trades":["Roofing"],"purpose":"Why","source":"uploaded","ownerOrganizationId":"org1","updatedAt":$at,"fileURL":"https://f/2"}]
                }""",
            ),
            "P1", "Europe/London",
        )!!
        fun row(name: String) = page.getValue(name).jsonArray.single().jsonObject
        val rams = row("ramsDocuments")
        assertEquals(listOf("General", "live", "1", "https://f/1"), listOf(rams.text("trade"), rams.text("status"), (rams["version"] as JsonPrimitive).content, rams.text("fileURL")))
        val other = row("otherDocuments")
        assertEquals(listOf("site_wide", "true"), listOf(other.text("category"), (other["issuableToClient"] as JsonPrimitive).content))
        val talk = row("talks")
        assertEquals(listOf("uploaded", "Why", "https://f/2"), listOf(talk.text("source"), talk.text("purpose"), talk.text("fileURL")))
    }

    private fun samples(function: String): List<JsonObject> = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }.filter { it["function"] == JsonPrimitive(function) }.also { assertTrue("the contract has samples of $function", it.isNotEmpty()) }

    /** P709 (1.184.0): what an upload stores, null when it is stored already. */
    @Test fun aNewRowIsTheRulebooks() = runTest {
        for (function in listOf("newRamsDocument", "newOtherHealthSafetyDocument", "newCompanyToolboxTalk")) samples(function).forEach { sample ->
            val input = sample.getValue("args").jsonArray[0].jsonObject
            val answer = when (function) {
                "newRamsDocument" -> engine.newRamsDocument(input)
                "newOtherHealthSafetyDocument" -> engine.newOtherHealthSafetyDocument(input)
                else -> engine.newCompanyToolboxTalk(input)
            }
            val wanted = (sample["expected"] as? JsonObject)?.let { expected ->
                NewHealthSafetyRow(expected.getValue("row").jsonObject, expected.getValue("timestampFields").jsonArray.map { (it as JsonPrimitive).content })
            }
            assertEquals("$function: ${sample["name"]}", Maybe(wanted), answer)
        }
    }

    @Test fun aRamsStatusIsOneWordForEveryApp() = runTest {
        val cases = samples("ramsDocumentStatus")
        val wanted = cases.map { it.getValue("expected").jsonObject }.map { RamsDocumentStatus(it.text("text")!!, it["active"] == JsonPrimitive(true)) }
        assertEquals(wanted, engine.ramsDocumentStatuses(cases.map { (it.getValue("args").jsonArray[0] as JsonPrimitive).content }))
    }

    @Test fun aStoredInstantInARowComesBackAsItWas() = runTest {
        val stored = objOf("""{"ramsDocuments":[{"id":"R1","title":"Old","uploadedAt":{"seconds":5,"nanoseconds":7}}]}""")
        val next = objOf("""{"ramsDocuments":[{"id":"N","title":"New","uploadedAt":{"seconds":9,"nanoseconds":0}},{"id":"R1","title":"Old","uploadedAt":{"seconds":5,"nanoseconds":7}}]}""")
        for (before in listOf(stored, null)) {
            val answer = engine.healthSafetyDocumentWriteFields(before, next) as JsonObject
            assertEquals(next, answer["set"])
            assertTrue(answer.getValue("remove").jsonArray.isEmpty())
        }
    }

    @Test fun onePersonsSignatureLeavesAndTheTalkStaysScheduled() = runTest {
        val stored = objOf(
            """{"signatures":[{"id":"S1","issueId":"I1","userId":"Uma","status":"pending"},{"id":"S2","issueId":"I1","userId":"Vic","status":"pending"}],
            "signatureRecords":{"i1__uma":{"issueId":"I1","userId":"Uma"},"i1__vic":{"issueId":"I1","userId":"Vic"}}}""",
        )
        val removal = engine.healthSafetySignatureRemovalWrites(stored, listOf("I1" to "Uma"))!!
        assertEquals(listOf(listOf("signatureRecords", "i1__uma")), removal.removeFieldPaths)
        assertEquals(listOf("S2"), removal.signatures!!.map { it.jsonObject.text("id") })
        val issue = objOf("""{"id":"I1","status":"scheduled","recipientUserIds":["Vic"]}""")
        assertEquals(listOf("scheduled"), engine.healthSafetyIssueStatuses(listOf(issue), removal.signatures!!.map { it.jsonObject }))
        // Somebody who has signed, asked about alone, in another spelling of their id: their other talk does not count.
        val alone = objOf("""{"id":"i1","status":"scheduled","recipientUserIds":["uma"]}""")
        val hers = listOf(objOf("""{"issueId":"I0","userId":"Uma","status":"pending"}"""), objOf("""{"issueId":"I1","userId":"Uma","status":"signed"}"""))
        assertEquals(listOf("complete"), engine.healthSafetyIssueStatuses(listOf(alone), hers))
    }

    @Test fun anOldNoticesTalkNamesTheJobThatHoldsIt() = runTest {
        val candidates = listOf(
            HealthSafetyJobDocuments("P1", "projects", listOf(null, objOf("""{"issues":[{"id":"I1"}]}"""))),
            HealthSafetyJobDocuments("S1", "smallWorks", listOf(objOf("""{"issues":[{"id":"I2"}]}"""), objOf("{}"))),
        )
        assertEquals("S1", engine.healthSafetyIssueJob("i2", candidates)!!.value!!.jobId)
        assertEquals("projects", engine.healthSafetyIssueJob("I1", candidates)!!.value!!.collection)
        assertNull(engine.healthSafetyIssueJob("I9", candidates)!!.value)
    }
}
