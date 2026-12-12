package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.organizationDayStartMs
import java.time.Instant

/**
 * Known issue #97 c: the "Your figures" card's wait for this week's bookings, on the real packed rulebook (the JVM tests
 * use a canned `bookingLoadStart`). The Monday is `organizationWeekDayKeys`' in the organisation's zone; whether a
 * download holds it is `bookingLoadStart` with that download's start as what is loaded (iOS
 * `CanonicalBusinessEngine.bookingLoadStart`, `organizationWeekStartDayKey(containing:)`).
 */
@RunWith(AndroidJUnit4::class)
class MyProfileFiguresWeekTest {
    private val engine get() = TestEngine.engine

    /** Wednesday 9 December 2026, 09:00 UTC. */
    private val wednesday = Instant.parse("2026-12-09T09:00:00Z").toEpochMilli()

    private fun builder(zone: String) = MyProfileFiguresBuilder(
        engine,
        Session("u1", "ann@test.example", "org-1", "TEST", zone, "operative", JsonObject(emptyMap()), JsonObject(emptyMap())),
    ) { wednesday }

    @Test fun aDownloadFromWednesdayDoesNotHoldMondayAndOneFromMondayDoes() = runBlocking {
        val zone = "Europe/London"
        val b = builder(zone)
        val monday = b.weekStartDayKey()
        assertEquals("2026-12-07", monday)
        val fromWednesday = DownloadStart.From(engine.organizationDayStartMs("2026-12-09", zone)!!)
        val fromMonday = DownloadStart.From(engine.organizationDayStartMs("2026-12-07", zone)!!)
        assertEquals("loaded from Wednesday, needing Monday: the rulebook asks for a reload", false, b.covers(fromWednesday, monday!!))
        assertEquals(true, b.covers(fromMonday, monday))
        assertEquals("the whole collection holds every day", true, b.covers(DownloadStart.From(null), monday))
    }

    /** Auckland is UTC+13 in December: its Monday starts on Sunday in UTC, and that download holds it. */
    @Test fun theMondayAndItsStartAreTheOrganisationsNotUtcs() = runBlocking {
        val zone = "Pacific/Auckland"
        val b = builder(zone)
        val monday = b.weekStartDayKey()!!
        assertEquals("2026-12-07", monday)
        val start = engine.organizationDayStartMs(monday, zone)!!
        assertEquals(Instant.parse("2026-12-06T11:00:00Z").toEpochMilli(), start)
        assertEquals(true, b.covers(DownloadStart.From(start), monday))
        val fromTuesday = engine.organizationDayStartMs("2026-12-08", zone)!!
        assertEquals(false, b.covers(DownloadStart.From(fromTuesday), monday))
    }
}
