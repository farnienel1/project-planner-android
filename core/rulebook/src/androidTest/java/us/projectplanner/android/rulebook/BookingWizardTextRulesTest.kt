package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The 1.125.0 booking wizard and save words (BookingWizardRules.kt, BookingSaveTextRules.kt) answer from the real
 * packed rulebook through their wrappers. The expected answers were taken with node from the same pack. iOS has not
 * synced 1.125.0: its hand-off names `ScheduleOperativeView` (people, Full day, totals), `BookingConflictRowsView`
 * (clash row) and `ScheduleBookingSaveOutcome` (outcome) as the Swift these replace.
 */
@RunWith(AndroidJUnit4::class)
class BookingWizardTextRulesTest {
    private val engine get() = TestEngine.engine

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test fun schedulablePeopleAreTheRulebooksRows() = runTest {
        val people = engine.schedulablePeople(
            operatives = listOf(
                obj("""{"id":"OP-1","firstName":"Ann","lastName":"Ay","email":"ann@x.test","isActive":true}"""),
                obj("""{"id":"OP-2","firstName":"Old","lastName":"Gone","email":"old@x.test","isActive":false}"""),
            ),
            users = listOf(obj("""{"id":"U-2","firstName":"Max","surname":"Mo","email":"max@x.test","role":"manager"}""")),
            jobId = "job-1",
            bookings = listOf(obj("""{"operativeId":"OP-1","projectId":"job-1","status":"Confirmed"}""")),
        )!!
        assertEquals(
            listOf(
                SchedulablePersonRow("OP-1", null, "operative", "Ann Ay", "ann@x.test", "Operative", null, "—", listOf("OP-1"), true),
                SchedulablePersonRow("U-2", "U-2", "manager", "Max Mo", "max@x.test", "Manager", null, "—", listOf("U-2"), false),
            ),
            people,
        )
        assertEquals("manager", engine.schedulablePersonKind(obj("""{"id":"U-2","role":"manager"}"""))?.value)
        assertEquals("operative", engine.schedulablePersonKind(obj("""{"id":"U-3","role":"operative"}"""))?.value)
    }

    @Test fun fullDayNeedsAStandardWindowOnEveryChosenDay() = runTest {
        // The default working hours (`parsePayrollPolicy(null)`, taken with node: Monday–Friday 07:30–16:00).
        val policy = obj(DEFAULT_POLICY)
        assertEquals(true, engine.canBookStandardDayWindow(policy, listOf("2026-12-14", "2026-12-15"), ZONE))
        assertEquals(false, engine.canBookStandardDayWindow(policy, listOf("2026-12-14", "2026-12-19"), ZONE))
        assertEquals(false, engine.canBookStandardDayWindow(policy, emptyList(), ZONE))
        assertEquals(false, engine.canBookStandardDayWindow(null, listOf("2026-12-14"), ZONE))
    }

    @Test fun customHoursAreTheRulebooksFieldsOrItsRefusal() = runTest {
        val same = engine.customHoursBookingFields("07:00", "16:00", isBreakRemoved = true, chosenMultiplier = 1.5, organizationMultiplier = 1.5)
        assertEquals(
            CustomHoursFields.Ok(obj("""{"timeSlot":"CUSTOM_HOURS","workStartTime":"07:00","workEndTime":"16:00","isBreakRemoved":true}""")),
            same,
        )
        val own = engine.customHoursBookingFields("07:00", "16:00", isBreakRemoved = false, chosenMultiplier = 2.0, organizationMultiplier = 1.5)
        assertEquals(2.0, (own as CustomHoursFields.Ok).otMultiplierOverride)
        assertEquals(
            CustomHoursFields.Refused("Choose an end time after the start time."),
            engine.customHoursBookingFields("16:00", "07:00", isBreakRemoved = false, chosenMultiplier = null, organizationMultiplier = null),
        )
        assertEquals("Choose a start and an end time.", engine.customHoursMissingMessage())
        assertEquals("Choose an end time after the start time.", engine.customHoursOrderMessage())
    }

