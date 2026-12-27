package us.projectplanner.android.ui.overview

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.DailyOverviewState
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.rulebook.OverviewDayWords

class OverviewViewTest {
    private val words = OverviewDayWords("Half-day unbooked", listOf("Standard", "Std + OT", "OT only", "Ann. leave", "Half day"), mapOf("Una Booked" to "UB"))

    /** 1.121.3: the leave rows are the day's own (`leaveRows`), names and slots as given; the names asked for initials. */
    @Test fun leaveRowsAreTheDaysOwn() {
        val day = Json.parseToJsonElement(
            """{"labourHoursText":"0","standardWorkedHoursText":"0","overtimeWorkedHoursText":"0","unbookedNames":["Una Booked"],
            "leaveCoverRows":[{"personName":"Bea Bee"}],"leaveRows":[{"id":"h1","personName":"Ann Leave","slotLabel":"AM 07:30–11:45"}]}""",
        ).jsonObject
        assertEquals(listOf("Una Booked", "Bea Bee", "Ann Leave"), OverviewView.namesWithoutInitials(day))
        val state = DailyOverviewState.Ready("2026-12-08", day, JsonObject(emptyMap()), emptyList(), emptyList(), emptyList(), bankHolidayDayKeys = emptyList(), bankHolidayStatus = HolidayStatus.Loaded, fromCache = false, failedSources = 0)
        val view = OverviewView.from(state, JsonObject(emptyMap()), words)!!
        assertEquals(listOf(LeaveRow("h1", "Ann Leave", "AM 07:30–11:45")), view.leave)
        assertNull("no sum from the rulebook: the screen shows its clock hours", view.overtimeText)
        assertEquals("0", view.overtimeHoursText)
    }

    @Test fun theViewCopiesTheRulebooksAnswer() {
        val day = Json.parseToJsonElement(
            """{"dayLabel":"Tuesday, 8 December 2026","isToday":true,"labourHours":16,"standardWorkedHours":15.5,
            "labourHoursText":"16","standardWorkedHoursText":"15.5","overtimeWorkedHoursText":"0.5",
            "overtimeText":"0.5h","peopleCount":2,"jobsCount":1,"bookedPeopleCount":2,"unbookedCount":1,
            "unbookedNames":["Una Booked"],"officeCount":0,"wfhCount":0,"onSiteCount":2,"leaveCoverRows":[{"id":"lc","personName":"Bea Bee","leaveLabel":"AM","message":"Bea Bee is not booked 13:00–16:00."}],
            "otherGroups":[],"siteSurveyRows":[],"empty":false,
            "jobCards":[{"key":"job-1","jobId":"job-1","jobNumber":"J100","siteName":"High St","isSmallWorks":false,
              "bookedText":"16h booked","peopleCount":1,"people":[{"id":"b1","personKey":"P1","name":"Ollie Op","initials":"OO","subtitle":"07:30–16:00",
              "pillText":"8h","kind":"labour","cell":{"tone":"otOnly"},"overtimeColour":true}]}]}""",
        ).jsonObject
        val state = DailyOverviewState.Ready("2026-12-08", day, JsonObject(emptyMap()), emptyList(), emptyList(), emptyList(), bankHolidayDayKeys = emptyList(), bankHolidayStatus = HolidayStatus.Missing, fromCache = false, failedSources = 1)
        val label = Json.parseToJsonElement("""{"label":"Standard hrs","hint":null}""").jsonObject
        val view = OverviewView.from(state, label, words)!!

        assertEquals("Tuesday, 8 December 2026", view.dayLabel)
        assertTrue(view.isToday)
        // The hours are `dailyOverviewDay`'s own texts (`formatOverviewHours`), never rounded in Kotlin (known issue #115).
        assertEquals("16", view.labourHoursText)
        assertEquals("15.5", view.standardHoursText)
        assertEquals("Standard hrs", view.standardLabel)
        assertNull(view.standardHint)
        assertEquals(listOf("Una Booked"), view.unbookedNames)
        assertEquals("J100", view.jobs.single().jobNumber)
        assertEquals("OO", view.jobs.single().people.single().initials)
        assertEquals("0.5", view.overtimeHoursText)
        assertEquals("Half-day unbooked", view.halfDayUnbookedTitle)
        assertEquals("UB", view.initials["Una Booked"])
        val row = view.jobs.single().people.single()
        assertEquals("P1", row.personKey)
        assertTrue(row.overtimeColour)
        assertEquals("OT only", view.typeLabel(row))
        assertEquals(listOf("Standard", "Std + OT", "OT only", "Half day", null), listOf("standard", "split", "otOnly", "halfDay", "new").map { view.typeLabel(row.copy(tone = it)) })
        assertEquals(1, view.jobs.single().peopleCount)
        assertNull("no leave answer stays 'could not be worked out', never an empty list", view.leave)
        assertTrue("a failing source shows Last updated", view.offline)
        assertTrue("bank holidays that did not load are known, though the page says nothing of them", view.holidaysMissing)
        assertTrue(view.pendingRowIds.isEmpty())

        // "Pending sync" marks (iOS `PendingSyncIndicator`): only with the rulebook's label; without one, no mark.
        val marked = OverviewView.from(state, label, words, pendingRowIds = setOf("b1"), pendingLabel = "Pending sync")!!
        assertEquals(setOf("b1"), marked.pendingRowIds)
        assertEquals("Pending sync", marked.pendingLabel)
        assertTrue(OverviewView.from(state, label, words, pendingRowIds = setOf("b1"), pendingLabel = null)!!.pendingRowIds.isEmpty())
    }

