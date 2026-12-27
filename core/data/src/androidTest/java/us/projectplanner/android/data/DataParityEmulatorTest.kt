package us.projectplanner.android.data

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.dataParityConfirmDelayMs
import us.projectplanner.android.rulebook.dataParitySummary
import us.projectplanner.android.rulebook.valueOrNull
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicInteger

/**
 * The data check (wave 6 slice 2, parity A25) against **web's real security rules** on the Firebase emulator (owner
 * answer Q7). The app's own [FirestorePlannedListener], [DataParityLedger], [FirestoreDataParityServer] and
 * [DataParityMonitor] with the real rulebook; only the server is the emulator. The list is the organisation's
 * `clients` (web `firestore.rules`: any member reads and creates).
 *
 * - The server's `count()` of the listener's own query matches what the listener holds on a seeded organisation.
 * - A document the listener does not hold (planted: the listener's rows leave it out) is recorded as a mismatch only
 *   after the second look `DATA_PARITY_CONFIRM_DELAY_MS` later; the listener is then reloaded and checked again, and
 *   the log says whether that healed it.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.DataParityEmulatorTest`. Runs with
 * `runBlocking` in real time (each mismatch test waits the rulebook's 5-second second look and the 3-second settle).
 *
 * Each test has its own [FirebaseApp] (so its own Firestore client), created before anything signs in. Firestore keeps the
 * task of a write under the user it had when the write was queued and settles it only while that user is still signed
 * in (`SyncEngine.addUserCallback` / `notifyUser`). With one Firestore shared by the tests, a seed write made just after
 * the next test's sign-in could still be queued under the previous test's user (Firebase Auth tells Firestore of the
 * new user a moment later) and then never complete: the hang of `countsMatchOnASeededOrganisation` in CI, the first test
 * to sign a second user in. A fresh client first connects after the sign-in, already as the new user. Every step also
 * has its own time limit, so a hang names the step instead of using up the runner's 5 minutes.
 */
@RunWith(AndroidJUnit4::class)
class DataParityEmulatorTest {
    private companion object {
        const val HOST = "10.0.2.2"
        const val PROJECT = "demo-pp-rules"
        const val APP = "dataParityRules"
        const val LIST_WAIT_MS = 3_000L
        /** Sign-in, one seed write, or attaching the listener: seconds against the local emulators. */
        const val STEP_MS = 30_000L
        /**
         * One `monitor.run`: every wait inside it is bounded (the lists' 3 s, each count's 10 s, the writes' 5 s, the 5 s
         * second look, the 3 s settle, each rule call's 10 s), so this only names a check that never ends.
         */
        const val CHECK_MS = 150_000L
        /** Stopping this test's listeners, or closing its Firestore and signing its user out (see [closeApp]). */
        const val CLEANUP_MS = 30_000L

        fun reachable(port: Int): Boolean = runCatching {
            Socket().use { it.connect(InetSocketAddress(HOST, port), 500) }
        }.isSuccess
    }

    private val org = "org-parity-" + UUID.randomUUID().toString().take(8)
    private val engine get() = TestEngine.engine

    /** This test's own app (see [firebase]), closed after it (see [closeApp]); null when skipped. */
    private var app: FirebaseApp? = null

    /**
     * This test's coroutine scopes (see [newScope]). Each test still cancels its own in `finally`; [closeApp] also waits
     * until their coroutines (the listeners' collectors) have finished, so every listener is detached before the close.
     */
    private val scopes = ConcurrentLinkedQueue<CoroutineScope>()

