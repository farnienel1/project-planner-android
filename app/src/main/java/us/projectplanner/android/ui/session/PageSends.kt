package us.projectplanner.android.ui.session

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import us.projectplanner.android.data.AuthRepository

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
}