    @Test fun theHoursTotalsAreTheRulebooks() = runTest {
        val totals = engine.scheduleBookingHoursTotals(
            obj(
                """{"dayKeys":["2026-12-14","2026-12-15"],"choice":{"timeSlot":"FULL DAY"},"people":[{"personId":"a"},{"personId":"b","dayKeys":["2026-12-14"]}],"policy":null,"timeZone":"$ZONE"}""",
            ),
        )!!
        assertEquals(
            ScheduleHoursTotals(
                totalPaidHours = 24.0, totalText = "24 hours", shifts = 3, shiftsText = "3 shifts", paidHoursPerDay = 8.0, paidHoursPerDayText = "8",
                people = listOf(ScheduleHoursPersonTotal("a", 16.0, "16", 2), ScheduleHoursPersonTotal("b", 8.0, "8", 1)),
            ),
            totals,
        )
    }

    @Test fun aClashRowIsWordedByTheRulebook() = runTest {
        val booking = obj("""{"dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"08:00","workEndTime":"12:00","job":{"jobNumber":"C2","siteName":"Two"}}""")
        assertEquals(BookingClashRow(listOf("08:00–12:00 · C2 Two"), "Already booked · 08:00–12:00 · C2 Two"), engine.bookingClashRowText(listOf(booking), null))
        assertEquals(BookingClashRow(emptyList(), "Already booked · overlaps another booking that day"), engine.bookingClashRowText(emptyList(), null))
        assertEquals(
            "Already booked · Full day · Another job",
            engine.bookingClashRowText(listOf(obj("""{"dayKey":"2026-12-14","timeSlot":"FULL DAY"}""")), null)?.detail,
        )
        assertEquals("08:00–12:00", engine.bookingClashTimeText(booking, null))
        assertEquals("C2 Two", engine.bookingClashPlaceText(booking))
        assertEquals("Another job", engine.bookingClashPlaceText(JsonObject(emptyMap())))
        assertEquals("Already booked", engine.bookingAlreadyBookedLabel())
        assertEquals("Another job", engine.bookingClashOtherJobLabel())
        assertEquals("overlaps another booking that day", engine.bookingClashOverlapText())
        assertEquals(3, engine.bookingClashLinesMax())
    }

    @Test fun theSaveOutcomeIsTheRulebooks() = runTest {
        val saved = BookingSaveResultInput(BookingSaveResultStatus.SAVED)
        assertEquals(
            BookingSaveOutcomeText("confirmed", "Booking Confirmed", "Operatives have been successfully booked.", clearsSelection = true, closesScreen = true),
            engine.bookingSaveOutcome(listOf(saved), everyClashingDayDropped = false)?.value,
        )
        assertEquals(
            BookingSaveOutcomeText("savedWithProblem", "Some bookings not saved", "This booking could not be saved.", clearsSelection = false, closesScreen = false),
            engine.bookingSaveOutcome(listOf(saved, BookingSaveResultInput(BookingSaveResultStatus.REFUSED)), everyClashingDayDropped = false)?.value,
        )
        assertEquals(
            "Nothing booked. Every clashing day was dropped.",
            engine.bookingSaveOutcome(emptyList(), everyClashingDayDropped = true)?.value?.message,
        )
        assertEquals("Booking saved", engine.bookingSaveOutcome(listOf(saved), everyClashingDayDropped = false, edit = true)?.value?.title)
        // A save still running is no outcome yet: answered, with nothing in it.
        val running = engine.bookingSaveOutcome(listOf(BookingSaveResultInput(BookingSaveResultStatus.ALREADY_SAVING)), everyClashingDayDropped = false)
        assertNull(running!!.value)
        assertEquals("Booking Confirmed", engine.bookingConfirmedTitle())
        assertEquals("This booking could not be saved.", engine.bookingNotSavedMessage())
        assertEquals("Booking saved.", engine.bookingEditSavedMessage())
        assertEquals("Saved on this phone. Pending sync — the server has not confirmed it yet.", engine.pendingSyncMessage())
    }

