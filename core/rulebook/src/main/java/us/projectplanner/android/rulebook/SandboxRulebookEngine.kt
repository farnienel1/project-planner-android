package us.projectplanner.android.rulebook

import android.content.Context
import android.os.SystemClock
import androidx.javascriptengine.IsolateStartupParameters
import androidx.javascriptengine.JavaScriptIsolate
import androidx.javascriptengine.JavaScriptSandbox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Where the mirrored pack lives in the app's assets. Written only by `scripts/sync-rulebook-from-web.sh`. */
object PackAssets {
    const val SCRIPT = "canonical/canonical-business.js"
    const val SHA_FILE = "canonical/canonical-business.js.sha256"
    const val MANIFEST = "canonical/canonical-manifest.json"
}

data class EngineConfig(
    /** Heap limit for the isolate. The script plus its working data used about 170 MB of process memory in Phase 2. */
    val maxHeapBytes: Long = 256L * 1024 * 1024,
    val connectTimeout: Duration = 60.seconds,
    val loadTimeout: Duration = 60.seconds,
    /** For one trip of calls, from when its turn comes ([RuleTurns]): waiting for another page's trip never counts. */
    val callTimeout: Duration = 10.seconds,
    /** Before the second and the third try to connect again after the engine died ([withMoreTries]). A first start has one try. */
    val reconnectPauses: List<Duration> = listOf(1.seconds, 3.seconds),
    /** How many pure answers are kept ([AnswerMemo]). A week's page asks for more than 64: with so few, each pushed out the next. */
    val memoEntries: Int = 2_000,
    /** How much of the memory they may take, in characters of JSON (questions and answers): a few MB at the very most. */
    val memoChars: Int = 500_000,
)

/** How the engine came back after its last rebuild. For tests and error reports. */
enum class RecoveryPath { NONE, NEW_ISOLATE, NEW_SANDBOX }

/**
 * [RulebookEngine] on `androidx.javascriptengine` (JavaScriptSandbox: V8 from the phone's WebView, in its own process,
 * with full `Intl` time-zone support). Chosen in the Phase 2 spike: 482/482 parity cases, 421/421 time-zone probes.
 *
 * One sandbox, one long-lived isolate, the script loaded once. If the isolate or the whole sandbox dies (an
 * out-of-memory error can kill the sandbox process, seen in Phase 2), the engine rebuilds itself, reloads and retries
 * the call **once**; if that fails too, the call has no answer. Rebuilding tries a new connection up to three times
 * ([withMoreTries]) before the engine is [EngineState.Failed], which closes the pages. Callers wait meanwhile, each only
 * for as long as it wants to.
 *
 * Starting and rebuilding run in the engine's own scope, so a screen that goes away mid-way (cancelling its call)
 * never leaves the engine half-built. Every time limit uses real time on the engine's own dispatcher.
 */
