package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The one way a page asks again (Retry, Try again, pull to refresh; iOS each store's `loadData()`):
 * - every live read that failed is attached again at once, instead of after its wait. One that works is never touched;
 * - every rulebook question a page or list is built from that had no answer is put to the rulebook again ([asked]).
 * Plumbing only: what is read and what it means stay the read plan's and the rulebook's.
 */
class ReadRetries(
    /** How long [askAndWait] waits for reads that do not answer (a phone with no signal). */
    private val waitMs: Long = 10_000,
) {
    /** The reads of one open listener: attaches again what failed; the job ends when each of those has answered. */
    fun interface Reads {
        fun askAgain(): Job
    }

    private val reads = CopyOnWriteArrayList<Reads>()
    private val events = MutableSharedFlow<Unit>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Said each time somebody asks again. */
    val asked: SharedFlow<Unit> = events.asSharedFlow()

    fun add(open: Reads) {
        reads += open
    }

    fun remove(closed: Reads) {
        reads -= closed
    }

    /** Asks again without waiting (Warnings' Refresh, which waits for its own new scan). Each job ends when its reads have answered. */
    fun ask(): List<Job> {
        val answers = reads.map { it.askAgain() }
        events.tryEmit(Unit)
        return answers
    }

    /** Asks again; returns when every read asked again has answered (or failed again), so the page can show its wait. */
    suspend fun askAndWait() {
        val answers = ask()
        withTimeoutOrNull(waitMs) { answers.joinAll() }
    }
}

/** Which sources of one listener a Retry still waits for. One owner thread: not synchronised. */
internal class AskedSources {
    private class Ask(val waiting: MutableSet<Int>, val done: CompletableDeferred<Unit>)

    private val asks = ArrayList<Ask>()

    fun ask(sources: Collection<Int>, done: CompletableDeferred<Unit>) {
        if (sources.isEmpty()) done.complete(Unit) else asks += Ask(sources.toMutableSet(), done)
    }

    /** [source] had the server's answer, or failed again. */
    fun answered(source: Int) {
        asks.removeAll { ask ->
            ask.waiting -= source
            ask.waiting.isEmpty().also { if (it) ask.done.complete(Unit) }
        }
    }

    fun close() {
        asks.forEach { it.done.complete(Unit) }
        asks.clear()
    }
}

/** 0, then one more on each ask: beside a rulebook question's other inputs it puts the question again ([PlannedListener.retryAsks]). */
internal fun PlannedListener.askRounds(): Flow<Int> {
    val asked = retryAsks ?: return flowOf(0)
    return flow {
        var round = 0
        emit(round)
        asked.collect { emit(++round) }
    }
}

/** Suspends until somebody asks again; false: this listener never says, so nobody will. */
internal suspend fun PlannedListener.awaitAsk(): Boolean {
    retryAsks?.first() ?: return false
    return true
}

/**
 * What [question] is answered, put again on each ask until it is, once an ask: it listens for them all along, as signing up anew after
 * each could hear the same one again. Null: it was not answered, and nobody will ask again.
 */
internal suspend fun <T : Any> PlannedListener.answerOnAsk(question: suspend () -> T?): T? {
    var answer = question()
    if (answer == null) retryAsks?.firstOrNull { answer = question(); answer != null }
    return answer
}

/** [mapLatest], with the newest value put to [answer] again on each ask while its answer was [unanswered]. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T, R> Flow<T>.mapLatestAgain(asked: Flow<Unit>?, unanswered: (R) -> Boolean, answer: suspend (T) -> R): Flow<R> {
    if (asked == null) return mapLatest(answer)
    return transformLatest { value ->
        val first = answer(value)
        emit(first)
        if (unanswered(first)) asked.firstOrNull { answer(value).let { next -> emit(next); !unanswered(next) } }
    }
}

/** This list, with its newest snapshot read again on each ask while the rulebook had no answer for it ([Live.RulesUnavailable]). */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> Flow<T>.readAgain(asked: Flow<Unit>?, read: (Flow<T>) -> Flow<Live>): Flow<Live> {
    if (asked == null) return read(this)
    return flow {
        val unanswered = AtomicBoolean(false)
        read(transformLatest { snapshot ->
            emit(snapshot)
            asked.collect { if (unanswered.get()) emit(snapshot) }
        }).collect { live ->
            unanswered.set(live is Live.RulesUnavailable)
            emit(live)
        }
    }
}

/**
 * This page's whole read, started again on each ask while the last thing it said was [unanswered]: every step of it, its own
 * documents included, not only the last one ([mapLatestAgain]). What it said stands until the new read answers, and a page that
 * has its answer is never touched. "Couldn't load the rules — try again" ends in this (known issue #792). Null [asked]: as it is.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun <T> Flow<T>.startedAgain(asked: Flow<Unit>?, unanswered: (T) -> Boolean): Flow<T> {
    if (asked == null) return this
    val read = this
    return flow {
        val stuck = AtomicBoolean(false)
        emitAll(asked.filter { stuck.get() }.onStart { emit(Unit) }.flatMapLatest { read }.onEach { stuck.set(unanswered(it)) })
    }
}
