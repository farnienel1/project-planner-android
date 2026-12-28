package us.projectplanner.android.data.offline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.ChangedBooking
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.CreateGuard
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.rulebook.ServerCopy
import us.projectplanner.android.rulebook.ServerCopyState
import us.projectplanner.android.rulebook.SyncWriteTrigger

/**
 * Booking items replayed through the rulebook's decisions (RULEBOOK §2 "Offline delete", "Offline Replace", "Not
 * synced"), with canned answers (BookingFakes.kt) and a fake transactional sink. The real rulebook runs the same paths
 * on the emulator (core/data androidTest BookingReplayEngineTest).
 */
class BookingReplayTest {
    private val engine = CannedEngine(cannedBookingRules)
    private val sink = FakeSink()
    private val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
    private val results = OfflineSyncResultStore(engine, MemoryOutboxFile(), Dispatchers.Unconfined)
    private val notified = mutableListOf<Pair<String, String>>()
    private var notificationsOn = true

    /** [guard]: the app's [CreateGuard.App] unless a test lets creates through to see the write itself. */
    private fun TestScope.replayer(guard: CreateGuard = CreateGuard.App) = OutboxReplayer(
        store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000, createGuard = guard), engine, backgroundScope,
        results = results,
        notifier = SyncResultNotifier { title, body -> notified += title to body; notificationsOn },
        reopened = { reopened += it },
    ) { 42L }

    /** Each booking change a replay told the overtime reopen notice of (RULEBOOK §25). */
    private val reopened = mutableListOf<ChangedBooking>()

    private val before = JsonObject(mapOf("timeSlot" to JsonPrimitive("FULL DAY"), "notes" to JsonPrimitive("Gate 2"), "otMultiplierOverride" to JsonPrimitive(1.5)))

    /** A queued edit with the copy it was made on ([before]). */
    private fun editWithCopy(id: String) = saveEntry(savePayload(remove = listOf("otMultiplierOverride")).copy(previous = before), id = id)

    /** What that edit tells once the server has it: one change, named by its queue entry. */
    private fun told(id: String) = ChangedBooking(
        "o1", "u1", "bookings", "b1", before,
        JsonObject(mapOf("timeSlot" to JsonPrimitive("AM"), "notes" to JsonPrimitive("Gate 2"))),
        "Europe/London", changeId = id, trigger = SyncWriteTrigger.OFFLINE_REPLAY,
    )

    private val allowAll = CreateGuard { true }

    /**
     * A guard that holds new manager schedule bookings back, as the app's own did until rulebook 1.124.0 (web P52). The
     * "waits for an app update" path still exists for any guard that holds a collection; these tests keep it covered.
     */
    private val holdingManagerBookings = object : CreateGuard {
        override fun allows(path: String) = CreateGuard.App.allows(path)
        override fun allowsCreateDocument(path: String) = CreateGuard.organizationCollection(path) != "managerSiteBookings"
    }

    // MARK: - Delete

    @Test fun anUnchangedBookingIsDeletedWithItsTombstoneInOneTransaction() = runTest {
        sink.docs["organizations/o1/bookings/b1"] = storedBooking("fp1")
        store.enqueueBookingDelete(deleteEntry())
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        val writes = sink.committed.single()
        assertEquals("organizations/o1/bookings/b1" to null, writes[0])
        val (path, fields) = writes[1]
        assertEquals("organizations/o1/deletedBookings/b1", path)
        // The tombstone: the rulebook's fields and the server `deletedAt`, never write metadata (RULEBOOK §2).
        assertEquals(
            mapOf("bookingId" to "b1", "collection" to "bookings", "deletedBy" to "u1", "deletedFrom" to "android", "deletedAt" to "SERVER_TIME"),
            fields,
        )
        assertTrue(store.entries.value.isEmpty())
        assertTrue(results.records.value.isEmpty())
    }

    @Test fun aBookingAlreadyGoneLeavesTheQueueWithNothingWritten() = runTest {
        store.enqueueBookingDelete(deleteEntry())
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertEquals(listOf(emptyList<Pair<String, Map<String, Any?>?>>()), sink.committed)
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun aBookingChangedElsewhereIsNotDeletedAndIsRecordedForNotSynced() = runTest {
        sink.docs["organizations/o1/bookings/b1"] = storedBooking("fp-other")
        val entry = deleteEntry(id = "d-changed")
        store.enqueueBookingDelete(entry)
        val r = replayer()
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertTrue(sink.committed.single().isEmpty())
        assertTrue(reopened.isEmpty())
        assertEquals("Changed on another device — not deleted", r.refused.value.single().message)
        val record = results.records.value.single()
        assertEquals("d-changed", record.id)
        assertEquals("delete", record.kind)
        assertEquals("changed", record.reason)
        assertTrue(record.liveRead)
        assertEquals("2026-11-24", record.attempted?.dayKey)
        assertEquals(42L, record.atMs)
        assertTrue(store.entries.value.isEmpty())
        // One local notification, the rulebook's words.
        assertEquals("Some changes were not synced" to "1 change from this phone was not saved. Tap to see what happened.", notified.single())
        assertFalse(results.showsBanner.value)
    }

    @Test fun withNotificationsOffTheBannerShowsInstead() = runTest {
        notificationsOn = false
        sink.docs["organizations/o1/bookings/b1"] = storedBooking("fp-other")
        store.enqueueBookingDelete(deleteEntry())
        replayer().replay("u1")
        assertTrue(results.showsBanner.value)
        assertTrue(results.records.value.single().announced)
    }

    @Test fun aPermissionRefusalOfABookingStillThereIsFinalAndRecorded() = runTest {
        sink.docs["organizations/o1/bookings/b1"] = storedBooking("fp1")
        sink.transactionErrors += Refusal("permission-denied")
        store.enqueueBookingDelete(deleteEntry())
        val r = replayer()
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertEquals(
            "Not deleted — you can no longer delete this booking, so it is back on the schedule",
            r.refused.value.single().message,
        )
        assertEquals("permission", results.records.value.single().reason)
        // The booking stays: nothing was committed by the refused transaction; the fresh read wrote nothing.
        assertTrue("organizations/o1/bookings/b1" in sink.docs)
    }

    @Test fun aPermissionRefusalOfABookingNowGoneIsDone() = runTest {
        sink.docs["organizations/o1/bookings/b1"] = storedBooking("fp1")
        sink.transactionErrors += Refusal("permission-denied")
        // Another device deletes it between the refused try and the fresh read (the second transaction).
        sink.beforeTransaction = { run -> if (run == 2) sink.docs.remove("organizations/o1/bookings/b1") }
        store.enqueueBookingDelete(deleteEntry())
        val r = replayer()
        assertEquals(ReplayReport(1, 0, 0), r.replay("u1"))
        assertEquals(2, sink.transactionRuns)
        assertTrue(results.records.value.isEmpty())
        assertTrue(r.refused.value.isEmpty())
    }

    /** iOS `replayDelete`: only a fresh read that shows the booking gone resolves it; a failed read is refused. */
    @Test fun aPermissionRefusalWhoseFreshReadFailsIsRefusedAndRecorded() = runTest {
        sink.docs["organizations/o1/bookings/b1"] = storedBooking("fp1")
        sink.transactionErrors += Refusal("permission-denied")
        sink.transactionErrors += Refusal("unavailable")
        store.enqueueBookingDelete(deleteEntry(id = "d-unread"))
        val r = replayer()
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertEquals(2, sink.transactionRuns)
        assertEquals(
            "Not deleted — you can no longer delete this booking, so it is back on the schedule",
            r.refused.value.single().message,
        )
        val record = results.records.value.single()
        assertEquals("d-unread", record.id)
        assertEquals("permission", record.reason)
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun anOutageIsRetriedAndCounted() = runTest {
        sink.docs["organizations/o1/bookings/b1"] = storedBooking("fp1")
        sink.transactionErrors += Refusal("unavailable")
        store.enqueueBookingDelete(deleteEntry())
        assertEquals(ReplayReport(0, 1, 0), replayer().replay("u1"))
        assertEquals(1, store.entries.value.single().attemptCount)
        assertTrue(results.records.value.isEmpty())
    }

    @Test fun withoutARulebookAnswerNothingIsWrittenOrCounted() = nothingWithout("offlineDeleteReplayDecision")

    /** Whether the look is final is the rulebook's too: no answer writes nothing, also when the booking may be deleted. */
    @Test fun withoutAnAnswerOnWhetherTheLookIsFinalNothingIsWrittenOrCounted() = nothingWithout("offlineLookIsFinal")

    /** A Replace asks for itself. */
    @Test fun aReplaceWithoutThatAnswerWritesNothingEither() = nothingWithout("offlineLookIsFinal") { enqueueBookingReplace(replaceEntry()) }

    private fun nothingWithout(function: String, queue: suspend OutboxStore.() -> Unit = { enqueueBookingDelete(deleteEntry()) }) = runTest {
        val bare = CannedEngine(cannedBookingRules - function)
        val s = OutboxStore(bare, MemoryOutboxFile(), Dispatchers.Unconfined)
        sink.docs["organizations/o1/bookings/b1"] = storedBooking("fp1")
        s.queue()
        val r = OutboxReplayer(s, FirestoreWriter(bare, sink, PendingWrites(), waitMillis = 1_000), bare, backgroundScope) { 42L }
        assertEquals(ReplayReport(0, 0, 0), r.replay("u1"))
        assertTrue(sink.committed.isEmpty())
        assertEquals(0, s.entries.value.single().attemptCount)
        assertTrue("organizations/o1/bookings/b1" in sink.docs)
    }

    // MARK: - Save

    @Test fun aQueuedEditIsAPartialUpdateWithMetadata() = runTest {
        store.enqueueBookingSave(saveEntry())
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        val (path, fields) = sink.written.single()
        assertEquals("organizations/o1/bookings/b1", path)
        assertEquals(mapOf("timeSlot" to "AM", "updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"), fields)
        assertTrue(sink.sets.isEmpty())
    }

    @Test fun aQueuedEditTheServerTakesIsToldFromTheCopyQueuedWithIt() = runTest {
        store.enqueueBookingSave(editWithCopy("s-told"))
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertEquals(listOf(told("s-told")), reopened)
        // Nothing left in the queue: another pass tells nobody again.
        replayer().replay("u1")
        assertEquals(1, reopened.size)
    }

    @Test fun aQueuedEditFirestoreHoldsIsToldWhenTheServerConfirmsIt() = runTest {
        sink.answerAtOnce = null
        store.enqueueBookingSave(editWithCopy("s-held"))
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertTrue(reopened.isEmpty())
        sink.finish!!(null)
        testScheduler.runCurrent()
        assertEquals(listOf(told("s-held")), reopened)
    }

    @Test fun aQueuedCreateOrAnEditWithoutItsCopyTellsNobody() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", isCreate = true, timestamps = mapOf("date" to 1_797_206_400_000L))))
        store.enqueueBookingSave(saveEntry())
        assertEquals(ReplayReport(2, 0, 0), replayer(allowAll).replay("u1"))
        assertTrue(reopened.isEmpty())
    }

    @Test fun anEditOfABookingDeletedElsewhereIsRefusedAndRecordedAsMissing() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("not-found"))
        val entry = editWithCopy("s-missing")
        store.enqueueBookingSave(entry)
        val r = replayer()
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertEquals("This booking was cancelled or deleted on another device.", r.refused.value.single().message)
        val record = results.records.value.single()
        assertEquals("edit", record.kind)
        assertEquals("missing", record.reason)
        assertTrue(reopened.isEmpty())
    }

    // MARK: - A new booking refused later (1.198.0, P953)

    private val company = "organizations/o1"
    private val tombstone = "organizations/o1/deletedBookings/n1"

    /** A new booking made offline, sent and refused with the server holding [onServer]: the alert's words, and its record. */
    private suspend fun TestScope.refusedCreate(vararg onServer: String): Pair<String?, OfflineSyncResultRecord> {
        sink.onServer.clear()
        onServer.forEach { sink.onServer[it] = JsonObject(mapOf("name" to JsonPrimitive("Acme"))) }
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", isCreate = true, timestamps = mapOf("date" to 1_797_206_400_000L)), id = "c1"))
        val r = replayer(allowAll)
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertTrue(store.entries.value.isEmpty())
        return r.refused.value.single().message to results.records.value.single()
    }

    @Test fun aRefusedNewBookingIsUnderNotSyncedWithItsRealReason() = runTest {
        val (alert, record) = refusedCreate(company)
        assertEquals("c1", record.id)
        assertEquals(listOf("o1", "create", "permission", "Europe/London"), listOf(record.organizationId, record.kind, record.reason, record.timeZone))
        assertEquals("2026-11-24", record.attempted?.dayKey)
        // The alert says the same, never "cancelled or deleted on another device".
        assertEquals("You no longer have permission", alert)
        assertEquals(1, notified.size)
        // Both are asked of the booking's own company, on the server (after the writer's own look for the booking itself).
        assertEquals(listOf("organizations/o1/bookings/n1", company, tombstone), sink.looked.map { it.first })
    }

    @Test fun aRefusedNewBookingOfACompanyTheyLeftSaysSo() = runTest {
        val (alert, record) = refusedCreate()
        assertEquals("the company's document is gone", "leftCompany" to "You are no longer in that company", record.reason to alert)
        sink.serverSays = ServerCopy(ServerCopyState.REFUSED)
        assertEquals("they may not read it", "leftCompany", refusedCreate().second.reason)
    }

    @Test fun aRefusedNewBookingDeletedElsewhereSaysThat() = runTest {
        val (alert, record) = refusedCreate(company, tombstone)
        assertEquals("missing" to "Deleted on another device", record.reason to alert)
    }

    /** What could not be read is not guessed: the server's own refusal is what is left to say. */
    @Test fun aRefusedNewBookingWhoseReasonCannotBeReadSaysPermission() = runTest {
        sink.serverSays = ServerCopy(ServerCopyState.UNREACHED)
        assertEquals("permission", refusedCreate().second.reason)
    }

    @Test fun aNewBookingRefusedAfterFirestoreHeldItIsRecordedToo() = runTest {
        sink.onServer[company] = JsonObject(emptyMap())
        sink.answerAtOnce = null
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", isCreate = true, timestamps = mapOf("date" to 1_797_206_400_000L)), id = "c-late"))
        val r = replayer(allowAll)
        assertFalse("it waits", store.leftUnsent("c-late"))
        assertEquals(ReplayReport(1, 0, 0), r.replay("u1"))
        assertFalse("sent, as far as is known", store.leftUnsent("c-late"))
        sink.finish!!(Refusal("permission-denied"))
        testScheduler.runCurrent()
        assertTrue("refused after all", store.leftUnsent("c-late"))
        assertEquals("You no longer have permission", r.refused.value.single().message)
        assertEquals("c-late" to "create", results.records.value.single().let { it.id to it.kind })
    }

    /** No answer: nothing is said and nothing is lost. */
    @Test fun aRefusedNewBookingWaitsForTheRules() = runTest {
        for (missing in listOf("offlineBookingRefusedReason", "offlineReplaceOrganizationReadDecision", "offlineSyncResultRows")) {
            val rules = CannedEngine(cannedBookingRules - missing)
            sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
            val waiting = OutboxStore(rules, MemoryOutboxFile(), Dispatchers.Unconfined)
            waiting.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", isCreate = true, timestamps = mapOf("date" to 1_797_206_400_000L)), id = "c1"))
            val r = OutboxReplayer(waiting, FirestoreWriter(rules, sink, PendingWrites(), waitMillis = 1_000, createGuard = allowAll), rules, backgroundScope, results = results) { 42L }
            r.replay("u1")
            assertEquals(missing, listOf("c1"), waiting.entries.value.map { it.id })
            assertTrue(missing, results.records.value.isEmpty() && r.refused.value.isEmpty())
        }
    }

    /** The "Not synced" page's file cannot be written (no space left): nothing is said yet, and it is told once the row can be kept. */
    @Test fun aRefusedNewBookingWhoseRowCannotBeKeptIsToldLater() = runTest {
        val file = MemoryOutboxFile().apply { full = true }
        val rows = OfflineSyncResultStore(engine, file, Dispatchers.Unconfined)
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", isCreate = true, timestamps = mapOf("date" to 1_797_206_400_000L)), id = "c1"))
        val r = OutboxReplayer(store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000, createGuard = allowAll), engine, backgroundScope, results = rows) { 42L }
        assertEquals(ReplayReport(0, 1, 0), r.replay("u1"))
        assertEquals("still queued, and not counted as a try", listOf("c1" to 0), store.entries.value.map { it.id to it.attemptCount })
        assertTrue(rows.records.value.isEmpty() && r.refused.value.isEmpty())
        file.full = false
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertEquals(listOf("c1"), rows.records.value.map { it.id })
        assertEquals(1, r.refused.value.size)
        assertTrue(store.entries.value.isEmpty())
    }

    /** The same when the refusal comes after the wait: that was no try of the server's either. */
    @Test fun aRefusalAfterTheWaitWhoseRowCannotBeKeptIsNotCountedAsATry() = runTest {
        val rows = OfflineSyncResultStore(engine, MemoryOutboxFile().apply { full = true }, Dispatchers.Unconfined)
        sink.answerAtOnce = null
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", isCreate = true, timestamps = mapOf("date" to 1_797_206_400_000L)), id = "c1"))
        val r = OutboxReplayer(store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000, createGuard = allowAll), engine, backgroundScope, results = rows) { 42L }
        assertEquals(ReplayReport(1, 0, 0), r.replay("u1"))
        sink.finish!!(Refusal("permission-denied"))
        testScheduler.runCurrent()
        assertEquals(listOf("c1" to 0), store.entries.value.map { it.id to it.attemptCount })
        assertTrue(r.refused.value.isEmpty())
    }

    // MARK: - An edit refused for permission: the reason is looked up as a new booking's is

    /** An edit made offline, sent and refused with the server holding [onServer]: the alert's words, and its record. */
    private suspend fun TestScope.refusedEdit(vararg onServer: String): Pair<String?, OfflineSyncResultRecord> {
        sink.onServer.clear()
        onServer.forEach { sink.onServer[it] = JsonObject(mapOf("name" to JsonPrimitive("Acme"))) }
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        store.enqueueBookingSave(editWithCopy("e1"))
        val r = replayer()
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertTrue(store.entries.value.isEmpty() && reopened.isEmpty())
        return r.refused.value.single().message to results.records.value.single()
    }

    /** What the "Not synced" page says of the one record. */
    private suspend fun rowDetail() = results.rows(results.records.value, "u1", "Europe/London", "o1")!!.single().detail

    @Test fun anEditTheyMayNoLongerMakeSaysSoInTheAlertAndTheRow() = runTest {
        val (alert, record) = refusedEdit(company)
        assertEquals(listOf("e1", "edit", "permission", "Europe/London"), listOf(record.id, record.kind, record.reason, record.timeZone))
        assertEquals("2026-11-24", record.attempted?.dayKey)
        assertEquals("You no longer have permission", alert)
        assertEquals(rowDetail(), alert)
        assertEquals(listOf(company, "organizations/o1/deletedBookings/b1"), sink.looked.map { it.first })
    }

    @Test fun anEditInACompanyTheyLeftSaysSoInTheAlertAndTheRow() = runTest {
        val (alert, record) = refusedEdit()
        assertEquals("leftCompany" to "You are no longer in that company", record.reason to alert)
        assertEquals(rowDetail(), alert)
        sink.serverSays = ServerCopy(ServerCopyState.UNREACHED)
        assertEquals("what cannot be read is not guessed", "permission", refusedEdit().second.reason)
    }

    @Test fun anEditRefusedBecauseTheBookingWasDeletedSaysAsBefore() = runTest {
        val (alert, record) = refusedEdit(company, "organizations/o1/deletedBookings/b1")
        assertEquals("missing" to "This booking was cancelled or deleted on another device.", record.reason to alert)
    }

    @Test fun aRefusedEditWaitsForTheRules() = runTest {
        for (missing in listOf("offlineDeleteRefusalDecision", "offlineBookingRefusedReason", "offlineReplaceOrganizationReadDecision", "offlineSyncResultRows")) {
            val rules = CannedEngine(cannedBookingRules - missing)
            sink.onServer[company] = JsonObject(emptyMap())
            sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
            val waiting = OutboxStore(rules, MemoryOutboxFile(), Dispatchers.Unconfined)
            waiting.enqueueBookingSave(editWithCopy("e1"))
            val r = OutboxReplayer(waiting, FirestoreWriter(rules, sink, PendingWrites(), waitMillis = 1_000), rules, backgroundScope, results = results) { 42L }
            r.replay("u1")
            assertEquals(missing, listOf("e1"), waiting.entries.value.map { it.id })
            assertTrue(missing, results.records.value.isEmpty() && r.refused.value.isEmpty())
        }
    }

    /**
     * They sign out while the server is asked why a booking was refused: its reads come back refused for that alone, so
     * nothing is said (to them, or to the next person on this phone) and the change waits for them. Heard late, and in a pass.
     */
    @Test fun aRefusalReadWhileTheySignedOutIsKeptForThemAndToldToNobody() = runTest {
        val created = savePayload(documentId = "n1", isCreate = true, timestamps = mapOf("date" to 1_797_206_400_000L))
        for ((id, payload) in listOf("new" to created, "edit" to savePayload())) for (late in listOf(true, false)) {
            val case = "$id, late $late"
            val r = replayer(allowAll)
            sink.serverSays = ServerCopy(ServerCopyState.REFUSED)
            sink.onLook = { if (it == company) r.signedIn("u2") }
            sink.answerAtOnce = if (late) null else Result.failure(Refusal("permission-denied"))
            store.enqueueBookingSave(saveEntry(payload, id = id))
            r.replay("u1")
            if (late) {
                assertTrue(case, store.everyEntry.value.isEmpty())
                sink.finish!!(Refusal("permission-denied"))
                testScheduler.runCurrent()
            }
            assertEquals(case, "u2", r.signedInNow)
            assertTrue(case, r.refused.value.isEmpty() && results.records.value.isEmpty() && notified.isEmpty())
            assertEquals("$case: nobody else sees it", emptyList<String>(), store.entries.value.map { it.id })
            val kept = store.everyEntry.value.single()
            assertEquals(case, listOf(id, "u1", 0), listOf(kept.id, kept.userId, kept.attemptCount))
            // Checked again before it is sent when they are back, as anything put aside.
            if (late) assertEquals(case, 42L to true, kept.keptSinceMs to kept.kept)
            store.removeAll(listOf(id))
        }
    }

    /** A create a guard holds back (as manager schedule bookings were until web P52) stays queued, not counted as a try. */
    @Test fun aQueuedCreateTheGuardHoldsWaitsAndIsNotCounted() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", isCreate = true, collection = "managerSiteBookings")))
        assertEquals(ReplayReport(0, 1, 0), replayer(holdingManagerBookings).replay("u1"))
        assertTrue(sink.written.isEmpty())
        val kept = store.entries.value.single()
        assertEquals(0, kept.attemptCount)
        assertEquals(BookingReplay.WAITS_FOR_UPDATE, kept.lastError)
    }

    /**
     * Rulebook 1.124.0 (web P52, #203 L1): a queued manager schedule booking create from `managerSiteBookingCreateDocument`
     * goes out under the app's own guard, written whole with its `date` and `createdAt` as Timestamps.
     */
    @Test fun aQueuedManagerScheduleCreateIsWrittenUnderTheAppsGuard() = runTest {
        val payload = savePayload(
            documentId = "M-1", isCreate = true, collection = "managerSiteBookings", builder = "managerSiteBookingCreateDocument",
            set = mapOf("timeSlot" to "FULL_DAY", "locationType" to "office"),
            timestamps = mapOf("date" to 1_765_670_400_000L, "createdAt" to 1_765_600_000_000L),
        )
        store.enqueueBookingSave(saveEntry(payload))
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        val (path, fields, merge) = sink.sets.single()
        assertEquals("organizations/o1/managerSiteBookings/M-1", path)
        assertFalse(merge)
        assertEquals("TIMESTAMP(1765670400000)", fields["date"])
        assertEquals("TIMESTAMP(1765600000000)", fields["createdAt"])
        assertTrue(store.entries.value.isEmpty())
    }

    /**
     * #203 L4: an edit of `date` joined into a queued create is replayed with the create: one whole document, the new
     * `date` as a Timestamp (never the edit's bare number).
     */
    @Test fun anEditWithADateJoinedIntoAQueuedCreateIsWrittenAsATimestamp() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(
            documentId = "n1", isCreate = true, timestamps = mapOf("date" to 1_797_206_400_000L, "createdAt" to 1_765_700_000_000L),
        )))
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1").copy(set = JsonObject(mapOf("date" to JsonPrimitive(1_797_292_800_000L))))))
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertEquals(1, sink.written.size)
        val (path, fields, _) = sink.sets.single()
        assertEquals("organizations/o1/bookings/n1", path)
        assertEquals("TIMESTAMP(1797292800000)", fields["date"])
        assertEquals("TIMESTAMP(1765700000000)", fields["createdAt"])
    }

    /** A labour booking's document queued into `managerSiteBookings` is never written there: a failed try. */
    @Test fun aLabourDocumentInTheManagerCollectionIsNotWritten() = runTest {
        val wrong = savePayload(documentId = "n1", isCreate = true, collection = "managerSiteBookings", timestamps = mapOf("date" to 1_797_206_400_000L))
        store.enqueueBookingSave(saveEntry(wrong))
        assertEquals(ReplayReport(0, 1, 0), replayer().replay("u1"))
        assertTrue(sink.sets.isEmpty())
        assertEquals(1, store.entries.value.single().attemptCount)
        assertEquals(OutboxReplayer.UNREADABLE, store.entries.value.single().lastError)
    }

    /**
     * Rulebook 1.123.0 (web P51, known issue #49): a queued labour booking create goes out under the app's own guard,
     * written whole through `createDocument` with its `timestampFields` as Timestamps and the server `updatedAt`.
     */
    @Test fun aQueuedBookingCreateIsWrittenWholeWithTimestamps() = runTest {
        val payload = savePayload(
            documentId = "n1", isCreate = true,
            timestamps = mapOf("date" to 1_797_206_400_000L, "createdAt" to 1_765_700_000_000L),
        )
        store.enqueueBookingSave(saveEntry(payload))
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        val (path, fields, merge) = sink.sets.single()
        assertEquals("organizations/o1/bookings/n1", path)
        assertFalse(merge)
        assertEquals("TIMESTAMP(1797206400000)", fields["date"])
        assertEquals("TIMESTAMP(1765700000000)", fields["createdAt"])
        assertEquals("SERVER_TIME", fields["updatedAt"])
        assertEquals("android", fields["updatedFrom"])
        assertEquals("u1", fields["updatedBy"])
        assertTrue(store.entries.value.isEmpty())
    }

    /** A queued leave request goes out the same way, its Timestamp fields as Timestamps and its nulls kept. */
    @Test fun aQueuedLeaveRequestIsWrittenWholeWithTimestamps() = runTest {
        val set = JsonObject(mapOf(
            "id" to JsonPrimitive("H-1"), "startDate" to JsonPrimitive(1_797_811_200_000L),
            "endDate" to JsonPrimitive(1_797_984_000_000L), "approvedAt" to kotlinx.serialization.json.JsonNull,
        ))
        val payload = DocumentCreatePayload(
            "organizations/o1/holidayBookings/H-1", set, withMetadata = true,
            serverTimeFields = listOf("createdAt", "updatedAt"), timestampFields = listOf("startDate", "endDate"),
            builder = "holidayRequestCreateDocument",
        )
        store.enqueue(
            bookingEntry(
                OutboxOperation.LEAVE_CREATE, "annual_leave.request",
                kotlinx.serialization.json.Json.encodeToJsonElement(DocumentCreatePayload.serializer(), payload) as JsonObject,
                "l1", 10L,
            ),
        )
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        val (path, fields, merge) = sink.sets.single()
        assertEquals("organizations/o1/holidayBookings/H-1", path)
        assertFalse(merge)
        assertEquals("TIMESTAMP(1797811200000)", fields["startDate"])
        assertEquals("TIMESTAMP(1797984000000)", fields["endDate"])
        assertTrue(fields.containsKey("approvedAt"))
        assertNull(fields["approvedAt"])
        assertEquals("SERVER_TIME", fields["createdAt"])
    }

    // MARK: - Creates that cannot be written as queued

    /**
     * A create queued before rulebook 1.123.0 (known issue #49's shape: millisecond numbers in `date` and `createdAt`,
     * no `timestampFields`, no builder) is never written with numeric dates. It is a failed try each pass, so it stops
     * at MAX_ATTEMPTS and waits for Retry or Discard, instead of being retried for ever.
     */
    @Test fun anOldQueuedCreateIsNeverWrittenWithNumericDatesAndCountsAsATry() = runTest {
        store.enqueueBookingSave(saveEntry(legacyCreate("n1"), id = "old"))
        val r = replayer(allowAll)
        assertEquals(ReplayReport(0, 1, 0), r.replay("u1"))
        assertTrue(sink.sets.isEmpty())
        assertTrue(sink.written.isEmpty())
        val kept = store.entries.value.single()
        assertEquals(1, kept.attemptCount)
        assertEquals(OutboxReplayer.UNREADABLE, kept.lastError)
        repeat(OutboxReplayer.MAX_ATTEMPTS + 2) { r.replay("u1") }
        assertEquals(OutboxReplayer.MAX_ATTEMPTS, store.entries.value.single().attemptCount)
        assertTrue(sink.sets.isEmpty())
    }

    /**
     * A create whose Timestamp field is not a number (it would have been "no rulebook answer") or whose `set.id` is not
     * its document id (it would have been "not allowed") is a counted failure of that entry alone: a later entry in the
     * same pass is still sent.
     */
    @Test fun aBadQueuedCreateDoesNotStopThePass() = runTest {
        val notANumber = savePayload(documentId = "n1", isCreate = true, timestamps = mapOf("createdAt" to 1_765_700_000_000L))
            .let { it.copy(set = JsonObject(it.set + ("date" to JsonPrimitive("soon"))), timestampFields = listOf("date", "createdAt")) }
        val wrongId = savePayload(documentId = "n2", isCreate = true, timestamps = mapOf("date" to 1_797_206_400_000L))
            .let { it.copy(set = JsonObject(it.set + ("id" to JsonPrimitive("someone-else")))) }
        store.enqueueBookingSave(saveEntry(notANumber, id = "bad-date", createdAtMs = 1L))
        store.enqueueBookingSave(saveEntry(wrongId, id = "bad-id", createdAtMs = 2L))
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n3", isCreate = true, timestamps = mapOf("date" to 1_797_206_400_000L)), id = "good", createdAtMs = 3L))
        assertEquals(ReplayReport(1, 2, 0), replayer().replay("u1"))
        assertEquals("organizations/o1/bookings/n3", sink.sets.single().first)
        assertEquals(listOf("bad-date", "bad-id"), store.entries.value.map { it.id })
        store.entries.value.forEach {
            assertEquals(1, it.attemptCount)
            assertEquals(OutboxReplayer.UNREADABLE, it.lastError)
        }
    }

    /**
     * A `bookingCreateDocument` answer is only ever written into `bookings`: queued under the subcontractor collection
     * it is not written, and counts as a try (CreateDocumentFields.BUILDER_COLLECTIONS, a safety catch).
     */
    @Test fun aCreateFromAnotherBuildersCollectionIsNotWritten() = runTest {
        val labourAnswer = savePayload(documentId = "n1", isCreate = true, collection = "subcontractorBookings", timestamps = mapOf("date" to 1_797_206_400_000L))
        store.enqueueBookingSave(saveEntry(labourAnswer))
        assertEquals(ReplayReport(0, 1, 0), replayer().replay("u1"))
        assertTrue(sink.sets.isEmpty())
        assertEquals(1, store.entries.value.single().attemptCount)
    }

    /** An old queued leave request (no builder, no `timestampFields`) is never written either, and counts as a try. */
    @Test fun anOldQueuedLeaveRequestIsNotWrittenAndCounts() = runTest {
        val set = JsonObject(mapOf(
            "id" to JsonPrimitive("H-1"), "startDate" to JsonPrimitive(1_797_811_200_000L), "endDate" to JsonPrimitive(1_797_984_000_000L),
        ))
        val old = JsonObject(mapOf(
            "documentPath" to JsonPrimitive("organizations/o1/holidayBookings/H-1"), "set" to set,
            "withMetadata" to JsonPrimitive(true), "serverTimeFields" to JsonArray(listOf(JsonPrimitive("createdAt"), JsonPrimitive("updatedAt"))),
        ))
        store.enqueue(bookingEntry(OutboxOperation.LEAVE_CREATE, "annual_leave.request", old, "l-old", 10L))
        assertEquals(ReplayReport(0, 1, 0), replayer().replay("u1"))
        assertTrue(sink.sets.isEmpty())
        val kept = store.entries.value.single()
        assertEquals(1, kept.attemptCount)
        assertEquals(OutboxReplayer.UNREADABLE, kept.lastError)
    }

    /** An edit of a create held for an app update never overtakes it: it waits in the same pass, not sent, not counted. */
    @Test fun anEditOfAHeldCreateWaitsBehindIt() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", isCreate = true, collection = "managerSiteBookings"), id = "c1", createdAtMs = 1L))
        // A dotted field never joins a create, so the edit is its own entry.
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "N1", set = mapOf("notes.x" to "b"), collection = "managerSiteBookings"), id = "e1", createdAtMs = 2L))
        assertEquals(ReplayReport(0, 1, 0, waiting = 1), replayer(holdingManagerBookings).replay("u1"))
        assertTrue(sink.written.isEmpty())
        assertEquals(listOf("c1", "e1"), store.entries.value.map { it.id })
        val edit = store.entries.value.last()
        assertEquals(0, edit.attemptCount)
        assertNull(edit.lastError)
    }

    @Test fun anEditOfAHeldReplacesNewBookingWaitsBehindIt() = runTest {
        sink.docs["organizations/o1/bookings/old1"] = storedBooking("fp1")
        // A Replace whose new booking the guard holds back (a manager schedule booking, as until web P52).
        store.enqueueBookingReplace(replaceEntry(newId = "new1", id = "r1", createdAtMs = 1L, collection = "managerSiteBookings"))
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "new1", set = mapOf("notes.x" to "b"), collection = "managerSiteBookings"), id = "e1", createdAtMs = 2L))
        assertEquals(listOf("r1", "e1"), store.entries.value.map { it.id })
        assertEquals(ReplayReport(0, 1, 0, waiting = 1), replayer(holdingManagerBookings).replay("u1"))
        assertTrue(sink.written.isEmpty())
        assertTrue(sink.committed.isEmpty())
        assertNull(store.entries.value.last().lastError)
    }

    /** An edit carrying `date` (or a clock time) as an instant has the create's P51 hazard: held, nothing written. */
    @Test fun anEditCarryingAnInstantDateWaitsForP51() = runTest {
        val dated = savePayload().copy(set = JsonObject(mapOf("date" to JsonPrimitive(1_764_000_000_000L))))
        store.enqueueBookingSave(saveEntry(dated, id = "e-date"))
        val stamp = JsonObject(mapOf("seconds" to JsonPrimitive(1_764_000_000L), "nanoseconds" to JsonPrimitive(0)))
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "b2").copy(set = JsonObject(mapOf("workStartTime" to stamp))), id = "e-time"))
        assertEquals(ReplayReport(0, 2, 0), replayer().replay("u1"))
        assertTrue(sink.written.isEmpty())
        store.entries.value.forEach {
            assertEquals(0, it.attemptCount)
            assertEquals(BookingReplay.WAITS_FOR_UPDATE, it.lastError)
        }
    }

    @Test fun anEditWithATextClockTimeIsSent() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(set = mapOf("workStartTime" to "08:00", "timeSlot" to "AM"))))
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertEquals("08:00", sink.written.single().second["workStartTime"])
    }

    /** A late refusal of an edit Firestore held is read as an immediate one: recorded for Not synced, announced. */
    @Test fun aLateRefusalOfAnEditIsRecordedForNotSynced() = runTest {
        sink.answerAtOnce = null
        store.enqueueBookingSave(editWithCopy("s-late"))
        val r = replayer()
        assertEquals(ReplayReport(1, 0, 0), r.replay("u1"))
        assertTrue(store.entries.value.isEmpty())
        sink.finish!!(Refusal("not-found"))
        testScheduler.runCurrent()
        assertEquals("This booking was cancelled or deleted on another device.", r.refused.value.single().message)
        val record = results.records.value.single()
        assertEquals("s-late", record.id)
        assertEquals("edit", record.kind)
        assertEquals("missing", record.reason)
        assertEquals(1, notified.size)
        assertTrue(reopened.isEmpty())
    }

    @Test fun aCreateTheGuardAllowsIsAPlainSetNeverAMerge() = runTest {
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n1", isCreate = true)))
        assertEquals(ReplayReport(1, 0, 0), replayer(allowAll).replay("u1"))
        val (path, fields, merge) = sink.sets.single()
        assertEquals("organizations/o1/bookings/n1", path)
        assertFalse(merge)
        assertEquals("android", fields["updatedFrom"])
    }

    // MARK: - Replace

    @Test fun aReplaceWaitsWhenTheGuardHoldsItsNewBooking() = runTest {
        sink.docs["organizations/o1/bookings/old1"] = storedBooking("fp1")
        store.enqueueBookingReplace(replaceEntry(collection = "managerSiteBookings"))
        assertEquals(ReplayReport(0, 1, 0), replayer(holdingManagerBookings).replay("u1"))
        assertTrue(sink.committed.isEmpty())
        assertTrue("organizations/o1/bookings/old1" in sink.docs)
        assertEquals(BookingReplay.WAITS_FOR_UPDATE, store.entries.value.single().lastError)
    }

    /** A trigger the rulebook refuses is not "waits for an update", even for a Replace. */
    @Test fun aReplaceTheTriggerRefusesIsNotLabelledAsWaitingForP51() = runTest {
        val refusing = CannedEngine(cannedBookingRules + mapOf("syncWriteAllowed" to { _: JsonArray -> JsonPrimitive(false) }))
        val s = OutboxStore(refusing, MemoryOutboxFile(), Dispatchers.Unconfined)
        sink.docs["organizations/o1/bookings/old1"] = storedBooking("fp1")
        s.enqueueBookingReplace(replaceEntry())
        val r = OutboxReplayer(s, FirestoreWriter(refusing, sink, PendingWrites(), waitMillis = 1_000, createGuard = allowAll), refusing, backgroundScope) { 42L }
        assertEquals(ReplayReport(0, 1, 0), r.replay("u1"))
        assertEquals(OutboxReplayer.NOT_ALLOWED, s.entries.value.single().lastError)
        assertEquals(0, s.entries.value.single().attemptCount)
    }

    @Test fun aRefusedReplaceGivesBackEveryEditItTook() = runTest {
        sink.docs["organizations/o1/bookings/old1"] = storedBooking("fp-other")
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "old1", set = mapOf("notes" to "a")), id = "e1", createdAtMs = 1L))
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "old1", set = mapOf("notes.x" to "b")), id = "e2", createdAtMs = 2L))
        store.enqueueBookingReplace(replaceEntry(id = "r1"))
        assertEquals(listOf("r1"), store.entries.value.map { it.id })
        assertEquals(ReplayReport(0, 0, 1), replayer().replay("u1"))
        assertEquals(listOf("e1", "e2"), store.entries.value.map { it.id })
    }

    @Test fun anAppliedReplaceCreatesAndDeletesWithTombstonesTogether() = runTest {
        sink.docs["organizations/o1/bookings/old1"] = storedBooking("fp1")
        store.enqueueBookingReplace(replaceEntry(id = "r-told"))
        // The app's own guard: the new labour booking is created through `createDocument` (rulebook 1.123.0).
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        val created = sink.committed.single().first().second!!
        assertEquals("TIMESTAMP(1797206400000)", created["date"])
        assertEquals("TIMESTAMP(1765700000000)", created["createdAt"])
        assertEquals("android", created["updatedFrom"])
        val writes = sink.committed.single().map { it.first to (it.second != null) }
        assertEquals(
            listOf(
                "organizations/o1/bookings/new1" to true,
                "organizations/o1/bookings/old1" to false,
                "organizations/o1/deletedBookings/old1" to true,
            ),
            writes,
        )
        // The replaced booking is deleted: its overtime line may reopen (RULEBOOK §25), told with the server's copy.
        assertEquals(
            listOf(ChangedBooking("o1", "u1", "bookings", "old1", storedBooking("fp1"), null, "Europe/London", "r-told", SyncWriteTrigger.OFFLINE_REPLAY)),
            reopened,
        )
    }

    /**
     * An old queued Replace whose new booking has no builder (numbers in its dates): nothing is created or deleted, and it
     * is a failed try, never "no rulebook answer" for the whole pass.
     */
    @Test fun anOldQueuedReplaceIsNotWrittenAndCounts() = runTest {
        sink.docs["organizations/o1/bookings/old1"] = storedBooking("fp1")
        store.enqueueBookingReplace(replaceEntry(id = "r-old", legacy = true))
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "n3", isCreate = true, timestamps = mapOf("date" to 1_797_206_400_000L)), id = "good", createdAtMs = 99L))
        assertEquals(ReplayReport(1, 1, 0), replayer().replay("u1"))
        assertTrue(sink.committed.all { it.isEmpty() })
        assertTrue("organizations/o1/bookings/old1" in sink.docs)
        assertEquals("organizations/o1/bookings/n3", sink.sets.single().first)
        val kept = store.entries.value.single()
        assertEquals("r-old", kept.id)
        assertEquals(1, kept.attemptCount)
        assertEquals(OutboxReplayer.UNREADABLE, kept.lastError)
    }

    @Test fun aReplaceWhoseBookingChangedIsRefusedAndRecorded() = runTest {
        sink.docs["organizations/o1/bookings/old1"] = storedBooking("fp-other")
        store.enqueueBookingReplace(replaceEntry(id = "r-changed"))
        val r = replayer()
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertEquals(REPLACE_CHANGED, r.refused.value.single().message)
        val record = results.records.value.single()
        assertEquals("replace", record.kind)
        assertEquals("changed", record.reason)
        assertTrue(record.liveRead)
        assertTrue(sink.committed.single().isEmpty())
    }

    @Test fun aReplaceAlreadyAppliedLeavesTheQueue() = runTest {
        sink.docs["organizations/o1/bookings/new1"] = storedBooking("x")
        store.enqueueBookingReplace(replaceEntry())
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun aSecondPermissionRefusalOfAReplaceIsFinal() = runTest {
        sink.docs["organizations/o1/bookings/old1"] = storedBooking("fp1")
        sink.transactionErrors += Refusal("permission-denied")
        sink.transactionErrors += Refusal("permission-denied")
        store.enqueueBookingReplace(replaceEntry())
        val r = replayer(allowAll)
        assertEquals(ReplayReport(0, 0, 1), r.replay("u1"))
        assertEquals(2, sink.transactionRuns)
        assertEquals(REPLACE_REFUSED, r.refused.value.single().message)
        assertEquals("permission", results.records.value.single().reason)
    }

    @Test fun aRefusedReplaceGivesBackTheEditItTook() = runTest {
        sink.docs["organizations/o1/bookings/old1"] = storedBooking("fp-other")
        store.enqueueBookingSave(saveEntry(savePayload(documentId = "old1"), id = "edit-old1", createdAtMs = 5L))
        store.enqueueBookingReplace(replaceEntry(id = "r1"))
        assertEquals(listOf("r1"), store.entries.value.map { it.id })
        replayer().replay("u1")
        // The edit is queued again; the next pass sends it (or the rulebook refuses it), nothing is lost.
        assertEquals(listOf("edit-old1"), store.entries.value.map { it.id })
    }

    @Test fun anotherAccountsBookingItemIsNotSent() = runTest {
        sink.docs["organizations/o1/bookings/b1"] = storedBooking("fp1")
        val theirs = deleteEntry().copy(userId = "u2")
        store.enqueueBookingDelete(theirs)
        assertEquals(ReplayReport(0, 0, 0, waiting = 1), replayer().replay("u1"))
        assertTrue(sink.committed.isEmpty())
        assertNull(results.records.value.firstOrNull())
    }

    // MARK: - A create whose reply was lost (the app closed after the server stored it, before it left the queue)

    private fun createEntry(id: String = "c1") = saveEntry(
        savePayload(documentId = "n1", isCreate = true, set = mapOf("timeSlot" to "FULL DAY"), timestamps = mapOf("date" to 1_797_206_400_000L)),
        id = id,
    )

    @Test fun aCreateWhoseReplyWasLostNeverWritesOverWhatSomebodyChangedSince() = runTest {
        // The first send: stored by the server; the queue file is still the one from before (the app was closed).
        val file = MemoryOutboxFile()
        val first = OutboxStore(engine, file, Dispatchers.Unconfined)
        first.enqueueBookingSave(createEntry())
        val asClosed = file.text
        OutboxReplayer(first, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine, backgroundScope).replay("u1")
        assertEquals(listOf("organizations/o1/bookings/n1"), sink.sets.map { it.first })
        // Somebody edits it, then the app is opened again with the item still in its queue.
        val edited = JsonObject(mapOf("timeSlot" to JsonPrimitive("AM"), "updatedBy" to JsonPrimitive("someone-else")))
        sink.docs["organizations/o1/bookings/n1"] = edited
        val again = OutboxStore(engine, MemoryOutboxFile(asClosed), Dispatchers.Unconfined)
        val replayer = OutboxReplayer(again, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine, backgroundScope)
        assertEquals(ReplayReport(1, 0, 0), replayer.replay("u1"))
        assertEquals("written once only", 1, sink.sets.size)
        assertEquals(edited, sink.docs["organizations/o1/bookings/n1"])
        assertTrue(again.entries.value.isEmpty())
        assertTrue(replayer.refused.value.isEmpty())
    }

    @Test fun aCreateDeletedElsewhereAfterItsReplyWasLostIsNotBroughtBack() = runTest {
        sink.docs["organizations/o1/deletedBookings/n1"] = JsonObject(mapOf("bookingId" to JsonPrimitive("n1")))
        store.enqueueBookingSave(createEntry())
        val r = replayer()
        assertEquals(ReplayReport(1, 0, 0), r.replay("u1"))
        assertTrue(sink.written.isEmpty())
        assertTrue(store.entries.value.isEmpty())
        assertTrue("nothing to tell: it was saved, then deleted", r.refused.value.isEmpty())
    }

    @Test fun aCreateThatCannotBeCheckedWaitsAndIsNotWrittenBlind() = runTest {
        sink.transactionErrors += Refusal("unavailable")
        store.enqueueBookingSave(createEntry())
        assertEquals(ReplayReport(0, 1, 0), replayer().replay("u1"))
        assertTrue(sink.written.isEmpty())
        assertEquals(1, store.entries.value.single().attemptCount)
        // The next pass can look: nothing is there, so it is written.
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertEquals(1, sink.sets.size)
    }

    @Test fun aCreateWhoseCheckTheRulesRefuseIsSentForThemToDecide() = runTest {
        sink.refusesMissingRead = { true }
        store.enqueueBookingSave(createEntry())
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertEquals(listOf("organizations/o1/bookings/n1"), sink.sets.map { it.first })
    }
}
