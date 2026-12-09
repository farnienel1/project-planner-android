package us.projectplanner.android.ui.nav

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.snapshots.SnapshotStateList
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
    private val stack: SnapshotStateList<Page>,
    /** Switches the bottom tab (iOS `selectedTab`); pages over it are closed first. */
    private val selectTab: (String) -> Unit,
    /** Forgets a closed page's saved state, so opening it again starts fresh. */
    private val forget: (String) -> Unit,
) {
    val top: Page? get() = stack.lastOrNull()
    val depth: Int get() = stack.size

    fun open(page: Page) {
        stack.add(page)
    }

    fun open(route: String, vararg args: Pair<String, String?>) =
        open(Page(route, args.mapNotNull { (k, v) -> v?.let { k to it } }.toMap()))

    fun back() {
        if (stack.isNotEmpty()) {
            forget(key(stack.size, stack.last()))
            stack.removeAt(stack.lastIndex)
        }
    }

    fun closeAll() {
        while (stack.isNotEmpty()) back()
    }

    /** Shows a main tab by its [us.projectplanner.android.ui.tabs.MainTab] name, closing any pages. */
    fun showTab(name: String) {
        closeAll()
        selectTab(name)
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
    val navigator = remember(stack, holder) { Navigator(stack, selectTab, holder::removeState) }
    CompositionLocalProvider(LocalNavigator provides navigator) {
        always()
        val top = stack.lastOrNull()
        if (top == null) {
            // The tabs keep their saved state (selected tab, scroll) while a page covers them.
            holder.SaveableStateProvider("tabs") { tabs() }
        } else {
            BackHandler { navigator.back() }
            holder.SaveableStateProvider(key(stack.size, top)) { page(top) }
        }
    }
}
