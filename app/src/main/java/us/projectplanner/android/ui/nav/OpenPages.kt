package us.projectplanner.android.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingCommand
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import us.projectplanner.android.data.LateReason
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first

/**
 * A view model that is found again when its page is opened again (a list), so it still has what the last visit typed and
 * chose. The iPhone's views keep that in their own `@State`, which goes with the page: [startAgain] does the same here.
 *
 * It empties the search, the filters, the tab and any open sheet or question. It never stops a save that is running:
 * that one's sheet stays until its answer has come, and the answer is still told.
 */
interface StartsAgain {
    fun startAgain()
}

/**
 * A view model whose page says itself what could not be saved (an alert, or a line on a form). A save goes on after Back, so
 * its answer can come once the page has closed: [OpenPages.sayWhatFailed] has it said over the app then.
 */
interface SaysWhatFailed {
    /** Why the last change was not saved, as the page says it; null while it says nothing. */
    val failed: Flow<LateReason?>

    /** [failed] was handed to the app: the page, opened again, does not say it a second time. */
    fun failedTold()

    /**
     * What of [failed] is there only until it has been read (an alert's OK): left when the page closes over it, it was not, and
     * is said over the app then. Null for what stays on the page (a line on a form), which has said it by then.
     */
    val unread: Flow<LateReason?> get() = flowOf(null)

    /** What failed is kept for the whole app and not by this model: its page's next model, or the next sign-in, still says it. */
    val keptByTheApp: Boolean get() = false
}

/**
 * The pages open now, kept beside the session's view models ([PageHost]'s `onPages` tells it). Those outlive their page, and
 * the page itself cannot tell them that it closed: a push tap closes a page that is covered, or closes one and opens the same
 * one again in one step.
 */
