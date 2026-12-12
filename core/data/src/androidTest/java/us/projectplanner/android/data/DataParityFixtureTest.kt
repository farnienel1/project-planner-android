package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.DataParityListInput
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.dataParityCheck
import us.projectplanner.android.rulebook.parseBookings
import us.projectplanner.android.rulebook.parseUsers
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.worksListMembership
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference

/**
 * Parity A82, known issue #4: the two-app comparison (RULEBOOK §27), Android half. `DataParityFixture.json` is web
 * `lib/canonical/data-parity-fixture.json` as `scripts/sync-rulebook-from-web.sh` mirrors it (read in place from
 * `core/rulebook/src/androidTest/assets`, never copied or edited). It holds the raw Firestore documents of a test company
 * and a sequence of listener events. iOS `DataParityFixtureTests` and web `lib/dataParity/dataParityFixture.test.ts` feed
 * them through their own stores; this feeds them through Android's:
 *
 * - each event goes through [PlannedSourceStates], the merge [FirestorePlannedListener] runs for every listener (a
 *   refused listener is [PlannedSourceStates.failed]: Android keeps its last rows, as the fixture says);
 * - [OrganizationData] reads them as the app does, with the real packed rulebook: projects and small works through
 *   `parseJobDocument` (the reader's kept ids noted in [DataParityLedger]), users through `parseUserDocument`, bookings
 *   through `parseBookingDocument`; operatives, managers and clients (`rawLists`) are held as the listener's documents
 *   by stored id, case kept, as the ledger records them;
 * - the visible lists are `worksListMembership` of the session's jobs, as `WorksListData` asks it;
 * - the data check is [DataParityMonitor]'s own first look (`dataParityCheck`) with the database's counts as the server.
 *
 * After every step the held lists must be `expectedHeld` (ids without case, except `rawLists`), the visible lists
 * `expectedVisible`, and the check's `reloadKeys` `expectedParityMismatches`.
 *
 * **Known issue #85:** Android's listener has no cache-snapshot rule (RULEBOOK §27 "Cache snapshots": a cache snapshot
 * only adds and updates; only a server snapshot removes a row). Each snapshot replaces what the listener held, so the
 * fixture's partial and empty cache snapshots shrink Android's lists, and operatives (no later server snapshot in the
 * fixture) stay short to the end. Those differences, and only those, are listed in [KNOWN_GAP_85] with exactly what
 * Android gives today (the ids held or shown, the check's `reloadKeys` in order): a different value, any other
 * difference, or a listed one that no longer happens (then #85 is fixed and its entry goes) fails. Owner question Q137.
 *
 * The admin of the fixture company is signed in (every list is read whole, as for iOS's and web's stores). Collections
 * the fixture does not hold (tasks, leave, manager site bookings…) answer empty from the server.
 */
@RunWith(AndroidJUnit4::class)
class DataParityFixtureTest {
    private val engine = TestEngine.engine

    private val fixture: JsonObject by lazy {
        val text = InstrumentationRegistry.getInstrumentation().context.assets.open("DataParityFixture.json").bufferedReader().readText()
        Json.parseToJsonElement(text).jsonObject
    }

    private fun strings(value: Any?): List<String> = (value as? JsonArray)?.map { it.jsonPrimitive.content } ?: emptyList()

    private fun rows(value: Any?): List<StoredDocument> = (value as? JsonArray)?.map { row ->
        val o = row.jsonObject
        StoredDocument(o.getValue("id").jsonPrimitive.content, o["data"] as? JsonObject ?: JsonObject(emptyMap()))
    } ?: emptyList()

    private fun lowerSorted(ids: List<String>) = ids.map { it.lowercase() }.sorted()

    private fun ids(items: List<JsonObject>) = items.mapNotNull { it.text("id") }

    /** Each fixture list's listener: the test publishes its rows; every collection the fixture lacks answers empty. */
    private class FixtureListener(lists: List<String>) : PlannedListener {
        private val live = lists.associateWith { MutableStateFlow<PlannedRows?>(null) }

        fun publish(list: String, rows: PlannedRows) {
            live.getValue(list).value = rows
        }

        fun current(list: String): PlannedRows? = live.getValue(list).value

        private fun held(flow: MutableStateFlow<PlannedRows?>?): Flow<PlannedRows> =
            flow?.filterNotNull() ?: flow {
                emit(PlannedRows(emptyList(), fromCache = false, failedSources = 0))
                awaitCancellation()
            }

        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            // The admin's plans read each fixture list whole (one `All` query), as iOS's and web's stores do.
            val collection = queries.map { it.collection }.distinct().singleOrNull()
            return held(collection?.let { live[it] })
        }

