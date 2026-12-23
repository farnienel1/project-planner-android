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
}
