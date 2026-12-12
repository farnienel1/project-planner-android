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

class OverviewViewTest {
    @Test fun hoursAreWrittenAsDailyOverviewWritesThem() {
        // web `formatOverviewHours`: two decimals at most, no trailing zeros.
        assertEquals("8", hoursText(8.0))
        assertEquals("6.5", hoursText(6.5))
        assertEquals("38.25", hoursText(38.25))
        assertEquals("7.33", hoursText(7.3333))
        assertEquals("0", hoursText(0.0))
    }

    @Test fun theViewCopiesTheRulebooksAnswer() {
        val day = Json.parseToJsonElement(
            """{"dayLabel":"Tuesday, 8 December 2026","isToday":true,"labourHours":16,"standardWorkedHours":15.5,
            "overtimeText":"0.5h","peopleCount":2,"jobsCount":1,"bookedPeopleCount":2,"unbookedCount":1,
            "unbookedNames":["Una Booked"],"officeCount":0,"wfhCount":0,"onSiteCount":2,"leaveCoverRows":[],
            "otherGroups":[],"siteSurveyRows":[],"empty":false,
            "jobCards":[{"key":"job-1","jobId":"job-1","jobNumber":"J100","siteName":"High St","isSmallWorks":false,
              "bookedText":"16h booked","people":[{"id":"b1","name":"Ollie Op","initials":"OO","subtitle":"07:30–16:00",
              "pillText":"8h","kind":"labour"}]}]}""",
        ).jsonObject
        val state = DailyOverviewState.Ready("2026-12-08", day, JsonObject(emptyMap()), emptyList(), emptyList(), emptyList(), bankHolidayDayKeys = emptyList(), bankHolidayStatus = HolidayStatus.Missing, fromCache = false, failedSources = 1)
        val label = Json.parseToJsonElement("""{"label":"Standard hrs","hint":null}""").jsonObject
        val view = OverviewView.from(state, label, leave = null)

        assertEquals("Tuesday, 8 December 2026", view.dayLabel)
        assertTrue(view.isToday)
        assertEquals(16.0, view.labourHours, 0.0)
        assertEquals("Standard hrs", view.standardLabel)
        assertNull(view.standardHint)
        assertEquals(listOf("Una Booked"), view.unbookedNames)
        assertEquals("J100", view.jobs.single().jobNumber)
        assertEquals("OO", view.jobs.single().people.single().initials)
        assertNull("no leave answer stays 'could not be worked out', never an empty list", view.leave)
        assertTrue("a failing source shows Last updated", view.offline)
        assertTrue("bank holidays that did not load show a notice", view.holidaysMissing)
        assertTrue(view.pendingRowIds.isEmpty())

        // "Pending sync" marks (iOS `PendingSyncIndicator`): only with the rulebook's label; without one, no mark.
        val marked = OverviewView.from(state, label, leave = null, pendingRowIds = setOf("b1"), pendingLabel = "Pending sync")
        assertEquals(setOf("b1"), marked.pendingRowIds)
        assertEquals("Pending sync", marked.pendingLabel)
        assertTrue(OverviewView.from(state, label, leave = null, pendingRowIds = setOf("b1"), pendingLabel = null).pendingRowIds.isEmpty())
    }

    @Test fun onlyALoadedJobsCardOpensItsPage() {
        // iOS `liveProjectRevampCard` shows "Open project →" only `if let project` (the card's job is loaded).
        val day = Json.parseToJsonElement(
            """{"dayLabel":"Tuesday","isToday":false,"jobCards":[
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
        val view = OverviewView.from(state, label, leave = emptyList())
        assertEquals(mapOf("job-1" to "projects", "sw-2" to "smallWorks"), view.jobCollections)
        assertTrue(view.jobs[1].isSmallWorks)
    }
}
