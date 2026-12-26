package us.projectplanner.android.ui.site

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.JobSaveOutcome
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.SiteMapUnplacedJob
import us.projectplanner.android.rulebook.MapPoint
import us.projectplanner.android.ui.nav.LeftPage

/** The site map's "Set pin": what its page shows while a pin is being saved and after (parity: iOS `OrgSitesMapView.savePin`). */
@OptIn(ExperimentalCoroutinesApi::class)
class SiteMapPinsTest {
    private val low = SiteMapUnplacedJob("j2", "projects", "P-2", "Low Road", "", "No address", lookupFailed = false, canSetPin = true)
    private val high = low.copy(id = "j3", jobNumber = "P-3")
    private val place = MapPoint(51.5, -0.1)

    @Test fun aSavedPinClosesItsPageAndARefusedOneSaysWhyOnIt() = runTest(UnconfinedTestDispatcher()) {
        val answers = ArrayDeque(listOf(JobSaveOutcome.Refused("This was deleted on another device."), JobSaveOutcome.Saved))
        val pins = SiteMapPins(backgroundScope) { _, _ -> answers.removeFirst() }
        pins.ask(low)
        pins.use(place)
        assertEquals(SiteMapPinState(SiteMapPinDraft(low, error = SiteMapPinError.Message("This was deleted on another device."))), pins.state.value)
        pins.use(place)
        assertEquals(SiteMapPinState(), pins.state.value)
    }

    /** The page closed while the pin was being saved: it carries on, a page opened since is left alone, a late refusal says so. */
    @Test fun closingWhileSavingLetsItCarryOnAndALateFailureStillSaysSo() = runTest(UnconfinedTestDispatcher()) {
        val sent = mutableListOf<String>()
        val slow = CompletableDeferred<JobSaveOutcome>()
        val pins = SiteMapPins(backgroundScope) { job, _ -> sent += job.id; slow.await() }
        pins.ask(low)
        pins.use(place)
        assertEquals(SiteMapPinState(SiteMapPinDraft(low, saving = true)), pins.state.value)
        pins.close()
        assertEquals(SiteMapPinState(), pins.state.value)
        pins.ask(high)
        slow.complete(JobSaveOutcome.Refused("This was deleted on another device."))
        assertEquals(SiteMapPinState(SiteMapPinDraft(high), SiteMapPinNotSaved(low, SiteMapPinError.Message("This was deleted on another device."))), pins.state.value)
        assertEquals(listOf("j2"), sent)
        pins.dismissNotSaved()
        assertEquals(SiteMapPinState(SiteMapPinDraft(high)), pins.state.value)
    }

    /** Known issue #1341: "Use this place", then Back off the map, and only then the answer. */
    @Test fun aPinNotSavedAfterThePageWasLeftIsSaidOverTheApp() = runTest(UnconfinedTestDispatcher()) {
        for ((late, said) in listOf(
            JobSaveOutcome.Refused("This was deleted on another device.") to LateReason.Words("This was deleted on another device.", "Low Road"),
            JobSaveOutcome.RulesUnavailable to LateReason.NoRules("Low Road"),
        )) {
            val slow = CompletableDeferred<JobSaveOutcome>()
            val pins = SiteMapPins(backgroundScope) { _, _ -> slow.await() }
            val page = LeftPage(this, pins.failed, pins.unread, pins::failedTold)
            pins.ask(low)
            pins.use(place)
            page.leave()
            pins.close()
            slow.complete(late)
            runCurrent()
            assertEquals(listOf<LateReason>(said), page.said)
            assertEquals("not a second time on the page", SiteMapPinState(), pins.state.value)
        }
        // Said on the pin's own page while that is open; a late one's alert, not read before Back, over the app.
        val answers = ArrayDeque(listOf(CompletableDeferred<JobSaveOutcome>(JobSaveOutcome.Refused("No.")), CompletableDeferred()))
        val pins = SiteMapPins(backgroundScope) { _, _ -> answers.first().await() }
        val page = LeftPage(this, pins.failed, pins.unread, pins::failedTold)
        pins.ask(low)
        pins.use(place)
        assertEquals(SiteMapPinError.Message("No."), pins.state.value.draft?.error)
        answers.removeFirst()
        pins.use(place)
        pins.close()
        answers.first().complete(JobSaveOutcome.Refused("Not now."))
        runCurrent()
        assertTrue(page.said.isEmpty())
        page.leave()
        assertEquals(listOf<LateReason>(LateReason.Words("Not now.", "Low Road")), page.said)
    }
}
