package us.projectplanner.android.rulebook

import org.junit.Assert.assertEquals
import org.junit.Test

/** The manager-name trips stay under [MANAGER_NAMES_CHARS_PER_TRIP] of roster (known issue #12). */
class WorksCardTripsTest {
    @Test fun aLargeRosterGoesFewJobsToATrip() {
        assertEquals(4, managerNamesPerTrip(250_000))
        assertEquals(1, managerNamesPerTrip(5_000_000))
    }

    @Test fun aSmallRosterIsCappedAtTheUsualTrip() {
        assertEquals(READ_EACH_PER_TRIP, managerNamesPerTrip(100))
        assertEquals(READ_EACH_PER_TRIP, managerNamesPerTrip(0))
    }
}
