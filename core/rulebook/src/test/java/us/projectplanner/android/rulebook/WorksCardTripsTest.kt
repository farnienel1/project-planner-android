package us.projectplanner.android.rulebook

import org.junit.Assert.assertEquals
import org.junit.Test

/** A list whose calls each carry the roster stays under [SHARED_ARGUMENT_CHARS_PER_TRIP] of it a trip (known issue #12). */
class WorksCardTripsTest {
    @Test fun aLargeRosterGoesFewJobsToATrip() {
        assertEquals(4, tripSizeCarrying(250_000))
        assertEquals(1, tripSizeCarrying(5_000_000))
    }

    @Test fun aSmallRosterIsCappedAtTheUsualTrip() {
        assertEquals(READ_EACH_PER_TRIP, tripSizeCarrying(100))
        assertEquals(READ_EACH_PER_TRIP, tripSizeCarrying(0))
    }
}
