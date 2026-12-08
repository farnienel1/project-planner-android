package us.projectplanner.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.bankHolidayNagerCountry
import us.projectplanner.android.rulebook.bankHolidaysForRegion
import us.projectplanner.android.rulebook.parseCompanyDetails
import us.projectplanner.android.rulebook.text
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/** One bank holiday, as `bankHolidaysForRegion` gives it. */
data class BankHoliday(val dayKey: String, val name: String)

/** The organisation region's bank holidays for some calendar years. */
sealed interface BankHolidayLoad {
    /** The engine had no answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : BankHolidayLoad

    /**
     * [holidays]: the region's holidays in the years that loaded. [complete] false: at least one year did not load (no
     * connection and nothing saved), so the screen says so and shows nothing that depends on them (the leave balance).
     */
    data class Ready(val holidays: List<BankHoliday>, val complete: Boolean) : BankHolidayLoad {
        val dayKeys: List<String> get() = holidays.map { it.dayKey }
    }
}

/**
 * Raw Nager.Date `PublicHolidays/{year}/{country}` rows (the JSON array as published), or null when they could not be
 * had. Plumbing only: which rows count is the rulebook's (`bankHolidaysForRegion`).
 */
fun interface NagerDateSource {
    suspend fun publicHolidays(year: Int, country: String): JsonArray?
}

/**
 * Nager.Date over HTTPS, as iOS `BankHolidayService.fetchYear` (no key, no sign-in). Each country and year is kept in
 * memory for the app's life and in [cacheDir] for offline use, as iOS keeps its file cache: a saved copy is used while
 * it is under [maxAgeMs] old, refreshed after that, and still used when the refresh fails.
 */
class HttpNagerDateSource(
    private val cacheDir: File?,
    private val baseUrl: String = "https://date.nager.at/api/v3/PublicHolidays",
    private val maxAgeMs: Long = 30L * 24 * 60 * 60 * 1000,
) : NagerDateSource {
    private val memory = ConcurrentHashMap<String, JsonArray>()

    override suspend fun publicHolidays(year: Int, country: String): JsonArray? = withContext(Dispatchers.IO) {
        val key = "$country-$year"
        memory[key]?.let { return@withContext it }
        val file = cacheDir?.let { File(it, "bank-holidays/$key.json") }
        val saved = file?.takeIf { it.isFile }?.let { f -> runCatching { f.lastModified() to parse(f.readText()) }.getOrNull() }
        if (saved != null && saved.second != null && System.currentTimeMillis() - saved.first < maxAgeMs) {
            return@withContext saved.second!!.also { memory[key] = it }
        }
        // A failed fetch is not tried again for a minute, so a screen redrawn while offline never waits on it each time.
        val lastFailure = failures[key]
        val fetched = if (lastFailure != null && System.currentTimeMillis() - lastFailure < RETRY_AFTER_MS) null
        else runCatching { fetch(year, country) }.getOrNull()
        if (fetched != null) {
            failures.remove(key)
            memory[key] = fetched
            file?.let { f -> runCatching { f.parentFile?.mkdirs(); f.writeText(fetched.toString()) } }
            return@withContext fetched
        }
        if (lastFailure == null || System.currentTimeMillis() - lastFailure >= RETRY_AFTER_MS) failures[key] = System.currentTimeMillis()
        saved?.second?.also { memory[key] = it }
    }

    private val failures = ConcurrentHashMap<String, Long>()

    private companion object {
        const val RETRY_AFTER_MS = 60_000L
    }

    private fun fetch(year: Int, country: String): JsonArray? {
        val connection = URL("$baseUrl/$year/$country").openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Accept", "application/json")
            if (connection.responseCode !in 200..299) return null
            parse(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    private fun parse(text: String): JsonArray? = runCatching { Json.parseToJsonElement(text) as? JsonArray }.getOrNull()
}

/**
 * The organisation's bank holidays (RULEBOOK §4.1 "Which days are bank holidays"). The region is the organisation
 * document's (`parseCompanyDetails(...).bankHolidayRegionId`: the stored region, else the country's default); the
 * country asked for is `bankHolidayNagerCountry(region)`; the rows that count are `bankHolidaysForRegion(rows, region)`.
 * iOS: `BankHolidayService` with `resolvedBankHolidayRegion`. Kotlin decides nothing about which days are holidays.
 */
class BankHolidays(private val engine: RulebookEngine, private val source: NagerDateSource) {
    /** The holidays of [years] for [organization] (the stored organisation document; null when there is none). */
    suspend fun load(organization: JsonObject?, years: Collection<Int>): BankHolidayLoad {
        val details = engine.parseCompanyDetails(organization ?: JsonObject(emptyMap())) ?: return BankHolidayLoad.RulesUnavailable
        val region = details.text("bankHolidayRegionId") ?: return BankHolidayLoad.RulesUnavailable
        val country = engine.bankHolidayNagerCountry(region) ?: return BankHolidayLoad.RulesUnavailable
        val perYear = coroutineScope {
            years.distinct().sorted().map { year -> async { source.publicHolidays(year, country) } }.awaitAll()
        }
        val rows = JsonArray(perYear.flatMap { it.orEmpty() })
        val holidays = engine.bankHolidaysForRegion(rows, region) ?: return BankHolidayLoad.RulesUnavailable
        return BankHolidayLoad.Ready(
            holidays.map { BankHoliday(it.text("dayKey") ?: return BankHolidayLoad.RulesUnavailable, it.text("name").orEmpty()) },
            complete = perYear.none { it == null },
        )
    }
}
