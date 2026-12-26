package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Create Personal Site Audit's wrappers (PersonalSiteAuditRules.kt, parity A53, wave 7 slice 1) answer from the real
 * packed rulebook (RULEBOOK §26 "Personal site audits", §29 field limits, §24): the create label and field labels,
 * `siteAuditFieldCounter` / `siteAuditFieldLimitError`, `personalSiteAuditValidationError` with and without the owner's
 * context, `personalSiteAuditWriteFields` (a blank type stored as "General", owner Q91), `siteAuditPhotoObjectPath`
 * for a personal audit, and the "Taken" day (`dayKeyInOrganizationZone` then `taskDateText`). Each is the twin of the
 * iOS `CanonicalBusinessEngine` wrapper of the same name (`Rulebook+PayeClaims.swift`, `Rulebook+SiteAuditReport.swift`).
 * Expected values are what the packed `canonical-business.js` 1.122.2 answered under node.
 */
@RunWith(AndroidJUnit4::class)
class PersonalSiteAuditRulesTest {
    private val engine get() = TestEngine.engine

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    private val path = "organizations/org1/personalSiteAudits/u1/a1/u1_1796000000002.jpg"

    @Test fun theCreateLabelAndFieldLabels() = runTest {
        assertEquals("Create Personal Site Audit", engine.personalSiteAuditCreateLabel())
        val labels = engine.siteAuditFieldLabels()!!
        assertEquals("Job number", labels["jobNumber"])
        assertEquals("Job name", labels["jobName"])
        assertEquals("Title (optional)", labels["customTitle"])
        assertEquals("Title", labels["title"])
        assertEquals("Location", labels["location"])
        assertEquals("Comments", labels["comments"])
    }

    @Test fun countersAndLimits() = runTest {
        val counters = engine.siteAuditFieldCounters(listOf("jobName" to "Shop", "jobNumber" to "x".repeat(61)))!!
        assertEquals(SiteAuditFieldCounter("4 / 200", over = false, blocksSave = false), counters[0])
        assertEquals(SiteAuditFieldCounter("61 / 60", over = true, blocksSave = true), counters[1])
        assertEquals(emptyList<SiteAuditFieldCounter>(), engine.siteAuditFieldCounters(emptyList()))
        assertEquals("Title can be up to 120 characters (130 now).", engine.siteAuditFieldLimitError(mapOf("title" to "x".repeat(130)))!!.value)
        assertNull(engine.siteAuditFieldLimitError(mapOf("title" to "Door", "location" to "", "comments" to ""))!!.value)
    }

    @Test fun theShapeCheckBeforeAnyUpload() = runTest {
        fun draft(jobName: String, items: String) = obj("""{"jobNumber":"J-1","jobName":"$jobName","date":"2026-12-11","items":$items}""")
        assertEquals("Enter a job name.", engine.personalSiteAuditValidationError(draft("", """[{"id":"p1","title":"Door"}]"""), null, null)!!.value)
        assertEquals("Each photo needs a title before the audit can be saved.", engine.personalSiteAuditValidationError(draft("Shop", """[{"id":"p1","title":""}]"""), null, null)!!.value)
        assertEquals("Add at least one photo.", engine.personalSiteAuditValidationError(draft("Shop", "[]"), null, null)!!.value)
        assertNull(engine.personalSiteAuditValidationError(draft("Shop", """[{"id":"p1","title":"Door"}]"""), null, null)!!.value)
    }

    @Test fun thePhotoPathAndTheOwnersCheck() = runTest {
        assertEquals(path, engine.siteAuditPhotoObjectPath("personal", "org1", "u1", "a1", 1_796_000_000_000L, 2, "jpg")!!.value)
        assertNull(engine.siteAuditPhotoObjectPath("personal", "org1", "u1", "a/1", 1_796_000_000_000L, 0, "jpg")!!.value)
        val saved = obj("""{"jobNumber":"J-1","jobName":"Shop","date":"2026-12-11","items":[{"id":"p1","title":"Door","imagePath":"$path"}]}""")
        assertNull(engine.personalSiteAuditValidationError(saved, "org1", "u1")!!.value)
        // Someone else's folder is refused.
        assertEquals("Add at least one photo.", engine.personalSiteAuditValidationError(saved, "org1", "u2")!!.value)
    }