    /** RULEBOOK §6: until the rulebook lets it, or while the bank holidays are coming, nobody is named unbooked and the leave cover waits. */
    @Test fun nobodyIsUnbookedUntilItMayBeSaid() {
        val day = Json.parseToJsonElement(
            """{"labourHoursText":"8","standardWorkedHoursText":"8","overtimeWorkedHoursText":"0","bookedPeopleCount":1,"unbookedCount":2,
            "unbookedNames":["Una Booked","Uma Two"],"leaveCoverRows":[{"id":"lc","personName":"Bea Bee","leaveLabel":"AM","message":"m"}],"empty":false,
            "jobCards":[{"key":"job-1","jobId":"job-1","jobNumber":"J100","siteName":"High St","people":[]}]}""",
        ).jsonObject
        fun state(mayPublish: Boolean, holidays: HolidayStatus) =
            DailyOverviewState.Ready("2026-12-08", day, JsonObject(emptyMap()), emptyList(), emptyList(), emptyList(), bankHolidayDayKeys = emptyList(), bankHolidayStatus = holidays, fromCache = true, failedSources = 0, mayPublish = mayPublish)
        fun view(mayPublish: Boolean, holidays: HolidayStatus) = OverviewView.from(state(mayPublish, holidays), JsonObject(emptyMap()), words)!!
        assertEquals("Home's card shows nothing until the bookings have come", DailyOverviewState.Loading, state(false, HolidayStatus.Loaded).onHome())
        state(true, HolidayStatus.Loaded).let { assertEquals(it, it.onHome()) }
        for (waiting in listOf(view(false, HolidayStatus.Loaded), view(true, HolidayStatus.Loading))) {
            assertEquals(false, waiting.unbookedKnown)
            assertEquals(Triple(0, emptyList<String>(), 0), Triple(waiting.unbookedCount, waiting.unbookedNames, waiting.leaveCover.size))
            assertEquals("the bookings that have come still show", 1, waiting.jobs.size)
        }
        for (known in listOf(HolidayStatus.Loaded, HolidayStatus.Missing).map { view(true, it) }) {
            assertTrue(known.unbookedKnown)
            assertEquals(Triple(2, listOf("Una Booked", "Uma Two"), 1), Triple(known.unbookedCount, known.unbookedNames, known.leaveCover.size))
        }
    }

    /** One booking list came with other days in it and the other did not: nobody can say yet that this day has no bookings. */
    @Test fun aDayIsNotEmptyWhileABookingListWasNotRead() {
        val day = Json.parseToJsonElement("""{"labourHoursText":"0","standardWorkedHoursText":"0","overtimeWorkedHoursText":"0","empty":true,"jobCards":[]}""").jsonObject
        fun view(mayPublish: Boolean, vararg reads: Live.Rows) = OverviewView.from(
            DailyOverviewState.Ready(
                "2026-12-08", day, JsonObject(emptyMap()), emptyList(), emptyList(), emptyList(), bankHolidayDayKeys = emptyList(), bankHolidayStatus = HolidayStatus.Loaded,
                fromCache = !mayPublish, failedSources = 0, mayPublish = mayPublish, bookingReads = reads.toList(),
            ),
            JsonObject(emptyMap()), words,
        )!!
        val came = Live.Rows(emptyList(), fromCache = false, failedSources = 0)
        val waiting = Live.Rows(emptyList(), fromCache = true, failedSources = 0)
        assertEquals(NotRead.WAITING, view(false, waiting, came).bookingsUnread)
        assertEquals(NotRead.FAILED, view(false, came, waiting.copy(failedSources = 1)).bookingsUnread)
        assertNull("both came: no bookings", view(true, came, came).bookingsUnread)
        assertTrue(view(true, came, came).empty)
    }

