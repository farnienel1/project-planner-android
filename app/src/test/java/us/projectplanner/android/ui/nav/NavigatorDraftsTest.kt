package us.projectplanner.android.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Known issue #48 (iOS `SettingsUnsavedDrafts` and `ContentView.selectTab`): a tab that closes every page asks first
 * while an open page holds an unsaved Settings draft, and never throws the draft away silently.
 */
class NavigatorDraftsTest {
    private val stack = mutableListOf<Page>()
    private val tabs = mutableListOf<String>()
    private val forgotten = mutableListOf<String>()
    private val nav = Navigator(stack, selectTab = { tabs += it }, forget = { forgotten += it })

    private fun openProfileWithDraft(onDiscard: () -> Unit = {}): String {
        nav.open(Routes.HOME_PROFILE)
        val key = key(nav.depth, nav.top!!)
        DraftSlot(nav.drafts, key).report(dirty = true, discard = onDiscard)
        return key
    }

    @Test fun withNoDraftATabClosesThePagesAtOnce() {
        nav.open(Routes.NOTIFICATIONS)
        var then = 0
        nav.showTab("Home") { then++ }
        assertTrue(stack.isEmpty())
        assertEquals(listOf("Home"), tabs)
        assertEquals(1, then)
        assertNull(nav.pendingTab)
    }

    @Test fun aDraftAsksFirstAndKeepEditingChangesNothing() {
        openProfileWithDraft()
        var then = 0
        nav.showTab("Home") { then++ }
        assertEquals("Home", nav.pendingTab?.name)
        assertEquals(1, stack.size)
        assertTrue(tabs.isEmpty())
        nav.keepEditing()
        assertNull(nav.pendingTab)
        assertEquals(1, stack.size)
        assertTrue(tabs.isEmpty())
        assertEquals(0, then)
        assertTrue(nav.drafts.any)
    }

    @Test fun discardThrowsTheDraftAwayThenShowsTheTabAndItsPage() {
        var discarded = 0
        openProfileWithDraft { discarded++ }
        nav.showTab("Home") { nav.open(Routes.WARNINGS) }
        nav.discardAndShowTab()
        assertEquals(1, discarded)
        assertFalse(nav.drafts.any)
        assertEquals(listOf("Home"), tabs)
        assertEquals(listOf(Page(Routes.WARNINGS)), stack)
        assertNull(nav.pendingTab)
    }

    @Test fun aDraftBelowAnotherPageStillCounts() {
        openProfileWithDraft()
        nav.open(Routes.SETTINGS)
        nav.showTab("Home")
        assertEquals("Home", nav.pendingTab?.name)
    }

    @Test fun aClosedPageOrACleanOneHasNoDraft() {
        val key = openProfileWithDraft()
        DraftSlot(nav.drafts, key).report(dirty = false) {}
        assertFalse(nav.drafts.any)
        DraftSlot(nav.drafts, key).report(dirty = true) {}
        nav.back()
        assertFalse(nav.drafts.any)
        assertEquals(listOf(key), forgotten)
    }
}
