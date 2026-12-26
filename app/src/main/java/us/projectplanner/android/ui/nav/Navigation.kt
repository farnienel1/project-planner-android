package us.projectplanner.android.ui.nav

import androidx.activity.compose.BackHandler
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import us.projectplanner.android.R
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID
import us.projectplanner.android.ui.components.PPInk

/**
 * A page pushed over the tabs (iOS `NavigationStack` push / fullscreen cover). [route] names the page in
 * [PageRegistry]; [args] are plain strings (ids, day keys), so the stack survives rotation and process death.
 */
data class Page(val route: String, val args: Map<String, String> = emptyMap()) {
    /**
     * Which opening of the page this is; blank until it is opened. Not part of what the page is: two visits to one list are
     * equal and share its view model ([StartsAgain]). [PAGES_NEW_EACH_VISIT] have it in their [args] too. It is made as the
     * page goes on the stack, because a push tap can close a page and open the same one in one step, which the page itself
     * never notices; a page above it, a rotation and a saved stack keep it.
     */
    var visit: String = ""
        private set

    fun arg(name: String): String? = args[name]

    /** This page as it goes on the stack: a new visit. */
    internal fun opened(ownState: Boolean = route in PAGES_NEW_EACH_VISIT): Page {
        val id = UUID.randomUUID().toString()
        return (if (ownState) copy(args = args + (VISIT to id)) else copy()).also { it.visit = id }
    }

    /** The page and its visit, for the saved stack: the visit's line, then [encode]'s. */
    internal fun saved(): String = "$visit\n${encode()}"

    /** One line: `route|k=v|k=v`, keys and values URL-encoded (a typed document id may hold `|` or `=`). */
    fun encode(): String = (listOf(route) + args.map { (k, v) -> "${esc(k)}=${esc(v)}" }).joinToString("|")

    companion object {
        private fun esc(text: String) = URLEncoder.encode(text, "UTF-8")
        private fun unesc(text: String) = URLDecoder.decode(text, "UTF-8")

        /** The page [saved] wrote. */
        internal fun restored(text: String): Page = decode(text.substringAfter("\n")).also { it.visit = text.substringBefore("\n") }

        fun decode(text: String): Page {
            val parts = text.split("|")
            return Page(parts.first(), parts.drop(1).mapNotNull { p -> p.split("=", limit = 2).takeIf { it.size == 2 }?.let { unesc(it[0]) to unesc(it[1]) } }.toMap())
        }
    }
}

/**
 * Pages that open new each time, as the iPhone's sheets do: each visit has its own view model.
 *
 * A page's view model is found again by [Page.encode] and lives until sign-out, so without this a form that ended once
 * (saved, deleted, sent) would still be ended the next time: "New project" closed at once for the rest of the session. These
 * are the pages that close themselves after a save or a delete, stay on a result, or keep something half typed. A save still
 * running when its page closes goes on to its end: the old view model stays, only the next visit does not see it.
 *
 * Lists are not here: they read for as long as their view model lives, so one more per visit would pile up; they are emptied
 * when the page has closed instead ([StartsAgain]). Nor are the pages
 * that already empty themselves for each visit (bookings, Organisation settings, profile, notifications, password, delete
 * account). A new site audit has its own id ([openNewSiteAudit]); a kept draft is meant to be found again.
 */
internal val PAGES_NEW_EACH_VISIT: Set<String> = setOf(
    Routes.ADD_USER, Routes.EDIT_USER, Routes.PERSON_LEAVE,
    Routes.JOB_CREATE, Routes.JOB_EDIT, Routes.CLIENT, Routes.TASK, Routes.NOTICE_JOB,
    Routes.JOB_MATERIAL_SEND_LIST, Routes.MATERIAL_CATALOGUE_ITEM, Routes.WHOLESALER,
    Routes.PERSONAL_SITE_AUDIT_CREATE,
)

/** The argument that names one visit of a page in [PAGES_NEW_EACH_VISIT], and of a page opened over its own unsaved draft. */
internal const val VISIT = "visit"

