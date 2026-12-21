package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/**
 * The Kotlin wrappers behind Home's Getting started and insurance reminder cards and Settings › Data health
 * (`HomeCardsRules.kt`, `DataHealthRules.kt`) against the packed rulebook: each gives what the script gives, read back
 * whole. iOS twins: `Rulebook+Onboarding.swift`, `Rulebook+OrgCompliance.swift`, `Rulebook+DataParity.swift`.
 */
@RunWith(AndroidJUnit4::class)
class HomeCardsContractTest {
    private val engine get() = TestEngine.engine

    @Test fun onboardingChecklistIsTheScriptsAnswer() = runTest {
        val org = buildJsonObject {
            put("name", "Acme Build")
            put("officeAddressLine1", "1 High Street")
            put("companyLogoURL", "https://example.test/logo.png")
        }
        val checklist = engine.onboardingChecklist(org, people = 2, pendingInvites = 0, jobs = 0, complianceDocuments = 1)
        assertNotNull(checklist)
        checklist!!
        val raw = (engine.call("onboardingChecklist", JsonArray(listOf(org, buildJsonObject {
            put("people", 2); put("pendingInvites", 0); put("jobs", 0); put("complianceDocuments", 1)
        }))) as RuleAnswer.Value).json
        assertEquals(raw, checklist.raw)
        assertEquals(listOf("company", "workingHours", "payRuns", "team", "firstJob", "accreditations"), checklist.items.map { it.key })
        assertEquals(
            listOf("companyDetails", "workingHours", "paymentRuns", "manageUsers", "projects", "insuranceAccreditations"),
            checklist.items.map { it.destination },
        )
        assertEquals(listOf(true, false, false, true, false, true), checklist.items.map { it.done })
        assertEquals(listOf(false, false, false, false, false, true), checklist.items.map { it.optional })
        assertEquals(3, checklist.doneCount)
        assertEquals(6, checklist.total)
        assertEquals("3 of 6 done", checklist.progressLabel)
        assertEquals(0.5, checklist.progress, 1e-9)
        assertTrue(checklist.ready)
        assertFalse(checklist.complete)
        assertEquals("Getting started", checklist.title)
        assertTrue(checklist.subtitle.isNotBlank())
        assertEquals(true, engine.onboardingCardVisible(checklist, viewerIsAdmin = true, organization = org))
        assertEquals(false, engine.onboardingCardVisible(checklist, viewerIsAdmin = false, organization = org))
        assertEquals("Optional", engine.onboardingText("ONBOARDING_OPTIONAL_LABEL"))
    }

    @Test fun anUnknownTeamCountIsNeverReadyAndTheCardStaysHidden() = runTest {
        val org = buildJsonObject { put("name", "Acme Build") }
        val checklist = engine.onboardingChecklist(org, people = null, pendingInvites = null, jobs = 3, complianceDocuments = 0)!!
        assertFalse(checklist.ready)
        assertEquals(false, engine.onboardingCardVisible(checklist, viewerIsAdmin = true, organization = org))
    }

    @Test fun aHiddenCardStaysHidden() = runTest {
        val org = buildJsonObject { put("name", "Acme Build"); put("onboardingDismissedAt", "2026-12-01T09:00:00Z") }
        val checklist = engine.onboardingChecklist(org, people = 3, pendingInvites = 0, jobs = 0, complianceDocuments = 0)!!
        assertTrue(checklist.ready)
        assertEquals(false, engine.onboardingCardVisible(checklist, viewerIsAdmin = true, organization = org))
    }

