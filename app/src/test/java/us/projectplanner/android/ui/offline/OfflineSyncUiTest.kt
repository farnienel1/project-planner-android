package us.projectplanner.android.ui.offline

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.R
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.OutboxOperation
import us.projectplanner.android.data.offline.QueuedBookingChange
import us.projectplanner.android.data.offline.RefusedReplay
import us.projectplanner.android.data.offline.SyncSummaryBooking
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.booking.PendingChangeUi
import us.projectplanner.android.ui.booking.pendingChange

/** The counts are iOS `OfflineOutboxStore.pendingCount` (every entry) and `failedCount` (a last error is set). */
class OfflineSyncUiTest {
    private fun change(id: String, error: String? = null, stuck: Boolean = false) =
        QueuedChange(id, "profile.own_fields", error, stuck)

    @Test fun everyQueuedChangeIsWaitingAndThoseWithAnErrorFailed() {
        val ui = OfflineSyncUi(changes = listOf(change("a"), change("b", "unavailable", stuck = true), change("c", "x")))
        assertEquals(3, ui.pendingCount)
        assertEquals(2, ui.failedCount)
    }

    /** The sync list and "Not synced" name a change alike (iOS `OfflineOutboxEntry.displayTitle`); one without a title has none to give. */
    @Test fun everyChangeAPersonQueuesOfTheirOwnHasATitle() {
        val titles = mapOf(
            "profile.own_fields" to R.string.sync_change_profile, "notifications.own_toggles" to R.string.sync_change_notifications,
            "annual_leave.request" to R.string.sync_change_annual_leave, "works.my_list" to R.string.sync_change_my_list, "anything.else" to null,
        )
        assertEquals(titles, titles.mapValues { ownChangeTitle(it.key) })
    }

    @Test fun theBannerShowsOfflineSendingOrWithSomethingQueued() {
        assertFalse(OfflineSyncUi().showsBanner)
        assertTrue(OfflineSyncUi(online = false).showsBanner)
        assertTrue(OfflineSyncUi(syncing = true).showsBanner)
        assertTrue(OfflineSyncUi(changes = listOf(change("a"))).showsBanner)
    }

    /** iOS: Undo delete on a queued booking delete, Undo replace on a queued Replace, nothing else. */
    @Test fun onlyABookingDeleteOrReplaceCanBeUndone() {
        assertTrue(QueuedChange("d", "booking.delete", null, false, OutboxOperation.BOOKING_DELETE, "bookings").undoable)
        assertTrue(QueuedChange("r", "booking.replace", null, false, OutboxOperation.BOOKING_REPLACE, "bookings").undoable)
        assertFalse(QueuedChange("e", "booking.edit", null, false, OutboxOperation.BOOKING_SAVE, "bookings").undoable)
        assertFalse(change("p").undoable)
    }

    /** The "Not synced" banner is its own row: it never turns the offline row on. */
    @Test fun theNotSyncedBannerIsSeparate() {
        assertFalse(OfflineSyncUi(notSyncedCount = 1, notSyncedBanner = "Some changes were not synced.").showsBanner)
    }

    /** A refused change waits for its title, and is told without one once the rulebook had none. Failed before: told at once, under "Couldn't load the rules". */
    @Test fun aRefusalWaitsForItsTitle() {
        val refusal = RefusedReplay(OutboxEntry("a", "profile.own_fields", "partialUpdate", "o", "u", "users/u", JsonObject(emptyMap()), 0L), "Deleted.", 0L)
        val ui = OfflineSyncUi(refused = listOf(refusal))
        assertNull("still on its way", ui.withRefusalTitle(null).refusalToTell)
        val titled = ui.withRefusalTitle(RefusalTitle("Change not saved"))
        assertEquals(refusal to "Change not saved", titled.refusalToTell to titled.refusedTitle)
        val silent = titled.withRefusalTitle(RefusalTitle(null))
        assertEquals("no answer: still told", refusal to null, silent.refusalToTell to silent.refusedTitle)
    }

    // MARK: - When each change was queued (iOS `displayDetail`)

    /** Answers `claimEvidencePhotoStampText` as the real rulebook does for this instant (fixture "London, winter"). */
    private class StampEngine(private val answers: Boolean = true) : RulebookEngine {
        val asked = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += function to args
            return if (answers) RuleAnswer.Value(JsonPrimitive("21 Dec 2026, 14:05")) else RuleAnswer.NoAnswer("no engine")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private val queuedAt = 1_797_861_900_000L // 21 Dec 2026, 14:05 UTC

    @Test fun aWaitingChangeSaysWhenItWasQueuedInTheOrganisationsZone() = runTest {
        val engine = StampEngine()
        val changes = engine.withQueuedTexts(listOf(change("a").copy(queuedAtMs = queuedAt)), "Europe/London")
        assertEquals("21 Dec 2026, 14:05", changes.single().detail)
        assertEquals("claimEvidencePhotoStampText" to JsonArray(listOf(JsonPrimitive(queuedAt), JsonPrimitive("Europe/London"))), engine.asked.single())
    }

