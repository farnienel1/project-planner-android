package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transform
import java.util.concurrent.atomic.AtomicReference

/**
 * For a flow that is shared at once with its last value kept (`shareIn(scope, WhileSubscribed(…), 1)`). The sharing stops a
 * few seconds after the last page lets go (a phone call, the screen off) and starts this flow from its beginning when the app
 * is back, so it says [waiting] ("not read yet") again. Every list planned from it then did too: each page went back to its
 * spinner and closed the sheet over it, with what was typed there (known issue #1171).
 *
 * Here [waiting] is not said again after an answer ([isAnswer]): the last answer, which the sharing hands to a page that
 * comes back anyway, stands until the next one. Everything is still asked and read again on each start, and what comes is
 * passed on: another answer at once, the same one not twice, and "Couldn't load the rules" always. Until something has been
 * answered, and after "Couldn't load the rules", [waiting] is said as it was.
 *
 * It remembers over its starts, so it goes right before a `shareIn` (one collector at a time), never on a flow several pages
 * collect for themselves.
 */
internal fun <T : Any> Flow<T>.answerStands(waiting: T, isAnswer: (T) -> Boolean): Flow<T> {
    val said = AtomicReference<T?>(null)
    return transform { next ->
        val before = said.get()
        if (next == before || (next == waiting && before != null && isAnswer(before))) return@transform
        emit(next)
        // Only once it was passed on: a start stopped halfway has not said it.
        said.set(next)
    }
}

/**
 * [answerStands] for what is read for a question that can change (whose records: the ids they go by): what [read] last answered
 * stands only while the same question is asked. Another question starts from [waiting] at once, never from the answer to the one
 * before. It too goes right before a `shareIn`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <Q, T : Any> Flow<Q>.answerStandsFor(waiting: T, isAnswer: (T) -> Boolean, read: (Q) -> Flow<T>): Flow<T> {
    val said = AtomicReference<Pair<Q, T>?>(null)
    return flatMapLatest { question -> read(question).onStart { emit(waiting) }.map { question to it } }.transform { next ->
        val before = said.get()
        if (next == before || (before != null && next.first == before.first && next.second == waiting && isAnswer(before.second))) return@transform
        emit(next.second)
        said.set(next)
    }
}
