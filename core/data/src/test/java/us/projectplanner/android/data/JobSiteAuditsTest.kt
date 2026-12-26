package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text

/**
 * A job's older site audits (parity A53): an older iPhone build stored `projectId` in capitals, so the job is asked for in
 * both spellings (`jobIdQueryValues`) and compared without case (`normalizeDocumentId`). The canned answers copy web
 * `staffAccess.ts` and `scheduleSources.ts`; the real ones: `SiteDataTest`, `MaterialsRulesTest` (emulator).
 */
class JobSiteAuditsTest {
    private val lower = "0f8b2c1e-aaaa-4bbb-8ccc-1234567890ab"
    private val capitals = lower.uppercase()

    private fun audit(id: String, job: String) =
        StoredDocument(id, JsonObject(mapOf("projectId" to JsonPrimitive(job), "type" to JsonPrimitive("Snags"))))

    /** Answers a query as Firestore does: the stored value must be one of the values asked for, exactly. */
    private class Stored(private val documents: List<StoredDocument>) : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = flowOf(
            PlannedRows(
                queries.flatMap { q -> documents.filter { q is PlannedQuery.Where && q.collection == "siteAudits" && it.data.text(q.field) in q.values } },
                fromCache = false, failedSources = 0,
            ),
        )
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = error("not read here")
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = error("not read here")
        override fun listenDocument(path: String): Flow<PlannedRows> = error("not read here")
    }

    private fun engine(answersIds: Boolean = true) = CannedEngine(
        buildMap<String, (JsonArray) -> JsonElement> {
            if (answersIds) put("jobIdQueryValues") { a ->
                JsonArray(a[0].jsonArray.map { it.jsonPrimitive.content }.flatMap { id ->
                    listOfNotNull(id, id.uppercase().takeIf { id == id.lowercase() }, id.lowercase().takeIf { id == id.uppercase() }).distinct()
                }.map(::JsonPrimitive))
            }
            put("normalizeDocumentId") { a -> JsonPrimitive(a[0].jsonPrimitive.content.trim().lowercase()) }
            put("parseSiteAuditDocument") { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) }
        },
    )

    private val session = Session("u1", null, "org1", "Acme", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
    private val stored = Stored(listOf(audit("old", capitals), audit("new", lower), audit("elsewhere", "another-job")))

    @Test fun anAuditStoredWithTheJobsIdInCapitalsIsListed() = runTest {
        for (asked in listOf(lower, capitals)) {
            val rows = jobSiteAudits(engine(), stored, session, asked).first() as Live.Rows
            assertEquals(setOf("old", "new"), rows.items.map { it.text("id") }.toSet())
        }
        // What the page asked for before: the id exactly as stored finds only the newer one.
        val before = stored.listen("org1", listOf(PlannedQuery.Where("siteAudits", "projectId", "==", listOf(lower))), null).first()
        assertEquals(listOf("new"), before.documents.map { it.id })
    }

    @Test fun withoutTheRulebooksSpellingsNothingIsGuessed() = runTest {
        assertTrue(jobSiteAudits(engine(answersIds = false), stored, session, lower).first() is Live.RulesUnavailable)
    }

    /**
     * Rulebook 1.198.0: the list stands in `siteAuditListOrder`'s order, and "Last submitted" is the audit made last
     * (`lastByCreated`), not the first of the list. Failed before: the audit made last first, whatever its date.
     */
    @Test fun theRulebookOrdersTheAuditsAndSaysWhichWasMadeLast() = runTest {
        val rows = listOf("backdated" to 9L, "new" to 5L).map { (id, made) -> JsonObject(mapOf("id" to JsonPrimitive(id), "createdAtMs" to JsonPrimitive(made), "authorName" to JsonPrimitive("by $id"))) }
        val asked = mutableListOf<JsonArray>()
        val rules = mapOf<String, (JsonArray) -> JsonElement>(
            "siteAuditsVisibleToViewer" to { a -> a[0] },
            "siteAuditListOrder" to { a -> asked += a; JsonArray(a[0].jsonArray.reversed()) },
            "canEditSiteAudit" to { _ -> JsonPrimitive(true) },
            "taskDateText" to { _ -> JsonPrimitive("7 Dec 2026") },
            "siteAuditTypeChip" to { _ -> JsonPrimitive("General") },
            "siteAuditReferenceCode" to { _ -> JsonPrimitive("SA") },
            "siteAuditListStats" to { _ ->
                JsonObject(mapOf("auditCount" to JsonPrimitive(2), "itemCount" to JsonPrimitive(0), "photoCount" to JsonPrimitive(0), "chips" to JsonArray(emptyList()), "lastByCreated" to JsonObject(rows[0] + ("dateMs" to JsonPrimitive(1)))))
            },
            "dayKeyInOrganizationZone" to { _ -> JsonPrimitive("2026-12-07") },
            "calendarDaysBetween" to { _ -> JsonPrimitive(0) },
        )
        val viewer = ViewerState.Ready(ReadViewer(
            JsonObject(mapOf("role" to JsonObject(mapOf("isOperativeMode" to JsonPrimitive(false))), "ids" to JsonArray(listOf(JsonPrimitive("u1"))))),
            ownBookingIds = emptyList(), email = null, enforcedReads = false, operativeOwnLeave = false,
        ))
        val nothing = object : PlannedListener {
            override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
            override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
            override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
            override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
        }
        suspend fun page(rules: Map<String, (JsonArray) -> JsonElement>): SiteState<SiteAuditsPage> {
            val engine = CannedEngine(rules)
            val org = OrganizationData(engine, nothing, session, flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { 0 })
            return SiteAuditData(engine, org, stored, session, lower, "projects", backgroundScope, nowMs = { 0 }).build(viewer, Live.Rows(emptyList(), false, 0), Live.Rows(rows, false, 0))
        }
        val page = (page(rules) as SiteState.Ready).value
        assertEquals(listOf("new", "backdated"), page.audits.map { it.id })
        assertEquals("in the company's zone", listOf(JsonArray(rows), JsonPrimitive("Europe/London")), asked.single().toList())
        assertEquals("by backdated" to 9L, page.stats!!.last!!.authorName to page.lastSubmitted!!.atMs)
        assertEquals("no order of its own", SiteState.RulesUnavailable, page(rules - "siteAuditListOrder"))
    }

    @Test fun aJobIsFoundInEitherCase() = runTest {
        val jobs = listOf("another-job", lower).map { JsonObject(mapOf("id" to JsonPrimitive(it))) }
        assertEquals(jobs[1], engine().jobWithId(jobs, capitals)!!.value)
        assertEquals(jobs[1], engine().jobWithId(jobs, lower)!!.value)
        assertNull(engine().jobWithId(jobs, "gone")!!.value)
        val choice = SiteAuditJobChoice(true, jobs.map { SiteAuditJob(it.text("id")!!, "projects", "J-1", "Site") })
        assertEquals(lower, engine().siteAuditJob(choice, capitals)!!.id)
        assertNull(engine().siteAuditJob(choice, "gone"))
    }
}