    @Test fun aChangeThatFailedSaysWhyInstead() = runTest {
        val engine = StampEngine()
        val changes = engine.withQueuedTexts(
            listOf(change("f", "The server did not answer.").copy(queuedAtMs = queuedAt), change("a").copy(queuedAtMs = queuedAt)),
            "Europe/London",
        )
        assertEquals(listOf("The server did not answer.", "21 Dec 2026, 14:05"), changes.map { it.detail })
        assertEquals("only the change without an error is asked for", 1, engine.asked.size)
    }

    @Test fun withoutAnAnswerOrAnAccountThereIsNoLine() = runTest {
        val waiting = listOf(change("a").copy(queuedAtMs = queuedAt))
        assertNull(StampEngine(answers = false).withQueuedTexts(waiting, "Europe/London").single().detail)
        val engine = StampEngine()
        assertNull(engine.withQueuedTexts(waiting, null).single().detail)
        assertTrue("never the phone's zone", engine.asked.isEmpty())
    }

    // MARK: - "Last updated …" (known issue #970, RULEBOOK §2)

    @Test fun offlineSaysWhenTheServerLastAnsweredInTheOrganisationsZone() = runTest {
        val engine = StampEngine()
        assertEquals("21 Dec 2026, 14:05", engine.lastUpdatedText(online = false, at = queuedAt, timeZone = "Europe/London"))
        assertEquals(listOf("offlineLastUpdatedLabel" to JsonArray(listOf(JsonPrimitive("2026-12-21T14:05:00Z"), JsonPrimitive("Europe/London")))), engine.asked)
        assertNull("online there is no line, as on the iPhone", engine.lastUpdatedText(online = true, at = queuedAt, timeZone = "Europe/London"))
        assertNull("the server never answered on this phone", engine.lastUpdatedText(online = false, at = null, timeZone = "Europe/London"))
        assertEquals("neither is asked", 1, engine.asked.size)
        assertNull("no answer: no made-up words", StampEngine(answers = false).lastUpdatedText(online = false, at = queuedAt, timeZone = "Europe/London"))
    }

    // MARK: - Which booking a change is about (known issue #53)

    /** Answers `offlineSyncBookingText` with the day and place it was given. */
    private class BookingTextEngine : RulebookEngine {
        val asked = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += function
            val b = args[0].jsonObject
            return if (function != "offlineSyncBookingText") RuleAnswer.NoAnswer("other")
            else RuleAnswer.Value(JsonPrimitive(listOfNotNull(b["dayKey"], b["place"]).joinToString(" · ") { it.jsonPrimitive.content }))
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    @Test fun aQueuedBookingNamesItselfInTheRulebooksWords() = runTest {
        val engine = BookingTextEngine()
        val booking = change("b").copy(booking = SyncSummaryBooking(dayKey = "2026-11-24", place = "J-1042"))
        val changes = engine.withBookingTexts(listOf(booking, change("p"), change("empty").copy(booking = SyncSummaryBooking())))
        assertEquals(listOf("2026-11-24 · J-1042", null, null), changes.map { it.bookingText })
        assertEquals("a change without a booking is not asked for", 2, engine.asked.size)
    }

    @Test fun aPendingRowSaysWhatItsChangeWillDo() = runTest {
        val engine = BookingTextEngine()
        val booking = SyncSummaryBooking(dayKey = "2026-11-24", place = "J-1042")
        assertEquals(PendingChangeUi(QueuedBookingChange.Kind.EDIT, "2026-11-24 · J-1042"), engine.pendingChange(QueuedBookingChange(QueuedBookingChange.Kind.EDIT, booking)))
        assertEquals(PendingChangeUi(QueuedBookingChange.Kind.REPLACE, "2026-11-24 · J-1042"), engine.pendingChange(QueuedBookingChange(QueuedBookingChange.Kind.REPLACE, booking)))
        assertEquals(PendingChangeUi(QueuedBookingChange.Kind.DELETE), engine.pendingChange(QueuedBookingChange(QueuedBookingChange.Kind.DELETE, null)))
        // Queued without its booking, no words for it, or nothing queued: the mark alone, never a guess.
        assertNull(engine.pendingChange(QueuedBookingChange(QueuedBookingChange.Kind.EDIT, null)))
        assertNull(StampEngine(answers = false).pendingChange(QueuedBookingChange(QueuedBookingChange.Kind.EDIT, booking)))
        assertNull(engine.pendingChange(null))
    }

    /** "Not synced" was open when they signed out: the next person's app must not start on it. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun whatTheFormerPersonHadOpenGoesWithThem() = runTest {
        val opener = NotSyncedOpener()
        val person = MutableStateFlow<String?>(null)
        backgroundScope.launch { person.whenPersonGoes(opener::opened) }
        // Tapped on the notification before anybody is signed in: it waits for them.
        opener.request()
        runCurrent()
        assertTrue(opener.requested.value)
        person.value = "u1"
        runCurrent()
        assertTrue(opener.requested.value)
        person.value = null
        runCurrent()
        assertFalse(opener.requested.value)
        // Straight from one person to another, too.
        person.value = "u2"
        runCurrent()
        opener.request()
        person.value = "u3"
        runCurrent()
        assertFalse(opener.requested.value)
    }
}