    /** RULEBOOK §37, 1.200.0: with whose booking each result is, the words name who was refused, why, and who is saved. */
    @Test fun aPartlyRefusedSaveNamesWhoWasRefusedAndWhoIsSaved() = runTest {
        fun result(status: String, label: String?, message: String? = null) = BookingSaveResultInput(status, message, label)
        suspend fun outcome(vararg results: BookingSaveResultInput, edit: Boolean = false) =
            engine.bookingSaveOutcome(results.toList(), everyClashingDayDropped = false, edit = edit)?.value
        assertEquals(
            BookingSaveOutcomeText(
                "savedWithProblem", "Some bookings not saved",
                "Ben Cole: This booking could not be saved. Cy Dale: Changed on another device — not replaced. " +
                    "Already saved: Ann Admin; Di Ede. The rest were not saved.",
                clearsSelection = false, closesScreen = false,
            ),
            outcome(
                result(BookingSaveResultStatus.SAVED, "Ann Admin"), result(BookingSaveResultStatus.REFUSED, "Ben Cole"),
                result(BookingSaveResultStatus.REFUSED, "Cy Dale", "Changed on another device — not replaced."), result(BookingSaveResultStatus.QUEUED, "Di Ede"),
            ),
        )
        val (monday, tuesday) = listOf("2026-12-14", "2026-12-15").map { "Ann Admin — " + engine.timesheetChangeDayLabel(it) }
        assertEquals(
            "Ann Admin — Mon 14 Dec; Ann Admin — Tue 15 Dec: Refused",
            outcome(result(BookingSaveResultStatus.REFUSED, monday, "Refused"), result(BookingSaveResultStatus.REFUSED, tuesday, "Refused"))?.message,
        )
        // A firm's day without an answer beside a refused one: not called saved, nor not saved.
        val unknown = engine.subcontractorBookingUnknownMessage()!!
        assertEquals(
            "Acme — Tue 15 Dec: $unknown Acme — Wed 16 Dec: No access. Already saved: Acme — Mon 14 Dec.",
            outcome(
                result(BookingSaveResultStatus.SAVED, "Acme — Mon 14 Dec"), result(BookingSaveResultStatus.REFUSED, "Acme — Tue 15 Dec", unknown),
                result(BookingSaveResultStatus.REFUSED, "Acme — Wed 16 Dec", "No access."),
            )?.message,
        )
        // Changing one booking: only why, and the screen closes as before.
        assertEquals(
            BookingSaveOutcomeText("savedWithProblem", "Booking not saved", "No access.", clearsSelection = true, closesScreen = true),
            outcome(result(BookingSaveResultStatus.SAVED, null), result(BookingSaveResultStatus.REFUSED, null, "No access."), edit = true),
        )
    }

    @Test fun theRefusalWordsAreTheRulebooks() = runTest {
        val words = engine.bookingRefusalWords()!!
        assertEquals("Not replaced — you can no longer remove the existing booking.", engine.onlineReplaceFailureMessage("permission-denied"))
        assertEquals(
            "This booking could not be saved: the app could not tell who it is for. Close the screen, let the people list load, and try again.",
            words.personUnresolved,
        )
        assertEquals("The existing booking was already removed on another device — not replaced.", engine.onlineReplaceFailureMessage("not-found"))
    }

    private companion object {
        const val ZONE = "Europe/London"
        const val DEFAULT_POLICY =
            """{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"standardPaidHours":8,"breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,"saturday":{"allHoursAtMultiplierMode":false,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"13:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true},"sunday":{"allHoursAtMultiplierMode":true,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"16:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true}}"""
    }
}
