package us.projectplanner.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which of the phone's answers to an address search is taken (Company details' map, P111 e). */
class AddressSearchTest {
    private val manchester = FoundPlace(53.48, -2.24)

    @Test
    fun theFirstPlaceInTheCompanysOwnCountryIsTaken() {
        val found = listOf(MapAnswer("US", FoundPlace(42.99, -71.45)), MapAnswer("GB", manchester), MapAnswer("GB", FoundPlace(51.5, -0.12)))
        assertEquals(manchester, PhoneAddressSearch.placeIn("gb", found))
    }

    @Test
    fun aPlaceAbroadOrWithoutAPositionIsNotOne() {
        assertNull(PhoneAddressSearch.placeIn("GB", listOf(MapAnswer("US", manchester), MapAnswer(null, manchester), MapAnswer("GB", null))))
        assertNull(PhoneAddressSearch.placeIn("GB", emptyList()))
    }

    @Test
    fun aCountryThePhoneCannotReadIsLeftOut() {
        assertEquals("IE", PhoneAddressSearch.regionOrNone(" ie "))
        assertEquals("", PhoneAddressSearch.regionOrNone("United Kingdom"))
        assertEquals("", PhoneAddressSearch.regionOrNone(""))
    }
}
