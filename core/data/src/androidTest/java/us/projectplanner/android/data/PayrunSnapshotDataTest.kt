package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.PayrunPeriod
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text
import java.time.Instant
import java.util.Collections
import kotlin.time.Duration.Companion.seconds

/**
 * The Payrun Snapshot (wave 5 slice 1, A36) from stored documents, through the readers and `payrunSnapshotRows`, as the
 * app runs them (iOS `PayrunSnapshotView` → `Rulebook+PayrunSnapshot.swift`). Today is Tuesday 8 December 2026 in
 * London; payment runs are Monday–Sunday paid Friday, the PAYE payday is the 25th. Ada is the admin, Mia a PAYE
 * manager, Ollie a self-employed operative of Mia's who signed last week's sheet, Pat a PAYE operative with one price
 * work item. Each expected cell is what canonical-business.js 1.122.2 answers in node for the same documents.
 */
@RunWith(AndroidJUnit4::class)
class PayrunSnapshotDataTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    private fun s(v: String) = JsonPrimitive(v)
    /** A Firestore Timestamp as the listener gives it (`FirestoreJson.document`). */
    private fun at(iso: String) = JsonObject(mapOf("seconds" to JsonPrimitive(Instant.parse(iso).epochSecond), "nanoseconds" to JsonPrimitive(0)))
    private fun doc(id: String, vararg pairs: Pair<String, JsonElement>) = StoredDocument(id, JsonObject(pairs.toMap()))
    private fun user(id: String, role: String, first: String, last: String, employment: String, manager: String? = null) = doc(
        id, *listOfNotNull(
            "organizationId" to s("orgA"), "email" to s("$id@example.test"), "role" to s(role), "firstName" to s(first), "surname" to s(last),
            "passwordSet" to JsonPrimitive(true), "employmentType" to s(employment),
            manager?.let { "assignedManagerUserIds" to JsonArray(listOf(s(it))) },
        ).toTypedArray(),
    )

    private val stored: Map<String, List<StoredDocument>> = mapOf(
        "organization" to listOf(doc(
            "orgA", "name" to s("Acme Build"), "countryCode" to s("GB"), "currencyCode" to s("GBP"),
            "invoicing" to JsonObject(mapOf(
                "paymentRunMode" to s("recurring_timeframe"), "recurringRunStartDay" to s("monday"), "recurringRunEndDay" to s("sunday"),
                "recurringPaymentDay" to s("friday"), "payePayday" to JsonPrimitive(25),
            )),
        )),
        "users" to listOf(
            user("ada", "admin", "Ada", "Admin", "paye"),
            user("mia", "manager", "Mia", "Manager", "paye"),
            user("ollie", "operative", "Ollie", "Op", "self_employed", manager = "mia"),
            user("pat", "operative", "Pat", "Paye", "paye", manager = "mia"),
        ),
        "settings" to listOf(doc(
            "timesheet_ollie_1795996800",
            "userId" to s("ollie"), "weekStart" to at("2026-11-30T00:00:00Z"), "weekEnd" to at("2026-12-06T23:59:00Z"),
            "weekStartKey" to s("2026-11-30"), "weekEndKey" to s("2026-12-06"),
            "operativeSignedAt" to at("2026-12-07T09:00:00Z"), "operativeSignedByName" to s("Ollie Op"),
            "expenseEntries" to JsonArray(listOf(JsonObject(mapOf("id" to s("e1"), "title" to s("Fuel"), "amount" to JsonPrimitive(20.0), "date" to at("2026-12-02T12:00:00Z"))))),
        )),
        "priceWorkItems" to listOf(doc("pw1", "userId" to s("pat"), "title" to s("Tiling"), "amount" to JsonPrimitive(120.0), "startDate" to at("2026-12-03T12:00:00Z"), "jobNumber" to s("J-1"))),
    )

    /** Runs a plan's queries over [stored], honouring `field in values` and document ids as Firestore would. */
    private class Listener(
        val stored: Map<String, List<StoredDocument>>,
        private val fromCache: Boolean = false,
        /** Collections whose snapshot is the phone's cache even when the rest is the server's. */
        private val cached: Set<String> = emptySet(),
        /** True while there is no signal: every list a query gives becomes the phone's copy. */
        private val phone: Flow<Boolean> = flowOf(false),
        /** The company's document as the server answers it, slowly or not for long; null: at once, from [stored]. */
        private val organization: Flow<PlannedRows>? = null,
    ) : PlannedListener {
        val asked = mutableListOf<PlannedQuery>()
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            asked += queries
            val rows = queries.flatMap { q ->
                val docs = stored[q.collection].orEmpty()
                when (q) {
                    is PlannedQuery.Where -> docs.filter { (it.data[q.field] as? JsonPrimitive)?.content in q.values }
                    is PlannedQuery.Documents -> docs.filter { it.id in q.ids }
                    else -> docs
                }
            }.distinctBy { it.id }
            val saved = fromCache || queries.any { it.collection in cached }
            return phone.map { lost -> PlannedRows(rows, saved || lost, 0, serverAnswered = !saved, signalLost = lost && !saved) }
        }
        override fun listenUsers(organizationId: String) = flowOf(PlannedRows(stored["users"].orEmpty(), fromCache, 0))
        override fun listenOrganization(organizationId: String) = organization ?: flowOf(PlannedRows(stored["organization"].orEmpty(), fromCache, 0))
        override fun listenDocument(path: String) =
            flowOf(PlannedRows(stored["settings"].orEmpty().filter { path.endsWith("/settings/${it.id}") }, fromCache, 0))
    }

    /**
     * The server's answers from [stored]; a collection in [failing], or `settings/{userId}`, cannot be read, nor can a
     * document in [documentFailures] (path to Firestore's code, null for no answer in time).
     * `elsewhere` holds the users documents that name another company: only a read by id gives them.
     */
    private class Server(private val stored: Map<String, List<StoredDocument>>, val failing: MutableSet<String> = mutableSetOf()) : UserDeleteReads {
        val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val documentFailures = mutableMapOf<String, String?>()
        override suspend fun document(path: String): ServerRead<JsonObject?> {
            asked += path
            if (path in documentFailures) return ServerRead.Failed(documentFailures[path], "not read")
            return ServerRead.Found((stored["users"].orEmpty() + stored["elsewhere"].orEmpty()).firstOrNull { "users/${it.id}" == path }?.data)
        }
        override suspend fun query(
            collectionPath: String, equals: List<Pair<String, String>>, inField: String?, inValues: List<String>, limit: Long?,
        ): ServerRead<List<StoredDocument>> {
            val name = collectionPath.removePrefix("organizations/orgA/")
            val key = name + equals.joinToString("") { "/${it.second}" }
            asked += key
            if (key in failing) return ServerRead.Failed("unavailable", "The server cannot be reached.")
            return ServerRead.Found(stored[name].orEmpty().filter { doc -> equals.all { (field, value) -> (doc.data[field] as? JsonPrimitive)?.content == value } })
        }
    }

    private suspend fun snapshot(
        uid: String,
        listener: Listener = Listener(stored),
        config: JsonObject? = null,
        raw: JsonObject = stored.getValue("users").first { it.id == uid }.data,
        server: Server = Server(listener.stored),
        neededDays: Flow<List<String>> = flowOf(emptyList()),
        needDays: (List<String>) -> Unit = {},
        online: Flow<Boolean> = flowOf(true),
        waitMs: Long = 200,
        /** `platformConfig/app` as it is read, when [config] is not simply the server's. */
        platform: Flow<PlatformConfigSnapshot> = flowOf(PlatformConfigSnapshot(config, fromCache = false, failed = false)),
    ): PayrunSnapshotData {
        val person = (engine.call("parseUserDocument", JsonArray(listOf(
            JsonPrimitive(uid), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))) as RuleAnswer.Value).json as JsonObject
        val session = Session(uid, person.text("email"), "orgA", "Acme Build", zone, raw.text("role") ?: "operative", person, raw)
        val scope = CoroutineScope(Dispatchers.Default)
        val now = { Instant.parse("2026-12-08T10:00:00Z").toEpochMilli() }
        val org = OrganizationData(engine, listener, session, MutableStateFlow(null), neededDays, scope, nowMs = now)
        val pay = PayData(engine, org, listener, session, scope, nowMs = now, offlineWaitMs = 200)
        // [config] null: no platform switch stored, so privatePay is off.
        return PayrunSnapshotData(engine, pay, org, listener, session, platform, server, needDays, online, waitMs)
    }

    /** Long enough on GitHub's emulator for the page to show before a list the server has not answered stops it. */
    private val slowServerMs = 8_000L

    /** The first load that [wanted] takes, in real time: in the test's own time every wait for the server is over at once. */
    private suspend fun first(data: PayrunSnapshotData, wanted: (PayrunSnapshotLoad) -> Boolean): PayrunSnapshotLoad =
        withContext(Dispatchers.Default) { data.load.first(wanted) }

    private suspend fun ready(data: PayrunSnapshotData): PayrunSnapshotLoad.Ready {
        val load = first(data) { it !is PayrunSnapshotLoad.Loading }
        assertTrue("got $load", load is PayrunSnapshotLoad.Ready)
        return load as PayrunSnapshotLoad.Ready
    }

    private fun cells(row: PayrunSnapshotRow) = listOf(row.row.timesheet, row.row.overtime, row.row.expenses, row.row.priceWork)
        .map { listOf(it.state, it.label, it.tone, it.link?.let { l -> "${l.scope}:${l.personId}" }) }

    @Test fun theAdminSeesEveryoneForThePeriods() = runTest(timeout = 120.seconds) {
        val data = snapshot("ada")
        val loaded = ready(data)
        val snapshot = loaded.snapshot
        assertEquals(false, loaded.offline)
        assertEquals("Payrun Snapshot", snapshot.texts.label)
        assertEquals("PAYE payrun: 26 Nov – 25 Dec · paid 25 Dec", snapshot.periods.paye?.label)
        assertEquals(PayrunPeriod("paymentRun", "2026-12-07", "2026-12-13", "Payment run: Mon 7 Dec – Sun 13 Dec · paid Fri 18 Dec"), snapshot.periods.paymentRun)
        assertEquals("2026-12-08", snapshot.todayKey)
        // Every input iOS passes is there.
        for (key in listOf("roster", "organization", "timeZone", "sheets", "overtimeRequests", "overtimeReviews", "overtimeReports", "payeClaimReports", "priceWork", "expenses", "bookings", "operatives", "viewer", "timesheetSubjectIds")) {
            assertTrue(key, snapshot.input.containsKey(key))
        }
        assertTrue(snapshot.input["viewer"] != JsonNull)

        val lastWeek = data.builder.rows(snapshot.input, PayrunPeriod("custom", "2026-11-30", "2026-12-06", ""))!!
        assertEquals(listOf("ada", "mia", "ollie", "pat"), lastWeek.map { it.row.personId })
        val (ada, _, ollie, pat) = lastWeek
        assertEquals(listOf("notApplicable", "PAYE", "blocked", null), cells(ada)[0])
        // Ada's own cells open her own pages.
        assertEquals(listOf("reportNo", "Report generated: No", "neutral", "mine:ada"), cells(ada)[1])
        // Ollie signed, Mia has not: Submitted, and the cell opens the stored sheet.
        assertEquals(listOf("submitted", "Submitted", "warn", "users:ollie"), cells(ollie)[0])
        assertEquals("timesheet_ollie_1795996800", ollie.row.timesheet.link?.documentId)
        assertEquals("timesheet_ollie_1795996800", ollie.timesheetDocumentId)
        assertEquals(listOf("notApplicable", "Self Employed", "blocked", null), cells(ollie)[1])
        assertEquals(listOf("itemsNoReport", "1 item, no report", "warn", "users:pat"), cells(pat)[3])

        // This payment run: no sheet stored yet, so the cell opens the pay run's sheet by its id.
        val thisWeek = data.builder.rows(snapshot.input, snapshot.periods.paymentRun!!)!!
        val ollieNow = thisWeek.first { it.row.personId == "ollie" }
        assertEquals(listOf("notStarted", "Not started", "neutral", "users:ollie"), cells(ollieNow)[0])
        assertEquals("timesheet_ollie_1796601600", ollieNow.timesheetDocumentId)
        assertEquals(listOf("noItems", "No items", "neutral", "users:pat"), cells(thisWeek.first { it.row.personId == "pat" })[3])
    }

    @Test fun theSheetsAreReadUnderEveryRosterIdAndTheRecordsOnce() = runTest(timeout = 120.seconds) {
        val server = Server(stored)
        ready(snapshot("ada", server = server))
        assertEquals(
            listOf("expenseItems", "overtimeReports", "overtimeRequests", "overtimeReviews", "payeClaimReports", "priceWorkItems", "settings/ada", "settings/mia", "settings/ollie", "settings/pat"),
            server.asked.sorted(),
        )
    }

    /** RULEBOOK §7 "Built only from complete reads" (known issue #570): who or what is missing is said, and nothing is shown. */
    @Test fun aReadThatFailsStopsTheSnapshotAndSaysWhose() = runTest(timeout = 120.seconds) {
        val sheet = Server(stored, failing = mutableSetOf("settings/ollie"))
        assertEquals(
            PayrunSnapshotLoad.Stopped("Could not load timesheets for Ollie Op, so this report cannot be built yet. Try again."),
            snapshot("ada", server = sheet).load.first { it !is PayrunSnapshotLoad.Loading },
        )
        for (collection in listOf("overtimeRequests", "overtimeReviews", "overtimeReports", "payeClaimReports", "priceWorkItems", "expenseItems")) {
            assertEquals(
                collection,
                PayrunSnapshotLoad.Stopped("Could not load overtime, price work and expense records, so this report cannot be built yet. Try again."),
                snapshot("ada", server = Server(stored, failing = mutableSetOf(collection))).load.first { it !is PayrunSnapshotLoad.Loading },
            )
        }
        // Try again reads everything again.
        sheet.failing.clear()
        ready(snapshot("ada", server = sheet))
    }

    /**
     * RULEBOOK §1 "Anchored people" (known issue #594): Vi is in this company's `members` but opened their other company,
     * where they are an admin on PAYE, last. They are on the Snapshot as this company's operative, with this company's pay
     * profile, with privatePay off as well (1.189.0); without one nobody chose their type here, which reads "Not set", never the
     * other company's PAYE nor self-employed (owner, 26 Dec 2026). One whose
     * account is gone, or whom the server refuses, is left out; any other failed read stops it.
     */
    @Test fun somebodyWhoOpenedTheirOtherCompanyLastIsOnTheSnapshot() = runTest(timeout = 120.seconds) {
        val organization = stored.getValue("organization").single()
        val members = JsonObject(mapOf("ada" to s("admin"), "ollie" to s("operative"), "vi" to s("operative"), "gone" to s("operative")))
        val vi = doc("vi", "organizationId" to s("orgB"), "email" to s("vi@example.test"), "role" to s("admin"), "adminAccess" to JsonPrimitive(true),
            "firstName" to s("Vi"), "surname" to s("Visitor"), "passwordSet" to JsonPrimitive(true), "employmentType" to s("paye"))
        val docs = stored + mapOf(
            "organization" to listOf(StoredDocument(organization.id, JsonObject(organization.data + ("members" to members)))),
            "elsewhere" to listOf(vi),
            "payProfiles" to listOf(doc("vi", "userId" to s("vi"), "employmentType" to s("paye"))),
            "memberNames" to listOf(doc("vi", "firstName" to s("Violet"), "surname" to s("Vane"))),
        )
        val privatePay = JsonObject(mapOf("privatePay" to JsonPrimitive(true)))
        val server = Server(docs)
        val data = snapshot("ada", Listener(docs), privatePay, server = server)
        val rows = data.builder.rows(ready(data).snapshot.input, lastWeek)!!
        val row = rows.single { it.row.personId == "vi" }.row
        assertEquals("Operative", row.levelLabel)
        assertEquals("paye", row.employment)
        assertEquals("as this company names them", "Violet Vane", row.name)
        assertTrue(rows.none { it.row.personId == "gone" })
        assertEquals("and whether she is active here (1.191.0)", listOf("users/gone", "users/vi", "users/vi/orgMemberships/orgA"), server.asked.filter { it.startsWith("users/") }.sorted())
        assertTrue("settings/vi" in server.asked)

        for (config in listOf(privatePay, null)) {
            val none = snapshot("ada", Listener(docs - "payProfiles"), config)
            val noTypeHere = none.builder.rows(ready(none).snapshot.input, lastWeek)!!.associateBy { it.row.personId }
            val visitor = noTypeHere.getValue("vi").row
            assertEquals("Operative", visitor.levelLabel)
            assertEquals("$config", "Not set", visitor.employmentLabel)
            assertEquals("$config", listOf("Not set", "Not set", "Not set"), cells(noTypeHere.getValue("vi")).drop(1).map { it[1] })
            assertTrue("$config: somebody of this company", noTypeHere.getValue("ollie").row.employmentLabel != "Not set")
        }
        // The switch off: this company's own profile of theirs is read all the same, and only theirs.
        val off = Listener(docs)
        val switchedOff = snapshot("ada", off, null)
        val paidHere = switchedOff.builder.rows(ready(switchedOff).snapshot.input, lastWeek)!!.single { it.row.personId == "vi" }.row
        assertEquals("paye", paidHere.employment)
        assertEquals(setOf("vi"), off.asked.filterIsInstance<PlannedQuery.Documents>().filter { it.collection == "payProfiles" }.flatMap { it.ids }.toSet())

        // An admin away from their home company is refused both, on every try.
        for (id in listOf("vi", "gone")) server.documentFailures["users/$id"] = "permission-denied"
        val refused = snapshot("ada", Listener(docs), privatePay, server = server)
        val without = refused.builder.rows(ready(refused).snapshot.input, lastWeek)!!.map { it.row.personId }
        assertEquals(rows.map { it.row.personId } - "vi", without)

        for (code in listOf(null, "unavailable")) {
            server.documentFailures["users/vi"] = code
            assertEquals(
                "$code",
                PayrunSnapshotLoad.Stopped("The report could not be generated. Nothing has been changed. Check your connection and try again."),
                snapshot("ada", Listener(docs), privatePay, server = server).load.first { it !is PayrunSnapshotLoad.Loading },
            )
        }
    }

    /**
     * RULEBOOK §7 (P84, known issue #70 (1)): Ollie signed last week, then his Tuesday moved to Wednesday.
     * The page first holds bookings from today only, so his row waits and the page asks for the week's; once they are
     * here the cell says he must sign again. This phone's copy of them cannot say whether the sheet changed, so the row
     * still waits for the server and never reads as submitted first.
     */
    @Test fun aSignedSheetWhoseBookingsChangedSaysAwaitingReSign() = runTest(timeout = 120.seconds) {
        fun booking(id: String, day: String) = doc(id, "operativeId" to s("ollie"), "projectId" to s("job-1"), "date" to at("${day}T00:00:00Z"), "status" to s("Confirmed"), "timeSlot" to s("FULL DAY"))
        fun signed(id: String, day: String) = JsonObject(mapOf(
            "bookingId" to s(id), "collection" to s("bookings"), "fingerprint" to s("$day|FULL DAY|||||confirmed"), "personId" to s("ollie"), "place" to s("job|job-1"),
        ))
        val sheet = stored.getValue("settings").single().let { StoredDocument(it.id, JsonObject(it.data - "expenseEntries" + mapOf(
            "operativeSignedBookings" to JsonArray(listOf(signed("b1", "2026-11-30"), signed("b2", "2026-12-01"))),
            "operativeSignedBookingsSignedAt" to at("2026-12-07T09:00:00Z"), "operativeSignedBookingsAt" to at("2026-12-07T09:00:00Z"),
        ))) }
        fun docs(tuesday: String) = stored + mapOf(
            "settings" to listOf(sheet), "bookings" to listOf(booking("b1", "2026-11-30"), booking("b2", tuesday)),
            "projects" to listOf(doc("job-1", "jobNumber" to s("C1"), "siteName" to s("One"))),
        )
        val period = PayrunPeriod("custom", "2026-11-30", "2026-12-06", "")
        /** The Timesheet cell's state and label, null while the row waits. */
        suspend fun cell(listener: Listener): List<Any?>? {
            val days = MutableStateFlow(emptyList<String>())
            val data = snapshot("ada", listener, neededDays = days, needDays = { days.value = it }, waitMs = slowServerMs)
            val first = ready(data).snapshot
            val needed = data.builder.bookingsNeededFrom(first.input, period, first.todayKey)!!
            assertEquals("2026-11-30", needed)
            assertEquals(PayrunSnapshotBuilder.Bookings.Coming, data.builder.bookings(first, needed))
            data.need(needed)
            assertEquals(listOf("2026-11-30"), days.value)
            val loaded = first(data) { it is PayrunSnapshotLoad.Ready && it.snapshot.bookingsFrom?.let { from -> from <= needed } == true } as PayrunSnapshotLoad.Ready
            if (data.builder.bookings(loaded.snapshot, needed) != PayrunSnapshotBuilder.Bookings.Here) return null
            return cells(data.builder.rows(loaded.snapshot.input, period, loaded.snapshot.unreadPersonIds)!!.first { it.row.personId == "ollie" })[0].take(2)
        }
        assertEquals(listOf("submitted", "Submitted"), cell(Listener(docs("2026-12-01"))))
        assertEquals(listOf("notStarted", "Awaiting re-sign"), cell(Listener(docs("2026-12-02"))))
        assertEquals(null, cell(Listener(docs("2026-12-02"), cached = setOf("bookings"))))
    }

    @Test fun anOperativeIsTurnedAway() = runTest(timeout = 120.seconds) {
        assertEquals(PayrunSnapshotLoad.Locked, snapshot("ollie").load.first { it !is PayrunSnapshotLoad.Loading })
    }

    /** iOS `UserStore.schedulePrivatePayOverlay`: with privatePay on, the employment type is the pay profile's. */
    @Test fun withPrivatePayTheEmploymentTypeComesFromThePayProfile() = runTest(timeout = 120.seconds) {
        val privatePay = JsonObject(mapOf("privatePay" to JsonPrimitive(true)))
        val docs = stored + ("payProfiles" to listOf(doc("ollie", "userId" to s("ollie"), "employmentType" to s("paye"))))
        val data = snapshot("ada", Listener(docs), privatePay)
        val rows = data.builder.rows(ready(data).snapshot.input, PayrunPeriod("custom", "2026-11-30", "2026-12-06", ""))!!
        val ollie = rows.first { it.row.personId == "ollie" }
        assertEquals("paye", ollie.row.employment)
        assertEquals(listOf("notApplicable", "PAYE", "blocked", null), cells(ollie)[0])
    }

    /** Profiles only the phone's cache can give are not to be had: the page says so, never "no profile". */
    @Test fun payProfilesThatCannotBeReadBlockThePage() = runTest(timeout = 120.seconds) {
        val privatePay = JsonObject(mapOf("privatePay" to JsonPrimitive(true)))
        val load = snapshot("ada", Listener(stored, cached = setOf("payProfiles")), privatePay).load.first { it !is PayrunSnapshotLoad.Loading }
        assertEquals(PayrunSnapshotLoad.Stopped("Could not load pay details, so this report cannot be built yet. Try again."), load)
    }

    /**
     * A `privatePay` switch not read yet is never "off" (iOS `reportGate` `switchesKnown`): no rows from the pay on the
     * users documents. It loads, then says pay could not be read, and builds once the switch is known.
     */
    @Test fun aPrivatePaySwitchNotReadIsNeverOff() = runTest(timeout = 120.seconds) {
        for (failed in listOf(false, true)) {
            val platform = MutableStateFlow(PlatformConfigSnapshot(null, fromCache = true, failed = failed))
            val seen = mutableListOf<PayrunSnapshotLoad>()
            snapshot("ada", platform = platform).load.first {
                seen += it
                // The server's answer: no switch stored, so it is off.
                if (it is PayrunSnapshotLoad.Stopped) platform.value = PlatformConfigSnapshot(null, fromCache = false, failed = false)
                it is PayrunSnapshotLoad.Ready
            }
            val beforeKnown = seen.takeWhile { it !is PayrunSnapshotLoad.Stopped }
            assertTrue("$seen", beforeKnown.isNotEmpty() && beforeKnown.all { it is PayrunSnapshotLoad.Loading })
            assertTrue("$seen", PayrunSnapshotLoad.Stopped("Could not load pay details, so this report cannot be built yet. Try again.") in seen)
        }
    }

    /**
     * iOS `RulebookPeople.person` adds `isOrganizationSuperAdmin`: the organisation's creator is its Super Admin
     * without the stored flag, and another company's flagged Super Admin visiting is an Admin here.
     */
    @Test fun theCreatorIsTheSuperAdminAndAVisitingSuperAdminIsNot() = runTest(timeout = 120.seconds) {
        val organization = stored.getValue("organization").single()
        val docs = stored + mapOf(
            "organization" to listOf(StoredDocument(organization.id, JsonObject(organization.data + ("creatorUserId" to s("cy"))))),
            "users" to stored.getValue("users") + listOf(
                user("cy", "admin", "Cy", "Creator", "paye"),
                doc("vi", "organizationId" to s("orgB"), "email" to s("vi@example.test"), "role" to s("admin"), "firstName" to s("Vi"), "surname" to s("Visitor"),
                    "passwordSet" to JsonPrimitive(true), "employmentType" to s("paye"), "isSuperAdmin" to JsonPrimitive(true)),
            ),
        )
        val data = snapshot("ada", Listener(docs))
        val rows = data.builder.rows(ready(data).snapshot.input, lastWeek)!!
        assertEquals("Admin (Super Admin)", rows.first { it.row.personId == "cy" }.row.levelLabel)
        assertEquals("Admin", rows.first { it.row.personId == "vi" }.row.levelLabel)
        assertEquals("Admin", rows.first { it.row.personId == "ada" }.row.levelLabel)
    }

    /**
     * A saved overtime report reads out of date against a stored booking (iOS passes the bookings); with none it
     * stands. Pip is a PAYE operative with no line manager, so their overtime cell is their report's.
     */
    @Test fun aBookingAfterTheReportMakesItOutOfDate() = runTest(timeout = 120.seconds) {
        val report = doc(
            "report-pip", "userId" to s("pip"), "kind" to s("overtime"), "rangeStart" to s("2026-11-30"), "rangeEnd" to s("2026-12-06"),
            "lines" to JsonArray(emptyList()), "totals" to JsonObject(mapOf("overtimeHours" to JsonPrimitive(0), "clockHours" to JsonPrimitive(0), "lineCount" to JsonPrimitive(0))),
            "generatedBy" to s("pip"), "generatedAt" to at("2026-12-07T09:00:00Z"),
        )
        val booking = doc(
            "b-pip", "operativeId" to s("pip"), "projectId" to s("job-1"), "date" to at("2026-12-02T09:00:00Z"), "status" to s("Confirmed"),
            "timeSlot" to s("CUSTOM HOURS"), "workStartTime" to s("06:00"), "workEndTime" to s("20:00"),
        )
        val job = doc("job-1", "jobNumber" to s("C1"), "siteName" to s("One"))
        suspend fun overtime(withBooking: Boolean): List<Any?> {
            val docs = stored + mapOf(
                "users" to stored.getValue("users") + user("pip", "operative", "Pip", "Solo", "paye"),
                "overtimeReports" to listOf(report),
                "bookings" to if (withBooking) listOf(booking) else emptyList(),
                "projects" to listOf(job),
            )
            val data = snapshot("ada", Listener(docs))
            return cells(data.builder.rows(ready(data).snapshot.input, lastWeek)!!.first { it.row.personId == "pip" })[1]
        }
        assertEquals(listOf("reportYes", "Report generated: Yes", "good", "users:pip"), overtime(withBooking = false))
        assertEquals(listOf("reportOutOfDate", "Report generated: No (out of date)", "warn", "users:pip"), overtime(withBooking = true))
    }

    /**
     * Bookings or jobs that are only the phone's own copy (rulebook 1.166.0, `bookingsFailed`): the rows wait for the server,
     * and when it does not answer the page stops in the rulebook's words, never a row worked out from them.
     */
    @Test fun bookingsOrJobsOnlyFromThePhonesCopyStopThePage() = runTest(timeout = 120.seconds) {
        for ((collections, what) in listOf(setOf("projects") to "bookings and jobs", setOf("bookings") to "bookings and jobs", setOf("operatives") to "the operatives list")) {
            val data = snapshot("ada", Listener(stored, cached = collections), waitMs = slowServerMs)
            assertEquals("$collections", false, ready(data).snapshot.bookingsAnswered)
            val stopped = first(data) { it is PayrunSnapshotLoad.Stopped } as PayrunSnapshotLoad.Stopped
            assertEquals("$collections", "Could not load $what, so this report cannot be built yet. Try again.", stopped.message)
        }
    }

    /** The company's settings (1.186.0): the payruns come from them, so without them the page names them and stops. */
    @Test fun withoutTheCompanysSettingsThePageStops() = runTest(timeout = 120.seconds) {
        val load = first(snapshot("ada", Listener(stored - "organization"))) { it !is PayrunSnapshotLoad.Loading }
        assertEquals(PayrunSnapshotLoad.Stopped("Could not load company settings, so this report cannot be built yet. Try again."), load)
    }

    /**
     * Settings this phone remembers are not the company's (RULEBOOK §7): they fill the period buttons, and no row is worked out
     * from them. The server's answer, however slow, shows the rows; none in time, or a refusal after a good read, which keeps
     * the last document in the list, stops the page.
     */
    @Test fun rememberedSettingsMakeNoFigures() = runTest(timeout = 120.seconds) {
        val rows = stored.getValue("organization")
        val copy = PlannedRows(rows, fromCache = true, failedSources = 0)
        val settings = MutableStateFlow(copy)
        val said = PayrunSnapshotLoad.Stopped("Could not load company settings, so this report cannot be built yet. Try again.")

        val data = snapshot("ada", Listener(stored, organization = settings), waitMs = slowServerMs)
        val waiting = ready(data).snapshot
        assertEquals("the phone's copy", false, waiting.bookingsAnswered)
        assertEquals("its payment runs fill the buttons", "2026-12-07", waiting.periods.paymentRun?.start)
        assertEquals("no answer", said, first(data) { it is PayrunSnapshotLoad.Stopped })

        settings.value = copy
        val slow = snapshot("ada", Listener(stored, organization = settings), waitMs = slowServerMs)
        assertEquals(false, ready(slow).snapshot.bookingsAnswered)
        settings.value = PlannedRows(rows, fromCache = false, failedSources = 0)
        val answered = first(slow) { it is PayrunSnapshotLoad.Stopped || it is PayrunSnapshotLoad.Ready && it.snapshot.bookingsAnswered }
        assertTrue("a slow answer that comes: $answered", answered is PayrunSnapshotLoad.Ready)

        settings.value = PlannedRows(rows, fromCache = true, failedSources = 1, serverAnswered = true, refused = true)
        assertEquals("refused after a good read", said, first(slow) { it is PayrunSnapshotLoad.Stopped })
    }

    /**
     * Offline: the timesheets and records are asked from the server, so there is no Snapshot from the phone's copy, which
     * could be too low (known issue #570; it used to be shown, marked offline).
     */
    @Test fun offlineThereIsNoSnapshotFromThePhonesCopy() = runTest(timeout = 120.seconds) {
        val offline = Server(stored, failing = mutableSetOf(
            "settings/ada", "settings/mia", "settings/ollie", "settings/pat", "overtimeRequests", "overtimeReviews", "overtimeReports", "payeClaimReports", "priceWorkItems", "expenseItems",
        ))
        val load = snapshot("ada", Listener(stored, fromCache = true), server = offline).load.first { it !is PayrunSnapshotLoad.Loading }
        assertTrue("got $load", load is PayrunSnapshotLoad.Stopped)
    }

    /**
     * The signal goes while the page is open: the figures read before it went are taken down, the server is asked again
     * and `reportReadsCheck` stops the page. A list says so when its listener does; the phone's connection says so also
     * while the bookings of an earlier period have not been answered yet. "Try again" with a signal shows them again.
     */
    @Test fun theSignalGoingWhileThePageIsOpenStopsIt() = runTest(timeout = 120.seconds) {
        val phone = MutableStateFlow(false)
        val online = MutableStateFlow(true)
        val server = Server(stored)
        suspend fun stops(listener: Listener, lose: () -> Unit) {
            server.failing.clear()
            val data = snapshot("ada", listener, server = server, online = online)
            val seen = Collections.synchronizedList(mutableListOf<PayrunSnapshotLoad>())
            val watching = CoroutineScope(Dispatchers.Default).launch { data.load.collect { seen += it } }
            suspend fun until(what: String, found: (PayrunSnapshotLoad?) -> Boolean) = withContext(Dispatchers.Default) {
                withTimeoutOrNull(30_000) { while (!found(seen.toList().lastOrNull())) delay(20) } ?: throw AssertionError("$what: got ${seen.toList()}")
            }
            until("the page opens") { it is PayrunSnapshotLoad.Ready }
            server.failing += listOf(
                "settings/ada", "settings/mia", "settings/ollie", "settings/pat", "overtimeRequests", "overtimeReviews", "overtimeReports", "payeClaimReports", "priceWorkItems", "expenseItems",
            )
            lose()
            until("the page stops") { it is PayrunSnapshotLoad.Stopped }
            assertTrue((seen.last() as PayrunSnapshotLoad.Stopped).message.startsWith("Could not load "))
            watching.cancel()
        }
        stops(Listener(stored, phone = phone)) { phone.value = true }
        stops(Listener(stored, cached = setOf("bookings", "managerSiteBookings"))) { online.value = false }

        server.failing.clear()
        phone.value = false
        online.value = true
        ready(snapshot("ada", Listener(stored, phone = phone), server = server, online = online))
    }

    /** iOS passes `displayUser`: a signed-in admin the roster does not list is the viewer from their own document. */
    @Test fun aViewerOffTheRosterIsTheirOwnDocument() = runTest(timeout = 120.seconds) {
        val raw = user("zed", "admin", "Zed", "New", "paye").data
        val input = ready(snapshot("zed", raw = raw)).snapshot.input
        assertEquals("zed", (input["viewer"] as JsonObject).text("id"))
    }

    private val lastWeek = PayrunPeriod("custom", "2026-11-30", "2026-12-06", "")
}
