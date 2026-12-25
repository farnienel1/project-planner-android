package us.projectplanner.android.data

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A place an address search found. */
data class FoundPlace(val latitude: Double, val longitude: Double)

/**
 * Looks a written address up on the phone's own map service (iOS `GeocodingCacheService`, which asks Apple's). Which
 * address is looked up, and what is stored when nothing is found, is the rulebook's.
 */
fun interface AddressSearch {
    /** The place of [address] in the country [countryCode] ("GB"); null when nothing was found or the search could not be reached. */
    suspend fun find(address: String, countryCode: String): FoundPlace?
}

/** One answer of the phone's map service: its country ("GB") and where it is, if it says. */
internal data class MapAnswer(val countryCode: String?, val place: FoundPlace?)

/** [AddressSearch] with Android's `Geocoder`: free and without a key. A phone without Google's services may have none. */
class PhoneAddressSearch(private val context: Context, private val timeoutMs: Long = TIMEOUT_MS) : AddressSearch {
    override suspend fun find(address: String, countryCode: String): FoundPlace? {
        if (address.isBlank() || !Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.Builder().setLanguage("en").setRegion(regionOrNone(countryCode)).build())
        val found = noLongerThan(timeoutMs) { ask(geocoder, address) } ?: return null
        return placeIn(countryCode, found.map { MapAnswer(it.countryCode, if (it.hasLatitude() && it.hasLongitude()) FoundPlace(it.latitude, it.longitude) else null) })
    }

    private suspend fun ask(geocoder: Geocoder, address: String): List<Address> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            suspendCancellableCoroutine { waiting ->
                geocoder.getFromLocationName(address, MOST_ASKED, object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) = waiting.resume(addresses.toList())
                    override fun onError(errorMessage: String?) = waiting.resume(emptyList())
                })
            }
        } else {
            withContext(Dispatchers.IO) {
                try {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocationName(address, MOST_ASKED).orEmpty()
                } catch (_: IOException) {
                    emptyList()
                }
            }
        }

    internal companion object {
        /** A save waits no longer than this for the map; then it is as if nothing was found. */
        const val TIMEOUT_MS = 8_000L
        const val MOST_ASKED = 5

        private val asking = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /**
         * [work]'s answer, or null after [limitMs]. On Android 10 to 12 the phone's search holds its thread until it answers,
         * and no time limit stops that: it runs on its own, and whoever waits goes on.
         */
        suspend fun <T : Any> noLongerThan(limitMs: Long, work: suspend () -> T): T? {
            val answer = asking.async { work() }
            return try {
                withTimeoutOrNull(limitMs) { answer.await() }
            } finally {
                answer.cancel()
            }
        }

        /** The first of [found] in the country asked for, with a position. */
        fun placeIn(countryCode: String, found: List<MapAnswer>): FoundPlace? =
            found.firstOrNull { it.place != null && it.countryCode.equals(countryCode.trim(), ignoreCase = true) }?.place

        /** A region `Locale` takes: two letters; none for anything else, which it would refuse with an exception. */
        fun regionOrNone(countryCode: String): String =
            countryCode.trim().uppercase(Locale.ROOT).takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } }.orEmpty()
    }
}
