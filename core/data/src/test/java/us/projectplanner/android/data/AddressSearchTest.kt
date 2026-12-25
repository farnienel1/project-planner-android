package us.projectplanner.android.data

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    /** Android 10 to 12: the search holds its thread; the save goes on all the same. */
    @Test
    fun aSearchThatHoldsItsThreadIsNotWaitedFor() {
        val freed = CountDownLatch(1)
        val started = System.nanoTime()
        assertNull(runBlocking { PhoneAddressSearch.noLongerThan(50) { freed.await(20, TimeUnit.SECONDS) } })
        assertTrue((System.nanoTime() - started) / 1_000_000 < 10_000)
        freed.countDown()
        assertEquals("found", runBlocking { PhoneAddressSearch.noLongerThan(10_000) { "found" } })
    }

    @Test
    fun aCountryThePhoneCannotReadIsLeftOut() {
        assertEquals("IE", PhoneAddressSearch.regionOrNone(" ie "))
        assertEquals("", PhoneAddressSearch.regionOrNone("United Kingdom"))
        assertEquals("", PhoneAddressSearch.regionOrNone(""))
    }
}