/** Opens and closes pages. Screens get it from [LocalNavigator]. */
class Navigator internal constructor(
    private val stack: MutableList<Page>,
    /** Switches the bottom tab (iOS `selectedTab`); pages over it are closed first. */
    private val selectTab: (String) -> Unit,
    /** Forgets a closed page's saved state, so opening it again starts fresh. */
    private val forget: (String) -> Unit,
    /** The open pages' unsaved drafts (iOS `SettingsUnsavedDrafts`). */
    val drafts: UnsavedDrafts = UnsavedDrafts(),
    /** Where the "Discard unsaved changes?" question waits ([showTab]); [PageHost] shows it. */
    private val asking: MutableState<TabRequest?> = mutableStateOf(null),
) {
    /**
     * A tab to show once the person answers "Discard unsaved changes?", and the page to open on it after ([then]). Plain
     * strings, so the question and the push tap behind it are saved with the page stack ([Saver]) and a rotation never
     * drops them (Q134).
     */
    data class TabRequest(val name: String, val then: Page? = null) {
        companion object {
            /** One line: the tab name, then the page's [Page.encode] when there is one (neither holds a newline). */
            val Saver: Saver<TabRequest?, String> = Saver(
                save = { request -> request?.let { listOfNotNull(it.name, it.then?.encode()).joinToString("\n") } },
                restore = { text -> text.split("\n", limit = 2).let { TabRequest(it[0], it.getOrNull(1)?.let(Page::decode)) } },
            )
        }
    }

    val top: Page? get() = stack.lastOrNull()
    val depth: Int get() = stack.size

    /** The tab waiting on "Discard unsaved changes?", or null when nothing is asked. */
    val pendingTab: TabRequest? get() = asking.value

    /**
     * Two visits to one list share its view model, but not while the one below holds an unsaved draft (a tapped notice about
     * tasks over a half-typed New task): the second would show that form, and its Cancel throw the draft away (known issue #1552).
     */
    fun open(page: Page) {
        val held = drafts.keys().toSet()
        val overItsDraft = stack.indices.any { stack[it] == page && key(it + 1, stack[it]) in held }
        stack.add(if (overItsDraft) page.opened(ownState = true) else page.opened())
    }

    fun open(route: String, vararg args: Pair<String, String?>) =
        open(Page(route, args.mapNotNull { (k, v) -> v?.let { k to it } }.toMap()))

    fun back() {
        if (stack.isNotEmpty()) {
            val closing = key(stack.size, stack.last())
            drafts.forget(closing)
            forget(closing)
            stack.removeAt(stack.lastIndex)
        }
    }

    fun closeAll() {
        while (stack.isNotEmpty()) back()
    }

    /**
     * Shows a main tab by its [us.projectplanner.android.ui.tabs.MainTab] name, closing any pages, then opens [then] (a
     * push tap's page). When an open page holds an unsaved draft it asks first, as iOS `ContentView.selectTab`
     * does before it rebuilds the open tab (`SettingsUnsavedDrafts.any`): "Discard" throws the drafts away and goes on,
     * "Keep editing" stays where the person is and drops the tab (known issue #48).
     */
    fun showTab(name: String, then: Page? = null) {
        if (drafts.any) {
            asking.value = TabRequest(name, then)
            return
        }
        closeAll()
        selectTab(name)
        then?.let(::open)
    }

    /**
     * A push tap that opens [page] (iOS `ContentView.routeNotificationTap`). With no unsaved draft open: Home, then the
     * page, as before (with no page: Home alone). With one (Q134, known issue #48): the page opens ON TOP of the draft,
     * with no question, as iOS presents a push destination over Home (`HomeView`'s `mainMenuOpenSurface` sheets) and
     * never touches the tab that holds the draft. Pages above the top draft page close first (as every page
     * closes without a draft), so Back returns straight to the draft. A waiting "Discard unsaved changes?" is dropped:
     * the push's page replaces that tab request, and Discard must never close the page just opened. A tap with no page
     * changes nothing while a draft is open: the person stays on whatever page is on top. Navigation only: no rule, no
     * write.
     */
    fun openPush(page: Page?) {
        if (page == null && drafts.any) return
        val keep = topDraftDepth()
        if (keep == 0) {
            showTab(HOME_TAB, page)
            return
        }
        asking.value = null
        while (stack.size > keep) back()
        page?.let(::open)
    }

    /** The depth of the top page holding an unsaved draft (1 = first page over the tabs), or 0 when none does. */
    private fun topDraftDepth(): Int {
        val dirty = drafts.keys().toSet()
        return stack.indices.lastOrNull { key(it + 1, stack[it]) in dirty }?.plus(1) ?: 0
    }

    /** "Discard": the drafts go, then the tab asked for is shown. */
    fun discardAndShowTab() {
        val request = asking.value ?: return
        asking.value = null
        drafts.discardAll()
        showTab(request.name, request.then)
    }

    /** "Keep editing": nothing is closed. */
    fun keepEditing() {
        asking.value = null
    }

    companion object {
        /** [us.projectplanner.android.ui.tabs.MainTab.Home]'s name: a push tap lands on Home first. */
        const val HOME_TAB = "Home"
    }
}

