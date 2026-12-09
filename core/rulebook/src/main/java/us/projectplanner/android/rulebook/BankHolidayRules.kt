package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Which days are bank holidays (RULEBOOK §4.1, 1.121.0; web `lib/canonical/bankHolidayRegions.ts`). The apps load
// Nager.Date `PublicHolidays/{year}/{country}` themselves and hand the raw rows to the rulebook, which decides the
// country to ask for and which rows are the region's. iOS: `BankHolidayService` (the fetch) with the region filter
// these functions replace in its hand-off v1.121.5. Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

/**
 * `bankHolidayNagerCountry(region)`: the Nager.Date country for a stored region value (GB for blank, UK or any GB…
 * value). iOS: `BankHolidayRegion.countryCode` (`BankHolidayService.fetchYear`).
 */
suspend fun RulebookEngine.bankHolidayNagerCountry(region: String): String? =
    (call("bankHolidayNagerCountry", args(JsonPrimitive(region)), memo = true).valueOrNull() as? JsonPrimitive)
        ?.takeIf { it.isString }?.content?.ifBlank { null }

/**
 * `bankHolidaysForRegion(rows, region)`: the region's holidays from raw Nager.Date rows, `{ dayKey, name }`, one per day,
 * sorted. iOS: `BankHolidayService.fetchYear` + `matchesRegion` (web `loadBankHolidays` + `holidayMatchesRegion`).
 */
suspend fun RulebookEngine.bankHolidaysForRegion(rows: JsonArray, region: String): List<JsonObject>? =
    (call("bankHolidaysForRegion", args(rows, JsonPrimitive(region)), memo = true).valueOrNull() as? JsonArray)
        ?.map { it as? JsonObject ?: return null }
