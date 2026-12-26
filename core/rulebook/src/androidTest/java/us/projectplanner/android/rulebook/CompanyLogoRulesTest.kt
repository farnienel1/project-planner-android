package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The company logo wrappers (CompanyLogoRules.kt; parity A71, RULEBOOK §24, 1.141.0 / 1.142.0) answer from the real
 * packed rulebook, as web `lib/canonical/companyLogo.ts` and `uploadPolicy.ts` say.
 */
@RunWith(AndroidJUnit4::class)
class CompanyLogoRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun everyUploadIsANewObjectNamedByUploaderAndTime() = runTest {
        assertEquals(
            "organizations/org/branding/company_logo/u1_1700000000000.png",
            engine.companyLogoStoragePath("org", "u1", "logo.png", 1_700_000_000_000),
        )
        assertEquals(
            "organizations/org/branding/company_logo/u1_1700000000001.pdf",
            engine.companyLogoStoragePath(" org ", "u1", "Letterhead.PDF", 1_700_000_000_001),
        )
    }

    @Test fun noOrganisationOrAnIdThatIsNotOneFolderGivesNoPath() = runTest {
        assertNull(engine.companyLogoStoragePath("", "u1", "logo.png", 1))
        assertNull(engine.companyLogoStoragePath(".", "u1", "logo.png", 1))
        assertNull(engine.companyLogoStoragePath("..", "u1", "logo.png", 1))
        assertNull(engine.companyLogoStoragePath("a/b", "u1", "logo.png", 1))
        assertNull(engine.companyLogoStoragePath("org", "", "logo.png", 1))
    }

    @Test fun aNewLogoSetsTheUrlWithTheServerTimeAndMetadata() = runTest {
        assertEquals(
            CompanyLogoWrite(
                set = JsonObject(mapOf("companyLogoURL" to JsonPrimitive("https://firebasestorage.googleapis.com/x"))),
                remove = emptyList(),
                serverTimeFields = listOf("updatedAt"),
                withWriteMetadata = true,
            ),
            engine.companyLogoWriteFields(" https://firebasestorage.googleapis.com/x "),
        )
    }

    @Test fun aBlankUrlRemovesTheLogo() = runTest {
        val write = engine.companyLogoWriteFields("  ")!!
        assertEquals(JsonObject(emptyMap()), write.set)
        assertEquals(listOf("companyLogoURL"), write.remove)
        assertEquals(listOf("updatedAt"), write.serverTimeFields)
    }

    /**
     * Second review of #353: a file from the logo's Files picker is checked claimed a PDF, as iOS claims it
     * (`fileImporter(allowedContentTypes: [.pdf])`): a real PDF is allowed, a photo picked there is refused by its bytes.
     */
    @Test fun aPhotoClaimedAPdfIsRefusedByItsBytes() = runTest {
        val pdfHead = byteArrayOf(37, 80, 68, 70, 45, 49, 46, 55)
        assertEquals(UploadCheck(true, null, null, "application/pdf"), engine.uploadAllowed(COMPANY_LOGO_UPLOAD_KIND, "letterhead.pdf", "application/pdf", 1000, pdfHead))
        val jpegHead = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0x10, 0x4A, 0x46, 0x49, 0x46, 0, 1)
        for (name in listOf("IMG_0001.jpg", "IMG_0001.pdf")) {
            val photo = engine.uploadAllowed(COMPANY_LOGO_UPLOAD_KIND, name, "application/pdf", 1000, jpegHead)!!
            assertEquals(name, false, photo.allowed)
            assertEquals(name, "content_mismatch", photo.reason)
            assertEquals(name, engine.uploadRefusalMessage(COMPANY_LOGO_UPLOAD_KIND, "content_mismatch"), photo.message)
        }
    }

    @Test fun theHintAndTheCapAreTheRulebooks() = runTest {
        assertEquals("Photo (JPEG, PNG, HEIC or WebP) or PDF · up to 5 MB", engine.uploadAllowedHint(COMPANY_LOGO_UPLOAD_KIND))
        assertNull(engine.uploadAllowedHint("not_a_kind"))
        assertEquals(5L * 1024 * 1024, engine.uploadMaxBytes(COMPANY_LOGO_UPLOAD_KIND))
    }

    /** 1.196.0 (Android P530 a): the logo card's words are the website's. */
    @Test fun theWordsOfTheLogoCardAreTheWebsites() = runTest {
        assertEquals(
            CompanyLogoCopy(
                title = "Company logo", upload = "Upload logo", clearSelection = "Clear selection", remove = "Remove logo",
                footer = "JPEG, PNG or PDF up to 5 MB. Shown on Home and the Site Audit report header.",
                unreadable = "Could not load this file. Try a JPEG or PNG image.", previewFailed = "Could not load image preview.",
                saveFailed = "Could not save company details.",
            ),
            engine.companyLogoCopy(),
        )
    }

    /** 1.196.0: a stored PDF is known by its path's ending, not by what follows the "?", and is never "Couldn't load". */
    @Test fun theLogoBoxSaysWhatTheStoredLogoIs() = runTest {
        suspend fun box(url: String?, loadFailed: Boolean = false) = engine.companyLogoBox(url, loadFailed)
        val pdf = CompanyLogoBox("pdf", "PDF logo")
        assertEquals(pdf, box("https://files.test/v0/b/x/o/organizations%2Forg%2Fbranding%2Fcompany_logo%2F1.pdf?alt=media&token=t"))
        assertEquals(pdf, box("https://files.test/LOGO.PDF", loadFailed = true))
        val picture = CompanyLogoBox("picture", "")
        assertEquals(picture, box("https://files.test/o/branding%2F1.png?alt=media&name=a.pdf"))
        assertEquals(picture, box("https://files.test/pdf"))
        assertEquals(CompanyLogoBox("failed", "Couldn't load"), box("https://files.test/1.png", loadFailed = true))
        for (none in listOf(null, "", "not a link .pdf")) assertEquals("$none", CompanyLogoBox("empty", ""), box(none, loadFailed = true))
    }
}
