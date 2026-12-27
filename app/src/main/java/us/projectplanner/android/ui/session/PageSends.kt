package us.projectplanner.android.ui.session

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import us.projectplanner.android.data.AuthRepository
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.ServerWaitState

/**
 * Where a file going up from a page, and the save that follows it, run: they go on to their end when another of the person's
 * companies opens meanwhile, as the iPhone's do and as a new profile photo does (known issues #1390, #1392). Each is sent as
 * the [us.projectplanner.android.data.Session] it was started in, so it always goes to the company its page was open in.
 *
 * It is the person's, not the app's: a sign-out, or somebody else signed in, stops what is still going.
 */
@Singleton
class PageSends internal constructor(signedInUid: Flow<String?>, startedAs: String?, context: CoroutineContext) : CoroutineScope {
    @Inject constructor(auth: AuthRepository) : this(auth.user.map { it?.uid }, auth.currentUid, Dispatchers.Main.immediate)

    private val sends = SupervisorJob()
    override val coroutineContext: CoroutineContext = context + sends

    init {
        CoroutineScope(context + SupervisorJob()).launch {
            var person = startedAs
            signedInUid.collect { now ->
                if (now == person) return@collect
                person = now
                sends.cancelChildren()
            }
        }
    }

    private val turns = ConcurrentHashMap<String, SendTurn>()

    /** The sends of one [kind] of form, for the person and company of [session]. */
    fun turn(session: Session, kind: String): SendTurn = turns.getOrPut("${session.uid}/${session.organizationId}/$kind") { SendTurn(this) }
}

/**
 * The sends of one kind of form that adds or changes something, for one person in one company. When the person's access changes
 * while one is on its way, its page opens again with a new, empty form ([ReturnToPlace]): that form waits for the send its page
 * [left], or the same thing would be saved twice (known issue #1695).
 */
class SendTurn(sends: CoroutineScope) : CoroutineScope by sends {
    private val going = MutableStateFlow<List<Going>>(emptyList())

    /** Everything on its way now, whichever page sent it: a page that changes what is already there waits for all of it. */
    val underWay: StateFlow<List<Going>> = going.asStateFlow()

    /** One send, from its form's Save to the server's last word on it. */
    inner class Going internal constructor(internal val page: CoroutineScope, /** The thing changed; null: one that is added. */ val what: String?) {
        private val jobs = AtomicInteger()
        private val over = CompletableDeferred<Unit>()

        /** It is where it belongs: on the server, or kept on this phone to be sent. */
        @Volatile var saved = false

        /** Sent, with the server's answer still to come: what its form says of that. Null: not that far yet. */
        val serverWait = MutableStateFlow<ServerWaitState?>(null)

        /** The person closed the form it stands on once it was sent: the next form is for something else, and waits for nothing. */
        @Volatile internal var closed = false

        fun formClosed() {
            if (serverWait.value != null) closed = true
        }

        /** It lasts as long as [job] does, too. */
        fun runs(job: Job) {
            jobs.incrementAndGet()
            job.invokeOnCompletion {
                if (jobs.decrementAndGet() > 0) return@invokeOnCompletion
                going.update { it - this }
                over.complete(Unit)
            }
        }

        /** Waits until it is over: whether it was [saved]. */
        suspend fun ended(): Boolean {
            over.await()
            return saved
        }

        /** Waits until nothing of it is left to hand over: it is over, or Firestore holds it ([serverWait]) and sends it before what it is given later. */
        suspend fun handedOver() {
            combine(going, serverWait) { underWay, wait -> this !in underWay || wait != null }.first { it }
        }
    }

    /** A form of the model whose scope is [page] sends [what]; what it runs in is told with [Going.runs]. */
    fun begin(page: CoroutineScope, what: String?): Going = Going(page, what).also { new -> going.update { it + new } }

    /** What another model left on its way when it went, for the form of [page] to wait for, one not sent yet first; null: nothing. */
    fun left(page: CoroutineScope): Going? = going.value.filter { it.page !== page && !it.page.isActive && !it.closed }.minByOrNull { it.serverWait.value != null }
}
