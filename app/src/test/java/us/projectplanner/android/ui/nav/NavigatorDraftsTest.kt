package us.projectplanner.android.ui.nav

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
        nav.showTab("Home", Page(Routes.WARNINGS))
        assertEquals(listOf(Page(Routes.WARNINGS)), stack)
        assertEquals(listOf("Home"), tabs)
        assertNull(nav.pendingTab)
    }

    @Test fun aDraftAsksFirstAndKeepEditingChangesNothing() {
        openProfileWithDraft()
        nav.showTab("Home", Page(Routes.WARNINGS))
        assertEquals("Home", nav.pendingTab?.name)
        assertEquals(1, stack.size)
        assertTrue(tabs.isEmpty())
        nav.keepEditing()
        assertNull(nav.pendingTab)
        assertEquals(1, stack.size)
        assertTrue(tabs.isEmpty())
        assertEquals(listOf(Page(Routes.HOME_PROFILE)), stack)
        assertTrue(nav.drafts.any)
    }

    @Test fun discardThrowsTheDraftAwayThenShowsTheTabAndItsPage() {
        var discarded = 0
        openProfileWithDraft { discarded++ }
        nav.showTab("Home", Page(Routes.WARNINGS))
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

    /**
     * Review B1: a rotation rebuilds the navigator from saved state and composes only the top page again. A draft on a
     * page below it must still be asked about (the saved keys), and Discard must work with no discard attached.
     */
    @Test fun aDraftBelowTheTopSurvivesANavigatorRebuild() {
        openProfileWithDraft()
        nav.open(Routes.SETTINGS)
        val saved = nav.drafts.keys()

        val rebuiltTabs = mutableListOf<String>()
        val rebuilt = Navigator(stack, selectTab = { rebuiltTabs += it }, forget = {}, drafts = UnsavedDrafts(saved))
        rebuilt.showTab("Home")
        assertEquals("Home", rebuilt.pendingTab?.name)
        assertEquals(2, stack.size)
        rebuilt.discardAndShowTab()
        assertTrue(stack.isEmpty())
        assertEquals(listOf("Home"), rebuiltTabs)
        assertFalse(rebuilt.drafts.any)
    }

    @Test fun aRestoredKeyTakesItsDiscardBackWhenThePageComposesAgain() {
        val key = openProfileWithDraft()
        val restored = UnsavedDrafts(listOf(key))
        var discarded = 0
        DraftSlot(restored, key).report(dirty = true) { discarded++ }
        restored.discardAll()
        assertEquals(1, discarded)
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

    /**
     * Q134 (recommended answer, owner to confirm): a push tap over an unsaved draft opens its page ON TOP, as iOS
     * presents a push destination over Home and leaves the tab holding the draft alone. No question, the draft keeps
     * its key, and Back returns to the draft page.
     */
    @Test fun aPushOverADraftOpensOnTopAndBackReturnsToTheDraft() {
        var discarded = 0
        val draftKey = openProfileWithDraft { discarded++ }
        nav.openPush(Page(Routes.WARNINGS))
        assertNull(nav.pendingTab)
        assertTrue(tabs.isEmpty())
        assertEquals(listOf(Page(Routes.HOME_PROFILE), Page(Routes.WARNINGS)), stack)
        assertEquals(listOf(draftKey), nav.drafts.keys())
        nav.back()
        assertEquals(listOf(Page(Routes.HOME_PROFILE)), stack)
        assertEquals(draftKey, key(nav.depth, nav.top!!))
        assertEquals(listOf(draftKey), nav.drafts.keys())
        assertEquals(0, discarded)
    }

    /**
     * Known issue #1554: the draft's save ends while the notice's page covers it. That page is not drawn, so nothing reports it
     * clean: it is asked. Nothing is left to ask about, and there is nothing to discard.
     */
    @Test fun aDraftSavedWhileANoticeCoversItIsNotAskedAbout() {
        var unsaved = true
        var discarded = 0
        nav.open(Routes.HOME_PROFILE)
        DraftSlot(nav.drafts, key(nav.depth, nav.top!!)).report(dirty = true, stillUnsaved = { unsaved }) { discarded++ }
        nav.openPush(Page(Routes.WARNINGS))
        assertTrue(nav.drafts.any)
        unsaved = false
        assertFalse(nav.drafts.any)
        nav.showTab("Projects")
        assertNull("no question", nav.pendingTab)
        assertEquals(listOf("Projects"), tabs)
        assertTrue(stack.isEmpty())
        assertEquals(0, discarded)
    }

    /** Known issue #1554, the next notice: a page with nothing unsaved any more is closed by it, as any other page. */
    @Test fun aNoticeClosesAPageWhoseDraftHasBeenSaved() {
        var unsaved = true
        nav.open(Routes.HOME_PROFILE)
        DraftSlot(nav.drafts, key(nav.depth, nav.top!!)).report(dirty = true, stillUnsaved = { unsaved }) {}
        nav.openPush(Page(Routes.WARNINGS))
        unsaved = false
        nav.openPush(Page(Routes.TIMESHEETS))
        assertEquals(listOf(Page(Routes.TIMESHEETS)), stack)
    }

    /**
     * Known issue #1552: a notice about tasks over a half-typed New task on the Tasks page. A page's view model is found by its
     * [Page.encode], so the second one is a page of its own: it would show the first one's form, and Cancel throw it away.
     */
    @Test fun aNoticesPageOverItsOwnDraftDoesNotShareIt() {
        nav.open(Routes.TASKS)
        val draft = nav.top!!
        val draftKey = key(nav.depth, draft)
        DraftSlot(nav.drafts, draftKey).report(dirty = true) {}
        nav.openPush(Page(Routes.TASKS))
        assertEquals(listOf(Routes.TASKS, Routes.TASKS), stack.map { it.route })
        assertNotEquals(draft.encode(), nav.top!!.encode())
        // The next notice replaces that page; Back finds the draft as it was.
        nav.openPush(Page(Routes.TASKS))
        assertEquals(2, stack.size)
        nav.back()
        assertEquals(draftKey, key(nav.depth, nav.top!!))
        // With nothing unsaved it is the one list, as ever.
        DraftSlot(nav.drafts, draftKey).report(dirty = false) {}
        nav.open(Routes.TASKS)
        assertEquals(draft.encode(), nav.top!!.encode())
    }

    /** Pages above the top draft page close first (as every page closes without a draft); the draft's page stays. */
    @Test fun aPushClosesOnlyThePagesAboveTheDraft() {
        val draftKey = openProfileWithDraft()
        nav.open(Routes.SETTINGS)
        nav.openPush(Page(Routes.TIMESHEETS))
        assertEquals(listOf(Page(Routes.HOME_PROFILE), Page(Routes.TIMESHEETS)), stack)
        assertEquals(listOf(draftKey), nav.drafts.keys())
        assertNull(nav.pendingTab)
    }

    @Test fun aPushWithNoDraftGoesHomeThenOpensThePage() {
        nav.open(Routes.SETTINGS)
        nav.openPush(Page(Routes.WARNINGS, mapOf("id" to "a")))
        assertEquals(listOf("Home"), tabs)
        assertEquals(listOf(Page(Routes.WARNINGS, mapOf("id" to "a"))), stack)
    }

    /** With a draft open, a push with no page changes nothing: the page on top stays on top. */
    @Test fun aPushWithNoPageChangesNothingWhileADraftIsOpen() {
        openProfileWithDraft()
        nav.open(Routes.SETTINGS)
        nav.openPush(null)
        assertEquals(listOf(Page(Routes.HOME_PROFILE), Page(Routes.SETTINGS)), stack)
        assertTrue(tabs.isEmpty())
        assertNull(nav.pendingTab)
    }

    @Test fun aPushWithNoPageAndNoDraftGoesHome() {
        nav.open(Routes.SETTINGS)
        nav.openPush(null)
        assertTrue(stack.isEmpty())
        assertEquals(listOf("Home"), tabs)
        assertNull(nav.pendingTab)
    }

    /**
     * Review of #103: a push that arrives while "Discard unsaved changes?" is showing opens on top and drops the
     * question, so a later Discard can never close the push's page with the rest.
     */
    @Test fun aPushWhileTheQuestionIsShowingDropsTheQuestion() {
        var discarded = 0
        val draftKey = openProfileWithDraft { discarded++ }
        nav.showTab("Projects")
        assertEquals("Projects", nav.pendingTab?.name)
        nav.openPush(Page(Routes.WARNINGS))
        assertNull(nav.pendingTab)
        nav.discardAndShowTab()
        assertEquals(listOf(Page(Routes.HOME_PROFILE), Page(Routes.WARNINGS)), stack)
        assertEquals(listOf(draftKey), nav.drafts.keys())
        assertTrue(tabs.isEmpty())
        assertEquals(0, discarded)
    }

    /** Q134's rotation half: the question and the push's tab behind it are saved with the stack and come back. */
    @Test fun theQuestionAndItsTabSurviveSavedState() {
        val request = Navigator.TabRequest("Projects", Page(Routes.JOB, mapOf("id" to "a|b=c", "kind" to "projects")))
        val saved = with(Navigator.TabRequest.Saver) { SaverScope { true }.save(request) }
        assertEquals(request, Navigator.TabRequest.Saver.restore(saved!!))
        val plain = Navigator.TabRequest("AnnualLeave")
        assertEquals(plain, Navigator.TabRequest.Saver.restore(with(Navigator.TabRequest.Saver) { SaverScope { true }.save(plain) }!!))
        assertNull(with(Navigator.TabRequest.Saver) { SaverScope { true }.save(null) })
    }

    @Test fun aRestoredQuestionStillShowsItsTabOnDiscard() {
        openProfileWithDraft()
        val asking = mutableStateOf<Navigator.TabRequest?>(Navigator.TabRequest("Projects"))
        val rebuilt = Navigator(stack, selectTab = { tabs += it }, forget = {}, drafts = UnsavedDrafts(nav.drafts.keys()), asking = asking)
        assertEquals("Projects", rebuilt.pendingTab?.name)
        rebuilt.discardAndShowTab()
        assertEquals(listOf("Projects"), tabs)
        assertTrue(stack.isEmpty())
    }
}
