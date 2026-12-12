package us.projectplanner.android.ui.nav

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The open pages that hold an unsaved Settings draft (iOS `SettingsUnsavedDrafts`, `SettingsHubChrome.swift`). Each
 * page's "Unsaved changes" guard (`UnsavedLeaveGuard`) reports itself under its page's key while it is dirty. The
 * navigator reads [any] before it closes every page to show a tab ([Navigator.showTab]: a push tap, an inbox row or a
 * Home card that opens a tab), the Android twin of iOS `ContentView.selectTab` asking before it rebuilds the open tab
 * at its root, so an unsaved draft is never thrown away silently (known issue #48). A push tap that opens a page opens
 * it on top of the draft instead, with no question ([Navigator.openPush], Q134).
 *
 * A page below another keeps its entry (its draft is in its saved state); a page that is closed ([Navigator.back])
 * loses it. The dirty page keys are saved with the page stack ([Saver]), so a rotation, a theme change or a resize,
 * which composes only the top page again, never forgets a draft on a page below it. A restored key has no discard
 * until its page is shown again; its draft then goes with the page's visit, as for any page closed by a tab.
 * Screen state only: no rule and no write.
 */
class UnsavedDrafts(restored: Collection<String> = emptyList()) {
    private val open = LinkedHashMap<String, () -> Unit>().apply { restored.forEach { put(it, {}) } }

    /** The dirty page keys, for saved state. */
    fun keys(): List<String> = synchronized(open) { open.keys.toList() }

    /** Some open page has an unsaved draft. */
    val any: Boolean get() = synchronized(open) { open.isNotEmpty() }

    /**
     * The page [pageKey] is [dirty] or clean. [discard] throws its draft away when the pages are closed after "Discard"
     * (a draft kept in a view model that outlives the page); a draft kept with the page's saved state goes with it.
     */
    fun set(pageKey: String, dirty: Boolean, discard: () -> Unit = {}) {
        synchronized(open) {
            if (dirty) {
                open[pageKey] = discard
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
        val discards = synchronized(open) { open.values.toList().also { open.clear() } }
        discards.forEach { it() }
    }
}

/**
 * Where a page's "Unsaved changes" guard reports itself: the registry and the key of the page it is drawn in. Null
 * outside a [PageHost] (a screen drawn alone in a test, or a tab's root, which holds no draft).
 */
class DraftSlot(private val drafts: UnsavedDrafts, private val pageKey: String) {
    fun report(dirty: Boolean, discard: () -> Unit) {
        drafts.set(pageKey, dirty, discard)
    }
}

val LocalDraftSlot = staticCompositionLocalOf<DraftSlot?> { null }
