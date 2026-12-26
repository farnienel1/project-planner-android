package us.projectplanner.android.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The open pages that hold an unsaved draft (iOS `SettingsUnsavedDrafts`, `SettingsHubChrome.swift`, which has the Settings
 * pages only): each page whose own Cancel or Back asks before a draft is thrown away reports itself under its page's key,
 * the Settings pages by their "Unsaved changes" guard (`UnsavedLeaveGuard`), the others with [ReportUnsaved]. The
 * navigator reads [any] before it closes every page to show a tab ([Navigator.showTab]: a push tap, an inbox row or a
 * Home card that opens a tab), the Android twin of iOS `ContentView.selectTab` asking before it rebuilds the open tab
 * at its root, so an unsaved draft is never thrown away silently (known issue #48). A push tap that opens a page opens
 * it on top of the draft instead, with no question ([Navigator.openPush], Q134).
 *
 * A page below another keeps its entry (its draft is in its saved state), and is asked each time whether it still holds
 * one: a save that ends while a notice's page covers it leaves nothing to ask about (known issue #1554). A page that is
 * closed ([Navigator.back]) loses its entry. The dirty page keys are saved with the page stack ([Saver]), so a rotation,
 * a theme change or a resize, which composes only the top page again, never forgets a draft on a page below it. A
 * restored key has no discard until its page is shown again, and counts as unsaved until then; its draft goes with the
 * page's visit, as for any page closed by a tab.
 * Screen state only: no rule and no write.
 */
class UnsavedDrafts(restored: Collection<String> = emptyList()) {
    private class Draft(val stillUnsaved: () -> Boolean = { true }, val discard: () -> Unit = {})

    private val open = LinkedHashMap<String, Draft>().apply { restored.forEach { put(it, Draft()) } }

    /** The dirty page keys, for saved state. */
    fun keys(): List<String> = synchronized(open) { open.filterValues { it.stillUnsaved() }.keys.toList() }

    /** Some open page has an unsaved draft. */
    val any: Boolean get() = keys().isNotEmpty()

    /**
     * The page [pageKey] is [dirty] or clean as it is drawn. [stillUnsaved] says it again later, while another page covers it
     * and it is not drawn. [discard] throws its draft away when the pages are closed after "Discard"
     * (a draft kept in a view model that outlives the page); a draft kept with the page's saved state goes with it.
     */
    fun set(pageKey: String, dirty: Boolean, stillUnsaved: () -> Boolean = { true }, discard: () -> Unit = {}) {
        synchronized(open) {
            if (dirty) {
                open[pageKey] = Draft(stillUnsaved, discard)
            } else {
                open.remove(pageKey)
            }
            Unit
        }
    }

    /** The page [pageKey] was closed. */
    fun forget(pageKey: String) {
        synchronized(open) { open.remove(pageKey) }
    }

    companion object {
        /** Saves the dirty page keys with the stack (`rememberSaveable`); the discards re-attach as pages compose. */
        val Saver: Saver<UnsavedDrafts, Any> = listSaver(save = { it.keys() }, restore = { UnsavedDrafts(it) })
    }

    /** "Discard": every open draft is thrown away and forgotten. */
    fun discardAll() {
        val drafts = synchronized(open) { open.values.filter { it.stillUnsaved() }.also { open.clear() } }
        drafts.forEach { it.discard() }
    }
}

/**
 * Where a page's "Unsaved changes" guard reports itself: the registry and the key of the page it is drawn in. Null
 * outside a [PageHost] (a screen drawn alone in a test, or a tab's root, which holds no draft).
 */
class DraftSlot(private val drafts: UnsavedDrafts, private val pageKey: String) {
    fun report(dirty: Boolean, stillUnsaved: () -> Boolean = { true }, discard: () -> Unit) {
        drafts.set(pageKey, dirty, stillUnsaved, discard)
    }
}

val LocalDraftSlot = staticCompositionLocalOf<DraftSlot?> { null }

/**
 * Reports this page's form to the navigator ([UnsavedDrafts]): for a page whose own Cancel or Back asks before what is filled
 * in is thrown away. A tapped notice then opens on top of it, and Back returns to it; a tab asks first. [unsaved] is asked
 * when a notice or a tab comes, so it is about the form as it is then. Drawn for as long as the page is, its form open or not.
 * [onDiscard]: "Discard".
 */
@Composable
fun ReportUnsaved(unsaved: () -> Boolean, onDiscard: () -> Unit = {}) {
    val slot = LocalDraftSlot.current
    val still by rememberUpdatedState(unsaved)
    val discard by rememberUpdatedState(onDiscard)
    SideEffect { slot?.report(dirty = true, stillUnsaved = { still() }) { discard() } }
}
