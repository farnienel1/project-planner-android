package us.projectplanner.android.rulebook

import android.content.Context
import android.os.SystemClock
import androidx.javascriptengine.EvaluationFailedException
import androidx.javascriptengine.IsolateStartupParameters
import androidx.javascriptengine.JavaScriptIsolate
import androidx.javascriptengine.JavaScriptSandbox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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
    val callTimeout: Duration = 10.seconds,
    val memoEntries: Int = 64,
)

/**
 * [RulebookEngine] on `androidx.javascriptengine` (JavaScriptSandbox: V8 from the phone's WebView, in its own process,
 * with full `Intl` time-zone support). Chosen in the Phase 2 spike: 482/482 parity cases, 421/421 time-zone probes.
 *
 * One sandbox, one long-lived isolate, the script loaded once. If the isolate or the whole sandbox dies (an
 * out-of-memory error kills the sandbox process, seen in Phase 2), the engine reconnects, reloads and retries the
 * call **once**; if that fails too, the call has no answer.
 */
class SandboxRulebookEngine(
    context: Context,
    private val config: EngineConfig = EngineConfig(),
    /**
     * Where the engine's own work runs. Its timeouts always use real time on this dispatcher, whoever calls it
     * (a caller on a test clock would otherwise make a 60-second wait pass instantly).
     */
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : RulebookEngine {
    private val appContext = context.applicationContext
    private val stateFlow = MutableStateFlow<EngineState>(EngineState.Starting)
    override val state: StateFlow<EngineState> = stateFlow.asStateFlow()

    private val lifecycle = Mutex()
    private var sandbox: JavaScriptSandbox? = null
    private var isolate: JavaScriptIsolate? = null
    private var pack: VerifiedPack? = null
    private var generation = 0
    private val memo = AnswerMemo(config.memoEntries)

    /** How many times the engine has been rebuilt after a death or a hang. For tests and error reports. */
    @Volatile var recoveries: Int = 0
        private set

    override suspend fun start(): Unit = withContext(dispatcher) {
        lifecycle.withLock {
            if (isolate != null && stateFlow.value is EngineState.Ready) return@withLock
            startLocked()
        }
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
            val verified = withContext(Dispatchers.IO) {
                PackVerifier.verify(
                    script = readAsset(PackAssets.SCRIPT),
                    shaFileText = String(readAsset(PackAssets.SHA_FILE), Charsets.UTF_8),
                    manifestText = String(readAsset(PackAssets.MANIFEST), Charsets.UTF_8),
                )
            }
            val box = connect()
            sandbox = box
            if (!box.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_EVALUATE_WITHOUT_TRANSACTION_LIMIT)) {
                closeLocked()
                stateFlow.value = EngineState.Unsupported("EVALUATE_WITHOUT_TRANSACTION_LIMIT")
                return
            }
            val fresh = newLoadedIsolate(box, verified)
            val stamp = readStamp(fresh)
            PackVerifier.verifyStamp(stamp, verified)
            isolate = fresh
            pack = verified
            generation++
            stateFlow.value = EngineState.Ready(stamp, SystemClock.elapsedRealtime() - began)
        } catch (e: CancellationException) {
            closeLocked()
            stateFlow.value = EngineState.Failed("start was cancelled")
            throw e
        } catch (e: Exception) {
            closeLocked()
            stateFlow.value = EngineState.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
        val key = if (memo) JsCalls.memoKey(function, args) else null
        key?.let { this.memo.get(it) }?.let { return it }
        val answer = batch(listOf(RuleCall(function, args))).single()
        if (key != null && answer is RuleAnswer.Value) this.memo.put(key, answer)
        return answer
    }

    override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> =
        if (calls.isEmpty()) emptyList() else withContext(dispatcher) { batchOnEngineThread(calls) }

    private suspend fun batchOnEngineThread(calls: List<RuleCall>): List<RuleAnswer> {
        if (isolate == null && stateFlow.value !is EngineState.Unsupported) start()
        val code = JsCalls.batch(calls)
        for (attempt in 0..1) {
            val (current, gen) = lifecycle.withLock { isolate to generation }
            if (current == null) return calls.noAnswer("the rule engine isn't running (${stateFlow.value})")
            try {
                val text = withTimeout(config.callTimeout) { current.evaluateJavaScriptAsync(code).await() }
                return JsCalls.parseBatch(text, calls)
            } catch (e: TimeoutCancellationException) {
                // A call that hangs would block every later call, so rebuild the engine, but don't retry it.
                recover(gen)
                return calls.noAnswer("timed out after ${config.callTimeout}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: EvaluationFailedException) {
                // The script itself refused (each call already catches its own errors, so this is rare).
                return calls.noAnswer("script error: ${e.message}")
            } catch (e: Exception) {
                // IsolateTerminatedException, SandboxDeadException, a closed isolate: rebuild, then retry once.
                if (attempt == 1) return calls.noAnswer("engine died twice: ${e.javaClass.simpleName}")
                recover(gen)
            }
        }
        return calls.noAnswer("unreachable")
    }

    /** Rebuilds the isolate, or the whole sandbox if the isolate can't be rebuilt. Only once per death. */
    private suspend fun recover(seenGeneration: Int) {
        lifecycle.withLock {
            if (seenGeneration != generation) return // another call already recovered
            val verified = pack ?: return
            closeQuietly(isolate)
            isolate = null
            try {
                isolate = try {
                    newLoadedIsolate(checkNotNull(sandbox), verified)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    closeQuietly(sandbox)
                    sandbox = null
                    val box = connect()
                    sandbox = box
                    newLoadedIsolate(box, verified)
                }
                generation++
                recoveries++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                closeLocked()
                stateFlow.value = EngineState.Failed("recovery failed: ${e.message ?: e.javaClass.simpleName}")
            }
        }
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
        withTimeout(timeout) { current.evaluateJavaScriptAsync(code).await() }
    }

    private fun closeLocked() {
        closeQuietly(isolate)
        closeQuietly(sandbox)
        isolate = null
        sandbox = null
    }

    private suspend fun connect(): JavaScriptSandbox =
        withTimeout(config.connectTimeout) { JavaScriptSandbox.createConnectedInstanceAsync(appContext).await() }

    private suspend fun newLoadedIsolate(box: JavaScriptSandbox, verified: VerifiedPack): JavaScriptIsolate {
        val params = IsolateStartupParameters()
        if (box.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)) {
            params.maxHeapSizeBytes = config.maxHeapBytes
        }
        val fresh = box.createIsolate(params)
        try {
            val type = withTimeout(config.loadTimeout) { fresh.evaluateJavaScriptAsync(JsCalls.load(verified.source)).await() }
            check(type == "object") { "the packed script did not define ProjectPlannerCanonical (got $type)" }
            return fresh
        } catch (e: Throwable) {
            closeQuietly(fresh)
            throw e
        }
    }

    private suspend fun readStamp(target: JavaScriptIsolate): RulebookStamp {
        val calls = listOf(RuleCall("rulebookStamp", JsonArray(emptyList())))
        val text = withTimeout(config.callTimeout) { target.evaluateJavaScriptAsync(JsCalls.batch(calls)).await() }
        val answer = JsCalls.parseBatch(text, calls).single()
        val json = (answer as? RuleAnswer.Value)?.json ?: throw PackMismatchException("rulebookStamp() gave no answer")
        return Json.decodeFromJsonElement(RulebookStamp.serializer(), json)
    }

    private fun readAsset(path: String): ByteArray = appContext.assets.open(path).use { it.readBytes() }

    private fun List<RuleCall>.noAnswer(reason: String): List<RuleAnswer> = map { RuleAnswer.NoAnswer(reason) }
}

/** Closing a dead isolate or sandbox can itself throw; there is nothing more to do with it then. */
private fun closeQuietly(target: AutoCloseable?) {
    try {
        target?.close()
    } catch (_: Exception) {
        // already dead
    }
}