    @Test fun theDocumentIsTheBuildersWithGeneralForABlankType() = runTest {
        val draft = obj(
            """{"jobNumber":"J-1","jobName":"Shop","type":"","customTitle":"","date":"2026-12-11","authorName":"Pat Paye",
                "items":[{"id":"p1","title":"Door","location":"Front","comments":"","imagePath":"$path","takenAtMs":1796000000000}]}""",
        )
        val fields = engine.personalSiteAuditWriteFields("u1", draft, "org1")!!.value!!
        val want = obj(
            """{"ownerUserId":"u1","jobNumber":"J-1","jobName":"Shop","type":"General","customTitle":"","date":"2026-12-11","authorName":"Pat Paye",
                "items":[{"id":"p1","title":"Door","imagePath":"$path","location":"Front","takenAtMs":1796000000000}]}""",
        )
        assertEquals(want, fields)
        assertFalse("createdAt is the app's server time", fields.containsKey("createdAt"))
        val refused = obj("""{"jobNumber":"J-1","jobName":"","date":"2026-12-11","items":[]}""")
        assertNull(engine.personalSiteAuditWriteFields("u1", refused, "org1")!!.value)
    }

    @Test fun theTakenDayIsTheOrganisationsDayOfAUtcMoment() = runTest {
        // 23:30 UTC on 10 Dec is already 11 Dec in Auckland and still 10 Dec in London.
        val days = engine.dayKeysInOrganizationZone(listOf("2026-12-10T23:30:00Z"), "Pacific/Auckland")!!
        assertEquals(listOf("2026-12-11"), days)
        assertEquals(listOf("2026-12-10"), engine.dayKeysInOrganizationZone(listOf("2026-12-10T23:30:00Z"), "Europe/London"))
        assertEquals(listOf("11 Dec 2026"), engine.dayKeyTextEach(listOf("2026-12-11")))
    }

    @Test fun uploadsAndDeletesOfAPersonalAuditPhoto() = runTest {
        // Photos only, 10 MB, as storage.rules: a PDF and an 11 MB photo are refused with the rulebook's words.
        val pdf = engine.uploadAllowed("personal_site_audit", "a.pdf", "application/pdf", 100, null)!!
        assertFalse(pdf.allowed)
        assertEquals("This type of file cannot be uploaded. Use a photo (JPEG, PNG, HEIC or WebP), up to 10 MB.", pdf.message)
        val big = engine.uploadAllowed("personal_site_audit", "a.jpg", "image/jpeg", 11L * 1024 * 1024, null)!!
        assertFalse(big.allowed)
        assertEquals("This file is too large. Use a photo (JPEG, PNG, HEIC or WebP), up to 10 MB.", big.message)
        // The owner may delete their just-uploaded photo; nobody else, not even an admin.
        val role = JsonObject(emptyMap())
        assertTrue(engine.fileDeletePermission(path, "org1", "u1", role, 1_796_000_060_000L, null)!!)
        val admin = obj("""{"isAdmin":true}""")
        assertFalse(engine.fileDeletePermission(path, "org1", "u2", admin, 1_796_000_060_000L, null)!!)
        // Saving is online only: no offline id for it yet (P141).
        assertEquals(OfflineAvailability.ONLINE_ONLY, engine.offlineAvailability("personal_site_audits.save"))
        // The one name for a new audit, a job's or a personal one (1.190.0, point 64).
        assertEquals(OfflineAvailability.ALLOWED_OFFLINE, engine.offlineAvailability("site_audit.submit"))
    }
}
