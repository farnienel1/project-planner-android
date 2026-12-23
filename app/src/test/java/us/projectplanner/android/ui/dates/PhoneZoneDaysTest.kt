package us.projectplanner.android.ui.dates

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import us.projectplanner.android.data.LeaveDayColours
import us.projectplanner.android.ui.leave.AnnualLeaveViewModel
import us.projectplanner.android.ui.materials.MaterialsFormat
import us.projectplanner.android.ui.pay.PayFormat
import us.projectplanner.android.ui.people.PersonViewModel
import us.projectplanner.android.ui.schedule.JobDayList
import us.projectplanner.android.ui.schedule.ScheduleFormat

/**
 * Launch checklist 6.6: the phone set to another time zone still shows the organisation's days. Each test runs with the
 * JVM's default zone (the phone's zone) set to Kiritimati (UTC+14) and Pago Pago (UTC−11), for a UK organisation
 * (`organizationTimeZone("GB")` = Europe/London). The moments are half an hour either side of London's midnight, so a
 * day worked out in the phone's zone would be a different day.
 *
 * Today comes from the rulebook's `dayKeyInOrganizationZone` (iOS `OrganizationRulebookContext.dayKey`); here the
 * rulebook's answers are [CannedDays]'s, produced by node from the packed script.
 *
 * What would really fail on a phone-zone bug: [momentsAreShownInTheOrganisationsZoneInEveryPhoneZone] (a moment shown
 * in the phone's zone gives another day or time). The day-label, today-mark and Date Overview tests guard formatting and
 * plumbing only: they format day keys the rulebook already gave, which no zone can move, so they pin today's behaviour
 * rather than prove the zone is right.
 */
class PhoneZoneDaysTest {
    private val london = "Europe/London"

    /** 2026-12-11T23:30:00Z: 23:30 on 11 Dec in London; already 12 Dec (13:30) in Kiritimati. */
    private val lateOn11th = 1_797_031_800_000L

    /** 2026-12-12T00:30:00Z: 00:30 on 12 Dec in London; still 11 Dec (13:30) in Pago Pago. */
    private val earlyOn12th = 1_797_035_400_000L

    @Test fun theChosenMomentsReallyFallOnAnotherDayInThePhonesZone() {
        // The control: if the code under test used the phone's zone, these are the days it would show.
        PhoneZone.during(PhoneZone.KIRITIMATI) {
            assertEquals(LocalDate.parse("2026-12-12"), Instant.ofEpochMilli(lateOn11th).atZone(ZoneId.systemDefault()).toLocalDate())
        }
        PhoneZone.during(PhoneZone.PAGO_PAGO) {
            assertEquals(LocalDate.parse("2026-12-11"), Instant.ofEpochMilli(earlyOn12th).atZone(ZoneId.systemDefault()).toLocalDate())
        }
        assertEquals(LocalDate.parse("2026-12-11"), Instant.ofEpochMilli(lateOn11th).atZone(ZoneId.of(london)).toLocalDate())
        assertEquals(LocalDate.parse("2026-12-12"), Instant.ofEpochMilli(earlyOn12th).atZone(ZoneId.of(london)).toLocalDate())
    }

    @Test fun theRestoredZoneIsThePhonesOwnAgain() {
        val before = java.util.TimeZone.getDefault()
        PhoneZone.during(PhoneZone.KIRITIMATI) { assertEquals(PhoneZone.KIRITIMATI, java.util.TimeZone.getDefault().id) }
        assertEquals(before, java.util.TimeZone.getDefault())
    }

    @Test fun todayIsTheOrganisationsInEveryPhoneZone() = runTest {
        for (phone in PhoneZone.FAR + "Europe/London") {
            PhoneZone.during(phone) {
                // Daily Overview's Date Overview picker, My Schedule, the job grid, leave, materials and pay all take today
                // from `dayKeyInOrganizationZone(now, organisation zone)`; Date Overview's bounds are that, through PickedDay.
                val late = PickedDay.dateOverviewBounds(CannedDays(), "2026-12-11T23:30:00.000Z", london)!!
                assertEquals(phone, "2026-12-11", late.todayKey)
                val midnight = PickedDay.dateOverviewBounds(CannedDays(), "2026-12-12T00:00:00.000Z", london)!!
                assertEquals(phone, "2026-12-12", midnight.todayKey)
                // A New Zealand organisation on a phone in Pago Pago: 11:30Z on 12 Dec is the 13th in Auckland.
                val auckland = PickedDay.dateOverviewBounds(CannedDays(), "2026-12-12T11:30:00.000Z", "Pacific/Auckland")!!
                assertEquals(phone, "2026-12-13", auckland.todayKey)
            }
        }
    }