    private fun newScope() = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it }

    /**
     * Known issue #129: after each test, its scopes are stopped and waited for (each listener's teardown then removes its
     * Firestore registrations), then its Firestore is closed (`terminate`, at most half of [CLEANUP_MS]: its connection
     * to the emulator, its queue and its listener threads end) and its user signed out, so nothing of this test stays
     * connected or signed in while the next tests run. A registration removed after the close is a no-op in Firestore.
     *
     * The [FirebaseApp] object itself is **not** deleted: `FirebaseApp.delete()` breaks every later test in the process.
     * Firebase Auth 25.0.0 keeps a process-wide client tied to an app set up earlier [Likely, from the stack]; once that
     * app is deleted, every other app's `useEmulator` throws "FirebaseApp was deleted" (`FirebaseApp.checkNotDeleted` ←
     * `zzag.zzd` ← `FirebaseAuth.useEmulator`), in this class and in every class after it (PR #187's first CI run,
     * job 150999875777: 4 of this class's 5 tests and every test of the 10 classes after it failed that way).
     *
     * JUnit's per-test limit does not cover `@After`, so the close runs on its own thread for at most [CLEANUP_MS]: past
     * that the test fails naming the step and where that thread is stuck, and the run goes on (the thread is a daemon).
     */
    @After fun closeApp() {
        val stopped = runBlocking { withTimeoutOrNull(CLEANUP_MS) { scopes.forEach { it.coroutineContext[Job]!!.cancelAndJoin() } } }
        scopes.clear()
        if (stopped == null) throw AssertionError("Stuck for $CLEANUP_MS ms stopping the test's listeners; its app is left open")
        val app = app ?: return
        this.app = null
        val step = AtomicReference("starting")
        val failure = AtomicReference<Throwable?>(null)
        val done = CountDownLatch(1)
        val worker = Thread({
            try {
                step.set("closing Firestore (terminate)")
                Tasks.await(FirebaseFirestore.getInstance(app).terminate(), CLEANUP_MS / 2, TimeUnit.MILLISECONDS)
                step.set("signing the test user out")
                FirebaseAuth.getInstance(app).signOut()
                step.set("done")
            } catch (e: Throwable) {
                failure.set(e)
            } finally {
                done.countDown()
            }
        }, "data-parity-cleanup").apply { isDaemon = true }
        worker.start()
        if (!done.await(CLEANUP_MS, TimeUnit.MILLISECONDS)) {
            val at = worker.stackTrace.take(20).joinToString("\n  at ")
            throw AssertionError("Stuck for $CLEANUP_MS ms cleaning up: ${step.get()}\n  at $at")
        }
        failure.get()?.let { throw AssertionError("Cleanup failed while ${step.get()}", it) }
    }

    /** A new app for this test only (see the class comment): its Firestore first connects after [signInAdmin]. */
    private fun firebase(): Pair<FirebaseAuth, FirebaseFirestore> {
        assumeTrue("Firebase emulators not running on the Mac (see the class comment)", reachable(8080) && reachable(9099))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = FirebaseApp.initializeApp(
            context,
            FirebaseOptions.Builder().setProjectId(PROJECT).setApplicationId("1:1:android:1").setApiKey("demo-api-key").build(),
            APP + "-" + UUID.randomUUID().toString().take(8),
        ).also { this.app = it }
        val auth = FirebaseAuth.getInstance(app)
        val db = FirebaseFirestore.getInstance(app)
        auth.useEmulator(HOST, 9099)
        db.useEmulator(HOST, 8080)
        db.firestoreSettings = FirebaseFirestoreSettings.Builder().setLocalCacheSettings(MemoryCacheSettings.newBuilder().build()).build()
        return auth to db
    }

    /** [block] within [limitMs]; past it the test fails naming [what], rather than waiting for the runner's limit. */
    private suspend fun <T> step(what: String, limitMs: Long = STEP_MS, block: suspend () -> T): T = try {
        withTimeout(limitMs) { block() }
    } catch (e: TimeoutCancellationException) {
        throw AssertionError("Stuck for $limitMs ms: $what", e)
    }

    /** Signs in an admin of [org] with the rulebook's own claims (`authClaimsForPerson`). */
    private suspend fun signInAdmin(auth: FirebaseAuth) {
        val uid = "parity-" + UUID.randomUUID().toString().take(8)
        val user = JsonObject(mapOf(
            "organizationId" to JsonPrimitive(org),
            "role" to JsonPrimitive("admin"),
            "permissionLevel" to JsonPrimitive("admin"),
            "permissions" to JsonObject(mapOf("adminAccess" to JsonPrimitive(true))),
        ))
        val input = JsonObject(mapOf(
            "uid" to JsonPrimitive(uid),
            "user" to user,
            "organizations" to JsonObject(mapOf(org to JsonObject(mapOf("name" to JsonPrimitive("Parity rules"))))),
            "memberships" to JsonObject(emptyMap()),
        ))
        val answer = engine.call("authClaimsForPerson", JsonArray(listOf(input))).valueOrNull() as JsonObject
        step("signing the admin in") { EmulatorSignIn.answered { auth.signInWithCustomToken(unsignedToken(uid, answer["claims"] as JsonObject)) } }
    }

    /** The Auth emulator accepts an unsigned custom token (`alg: none`); a real project never does. */
    private fun unsignedToken(uid: String, claims: JsonObject): String {
        fun part(json: String) = Base64.encodeToString(json.toByteArray(), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        val now = System.currentTimeMillis() / 1000
        val payload = JsonObject(mapOf(
            "aud" to JsonPrimitive("https://identitytoolkit.googleapis.com/google.identity.identitytoolkit.v1.IdentityToolkit"),
            "iat" to JsonPrimitive(now),
            "exp" to JsonPrimitive(now + 3600),
            "uid" to JsonPrimitive(uid),
            "claims" to claims,
        ))
        return part("""{"alg":"none","typ":"JWT"}""") + "." + part(payload.toString()) + "."
    }

    private suspend fun seed(db: FirebaseFirestore, ids: List<String>) {
        ids.forEach { id -> step("seeding client $id") { db.document("organizations/$org/clients/$id").set(mapOf("name" to "Client $id")).await() } }
    }

    private class MemoryLog : DataParityLogStore {
        var rows: List<JsonObject> = emptyList()
        override fun load(organizationId: String) = rows
        override fun save(organizationId: String, log: List<JsonObject>) { rows = log }
    }

    private class Run(val ledger: DataParityLedger, val monitor: DataParityMonitor, val log: MemoryLog, val scope: CoroutineScope)

    /**
     * The clients listener through the ledger; [rows] may change what it holds (a planted gap). [screenListens] false:
     * no screen collects it (a page is open), so only the check's own hold attaches it. The other lists of
     * `DATA_PARITY_CHECKS` have no listener here: the check waits [LIST_WAIT_MS] for them, not the app's 20 s.
     */
    private suspend fun start(
        db: FirebaseFirestore,
        screenListens: Boolean = true,
        rows: (Flow<PlannedRows>) -> Flow<PlannedRows> = { it },
    ): Run {
        val scope = newScope()
        val ledger = DataParityLedger()
        val queries = listOf<PlannedQuery>(PlannedQuery.All("clients"))
        val listener = FirestorePlannedListener(db)
        // Shared as the app's lists are, so the screen and the check's hold run one listener.
        val clients = ledger.track("clients", ParityQuery.Plan(org, queries, null)) { rows(listener.listen(org, queries)) }
            .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)
        if (screenListens) {
            scope.launch { clients.collect { } }
            step("the clients listener's first server answer", 15_000) { while (ledger.snapshot("clients")?.serverAnswered != true) delay(100) }
        }
        val log = MemoryLog()
        val monitor = DataParityMonitor(
            engine, ledger, FirestoreDataParityServer(db), log, MutableStateFlow(true), org, scope,
            holdLists = listOf(clients), listWaitMs = LIST_WAIT_MS,
        )
        return Run(ledger, monitor, log, scope)
    }

    private fun JsonObject.keys(name: String) = this[name]!!.jsonArray.map { it.jsonPrimitive.content }

    @Test fun countsMatchOnASeededOrganisation() = runBlocking<Unit> {
        val (auth, db) = firebase()
        signInAdmin(auth)
        seed(db, listOf("a", "b", "c"))
        val run = start(db)
        try {
            step("the data check (monitor.run)", CHECK_MS) { run.monitor.run("manual") }
            val entry = run.log.rows.single()
            assertEquals(JsonPrimitive(true), entry["ok"])
            assertTrue(entry.keys("checked").contains("clients"))
            assertTrue(entry["mismatches"]!!.jsonArray.isEmpty())
            // Lists no listener here holds are recorded as not listening, never compared.
            val skipped = entry["skipped"]!!.jsonArray.associate { it.jsonObject["key"]!!.jsonPrimitive.content to it.jsonObject["reason"]!!.jsonPrimitive.content }
            assertEquals("notListening", skipped["projects"])
            assertEquals("ok", engine.dataParitySummary(entry, "Europe/London")!!.tone)
        } finally {
            run.scope.cancel()
        }
    }

    @Test fun checkNowWithNoScreenListeningHoldsTheListAndComparesIt() = runBlocking<Unit> {
        val (auth, db) = firebase()
        signInAdmin(auth)
        seed(db, listOf("a", "b"))
        val run = start(db, screenListens = false)
        try {
            assertEquals(null, run.ledger.snapshot("clients"))
            step("the data check (monitor.run)", CHECK_MS) { run.monitor.run("manual") }
            val entry = run.log.rows.single()
            // Compared, not "not listening": the check attached the list itself and waited for its server answer.
            assertTrue(entry.keys("checked").contains("clients"))
            assertTrue(entry["mismatches"]!!.jsonArray.isEmpty())
            // And let it go afterwards (shared lists stop 5 s after their last collector).
            step("letting the held list go", 15_000) { while (run.ledger.snapshot("clients") != null) delay(200) }
        } finally {
            run.scope.cancel()
        }
    }

    @Test fun theListenerFlagsAServerAnswerAndThisPhonesUnconfirmedWrite() = runBlocking<Unit> {
        val (auth, db) = firebase()
        signInAdmin(auth)
        seed(db, listOf("a"))
        val scope = newScope()
        val seen = mutableListOf<PlannedRows>()
        try {
            val queries = listOf<PlannedQuery>(PlannedQuery.All("clients"))
            scope.launch { FirestorePlannedListener(db).listen(org, queries).collect { synchronized(seen) { seen += it } } }
            step("the listener's first server answer", 15_000) { while (synchronized(seen) { seen.none { it.serverAnswered } }) delay(100) }
            // A write from this phone shows at once with pendingWrites, and the server answer is kept.
            db.document("organizations/$org/clients/b").set(mapOf("name" to "Client b"))
            step("the unconfirmed write showing", 15_000) { while (synchronized(seen) { seen.none { it.pendingWrites } }) delay(20) }
            val pending = synchronized(seen) { seen.first { it.pendingWrites } }
            assertTrue(pending.serverAnswered)
            assertTrue(pending.documents.any { it.id == "b" })
            // Once the server confirms it, the flag clears.
            step("the server confirming the write", 15_000) { while (synchronized(seen) { seen.last().pendingWrites }) delay(100) }
        } finally {
            scope.cancel()
        }
    }

    @Test fun aPlantedGapIsAMismatchOnlyAfterTheSecondLookAndTheReloadHealsIt() = runBlocking<Unit> {
        val (auth, db) = firebase()
        signInAdmin(auth)
        seed(db, listOf("a", "b", "planted"))
        // The first listener leaves "planted" out (a record the loading layer lost); the reloaded one holds it.
        val attaches = AtomicInteger(0)
        val run = start(db) { live ->
            val attach = attaches.incrementAndGet()
            live.map { rows -> if (attach == 1) rows.copy(documents = rows.documents.filterNot { it.id == "planted" }) else rows }
        }
        try {
            val started = System.currentTimeMillis()
            step("the data check (monitor.run)", CHECK_MS) { run.monitor.run("manual") }
            val waited = System.currentTimeMillis() - started
            // The second look came the rulebook's delay after the first, then the reload.
            assertTrue("waited $waited ms", waited >= engine.dataParityConfirmDelayMs()!!)
            assertEquals(2, attaches.get())
            val entry = run.log.rows.single()
            val mismatch = entry["mismatches"]!!.jsonArray.single().jsonObject
            assertEquals("clients", mismatch["key"]!!.jsonPrimitive.content)
            assertEquals(3L, mismatch["serverCount"]!!.jsonPrimitive.content.toLong())
            assertEquals(2L, mismatch["localCount"]!!.jsonPrimitive.content.toLong())
            assertEquals(JsonPrimitive(true), mismatch["healed"])
            assertEquals(JsonPrimitive(true), entry["ok"])
        } finally {
            run.scope.cancel()
        }
    }

    @Test fun aGapTheReloadDoesNotFixStaysAWarning() = runBlocking<Unit> {
        val (auth, db) = firebase()
        signInAdmin(auth)
        seed(db, listOf("a", "planted"))
        val run = start(db) { live -> live.map { rows -> rows.copy(documents = rows.documents.filterNot { it.id == "planted" }) } }
        try {
            step("the data check (monitor.run)", CHECK_MS) { run.monitor.run("manual") }
            val entry = run.log.rows.single()
            val mismatch = entry["mismatches"]!!.jsonArray.single().jsonObject
            assertEquals(JsonPrimitive(false), mismatch["healed"])
            assertEquals("warning", engine.dataParitySummary(entry, "Europe/London")!!.tone)
        } finally {
            run.scope.cancel()
        }
    }
}
