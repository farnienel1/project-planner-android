package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import java.time.Instant

/**
 * Known issue #1920: insurance & accreditations that nobody has read are not "no documents". The rulebook's answers are
 * stand-ins; the page with the real rulebook: `ComplianceDataTest` (emulator).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ComplianceNotReadTest {
    private val session = Session("ada", "ada@test.example", "org-1", "TEST", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))

    private fun answer(json: String): (JsonArray) -> JsonElement = { Json.parseToJsonElement(json) }
    private fun text(value: String): (JsonArray) -> JsonElement = { JsonPrimitive(value) }

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "isOrganizationSuperAdmin" to answer("false"),
        "canManageOrganizationCompliance" to answer("true"),
        "ORG_COMPLIANCE_SECTIONS" to answer("""[{"key":"insurance","title":"Insurance","emptyTitle":"No insurance yet","documentTypes":[]}]"""),
        "ORG_COMPLIANCE_PAGE_TITLE" to text("Insurance & accreditations"),
        "ORG_COMPLIANCE_PAGE_SUBTITLE" to text("PI, PL"),
        "ORG_COMPLIANCE_HUB_GROUP" to text("Compliance"),
        "ORG_COMPLIANCE_LABELS" to answer("""{"view":"View"}"""),
        "ORG_COMPLIANCE_MESSAGES" to answer("""{"noAccess":"Only an admin can open this."}"""),
        "ORG_COMPLIANCE_SHARE_LINK_DAYS" to answer("30"),
        "ORG_COMPLIANCE_SHARE_CREATED_CARD" to answer("""{"heading":"Link","copy":"Copy link","share":"Share"}"""),
        "resolveOrganizationCurrency" to text("GBP"),
        "orgComplianceDocumentPath" to text("organizations/org-1/orgCompliance/documents"),
        "orgComplianceTodayKey" to text("2026-12-27"),
        "parseOrgComplianceDocuments" to answer("""{"insurance":[]}"""),
        "orgComplianceCounts" to answer("""{"total":0,"expiringSoon":0,"expired":0,"attention":0}"""),
        "orgComplianceHubSubtitle" to text("PI, PL, trade and ISO certificates"),
        "orgComplianceSortedEntries" to { a -> a[0] },
    )

    /** The company is the server's; [compliance] is what has come of its insurance & accreditations. */
    private class Listener(private val compliance: PlannedRows) : PlannedListener {
        private val none = PlannedRows(emptyList(), fromCache = false, failedSources = 0)
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = flowOf(none)
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = flowOf(none)
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> =
            flowOf(PlannedRows(listOf(StoredDocument("org-1", JsonObject(mapOf("name" to JsonPrimitive("TEST"))))), fromCache = false, failedSources = 0))
        override fun listenDocument(path: String): Flow<PlannedRows> = flowOf(compliance)
    }

    /** What the page says once its wait for the server is over. */
    private fun TestScope.pageOf(compliance: PlannedRows): SiteState.Ready<CompliancePage> {
        val start = Instant.parse("2026-12-27T09:00:00Z").toEpochMilli()
        val data = ComplianceData(CannedEngine(rules), Listener(compliance), session, backgroundScope, { start + testScheduler.currentTime })
        val seen = mutableListOf<SiteState<CompliancePage>>()
        backgroundScope.launch { data.page.collect { seen += it } }
        runCurrent()
        advanceTimeBy(ComplianceData.OFFLINE_WAIT_MS + 1_000)
        runCurrent()
        return seen.last() as SiteState.Ready<CompliancePage>
    }

    /** Failed before: the page said "0 documents" and "No insurance yet" of a company whose policies it had never read. */
    @Test fun withoutASignalAPhoneThatNeverReadThemDoesNotSayThereAreNone() = runTest {
        val page = pageOf(PlannedRows(emptyList(), fromCache = true, failedSources = 0))
        assertEquals(NotRead.WAITING, page.unread)
    }

    /** Failed before, the same way. The iPhone: "Insurance & accreditations did not load." */
    @Test fun aReadThatFailedDoesNotSayThereAreNone() = runTest {
        val page = pageOf(PlannedRows(emptyList(), fromCache = true, failedSources = 1, serverAnswered = true))
        assertEquals(NotRead.FAILED, page.unread)
        assertTrue("theirs to open all the same: the page then reads the share links, a read of their own", page.value.allowed)
    }

    @Test fun aCompanyWithNoneStillSaysSo() = runTest {
        assertNull("the server's answer", pageOf(PlannedRows(emptyList(), fromCache = false, failedSources = 0)).unread)
        assertNull("read before the signal went", pageOf(PlannedRows(emptyList(), fromCache = true, failedSources = 0, serverAnswered = true)).unread)
    }

    @Test fun thisPhonesOwnCopyIsShown() = runTest {
        val kept = listOf(StoredDocument("documents", JsonObject(emptyMap())))
        assertNull(pageOf(PlannedRows(kept, fromCache = true, failedSources = 1)).unread)
    }
}