    /** Hide: who hid it is the script's field, and a card with the time set (as the phone sets it at once) is hidden. */
    @Test fun hideWritesTheScriptsFieldsAndHidesTheCard() = runTest {
        assertEquals(buildJsonObject { put("onboardingDismissedBy", "ada") }, engine.onboardingDismissWriteFields("ada"))
        assertNull("no id, no write", engine.onboardingDismissWriteFields("  "))
        assertEquals("onboardingDismissedAt", engine.textConstant("ONBOARDING_DISMISSED_AT_FIELD"))
        assertEquals("Hide", engine.onboardingText("ONBOARDING_DISMISS_LABEL"))
        assertEquals(
            "Hide the Getting started card? You can still do every step from Settings.",
            engine.onboardingText("ONBOARDING_DISMISS_CONFIRM"),
        )
        // The phone's own time in milliseconds, as iOS puts it on the organisation until the server answers.
        val org = buildJsonObject { put("name", "Acme Build"); put("onboardingDismissedAt", 1_765_188_000_000L) }
        val checklist = engine.onboardingChecklist(org, people = 3, pendingInvites = 0, jobs = 0, complianceDocuments = 0)!!
        assertEquals(false, engine.onboardingCardVisible(checklist, viewerIsAdmin = true, organization = org))
    }

    @Test fun complianceCountsAndTheReminderAreTheScripts() = runTest {
        assertEquals("organizations/orgA/orgCompliance/documents", engine.orgComplianceDocumentPath("orgA"))
        assertEquals(true, engine.canManageOrganizationCompliance(buildJsonObject { put("role", "admin") }))
        assertEquals(false, engine.canManageOrganizationCompliance(buildJsonObject { put("role", "operative") }))
        val stored = buildJsonObject {
            putJsonObject("documents") {
                putJsonArray("insurance") {
                    add(buildJsonObject { put("docType", "pl"); put("expiresOn", "2026-12-20"); put("path", "organizations/orgA/compliance/a.pdf") })
                    add(buildJsonObject { put("expiresOn", "2026-01-01"); put("path", "organizations/orgA/compliance/b.pdf") })
                    // Another organisation's file is never read as this one's.
                    add(buildJsonObject { put("expiresOn", "2026-01-01"); put("path", "organizations/orgB/compliance/c.pdf") })
                }
                putJsonArray("trade") {
                    add(buildJsonObject { put("expiresOn", "2027-06-01"); put("path", "organizations/orgA/compliance/d.pdf") })
                }
            }
        }
        val docs = engine.parseOrgComplianceDocuments(stored, "orgA")!!
        val today = engine.orgComplianceTodayKey(Instant.parse("2026-12-08T10:00:00Z").toEpochMilli(), "Europe/London")
        assertEquals("2026-12-08", today)
        val counts = engine.orgComplianceCounts(docs, today!!)!!
        assertEquals(listOf(3, 1, 1, 2), listOf(counts.total, counts.expiringSoon, counts.expired, counts.attention))
        val reminder = engine.orgComplianceReminder(counts)!!.value!!
        assertEquals(2, reminder.count)
        assertEquals("2 insurance or accreditation certificates need attention", reminder.title)
        assertEquals("1 expired · 1 expiring within 30 days", reminder.detail)

        val none = engine.orgComplianceCounts(engine.parseOrgComplianceDocuments(null, "orgA")!!, today)!!
        assertEquals(0, none.total)
        assertNull(engine.orgComplianceReminder(none)!!.value)
    }

    @Test fun dataParitySummaryIsTheScriptsText() = runTest {
        val empty = engine.dataParitySummary(null, "Europe/London")!!
        assertEquals("none", empty.tone)
        assertEquals("Data check has not run on this device yet.", empty.title)
        assertTrue(empty.lines.isEmpty())
        val entry = JsonObject(mapOf(
            "atMs" to JsonPrimitive(Instant.parse("2026-07-08T13:05:00Z").toEpochMilli()),
            "mismatches" to JsonArray(emptyList()),
        ))
        // 13:05 UTC is 14:05 in London in summer: the organisation's zone, never the phone's.
        assertEquals("Data check: all lists match (checked 14:05)", engine.dataParitySummary(entry, "Europe/London")!!.title)
    }
}
