package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The stored-file wrappers the in-app viewers use (StoredFileRules.kt, parity A24) answer from the real packed rulebook:
 * RULEBOOK §24 "Where files live" (`storedFileKind`), the file report path (`fileReportStoragePath`) and links
 * (`safeExternalUrl`, AccountRules.kt).
 */
@RunWith(AndroidJUnit4::class)
class StoredFileRulesTest {
    private val engine get() = TestEngine.engine

    private val bucket = "https://firebasestorage.googleapis.com/v0/b/pp-test.appspot.com/o/"

    @Test fun aDownloadLinkGsLinkOrBarePathNamesItsObject() = runTest {
        assertEquals(
            "organizations/org1/healthSafety/job1/rams/a.pdf",
            engine.fileReportStoragePath("${bucket}organizations%2Forg1%2FhealthSafety%2Fjob1%2Frams%2Fa.pdf?alt=media&token=t")!!.value,
        )
        assertEquals("organizations/org1/tasks/t1/files/x.pdf", engine.fileReportStoragePath("gs://pp-test.appspot.com/organizations/org1/tasks/t1/files/x.pdf")!!.value)
        assertEquals("organizations/org1/compliance/u_1.pdf", engine.fileReportStoragePath("organizations/org1/compliance/u_1.pdf")!!.value)
    }

    @Test fun otherLinksNameNoObject() = runTest {
        assertNull(engine.fileReportStoragePath("https://files.example.com/a.pdf")!!.value)
        assertNull(engine.fileReportStoragePath("file:///var/mobile/a.pdf")!!.value)
        assertNull(engine.fileReportStoragePath(null)!!.value)
        assertNull(engine.fileReportStoragePath("")!!.value)
    }

    @Test fun eachFolderHasItsKind() = runTest {
        val rams = engine.storedFileKind("organizations/org1/healthSafety/job1/rams/a.pdf")!!.value!!
        assertEquals("health_safety", rams.kind)
        assertEquals("org1", rams.organizationId)
        assertEquals("a.pdf", rams.objectName)
        assertNull(rams.ownerUserId)
        assertEquals("task_attachment", engine.storedFileKind("organizations/org1/tasks/t1/files/x.pdf")!!.value!!.kind)
        assertEquals("qualification_certificate", engine.storedFileKind("organizations/org1/operatives/op1/qualifications/q1/certificates/c.jpg")!!.value!!.kind)
        assertEquals("org_compliance_document", engine.storedFileKind("organizations/org1/compliance/u_1.pdf")!!.value!!.kind)
        val claim = engine.storedFileKind("organizations/org1/payeClaims/u1/r.jpg")!!.value!!
        assertEquals("paye_claim_evidence", claim.kind)
        assertEquals("u1", claim.ownerUserId)
    }

    @Test fun aPathNoRuleAllowsHasNoKind() = runTest {
        assertNull(engine.storedFileKind("rams.pdf")!!.value)
        assertNull(engine.storedFileKind("organizations/org1/weird/x.pdf")!!.value)
        assertNull(engine.storedFileKind("organizations/org1/../org2/tasks/t/x.pdf")!!.value)
    }

    /** A saved link that lost its access key: the server would refuse it, so a fresh one is asked for (P78). */
    @Test fun aLinkWithoutItsKeyIsReadThroughStorage() = runTest {
        val stored = "${bucket}organizations%2Forg1%2FhealthSafety%2Fjob1%2Fother%2Fcoshh.pdf?alt=media"
        assertEquals(StoredFileTarget.Storage("organizations/org1/healthSafety/job1/other/coshh.pdf"), engine.storedFileTarget(stored)!!.value)
        assertEquals(StoredFileTarget.Url("$stored&token=abc"), engine.storedFileTarget("$stored&token=abc")!!.value)
        assertEquals(StoredFileTarget.Url("https://files.example.com/a.pdf"), engine.storedFileTarget("https://files.example.com/a.pdf")!!.value)
    }

    @Test fun gsAndBarePathsAreStorage() = runTest {
        val path = "organizations/org1/healthSafety/job1/rams/old.pdf"
        assertEquals(StoredFileTarget.Storage(path), engine.storedFileTarget("gs://pp-test.appspot.com/$path")!!.value)
        assertEquals(StoredFileTarget.Storage(path), engine.storedFileTarget(path)!!.value)
        assertEquals("the canned tests' bare name", StoredFileTarget.Storage("rams.pdf"), engine.storedFileTarget("rams.pdf")!!.value)
    }

    @Test fun nothingToOpen() = runTest {
        for (ref in listOf(null, "", "file:///var/mobile/a.pdf", "http://files.example.com/a.pdf", "ftp://files.example.com/a.pdf")) {
            assertNull("$ref", engine.storedFileTarget(ref)!!.value)
        }
    }

    @Test fun onlyHttpsLinksOpen() = runTest {
        assertEquals("https://files.example.com/a.pdf", engine.safeExternalUrl(" https://files.example.com/a.pdf ")!!.value)
        assertNull(engine.safeExternalUrl("http://files.example.com/a.pdf")!!.value)
        assertNull(engine.safeExternalUrl("gs://pp-test.appspot.com/organizations/org1/a.pdf")!!.value)
        assertNull(engine.safeExternalUrl("javascript:alert(1)")!!.value)
    }

    @Test fun theTypeIsReadFromTheFirstBytes() = runTest {
        assertEquals("application/pdf", engine.detectUploadContentType("%PDF-1.7\n".toByteArray())!!.value)
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        assertEquals("image/png", engine.detectUploadContentType(png)!!.value)
        assertEquals("image/jpeg", engine.detectUploadContentType(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()))!!.value)
        assertNull(engine.detectUploadContentType(byteArrayOf(1, 2, 3))!!.value)
        // Only the container of a Word or Excel file, new and old: why the viewer and Share read its name's ending first.
        assertEquals("application/zip", engine.detectUploadContentType(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00))!!.value)
        val ole = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
        assertEquals("application/x-ole-storage", engine.detectUploadContentType(ole)!!.value)
    }
}