        override fun listenUsers(organizationId: String): Flow<PlannedRows> = held(live["users"])
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = held(null)
        override fun listenDocument(path: String): Flow<PlannedRows> = held(null)
    }

    /** The server's `count()` of each listener query: the fixture database, as iOS and web pass `serverCount`. */
    private class FixtureServer(private val database: Map<String, List<StoredDocument>>) : DataParityServer {
        override suspend fun counts(query: ParityQuery): List<Long?> = when (query) {
            is ParityQuery.Users -> listOf(database["users"].orEmpty().size.toLong())
            is ParityQuery.Plan -> query.queries.map { database[it.collection].orEmpty().size.toLong() }
        }

        override suspend fun pendingWritesSettled(timeoutMs: Long): Boolean = true
    }

    private object NoLog : DataParityLogStore {
        override fun load(organizationId: String): List<JsonObject> = emptyList()
        override fun save(organizationId: String, log: List<JsonObject>) = Unit
    }

    @Test fun everyStepHoldsExactlyTheDatabaseExceptTheKnownCacheGap() = runBlocking {
        val organizationId = fixture.getValue("organizationId").jsonPrimitive.content
        val zone = fixture.getValue("timeZone").jsonPrimitive.content
        val lists = strings(fixture["lists"])
        val rawLists = strings(fixture["rawLists"])
        assertEquals(listOf("operatives", "managers", "clients"), rawLists)
        val initial = fixture.getValue("initialDatabase").jsonObject
        val database = lists.associateWith { rows(initial[it]).toMutableList() }

        val adminDocument = database.getValue("users").single { it.id == ADMIN }
        val admin = requireNotNull(engine.parseUsers(listOf(adminDocument), zone)).single()
        val session = Session(ADMIN, admin.text("email"), organizationId, "Parity test company", zone, "admin", admin, adminDocument.data)

        val listener = FixtureListener(lists)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val org = OrganizationData(engine, listener, session, MutableStateFlow(null), flowOf(emptyList()), scope, nowMs = { NOW })
            val monitor = DataParityMonitor(engine, org.parity, FixtureServer(database), NoLog, MutableStateFlow(true), organizationId, scope)
            val jobs = AtomicReference<Live?>(null)
            val users = AtomicReference<Live?>(null)
            val bookings = AtomicReference<Live?>(null)
            // Every list the session listens to, held as the data check holds them, and the three the screens read.
            org.parityHolds.forEach { list -> scope.launch { list.collect { } } }
            scope.launch { org.jobs.collect { jobs.set(it) } }
            scope.launch { org.users.collect { users.set(it) } }
            scope.launch { org.bookings.collect { bookings.set(it) } }

            val states = lists.associateWith { PlannedSourceStates(1) }
            val refused = mutableSetOf<String>()
            /** Each difference from the fixture: what Android gives, and what the fixture expects. */
            val differences = linkedMapOf<String, Pair<List<String>, List<String>>>()
            val steps = fixture.getValue("steps").jsonArray.map { it.jsonObject }
            assertEquals(7, steps.size)

            for (step in steps) {
                val stepId = step.getValue("id").jsonPrimitive.content
                for (write in step["writes"]?.jsonArray.orEmpty().map { it.jsonObject }) {
                    val list = database.getValue(write.getValue("list").jsonPrimitive.content)
                    val id = write.getValue("id").jsonPrimitive.content
                    list.removeAll { it.id == id }
                    if (write.getValue("op").jsonPrimitive.content == "set") list += StoredDocument(id, write.getValue("data").jsonObject)
                }
                for (event in step["events"]?.jsonArray.orEmpty().map { it.jsonObject }) {
                    val list = event.getValue("list").jsonPrimitive.content
                    val state = states.getValue(list)
                    when (val source = event.getValue("source").jsonPrimitive.content) {
                        // The listener stops; Android keeps its last rows (and attaches it again later).
                        "refused" -> { state.failed(0); refused += list }
                        "server" -> {
                            if (refused.remove(list)) state.attached(0)
                            state.snapshot(0, database.getValue(list).toList(), fromCache = false, pendingWrites = false)
                        }
                        "cache" -> {
                            val wanted = strings(event["ids"]).toSet()
                            state.snapshot(0, database.getValue(list).filter { it.id in wanted }, fromCache = true, pendingWrites = false)
                        }
                        else -> fail("$stepId: unknown source $source")
                    }
                    listener.publish(list, state.rows())
                }

                // Wait until the data layer has read what every listener now holds (the readers' own answers for it).
                val holding = lists.associateWith { requireNotNull(listener.current(it)) { "$stepId: $it never published" } }
                val wantUsers = requireNotNull(engine.parseUsers(holding.getValue("users").documents, zone)).let(::ids)
                val wantBookings = requireNotNull(engine.parseBookings(holding.getValue("bookings").documents, zone)).let(::ids)
                withTimeoutOrNull(SETTLE_MS) {
                    while (true) {
                        val ledgerCaughtUp = lists.all { list ->
                            val held = org.parity.snapshot(list)
                            held != null && held.ids == holding.getValue(list).documents.map { it.id }.distinct() &&
                                held.serverAnswered == holding.getValue(list).serverAnswered
                        }
                        val kept = JOB_LISTS.map { org.parity.snapshot(it)?.readerKeptIds }
                        val jobsNow = (jobs.get() as? Live.Rows)?.items?.let(::ids)
                        if (ledgerCaughtUp && kept.all { it != null } && jobsNow?.sorted() == kept.flatMap { it!! }.sorted() &&
                            (users.get() as? Live.Rows)?.items?.let(::ids) == wantUsers &&
                            (bookings.get() as? Live.Rows)?.items?.let(::ids) == wantBookings
                        ) break
                        delay(POLL_MS)
                    }
                } ?: fail("$stepId: the data layer did not read the listeners' rows within ${SETTLE_MS / 1000} s " +
                    "(jobs ${jobs.get()}, users ${users.get()}, bookings ${bookings.get()})")

                val jobRows = (jobs.get() as Live.Rows).items
                val held = mutableMapOf(
                    "projects" to lowerSorted(org.parity.snapshot("projects")!!.readerKeptIds!!),
                    "smallWorks" to lowerSorted(org.parity.snapshot("smallWorks")!!.readerKeptIds!!),
                    "users" to lowerSorted(wantUsers),
                    "bookings" to lowerSorted(wantBookings),
                )
                // rawLists keep their stored case: two ids that differ only in case are two documents.
                for (list in rawLists) held[list] = org.parity.snapshot(list)!!.ids.sorted()
                val expectedHeld = step.getValue("expectedHeld").jsonObject
                for (list in lists) {
                    val want = strings(expectedHeld[list]).let { if (list in rawLists) it.sorted() else lowerSorted(it) }
                    if (held[list] != want) differences["$stepId held $list"] = held.getValue(list) to want
                }
                val expectedVisible = step.getValue("expectedVisible").jsonObject
                for (kind in JOB_LISTS) {
                    val visible = lowerSorted(ids(requireNotNull(engine.worksListMembership(jobRows, kind)) { "$stepId: worksListMembership did not answer" }))
                    val want = lowerSorted(strings(expectedVisible[kind]))
                    if (visible != want) differences["$stepId visible $kind"] = visible to want
                }
                val check = requireNotNull(monitor.firstLook()) { "$stepId: dataParityCheck did not answer" }
                val wantReload = strings(step["expectedParityMismatches"])
                if (check.reloadKeys != wantReload) differences["$stepId check"] = check.reloadKeys to wantReload
            }

            // Every difference must be listed with exactly what Android gives today; anything else, or a listed
            // difference that no longer happens (#85 fixed: remove it), fails.
            val wrong = differences.filter { (key, value) -> KNOWN_GAP_85[key] != value.first }
            val gone = KNOWN_GAP_85.keys - differences.keys
            if (wrong.isNotEmpty() || gone.isNotEmpty()) {
                fail(buildString {
                    if (wrong.isNotEmpty()) {
                        append("Android's data layer differs from the fixture other than as known issue #85 lists:\n")
                        append(wrong.entries.joinToString("\n") { (key, value) ->
                            "  $key: Android ${value.first}, fixture ${value.second}, KNOWN_GAP_85 ${KNOWN_GAP_85[key]}"
                        })
                    }
                    if (gone.isNotEmpty()) append("\nNo longer different (known issue #85 fixed? remove from KNOWN_GAP_85): $gone")
                })
            }
        } finally {
            scope.cancel()
        }
    }

    /**
     * iOS `testTheCheckCountsStoredIdsNotTheFilteredStoreList`: the ledger holds each raw list's documents by stored id,
     * case kept, so the check matches the server; a check that folded id case would report a difference that is not there.
     */
    @Test fun theCheckCountsStoredIdsNotFoldedOnes() = runBlocking {
        val initial = fixture.getValue("initialDatabase").jsonObject
        val organizationId = fixture.getValue("organizationId").jsonPrimitive.content
        for (list in strings(fixture["rawLists"])) {
            val raw = rows(initial[list])
            val ledger = DataParityLedger()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val query = ParityQuery.Plan(organizationId, listOf(PlannedQuery.All(list)), null)
                scope.launch {
                    ledger.track(list, query) {
                        flow { emit(PlannedRows(raw, fromCache = false, failedSources = 0)); awaitCancellation() }
                    }.collect { }
                }
                val held = withTimeout(10_000) {
                    var snapshot = ledger.snapshot(list)
                    while (snapshot == null || !snapshot.serverAnswered) { delay(POLL_MS); snapshot = ledger.snapshot(list) }
                    snapshot
                }
                assertEquals(list, raw.map { it.id }, held.ids)
                val matched = requireNotNull(engine.dataParityCheck(listOf(DataParityListInput(list, raw.size.toLong(), held.ids))))
                assertEquals(list, emptyList<String>(), matched.reloadKeys)
                val folded = raw.map { it.id.lowercase() }.distinct()
                if (folded.size < raw.size) {
                    val wrong = requireNotNull(engine.dataParityCheck(listOf(DataParityListInput(list, raw.size.toLong(), folded))))
                    assertEquals(list, listOf(list), wrong.reloadKeys)
                }
            } finally {
                scope.cancel()
            }
        }
        // The fixture holds two operatives whose ids differ only in case.
        val operatives = rows(initial["operatives"]).map { it.id }
        assertTrue(operatives.map { it.lowercase() }.distinct().size < operatives.size)
    }

    private companion object {
        const val ADMIN = "user-admin"
        val JOB_LISTS = listOf("projects", "smallWorks")
        /** Fri 20 Nov 2026, inside the fixture's job and booking dates. */
        val NOW: Long = Instant.parse("2026-11-20T12:00:00Z").toEpochMilli()
        const val SETTLE_MS = 30_000L
        const val POLL_MS = 50L

        /**
         * Known issue #85 (no cache-snapshot rule on Android): every difference from the fixture, with exactly what
         * Android gives today. "step held|visible list" is the ids held or shown (case folded and sorted, except the raw
         * lists, which keep their case); "step check" is the data check's `reloadKeys`, in `DATA_PARITY_CHECKS` order.
         * Each entry goes when #85 is fixed; the map is then empty.
         */
        val KNOWN_GAP_85: Map<String, List<String>> = mapOf(
            "cache-partial held projects" to listOf("a1000000-0000-4000-8000-000000000001", "a1000000-0000-4000-8000-000000000002"),
            "cache-partial held bookings" to listOf("e5000000-0000-4000-8000-000000000001"),
            "cache-partial held operatives" to listOf("F6000000-0000-4000-8000-0000000000AB"),
            "cache-partial visible projects" to listOf("a1000000-0000-4000-8000-000000000001", "a1000000-0000-4000-8000-000000000002"),
            "cache-partial check" to listOf("projects", "operatives", "bookings"),
            "cache-empty held projects" to listOf("a1000000-0000-4000-8000-000000000001", "a1000000-0000-4000-8000-000000000002"),
            "cache-empty held smallWorks" to emptyList(),
            "cache-empty held users" to emptyList(),
            "cache-empty held bookings" to listOf("e5000000-0000-4000-8000-000000000001"),
            "cache-empty held operatives" to listOf("F6000000-0000-4000-8000-0000000000AB"),
            "cache-empty held clients" to emptyList(),
            "cache-empty visible projects" to listOf("a1000000-0000-4000-8000-000000000001", "a1000000-0000-4000-8000-000000000002"),
            "cache-empty visible smallWorks" to emptyList(),
            "cache-empty check" to listOf("projects", "smallWorks", "users", "operatives", "clients", "bookings"),
            "server-changes held operatives" to listOf("F6000000-0000-4000-8000-0000000000AB"),
            "server-changes check" to listOf("operatives"),
            "refused held operatives" to listOf("F6000000-0000-4000-8000-0000000000AB"),
            "refused check" to listOf("projects", "operatives"),
            "reattach held operatives" to listOf("F6000000-0000-4000-8000-0000000000AB"),
            "reattach check" to listOf("operatives"),
            "twin-removal held operatives" to listOf("F6000000-0000-4000-8000-0000000000AB"),
            "twin-removal check" to listOf("operatives"),
        )
    }
}
