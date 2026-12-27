package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.toolboxTalkPicker
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.MapPoint
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.newVariationNumberChoice
import us.projectplanner.android.rulebook.nextVariationNumber
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.variationExportRows
import us.projectplanner.android.rulebook.variationParentName
import java.io.File
import java.nio.file.Files
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/**
 * Variations, site audits, Health & Safety and the site map from stored documents, through the rulebook's readers and
 * rules, as the app runs them (read only). Today is Tuesday 8 December 2026 in London.
 */
@RunWith(AndroidJUnit4::class)
class SiteDataTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private fun at(iso: String) = Timestamp(Instant.parse(iso).epochSecond, 0)
    private fun doc(id: String, vararg pairs: Pair<String, Any?>) = StoredDocument(id, FirestoreJson.document(mapOf(*pairs)))

    private val base = mapOf(
        "organization" to listOf(doc("orgA", "name" to "Acme Build", "countryCode" to "GB")),
        "users" to listOf(
            doc("admin-uid", "organizationId" to "orgA", "email" to "boss@example.test", "role" to "admin", "firstName" to "Bo", "surname" to "Boss"),
            doc("op-uid", "organizationId" to "orgA", "email" to "op@example.test", "role" to "operative", "firstName" to "Ola", "surname" to "Op"),
        ),
        "operatives" to listOf(doc("op1", "name" to "Ola Op", "email" to "op@example.test")),
        "managers" to emptyList(),
        "subcontractors" to emptyList(),
        "bookings" to listOf(
            doc("b1", "operativeId" to "op1", "projectId" to "p-now", "date" to at("2026-12-08T09:00:00Z"), "status" to "Confirmed", "timeSlot" to "FULL DAY"),
        ),
        "managerSiteBookings" to emptyList(),
        "subcontractorBookings" to emptyList(),
        "holidayBookings" to emptyList(),
        "projects" to listOf(
            doc("p-now", "jobNumber" to "P1", "siteName" to "High Street", "siteAddress" to "1 High St, Leeds", "client" to mapOf("name" to "Acme"),
                "manager" to "Pat Lee", "startDate" to at("2026-12-01T09:00:00Z"), "endDate" to at("2026-12-20T09:00:00Z")),
            doc("p-off", "jobNumber" to "P4", "siteName" to "Off", "isLive" to false, "startDate" to at("2026-12-01T09:00:00Z"), "endDate" to at("2026-12-20T09:00:00Z")),
        ),
        "smallWorks" to emptyList(),
    )

    /** Answers each query with the stored documents of its collection, `==` / `in` filters applied as Firestore would. */
    private class Listener(private val stored: Map<String, List<StoredDocument>>) : PlannedListener {
        /** What a query the rules may refuse answers instead (null: its stored documents). */
        var unlessRefused: PlannedRows? = null

        /** Of a collection or a document's path: null, it is read; else this phone has nothing of it, and so many reads of it failed (0: no signal). */
        var notRead: (String) -> Int? = { null }
        private fun rows(source: String, documents: List<StoredDocument>): PlannedRows =
            notRead(source)?.let { PlannedRows(emptyList(), fromCache = true, failedSources = it, serverAnswered = it > 0) } ?: PlannedRows(documents, false, 0)
        override fun listenUnlessRefused(organizationId: String, query: PlannedQuery): Flow<PlannedRows> =
            unlessRefused?.let { flowOf(it) } ?: listen(organizationId, listOf(query))
        private fun matches(query: PlannedQuery, doc: StoredDocument) = when (query) {
            is PlannedQuery.Where -> doc.data.text(query.field) in query.values
            is PlannedQuery.Documents -> doc.id in query.ids
            else -> true
        }
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            flowOf(rows(queries.firstOrNull()?.collection.orEmpty(), queries.flatMap { q -> stored[q.collection].orEmpty().filter { matches(q, it) } }.distinctBy { it.id }))
        override fun listenUsers(organizationId: String) = flowOf(PlannedRows(stored["users"].orEmpty(), false, 0))
        override fun listenOrganization(organizationId: String) = flowOf(PlannedRows(stored["organization"].orEmpty(), false, 0))
        override fun listenDocument(path: String) = flowOf(rows(path, stored[path].orEmpty()))
    }

    private suspend fun session(uid: String, docs: Map<String, List<StoredDocument>>): Session {
        val raw = docs.getValue("users").first { it.id == uid }.data
        val person = (engine.call("parseUserDocument", JsonArray(listOf(
            JsonPrimitive(uid), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))) as RuleAnswer.Value).json as JsonObject
        return Session(uid, raw.text("email"), "orgA", "Acme Build", zone, raw.text("role").orEmpty(), person, raw)
    }

    private val now = { Instant.parse("2026-12-08T10:00:00Z").toEpochMilli() }

    private class World(val listener: Listener, val session: Session, val org: OrganizationData, val scope: CoroutineScope)

    private suspend fun world(extra: Map<String, List<StoredDocument>> = emptyMap(), uid: String = "admin-uid"): World {
        val docs = base + extra
        val listener = Listener(docs)
        val scope = CoroutineScope(Dispatchers.Default)
        val session = session(uid, docs)
        val org = OrganizationData(engine, listener, session, MutableStateFlow(null), flowOf(listOf("2026-12-07", "2026-12-08")), scope, nowMs = now)
        return World(listener, session, org, scope)
    }

    private suspend fun <T> ready(flow: Flow<SiteState<T>>): T {
        val state = flow.first { it !is SiteState.Loading }
        assertTrue("got $state", state is SiteState.Ready)
        return (state as SiteState.Ready).value
    }

    private suspend fun <T> unread(flow: Flow<SiteState<T>>): NotRead? = (flow.first { it !is SiteState.Loading } as SiteState.Ready).unread

    /** [page] of a job with nothing stored for it: read by the server it is empty; not read (no signal, a failed read of what [mine] names) it says so. */
    private suspend fun unreadIsNotEmpty(name: String, mine: (String) -> Boolean, page: suspend (World) -> NotRead?) {
        for ((failed, said) in listOf(null to null, 0 to NotRead.WAITING, 1 to NotRead.FAILED)) {
            val w = world()
            w.listener.notRead = { source -> failed?.takeIf { mine(source) } }
            assertEquals("$name, failed reads: $failed", said, page(w))
        }
    }

    /** Known issue #1221: a job's page never opened before the signal went said "No deadlines yet", "No variations" and the like. */
    @Test fun aJobsPageThatWasNotReadIsNotAnEmptyOne() = runTest(timeout = 120.seconds) {
        unreadIsNotEmpty("Variations", { it == "variations" || it == "settings" || it.endsWith("/settings/variations_p-now") }) {
            unread(VariationsData(engine, it.org, it.listener, it.session, "p-now", "projects", it.scope).page)
        }
        unreadIsNotEmpty("Site audits", { it == "siteAudits" }) { unread(SiteAuditData(engine, it.org, it.listener, it.session, "p-now", "projects", it.scope).page) }
        unreadIsNotEmpty("Personal site audits", { it == "personalSiteAudits" }) { unread(PersonalSiteAuditData(engine, it.listener, it.session, it.scope).page) }
        unreadIsNotEmpty("Health & Safety", { "/settings/" in it }) { unread(HealthSafetyData(engine, it.org, it.listener, it.session, "p-now", "projects", it.scope).page) }
        unreadIsNotEmpty("Deadlines", { "/settings/" in it }) { w ->
            (DeadlinesData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope, nowMs = now).state.first { it !is DeadlinesState.Loading } as DeadlinesState.Ready).unread
        }
        unreadIsNotEmpty("Materials", { it == "materials" }) { w ->
            (JobMaterialsData(engine, w.org, w.listener, w.session, "p-now", w.scope, now).state(0, null).first { it !is ReadState.Loading } as ReadState.Ready).unread
        }
        unreadIsNotEmpty("Tasks", { it == "tasks" }) { w ->
            (TasksData(engine, w.org, w.session, w.scope, nowMs = now).board.first { it !is TaskBoardState.Loading } as TaskBoardState.Ready).tasksUnread
        }
    }

    /** The same for the organisation's clients, firms and wholesalers. */
    @Test fun theOrganisationsListsThatWereNotReadAreNotEmptyOnes() = runTest(timeout = 120.seconds) {
        suspend fun <T> unread(flow: Flow<CatalogueState<T>>) = (flow.first { it !is CatalogueState.Loading } as CatalogueState.Ready).unread
        unreadIsNotEmpty("Clients", { it == "clients" }) { w -> unread(WorkCatalogueData(engine, w.org, w.listener, w.session, w.scope, nowMs = now).clients) }
        unreadIsNotEmpty("Subcontractors", { it == "subcontractors" }) { w -> unread(WorkCatalogueData(engine, w.org, w.listener, w.session, w.scope, nowMs = now).subcontractors) }
        unreadIsNotEmpty("Wholesalers", { it == "wholesalers" }) { w ->
            (WholesalersData(engine, w.listener, w.session, w.scope).list.first { it !is ReadState.Loading } as ReadState.Ready).unread
        }
    }

    /** Known issue #1227: the same for the Projects and Small works lists, the job list on Site audits, the inbox, the library and the catalogue. */
    @Test fun theOtherListsThatWereNotReadAreNotEmptyOnes() = runTest(timeout = 120.seconds) {
        val jobs = { source: String -> source == "projects" || source == "smallWorks" }
        unreadIsNotEmpty("Projects", jobs) { w ->
            (WorksListData(engine, w.org, w.listener, w.session, "projects", w.scope, nowMs = now).list.first { it !is WorksListState.Loading } as WorksListState.Ready).unread
        }
        unreadIsNotEmpty("New task's jobs", jobs) { w ->
            (TasksData(engine, w.org, w.session, w.scope, nowMs = now).board.first { it !is TaskBoardState.Loading } as TaskBoardState.Ready).jobsUnread
        }
        unreadIsNotEmpty("Site audits' jobs", jobs) { unread(hub(it).browse) }
        unreadIsNotEmpty("Notifications", { it == "notifications" }) { w ->
            (AccountData(engine, w.org, w.listener, w.session, MutableStateFlow(null), w.scope, nowMs = now).inbox.first { it !is AccountLoad.Loading } as AccountLoad.Ready).unread
        }
        unreadIsNotEmpty("Qualifications", { it == "qualifications" }) { w ->
            (QualificationLibraryData(engine, w.listener, w.session, w.scope).state("", null).first { it !is ReadState.Loading } as ReadState.Ready).unread
        }
        unreadIsNotEmpty("Material catalogue", { it == "materialCatalogue" }) { w ->
            (MaterialCatalogueData(engine, w.listener, w.session, w.scope, withCounts = true) { now() }.state("").first { it !is ReadState.Loading } as ReadState.Ready).unread
        }
    }

    /** One of a list's places could not be read and the others have nothing: nobody knows. What another place has is shown. */
    @Test fun oneUnreadPlaceOfTheVariationsIsEnough() = runTest(timeout = 120.seconds) {
        for ((stored, said) in listOf(emptyMap<String, List<StoredDocument>>() to NotRead.FAILED, variations to null)) {
            val w = world(stored)
            w.listener.notRead = { source -> 1.takeIf { source.endsWith("/settings/variations_p-now") } }
            val page = VariationsData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope).page.first { it !is SiteState.Loading } as SiteState.Ready
            assertEquals(said, page.unread)
            assertEquals("a variation that is not among them may be in the place nobody read", NotRead.FAILED, page.missing)
        }
        val read = world(variations)
        assertNull((VariationsData(engine, read.org, read.listener, read.session, "p-now", "projects", read.scope).page.first { it !is SiteState.Loading } as SiteState.Ready).missing)
    }

    /**
     * Known issue #1783: the rulebook reads "no document" as a tracker that is on with the usual numbers, so the page says whether it
     * was read at all: nothing can be changed before it has come, and after a failed read there is no tracker to show.
     */
    @Test fun aTrackerThatWasNotReadIsNotTheUsualOne() = runTest(timeout = 120.seconds) {
        for ((failed, said) in listOf(null to null, 0 to NotRead.WAITING, 1 to NotRead.FAILED)) {
            val w = world()
            w.listener.notRead = { source -> failed?.takeIf { "/variationTrackers/" in source } }
            val page = ready(VariationsData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope, withTracker = true).page)
            assertEquals("failed reads: $failed", said, page.trackerUnread)
            assertTrue("no document reads as on", page.trackerEnabled)
            assertEquals("shown, failed reads: $failed", failed != 1, page.tracker != null)
            assertEquals("can be changed, failed reads: $failed", failed == null, page.tracker?.base != null)
        }
    }

    /** The Site audit hub's projects on the test's day (the picker's Active / Upcoming / Completed). */
    private fun hub(w: World) = SiteAuditJobsData(
        engine, w.org, w.listener, w.session, "projects", w.scope, WorksListData(engine, w.org, w.listener, w.session, "projects", w.scope, nowMs = now).list, now,
    )

    /**
     * The operative's bookings with a cancelled one on p-off: the phone holds that job, and only an audit they wrote lists
     * it. An operative reads the jobs of their own bookings and no others (`jobQueryPlan`).
     */
    private val cancelledOnOff = mapOf("bookings" to base.getValue("bookings") +
        doc("b-off", "operativeId" to "op1", "projectId" to "p-off", "date" to at("2026-12-07T09:00:00Z"), "status" to "Cancelled", "timeSlot" to "FULL DAY"))

    // MARK: Variations

    private val variations = mapOf(
        "variations" to listOf(
            doc("v1", "parentId" to "p-now", "voNumber" to "VO-001", "sequence" to 1, "status" to "open", "heading" to "Extra socket",
                "description" to "Client asked for one more", "createdByName" to "Bo Boss", "createdAt" to at("2026-12-01T09:00:00Z"),
                "labour" to listOf(mapOf("trade" to "Electrician", "operatives" to 2, "hoursEach" to 4, "hours" to 8)),
                "materials" to listOf(mapOf("name" to "Cable", "quantity" to "20", "unit" to "m")),
                "customLines" to listOf(mapOf("name" to "Skip", "description" to "8 yard", "quantity" to 2, "cost" to 150)),
                "evidence" to listOf(mapOf("id" to "e1", "fileName" to "photo.jpg", "contentType" to "image/jpeg", "storagePath" to "a/b", "downloadURL" to "https://files.test/photo.jpg")),
                "numberHistory" to listOf(mapOf("from" to "VO-003", "to" to "VO-001"))),
            doc("v2", "parentId" to "p-now", "voNumber" to "VO-002", "sequence" to 2, "status" to "submitted", "heading" to "Moved wall", "createdAt" to at("2026-12-02T09:00:00Z")),
            doc("v3", "parentId" to "p-now", "voNumber" to "VO-006", "sequence" to 6, "status" to "open", "heading" to "Removed", "isDeleted" to true),
            doc("vx", "parentId" to "p-off", "voNumber" to "VO-001", "sequence" to 1, "heading" to "Other job"),
        ),
        "organizations/orgA/settings/variations_p-now" to listOf(
            doc("variations_p-now", "items" to listOf(mapOf("id" to "v4", "parentId" to "p-now", "voNumber" to "VO-004", "sequence" to 4, "status" to "closed", "heading" to "From the log"))),
        ),
        "settings" to listOf(
            doc("variationItem_v5", "recordType" to "variationItem", "parentId" to "p-now", "voNumber" to "VO-005", "sequence" to 5, "status" to "open", "heading" to "Item copy"),
            doc("variationItem_v9", "recordType" to "variationItem", "parentId" to "p-off", "voNumber" to "VO-009", "sequence" to 9, "heading" to "Not this job"),
        ),
    )

    @Test fun aJobsVariationsFromEverySourceInTrackerOrder() = runTest(timeout = 120.seconds) {
        val w = world(variations)
        val page = ready(VariationsData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope).page)
        assertTrue(page.allowed)
        assertTrue(page.trackerEnabled)
        assertEquals("P1", page.job.jobNumber)
        assertEquals(listOf("v1", "v2", "v4", "v5"), page.variations.map { it.id })
        assertEquals("what a new variation stores as its job", engine.variationParentName("P1", page.job.siteName), page.jobStoredName)
        assertEquals(listOf("open", "submitted", "closed", "open"), page.variations.map { it.status })
        assertEquals("8", page.hours)
        assertEquals("£300.00", page.cost)
        // `openVariationCount`: v1 and v5 (v3 is removed).
        assertEquals(2, page.openCount)
    }

    /** An older iPhone build stored the job's id in capitals: its variation and its settings copy are this job's, and their numbers count. */
    @Test fun variationsStoredUnderTheJobsCapitalIdCountWhenNumbering() = runTest(timeout = 120.seconds) {
        val id = "3f2504e0-4f89-41d3-9a0c-0305e82c3301"
        val w = world(mapOf(
            "variations" to listOf(
                doc("n1", "parentId" to id, "voNumber" to "VO-001", "sequence" to 1, "status" to "open", "heading" to "New"),
                doc("o1", "parentId" to id.uppercase(), "voNumber" to "VO-002", "sequence" to 2, "status" to "open", "heading" to "Old"),
                doc("vx", "parentId" to "p-now", "voNumber" to "VO-009", "sequence" to 9, "status" to "open", "heading" to "Other job"),
            ),
            "settings" to listOf(
                doc("variationItem_o2", "recordType" to "variationItem", "parentId" to id.uppercase(), "voNumber" to "VO-003", "sequence" to 3, "status" to "open", "heading" to "Old copy"),
            ),
        ))
        val page = ready(VariationsData(engine, w.org, w.listener, w.session, id, "projects", w.scope).page)
        assertEquals(listOf("n1", "o1", "o2"), page.variations.map { it.id })
        assertEquals("VO-004", engine.nextVariationNumber(page.exportRows, page.numberPrefix, page.numberPadding))
        assertEquals("o1's number is taken", "VO-002", engine.newVariationNumberChoice("VO-002", page.exportRows)!!.also { assertTrue("$it", it.error != null) }.voNumber)
    }

    /** The rules refuse a manager the list of settings copies: no "Last updated", and the next number is still right. */
    @Test fun theRefusedSettingsCopiesAreNotAFailedRead() = runTest(timeout = 120.seconds) {
        val w = world(variations)
        suspend fun page(): SiteState.Ready<VariationsPage> =
            VariationsData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope).page.first { it !is SiteState.Loading } as SiteState.Ready
        w.listener.unlessRefused = PlannedRows(emptyList(), fromCache = false, failedSources = 0)
        val refused = page()
        assertEquals(false, refused.offline)
        assertEquals(listOf("v1", "v2", "v4"), refused.value.variations.map { it.id })
        // VO-006 was the highest (a removed one).
        assertEquals("VO-007", engine.nextVariationNumber(refused.value.exportRows, refused.value.numberPrefix, refused.value.numberPadding))
        w.listener.unlessRefused = PlannedRows(emptyList(), fromCache = true, failedSources = 1)
        assertEquals("any other error counts", true, page().offline)
    }

    /** The Excel export's inputs (A52, iOS `VariationsListView.exportWorkbook`): every variation as read, costs, currency. */
    @Test fun theExportGetsEveryVariationOfTheJob() = runTest(timeout = 120.seconds) {
        val w = world(variations)
        val page = ready(VariationsData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope).page)
        val ids = page.exportRows.map { it.text("id") }
        assertTrue(ids.containsAll(listOf("v1", "v2", "v4", "v5")))
        assertTrue("vx" !in ids && "v9" !in ids)
        assertTrue(page.canSeeCosts)
        assertEquals("GBP", page.currency)
        // `variationExportRows` leaves the removed one out and sorts by number.
        val rows = engine.variationExportRows(page.exportRows, w.session.timeZone, page.currency, page.canSeeCosts)!!
        assertEquals(
            listOf("VO-001", "VO-002", "VO-004", "VO-005"),
            rows.summaryRows.map { (it["voNumber"] as us.projectplanner.android.rulebook.VariationExportCell.Text).value },
        )
    }

    @Test fun aVariationsCardAndDetailComeFromTheRulebook() = runTest(timeout = 120.seconds) {
        val w = world(variations)
        val v1 = ready(VariationsData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope).page).variations.first()
        assertEquals(listOf("VO-003"), v1.previousNumbers)
        assertEquals("1 Dec 2026", v1.raisedOn)
        assertEquals("£300.00", v1.cost)
        assertEquals(listOf(VariationLabour("Electrician", "2 × 4h = 8h")), v1.labour)
        assertEquals(listOf(VariationMaterial("Cable", "20")), v1.materials)
        assertEquals(listOf(VariationCost("Skip", "8 yard", false, "£300.00", "2 × £150.00")), v1.costLines)
        assertEquals(listOf(VariationFile("e1", "photo.jpg", false, "https://files.test/photo.jpg", storagePath = "a/b")), v1.evidence)
        assertEquals(1, v1.evidenceCount)
        assertEquals(listOf("VO-003" to "VO-001"), v1.numberHistory)
    }

    @Test fun operativesDontSeeVariations() = runTest(timeout = 120.seconds) {
        val w = world(variations, uid = "op-uid")
        val state = VariationsData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope).page.first { it !is SiteState.Loading }
        assertTrue("got $state", state is SiteState.Ready)
        state as SiteState.Ready
        assertEquals(false, state.value.allowed)
        assertEquals(false, state.offline)
        assertTrue(state.value.variations.isEmpty())
        assertEquals("P1", state.value.job.jobNumber)
    }

    /** The reader already counts a missing or zero quantity as 1, as `variationLineTotal` does, so the text matches the total. */
    @Test fun aCostLineWithNoQuantityCountsAsOne() = runTest(timeout = 120.seconds) {
        val w = world(mapOf("variations" to listOf(
            doc("q1", "parentId" to "p-now", "voNumber" to "VO-001", "sequence" to 1, "status" to "open", "heading" to "Skips",
                "customLines" to listOf(mapOf("name" to "Skip", "cost" to 150), mapOf("name" to "Van", "quantity" to 0, "cost" to 80))),
        )))
        val lines = ready(VariationsData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope).page).variations.single().costLines
        assertEquals(listOf("1 × £150.00", "1 × £80.00"), lines.map { it.each })
        assertEquals(listOf("£150.00", "£80.00"), lines.map { it.total })
    }

    @Test fun aTrackerTurnedOffListsNewestFirst() = runTest(timeout = 120.seconds) {
        val w = world(variations + ("organizations/orgA/variationTrackers/p-now" to listOf(doc("p-now", "enabled" to false))))
        val page = ready(VariationsData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope).page)
        assertEquals(false, page.trackerEnabled)
        assertEquals(listOf("v2", "v1"), page.variations.take(2).map { it.id })
    }

    /** The Tracker page (A52, iOS `VariationTrackerView`): only the Tracker screen builds it, from the same reads. */
    @Test fun theTrackerPageComesFromTheRulebook() = runTest(timeout = 120.seconds) {
        val w = world(variations)
        assertEquals(null, ready(VariationsData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope).page).tracker)
        val t = ready(VariationsData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope, withTracker = true).page).tracker!!
        // `variationRenumberPlan` in the stored order; the removed v3 left out; Submitted and Closed pinned.
        assertEquals(listOf("v1", "v2", "v4", "v5"), t.rows.map { it.id })
        assertEquals(listOf(false, true, true, false), t.rows.map { it.pinned })
        assertEquals("VO-002", t.rows[1].number)
        // An admin may reorder (`canRenumberVariations`), so the pinned rows have the rulebook's words.
        assertTrue(t.jobLoaded)
        assertTrue(t.canReorder)
        assertTrue(t.rows[1].pinnedText!!.startsWith("VO-002 is submitted and locked."))
        assertEquals(null, t.rows[0].pinnedText)
        assertEquals(false, t.orderLocked)
        assertEquals(4, t.count)
        assertTrue(t.numberNote.isNotEmpty())
    }

    @Test fun aLockedTrackerSaysWhoAndWhen() = runTest(timeout = 120.seconds) {
        val tracker = doc("p-now", "orderLocked" to true, "orderLockedByName" to "Sam Site", "orderLockedAt" to at("2026-11-15T10:00:00Z"))
        val w = world(variations + ("organizations/orgA/variationTrackers/p-now" to listOf(tracker)))
        val t = ready(VariationsData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope, withTracker = true).page).tracker!!
        assertTrue(t.orderLocked)
        assertEquals("Sam Site", t.lockedByName)
        assertEquals("15 Nov 2026", t.lockedOn)
    }

    @Test fun aTrackerTurnedOffBuildsNoTrackerPage() = runTest(timeout = 120.seconds) {
        val w = world(variations + ("organizations/orgA/variationTrackers/p-now" to listOf(doc("p-now", "enabled" to false))))
        assertEquals(null, ready(VariationsData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope, withTracker = true).page).tracker)
    }

    // MARK: Site audits

    private val audits = mapOf(
        "siteAudits" to listOf(
            doc("a-old", "projectId" to "p-now", "type" to "General", "authorName" to "Bo Boss", "date" to at("2026-11-01T09:00:00Z"), "createdAt" to at("2026-11-01T09:00:00Z"), "items" to emptyList<Any>()),
            doc("a-new", "projectId" to "p-now", "projectJobNumber" to "P1", "projectName" to "High Street", "type" to "Snags", "customTitle" to "Handover",
                "authorName" to "Bo Boss", "date" to at("2026-12-07T09:00:00Z"), "createdAt" to at("2026-12-07T09:00:00Z"),
                "items" to listOf(
                    mapOf("id" to "i1", "title" to "Crack", "location" to "Hall", "comments" to "Fill it", "imageURL" to "https://files.test/crack.jpg", "imageCapturedAt" to at("2026-12-06T09:00:00Z")),
                    mapOf("id" to "i2", "title" to "Paint", "imageURL" to "http://elsewhere.test/x.jpg"),
                )),
            doc("a-hidden", "projectId" to "p-now", "type" to "Snags", "visibleToOperatives" to false, "createdByUserId" to "admin-uid", "createdAt" to at("2026-10-01T09:00:00Z")),
            doc("a-own", "projectId" to "p-now", "type" to "Old type", "visibleToOperatives" to false, "createdByUserId" to "op-uid", "createdAt" to at("2026-09-01T09:00:00Z")),
            doc("a-elsewhere", "projectId" to "p-off", "type" to "General", "createdByUserId" to "op-uid", "createdAt" to at("2026-12-08T09:00:00Z")),
        ),
    )

    @Test fun aJobsAuditsNewestFirstWithSafePhotoLinks() = runTest(timeout = 120.seconds) {
        val w = world(audits)
        val page = ready(SiteAuditData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope).page)
        assertEquals(listOf("a-new", "a-old", "a-hidden", "a-own"), page.audits.map { it.id })
        assertTrue(page.audits.all { it.mayChange })
        assertEquals(listOf("Pre-Start" to 0, "General" to 2, "Variations" to 0, "Snags" to 2), page.stats!!.chips)
        assertEquals("a type that is not one of the four counts as General", "General", page.audits.last().chip)
        val audit = page.audits.first()
        assertEquals("Snags", audit.type)
        assertEquals("2026-12-07", audit.dayKey)
        assertEquals("7 Dec 2026", audit.dayText)
        assertEquals("SA-P1-1796634000", audit.reference)
        assertEquals(listOf("6 Dec 2026, 09:00", ""), audit.items.map { it.takenText })
        assertEquals(listOf("https://files.test/crack.jpg", null), audit.items.map { it.photoUrl })
        assertEquals(listOf("https://files.test/crack.jpg", "http://elsewhere.test/x.jpg"), audit.items.map { it.photoRef })
    }

    /** Rulebook 1.198.0: by the audit's day; "Last submitted" is the one made last, here for an older day. */
    @Test fun aBackdatedAuditStandsUnderItsDayAndIsTheLastSubmitted() = runTest(timeout = 120.seconds) {
        val late = doc("a-late", "projectId" to "p-now", "type" to "General", "authorName" to "Kim Reed", "date" to at("2026-11-20T09:00:00Z"), "createdAt" to at("2026-12-09T09:00:00Z"), "items" to emptyList<Any>())
        val w = world(mapOf("siteAudits" to audits.getValue("siteAudits") + late))
        val page = ready(SiteAuditData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope).page)
        assertEquals(listOf("a-new", "a-late", "a-old", "a-hidden", "a-own"), page.audits.map { it.id })
        assertEquals("Kim Reed" to "2026-12-09", page.stats!!.last!!.authorName to page.lastSubmitted!!.dayKey)
    }

    /** An older iPhone build stored the job's id in capitals: `jobIdQueryValues` asks for both, so those audits are listed too. */
    @Test fun anAuditStoredWithTheJobsIdInCapitalsIsListed() = runTest(timeout = 120.seconds) {
        val old = doc("a-capitals", "projectId" to "P-NOW", "type" to "Snags", "createdByUserId" to "op-uid", "createdAt" to at("2026-08-01T09:00:00Z"))
        val elsewhere = doc("a-off-capitals", "projectId" to "P-OFF", "type" to "Snags", "createdByUserId" to "op-uid", "createdAt" to at("2026-08-01T09:00:00Z"))
        val w = world(cancelledOnOff + ("siteAudits" to listOf(old, elsewhere)), uid = "op-uid")
        val page = ready(SiteAuditData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope).page)
        assertEquals(listOf("a-capitals"), page.audits.map { it.id })
        assertEquals("P1", page.job.jobNumber)
        // Opened by the capital form itself, the job is still the job.
        assertEquals("P1", ready(SiteAuditData(engine, w.org, w.listener, w.session, "P-NOW", "projects", w.scope).page).job.jobNumber)
        // The hub lists the job of an audit they wrote, whichever case it names it in.
        assertTrue("p-off" in ready(hub(w).browse).jobs.map { it.id })
    }

    /** `siteAuditsVisibleToViewer`: an operative sees what is marked visible to operatives (a missing mark is visible) and their own. */
    @Test fun operativesSeeTheVisibleAuditsAndTheirOwn() = runTest(timeout = 120.seconds) {
        val w = world(audits, uid = "op-uid")
        val page = ready(SiteAuditData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope).page)
        assertEquals(listOf("a-new", "a-old", "a-own"), page.audits.map { it.id })
        assertEquals("an operative changes only their own", listOf("a-own"), page.audits.filter { it.mayChange }.map { it.id })
        assertEquals(3, page.stats!!.auditCount)
    }

    /** The hub's jobs: an operative's own, with the jobs of the audits they wrote; new audits only for who may add them. */
    @Test fun theHubsJobs() = runTest(timeout = 120.seconds) {
        val boss = world(audits)
        val theirs = hub(boss)
        val browse = ready(theirs.browse)
        assertTrue("p-now" in browse.jobs.map { it.id })
        assertEquals("the list's figures are the list's own", browse.jobs.size, browse.counts["all"])
        assertEquals(browse.tabs.getValue("active").size, browse.counts["active"])
        assertTrue("p-now" in browse.tabs.getValue("active"))
        assertFalse(browse.operative)
        val choice = ready(theirs.create)
        assertTrue(choice.allowed)
        assertEquals(browse.jobs, choice.jobs)
        assertEquals(SiteAuditJob("p-now", "projects", "P1", "High Street", "1 High St, Leeds"), choice.jobs.first { it.id == "p-now" })
        assertTrue("p-now" in choice.tabs.getValue("active"))
        assertEquals("the client on the audit's PDF", "Acme", choice.reportJobs.getValue("p-now").text("clientName"))

        val jobs = hub(world(audits + cancelledOnOff, uid = "op-uid"))
        val own = ready(jobs.browse)
        assertTrue("the job of an audit they wrote", "p-off" in own.jobs.map { it.id })
        assertTrue("p-now" in own.jobs.map { it.id })
        assertTrue(own.operative)
        assertEquals("the figures count the jobs of their audits too", own.jobs.size, own.counts["all"])
        assertEquals("every job is under one of the three filters", own.jobs.map { it.id }.toSet(), own.tabs.values.flatten().toSet())
        assertEquals("the Site audit toggle is on until it is stored off", listOf("p-now"), ready(jobs.create).jobs.map { it.id })
        assertEquals("no audit of theirs", listOf("p-now"), ready(hub(world(cancelledOnOff, uid = "op-uid")).browse).jobs.map { it.id })
        val off = base.getValue("users").map { if (it.id == "op-uid") StoredDocument(it.id, JsonObject(it.data + ("siteAudit" to JsonPrimitive(false)))) else it }
        assertEquals("the toggle off", SiteAuditJobChoice(), ready(hub(world(audits + cancelledOnOff + ("users" to off), uid = "op-uid")).create))
    }

    /** Every list of Site audits shows a job's address with its postcode tidied, as its own page does: staff's, a new audit's, and an operative's with the job of an audit they wrote. */
    @Test fun theHubsJobsShowTheirAddressTidied() = runTest(timeout = 120.seconds) {
        val dates = arrayOf("startDate" to at("2026-12-01T09:00:00Z"), "endDate" to at("2026-12-20T09:00:00Z"))
        val docs = audits + cancelledOnOff + ("projects" to listOf(
            doc("p-now", "jobNumber" to "P1", "siteName" to "High Street", "siteAddress" to "1 High St, London sw1× 9hr", *dates),
            doc("p-off", "jobNumber" to "P4", "siteName" to "Off", "siteAddress" to "4 High St, London sw1× 9hr", "isLive" to false, *dates),
        ))
        val tidied = "1 High St, London SW1X 9HR"
        val staff = hub(world(docs))
        assertEquals(tidied, ready(staff.browse).jobs.first { it.id == "p-now" }.address)
        assertEquals(tidied, ready(staff.create).jobs.first { it.id == "p-now" }.address)
        val own = ready(hub(world(docs, uid = "op-uid")).browse).jobs.associate { it.id to it.address }
        assertEquals(mapOf("p-now" to tidied, "p-off" to "4 High St, London SW1X 9HR"), own)
    }

    /** Known issue #696 (1): an audit still waiting to upload reads, for its PDF, as the audit's own page would read it saved. */
    @Test fun aWaitingAuditsPdfIsMadeOfThePhonesCopy() = runTest(timeout = 120.seconds) {
        val session = world(audits).session
        val folder = Files.createTempDirectory("waiting-audit").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val noReads = object : DocumentReader {
                override suspend fun serverThenCache(path: String): DocumentRead = error("no read here")
                override suspend fun serverOnly(path: String): DocumentRead = error("no read here")
            }
            val noStore = object : ObjectStore {
                override suspend fun put(path: String, file: File, contentType: String) = error("nothing is sent offline")
                override suspend fun delete(path: String) = error("nothing is sent offline")
            }
            val store = SiteAuditDraftStore({ File(folder, "drafts") })
            val sender = SiteAuditSender(
                engine, FirestoreWriter(engine, NoSink, PendingWrites()), noReads, StorageUploader(engine, noStore), { error("no link here") },
                OfflineGate(engine), MutableStateFlow(false), store, scope, { session.uid }, nowMs = { 1_798_106_400_000 },
            )
            val picked = File(folder, "camera.jpg").apply { writeBytes(byteArrayOf(-1, -40, -1, -32, 0, 16, 74, 70, 73, 70, 0, 1)) }
            val photo = store.addPhoto(SiteAuditDraftOwner(session), "A1", "I1", picked)!!
            val draft = SiteAuditDraft(
                "A1", "Snags", "2026-12-24", "Mia Tester", SiteAuditDraftJob("p-now", "projects", "P1", "High Street"), " Plant room ",
                listOf(SiteAuditDraftItem("I1", photo, "camera.jpg", takenAtMs = 1_798_106_400_000, place = 0, title = "Loose hinge", location = "Door 3")), nextPlace = 1,
            )
            assertEquals(SiteAuditSubmit.Kept, sender.submit(session, draft))
            val copy = File(folder, "copy.photo")
            val ready = sender.forReport(session, "A1") { copy } as SiteAuditForReport.Ready
            assertEquals("p-now", ready.job.id)
            assertEquals(copy.path, (ready.audit["items"] as JsonArray).single().jsonObject.text("imageURL"))
            assertEquals(12L, copy.length())
            val seen = siteAuditViews(engine, listOf(ready.audit), session.timeZone)!!.single()
            assertEquals(listOf("Plant room", "24 Dec 2026", "Mia Tester"), listOf(seen.customTitle, seen.dayText, seen.authorName))
            assertEquals("24 Dec 2026, 10:00", seen.items.single().takenText)
            assertTrue(seen.reference, seen.reference.startsWith("SA-P1-"))
        } finally {
            scope.cancel()
            folder.deleteRecursively()
        }
    }

    private object NoSink : WriteSink {
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = epochMs
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) = error("no write here")
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = error("no write here")
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = error("no write here")
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = error("no write here")
        override fun errorCode(error: Throwable): String? = null
    }

    @Test fun personalAuditsAreTheOwnersOnly() = runTest(timeout = 120.seconds) {
        val w = world(mapOf("personalSiteAudits" to listOf(
            doc("pa1", "ownerUserId" to "admin-uid", "jobNumber" to "J-1", "jobName" to "Shop", "type" to "General", "date" to "2026-12-08", "authorName" to "Bo", "items" to listOf(mapOf("title" to "Door"))),
            doc("pa2", "ownerUserId" to "someone-else", "jobNumber" to "J-2", "type" to "General", "date" to "2026-12-08"),
        )))
        val page = ready(PersonalSiteAuditData(engine, w.listener, w.session, w.scope).page)
        assertEquals("Personal", page.label)
        assertEquals("Only you can see your personal site audits.", page.note)
        assertEquals("Create Personal Site Audit", page.createLabel)
        assertEquals(listOf("pa1"), page.audits.map { it.id })
        assertEquals("Site audit (General) · J-1 Shop · Tue 8 Dec", page.audits.first().title)
        assertEquals("8 Dec 2026", page.audits.first().dayText)
    }

    /**
     * Known issue #78 (8): each item's stored `imagePath` is checked by the rulebook (`storedFileTarget`
     * through `openableStoredFileRefs`) before the page fetches it. The owner's
     * private path is fetched as written; a link the rulebook refuses is never fetched and says it could not be read;
     * an item with no photo has none.
     */
    @Test fun personalAuditPhotosAreCheckedByTheRulebook() = runTest(timeout = 120.seconds) {
        val own = "organizations/orgA/personalSiteAudits/admin-uid/pa1/1796000000000.jpg"
        val w = world(mapOf("personalSiteAudits" to listOf(
            doc("pa1", "ownerUserId" to "admin-uid", "jobNumber" to "J-1", "jobName" to "Shop", "type" to "General", "date" to "2026-12-08", "authorName" to "Bo",
                "items" to listOf(
                    mapOf("id" to "i1", "title" to "Door", "imagePath" to own),
                    mapOf("id" to "i2", "title" to "Window", "imagePath" to "http://elsewhere.test/x.jpg"),
                    mapOf("id" to "i3", "title" to "Floor", "imagePath" to "../secret.jpg"),
                    mapOf("id" to "i4", "title" to "Roof"),
                )),
        )))
        val items = ready(PersonalSiteAuditData(engine, w.listener, w.session, w.scope).page).audits.single().items
        // A path nobody may read is still a path to the rulebook (1.172.0): Storage refuses it, and the page says it could not be read.
        assertEquals(listOf(own, null, "../secret.jpg", null), items.map { it.photoRef })
        assertEquals(listOf(false, true, false, false), items.map { it.photoRefused })
    }

    // MARK: Health & Safety

    @Test fun somebodyWhoLeftIsSomeoneNeverAnId() = runTest(timeout = 120.seconds) {
        val w = world(mapOf(
            "organizations/orgA/settings/healthSafety_projects_P-NOW" to listOf(doc("healthSafety_projects_P-NOW",
                "talks" to listOf(mapOf("id" to "T1", "title" to "Ladders")),
                "issues" to listOf(mapOf("id" to "I1", "talkId" to "T1", "weekCommencing" to "2026-12-07", "issuedAt" to "2026-12-07T09:00:00Z", "recipientUserIds" to listOf("op-uid", "left-us"))),
                "signatures" to listOf(
                    mapOf("id" to "S1", "issueId" to "I1", "userId" to "op-uid", "status" to "pending"),
                    mapOf("id" to "S2", "issueId" to "I1", "userId" to "left-us", "status" to "pending"),
                ),
            )),
        ))
        val page = ready(HealthSafetyData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope).page)
        assertEquals(mapOf("op-uid" to "Ola Op", "left-us" to "Someone"), page.issues.single().signers.associate { it.userId to it.name })
        assertEquals("nobody has signed it: it may be taken back", true, page.issues.single().mayTakeBack)
    }

    /** Rulebook 1.198.0: a picture that is a document of its own is named, never read here; signed is the status alone. */
    @Test fun aSignatureWhosePictureIsElsewhereIsSigned() = runTest(timeout = 120.seconds) {
        val picture = "healthSafety_projects_P-NOW_signature_i1__admin-uid"
        val w = world(mapOf(
            "organizations/orgA/settings/healthSafety_projects_P-NOW" to listOf(doc("healthSafety_projects_P-NOW",
                "talks" to listOf(mapOf("id" to "T1", "title" to "Ladders")),
                "issues" to listOf(
                    mapOf("id" to "I1", "talkId" to "T1", "weekCommencing" to "2026-12-07", "issuedAt" to "2026-12-07T09:00:00Z", "recipientUserIds" to listOf("admin-uid")),
                    mapOf("id" to "I2", "ramsDocumentId" to "R1", "issuedAt" to "2026-12-07T09:00:00Z", "recipientUserIds" to listOf("admin-uid")),
                ),
                "ramsDocuments" to listOf(mapOf("id" to "R1", "title" to "Roof RAMS")),
                "signatures" to listOf(
                    mapOf("id" to "S1", "issueId" to "I1", "userId" to "admin-uid", "status" to "signed", "signedAt" to "2026-12-08T14:05:00Z", "signatureImageId" to picture),
                    mapOf("id" to "S2", "issueId" to "I2", "userId" to "ADMIN-UID", "status" to "signed"),
                ),
            )),
        ))
        val page = ready(HealthSafetyData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope).page)
        val (talk, rams) = listOf("I1", "I2").map { id -> page.issues.single { it.id == id } }
        assertEquals(listOf(true, "settings/$picture", null), talk.mine!!.let { listOf(it.signed, it.imagePath, it.imageBase64) })
        assertEquals(listOf("settings/$picture"), talk.signers.map { it.imagePath })
        assertEquals(listOf("settings/$picture"), talk.talkPdf!!.signatures.map { it.imagePath })
        assertEquals("signed without a picture", listOf(true, null, null), rams.signers.single().let { listOf(it.signed, it.imagePath, it.imageBase64) })
        assertEquals("a signed talk stays; the rulebook has no rule for a RAMS", listOf(false, true), listOf(talk.mayTakeBack, rams.mayTakeBack))
        assertEquals(280, page.signatureImage!!.maxWidth)
        assertEquals("Remove this toolbox talk?", page.takeBack.removeQuestion)
    }

    /** Known issue #1595: somebody with an old and a new login has every row of theirs on a talk or RAMS named, to sign them all. */
    @Test fun somebodyUnderTwoIdsHasEveryRowOfTheirs() = runTest(timeout = 120.seconds) {
        fun row(id: String, issue: String, user: String) = mapOf("id" to id, "issueId" to issue, "userId" to user, "status" to "pending")
        val w = world(mapOf(
            "users" to base.getValue("users") + doc("boss-old", "organizationId" to "orgA", "email" to "boss@example.test", "role" to "admin", "firstName" to "Bo", "surname" to "Boss"),
            "organizations/orgA/settings/healthSafety_projects_P-NOW" to listOf(doc("healthSafety_projects_P-NOW",
                "talks" to listOf(mapOf("id" to "T1", "title" to "Ladders")),
                "issues" to listOf(
                    mapOf("id" to "I1", "talkId" to "T1", "weekCommencing" to "2026-12-07", "issuedAt" to "2026-12-07T09:00:00Z", "recipientUserIds" to listOf("admin-uid", "boss-old", "op-uid")),
                    mapOf("id" to "I2", "ramsDocumentId" to "R1", "issuedAt" to "2026-12-07T09:00:00Z", "recipientUserIds" to listOf("BOSS-OLD")),
                ),
                "ramsDocuments" to listOf(mapOf("id" to "R1", "title" to "Roof RAMS")),
                "signatures" to listOf(row("S1", "I1", "admin-uid"), row("S2", "I1", "boss-old"), row("S3", "I1", "op-uid"), row("S4", "I2", "BOSS-OLD")),
            )),
        ))
        val page = ready(HealthSafetyData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope).page)
        val (talk, rams) = listOf("I1", "I2").map { id -> page.issues.single { it.id == id }.mine!! }
        assertEquals("S1", talk.id)
        assertEquals("nobody else's, and none of another talk's", listOf(OwnSignatureRow("S2", "boss-old")), talk.others)
        assertEquals(OwnSignatureRow("S4", "BOSS-OLD") to emptyList<OwnSignatureRow>(), OwnSignatureRow(rams.id, rams.userId) to rams.others)
    }

    @Test fun healthAndSafetyFromBothCopies() = runTest(timeout = 120.seconds) {
        val w = world(mapOf(
            "organizations/orgA/settings/healthSafety_projects_P-NOW" to listOf(doc("healthSafety_projects_P-NOW",
                "talks" to listOf(mapOf("id" to "T1", "title" to "Ladders")),
                "issues" to listOf(mapOf("id" to "I1", "talkId" to "T1", "weekCommencing" to "2026-12-07", "issuedAt" to "2026-12-07T09:00:00Z", "recipientUserIds" to listOf("a", "b"))),
                "signatures" to listOf(mapOf("id" to "S1", "issueId" to "I1", "userId" to "a", "status" to "signed", "signedAt" to "2026-12-08T14:05:00Z", "signatureImageBase64" to "aW5r")),
                "ramsDocuments" to listOf(mapOf("id" to "R1", "title" to "Roof RAMS", "trade" to "Roofing", "version" to 2, "uploadedAt" to "2026-12-01T09:00:00Z", "reviewDate" to "2027-12-01T09:00:00Z")),
            )),
            "organizations/orgA/settings/healthSafety_projects_p-now" to listOf(doc("healthSafety_projects_p-now",
                // The copy with the file link is the one kept, whole (`mergeHealthSafetyRowCopies`), so its own days are shown.
                "ramsDocuments" to listOf(mapOf("id" to "R1", "title" to "Roof RAMS", "fileURL" to "https://files.test/rams.pdf",
                    "uploadedAt" to "2026-12-01T09:00:00Z", "reviewDate" to "2027-12-01T09:00:00Z")),
                "signatures" to listOf(mapOf("id" to "S2", "issueId" to "I1", "userId" to "b", "status" to "signed")),
                "otherDocuments" to listOf(mapOf("id" to "O1", "title" to "COSHH", "category" to "site_wide", "issuableToClient" to true)),
            )),
        ))
        val page = ready(HealthSafetyData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope).page)
        assertEquals(false, page.operativeMode)
        assertEquals(listOf("Ladders"), page.issues.map { it.title })
        assertEquals("complete", page.issues.single().status)
        assertEquals("2026-12-07", page.issues.single().weekDayKey)
        assertEquals("7 Dec 2026", page.issues.single().weekText)
        // The signed talk's PDF: its day and time on the organisation's clock, the signature, the talk's version and status.
        val signed = page.issues.single().signers.single { it.userId == "a" }
        assertEquals(listOf("8 Dec 2026, 14:05", "aW5r", 1_796_738_700_000), listOf(signed.signedText, signed.imageBase64, signed.signedAtMs))
        val pdf = page.issues.single().talkPdf!!
        assertEquals(listOf("T1", "Ladders", "approved"), listOf("id", "title", "status").map { pdf.talk.text(it) })
        assertEquals(1L, pdf.talk.siteLong("version"))
        assertEquals(mapOf("S1" to "aW5r", "S2" to null), pdf.signatures.associate { it.row.text("id") to it.imageBase64 })
        assertEquals(1_796_738_700_000, pdf.signatures.single { it.row.text("id") == "S1" }.row.siteLong("signedAtMs"))
        assertEquals(listOf("R1"), page.rams.map { it.id })
        assertEquals("https://files.test/rams.pdf", page.rams.single().url)
        assertEquals(listOf("COSHH"), page.others.map { it.title })
        assertNull(page.others.single().url)
        // What a document's own page says as well: the upload's time, the review day, and whether a client may have it.
        assertEquals(listOf("1 Dec 2026, 09:00", "1 Dec 2027"), page.rams.single().let { listOf(it.uploadedTimeText, it.reviewText) })
        assertEquals(listOf(null, true), page.others.single().let { listOf(it.uploadedTimeText, it.issuableToClient) })
    }

    /** RULEBOOK §39: a talk waiting for its time is not issued: not listed, and nobody is waited for. */
    @Test fun aScheduledTalkIsKeptApartFromTheOnesSent() = runTest(timeout = 120.seconds) {
        val w = world(mapOf(
            "organizations/orgA/settings/healthSafety_projects_p-now" to listOf(doc("healthSafety_projects_p-now",
                "talks" to listOf(mapOf("id" to "T1", "title" to "Ladders")),
                "issues" to listOf(
                    mapOf("id" to "I1", "talkId" to "T1", "weekCommencing" to "2026-12-07", "issuedAt" to "2026-12-07T09:00:00Z", "recipientUserIds" to listOf("a"), "status" to "awaiting"),
                    mapOf("id" to "I2", "talkId" to "T1", "weekCommencing" to "2099-01-05", "issuedAt" to "2026-12-07T09:00:00Z", "publishAt" to "2099-01-07T08:00:00Z",
                        "recipientUserIds" to listOf("admin-uid", "b"), "status" to "scheduled"),
                ),
                "signatures" to listOf(
                    mapOf("id" to "S1", "issueId" to "I1", "userId" to "a", "status" to "pending"),
                    mapOf("id" to "S2", "issueId" to "I2", "userId" to "admin-uid", "status" to "pending"),
                    mapOf("id" to "S3", "issueId" to "I2", "userId" to "b", "status" to "pending"),
                ),
            )),
        ))
        val page = ready(HealthSafetyData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope).page)
        assertEquals(listOf("I1"), page.issues.map { it.id })
        assertEquals(1, page.stats.awaitingSignatures)
        assertEquals("a talk still scheduled is not one to sign yet", 0, page.pendingMine)
        assertEquals(1, page.stats.signatureCount)
        assertEquals("one talk out, one still scheduled", 1 to 1, page.stats.talksIssued to page.stats.scheduledTalks)
        assertEquals("Open to sign", page.signerCopy.openToSign)
        assertEquals("Scheduled Toolbox Talks", page.scheduled.title)
        val waiting = page.scheduled.talks.single()
        assertEquals("I2", waiting.issue.id)
        assertEquals("Ladders", waiting.title)
        assertEquals("Scheduled for 7 Jan 2099, 08:00", waiting.whenText)
        assertEquals("2 recipients", waiting.recipientsText)
        assertEquals(listOf("admin-uid", "b"), waiting.issue.recipientUserIds)
        assertEquals("T1", page.storedTalks.single().jsonObject["id"]?.jsonPrimitive?.content)
    }

    /** The person's own talks by week, Overdue, and a built-in talk's name when the job holds no copy of it. */
    @Test fun aPersonsOwnTalksAreListedByWeekAndTheLateOnesAreOverdue() = runTest(timeout = 120.seconds) {
        val none = JsonArray(emptyList())
        val builtIn = engine.toolboxTalkPicker(none, none, "", null)!!.groups.first().talks.first()
        fun issue(id: String, talk: String, week: String, status: String = "awaiting") =
            mapOf("id" to id, "talkId" to talk, "weekCommencing" to week, "issuedAt" to "${week}T09:00:00Z", "recipientUserIds" to listOf("admin-uid"), "status" to status)
        fun row(id: String, issue: String, user: String, status: String) = mapOf("id" to id, "issueId" to issue, "userId" to user, "status" to status)
        val w = world(mapOf(
            "organizations/orgA/settings/healthSafety_projects_p-now" to listOf(doc("healthSafety_projects_p-now",
                "talks" to listOf(mapOf("id" to "T1", "title" to "Ladders", "trades" to listOf("Roofing"))),
                "issues" to listOf(issue("I3", builtIn.id, "2020-01-13"), issue("I2", "T1", "2020-01-06"), issue("I1", "T1", "2020-01-06", "completed")),
                "signatures" to listOf(
                    row("S3", "I3", "ADMIN-UID", "pending"), row("S2", "I2", "admin-uid", "pending"), row("S2b", "I2", "b", "signed"),
                    row("S1", "I1", "admin-uid", "signed"),
                ),
            )),
        ))
        val page = ready(HealthSafetyData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope).page)
        assertEquals(mapOf("I3" to builtIn.title, "I2" to "Ladders", "I1" to "Ladders"), page.issues.associate { it.id to it.title })
        assertEquals(mapOf("I3" to "Overdue", "I2" to "Overdue", "I1" to null), page.issues.associate { it.id to it.overdueText })
        assertEquals(mapOf("I3" to "Overdue", "I2" to "Overdue", "I1" to null), page.issues.associate { it.id to it.mine?.overdueText })
        assertEquals(mapOf("I3" to "S3", "I2" to "S2", "I1" to "S1"), page.issues.associate { it.id to it.mine?.id })
        assertEquals("Roofing", page.issues.first { it.id == "I2" }.trade)
        assertEquals(2, page.pendingMine)

        val talks = page.yourTalks
        assertEquals(listOf("13 Jan 2020", "6 Jan 2020"), talks.weeks.map { it.label })
        assertEquals("2020-01-13", talks.shownWeek(null))
        assertEquals(listOf("I3"), talks.issueIds(null))
        assertEquals(listOf("I2", "I1"), talks.issueIds("2020-01-06"))
        assertEquals("a week that is gone shows the newest", listOf("I3"), talks.issueIds("2019-12-30"))
        assertEquals(listOf("Your talks", "No talks this week"), listOf(talks.title, talks.emptyTitle))
    }

    @Test fun aJobWithNoHealthAndSafetyIsEmptyNotLoading() = runTest(timeout = 120.seconds) {
        val w = world()
        val page = ready(HealthSafetyData(engine, w.org, w.listener, w.session, "p-now", "projects", w.scope).page)
        assertTrue(page.issues.isEmpty() && page.rams.isEmpty() && page.others.isEmpty())
    }

    // MARK: Site map

    /** postcodes.io as the lookup sees it, kept off the network: SW1X 9HR is found, ZZ1 1ZZ is not. */
    private class Postcodes(var reachable: Boolean = true) : HttpClient {
        val sent = mutableListOf<String>()
        override suspend fun send(url: String, headers: Map<String, String>, body: ByteArray?): HttpAnswer {
            sent += body!!.decodeToString()
            if (!reachable) throw java.io.IOException("offline")
            return HttpAnswer(200, emptyMap(), """{"status":200,"result":[{"query":"SW1X 9HR","result":{"latitude":51.49,"longitude":-0.16}},{"query":"ZZ1 1ZZ","result":null}]}""".encodeToByteArray())
        }
    }

    private val dates = arrayOf("startDate" to at("2026-12-01T09:00:00Z"), "endDate" to at("2026-12-20T09:00:00Z"))
    private val mapJobs = mapOf(
        "organization" to listOf(doc("orgA", "name" to "Acme Build", "countryCode" to "GB", "defaultLatitude" to 51.5, "defaultLongitude" to -0.1)),
        "projects" to listOf(
            doc("p-now", "jobNumber" to "P1", "siteName" to "High Street", "siteAddress" to "1 High St, Leeds", "client" to mapOf("name" to "Acme"), *dates),
            doc("p-pin", "jobNumber" to "P2", "siteName" to "Pinned", "siteAddress" to "Dock Road", "latitude" to 51.4975, "longitude" to -0.1612, "usesMapPinForLocation" to true, *dates),
            doc("p-code", "jobNumber" to "P3", "siteName" to "By postcode", "siteAddress" to "35 Pont Street, London, SW1X 9HR", *dates),
            doc("p-lost", "jobNumber" to "P5", "siteName" to "No such code", "siteAddress" to "Nowhere, ZZ1 1ZZ", *dates),
            doc("p-off", "jobNumber" to "P4", "siteName" to "Off", "isLive" to false, *dates),
            doc("p-done", "jobNumber" to "P6", "siteName" to "Finished", "siteAddress" to "Quay", "startDate" to at("2026-11-02T09:00:00Z"), "endDate" to at("2026-11-20T09:00:00Z")),
        ),
    )

    private fun siteMap(w: World, http: HttpClient, done: Flow<Boolean> = flowOf(false)): SiteMapData {
        val folder = java.io.File(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "site-map-test-${java.util.UUID.randomUUID()}")
        return SiteMapData(engine, w.org, w.listener, w.session, flowOf("2026-12-08"), done, PostcodeLookup(engine, folder, http), w.scope, online = flowOf(true))
    }

    private suspend fun placed(map: SiteMapData): SiteMapPage =
        (map.page.first { it is SiteState.RulesUnavailable || it is SiteState.Ready && !it.value.locating } as SiteState.Ready).value

    /** The saved pin first, then the address's postcode; the others are listed with the rulebook's reason. */
    @Test fun theSiteMapPlacesEachJobAsTheRulebookSays() = runTest(timeout = 120.seconds) {
        val w = world(mapJobs)
        val http = Postcodes()
        val map = siteMap(w, http)
        val page = placed(map)
        assertEquals("2026-12-08" to "Tue 8 Dec 2026", page.dayKey to page.dayText)
        assertEquals(listOf("p-code", "p-lost", "p-now", "p-pin"), page.jobs.map { it.id }.sorted())
        val points = page.jobs.associate { it.id to it.point }
        assertEquals(MapPoint(51.4975, -0.1612), points["p-pin"])
        assertEquals(MapPoint(51.49, -0.16), points["p-code"])
        assertEquals(listOf(null, null), listOf(points["p-now"], points["p-lost"]))
        val job = page.jobs.single { it.id == "p-now" }
        assertEquals(listOf("projects", "P1", "High Street", "Acme"), listOf(job.kind, job.jobNumber, job.siteName, job.client))
        assertEquals("only the postcodes leave the phone", 1, http.sent.size)
        assertEquals(setOf("SW1X 9HR", "ZZ1 1ZZ"), Regex("[A-Z]+[0-9]+[A-Z]? [0-9][A-Z]{2}").findAll(http.sent.single()).map { it.value }.toSet())

        assertEquals(mapOf("p-now" to "No postcode in the address", "p-lost" to "Postcode ZZ1 1ZZ not found"), page.unplaced.associate { it.id to it.reason })
        assertTrue(page.unplaced.all { it.canSetPin && !it.lookupFailed })
        assertEquals("2 jobs could not be placed on the map.", page.unplacedText)
        assertEquals(MapPoint(51.5, -0.1), page.office)
        assertEquals("the download reaches the day and the day before, and has answered", WeekBookings.Arrived, page.bookings)
        assertEquals("Dock Road", map.job("p-pin", "projects")?.text("siteAddress"))
        assertNull(map.job("p-pin", "smallWorks"))
    }

    @Test fun aLookupThatCannotBeReachedIsNotAMissingPostcode() = runTest(timeout = 120.seconds) {
        val page = placed(siteMap(world(mapJobs), Postcodes(reachable = false)))
        assertEquals(setOf("p-code", "p-lost"), page.unplaced.filter { it.lookupFailed }.map { it.id }.toSet())
        assertTrue(page.unplaced.none { it.reason.contains("not found") })
    }

    /** "Show completed jobs" adds the finished ones, never a job that is not live (`siteMapJobShown`). */
    @Test fun completedJobsAreShownWhenAskedFor() = runTest(timeout = 120.seconds) {
        val w = world(mapJobs)
        val without = placed(siteMap(w, Postcodes())).jobs.map { it.id }.toSet()
        val with = placed(siteMap(w, Postcodes(), flowOf(true))).jobs.map { it.id }.toSet()
        assertEquals(setOf("p-done"), with - without)
        assertTrue("p-off" !in with)
    }

    /** The tapped job's card, from the day's own figures. */
    @Test fun aJobsCardHasTheDaysFigures() = runTest(timeout = 120.seconds) {
        val w = world()
        val state = DailyOverviewData(engine, w.org, w.listener, w.session, BankHolidays(engine, FakeNagerDate(emptyList())), w.scope, nowMs = now).day("2026-12-08").first { it is DailyOverviewState.Ready || it is DailyOverviewState.RulesUnavailable }
        // The labour and the manager bookings, each with where its download starts: an empty list would read as "all here".
        assertEquals(listOf(true, true), (state as DailyOverviewState.Ready).bookingReads.map { it.window != null })
        val job = (w.org.jobs.first { it is Live.Rows } as Live.Rows).items.single { it.text("id") == "p-now" }
        val day = engine.siteMapJobDay(state, job, emptyList(), w.session)!!
        assertEquals("p-now" to "2026-12-08", day.jobId to day.dayKey)
        assertEquals("Pat Lee", day.manager)
        assertEquals("0" to null, day.overtimeHours to day.overtimeRate)
        assertTrue(day.hours.toDouble() > 0)
        assertEquals(listOf("Ola Op"), day.people.map { it.name })
        assertTrue(day.onLeave.isEmpty())
    }

    /** A job's Location page: the pin when there is one, else its postcode. */
    @Test fun aJobsPlaceForItsLocationPage() = runTest(timeout = 120.seconds) {
        val w = world(mapJobs)
        val rows = (w.org.jobs.first { it is Live.Rows } as Live.Rows).items.associateBy { it.text("id") }
        val folder = java.io.File(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "site-map-test-${java.util.UUID.randomUUID()}")
        val lookup = PostcodeLookup(engine, folder, Postcodes())
        assertEquals(MapPoint(51.4975, -0.1612), jobPlace(engine, lookup, flowOf(rows["p-pin"]), flowOf(true), w.scope).first())
        assertEquals(MapPoint(51.49, -0.16), jobPlace(engine, lookup, flowOf(rows["p-code"]), flowOf(true), w.scope).first { it != null })
        assertNull(jobPlace(engine, lookup, flowOf(rows["p-now"]), flowOf(true), w.scope).first())
    }
}