    /** Row 1784: the firms' bookings were not read, on a day with bookings and on one without. */
    @Test fun theFirmsBookingsThatWereNotReadAreSaidOnEveryDay() {
        for (empty in listOf(true, false)) {
            val day = Json.parseToJsonElement("""{"labourHoursText":"0","standardWorkedHoursText":"0","overtimeWorkedHoursText":"0","empty":$empty,"jobCards":[]}""").jsonObject
            fun view(unread: NotRead?) = OverviewView.from(
                DailyOverviewState.Ready(
                    "2026-12-08", day, JsonObject(emptyMap()), emptyList(), emptyList(), emptyList(), bankHolidayDayKeys = emptyList(), bankHolidayStatus = HolidayStatus.Loaded,
                    fromCache = false, failedSources = 0, subcontractorBookingsUnread = unread,
                ),
                JsonObject(emptyMap()), words,
            )!!
            assertEquals(NotRead.FAILED, view(NotRead.FAILED).subcontractorBookingsUnread)
            assertNull("the people's bookings came", view(NotRead.FAILED).bookingsUnread)
            assertNull(view(null).subcontractorBookingsUnread)
        }
    }

    /** An answer without the hours texts gives no view: the screen says "Couldn't load the rules — try again". */
    @Test fun noHoursTextsMeansNoView() {
        val day = Json.parseToJsonElement(
            """{"dayLabel":"Tuesday","isToday":false,"labourHours":16,"standardWorkedHours":15.5,"jobCards":[]}""",
        ).jsonObject
        val state = DailyOverviewState.Ready("2026-12-08", day, JsonObject(emptyMap()), emptyList(), emptyList(), emptyList(), bankHolidayDayKeys = emptyList(), bankHolidayStatus = HolidayStatus.Loaded, fromCache = false, failedSources = 0)
        val label = Json.parseToJsonElement("""{"label":"Standard hrs"}""").jsonObject
        assertNull(OverviewView.from(state, label, words))
    }

    @Test fun onlyALoadedJobsCardOpensItsPage() {
        // iOS `liveProjectRevampCard` shows "Open project →" only `if let project` (the card's job is loaded).
        val day = Json.parseToJsonElement(
            """{"dayLabel":"Tuesday","isToday":false,"labourHoursText":"0","standardWorkedHoursText":"0","overtimeWorkedHoursText":"0","jobCards":[
              {"key":"job-1","jobId":"job-1","jobNumber":"J100","siteName":"High St","isSmallWorks":false,"bookedText":"","people":[]},
              {"key":"sw-2","jobId":"sw-2","jobNumber":"S2","siteName":"Mill Ln","isSmallWorks":true,"bookedText":"","people":[]},
              {"key":"job-9","jobId":"job-9","jobNumber":"J9","siteName":"Gone","isSmallWorks":false,"bookedText":"","people":[]},
              {"key":"unknown","jobId":null,"jobNumber":"Unknown job","siteName":"","isSmallWorks":false,"bookedText":"","people":[]}]}""",
        ).jsonObject
        val jobs = listOf(
            Json.parseToJsonElement("""{"id":"job-1","collection":"projects"}""").jsonObject,
            Json.parseToJsonElement("""{"id":"sw-2","collection":"smallWorks"}""").jsonObject,
            Json.parseToJsonElement("""{"id":"other","collection":"projects"}""").jsonObject,
        )
        val state = DailyOverviewState.Ready("2026-12-08", day, JsonObject(emptyMap()), emptyList(), emptyList(), emptyList(), bankHolidayDayKeys = emptyList(), bankHolidayStatus = HolidayStatus.Loaded, fromCache = false, failedSources = 0, jobs = jobs)
        val label = Json.parseToJsonElement("""{"label":"Standard hrs"}""").jsonObject
        val view = OverviewView.from(state, label, words)!!
        assertEquals(mapOf("job-1" to "projects", "sw-2" to "smallWorks"), view.jobCollections)
        assertTrue(view.jobs[1].isSmallWorks)
    }
}
