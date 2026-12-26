package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.StoredDocument

/**
 * The Payrun Snapshot's reads (known issue #570, RULEBOOK §7 "Built only from complete reads"), as web's
 * `loadPayrunSnapshotInputs`: everyone's timesheets under every id and the six collections, all of them or none.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PayrunRecordsTest {
    private val org = "organizations/org-1"
    private val names = mapOf(
        "OVERTIME_REQUESTS_COLLECTION" to "overtimeRequests", "OVERTIME_REVIEWS_COLLECTION" to "overtimeReviews", "OVERTIME_REPORTS_COLLECTION" to "overtimeReports",
        "PAYE_CLAIM_REPORTS_COLLECTION" to "payeClaimReports", "PRICE_WORK_ITEMS_COLLECTION" to "priceWorkItems", "EXPENSE_ITEMS_COLLECTION" to "expenseItems",
    )
    private val engine = ReportEngine(
        *names.map { (constant, name) -> constant to { _: JsonArray -> JsonPrimitive(name) } }.toTypedArray(),
        "reportReadsCheck" to ReportWorld().engine.answers.getValue("reportReadsCheck"),
        *figureDateAnswers.toList().toTypedArray(),
    )
    private val reads = ReportServerReads().apply {
        collections["$org/settings?userId=ollie"] = listOf(StoredDocument("sheet-1", figuresObj("userId" to "ollie")))
        collections["$org/settings?userId=inv-ollie"] = listOf(StoredDocument("sheet-2", figuresObj("userId" to "inv-ollie")))
        names.values.forEach { collections["$org/$it"] = listOf(StoredDocument("$it-1", figuresObj("userId" to "pat"))) }
    }
    private val people = listOf(PayrunSnapshotPerson("ollie", "Ollie Op", listOf("ollie", "inv-ollie")), PayrunSnapshotPerson("pat", "Pat Paye", listOf("pat")))

    private suspend fun read() = readPayrunRecords(engine, reads, "org-1", people)

    @Test fun everythingIsReadAndFiledWhereItBelongs() = runTest {
        val stored = (read() as PayrunRecords.Read).stored
        assertEquals(listOf("sheet-1", "sheet-2"), stored.sheets.map { it.id })
        assertEquals(
            listOf("overtimeRequests-1", "overtimeReviews-1", "overtimeReports-1", "payeClaimReports-1", "priceWorkItems-1", "expenseItems-1"),
            listOf(stored.overtimeRequests, stored.overtimeReviews, stored.overtimeReports, stored.payeClaimReports, stored.priceWork, stored.expenses).map { it.single().id },
        )
        val check = engine.input("reportReadsCheck")
        assertEquals(strings(), check["timesheetsFailedNames"])
        assertEquals(JsonPrimitive(false), check["payrunRecordsFailed"])
    }

    /** One of a person's ids failing is enough: their figures could be too low. */
    @Test fun aSheetThatCannotBeReadNamesThePerson() = runTest {
        reads.failing += "$org/settings?userId=inv-ollie"
        assertTrue(read() is PayrunRecords.Stopped)
        val check = engine.input("reportReadsCheck")
        assertEquals(strings("Ollie Op"), check["timesheetsFailedNames"])
        assertEquals(JsonPrimitive(false), check["payrunRecordsFailed"])
    }

    @Test fun anyCollectionThatCannotBeReadStopsIt() = runTest {
        for (name in names.values) {
            reads.failing.clear()
            reads.failing += "$org/$name"
            assertTrue(name, read() is PayrunRecords.Stopped)
            assertEquals(name, JsonPrimitive(true), engine.input("reportReadsCheck")["payrunRecordsFailed"])
        }
    }

    /** RULEBOOK §7, 1.190.0: with a stored date no calendar has nobody can say which pay run a record is in: it was not read. */
    @Test fun aStoredDateNoCalendarHasIsARecordNotRead() = runTest {
        for (name in names.values) {
            val before = reads.collections.getValue("$org/$name")
            reads.collections["$org/$name"] = before + StoredDocument("odd", figuresObj("userId" to "pat", "date" to ODD_DATE))
            assertTrue(name, read() is PayrunRecords.Stopped)
            assertEquals(name, JsonPrimitive(true), engine.input("reportReadsCheck")["payrunRecordsFailed"])
            reads.collections["$org/$name"] = before
        }
        reads.collections["$org/settings?userId=pat"] = listOf(StoredDocument("sheet-3", figuresObj("userId" to "pat", "weekStart" to ODD_DATE)))
        assertTrue(read() is PayrunRecords.Stopped)
        assertEquals(strings("Pat Paye"), engine.input("reportReadsCheck")["timesheetsFailedNames"])
        engine.answers -= "recordDatesOffCalendar"
        assertEquals(PayrunRecords.RulesUnavailable, read())
    }

    /** The rulebook would let it through though a read failed, or has no words: never a Snapshot from part of it. */
    @Test fun aFailedReadIsNeverShownWhateverTheCheckSays() = runTest {
        reads.failing += "$org/expenseItems"
        engine.answers["reportReadsCheck"] = { figuresObj("ready" to true, "failedNames" to strings(), "message" to JsonNull) }
        assertEquals(PayrunRecords.RulesUnavailable, read())
        engine.answers -= "reportReadsCheck"
        assertEquals(PayrunRecords.RulesUnavailable, read())
    }

    @Test fun peopleAreReadUnderEveryIdAndNamedByTheRulebook() = runTest {
        engine.answers["personIdSet"] = { strings("ollie", "inv-ollie", " ") }
        engine.answers["weeklyReportPersonName"] = { JsonPrimitive("Ollie Op") }
        assertEquals(listOf(people[0]), engine.payrunSnapshotPeople(listOf(figuresObj("id" to "ollie"))))
        engine.answers -= "weeklyReportPersonName"
        assertEquals(null, engine.payrunSnapshotPeople(listOf(figuresObj("id" to "ollie"))))
    }

    /** The signal goes while the page is open: what was read before is taken down and `reportReadsCheck` stops the page. */
    @Test fun theSignalGoingWhileThePageIsOpenStopsIt() = runTest {
        val lost = MutableStateFlow(false)
        val seen = mutableListOf<PayrunRecords?>()
        val watching = launch { payrunRecordsWhileOpen(null, lost, ::read).collect { seen += it } }
        runCurrent()
        assertEquals(2, seen.size)
        assertEquals(null, seen[0])
        assertTrue("got ${seen[1]}", seen[1] is PayrunRecords.Read)

        reads.failing += "$org/settings?userId=ollie"
        lost.value = true
        runCurrent()
        assertEquals(4, seen.size)
        assertEquals(null, seen[2])
        assertTrue("got ${seen[3]}", seen[3] is PayrunRecords.Stopped)
        // Coming back does not read by itself: the page offers "Try again".
        lost.value = false
        runCurrent()
        assertEquals(4, seen.size)
        watching.cancel()
    }

    /** What is held is shown without a read; with the signal already gone at opening, the first read is the only one. */
    @Test fun nothingIsReadTwiceWithoutALoss() = runTest {
        var asked = 0
        suspend fun counted(): PayrunRecords { asked += 1; return read() }
        val held = read() as PayrunRecords.Read
        assertEquals(listOf(held), payrunRecordsWhileOpen(held, flowOf(false), ::counted).toList())
        assertEquals(0, asked)
        payrunRecordsWhileOpen(null, flowOf(true, false), ::counted).toList()
        assertEquals(1, asked)
    }

    /** The signal goes during the first read, which still succeeds: the figures are taken down and the page stops. */
    @Test fun aSignalLostDuringTheFirstReadStopsThePage() = runTest {
        val lost = MutableStateFlow(false)
        val answer = CompletableDeferred<Unit>()
        var asked = 0
        val seen = mutableListOf<PayrunRecords?>()
        val watching = launch { payrunRecordsWhileOpen(null, lost) { asked += 1; read().also { if (asked == 1) answer.await() } }.collect { seen += it } }
        runCurrent()
        reads.failing += "$org/expenseItems"
        lost.value = true
        runCurrent()
        answer.complete(Unit)
        runCurrent()
        assertEquals(2, asked)
        assertEquals(listOf(null, PayrunRecords.Read::class, null, PayrunRecords.Stopped::class), seen.map { it?.let { r -> r::class } })
        watching.cancel()
    }

    /** Records held from before are not shown on when the signal has gone in the meantime. */
    @Test fun heldRecordsAreReadAgainWhenTheSignalHasGone() = runTest {
        val held = read() as PayrunRecords.Read
        reads.failing += "$org/expenseItems"
        val seen = payrunRecordsWhileOpen(held, flowOf(true), ::read).toList()
        assertEquals(held, seen.first())
        assertTrue("got ${seen.last()}", seen.last() is PayrunRecords.Stopped)
        // A page already stopped is not read again by itself.
        var asked = 0
        payrunRecordsWhileOpen(null, flowOf(false, true, false, true)) { asked += 1; read() }.toList()
        assertEquals(1, asked)
    }

    /** The bookings or jobs are only the phone's own copy (1.166.0): refused, no connection, or no answer in time. */
    @Test fun bookingsOrJobsOnlyFromThePhonesCopyCountAsFailed() = runTest {
        fun rows(answered: Boolean, failed: Int = 0) = Live.Rows(emptyList(), fromCache = !answered, failedSources = failed, serverAnswered = answered)
        val online = MutableStateFlow(true)
        val bookings = MutableStateFlow<Live?>(rows(answered = true))
        val jobs = MutableStateFlow<Live?>(rows(answered = false))
        val seen = mutableListOf<Boolean?>()
        val watching = launch { payrunBookingsFailed(online, listOf(bookings, jobs), waitMs = 4_000).collect { seen += it } }
        runCurrent()
        advanceTimeBy(3_900)
        assertEquals("the server may still answer", listOf<Boolean?>(null), seen)
        jobs.value = rows(answered = true)
        advanceTimeBy(10_000)
        assertEquals(listOf(null, false), seen)
        // An earlier period's download that never answers, and then does.
        bookings.value = rows(answered = false)
        advanceTimeBy(4_100)
        assertEquals(listOf(null, false, null, true), seen)
        bookings.value = rows(answered = true)
        runCurrent()
        assertEquals(false, seen.last())
        // What the server did answer is still its answer when the connection goes: the records are read again for that.
        online.value = false
        runCurrent()
        assertEquals(false, seen.last())
        jobs.value = rows(answered = false)
        runCurrent()
        assertEquals("no connection to answer it", true, seen.last())
        online.value = true
        jobs.value = rows(answered = true, failed = 1)
        runCurrent()
        assertEquals("refused", true, seen.last())
        watching.cancel()
    }

    /**
     * The company's settings, one document (§7 "Loaded": the server answered it in this session and has not refused it since).
     * After a refusal the last rows are still in the list, and an asked again listener first gives the phone's copy.
     */
    @Test fun settingsThisPhoneRemembersAreNotRead() {
        val source = PlannedSourceStates(1)
        fun read() = source.rows().let { rows -> Live.Rows(rows.documents.map { it.data }, rows.fromCache, rows.failedSources, serverAnswered = rows.serverAnswered) }
        val document = listOf(StoredDocument("orgA", figuresObj("name" to "Acme Build")))
        source.attached(0)
        source.snapshot(0, document, fromCache = true, pendingWrites = false, liveMerge = false)
        assertNull("only the phone's copy", read().readFailed)
        source.snapshot(0, document, fromCache = false, pendingWrites = false, liveMerge = false)
        assertEquals("the server's", false, read().readFailed)
        source.snapshot(0, document, fromCache = true, pendingWrites = true, liveMerge = false)
        assertEquals("with a change of this phone's own", false, read().readFailed)
        source.failed(0, denied = true)
        assertEquals("refused after a good read", true, read().readFailed)
        assertEquals("though it is still held", 1, read().items.size)
        source.attached(0)
        source.snapshot(0, document, fromCache = true, pendingWrites = false, liveMerge = false)
        assertNull("asked again, not answered yet", read().readFailed)
    }

    /** Waited for as the bookings are: a slow answer that comes is an answer, and none in time, or no connection, is a failure. */
    @Test fun settingsAreWaitedForAsTheBookingsAre() = runTest {
        val online = MutableStateFlow(true)
        val settings = MutableStateFlow<Boolean?>(null)
        val seen = mutableListOf<Boolean?>()
        val watching = launch { payrunReadsFailed(online, settings.map { listOf(it) }, waitMs = 4_000).collect { seen += it } }
        runCurrent()
        advanceTimeBy(3_900)
        settings.value = false
        advanceTimeBy(10_000)
        assertEquals("a slow answer that comes", listOf(null, false), seen)
        settings.value = true
        runCurrent()
        assertEquals("refused after a good read", listOf(null, false, true), seen)
        settings.value = null
        advanceTimeBy(4_100)
        assertEquals("only the phone's copy", listOf(null, false, true, null, true), seen)
        settings.value = false
        runCurrent()
        online.value = false
        settings.value = null
        runCurrent()
        assertEquals("no connection to answer it", listOf(false, true), seen.takeLast(2))
        watching.cancel()
    }

    /** One message names all that failed; while the bookings may still come it is not said without them. */
    @Test fun whyThereIsNoSnapshotIsOneMessageOfTheRulebooks() = runTest {
        val whole = read()
        assertTrue(engine.payrunStopped(whole, bookingsFailed = true) is PayrunSnapshotLoad.Stopped)
        assertEquals(strings(), engine.input("reportReadsCheck")["timesheetsFailedNames"])
        assertEquals(JsonPrimitive(true), engine.input("reportReadsCheck")["bookingsFailed"])

        reads.failing += "$org/settings?userId=ollie"
        val lacking = read() as PayrunRecords.Stopped
        assertEquals(JsonPrimitive(false), engine.input("reportReadsCheck")["bookingsFailed"])
        assertEquals(PayrunSnapshotLoad.Loading, engine.payrunStopped(lacking, bookingsFailed = null))
        assertEquals(PayrunSnapshotLoad.Stopped(lacking.message), engine.payrunStopped(lacking, bookingsFailed = false))
        assertTrue(engine.payrunStopped(lacking, bookingsFailed = true) is PayrunSnapshotLoad.Stopped)
        val check = engine.input("reportReadsCheck")
        assertEquals(strings("Ollie Op"), check["timesheetsFailedNames"])
        assertEquals(JsonPrimitive(false), check["payrunRecordsFailed"])
        assertEquals(JsonPrimitive(true), check["bookingsFailed"])

        // The operatives (1.186.0): named with the rest, and waited for the same way.
        assertEquals(PayrunSnapshotLoad.Loading, engine.payrunStopped(lacking, bookingsFailed = true, operativesFailed = null))
        assertTrue(engine.payrunStopped(whole, bookingsFailed = false, operativesFailed = true) is PayrunSnapshotLoad.Stopped)
        assertEquals(setOf("operativesFailed"), engine.input("reportReadsCheck").filterValues { it == JsonPrimitive(true) }.keys)
        assertTrue(engine.payrunStopped(lacking, bookingsFailed = true, operativesFailed = true) is PayrunSnapshotLoad.Stopped)
        assertEquals(setOf("bookingsFailed", "operativesFailed"), engine.input("reportReadsCheck").filterValues { it == JsonPrimitive(true) }.keys)

        // The company's settings, the same way.
        assertEquals(PayrunSnapshotLoad.Loading, engine.payrunStopped(lacking, bookingsFailed = false, settingsFailed = null))
        assertTrue(engine.payrunStopped(whole, bookingsFailed = false, settingsFailed = true) is PayrunSnapshotLoad.Stopped)
        assertEquals(setOf("settingsFailed"), engine.input("reportReadsCheck").filterValues { it == JsonPrimitive(true) }.keys)
        assertTrue(engine.payrunStopped(lacking, bookingsFailed = true, operativesFailed = true, settingsFailed = true) is PayrunSnapshotLoad.Stopped)
        assertEquals(setOf("bookingsFailed", "operativesFailed", "settingsFailed"), engine.input("reportReadsCheck").filterValues { it == JsonPrimitive(true) }.keys)

        // No words, or no answer: the rules could not be loaded, never a Snapshot.
        engine.answers["reportReadsCheck"] = { figuresObj("ready" to true, "failedNames" to JsonArray(emptyList()), "message" to null) }
        assertEquals(PayrunSnapshotLoad.RulesUnavailable, engine.payrunStopped(whole, bookingsFailed = true))
        engine.answers -= "reportReadsCheck"
        assertEquals(PayrunSnapshotLoad.RulesUnavailable, engine.payrunStopped(whole, bookingsFailed = true))
        assertEquals(PayrunSnapshotLoad.RulesUnavailable, engine.payrunStopped(PayrunRecords.RulesUnavailable, bookingsFailed = null))
    }

    /** Wi-Fi with no internet behind it: the phone says online and no list says the signal went, but no answer comes. */
    @Test fun bookingsUnansweredForTooLongCountAsALostSignal() = runTest {
        fun rows(answered: Boolean, lost: Boolean = false) = Live.Rows(emptyList(), fromCache = !answered || lost, failedSources = 0, serverAnswered = answered, signalLost = lost)
        val online = MutableStateFlow(true)
        val bookings = MutableStateFlow<Live?>(rows(answered = true))
        val seen = mutableListOf<Boolean>()
        val watching = launch { payrunSignalLost(online, bookings, flowOf(rows(answered = true)), waitMs = 4_000).collect { seen += it } }
        runCurrent()
        assertEquals(listOf(false), seen)
        // An earlier period: a new download, answered in time.
        bookings.value = rows(answered = false)
        advanceTimeBy(3_900)
        bookings.value = rows(answered = true)
        advanceTimeBy(10_000)
        assertTrue("answered in time: $seen", seen.none { it })
        // And one that is not.
        bookings.value = rows(answered = false)
        advanceTimeBy(4_100)
        assertEquals(listOf(true), seen.filter { it })
        // The connection itself then goes: one more loss, so records read in between are not kept.
        online.value = false
        runCurrent()
        assertEquals(listOf(true, false, true), seen.takeLast(3))
        online.value = true
        bookings.value = rows(answered = true, lost = true)
        runCurrent()
        assertEquals(true, seen.last())
        watching.cancel()
    }
}
