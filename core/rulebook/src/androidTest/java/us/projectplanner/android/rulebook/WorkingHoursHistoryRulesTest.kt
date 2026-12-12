package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Working hours history card's rows (A72) answer from the real packed rulebook as iOS gets them:
 * `payrollPolicyHistoryRows({ state, todayKey })` (iOS `CanonicalBusinessEngine.payrollPolicyHistoryRows(state:todayKey:)`,
 * `Rulebook+WeeklyReport.swift`) over the organisation's policy state, which is `payrollTimePolicyTimeline(orgDocument,
 * todayKey, timeZone)` (iOS `payrollPolicyState(document:)`), as `OrganisationSettingsData` passes it.
 */
@RunWith(AndroidJUnit4::class)
class WorkingHoursHistoryRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    private val oldWeekday = "07:30–16:00 · 30 min unpaid break 12:00–12:30 · 8h paid day"
    private val newWeekday = "07:00–16:00 · 30 min unpaid break 12:00–12:30 · 8.5h paid day"

    private suspend fun defaultPolicy(): JsonObject =
        engine.payrollTimePolicyTimeline(JsonObject(emptyMap()), "2026-12-11", zone)!!["current"]!!.jsonObject

    private suspend fun rows(organization: JsonObject, today: String): List<PayrollPolicyHistoryRow> {
        val state = engine.payrollTimePolicyTimeline(organization, today, zone)!!
        return engine.payrollPolicyHistoryRows(state, today)!!
    }

    private suspend fun scheduledOrganization(): JsonObject {
        val current = defaultPolicy()
        val later = JsonObject(current + ("standardDayStart" to JsonPrimitive("07:00")))
        return JsonObject(
            mapOf(
                "payrollTimePolicy" to current,
                "payrollTimePolicyScheduled" to JsonObject(mapOf("policy" to later, "effectiveFrom" to JsonPrimitive("2027-01-04"))),
            ),
        )
    }

    @Test fun anOrganisationWithNoHistoryHasOneRowInEffectToday() = runTest {
        val row = rows(JsonObject(emptyMap()), "2026-12-11").single()
        assertEquals("1970-01-01", row.effectiveFrom)
        assertEquals("Since records began", row.dates)
        assertEquals(oldWeekday, row.weekday)
        assertEquals("Overtime ×1.5", row.overtime)
        assertEquals("07:30–13:00 counts as 8h, outside ×2 · 30 min paid break 12:00–12:30", row.saturday)
        assertEquals("Every hour ×2 · 30 min paid break 12:00–12:30", row.sunday)
        assertEquals(true, row.inEffectToday)
        assertEquals(false, row.scheduled)
    }

    @Test fun aScheduledChangeIsTheNewestRowAndTodaysRowIsInEffect() = runTest {
        val list = rows(scheduledOrganization(), "2026-12-11")
        assertEquals(listOf("2027-01-04", "1970-01-01"), list.map { it.effectiveFrom })
        assertEquals("Scheduled from 4 Jan 2027", list[0].dates)
        assertEquals(newWeekday, list[0].weekday)
        assertEquals(false to true, list[0].inEffectToday to list[0].scheduled)
        assertEquals("Before 4 Jan 2027", list[1].dates)
        assertEquals(true to false, list[1].inEffectToday to list[1].scheduled)
    }

    @Test fun aScheduledChangeThatIsDueIsInEffectAndNoLongerScheduled() = runTest {
        // The organisation's today reaches the scheduled day: the timeline counts it from its day.
        val list = rows(scheduledOrganization(), "2027-01-04")
        assertEquals("From 4 Jan 2027", list[0].dates)
        assertEquals(true to false, list[0].inEffectToday to list[0].scheduled)
        assertEquals(false to false, list[1].inEffectToday to list[1].scheduled)
    }

    @Test fun anAppliedChangeKeepsTheEarlierHoursAsHistory() = runTest {
        val prior = defaultPolicy()
        val current = JsonObject(prior + ("standardDayStart" to JsonPrimitive("07:00")))
        val organization = JsonObject(
            mapOf(
                "payrollTimePolicy" to current,
                "payrollTimePolicyPrior" to prior,
                "payrollTimePolicyEffectiveFrom" to JsonPrimitive("2026-11-02"),
            ),
        )
        val list = rows(organization, "2026-12-11")
        assertEquals(listOf("From 2 Nov 2026", "Before 2 Nov 2026"), list.map { it.dates })
        assertEquals(listOf(newWeekday, oldWeekday), list.map { it.weekday })
        assertEquals(listOf(true, false), list.map { it.inEffectToday })
        assertEquals(listOf(false, false), list.map { it.scheduled })
    }
}
