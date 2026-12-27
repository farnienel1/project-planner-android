package us.projectplanner.android.ui.nav

import us.projectplanner.android.ui.components.followServerAnswer
import us.projectplanner.android.data.write.ServerConfirmation
import kotlinx.coroutines.launch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.LateReason

/**
 * Known issues #815 and #817: a form listens while its page is open and no longer, and a list opened again starts as new
 * (search, filters, tab and sheets), as the iPhone's views do. The pages are the real [Navigator]'s.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenPagesTest {
    private val stack = mutableListOf<Page>()
    private val nav = Navigator(stack, selectTab = {}, forget = {})
    private val pages = OpenPages()

    private class Kept : StartsAgain {
        var starts = 0
        override fun startAgain() { starts++ }
    }

    /** A page's view model with an alert of its own. */
    private class Saves : SaysWhatFailed {
        val alert = MutableStateFlow<LateReason?>(null)
        override val failed = alert
        override fun failedTold() { alert.value = null }
    }

    /** What [PageHost] tells after each step. */
    private fun TestScope.step(change: () -> Unit) {
        change()
        pages.now(stack.toList())
        runCurrent()
    }

    private fun TestScope.watched(its: (Page) -> Boolean = { it == Page(Routes.WHOLESALERS) }): Kept =
        Kept().also { pages.startAgainAfter(it, backgroundScope, its); runCurrent() }

    @Test fun aPageIsOpenUntilItClosesAlsoUnderAnother() = runTest {
        step { nav.open(Routes.EDIT_USER, "id" to "o1") }
        val seen = mutableListOf<Boolean>()
        pages.isOpen(nav.top).onEach { seen += it }.launchIn(backgroundScope)
        runCurrent()
        step { nav.open(Routes.PERSON_QUALIFICATIONS, "id" to "o1") }
        step { nav.back() }
        assertEquals(listOf(true), seen)
        step { nav.back() }
        assertEquals(listOf(true, false), seen)
        step { nav.open(Routes.EDIT_USER, "id" to "o1") }
        assertEquals("the next visit is not this page", listOf(true, false), seen)
        assertTrue("a screen that is no page reads for as long as it lives", pages.isOpen(null).first())
    }

    @Test fun whileOpenSharesUntilThePageClosesAndKeepsTheLastAnswer() = runTest {
        val open = MutableStateFlow(true)
        val source = MutableStateFlow(1)
        val shared = source.stateIn(backgroundScope, whileOpen(open), 0)
        runCurrent()
        assertEquals("nobody has to be looking", 1, shared.value)
        assertEquals(1, source.subscriptionCount.value)
        open.value = false
        runCurrent()
        assertEquals(0, source.subscriptionCount.value)
        source.value = 2
        runCurrent()
        assertEquals("a save that is running still reads what the page last had", 1, shared.value)
        val always = source.stateIn(backgroundScope, whileOpen(flowOf(true)), 0)
        runCurrent()
        assertEquals(2, always.value)
    }

    @Test fun aListStartsAgainOnceItsPageHasClosed() = runTest {
        val list = watched()
        step { nav.open(Routes.WHOLESALERS) }
        step { nav.open(Routes.WHOLESALER, "id" to "w1") }
        step { nav.back() }
        assertEquals("a page above it keeps the search", 0, list.starts)
        step { nav.back() }
        assertEquals(1, list.starts)
        step { nav.open(Routes.WHOLESALERS) }
        assertEquals("once per visit", 1, list.starts)
        step { nav.back() }
        assertEquals(2, list.starts)
    }

    /** A notification tap closes every page, covered or not, and may open the same one in the same step. */
    @Test fun aNotificationTapThatClosesItOrOpensItAgainStartsItAgain() = runTest {
        val list = watched()
        step { nav.open(Routes.WHOLESALERS); nav.open(Routes.WHOLESALER, "id" to "w1") }
        step { nav.openPush(Page(Routes.WARNINGS)) }
        assertEquals("closed while covered", 1, list.starts)
        step { nav.openPush(Page(Routes.WHOLESALERS)) }
        step { nav.openPush(Page(Routes.WHOLESALERS)) }
        assertEquals("closed and opened in one step", 2, list.starts)
    }

    @Test fun theSamePageOpenedOverItselfIsNoNewStart() = runTest {
        val list = watched()
        step { nav.open(Routes.WHOLESALERS) }
        step { nav.open(Routes.WARNINGS) }
        step { stack.add(Page(Routes.WHOLESALERS).opened()) }
        step { nav.back() }
        assertEquals(0, list.starts)
        step { nav.back() }
        step { nav.back() }
        assertEquals(1, list.starts)
    }

    /** A job's Tasks: the list chosen belongs to the job's page (iOS `ProjectDetailView`). */
    @Test fun aListThatBelongsToTwoPagesWaitsForBoth() = runTest {
        val list = watched { it.route == Routes.JOB || it.route == Routes.JOB_TASKS }
        step { nav.open(Routes.JOB, "id" to "j1") }
        step { nav.open(Routes.JOB_TASKS, "id" to "j1") }
        step { nav.back() }
        assertEquals(0, list.starts)
        step { nav.back() }
        assertEquals(1, list.starts)
    }

    /** A save goes on after Back: its refusal is the page's to say while that is open, else the app's, once. */
    @Test fun whatFailsOnceThePageHasClosedIsSaidOverTheApp() = runTest {
        val page = Page(Routes.DEADLINES, mapOf("id" to "j1"))
        val refused = LateReason.Words("You don't have permission")
        val model = Saves()
        val said = mutableListOf<LateReason>()
        step { nav.open(Routes.DEADLINES, "id" to "j1") }
        repeat(2) { pages.sayWhatFailed(model, backgroundScope, page) { why -> said += why } }
        step { nav.open(Routes.DEADLINE, "id" to "j1") }
        step { model.alert.value = refused }
        assertTrue("open, also under another page: it says it itself", said.isEmpty())
        assertEquals(refused, model.alert.value)
        step { nav.back() }
        step { nav.back() }
        assertTrue("already said by the page", said.isEmpty())
        model.alert.value = null
        runCurrent()
        step { model.alert.value = refused }
        assertEquals("once, however often the page was opened", listOf<LateReason>(refused), said)
        assertNull("and not again on the page", model.alert.value)
        step { model.alert.value = refused }
        assertEquals("the next one too", 2, said.size)
    }

    /** A line that stays on its page, under a later failure (My Profile's number, then the photo): said by the page, so not over the app. */
    @Test fun aLineTheLeftPageStillHasIsNotSaidAgainAfterALaterFailure() = runTest {
        val profile = Profile()
        val said = mutableListOf<LateReason>()
        step { nav.open(Routes.MY_PROFILE) }
        pages.sayWhatFailed(profile, backgroundScope, Page(Routes.MY_PROFILE)) { said += it }
        step { profile.line.value = mobile }
        step { nav.back() }
        step { profile.photo.value = photo }
        assertEquals(listOf<LateReason>(photo), said)
        assertEquals("the page's line stays on it", mobile, profile.failed.first())
    }

    /** The photo failed on the page too and was read; sent again, and the page left: the same words are a new failure. */
    @Test fun theSameFailureAgainIsSaidThoughAnEarlierLineStillStands() = runTest {
        val profile = Profile()
        val said = mutableListOf<LateReason>()
        step { nav.open(Routes.MY_PROFILE) }
        pages.sayWhatFailed(profile, backgroundScope, Page(Routes.MY_PROFILE)) { said += it }
        step { profile.line.value = mobile }
        step { profile.photo.value = photo }
        step { profile.photo.value = null }
        step { nav.back() }
        assertTrue(said.isEmpty())
        step { profile.photo.value = photo }
        assertEquals(listOf<LateReason>(photo), said)
    }

    private val mobile = LateReason.Words("Mobile number not saved")
    private val photo = LateReason.Words("Upload failed")

    /** A page with an alert ([photo]) over a line that stays ([line]). */
    private class Profile : SaysWhatFailed {
        val photo = MutableStateFlow<LateReason?>(null)
        val line = MutableStateFlow<LateReason?>(null)
        override val failed = combine(photo, line) { alert, stays -> alert ?: stays }
        override fun failedTold() { if (photo.value != null) photo.value = null else line.value = null }
    }

    /** #1341: the person's access changed while the page was saving. Its model has gone; the save goes on, and its refusal is said over the app. */
    @Test fun whatFailsOnceItsModelHasGoneIsSaidOverTheApp() = runTest {
        val pages = OpenPages(afterwards = backgroundScope)
        val page = Page(Routes.DEADLINES, mapOf("id" to "j1")).also { pages.now(listOf(it)) }
        val refused = LateReason.Words("You don't have permission")
        val model = Profile()
        val session = CoroutineScope(coroutineContext + Job())
        val said = mutableListOf<LateReason>()
        pages.sayWhatFailed(model, session, page) { said += it }
        runCurrent()
        model.line.value = mobile
        runCurrent()
        session.cancel()
        runCurrent()
        assertTrue("the line was on the page", said.isEmpty())
        model.photo.value = refused
        runCurrent()
        assertEquals(listOf<LateReason>(refused), said)
        advanceTimeBy(6 * 60_000L)
        model.photo.value = photo
        runCurrent()
        assertEquals("not listened to for ever", 1, said.size)
    }

    /**
     * #1341: the save has waited 15 seconds for the server as the person's access changes: its model has gone, and it is refused
     * after that, while its note was still amber or once it had turned red.
     */
    @Test fun aSaveStillWaitingForTheServerAsItsModelGoesIsToldOnceItIsRefused() = runTest {
        for (waited in listOf(10_000L, 60 * 60_000L)) {
            val pages = OpenPages(afterwards = backgroundScope)
            val page = Page(Routes.WHOLESALERS).also { pages.now(listOf(it)) }
            val refused = LateReason.Words("You don't have permission", "Bolt Trade")
            val server = CompletableDeferred<LateReason?>()
            val model = Profile()
            val session = CoroutineScope(coroutineContext + Job())
            val said = mutableListOf<LateReason>()
            var red = 0
            pages.sayWhatFailed(model, session, page) { said += it }
            session.launch { model.photo.value = followServerAnswer(ServerConfirmation { server.await() }) { red++ } }
            runCurrent()
            session.cancel()
            runCurrent()
            assertTrue(said.isEmpty())
            model.line.value = mobile
            runCurrent()
            assertEquals("another failure does not wait for it", listOf<LateReason>(mobile), said)
            advanceTimeBy(waited)
            assertEquals("no page is left to turn red", 0, red)
            server.complete(refused)
            runCurrent()
            assertEquals("after $waited", listOf(mobile, refused), said)
            assertNull("once", model.photo.value)
            advanceTimeBy(6 * 60_000L)
            model.photo.value = photo
            runCurrent()
            assertEquals("not listened to for ever", 2, said.size)
        }
    }

    /** A catalogue upload's result is the app's: the page's next model says it, so the one that went does not take it. */
    @Test fun whatTheAppKeepsIsLeftForThePagesNextModel() = runTest {
        val pages = OpenPages(afterwards = backgroundScope)
        val page = Page(Routes.WARNINGS).also { pages.now(listOf(it)) }
        val stopped = MutableStateFlow<LateReason?>(null)
        val model = object : SaysWhatFailed {
            override val failed = stopped
            override val unread = stopped
            override val keptByTheApp get() = true
            override fun failedTold() { stopped.value = null }
        }
        val session = CoroutineScope(coroutineContext + Job())
        val said = mutableListOf<LateReason>()
        pages.sayWhatFailed(model, session, page) { said += it }
        runCurrent()
        session.cancel()
        stopped.value = photo
        runCurrent()
        assertTrue(said.isEmpty())
        assertEquals("still there", photo, stopped.value)
    }

    /** The same with an alert still up: nobody has read it, and the page's new model does not have it. */
    @Test fun anAlertStillUpWhenItsModelGoesIsSaidOverTheApp() = runTest {
        val pages = OpenPages(afterwards = backgroundScope)
        val page = Page(Routes.WARNINGS).also { pages.now(listOf(it)) }
        val alerts = MutableStateFlow<LateReason?>(null)
        val model = object : SaysWhatFailed {
            override val failed = alerts
            override val unread = alerts
            override fun failedTold() { alerts.value = null }
        }
        val session = CoroutineScope(coroutineContext + Job())
        val said = mutableListOf<LateReason>()
        pages.sayWhatFailed(model, session, page) { said += it }
        runCurrent()
        alerts.value = photo
        runCurrent()
        session.cancel()
        runCurrent()
        assertEquals(listOf<LateReason>(photo), said)
        assertNull(alerts.value)
    }

    /** An alert that stays until its OK: a notification opened over it closes its page, and it was read by nobody. */
    @Test fun anAlertLeftUnreadWhenItsPageClosesIsSaidOverTheApp() = runTest {
        val page = Page(Routes.WARNINGS)
        val refused = LateReason.Words("You don't have permission")
        val alerts = MutableStateFlow<LateReason?>(null)
        val model = object : SaysWhatFailed {
            override val failed = alerts
            override val unread = alerts
            override fun failedTold() { alerts.value = null }
        }
        val said = mutableListOf<LateReason>()
        step { nav.open(Routes.WARNINGS) }
        pages.sayWhatFailed(model, backgroundScope, page) { said += it }
        step { alerts.value = refused }
        step { nav.open(Routes.DEADLINES) }
        assertTrue("covered: still its page's to say", said.isEmpty())
        step { alerts.value = null }
        step { nav.back() }
        step { nav.back() }
        assertTrue("read, so not said again", said.isEmpty())
        step { nav.open(Routes.WARNINGS) }
        step { alerts.value = refused }
        step { nav.back() }
        assertEquals(listOf<LateReason>(refused), said)
        assertNull("and not again on the page", alerts.value)
    }

    /** One alert over another, whichever came first: the page closes over both, and each is said once. */
    @Test fun twoAlertsLeftUnreadAreEachSaidOnce() = runTest {
        val below = LateReason.Words("The email did not go")
        for (underFirst in listOf(true, false)) {
            val page = Page(Routes.WARNINGS)
            val open = OpenPages().apply { now(listOf(page)) }
            val top = MutableStateFlow<LateReason?>(null)
            val under = MutableStateFlow<LateReason?>(null)
            val model = object : SaysWhatFailed {
                override val failed = combine(top, under) { a, b -> a ?: b }
                override val unread = failed
                override fun failedTold() { if (top.value != null) top.value = null else under.value = null }
            }
            val said = mutableListOf<LateReason>()
            open.sayWhatFailed(model, backgroundScope, page) { said += it }
            runCurrent()
            for (up in if (underFirst) listOf(under to below, top to photo) else listOf(top to photo, under to below)) {
                up.first.value = up.second
                runCurrent()
            }
            assertTrue(said.isEmpty())
            open.now(emptyList())
            runCurrent()
            assertEquals("the one below came first: $underFirst", listOf<LateReason>(photo, below), said)
            assertNull(top.value ?: under.value)
        }
    }

    @Test fun aModelIsWatchedOnce() = runTest {
        val list = watched()
        pages.startAgainAfter(list, backgroundScope) { it == Page(Routes.WHOLESALERS) }
        step { nav.open(Routes.WHOLESALERS) }
        step { nav.back() }
        assertEquals(1, list.starts)
    }

    @Test fun aTabsListStartsAgainOnEachNewVisitOfTheTab() {
        val list = Kept()
        pages.tabVisit(list, "1")
        pages.tabVisit(list, "1")
        assertEquals("the first visit, and a turn of the phone", 0, list.starts)
        pages.tabVisit(list, "2")
        assertEquals(1, list.starts)
    }

    @Test fun eachVisitHasItsOwnScreenStateAndASavedStackKeepsIt() {
        nav.openPush(Page(Routes.WHOLESALERS))
        val first = nav.top!!
        val again = Page.restored(first.saved())
        assertEquals(first, again)
        assertEquals("a turn of the phone keeps it", key(1, first), key(1, again))
        nav.openPush(Page(Routes.WHOLESALERS))
        assertEquals("the same list, so the same view model", first.encode(), nav.top!!.encode())
        assertNotEquals("opened again in one step: nothing scrolled or typed", key(1, first), key(1, nav.top!!))
        val form = Page(Routes.TASK, mapOf("id" to "t|1=2")).opened()
        assertEquals(form, Page.restored(form.saved()))
        assertEquals(form.visit, form.arg(VISIT))
    }
}