/**
 * The saved-state key of the page at [depth] (1 = first page over the tabs), its visit in it: the same page closed and opened
 * again in one step (a push tap) starts with nothing scrolled, typed or open, as the iPhone's new view does.
 */
internal fun key(depth: Int, page: Page) = "$depth:${page.encode()}@${page.visit}"

val LocalNavigator = staticCompositionLocalOf<Navigator> { error("No navigator: wrap the screen in PageHost") }

/**
 * Draws [tabs] with the page stack over it. Back closes the top page. Each page keeps its saved state while pages
 * above it are open.
 *
 * A page covers the tabs and their bar, as an iPhone sheet, full-screen cover or job page does. While [insideTab] says the
 * whole stack is pages the iPhone pushes inside the open tab's own `NavigationStack` (Settings' pages), the tabs stay and
 * get the top page to draw in place of their own content, above the bar.
 */
@Composable
fun PageHost(
    selectTab: (String) -> Unit,
    tabs: @Composable (insidePage: (@Composable () -> Unit)?) -> Unit,
    page: @Composable (Page) -> Unit,
    /** The open pages, first to last, are all pushed inside the open tab, so its bar stays. */
    insideTab: (List<Page>) -> Boolean = { false },
    /** Given a way to read the open pages, first to last, as they are at that moment (never a copy one frame old). */
    onPages: (() -> List<Page>) -> Unit = {},
    /** Always composed under the navigator, whatever page is open (push taps route from here). */
    always: @Composable () -> Unit = {},
) {
    val stack = rememberSaveable(saver = listSaver<SnapshotStateList<Page>, String>(
        save = { list -> list.map { it.saved() } },
        restore = { saved -> mutableStateListOf(*saved.map(Page::restored).toTypedArray()) },
    )) { mutableStateListOf() }
    val holder = rememberSaveableStateHolder()
    // Saved with the stack, so pages below the top keep their drafts across a rotation (only the top page re-reports).
    val drafts = rememberSaveable(saver = UnsavedDrafts.Saver) { UnsavedDrafts() }
    // Saved too, so a rotation keeps "Discard unsaved changes?" and the tab behind it (Q134).
    val asking = rememberSaveable(stateSaver = Navigator.TabRequest.Saver) { mutableStateOf<Navigator.TabRequest?>(null) }
    val navigator = remember(stack, holder, drafts, asking) { Navigator(stack, selectTab, holder::removeState, drafts, asking) }
    CompositionLocalProvider(LocalNavigator provides navigator) {
        always()
        SideEffect { onPages { stack.toList() } }
        val top = stack.lastOrNull()
        val topPage: (@Composable () -> Unit)? = top?.let { shown ->
            {
                BackHandler { navigator.back() }
                val pageKey = key(stack.size, shown)
                val slot = remember(navigator, pageKey) { DraftSlot(navigator.drafts, pageKey) }
                CompositionLocalProvider(LocalDraftSlot provides slot) {
                    holder.SaveableStateProvider(pageKey) { page(shown) }
                }
            }
        }
        if (topPage == null || insideTab(stack)) {
            // The tabs keep their saved state (selected tab, scroll) while a page covers them.
            holder.SaveableStateProvider("tabs") { tabs(topPage) }
        } else {
            // The app draws edge to edge, so Android no longer makes room for the keyboard by itself: without this it
            // covers the lower half of the page, the box being typed in and Save included (iOS moves both above it).
            // A page that already made room pads no more: this space is taken.
            Box(Modifier.imePadding(), propagateMinConstraints = true) { topPage() }
        }
        navigator.pendingTab?.let { DiscardDraftsAlert(onKeep = navigator::keepEditing, onDiscard = navigator::discardAndShowTab) }
    }
}

/**
 * iOS `ContentView`'s alert before it rebuilds a tab with an unsaved Settings draft open: "Discard unsaved changes?",
 * "You have changes that have not been saved. Leave this page and discard them?", Keep editing / Discard.
 */
@Composable
private fun DiscardDraftsAlert(onKeep: () -> Unit, onDiscard: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(stringResource(R.string.unsaved_discard_title)) },
        text = { Text(stringResource(R.string.unsaved_message)) },
        dismissButton = {
            TextButton(onClick = onKeep, modifier = Modifier.testTag("mainTab.discard.keep")) {
                Text(stringResource(R.string.unsaved_discard_keep))
            }
        },
        confirmButton = {
            TextButton(onClick = onDiscard, modifier = Modifier.testTag("mainTab.discard.confirm")) {
                Text(stringResource(R.string.unsaved_discard_confirm), color = PPInk.RedText)
            }
        },
        modifier = Modifier.testTag("mainTab.discard"),
    )
}
