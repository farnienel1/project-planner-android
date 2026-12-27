package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.MaterialCatalogueCounts
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.jobRecordIds
import us.projectplanner.android.rulebook.text
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds
import us.projectplanner.android.rulebook.textConstant

/**
 * Materials, the material catalogue, wholesalers and qualifications from stored documents, through the rulebook's
 * readers and rules, as the app runs them. Today is Tuesday 8 December 2026 in London (week Monday 7 – Sunday 13).
 * Ada is the admin; Ollie is an operative with an `operatives` row.
 */
@RunWith(AndroidJUnit4::class)
class MaterialsDataTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private fun at(iso: String) = Timestamp(Instant.parse(iso).epochSecond, 0)
    private fun doc(id: String, vararg pairs: Pair<String, Any?>) = StoredDocument(id, FirestoreJson.document(mapOf(*pairs)))

    private fun line(id: String, job: String, day: String, name: String, addedAt: String, vararg more: Pair<String, Any?>) = doc(
        id, "projectId" to job, "material" to name, "quantity" to 2, "orderUnit" to "Drum", "contentAmount" to 50, "contentMeasure" to "m",
        "date" to at("${day}T12:00:00Z"), "status" to "draft", "addedBy" to "Ada Admin", "addedAt" to at(addedAt), *more,
    )

    private val stored = mapOf(
        "users" to listOf(
            doc("ada", "organizationId" to "orgA", "email" to "ada@example.test", "role" to "admin", "firstName" to "Ada", "surname" to "Admin", "passwordSet" to true),
            doc("ollie", "organizationId" to "orgA", "email" to "ollie@example.test", "role" to "operative", "firstName" to "Ollie", "surname" to "Op", "passwordSet" to true),
            doc("nina", "organizationId" to "orgA", "email" to "nina@example.test", "role" to "operative", "firstName" to "Nina", "surname" to "New", "passwordSet" to true),
        ),
        "operatives" to listOf(
            doc(
                "op-ollie", "firstName" to "Ollie", "lastName" to "Op", "email" to "ollie@example.test", "isActive" to true,
                "qualifications" to listOf(mapOf("id" to "Q1", "name" to "ECS Gold Card"), mapOf("id" to "Q2", "name" to "CSCS")),
                "qualificationExpiryDates" to mapOf("Q1" to at("2027-01-01T00:00:00Z")),
                "qualificationCertificateURLs" to mapOf("Q2" to "https://example.test/cscs.pdf"),
            ),
        ),
        "materials" to listOf(
            line("m-today-old", "job1", "2026-12-08", "Twin & Earth 2.5mm", "2026-12-01T09:00:00Z", "brand" to "Prysmian", "productCode" to "TE25"),
            line("m-today-new", "job1", "2026-12-08", "Back box", "2026-12-02T09:00:00Z", "status" to "ordered", "lastSentAt" to at("2026-12-03T09:00:00Z")),
            line("m-thursday", "job1", "2026-12-10", "Socket", "2026-12-01T09:00:00Z"),
            line("m-next-week", "job1", "2026-12-15", "Trunking", "2026-12-01T09:00:00Z"),
            line("m-other-job", "job2", "2026-12-08", "Copper pipe", "2026-12-01T09:00:00Z"),
        ),
        "materialSendRecords" to listOf(
            doc(
                "s-old", "projectId" to "job1", "requestType" to "Quote", "sentAt" to at("2026-12-01T09:00:00Z"), "sentBy" to "Ada Admin",
                "recipients" to listOf(mapOf("name" to "Sam", "email" to "sam@cef.test", "wholesalerName" to "CEF")),
                "lines" to listOf(mapOf("materialId" to "m1", "name" to "Cable", "quantity" to 3, "unit" to "Box")),
            ),
            doc(
                "s-new", "projectId" to "job1", "requestType" to "Order", "sentAt" to at("2026-12-05T09:00:00Z"), "sentBy" to "Ada Admin",
                "recipients" to emptyList<Any>(),
                "lines" to listOf(mapOf("materialId" to "m2", "name" to "Twin & Earth", "quantity" to 2, "unit" to "Drum", "quantityText" to "2no 50m drums")),
            ),
            doc("s-other", "projectId" to "job2", "requestType" to "Order", "sentAt" to at("2026-12-06T09:00:00Z"), "sentBy" to "Ada Admin"),
        ),
        "materialCatalogue" to listOf(
            doc("c-twin", "name" to "Twin & Earth 2.5mm", "brand" to "Prysmian", "productCode" to "TE25", "category" to "Electrical", "orderUnit" to "Drum", "contentAmount" to 50, "contentMeasure" to "m", "createdAt" to at("2026-11-02T10:00:00Z"), "createdByName" to "Ada Admin"),
            doc("c-socket", "name" to "Socket", "brand" to "Custom", "orderUnit" to "Each", "size" to "1.0"),
            doc("c-pipe", "name" to "Copper pipe", "category" to "Plumbing", "orderUnit" to "Length", "size" to "15mm"),
        ),
        "wholesalers" to listOf(
            doc("w-zeta", "name" to "Zeta Supplies", "contacts" to listOf(mapOf("name" to "Zoe", "email" to "zoe@zeta.test"))),
            doc("w-acme", "name" to "acme electrical", "trade" to "Electrical", "accountNumber" to "AC-1", "contacts" to listOf(mapOf("name" to "Al", "email" to "al@acme.test"), mapOf("name" to "Bea", "email" to ""))),
        ),
        "qualifications" to listOf(
            doc("Q2", "name" to "CSCS", "section" to "Health, Safety & Environment"),
            doc("Q1", "name" to "ECS Gold Card", "section" to "Electrical", "code" to "EL-ECS", "awardingBody" to "JIB"),
            doc("Q3", "name" to "First aid"),
        ),
    )

    /** Rows for each plan entry, `in` filters applied as Firestore would. */
    private class Listener(private val stored: Map<String, List<StoredDocument>>) : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            flowOf(PlannedRows(queries.flatMap { q ->
                val docs = stored[q.collection].orEmpty()
                when (q) {
                    is PlannedQuery.Where -> docs.filter { (it.data[q.field] as? JsonPrimitive)?.content in q.values }
                    else -> docs
                }
            }.distinctBy { it.id }, false, 0))
        override fun listenUsers(organizationId: String) = flowOf(PlannedRows(stored["users"].orEmpty(), false, 0))
        override fun listenOrganization(organizationId: String) = flowOf(PlannedRows(emptyList(), false, 0))
        override fun listenDocument(path: String) = flowOf(PlannedRows(emptyList(), false, 0))
    }

    private val scope = CoroutineScope(Dispatchers.Default)
    private val now = { Instant.parse("2026-12-08T10:00:00Z").toEpochMilli() }
    private val listener = Listener(stored)

    private suspend fun session(uid: String): Session {
        val raw = stored.getValue("users").first { it.id == uid }.data
        val person = (engine.call("parseUserDocument", JsonArray(listOf(
            JsonPrimitive(uid), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))) as RuleAnswer.Value).json as JsonObject
        return Session(uid, person.text("email"), "orgA", "Acme Build", zone, raw.text("role") ?: "operative", person, raw)
    }

    private suspend fun org(session: Session) =
        OrganizationData(engine, listener, session, MutableStateFlow(null), flowOf(emptyList()), scope, nowMs = now)

    private suspend fun <T> ready(flow: Flow<ReadState<T>>): T {
        val state = flow.first { it !is ReadState.Loading }
        assertTrue("got $state", state is ReadState.Ready)
        return (state as ReadState.Ready).value
    }

    private suspend fun materials(uid: String, weekOffset: Int = 0, dayIndex: Int? = null): JobMaterials {
        val session = session(uid)
        return ready(JobMaterialsData(engine, org(session), listener, session, "job1", scope, now).state(weekOffset, dayIndex))
    }

    @Test fun aJobsWeekIsTheOrganisationsWithTodaySelected() = runTest(timeout = 120.seconds) {
        val m = materials("ada")
        assertEquals("2026-12-08", m.todayKey)
        assertEquals((7..13).map { "2026-12-%02d".format(it) }, m.weekDays)
        assertEquals("2026-12-08", m.selectedDay)
        assertEquals(3, m.weekCount)
        assertEquals(setOf("2026-12-08", "2026-12-10"), m.daysWithLines)
        // Newest added first; the other job's line is not read.
        assertEquals(listOf("m-today-new", "m-today-old"), m.dayLines.map { it.row.text("id") })
        assertEquals("2no 50m drums", m.dayLines.first().row.text("quantityText"))
        assertEquals("ordered", m.dayLines.first().row.text("status"))
        // Sent on Thursday 3 December, five organisation days before today; a draft has no send day.
        assertEquals("2026-12-03", m.dayLines.first().sentDayKey)
        assertEquals(5, m.dayLines.first().sentDaysAgo)
        assertNull(m.dayLines.last().sentDayKey)
        assertNull(m.dayLines.last().sentDaysAgo)
    }

    /** `canManageMaterialLine`: an admin any line; an operative only the ones they added. */
    @Test fun whoMayChangeEachLine() = runTest(timeout = 120.seconds) {
        assertEquals(listOf(true, true), materials("ada").dayLines.map { it.mayManage })
        val session = session("ollie")
        val theirs = Listener(stored + ("materials" to listOf(
            line("m-own", "job1", "2026-12-08", "Glue", "2026-12-03T09:00:00Z", "addedByUserId" to "ollie", "addedBy" to "Ollie Op"),
            line("m-older", "job1", "2026-12-08", "Tape", "2026-12-02T09:00:00Z", "addedBy" to "Ollie Op"),
            line("m-adas", "job1", "2026-12-08", "Cable", "2026-12-01T09:00:00Z"),
        )))
        val org = OrganizationData(engine, theirs, session, MutableStateFlow(null), flowOf(emptyList()), scope, nowMs = now)
        val m = ready(JobMaterialsData(engine, org, theirs, session, "job1", scope, now).state(0, null))
        assertEquals(listOf("m-own" to true, "m-older" to true, "m-adas" to false), m.dayLines.map { it.row.text("id") to it.mayManage })
    }

    /** P782, known issue #820: a line stored without a day stands on the day it was added, the organisation's (00:30 on the 9th in Paris). */
    @Test fun aLineStoredWithoutADayIsOnTheDayItWasAdded() = runTest(timeout = 120.seconds) {
        val session = session("ada").copy(timeZone = "Europe/Paris")
        fun undated(id: String, vararg more: Pair<String, Any?>) = doc(id, "projectId" to "job1", "material" to "Cable", "quantity" to 2, "orderUnit" to "Drum", *more)
        val held = Listener(stored + ("materials" to listOf(undated("m-added", "addedAt" to at("2026-12-08T23:30:00Z")), undated("m-none"))))
        val org = OrganizationData(engine, held, session, MutableStateFlow(null), flowOf(emptyList()), scope, nowMs = now)
        val data = JobMaterialsData(engine, org, held, session, "job1", scope, now)
        val m = ready(data.state(0, 2))
        assertEquals(setOf("2026-12-09"), m.daysWithLines)
        assertEquals("one with no date at all is on no day", listOf("m-added"), m.dayLines.map { it.row.text("id") })
        assertEquals("it is under No date, and an admin may change it", listOf("m-none" to true), m.noDateLines.map { it.row.text("id") to it.mayManage })
        assertEquals("No date", m.noDateText)
        assertEquals("on today least of all", emptyList<MaterialLine>(), ready(data.state(0, 1)).dayLines)
        assertEquals("the list opens on it", MaterialDayPlace(0, 2), data.nearestDay(null))
    }

    /** `materialsNearestDayWithLines`: a day with no line gives way to the nearest one that has, also in another week. */
    @Test fun theDayTheListOpensOn() = runTest(timeout = 120.seconds) {
        val session = session("ada")
        suspend fun data(vararg days: String): JobMaterialsData {
            val held = Listener(stored + ("materials" to days.mapIndexed { i, day -> line("m$i", "job1", day, "Glue", "2026-12-01T09:00:00Z") }))
            val org = OrganizationData(engine, held, session, MutableStateFlow(null), flowOf(emptyList()), scope, nowMs = now)
            return JobMaterialsData(engine, org, held, session, "job1", scope, now)
        }
        assertNull("today has a line", data("2026-12-08", "2026-12-09").nearestDay(null))
        assertEquals(MaterialDayPlace(0, 3), data("2026-12-10", "2026-12-15").nearestDay(null))
        assertEquals(MaterialDayPlace(1, 1), data("2026-12-15").nearestDay(null))
        assertEquals(MaterialDayPlace(-1, 6), data("2026-12-06").nearestDay(null))
        assertEquals("from the day shown", MaterialDayPlace(1, 1), data("2026-12-08", "2026-12-15").nearestDay("2026-12-14"))
        assertNull(data().nearestDay(null))
    }

    @Test fun aSendLateInTheEveningIsTheOrganisationsDayNotThePhones() = runTest(timeout = 120.seconds) {
        // Now is 23:00 on 8 December in Auckland. Sent at 00:30 on 8 December there (11:30 UTC on the 7th, the 7th in
        // London or UTC): the organisation's today, 0 days ago. The line is for midday on the 8th, Auckland time.
        val session = session("ada").copy(timeZone = "Pacific/Auckland")
        val auckland = Listener(stored + ("materials" to listOf(
            line(
                "m-sent", "job1", "2026-12-08", "Cable", "2026-12-01T09:00:00Z",
                "date" to at("2026-12-07T23:00:00Z"), "status" to "ordered", "lastSentAt" to at("2026-12-07T11:30:00Z"),
            ),
        )))
        val nowAuckland = { Instant.parse("2026-12-08T10:00:00Z").toEpochMilli() }
        val org = OrganizationData(engine, auckland, session, MutableStateFlow(null), flowOf(emptyList()), scope, nowMs = nowAuckland)
        val m = ready(JobMaterialsData(engine, org, auckland, session, "job1", scope, nowAuckland).state(0, null))
        assertEquals("2026-12-08", m.todayKey)
        val sent = m.dayLines.single { it.row.text("id") == "m-sent" }
        assertEquals("2026-12-08", sent.sentDayKey)
        assertEquals(0, sent.sentDaysAgo)
    }

    /**
     * Pull to refresh (iOS `MaterialsView` `.refreshable`, :63): the lines are read again through
     * `parseMaterialLineDocument` over what the listener holds, the listener is kept, and the page is the same. The
     * engine is the real one, wrapped to count the trips that carry `parseMaterialLineDocument`: without a read again
     * after [JobMaterialsData.refresh] (a refresh that does nothing) the count never moves and the test fails.
     */
    @Test fun aPullReadsTheHeldLinesAgainAndKeepsTheListener() = runTest(timeout = 120.seconds) {
        val session = session("ada")
        var materialListens = 0
        val counting = object : PlannedListener by listener {
            override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
                if (queries.any { it.collection == "materials" }) materialListens++
                return listener.listen(organizationId, queries, dateFromMs)
            }
        }
        val lineReads = AtomicInteger(0)
        val real = engine
        val spy = object : RulebookEngine by real {
            override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
                if (calls.any { it.function == "parseMaterialLineDocument" }) lineReads.incrementAndGet()
                return real.batch(calls)
            }
        }
        val data = JobMaterialsData(spy, org(session), counting, session, "job1", scope, now)
        val page = data.state(0, null)
        // Held open for the whole test, as the screen holds it, so the shared lines stay attached across the pull.
        val holding = scope.launch { page.collect {} }
        // Let go of the page even when an assertion fails, so its collector doesn't outlive the test.
        try {
            val before = ready(page)
            val readsBefore = lineReads.get()
            assertTrue("the lines were read through parseMaterialLineDocument", readsBefore > 0)

            data.refresh()
            // Real time (the engine works on its own dispatcher): wait for the lines to be read again.
            withContext(Dispatchers.Default) {
                withTimeout(30_000) { while (lineReads.get() <= readsBefore) delay(20) }
            }
            val after = ready(page)
            assertEquals(before, after)
            assertEquals(listOf("m-today-new", "m-today-old"), after.dayLines.map { it.row.text("id") })
            assertEquals("the materials listener was kept", 1, materialListens)
        } finally {
            holding.cancel()
        }
    }

    /**
     * "Draft ready to send" (iOS `MaterialsDraftSendBanner`): for staff while a line of the job is not sent on any day,
     * going to the nearest day with a draft with only its drafts ticked (1.187.0), as web; with the company's cut-off once it is read.
     */
    @Test fun theDraftBannerAndTheDayItOpens() = runTest(timeout = 120.seconds) {
        materials("ada").let { assertEquals("2026-12-08" to listOf("m-today-old"), it.draftDay to it.draftLineIds); assertNull("no company settings read", it.cutOff) }
        materials("ada", dayIndex = 0).let {
            assertEquals("a day with nothing goes to the nearest one with a draft", "2026-12-08" to listOf("m-today-old"), it.draftDay to it.draftLineIds)
            assertEquals(emptyList<String>(), it.dayLines.map { line -> line.row.text("id") })
        }
        assertEquals("2026-12-15" to listOf("m-next-week"), materials("ada", weekOffset = 1, dayIndex = 1).let { it.draftDay to it.draftLineIds })
        assertNull("not in operative mode", materials("ollie").draftDay)

        val session = session("ada")
        suspend fun page(vararg statuses: String): JobMaterials {
            val rows = statuses.mapIndexed { i, status -> line("m$i", "job1", "2026-12-08", "Glue", "2026-12-01T09:00:00Z", "status" to status) }
            val held = object : PlannedListener by Listener(stored + ("materials" to rows)) {
                override fun listenOrganization(organizationId: String) =
                    flowOf(PlannedRows(listOf(doc("orgA", "settings" to mapOf("materialCutOff" to mapOf("materialCutOffHour" to 14, "materialCutOffMinute" to 30)))), false, 0))
            }
            val org = OrganizationData(engine, held, session, MutableStateFlow(null), flowOf(emptyList()), scope, nowMs = now)
            val state = JobMaterialsData(engine, org, held, session, "job1", scope, now).state(0, null)
            // The page shows at once; the cut-off follows when the company's document is read.
            return (state.first { it is ReadState.Ready && (it.value.draftDay == null || it.value.cutOff != null) } as ReadState.Ready).value
        }
        page("ordered", "draft").let { assertEquals("2026-12-08", it.draftDay); assertEquals("14:30", it.cutOff) }
        page("ordered", "sentForQuote").let { assertNull("everything sent", it.draftDay); assertNull(it.cutOff) }
    }

    @Test fun anAdminSeesTheHistoryAnOperativeDoesNot() = runTest(timeout = 120.seconds) {
        materials("ada").let { assertEquals(true, it.canViewHistory); assertEquals(false, it.operativeMode) }
        materials("ollie").let { assertEquals(false, it.canViewHistory); assertEquals(true, it.operativeMode) }
    }

    @Test fun theWeekMovesAndKeepsTheChosenDay() = runTest(timeout = 120.seconds) {
        val next = materials("ada", weekOffset = 1, dayIndex = 1)
        assertEquals("2026-12-14", next.weekDays.first())
        assertEquals("2026-12-15", next.selectedDay)
        assertEquals(listOf("m-next-week"), next.dayLines.map { it.row.text("id") })
        // Away from this week with no day chosen: Monday.
        assertEquals("2026-11-30", materials("ada", weekOffset = -1).selectedDay)
        assertEquals(listOf("m-thursday"), materials("ada", dayIndex = 3).dayLines.map { it.row.text("id") })
    }

    private suspend fun history(uid: String): MaterialHistory {
        val session = session(uid)
        return ready(JobMaterialHistoryData(engine, org(session).viewer, listener, session, "job1").state)
    }

    @Test fun anOperativeIsNotShownTheHistory() = runTest(timeout = 120.seconds) {
        assertEquals(MaterialHistory.NotAllowed, history("ollie"))
    }

    @Test fun theHistoryIsTheJobsSendsNewestFirst() = runTest(timeout = 120.seconds) {
        val sends = (history("ada") as MaterialHistory.Sends).sends
        assertEquals(listOf("s-new", "s-old"), sends.map { it.record.text("id") })
        assertEquals(listOf("order", "quote"), sends.map { it.record.text("requestType") })
        // Stored text as sent; without one, the rulebook's own words.
        assertEquals(listOf("2no 50m drums"), sends[0].lineTexts)
        assertEquals(listOf("3 Boxes"), sends[1].lineTexts)
    }

    @Test fun theCatalogueGroupsAndSearches() = runTest(timeout = 120.seconds) {
        val data = MaterialCatalogueData(engine, listener, session("ada"), scope)
        val all = ready(data.state(""))
        assertEquals(listOf("Copper pipe", "Socket", "Twin & Earth 2.5mm"), all.items.map { it.row.text("name") })
        assertEquals(listOf("Electrical", "Other", "Plumbing"), all.groups.map { it.category })
        assertNull(all.matches)
        val twin = all.items.last()
        assertEquals("Drum", twin.unitLabel)
        assertEquals("50m", twin.texts.content)
        assertEquals("Prysmian", twin.texts.brand)
        assertEquals("2026-11-02", twin.addedDayKey)
        val socket = all.items[1]
        assertEquals("N/A", socket.texts.brand)
        assertEquals("", socket.texts.size)
        assertEquals(listOf("Twin & Earth 2.5mm"), ready(data.state("TE25")).matches?.map { it.row.text("name") })
        assertEquals(emptyList<String>(), ready(data.state("zzzz")).matches?.map { it.row.text("name") })
        assertEquals("c-pipe", ready(data.item("c-pipe"))?.row?.text("id"))
        assertNull(ready(data.item("gone")))
    }

    /** The header's figures through the real rulebook, of the whole catalogue whatever is searched; the item with no brand of its own is none. */
    @Test fun theCataloguesThreeFigures() = runTest(timeout = 120.seconds) {
        val addedDay = Instant.parse("2026-11-02T18:00:00Z").toEpochMilli()
        val data = MaterialCatalogueData(engine, listener, session("ada"), scope, withCounts = true) { addedDay }
        assertEquals(Answered(MaterialCatalogueCounts(brands = 1, categories = 3, addedToday = 1)), ready(data.state("")).counts)
        assertEquals(Answered(MaterialCatalogueCounts(brands = 1, categories = 3, addedToday = 1)), ready(data.state("TE25")).counts)
    }

    @Test fun wholesalersAreByNameWithOnePrimaryContact() = runTest(timeout = 120.seconds) {
        val data = WholesalersData(engine, listener, session("ada"), scope)
        val list = ready(data.list)
        assertEquals(listOf("acme electrical", "Zeta Supplies"), list.map { it.text("name") })
        val acme = ready(data.wholesaler("w-acme"))!!
        val contacts = (acme["contacts"] as JsonArray).map { it as JsonObject }
        assertEquals(listOf("Al", "Bea"), contacts.map { it.text("name") })
        assertEquals(1, contacts.count { (it["isPrimary"] as JsonPrimitive).content == "true" })
        assertNull(ready(data.wholesaler("gone")))
    }

    /** The town, the search and the address as shown, through the real rulebook; the counts are every wholesaler's. */
    @Test fun wholesalersAreSearchedByTown() = runTest(timeout = 120.seconds) {
        val more = Listener(stored + ("wholesalers" to stored.getValue("wholesalers") + doc("w-leeds", "name" to "Bolt", "address" to "1 High St, Leeds, LS1 1AA")))
        val data = WholesalersData(engine, more, session("ada"), scope)
        val found = ready(data.search("leeds"))
        assertEquals(3, found.all.size)
        assertEquals(listOf("Bolt" to "Leeds"), found.matches.map { it.row.text("name") to it.place.city })
        assertEquals("1 High St, Leeds, LS1 1AA", ready(data.shown("w-leeds"))!!.place.address)
    }

    /**
     * What was sent to a wholesaler: by a contact's email or the stored name, newest first, "Last order" the newest
     * order (not the newer quote), and the history's filters. An operative is not read anything.
     */
    @Test fun aWholesalersSendsAndTheirHistory() = runTest(timeout = 120.seconds) {
        fun send(id: String, job: String, type: String, sentAt: String, to: Map<String, Any?>, vararg more: Pair<String, Any?>) = doc(
            id, "projectId" to job, "requestType" to type, "sentAt" to at(sentAt), "sentBy" to if (id == "s-quote") "Olga Old" else "Ada Admin", "recipients" to listOf(to),
            "lines" to listOf(mapOf("materialId" to "m1", "name" to "Cable", "quantity" to 3, "unit" to "Box")), *more,
        )
        val people = stored.getValue("users") + listOf(
            doc("mia", "organizationId" to "orgA", "email" to "mia@example.test", "role" to "manager", "firstName" to "Mia", "surname" to "Manager", "passwordSet" to true),
            doc("gone", "organizationId" to "orgA", "email" to "gone@example.test", "role" to "manager", "firstName" to "Gus", "surname" to "Gone", "passwordSet" to true, "isActive" to false),
        )
        val works = listOf(
            doc("job2", "organizationId" to "orgA", "jobNumber" to "J-2", "siteName" to "Yard", "status" to "live", "createdAt" to at("2026-11-01T09:00:00Z")),
            doc("job1", "organizationId" to "orgA", "jobNumber" to "J-1", "siteName" to "Mill", "status" to "live", "createdAt" to at("2026-11-02T09:00:00Z")),
        )
        val sends = Listener(stored + ("users" to people) + ("projects" to works) + ("materialSendRecords" to listOf(
            // Filed by an older iPhone under the id it worked out for job1 (point 138): still that job's.
            send("s-order", engine.jobRecordIds("job1")!!.last(), "Order", "2026-12-05T09:00:00Z", mapOf("name" to "Al", "email" to "AL@acme.test"), "materialsDate" to at("2026-12-07T12:00:00Z")),
            send("s-quote", "job2", "Quote", "2026-12-07T09:00:00Z", mapOf("name" to "Someone", "email" to "x@y.test", "wholesalerName" to "Acme Electrical")),
            send("s-zeta", "job1", "Order", "2026-12-08T09:00:00Z", mapOf("name" to "Zoe", "email" to "zoe@zeta.test")),
        )))
        suspend fun data(uid: String): WholesalerActivityData {
            val session = session(uid)
            val org = OrganizationData(engine, sends, session, MutableStateFlow(null), flowOf(emptyList()), scope, nowMs = now)
            return WholesalerActivityData(engine, org.viewer, org.jobs, org.users, sends, session, WholesalersData(engine, sends, session, scope).wholesaler("w-acme"), scope, now)
        }
        val ada = data("ada")
        val shown = (ready(ada.state) as WholesalerSendsAccess.Allowed).sends
        assertEquals(listOf("s-quote", "s-order"), shown.history.map { it.record.text("id") })
        assertEquals(shown.history, shown.recent)
        assertEquals(listOf("J-2 · Yard", "J-1 · Mill"), shown.history.map { it.job })
        assertEquals(1, shown.totalOrders)
        assertEquals("2026-12-05" to 3, shown.lastOrder?.let { it.dayKey to it.daysAgo })
        assertEquals("Order · 1 item", shown.history.last().title)
        assertEquals("2026-12-07", shown.history.last().materialsDayKey)
        // The history's menus, as iOS: every job, and who sent something to this wholesaler with everyone active who may
        // order (`canSendMaterialOrders`: not the operatives, not somebody who left), each once.
        assertEquals(listOf("J-1 · Mill", "J-2 · Yard"), shown.jobs)
        assertEquals(listOf("Ada Admin", "Mia Manager", "Olga Old"), shown.senders)
        suspend fun ids(filter: WholesalerHistoryFilter) = ready(ada.history(filter)).map { it.record.text("id") }
        assertEquals(listOf("s-quote"), ids(WholesalerHistoryFilter()))
        assertEquals(listOf("s-order"), ids(WholesalerHistoryFilter("order", dayKey = "2026-12-07", query = "cable")))
        assertEquals(emptyList<String>(), ids(WholesalerHistoryFilter("order", dayKey = "2026-12-05")))
        assertEquals(emptyList<String>(), ids(WholesalerHistoryFilter("order", sender = "Someone else")))
        assertEquals(WholesalerSendsAccess.NotAllowed, ready(data("ollie").state))
    }

    @Test fun theQualificationLibraryHasTheRulebooksChipsAndSearch() = runTest(timeout = 120.seconds) {
        val data = QualificationLibraryData(engine, listener, session("ada"), scope)
        val all = ready(data.state("", null))
        assertEquals(3, all.total)
        assertEquals("All", all.section)
        assertEquals(listOf("All" to 3, "Electrical" to 1, "Health & Safety" to 1, "Other" to 1), all.chips.map { it.label to it.count })
        assertEquals(listOf("CSCS", "ECS Gold Card", "First aid"), all.rows.map { it.record.text("name") })
        // Each row keeps its document id (list keys and tags), whatever its place in the list.
        assertEquals(listOf("Q2", "Q1", "Q3"), all.rows.map { it.id })
        assertEquals(listOf("Q1"), ready(data.state("", "Electrical")).rows.map { it.id })
        assertEquals(listOf("Q2"), ready(data.state("cscs", null)).rows.map { it.id })
    }

    /** The picker (iOS `AssignQualificationsPickerView`): what the person has is out of the rows, chips and search alike. */
    @Test fun thePickerLeavesOutWhatThePersonAlreadyHas() = runTest(timeout = 120.seconds) {
        val data = QualificationLibraryData(engine, listener, session("ada"), scope)
        val left = ready(data.state("", null, without = setOf("Q1")))
        assertEquals("the whole library's size: an empty library reads differently from nothing left", 3, left.total)
        assertEquals(listOf("All" to 2, "Health & Safety" to 1, "Other" to 1), left.chips.map { it.label to it.count })
        assertEquals(listOf("Q2", "Q3"), left.rows.map { it.id })
        assertEquals(emptyList<String>(), ready(data.state("ecs", null, without = setOf("Q1"))).rows.map { it.id })
    }

    @Test fun myQualificationsComeFromMyOperativeRow() = runTest(timeout = 120.seconds) {
        val session = session("ollie")
        val mine = ready(MyQualificationsData(engine, org(session), session).state)
        assertTrue("got $mine", mine is MyQualifications.Listed)
        val items = (mine as MyQualifications.Listed).items
        assertEquals(listOf("ECS Gold Card", "CSCS"), items.map { it.row.text("name") })
        assertEquals(listOf("2027-01-01", null), items.map { it.expiryDayKey })
        assertEquals("https://example.test/cscs.pdf", items[1].row.text("certificateUrl"))
    }

    /** 1.188.0 (point 139): an operative with no row is told whom to ask, by the real rulebook. */
    @Test fun someoneWithNoOperativeRowIsNotLinked() = runTest(timeout = 120.seconds) {
        val session = session("nina")
        val words = engine.textConstant("QUALIFICATION_ROW_ASK_ADMIN_MESSAGE")!!
        assertEquals(MyQualifications.NotLinked(words), ready(MyQualificationsData(engine, org(session), session).state))
    }

    /**
     * 1.184.0 (#658), as the iPhone: Ollie signs in with a new login and email now, and his entry still opens, for himself and
     * from Edit user, whether it is found by its stored link or by the login he had before.
     */
    @Test fun anEntryUnderAnEarlierLoginOpens() = runTest(timeout = 120.seconds) {
        val row = stored.getValue("operatives").single()
        val people = stored.getValue("users").map {
            if (it.id == "ollie") StoredDocument("ollie", JsonObject(it.data + ("email" to JsonPrimitive("new@example.test")) + ("formerUserIds" to JsonArray(listOf(JsonPrimitive("ollie-old")))))) else it
        }
        val linked = StoredDocument("op-ollie", JsonObject(row.data + ("linkedUserId" to JsonPrimitive("ollie"))))
        for (entry in listOf(linked, StoredDocument("ollie-old", row.data))) {
            val rows = Listener(stored + ("users" to people) + ("operatives" to listOf(entry)))
            for (viewer in listOf("ollie", "ada")) {
                val session = session(viewer)
                val org = OrganizationData(engine, rows, session, MutableStateFlow(null), flowOf(emptyList()), scope, nowMs = now)
                val page = ready(MyQualificationsData(engine, org, session, "ollie").state)
                assertEquals("$viewer opens ${entry.id}", entry.id, (page as? MyQualifications.Listed)?.operativeId)
            }
        }
    }

    /** The page once the lists and the company's email claims are in: until then no new entry is offered. */
    private suspend fun loaded(data: MyQualificationsData): MyQualifications.Listed =
        ready(data.state.filterNot { ((it as? ReadState.Ready)?.value as? MyQualifications.NotLinked)?.loading == true }) as MyQualifications.Listed

    /**
     * 1.199.0 (§11): Nina's entry is only on the email this company gave her. It opens by the company's email claim, and no second
     * one is offered; with the email given to somebody else the entry is not hers.
     */
    @Test fun anEntryOnTheEmailUsedHereOpens() = runTest(timeout = 120.seconds) {
        val session = session("ada")
        val given = doc("op-nina", "firstName" to "Nina", "lastName" to "New", "email" to "Nina@acme.test", "isActive" to true)
        suspend fun page(owner: String): MyQualifications.Listed {
            val rows = Listener(stored + ("operatives" to stored.getValue("operatives") + given) + ("userEmails" to listOf(doc("nina@acme.test", "userId" to owner))))
            return loaded(MyQualificationsData(engine, OrganizationData(engine, rows, session, MutableStateFlow(null), flowOf(emptyList()), scope, nowMs = now), session, "nina"))
        }
        assertEquals("op-nina" to null, page("nina").let { it.operativeId to it.newRowFor })
        assertEquals("nina" to "nina", page("ollie").let { it.operativeId to it.newRowFor?.text("id") })
    }

    /** Staff can: an admin's own page, and somebody else's from Edit user, start empty and the first save makes the row (P674). */
    @Test fun anAdminStartsARowForSomebodyWithNone() = runTest(timeout = 120.seconds) {
        val session = session("ada")
        for (who in listOf("ada", "nina")) {
            val page = loaded(MyQualificationsData(engine, org(session), session, who))
            assertEquals(listOf(who, who), listOf(page.operativeId, page.newRowFor?.text("id")))
            assertTrue(page.items.isEmpty())
        }
    }
}
