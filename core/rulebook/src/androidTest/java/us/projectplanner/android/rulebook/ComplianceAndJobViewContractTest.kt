package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The insurance & accreditations wrappers (RULEBOOK §31, `ComplianceRules.kt`) with the cases of iOS
 * `OrgComplianceTests` (web `orgCompliance.test.ts`), and the job View page wrappers (`JobVisibilityRules.kt`).
 */
@RunWith(AndroidJUnit4::class)
class ComplianceAndJobViewContractTest {
    private val engine get() = TestEngine.engine
    private val org = "org1"
    private val today = "2026-11-24"
    private fun path(name: String) = "organizations/$org/compliance/$name"

    private fun obj(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { (k, v) -> k to json(v) })

    private fun json(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is JsonElement -> v
        is String -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is List<*> -> JsonArray(v.map(::json))
        else -> error("unsupported $v")
    }

    @Test fun pathSectionsAndTexts() = runTest {
        assertEquals("organizations/org1/orgCompliance/documents", engine.orgComplianceDocumentPath(org))
        assertEquals(null, engine.orgComplianceDocumentPath("bad/id"))
        val texts = engine.orgComplianceTexts()
        assertNotNull(texts)
        texts!!
        assertEquals(listOf("insurance", "trade", "quality"), texts.sections.map { it.text("key") })
        assertEquals("Limit of indemnity", texts.sections.first().text("coverLabel"))
        assertEquals("Insurance & accreditations", texts.pageTitle)
        assertEquals("Compliance", texts.hubGroup)
        assertEquals("View", texts.label("view"))
        assertEquals("Only an admin can open insurance & accreditations.", texts.message("noAccess"))
    }

    @Test fun onlyAdmins() = runTest {
        assertEquals(true, engine.canManageOrganizationCompliance(obj("adminAccess" to true)))
        assertEquals(false, engine.canManageOrganizationCompliance(obj("manager" to true, "role" to "manager")))
        assertEquals(false, engine.canManageOrganizationCompliance(obj("operativeMode" to true, "role" to "operative")))
        // iOS passes `permissionSubject` with `organizationSuperAdmin`; the rule reads the stored level only
        // (`permissionLevelOf`), so a creator stored as a manager is not let in, on iOS as on Android.
        assertEquals(false, engine.canManageOrganizationCompliance(withOrganizationSuperAdmin(obj("role" to "manager"), true)))
        assertEquals(true, engine.canManageOrganizationCompliance(withOrganizationSuperAdmin(obj("isSuperAdmin" to true), true)))
    }

    @Test fun statusOrderCountsAndSubtitle() = runTest {
        val statuses = engine.orgComplianceExpiryStatuses(listOf("2026-12-14", "2026-10-03", null), today)!!
        assertEquals("20 days left · 14 Dec 2026", statuses[0].text("label"))
        assertEquals("red", statuses[1].text("tone"))
        assertEquals("No expiry date", statuses[2].text("label"))
        val data = obj("documents" to obj(
            "insurance" to listOf(
                obj("id" to "a", "path" to path("u1_1.pdf"), "title" to "Zeta", "docType" to "public_liability"),
                obj("id" to "b", "path" to path("u1_2.pdf"), "title" to "Beta", "docType" to "public_liability", "expiresOn" to "2027-06-01"),
                obj("id" to "c", "path" to path("u1_3.pdf"), "title" to "Gamma", "docType" to "public_liability", "expiresOn" to "2026-01-01"),
                obj("id" to "d", "path" to "https://evil.example/x.pdf"),
            ),
            "trade" to listOf(obj("path" to path("u1_5.pdf"), "docType" to "gas_safe", "expiresOn" to "2026-12-01")),
        ))
        val docs = engine.parseOrgComplianceDocuments(data, org)!!
        val insurance = docs.getValue("insurance").jsonArray.map { it.jsonObject }
        assertEquals(3, insurance.size)
        assertEquals("Gas Safe registration", docs.getValue("trade").jsonArray.first().jsonObject.text("title"))
        assertEquals(listOf("c", "b", "a"), engine.orgComplianceSortedEntries(insurance, today)!!.map { it.text("id") })
        val counts = engine.orgComplianceCounts(docs, today)!!
        assertEquals(listOf(4, 1, 1, 2), listOf(counts.total, counts.expiringSoon, counts.expired, counts.attention))
        assertEquals("4 documents · 2 need attention", engine.orgComplianceHubSubtitle(counts.raw))
        assertEquals("PI, PL, trade and ISO certificates", engine.orgComplianceHubSubtitle(null))
        assertEquals(0, engine.parseOrgComplianceDocuments(null, org)!!.getValue("quality").jsonArray.size)
    }