class OpenPages(
    /** Outlives the session's view models: hears what one of them was still saving as it went. Null: nothing is heard after. */
    private val afterwards: CoroutineScope? = null,
) {
    /** A page and which visit of it ([Page.visit]): two visits to one list are the same page. */
    private data class Open(val page: Page, val visit: String)

    private val open = MutableStateFlow<List<Open>>(emptyList())
    private val openTab = MutableStateFlow<String?>(null)
    private val watched = HashSet<StartsAgain>()
    private val saying = HashSet<SaysWhatFailed>()
    private val tabVisits = HashMap<StartsAgain, String>()

    /** The pages open now, first to last. */
    fun now(pages: List<Page>) {
        open.value = pages.map { Open(it, it.visit) }
    }

    /** The tab chosen now, also while a page covers it. */
    fun nowOnTab(tab: String) {
        openTab.value = tab
    }

    /** The visits open now ([Page.visit]). */
    fun visits(): Set<String> = open.value.mapTo(HashSet()) { it.visit }

    /**
     * True while [page] is open, also under another page or with the phone locked; false once it has closed. Always true for
     * a screen that is not a page (null).
     */
    fun isOpen(page: Page?): Flow<Boolean> =
        if (page == null) flowOf(true) else open.map { all -> all.any { it.page == page } }.distinctUntilChanged()

    /**
     * Starts [model] again each time every open page it belongs to ([its]) has closed, until [scope] ends. A page opened
     * a second time over itself is not a new start; closed and opened again in one step is.
     */
    fun startAgainAfter(model: StartsAgain, scope: CoroutineScope, its: (Page) -> Boolean) {
        if (!watched.add(model)) return
        scope.launch {
            var last = emptySet<String>()
            open.map { all -> all.filter { its(it.page) }.mapTo(LinkedHashSet()) { it.visit } }.distinctUntilChanged().collect { visits ->
                if (last.isNotEmpty() && last.none { it in visits }) model.startAgain()
                last = visits
            }
        }
    }

    /**
     * Gives [late] what [model] could not save ([SaysWhatFailed.failed]) when its [page] has closed by the time it is known,
     * until [scope] ends. What comes while the page is open is the page's own to say, and is left to it.
     */
    fun sayWhatFailed(model: SaysWhatFailed, scope: CoroutineScope, page: Page, late: (LateReason) -> Unit) =
        sayWhatFailed(model, scope, { it == page }, late)

    /** The same for a [model] that belongs to every page [its] says: one view model behind a page opened on different days. */
    fun sayWhatFailed(model: SaysWhatFailed, scope: CoroutineScope, its: (Page) -> Boolean, late: (LateReason) -> Unit) =
        sayUnless(open.map { all -> all.any { its(it.page) } }, model, scope, late)

    /** The same for a [tab]'s own [model], which is not a page: said over the app while another tab is open. */
    fun sayWhatFailedOnTab(model: SaysWhatFailed, scope: CoroutineScope, tab: String, late: (LateReason) -> Unit) =
        sayUnless(openTab.map { it == tab }, model, scope, late)

    private fun sayUnless(isOpen: Flow<Boolean>, model: SaysWhatFailed, scope: CoroutineScope, late: (LateReason) -> Unit) {
        if (!saying.add(model)) return
        // What the page said itself, first to last: a line that stays on it comes back here once a later failure is over.
        val onPage = mutableListOf<LateReason>()
        scope.launch { hear(model, onPage, isOpen, late) }
        scope.launch {
            isOpen.distinctUntilChanged().filter { !it }.collect { sayUnread(model, onPage, late) }
        }
        // Somebody's access changed, or another company was opened: the page and its model go, the save does not.
        // Undispatched, so that a model that has gone already is heard too.
        if (!model.keptByTheApp) scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                afterwards?.launch { hearAfter(model, scope.coroutineContext[Job], onPage, late) }
            }
        }
    }

    /**
     * What [model] says once it has gone: while a save of it still waits for the server ([saving], the model's own job, ends only
     * then), and [STILL_SAVING] longer for what is saved apart from it.
     */
    private suspend fun hearAfter(model: SaysWhatFailed, saving: Job?, onPage: MutableList<LateReason>, late: (LateReason) -> Unit) = coroutineScope {
        sayUnread(model, onPage, late)
        val hearing = launch { hear(model, onPage, flowOf(false), late) }
        saving?.join()
        delay(STILL_SAVING)
        hearing.cancel()
    }

    /**
     * What [model]'s page left unread. Of two alerts the one under it comes next, once: here when the page had it up
     * already ([onPage]), else [hear] says it.
     */
    private suspend fun sayUnread(model: SaysWhatFailed, onPage: List<LateReason>, late: (LateReason) -> Unit) {
        val told = mutableListOf<LateReason>()
        while (true) {
            val why = model.unread.first() ?: return
            if (told.isNotEmpty() && (why in told || why !in onPage)) return
            told += why
            late(why)
            model.failedTold()
        }
    }

    private suspend fun hear(model: SaysWhatFailed, onPage: MutableList<LateReason>, isOpen: Flow<Boolean>, late: (LateReason) -> Unit) =
        model.failed.distinctUntilChanged().collect { why ->
            when {
                why == null -> onPage.clear()
                // Back to that line: what came after it was read, so the same words again are a new failure.
                why in onPage -> onPage.subList(onPage.indexOf(why) + 1, onPage.size).clear()
                isOpen.first() -> onPage += why
                else -> {
                    late(why)
                    model.failedTold()
                }
            }
        }

    /** [startAgainAfter] for a tab's own list, which is not a page: [visit] changes each time the iPhone would build the tab anew. */
    fun tabVisit(model: StartsAgain, visit: String) {
        val last = tabVisits.put(model, visit)
        if (last != null && last != visit) model.startAgain()
    }

    private companion object {
        /** Longer than a save waits for its answer. An upload that goes on for longer is not heard any more. */
        const val STILL_SAVING = 5 * 60_000L
    }
}

/** [this] page's list model, started again after each visit of the page ([its]: of any page it belongs to). */
@Composable
internal fun <M> M.startsAgainAfter(pages: OpenPages, its: (Page) -> Boolean): M where M : ViewModel, M : StartsAgain {
    val model = this
    LaunchedEffect(model) { pages.startAgainAfter(model, model.viewModelScope, its) }
    return model
}

/** [this] tab's list model, started again on each new [visit] of the tab ([OpenPages.tabVisit]). */
@Composable
internal fun <M> M.startsAgainOnTab(pages: OpenPages, visit: String): M where M : ViewModel, M : StartsAgain {
    val model = this
    LaunchedEffect(model, visit) { pages.tabVisit(model, visit) }
    return model
}

/** [this] tab's model; what it could not save is said over the app when another tab is open by then ([OpenPages.sayWhatFailedOnTab]). */
@Composable
internal fun <M> M.saysWhatFailedOnTab(tab: String, pages: OpenPages, late: (LateReason) -> Unit): M where M : ViewModel, M : SaysWhatFailed {
    val model = this
    LaunchedEffect(model) { pages.sayWhatFailedOnTab(model, model.viewModelScope, tab, late) }
    return model
}

/** Shares from when the page opens until it closes ([OpenPages.isOpen]); what was shared last stays readable. */
internal fun whileOpen(open: Flow<Boolean>): SharingStarted =
    SharingStarted { open.map { if (it) SharingCommand.START else SharingCommand.STOP } }
