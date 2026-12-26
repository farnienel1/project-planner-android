package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The "Report this file" wrappers (FileReportRules.kt, parity A24 / D1) answer from the real packed rulebook (RULEBOOK
 * §24, web `lib/canonical/fileReports.ts`). Each answer here is also canned in core:data's `file-report-canned.json`
 * (FileReporterTest), so a rulebook sync that changes one fails here first.
 */
@RunWith(AndroidJUnit4::class)
class FileReportRulesTest {
    private val engine get() = TestEngine.engine

    private val taskFile = "organizations/org1/tasks/task1/files/quote.pdf"

    private fun input(storagePath: String = taskFile, fileName: String = "quote.pdf", reason: String = "wrong_file", details: String = "  Not this job  ", surface: String = "task_attachment") =
        FileReportInput("org1", storagePath, surface, "task1", fileName, reason, details, "u1")

    @Test fun theSheetsWordsAndLimit() = runTest {
        assertEquals("Report a problem with this file", engine.fileReportLinkLabel())
        assertEquals(listOf("copyright", "personal_data", "offensive", "wrong_file", "other"), engine.fileReportReasons())
        assertEquals(1000, engine.fileReportDetailsMax())
        assertEquals("Thanks — an admin will review this.", engine.fileReportSentCopy())
        assertEquals("Copyright or someone else’s work", engine.fileReportReasonCopy("copyright"))
        assertEquals("Personal information that should not be shared", engine.fileReportReasonCopy("personal_data"))
        assertEquals("Offensive or inappropriate", engine.fileReportReasonCopy("offensive"))
        assertEquals("Wrong file or wrong job", engine.fileReportReasonCopy("wrong_file"))
        assertEquals("Something else", engine.fileReportReasonCopy("other"))
        assertEquals("Pending sync", engine.offlinePendingSyncLabel())
    }

    @Test fun theSurfacesAreTheRulebooks() = runTest {
        for (surface in listOf("site_audit", "task_attachment", "health_safety", "deadline", "variation_evidence", "qualification_certificate")) {
            assertTrue(surface, engine.fileReportAllowed(surface, "u1", uploadedByUserId = "u2", ownerUserId = "u2")!!)
        }
        assertFalse(engine.fileReportAllowed("timesheet", "u1", uploadedByUserId = "u2", ownerUserId = "u2")!!)
        assertTrue("no names needed", engine.fileReportAllowed("task_attachment", null)!!)
    }

    /** 1.187.0: every sample of the contract, `uploading` included (evidence still uploading: no; one's own certificate: yes). */
    @Test fun whoMayReportWhatIsTheContracts() = runTest {
        val samples = (TestEngine.json("CrossPlatformContract.json") as JsonObject).getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == "fileReportAllowed" }
        assertEquals(12, samples.size)
        assertTrue("one still uploading", samples.any { it.getValue("input").jsonObject["uploading"]?.jsonPrimitive?.booleanOrNull == true })
        for (sample in samples) {
            val input = sample.getValue("input").jsonObject
            fun text(key: String) = input[key]?.jsonPrimitive?.contentOrNull
            val answer = engine.fileReportAllowed(
                text("surface")!!, text("viewerUserId"), text("uploadedByUserId"), text("ownerUserId"),
                uploading = input["uploading"]?.jsonPrimitive?.booleanOrNull == true,
            )
            assertEquals(sample.getValue("name").jsonPrimitive.content, sample.getValue("expected").jsonPrimitive.boolean, answer)
        }
    }

    @Test fun ownEvidenceIsNotOfferedAndOnesOwnCertificateIs() = runTest {
        assertFalse(engine.fileReportAllowed("variation_evidence", "u1", uploadedByUserId = "u1")!!)
        assertTrue(engine.fileReportAllowed("variation_evidence", "u1", uploadedByUserId = "")!!)
        assertTrue(engine.fileReportAllowed("qualification_certificate", "u1", ownerUserId = "u1")!!)
        assertFalse(engine.fileReportAllowed("qualification_certificate", "u1", ownerUserId = "u1", uploading = true)!!)
        assertFalse(engine.fileReportAllowed("variation_evidence", "u1", uploadedByUserId = "u2", uploading = true)!!)
    }

    @Test fun anUnknownHolderIsNotOffered() = runTest {
        assertFalse(engine.fileReportAllowed("qualification_certificate", "u1")!!)
        assertFalse(engine.fileReportAllowed("qualification_certificate", null, ownerUserId = "u2")!!)
    }

    @Test fun theStoragePathsTheCannedTestsUse() = runTest {
        val bucket = "https://firebasestorage.googleapis.com/v0/b/pp-test.appspot.com/o/"
        assertEquals(taskFile, engine.fileReportStoragePath("${bucket}organizations%2Forg1%2Ftasks%2Ftask1%2Ffiles%2Fquote.pdf?alt=media&token=abc")!!.value)
        assertEquals("organizations/org1/tasks/task1/images/photo1.jpg", engine.fileReportStoragePath("gs://pp-test.appspot.com/organizations/org1/tasks/task1/images/photo1.jpg")!!.value)
        assertEquals("organizations/org2/tasks/task9/files/x.pdf", engine.fileReportStoragePath("organizations/org2/tasks/task9/files/x.pdf")!!.value)
        assertEquals(null, engine.fileReportStoragePath("https://files.example.com/a.pdf")!!.value)
    }

    @Test fun theDocumentIsTheBuildersFieldsWithoutCreatedAt() = runTest {
        val write = engine.fileReportWriteFields(input()) as FileReportWrite.Fields
        assertEquals(
            JsonObject(
                mapOf(
                    "organizationId" to JsonPrimitive("org1"),
                    "storagePath" to JsonPrimitive(taskFile),
                    "surface" to JsonPrimitive("task_attachment"),
                    "parentId" to JsonPrimitive("task1"),
                    "fileName" to JsonPrimitive("quote.pdf"),
                    "reason" to JsonPrimitive("wrong_file"),
                    "details" to JsonPrimitive("Not this job"),
                    "reportedByUserId" to JsonPrimitive("u1"),
                    "status" to JsonPrimitive("open"),
                ),
            ),
            write.fields,
        )
        assertFalse("the app adds createdAt (server time)", "createdAt" in write.fields)
        assertEquals("organizations/org1/fileReports", engine.fileReportCollectionPath("org1"))
    }

    @Test fun anEmptyNameIsThePathsLastPart() = runTest {
        val write = engine.fileReportWriteFields(input(storagePath = "organizations/org1/tasks/task1/images/photo1.jpg", fileName = "", reason = "personal_data", details = "")) as FileReportWrite.Fields
        assertEquals(JsonPrimitive("photo1.jpg"), write.fields["fileName"])
    }

    @Test fun theRulebookRefusesABadInput() = runTest {
        assertEquals(FileReportWrite.Refused("bad_path"), engine.fileReportWriteFields(input(storagePath = "organizations/org2/tasks/task9/files/x.pdf")))
        assertEquals(FileReportWrite.Refused("bad_reason"), engine.fileReportWriteFields(input(reason = "spam")))
        assertEquals(FileReportWrite.Refused("bad_surface"), engine.fileReportWriteFields(input(surface = "timesheet")))
    }

    @Test fun reportingIsOnlineOnlyUntilP71ListsIt() = runTest {
        assertEquals(OfflineAvailability.ONLINE_ONLY, engine.offlineAvailability("files.report"))
        assertEquals("Connect to the internet to change this", engine.offlineOnlineOnlyMessage())
    }
}
