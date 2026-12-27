package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.BankHolidayServiceAnswer
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.bankHolidayNagerCountry
import us.projectplanner.android.rulebook.bankHolidayServiceAnswer
import us.projectplanner.android.rulebook.bankHolidaysForRegion
import us.projectplanner.android.rulebook.parseCompanyDetails
import us.projectplanner.android.rulebook.text
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap

/** One bank holiday, as `bankHolidaysForRegion` gives it. */
data class BankHoliday(val dayKey: String, val name: String)

/** Where some years' bank holidays stand. */
enum class HolidayStatus {
    /** At least one year has not answered yet. */
    Loading,

    /** Every year loaded. */
    Loaded,

    /** Every year answered, and at least one could not be loaded: no connection or no usable answer, and nothing saved. */
    Missing,
}

/**
 * The organisation region's bank holidays, year by year as they arrive. Plumbing only: which days are holidays is the
 * rulebook's (`bankHolidaysForRegion`).
 */
data class BankHolidayYears(
    /** The engine has no answer (the region, its country, or the filter for one of the years): "Couldn't load the rules — try again". */
    val rulesUnavailable: Boolean = false,
    /** The years that loaded, with the region's holidays. */
    val loaded: Map<Int, List<BankHoliday>> = emptyMap(),
    /** The years that could not be loaded. */
    val missing: Set<Int> = emptySet(),
) {
    /** Where [years] stand. Only the years asked about count, so a month browsed elsewhere never hides anything here. */
    fun status(years: Collection<Int>): HolidayStatus = when {
        years.any { it !in loaded && it !in missing } -> HolidayStatus.Loading
        years.all { it in loaded } -> HolidayStatus.Loaded
        else -> HolidayStatus.Missing
    }

    /** Every loaded holiday, in day order. */
    val holidays: List<BankHoliday> get() = loaded.toSortedMap().values.flatten()

    val dayKeys: List<String> get() = holidays.map { it.dayKey }
}

/**
 * Raw Nager.Date `PublicHolidays/{year}/{country}` rows (the JSON array as published; empty for a country it has no list
 * for), or null when they could not be had. Plumbing only: which rows count is the rulebook's (`bankHolidaysForRegion`).
 */
fun interface NagerDateSource {
    suspend fun publicHolidays(year: Int, country: String): JsonArray?

    /** The same for somebody who pressed a button that needs them: asked for now, also straight after a failed try. */
    suspend fun publicHolidaysNow(year: Int, country: String): JsonArray? = publicHolidays(year, country)
}

/**
 * Nager.Date over HTTPS, as iOS `BankHolidayService.fetchYear` (no key, no sign-in). Each country and year is kept in
 * memory for the app's life and in [cacheDir] for offline use, as iOS keeps its file cache: a saved copy is used while
 * it is under [maxAgeMs] old, refreshed after that, and still used when the refresh fails.
 *
 * What an answer means is `bankHolidayServiceAnswer`'s (1.176.0, §4.1): a country Nager.Date has no list for answers an
 * empty list, which is no bank holidays and not a failure (known issue #29). A list saved before stays while it says so:
 * one wrong 404 never turns a country's bank holidays into working days.
 *
 * One fetch and write at a time per country and year (a lock each); the file is written to a temporary file and moved
 * into place, so a reader never sees half a file. A failed fetch is not tried again for [retryAfterMs], unless somebody
 * asks for it ([publicHolidaysNow]); a country with no list is asked for again after [noDataRetryMs].
 */
