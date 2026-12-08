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

/**
 * A page pushed over the tabs (iOS `NavigationStack` push / fullscreen cover). [route] names the page in
 * [PageRegistry]; [args] are plain strings (ids, day keys), so the stack survives rotation and process death.
 */
data class Page(val route: String, val args: Map<String, String> = emptyMap()) {
    fun arg(name: String): String? = args[name]

    /** One line: `route|k=v|k=v`. Values never hold `|` or `=` (they are ids and day keys). */
    fun encode(): String = (listOf(route) + args.map { (k, v) -> "$k=$v" }).joinToString("|")

    companion object {
        fun decode(text: String): Page {
            val parts = text.split("|")
            return Page(parts.first(), parts.drop(1).mapNotNull { p -> p.split("=", limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap())
        }
    }
}

/** Opens and closes pages. Screens get it from [LocalNavigator]. */
class Navigator internal constructor(
    private val stack: SnapshotStateList<Page>,
    /** Switches the bottom tab (iOS `selectedTab`); pages over it are closed first. */
    private val selectTab: (String) -> Unit,
) {
    val top: Page? get() = stack.lastOrNull()
    val depth: Int get() = stack.size

    fun open(page: Page) {
        stack.add(page)
    }

    fun open(route: String, vararg args: Pair<String, String?>) =
        open(Page(route, args.mapNotNull { (k, v) -> v?.let { k to it } }.toMap()))

    fun back() {
        if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
    }

    fun closeAll() = stack.clear()

    /** Shows a main tab by its [us.projectplanner.android.ui.tabs.MainTab] name, closing any pages. */
    fun showTab(name: String) {
        stack.clear()
        selectTab(name)
    }
}

val LocalNavigator = staticCompositionLocalOf<Navigator> { error("No navigator: wrap the screen in PageHost") }

/**
 * Draws [tabs] with the page stack over it. Back closes the top page. Each page keeps its saved state while pages
 * above it are open.
 */
@Composable
fun PageHost(selectTab: (String) -> Unit, tabs: @Composable () -> Unit, page: @Composable (Page) -> Unit) {
    val stack = rememberSaveable(saver = listSaver<SnapshotStateList<Page>, String>(
        save = { list -> list.map { it.encode() } },
        restore = { saved -> mutableStateListOf(*saved.map(Page::decode).toTypedArray()) },
    )) { mutableStateListOf() }
    val navigator = remember(stack) { Navigator(stack, selectTab) }
    val holder = rememberSaveableStateHolder()
    CompositionLocalProvider(LocalNavigator provides navigator) {
        val top = stack.lastOrNull()
        if (top == null) {
            // The tabs keep their saved state (selected tab, scroll) while a page covers them.
            holder.SaveableStateProvider("tabs") { tabs() }
        } else {
            BackHandler { navigator.back() }
            holder.SaveableStateProvider("${stack.size}:${top.encode()}") { page(top) }
        }
    }
}
