package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The "Another booking this day" wrappers (SecondBookingRules.kt, RULEBOOK 1.137.0 P370) answer from the real packed
 * rulebook. Inputs and answers are the cross-platform contract's `secondBookingPrompt` / `secondBookingTimeLabel`
 * entries (web lib/canonical/cross-platform-contract.json), plus the RULEBOOK's own examples.
 */
@RunWith(AndroidJUnit4::class)
class SecondBookingRulesTest {
    private val engine get() = TestEngine.engine

    private val title = "Another booking this day"

    @Test fun anAmAtAJobAddingPmAsks() = runTest {
        val input = objOf(
            """{"existing":[{"id":"MB1","collection":"managerSiteBookings","personId":"u1","dayKey":"2026-12-21","timeSlot":"AM","locationType":"project","locationId":"job-1"}],""" +
                """"request":{"requestId":"r","personId":"U1","dayKey":"2026-12-21","timeSlot":"PM","locationType":"office"},""" +
                """"places":[{"id":"JOB-1","jobNumber":"C123","siteName":"Station Rd"}]}""",
        )
        assertEquals(
            SecondBookingPrompt(true, title, "You already have:\n• AM — C123 Station Rd\n\nAdd: PM?"),
            answered(engine.secondBookingPrompt(input)).value,
        )
    }

    @Test fun anOverlapIsTheOrangeRowInstead() = runTest {
        val input = objOf(
            """{"existing":[{"id":"MB1","collection":"managerSiteBookings","personId":"u1","dayKey":"2026-12-21","timeSlot":"FULL_DAY","locationType":"project","locationId":"job-1"}],""" +
                """"request":{"requestId":"r","personId":"U1","dayKey":"2026-12-21","timeSlot":"PM","locationType":"office"}}""",
        )
        assertEquals(SecondBookingPrompt(false, title, ""), answered(engine.secondBookingPrompt(input)).value)
    }

    @Test fun aLabourBookingNeverAsksOrStopsTheQuestion() = runTest {
        val only = objOf(
            """{"existing":[{"id":"MB1","collection":"bookings","personId":"u1","dayKey":"2026-12-21","timeSlot":"AM","locationType":"project","locationId":"job-1"}],""" +
                """"request":{"requestId":"r","personId":"U1","dayKey":"2026-12-21","timeSlot":"PM","locationType":"office"}}""",
        )
        assertEquals(SecondBookingPrompt(false, title, ""), answered(engine.secondBookingPrompt(only)).value)
        val both = objOf(
            """{"existing":[{"id":"MB1","collection":"managerSiteBookings","personId":"u1","dayKey":"2026-12-21","timeSlot":"AM","locationType":"project","locationId":"job-1"},""" +
                """{"id":"L1","collection":"bookings","personId":"u1","dayKey":"2026-12-21","timeSlot":"FULL_DAY","locationType":"project","locationId":"job-1"}],""" +
                """"request":{"requestId":"r","personId":"U1","dayKey":"2026-12-21","timeSlot":"PM","locationType":"office"}}""",
        )
        assertEquals(
            SecondBookingPrompt(true, title, "You already have:\n• AM — Site\n\nAdd: PM?"),
            answered(engine.secondBookingPrompt(both)).value,
        )
    }

    @Test fun customHoursNoBreakACustomPlaceAndAnUnknownJob() = runTest {
        val input = objOf(
            """{"existing":[{"id":"MB2","collection":"managerSiteBookings","personId":"U1","dayKey":"2026-12-21","timeSlot":"CUSTOM_HOURS","workStartTime":"07:00","workEndTime":"09:00","isBreakRemoved":true,"locationType":"custom","customLocationName":"Depot"},""" +
                """{"id":"MB3","collection":"managerSiteBookings","personId":"U1","dayKey":"2026-12-21","timeSlot":"CUSTOM_HOURS","workStartTime":"17:00","workEndTime":"18:00","locationType":"project","locationId":"gone"}],""" +
                """"request":{"requestId":"r","personId":"U1","dayKey":"2026-12-21","timeSlot":"CUSTOM_HOURS","locationType":"working_from_home","workStartTime":"10:00","workEndTime":"12:00"}}""",
        )
        assertEquals(
            SecondBookingPrompt(true, title, "You already have:\n• 07:00–09:00 · no break — Depot\n• 17:00–18:00 — Site\n\nAdd: 10:00–12:00?"),
            answered(engine.secondBookingPrompt(input)).value,
        )
    }

    @Test fun aRequestWithNoPersonOrDayIsNoQuestionNotNoAnswer() = runTest {
        assertEquals(Answered<SecondBookingPrompt>(null), engine.secondBookingPrompt(objOf("""{"request":{"dayKey":"2026-12-21"}}""")))
    }

    @Test fun theLabelsAndWords() = runTest {
        assertEquals("7:30 AM–4:00 PM", engine.secondBookingTimeLabel(objOf("""{"workStartTime":"7:30 AM","workEndTime":"4:00 PM"}""")))
        assertEquals("Custom", engine.secondBookingTimeLabel(objOf("""{"timeSlot":"EVENING"}""")))
        assertEquals("Working From Home", engine.secondBookingPlaceLabel(objOf("""{"locationType":"working_from_home"}"""), emptyList()))
        assertEquals(
            "C123 Station Rd",
            engine.secondBookingPlaceLabel(objOf("""{"locationType":"project","locationId":"job-1"}"""), objsOf("""[{"id":"JOB-1","jobNumber":"C123","siteName":"Station Rd"}]""")),
        )
        assertEquals("C123 Station Rd", engine.clashJobPlaceLabel(objOf("""{"id":"JOB-1","jobNumber":"C123","siteName":"Station Rd"}""")))
        assertEquals("Deleted job", engine.bookingJobLabel(null))
        assertEquals(title, engine.secondBookingTitle())
        assertEquals("Add booking", engine.secondBookingAddLabel())
        assertEquals("Cancel", engine.secondBookingCancelLabel())
    }
}
