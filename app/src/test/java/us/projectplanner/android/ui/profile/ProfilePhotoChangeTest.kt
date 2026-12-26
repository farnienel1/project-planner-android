package us.projectplanner.android.ui.profile

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import us.projectplanner.android.R
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.PhotoOwner
import us.projectplanner.android.data.ProfilePhotoOutcome
import us.projectplanner.android.data.ProfilePhotoSaving
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PhotoRedraw
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackEvent
import us.projectplanner.android.ui.feedback.FeedbackHaptic
import us.projectplanner.android.ui.feedback.FeedbackPlaying
import java.io.File
import us.projectplanner.android.ui.nav.LeftPage

/**
 * A profile photo's change ([ProfilePhotoChange]): My Profile's (parity A18) and Edit user's (parity A56), with canned
 * rulebook answers and no real picture. What is stored: core/data `ProfilePhotoSaverTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfilePhotoChangeTest {
    private val none = JsonObject(emptyMap())
    private val session = Session("a1", "a@x.test", "org1", "Org", "Europe/London", "admin", none, none)
    private val tooLarge = "Profile photo is too large. It must be 2 MB or smaller."

    private class Engine(private val constants: Map<String, JsonElement>) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = RuleAnswer.NoAnswer(function)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> =
            calls.map { c -> constants[c.function]?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer(c.function) }
    }

    private val constants = mapOf<String, JsonElement>(
        "UPLOAD_ALLOWED_TYPES" to Json.parseToJsonElement("""{"profile_photo":{"maxBytes":2097152}}"""),
        "PROFILE_PHOTO_TOO_LARGE_MESSAGE" to JsonPrimitive(tooLarge),
        "PROFILE_PHOTO_PROCESS_FAILED_MESSAGE" to JsonPrimitive("Failed to process image"),
        "PROFILE_PHOTO_PHONE_REDRAW" to Json.parseToJsonElement(
            """{"maxLongEdge":2000,"targetBytes":900,"firstQuality":0.8,"lowerQualities":[0.5],"firstShrinkFactor":0.7,"shrinkFactor":0.6,"shrinkSteps":3,"minLongEdge":400}""",
        ),
        "OFFLINE_PENDING_SYNC_LABEL" to JsonPrimitive("Pending sync"),
    )

    /** Every photo sent (whose, and its bytes), and what each call answers. */
    private class Photos : ProfilePhotoSaving {
        var gate: ActionGate = ActionGate.Enabled
        var picked: ProfilePhotoOutcome? = null
        var outcome: ProfilePhotoOutcome = ProfilePhotoOutcome.Saved
        var hold: CompletableDeferred<Unit>? = null
        val sent = mutableListOf<Pair<String, String>>()
        val files = mutableListOf<File>()
        override suspend fun gate(): ActionGate = gate
        override suspend fun checkPicked(file: File): ProfilePhotoOutcome? = picked
        override suspend fun save(session: Session, jpeg: File, owner: PhotoOwner): ProfilePhotoOutcome {
            sent += owner.id to jpeg.readText()
            files += jpeg
            hold?.await()
            return outcome
        }
    }

    private class Spy : FeedbackPlaying {
        val played = mutableListOf<String>()
        override fun play(event: FeedbackEvent) { played += event.name }
        override fun playHaptic(haptic: FeedbackHaptic) { played += haptic.name }
        override fun soundsEnabled(): Boolean = false
    }

    private val photos = Photos()
    private val spy = Spy()
    private val before = Feedback.player

    @Before fun listen() { Feedback.player = spy }
    @After fun leave() { Feedback.player = before }

    private fun photo(): File = File.createTempFile("picked", ".jpg").apply { deleteOnExit(); writeText("a picked photo") }

    private fun TestScope.change(
        engine: Engine = Engine(constants),
        page: CoroutineScope = backgroundScope,
        fit: ProfilePhotoFit.Result = ProfilePhotoFit.Result.Fits("redrawn".toByteArray()),
        open: Boolean = true,
        owner: PhotoOwner? = PhotoOwner("o1", null, "Olly"),
        asked: MutableList<PhotoRedraw> = mutableListOf(),
        turn: Mutex = Mutex(),
    ) = ProfilePhotoChange(page, photos, sendScope = backgroundScope, files = StandardTestDispatcher(testScheduler), prepare = { _, _, numbers, _ -> asked += numbers; fit }, turn = turn) {
        if (open) PhotoTarget(session, engine) { owner } else null
    }

    /** 1.179.0 (P796): the rulebook's sentence is said where a failed upload is, as on the iPhone. A page with nobody on it sends nothing. */
    @Test fun aPhotoTheRulebookRefusesIsSaidInItsWords() = runTest {
        photos.outcome = ProfilePhotoOutcome.Refused("Change this in Sam's own company.")
        val change = change()
        change.send(photo())
        runCurrent()
        assertEquals(PhotoAlert.CouldNotUpload("Change this in Sam's own company."), change.ui.value.alert)
        photos.sent.clear()
        val nobody = change(owner = null)
        nobody.send(photo())
        runCurrent()
        assertEquals(PhotoAlert.RulesUnavailable, nobody.ui.value.alert)
        assertTrue(photos.sent.isEmpty())
    }

    @Test fun thePhotoChosenGoesToThePersonOnThePage() = runTest {
        val change = change()
        change.start()
        runCurrent()
        assertTrue(change.ui.value.choosing)
        change.closeChoice()
        val picked = photo()
        change.crop(picked)
        assertEquals(picked, change.ui.value.cropping)
        photos.hold = CompletableDeferred()
        change.cropped(PhotoSquare(0f, 0f, 1f))
        runCurrent()
        assertNull(change.ui.value.cropping)
        assertTrue("the spinner", change.ui.value.uploading)
        assertEquals(listOf("o1" to "redrawn"), photos.sent)
        // A second tap while one is being sent does nothing.
        change.start()
        runCurrent()
        assertFalse(change.ui.value.choosing)
        photos.hold!!.complete(Unit)
        runCurrent()
        assertEquals(ProfilePhotoUi(alert = PhotoAlert.Updated), change.ui.value)
        assertEquals(listOf("SUCCESS"), spy.played)
        assertFalse("the copies are let go", picked.exists() || photos.files.single().exists())
        change.dismissAlert()
        assertNull(change.ui.value.alert)
    }

    @Test fun whatWentWrongIsSaid() = runTest {
        suspend fun said(change: ProfilePhotoChange): PhotoAlert? {
            val file = photo()
            change.send(file)
            runCurrent()
            assertFalse(file.exists())
            return change.ui.value.alert
        }
        photos.outcome = ProfilePhotoOutcome.Failed("User does not have permission to access this object.")
        assertEquals(PhotoAlert.CouldNotUpload("User does not have permission to access this object."), said(change()))
        photos.outcome = ProfilePhotoOutcome.PendingSync
        assertEquals(PhotoAlert.Message("Pending sync"), said(change()))
        photos.sent.clear()
        assertEquals(PhotoAlert.CouldNotUpload(tooLarge), said(change(fit = ProfilePhotoFit.Result.TooLarge)))
        assertEquals(PhotoAlert.CouldNotUpload("Failed to process image"), said(change(fit = ProfilePhotoFit.Result.EncodeFailed)))
        // No answer from the rulebook: said, never guessed.
        assertEquals(PhotoAlert.RulesUnavailable, said(change(Engine(constants - "UPLOAD_ALLOWED_TYPES"))))
        photos.picked = ProfilePhotoOutcome.Refused("This photo is too large to prepare.")
        assertEquals(PhotoAlert.Message("This photo is too large to prepare."), said(change()))
        assertEquals("nothing of these was sent", emptyList<Any>(), photos.sent)
        assertFalse("SUCCESS" in spy.played)
    }

    /** P263: the redraw's numbers are the rulebook's; without them nothing is drawn or sent. */
    @Test fun noNumbersNoUpload() = runTest {
        val asked = mutableListOf<PhotoRedraw>()
        val silent = change(Engine(constants - "PROFILE_PHOTO_PHONE_REDRAW"), asked = asked)
        silent.send(photo())
        runCurrent()
        assertEquals(PhotoAlert.RulesUnavailable, silent.ui.value.alert)
        assertEquals(emptyList<Any>(), photos.sent + asked)
        val change = change(asked = asked)
        change.send(photo())
        runCurrent()
        assertEquals(PhotoAlert.Updated, change.ui.value.alert)
        assertEquals(listOf(PhotoRedraw(2000, 900, 0.8, listOf(0.5), 0.7, 0.6, 3, 400)), asked)
    }

    @Test fun offlineTheCameraSaysSoAndOpensNothing() = runTest {
        photos.gate = ActionGate.Disabled("ONLINE ONLY")
        val change = change()
        change.start()
        runCurrent()
        assertEquals(ProfilePhotoUi(alert = PhotoAlert.Message("ONLINE ONLY")), change.ui.value)
        photos.gate = ActionGate.RulesUnavailable
        change.start()
        runCurrent()
        assertEquals(PhotoAlert.RulesUnavailable, change.ui.value.alert)
    }

    /** The iPhone's upload carries on when the page is closed. */
    @Test fun anUploadGoesOnWhenThePageIsLeft() = runTest {
        val page = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        photos.hold = CompletableDeferred()
        val change = change(page = page)
        val picked = photo()
        change.send(picked)
        runCurrent()
        page.cancel()
        change.close()
        photos.hold!!.complete(Unit)
        runCurrent()
        assertEquals(PhotoAlert.Updated, change.ui.value.alert)
        assertFalse(picked.exists())
    }

    /** Known issue #1450 (1): sent in one company, another chosen in the next while the first is on its way: the last one stays. */
    @Test fun aNewerPhotoWaitsForTheOneOnItsWay() = runTest {
        val turn = Mutex()
        photos.hold = CompletableDeferred()
        val first = change(fit = ProfilePhotoFit.Result.Fits("first".toByteArray()), turn = turn)
        first.send(photo())
        runCurrent()
        val second = change(fit = ProfilePhotoFit.Result.Fits("second".toByteArray()), turn = turn)
        second.send(photo())
        runCurrent()
        assertEquals("only the first is on its way", listOf("first"), photos.sent.map { it.second })
        assertTrue("the spinner", second.ui.value.uploading)
        photos.hold!!.complete(Unit)
        runCurrent()
        assertEquals(listOf("first", "second"), photos.sent.map { it.second })
        assertEquals(listOf(PhotoAlert.Updated, PhotoAlert.Updated), listOf(first, second).map { it.ui.value.alert })
    }

    /** Known issue #1450 (2): Android closes the page behind another app, and brings it back with its square. */
    @Test fun aPhotoThePageKeepsOutlivesThePage() = runTest {
        val picked = photo()
        val change = change()
        change.crop(picked)
        val kept = change.filled()!!
        change.close()
        assertTrue(picked.exists())
        val back = change()
        back.reopen(kept)
        assertEquals(picked, back.ui.value.cropping)
        // Another chosen since was never handed to the page.
        val later = photo()
        back.crop(later)
        assertFalse(picked.exists())
        back.close()
        assertFalse(later.exists())
    }

    @Test fun aPhotoNotSentIsLetGo() = runTest {
        val cancelled = photo()
        val change = change()
        change.crop(cancelled)
        change.cancelCrop()
        assertFalse(cancelled.exists())
        assertNull(change.ui.value.cropping)
        val unread = photo()
        change.crop(unread)
        change.cancelCrop(unreadable = true)
        runCurrent()
        assertEquals(PhotoAlert.CouldNotUpload("Failed to process image"), change.ui.value.alert)
        val left = photo()
        change.crop(left)
        change.close()
        assertFalse(left.exists())
        val early = photo()
        change(open = false).send(early)
        runCurrent()
        assertFalse(early.exists())
        assertEquals(emptyList<Any>(), photos.sent)
    }

    /** The copy is this class's and not the page's: whatever becomes of the page meanwhile, its square opens. */
    @Test fun aLibraryPhotoGoesToItsSquareOnceItIsCopied() = runTest {
        val change = change()
        val copied = CompletableDeferred<File?>()
        change.libraryPhoto { copied.await() }
        runCurrent()
        assertEquals("on its way", ProfilePhotoUi(), change.ui.value)
        val picked = photo()
        copied.complete(picked)
        runCurrent()
        assertEquals(ProfilePhotoUi(cropping = picked), change.ui.value)
        change.cancelCrop()
        change.libraryPhoto { null }
        runCurrent()
        assertEquals(PhotoAlert.CouldNotUpload("Failed to process image"), change.ui.value.alert)
    }

    /** One taken or picked while another is copied is the one meant: the late one never takes its place. */
    @Test fun aLatePhotoDoesNotTakeThePlaceOfTheNextOne() = runTest {
        val change = change()
        val late = CompletableDeferred<File?>()
        change.libraryPhoto { late.await() }
        runCurrent()
        val taken = photo()
        change.crop(taken)
        late.complete(photo())
        runCurrent()
        assertEquals("the camera's stays", taken, change.ui.value.cropping)
        val slow = CompletableDeferred<File?>()
        change.libraryPhoto { slow.await() }
        runCurrent()
        val second = photo()
        change.libraryPhoto { second }
        slow.complete(photo())
        runCurrent()
        assertEquals("the last picked", second, change.ui.value.cropping)
        assertFalse("the one it replaces is let go", taken.exists())
    }

    /** Picked, and the page left before it was copied, or before its square was chosen: neither opens at the next visit. */
    @Test fun aPhotoOfAPageThatWasLeftDoesNotOpenAtTheNextVisit() = runTest {
        val change = change()
        val late = CompletableDeferred<File?>()
        change.libraryPhoto { late.await() }
        runCurrent()
        change.leave()
        late.complete(photo())
        runCurrent()
        assertEquals(ProfilePhotoUi(), change.ui.value)
        val taken = photo()
        change.crop(taken)
        change.leave()
        assertEquals(ProfilePhotoUi(), change.ui.value)
        assertFalse(taken.exists())
        // One picked at the next visit opens as ever.
        val next = photo()
        change.libraryPhoto { next }
        runCurrent()
        assertEquals(next, change.ui.value.cropping)
    }

    /** Known issue #810: Android closed the app over the square. */
    @Test fun thePhotoWhoseSquareWasBeingChosenComesBack() = runTest {
        val change = change()
        assertNull(change.filled())
        val taken = photo()
        change.crop(taken)
        val kept = change.filled()!!
        // The page is not open yet: only choosing the square needs it.
        val back = change(open = false)
        back.reopen(kept)
        assertEquals(taken, back.ui.value.cropping)
        val other = photo()
        val busy = change().apply { crop(other) }
        busy.reopen(kept)
        assertEquals("another photo stays", other, busy.ui.value.cropping)
        taken.delete()
        val gone = change()
        gone.reopen(kept)
        assertEquals("gone from the phone: said, with no square", ProfilePhotoUi(alert = PhotoAlert.Gone), gone.ui.value)
        busy.reopen(kept)
        assertEquals("nothing said over another photo", ProfilePhotoUi(cropping = other), busy.ui.value)
    }

    /** Known issue #1341: a photo sent, then Back, and only then the answer. One that is kept, or was never sent, says nothing. */
    @Test fun aPhotoNotSavedAfterThePageWasLeftIsSaidOverTheApp() = runTest {
        for ((late, said) in listOf(
            ProfilePhotoOutcome.Failed("permission-denied") to listOf(LateReason.Own(R.string.profile_photo_upload_failed, detail = "permission-denied")),
            ProfilePhotoOutcome.PendingSync to emptyList<LateReason>(),
            ProfilePhotoOutcome.Saved to emptyList(),
        )) {
            photos.outcome = late
            photos.hold = CompletableDeferred()
            val change = change()
            val page = LeftPage(this, change.failed, change.failed) { change.failedTold() }
            change.send(photo())
            runCurrent()
            page.leave()
            change.leave()
            assertTrue(page.said.isEmpty())
            photos.hold!!.complete(Unit)
            runCurrent()
            assertEquals(said, page.said)
            if (said.isNotEmpty()) assertNull("not a second time on the page", change.ui.value.alert)
        }
        photos.hold = null
        photos.outcome = ProfilePhotoOutcome.Failed("permission-denied")
        val change = change()
        val unread = LeftPage(this, change.failed, change.failed) { change.failedTold() }
        change.send(photo())
        runCurrent()
        assertTrue("the page's own while it is open", unread.said.isEmpty())
        unread.leave()
        assertEquals("left before its OK", 1, unread.said.size)
    }
}