class SandboxRulebookEngine(
    context: Context,
    private val config: EngineConfig = EngineConfig(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : RulebookEngine {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val stateFlow = MutableStateFlow<EngineState>(EngineState.Starting)
    override val state: StateFlow<EngineState> = stateFlow.asStateFlow()

    private val lifecycle = Mutex()
    @Volatile private var started = false
    @Volatile private var sandbox: JavaScriptSandbox? = null
    @Volatile private var isolate: JavaScriptIsolate? = null
    private var pack: VerifiedPack? = null
    private var generation = 0
    private val memo = AnswerMemo(config.memoEntries, config.memoChars)

    /** Every rule call goes through here: one trip in the isolate at a time, each with its own time limit. */
    private val turns = RuleTurns<JavaScriptIsolate>(
        scope = scope,
        running = { lifecycle.withLock { isolate?.let { RunningIsolate(it, generation) } } },
        evaluate = { target, code -> target.evaluateJavaScriptAsync(code).await() },
        limit = { callTimeout },
        rebuild = { recover(it) },
        notRunning = { "the rule engine isn't running (${stateFlow.value})" },
    )

    /** How many times the engine has been rebuilt after a death or a hang. For tests and error reports. */
    @Volatile var recoveries: Int = 0
        private set

    @Volatile var lastRecoveryPath: RecoveryPath = RecoveryPath.NONE
        private set

    /** Tests only: shortens the per-call time limit so a hang can be tested quickly. */
    @Volatile internal var callTimeoutForTest: Duration? = null
    private val callTimeout get() = callTimeoutForTest ?: config.callTimeout

    /** Tests only: so many of the next connections fail, as while the phone's WebView is being replaced. */
    @Volatile internal var connectionsToFailForTest: Int = 0

    /**
     * Starts the engine, or tries again after a failure (the "Try again" button). Calls never retry a failed start
     * on their own: a pack mismatch is permanent, and re-checking it on every call would be slow.
     */
    override suspend fun start() {
        scope.async {
            lifecycle.withLock {
                if (isolate != null && stateFlow.value is EngineState.Ready) return@withLock
                started = true
                startLocked()
            }
        }.await()
    }

    private suspend fun startLocked() {
        stateFlow.value = EngineState.Starting
        val began = SystemClock.elapsedRealtime()
        closeLocked()
        if (!JavaScriptSandbox.isSupported()) {
            stateFlow.value = EngineState.Unsupported("JavaScriptSandbox")
            return
        }
        try {
            val (verified, box) = checkedWhileConnecting(::verifiedPack, ::connect)
            sandbox = box
            if (!box.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_EVALUATE_WITHOUT_TRANSACTION_LIMIT)) {
                closeLocked()
                stateFlow.value = EngineState.Unsupported("EVALUATE_WITHOUT_TRANSACTION_LIMIT")
                return
            }
            val fresh = newLoadedIsolate(box, verified)
            try {
                PackVerifier.verifyStamp(readStamp(fresh), verified)
            } catch (e: Exception) {
                closeQuietly(fresh)
                throw e
            }
            isolate = fresh
            pack = verified
            generation++
            stateFlow.value = EngineState.Ready(readyStamp(verified), SystemClock.elapsedRealtime() - began)
        } catch (e: CancellationException) {
            // Only the engine's own scope can cancel this, i.e. the app is shutting the engine down.
            closeLocked()
            stateFlow.value = EngineState.Failed("start was stopped")
            throw e
        } catch (e: Exception) {
            closeLocked()
            stateFlow.value = EngineState.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun readyStamp(verified: VerifiedPack) = RulebookStamp(verified.rulebookVersion, verified.rulebookSha256)

    override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
        val key = if (memo) JsCalls.memoKey(function, args) else null
        key?.let { this.memo.get(it) }?.let { return it }
        val answer = batch(listOf(RuleCall(function, args))).single()
        if (key != null && answer is RuleAnswer.Value) this.memo.put(key, answer)
        return answer
    }

    override val measuresOn: CoroutineContext get() = dispatcher

    override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> =
        if (calls.isEmpty()) emptyList() else withContext(dispatcher) {
            if (!started) start() // a call before the app started the engine; after a failure only "Try again" restarts
            turns.ask(calls)
        }

    /**
     * Rebuilds the isolate, or the whole sandbox if the isolate can't be rebuilt. Once per death, however many calls
     * saw it: also when that rebuild failed, so the calls waiting behind it do not each try again for a minute or more.
     * Runs in the engine's own scope: if the caller is cancelled, the rebuild still finishes.
     */
    private suspend fun recover(seenGeneration: Int) {
        scope.async {
            lifecycle.withLock {
                if (seenGeneration != generation || isolate == null) return@withLock // another call already recovered, or could not
                val verified = pack ?: return@withLock
                closeQuietly(isolate)
                isolate = null
                try {
                    var path = RecoveryPath.NONE
                    isolate = try {
                        newLoadedIsolate(checkNotNull(sandbox) { "no sandbox" }, verified).also { path = RecoveryPath.NEW_ISOLATE }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        path = RecoveryPath.NEW_SANDBOX
                        withMoreTries(config.reconnectPauses, config.connectTimeout, SystemClock::elapsedRealtime) {
                            // What the try before left: the phone gives an app one connection at a time.
                            closeQuietly(sandbox)
                            sandbox = null
                            val box = connect()
                            sandbox = box
                            newLoadedIsolate(box, verified)
                        }
                    }
                    generation++
                    recoveries++
                    lastRecoveryPath = path
                } catch (e: CancellationException) {
                    closeLocked()
                    stateFlow.value = EngineState.Failed("recovery was stopped")
                    throw e
                } catch (e: Exception) {
                    closeLocked()
                    stateFlow.value = EngineState.Failed("recovery failed: ${e.message ?: e.javaClass.simpleName}")
                }
            }
        }.await()
    }

    /** Shuts the engine down. Used by tests; the app keeps one engine for its whole life. */
    suspend fun close(): Unit = withContext(dispatcher) {
        lifecycle.withLock { closeLocked() }
    }

    /**
     * Tests only: evaluates raw JavaScript in the engine. The app never uses this; it calls named rulebook
     * functions through [call] and [batch].
     */
    suspend fun evaluateForTest(code: String, timeout: Duration = 120.seconds): String = withContext(dispatcher) {
        val current = lifecycle.withLock { isolate } ?: error("engine not running")
        engineTimeout("a test evaluation", timeout) { current.evaluateJavaScriptAsync(code).await() }
    }

    /** Tests only: kills the sandbox connection under the engine, as if its process had died. */
    suspend fun killSandboxForTest(): Unit = withContext(dispatcher) {
        lifecycle.withLock { closeQuietly(sandbox) }
    }

    private fun closeLocked() {
        closeQuietly(isolate)
        closeQuietly(sandbox)
        isolate = null
        sandbox = null
    }

    private suspend fun verifiedPack(): VerifiedPack = withContext(Dispatchers.IO) {
        PackVerifier.verify(
            script = readAsset(PackAssets.SCRIPT),
            shaFileText = String(readAsset(PackAssets.SHA_FILE), Charsets.UTF_8),
            manifestText = String(readAsset(PackAssets.MANIFEST), Charsets.UTF_8),
        )
    }

    private suspend fun connect(): JavaScriptSandbox {
        if (connectionsToFailForTest > 0) {
            connectionsToFailForTest--
            error("a test's failed connection")
        }
        var box: JavaScriptSandbox? = null
        try {
            return engineTimeout("connecting to the engine", config.connectTimeout) {
                JavaScriptSandbox.createConnectedInstanceAsync(appContext).awaitOrClose().also { box = it }
            }
        } catch (e: Throwable) {
            closeQuietly(box) // it came in, and the time was up before it could be handed over
            throw e
        }
    }

    private suspend fun newLoadedIsolate(box: JavaScriptSandbox, verified: VerifiedPack): JavaScriptIsolate {
        val params = IsolateStartupParameters()
        if (box.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)) {
            params.maxHeapSizeBytes = config.maxHeapBytes
        }
        val fresh = box.createIsolate(params)
        try {
            val type = engineTimeout("loading the rulebook", config.loadTimeout) {
                fresh.evaluateJavaScriptAsync(JsCalls.load(verified.source)).await()
            }
            check(type == "object") { "the packed script did not define ProjectPlannerCanonical (got $type)" }
            return fresh
        } catch (e: Throwable) {
            closeQuietly(fresh)
            throw e
        }
    }

    private suspend fun readStamp(target: JavaScriptIsolate): RulebookStamp {
        val calls = listOf(RuleCall("rulebookStamp", JsonArray(emptyList())))
        val text = engineTimeout("reading rulebookStamp()", config.callTimeout) {
            target.evaluateJavaScriptAsync(JsCalls.batch(calls)).await()
        }
        val answer = JsCalls.parseBatch(text, calls).single()
        val json = (answer as? RuleAnswer.Value)?.json ?: throw PackMismatchException("rulebookStamp() gave no answer")
        return Json.decodeFromJsonElement(RulebookStamp.serializer(), json)
    }

    private fun readAsset(path: String): ByteArray = appContext.assets.open(path).use { it.readBytes() }
}
