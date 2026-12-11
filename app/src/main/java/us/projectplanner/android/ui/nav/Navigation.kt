package us.projectplanner.android.ui.nav

import androidx.activity.compose.BackHandler
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import us.projectplanner.android.R
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * A page pushed over the tabs (iOS `NavigationStack` push / fullscreen cover). [route] names the page in
 * [PageRegistry]; [args] are plain strings (ids, day keys), so the stack survives rotation and process death.
 */
data class Page(val route: String, val args: Map<String, String> = emptyMap()) {
    fun arg(name: String): String? = args[name]

    /** One line: `route|k=v|k=v`, keys and values URL-encoded (a typed document id may hold `|` or `=`). */
    fun encode(): String = (listOf(route) + args.map { (k, v) -> "${esc(k)}=${esc(v)}" }).joinToString("|")

    companion object {
        private fun esc(text: String) = URLEncoder.encode(text, "UTF-8")
        private fun unesc(text: String) = URLDecoder.decode(text, "UTF-8")

        fun decode(text: String): Page {
            val parts = text.split("|")
            return Page(parts.first(), parts.drop(1).mapNotNull { p -> p.split("=", limit = 2).takeIf { it.size == 2 }?.let { unesc(it[0]) to unesc(it[1]) } }.toMap())
        }
    }
}

/** Opens and closes pages. Screens get it from [LocalNavigator]. */
class Navigator internal constructor(
    private val stack: MutableList<Page>,
    /** Switches the bottom tab (iOS `selectedTab`); pages over it are closed first. */
    private val selectTab: (String) -> Unit,
    /** Forgets a closed page's saved state, so opening it again starts fresh. */
    private val forget: (String) -> Unit,
    /** The open pages' unsaved Settings drafts (iOS `SettingsUnsavedDrafts`). */
    val drafts: UnsavedDrafts = UnsavedDrafts(),
    /** Where the "Discard unsaved changes?" question waits ([showTab]); [PageHost] shows it. */
    private val asking: MutableState<TabRequest?> = mutableStateOf(null),
) {
    /** A tab to show once the person answers "Discard unsaved changes?", and what to open on it after. */
    class TabRequest(val name: String, val then: () -> Unit)

    val top: Page? get() = stack.lastOrNull()
    val depth: Int get() = stack.size

    /** The tab waiting on "Discard unsaved changes?", or null when nothing is asked. */
    val pendingTab: TabRequest? get() = asking.value

    fun open(page: Page) {
        stack.add(page)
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
     * Shows a main tab by its [us.projectplanner.android.ui.tabs.MainTab] name, closing any pages, then runs [then] (a
     * push tap's page). When an open page holds an unsaved Settings draft it asks first, as iOS `ContentView.selectTab`
     * does before it rebuilds the open tab (`SettingsUnsavedDrafts.any`): "Discard" throws the drafts away and goes on,
     * "Keep editing" stays where the person is and drops the tab (known issue #48).
     */
    fun showTab(name: String, then: () -> Unit = {}) {
        if (drafts.any) {
            asking.value = TabRequest(name, then)
            return
        }
        closeAll()
        selectTab(name)
        then()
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
}

/** The saved-state key of the page at [depth] (1 = first page over the tabs). */
internal fun key(depth: Int, page: Page) = "$depth:${page.encode()}"

val LocalNavigator = staticCompositionLocalOf<Navigator> { error("No navigator: wrap the screen in PageHost") }

/**
 * Draws [tabs] with the page stack over it. Back closes the top page. Each page keeps its saved state while pages
 * above it are open.
 */
@Composable
fun PageHost(
    selectTab: (String) -> Unit,
    tabs: @Composable () -> Unit,
    page: @Composable (Page) -> Unit,
    /** Always composed under the navigator, whatever page is open (push taps route from here). */
    always: @Composable () -> Unit = {},
) {
    val stack = rememberSaveable(saver = listSaver<SnapshotStateList<Page>, String>(
        save = { list -> list.map { it.encode() } },
        restore = { saved -> mutableStateListOf(*saved.map(Page::decode).toTypedArray()) },
    )) { mutableStateListOf() }
    val holder = rememberSaveableStateHolder()
    // Saved with the stack, so pages below the top keep their drafts across a rotation (only the top page re-reports).
    val drafts = rememberSaveable(saver = UnsavedDrafts.Saver) { UnsavedDrafts() }
    val navigator = remember(stack, holder, drafts) { Navigator(stack, selectTab, holder::removeState, drafts) }
    CompositionLocalProvider(LocalNavigator provides navigator) {
        always()
        val top = stack.lastOrNull()
        if (top == null) {
            // The tabs keep their saved state (selected tab, scroll) while a page covers them.
            holder.SaveableStateProvider("tabs") { tabs() }
        } else {
            BackHandler { navigator.back() }
            val pageKey = key(stack.size, top)
            val slot = remember(navigator, pageKey) { DraftSlot(navigator.drafts, pageKey) }
            CompositionLocalProvider(LocalDraftSlot provides slot) {
                holder.SaveableStateProvider(pageKey) { page(top) }
            }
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
                Text(stringResource(R.string.unsaved_discard_confirm), color = MaterialTheme.colorScheme.error)
            }
        },
        modifier = Modifier.testTag("mainTab.discard"),
    )
}