    @Test fun todayCoverAndSafeLinks() = runTest {
        // 23:30 UTC on 24 Nov is already 25 Nov in Sydney: the organisation's day, never the phone's.
        val ms = java.time.Instant.parse("2026-11-24T23:30:00Z").toEpochMilli()
        assertEquals("2026-11-24", engine.orgComplianceTodayKey(ms, "Europe/London"))
        assertEquals("2026-11-25", engine.orgComplianceTodayKey(ms, "Australia/Sydney"))
        val covers = engine.orgComplianceCoverTexts(listOf(JsonPrimitive(10_000_000)), "GBP")!!
        assertTrue(covers.single(), covers.single().startsWith("£") && covers.single().contains("10,000,000"))
        assertEquals(emptyList<String>(), engine.orgComplianceCoverTexts(emptyList(), "GBP"))
        assertEquals("https://files.test/a.pdf", engine.safeExternalUrl("https://files.test/a.pdf")?.value)
        assertEquals(null, engine.safeExternalUrl("javascript:alert(1)")?.value)
    }

    @Test fun jobViewSegmentsListingAndHideList() = runTest {
        val people = listOf(
            obj("id" to "u1", "email" to "a@example.test", "firstName" to "Ann", "surname" to "Active", "passwordSet" to true, "isActive" to true),
            obj("id" to "u2", "email" to "i@example.test", "firstName" to "Ian", "surname" to "Inactive", "passwordSet" to true, "isActive" to false),
            obj("id" to "u3", "email" to "p@example.test", "firstName" to "Pat", "surname" to "Pending", "passwordSet" to false, "isActive" to true),
            obj("id" to "u4", "email" to "", "firstName" to "Gil", "surname" to "Ghost", "ghost" to true, "passwordSet" to false, "isActive" to true),
        )
        assertEquals(listOf("active", "inactive", "pending", "active"), engine.userRosterSegments(people))
        // Claimed emails unknown: an emailed pending invite stays listed.
        assertEquals(listOf("u1", "u2", "u3", "u4"), engine.listedRosterUsers(people, null)!!.map { it.text("id") })
        // Claimed elsewhere: the pending leftover whose email nobody here claims is dropped.
        assertEquals(listOf("u1", "u2", "u4"), engine.listedRosterUsers(people, listOf("a@example.test"))!!.map { it.text("id") })

        val job = obj("id" to "p1", "collection" to "projects", "hiddenOperativeUserIds" to listOf("U2", "user:u3"))
        // The rulebook matches ids as `visibleJobs` does: case and the `user:` prefix don't matter.
        assertEquals(listOf(true, false, false), engine.jobVisibleToOperatives(job, listOf("u1", "u2", "u3")))
        assertEquals(listOf(true), engine.jobVisibleToOperatives(obj("id" to "p1", "collection" to "projects"), listOf("u1")))
        assertFalse(engine.jobVisibleToOperatives(job, listOf("u2"))!!.single())
    }

    /** A View page tick: every entry that hides the job from that operative goes, the others stay as stored. */
    @Test fun aTickTakesOutEveryEntryThatHidesTheJobFromThatOperative() = runTest {
        // Entries are kept exactly as given (no trimming here): the job reaches the wrapper as `parseJobDocument` read it.
        val job = obj("id" to "p1", "collection" to "projects", "hiddenOperativeUserIds" to listOf("U2", "user:u2", "u3", " Ollie "))
        assertEquals(listOf("u3", " Ollie "), engine.hideListShowingJobTo(job, "u2"))
        assertEquals(listOf("U2", "user:u2", " Ollie "), engine.hideListShowingJobTo(job, "u3"))
        assertEquals(listOf("U2", "user:u2", "u3"), engine.hideListShowingJobTo(job, "ollie"))
        assertEquals(emptyList<String>(), engine.hideListShowingJobTo(obj("id" to "p1", "collection" to "projects"), "u2"))
        // What is saved leaves the job visible to them, by the same rule that hides it.
        val saved = obj("id" to "p1", "collection" to "projects", "hiddenOperativeUserIds" to listOf("u3", "Ollie"))
        assertEquals(listOf(true, false), engine.jobVisibleToOperatives(saved, listOf("u2", "u3")))
    }
}
