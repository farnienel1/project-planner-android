package us.projectplanner.android.ui.site

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.MapPoint

/** Where the site map opens before anything is tapped: close on the office, wide on the country's capital. */
class OpeningAreaTest {
    private val office = MapPoint(25.2, 55.3)
    private val capital = MapPoint(24.45, 54.38)

    @Test fun theOfficesOwnPinIsShownFromCloseBy() {
        val area = openingArea(office, capital)
        assertEquals(office, area.centre)
        assertTrue("closer than a country's view", area.latitudeSpan < openingArea(null, capital).latitudeSpan)
    }

    /** Fails without the fix: the map of a company in Dubai opened on London. */
    @Test fun withNoOfficePinItOpensOnTheCapital() = assertEquals(capital, openingArea(null, capital).centre)

    @Test fun withNeitherItOpensOnLondon() = assertEquals(51.5, openingArea(null, null).centre.latitude, 0.1)
}