class HttpNagerDateSource(
    private val engine: RulebookEngine,
    private val cacheDir: File?,
    private val http: HttpClient = UrlHttpClient(),
    private val baseUrl: String = "https://date.nager.at/api/v3/PublicHolidays",
    private val maxAgeMs: Long = 30L * 24 * 60 * 60 * 1000,
    private val retryAfterMs: Long = 60_000L,
    private val noDataRetryMs: Long = 24L * 60 * 60 * 1000,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : NagerDateSource {
    private val memory = ConcurrentHashMap<String, JsonArray>()
    private val failures = ConcurrentHashMap<String, Long>()
    private val noData = ConcurrentHashMap<String, Long>()
    private val locks = ConcurrentHashMap<String, Mutex>()

    override suspend fun publicHolidays(year: Int, country: String): JsonArray? = load(year, country, now = false)

    override suspend fun publicHolidaysNow(year: Int, country: String): JsonArray? = load(year, country, now = true)

    private suspend fun load(year: Int, country: String, now: Boolean): JsonArray? {
        val key = "$country-$year"
        memory[key]?.let { return it }
        return locks.getOrPut(key) { Mutex() }.withLock {
            // Another caller may have fetched it while this one waited for the lock.
            memory[key] ?: withContext(Dispatchers.IO) { loadLocked(key, year, country, now) }
        }
    }

    private suspend fun loadLocked(key: String, year: Int, country: String, askNow: Boolean): JsonArray? {
        val file = cacheDir?.let { File(it, "bank-holidays/$key.json") }
        val saved = file?.takeIf { it.isFile }?.let { f -> runCatching { f.lastModified() to parse(f.readText()) }.getOrNull() }
        val savedRows = saved?.second
        if (savedRows != null && nowMs() - saved.first < maxAgeMs) return savedRows.also { memory[key] = it }
        val now = nowMs()
        if (noData[key]?.let { now - it < noDataRetryMs } == true) return savedRows ?: NO_LIST
        if (askNow || failures[key]?.let { now - it < retryAfterMs } != true) {
            when (val fetched = fetch(year, country)) {
                is Fetch.Rows -> {
                    failures.remove(key)
                    noData.remove(key)
                    memory[key] = fetched.rows
                    file?.let { write(it, fetched.rows.toString()) }
                    return fetched.rows
                }
                Fetch.NoData -> {
                    failures.remove(key)
                    noData[key] = now
                    return savedRows ?: NO_LIST
                }
                Fetch.Failed -> failures[key] = now
            }
        }
        return savedRows?.also { memory[key] = it }
    }

    /** Written beside the target and moved over it in one step. */
    private fun write(target: File, text: String) {
        runCatching {
            val dir = target.parentFile ?: return
            dir.mkdirs()
            val temp = File.createTempFile(target.name, ".tmp", dir)
            try {
                temp.writeText(text)
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                temp.delete()
            }
        }
    }

    private sealed interface Fetch {
        data class Rows(val rows: JsonArray) : Fetch
        data object NoData : Fetch
        data object Failed : Fetch
    }

    private suspend fun fetch(year: Int, country: String): Fetch {
        val answer = try {
            http.send("$baseUrl/$year/$country", mapOf("Accept" to "application/json"), body = null)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        return when (engine.bankHolidayServiceAnswer(answer?.status)) {
            BankHolidayServiceAnswer.Rows -> answer?.let { parse(it.body.decodeToString()) }?.let(Fetch::Rows) ?: Fetch.Failed
            BankHolidayServiceAnswer.None -> Fetch.NoData
            // No rulebook answer: what the service said is not known, so nothing was loaded.
            BankHolidayServiceAnswer.Failed, null -> Fetch.Failed
        }
    }

    private fun parse(text: String): JsonArray? = runCatching { Json.parseToJsonElement(text) as? JsonArray }.getOrNull()

    private companion object {
        val NO_LIST = JsonArray(emptyList())
    }
}

/** The bank holidays for somebody who pressed a button that needs them ([NagerDateSource.publicHolidaysNow]). */
fun interface BankHolidaysNow {
    fun watchNow(organization: JsonObject, years: Set<Int>): Flow<BankHolidayYears>
}

/**
 * The organisation's bank holidays (RULEBOOK §4.1 "Which days are bank holidays"). The region is the organisation
 * document's (`parseCompanyDetails(...).bankHolidayRegionId`: the stored region, else the country's default); the
 * country asked for is `bankHolidayNagerCountry(region)`; the rows that count are `bankHolidaysForRegion(rows, region)`.
 * iOS: `BankHolidayService` with `resolvedBankHolidayRegion`. Kotlin decides nothing about which days are holidays.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BankHolidays(private val engine: RulebookEngine, private val source: NagerDateSource) : BankHolidaysNow {
    private data class Region(val region: String, val country: String)

    private suspend fun regionOf(organization: JsonObject?): Region? {
        val details = engine.parseCompanyDetails(organization ?: JsonObject(emptyMap())) ?: return null
        val region = details.text("bankHolidayRegionId") ?: return null
        return Region(region, engine.bankHolidayNagerCountry(region) ?: return null)
    }

    /**
     * The holidays of every year [years] has asked for, for [organization]'s region (the stored organisation document;
     * null when there is none). Starts at once with nothing known, then each year as it answers, so a screen never
     * waits on Nager.Date: it shows what it has and says what is still loading or missing.
     *
     * Each new value of [askAgain] (pull to refresh on Annual leave, iOS `reloadBankHolidays(forceRefresh: true)`) asks
     * again for the years that are missing; loaded years are kept, so nothing shown goes away.
     *
     * @param now as [watchNow].
     * @param asked somebody pressed Try again ([PlannedListener.retryAsks]): what the rulebook had no answer for, the region or
     *   a year, is put to it again. For whoever keeps this flow shared; a page that starts it anew needs none.
     */
    fun watch(
        organization: Flow<JsonObject?>, years: Flow<Set<Int>>, askAgain: Flow<Int> = flowOf(0), now: Boolean = false, asked: Flow<Unit>? = null,
    ): Flow<BankHolidayYears> = channelFlow {
        send(BankHolidayYears())
        organization.distinctUntilChanged()
            .mapLatestAgain(asked, { it == null }) { regionOf(it) }
            .distinctUntilChanged()
            .flatMapLatest { region -> if (region == null) flowOf(BankHolidayYears(rulesUnavailable = true)) else yearsOf(region, combine(years, askAgain) { wanted, _ -> wanted }, now, asked) }
            .collect { send(it) }
    }.distinctUntilChanged()

    override fun watchNow(organization: JsonObject, years: Set<Int>): Flow<BankHolidayYears> = watch(flowOf(organization), flowOf(years), now = true)

    private fun yearsOf(region: Region, years: Flow<Set<Int>>, now: Boolean, asked: Flow<Unit>?): Flow<BankHolidayYears> = channelFlow {
        val lock = Mutex()
        var state = BankHolidayYears()
        val asking = mutableSetOf<Int>()
        // The years the rulebook had no answer for: each until it answers, so one good answer never hides another's silence.
        val unanswered = mutableSetOf<Int>()
        send(state)
        suspend fun ask(wanted: Collection<Int>) {
            for (year in wanted) {
                // A loaded year is kept; a missing one is asked again when the years asked for change or on [watch]'s
                // askAgain, one with no answer on Try again too.
                if (!lock.withLock { year !in state.loaded && asking.add(year) }) continue
                launch {
                    val rows = if (now) source.publicHolidaysNow(year, region.country) else source.publicHolidays(year, region.country)
                    val holidays = rows?.let { r ->
                        engine.bankHolidaysForRegion(r, region.region)?.let { list ->
                            list.map { BankHoliday(it.text("dayKey") ?: return@let null, it.text("name").orEmpty()) }
                        }
                    }
                    lock.withLock {
                        asking -= year
                        if (rows != null && holidays == null) unanswered += year else unanswered -= year
                        state = when {
                            rows == null -> state.copy(missing = state.missing + year)
                            holidays == null -> state
                            else -> state.copy(loaded = state.loaded + (year to holidays), missing = state.missing - year)
                        }.copy(rulesUnavailable = unanswered.isNotEmpty())
                        send(state)
                    }
                }
            }
        }
        if (asked != null) launch { asked.collect { ask(lock.withLock { unanswered.toList() }) } }
        years.collect { ask(it) }
    }
}