    @Test fun dayLabelsAreTheDayKeysOwnInEveryPhoneZone() {
        for (phone in PhoneZone.FAR) {
            PhoneZone.during(phone) {
                // My Schedule, Daily Overview, the job grid and its day list.
                assertEquals(phone, "Friday, 11 Dec", ScheduleFormat.dayTitle("2026-12-11"))
                assertEquals(phone, "Fri 11 Dec", ScheduleFormat.shortDay("2026-12-11"))
                assertEquals(phone, "Fri · 11 Dec", ScheduleFormat.listDay("2026-12-11"))
                assertEquals(phone, "Sat", ScheduleFormat.weekday("2026-12-12"))
                assertEquals(phone, "12", ScheduleFormat.dayNumber("2026-12-12"))
                assertEquals(phone, "7 Dec – 13 Dec", ScheduleFormat.range("2026-12-07", "2026-12-13"))
                assertEquals(phone, "11 Dec 2026", ScheduleFormat.fullDay("2026-12-11"))
                // The materials week strip.
                assertEquals(phone, "Fri", MaterialsFormat.weekday("2026-12-11"))
                assertEquals(phone, "11", MaterialsFormat.dayNumber("2026-12-11"))
                assertEquals(phone, "7 – 13 Dec 2026", MaterialsFormat.weekRange(listOf("2026-12-07", "2026-12-13")))
                // Timesheets and overtime ranges.
                assertEquals(phone, "11 Dec 2026", PayFormat.day("2026-12-11"))
                assertEquals(phone, "29 Dec 2025 – 4 Jan 2026", PayFormat.compactRun("2025-12-29", "2026-01-04"))
                // Annual leave rows.
                assertEquals(phone, "11 Dec 2026", AnnualLeaveViewModel.day("2026-12-11"))
            }
        }
    }

    @Test fun momentsAreShownInTheOrganisationsZoneInEveryPhoneZone() {
        for (phone in PhoneZone.FAR) {
            PhoneZone.during(phone) {
                // Materials "last sent", a timesheet's exported stamp, a person's "last active".
                assertEquals(phone, "11 Dec 2026 at 23:30", MaterialsFormat.moment(lateOn11th.toDouble(), london))
                assertEquals(phone, "12 Dec 2026 at 00:30", MaterialsFormat.moment(earlyOn12th.toDouble(), london))
                assertEquals(phone, "11 Dec, 23:30", PayFormat.stamp(lateOn11th.toDouble(), london, "2026-12-11"))
                assertEquals(phone, "12 Dec, 00:30", PayFormat.stamp(earlyOn12th.toDouble(), london, "2026-12-12"))
                assertEquals(phone, "11 Dec 2026 at 23:30", PersonViewModel.lastActive(lateOn11th, london))
                assertEquals(phone, "12 Dec 2026 at 00:30", PersonViewModel.lastActive(earlyOn12th, london))
                // The same moment for a New Zealand organisation is the next day there (NZDT, UTC+13).
                assertEquals(phone, "12 Dec 2026 at 12:30", PersonViewModel.lastActive(lateOn11th, "Pacific/Auckland"))
            }
        }
    }

    @Test fun theTodayMarkIsOnTheOrganisationsToday() {
        val week = listOf("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13")
        for (phone in PhoneZone.FAR) {
            PhoneZone.during(phone) {
                // Annual leave calendars: the organisation's today, from the rulebook, is the only cell marked.
                val kinds = week.associateWith { buildJsonObject { put("kind", JsonPrimitive("none")) } }
                val cells = AnnualLeaveViewModel.dayCells(kinds, todayKey = "2026-12-11", colours = week.associateWith { LeaveDayColours("none", "selected") })
                assertEquals(phone, listOf("2026-12-11"), cells.filter { it.isToday }.map { it.dayKey })
                assertEquals(phone, (7..13).toList(), cells.map { it.day })
                // The job page's day list: today opens first and is the only "today" card.
                assertEquals(phone, listOf("2026-12-11"), JobDayList.initiallyOpen(week, "2026-12-11"))
                val days = JobDayList.days(week, "2026-12-11", emptyList(), emptyList(), emptySet()) { _, _ -> false }
                assertEquals(phone, listOf("2026-12-11"), days.filter { it.today }.map { it.dayKey })
            }
        }
    }

    @Test fun aPhoneZoneBugWouldHaveShownAnotherDay() {
        // What this suite guards against, spelled out: the same moment read in the phone's zone names another day.
        PhoneZone.during(PhoneZone.KIRITIMATI) {
            val phoneDay = Instant.ofEpochMilli(lateOn11th).atZone(ZoneId.systemDefault()).toLocalDate().toString()
            assertNotEquals(PersonViewModel.lastActive(lateOn11th, london)?.substringBefore(" at"), ScheduleFormat.fullDay(phoneDay))
        }
    }
}
