package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Nager.Date in tests: the given raw rows for every country and year asked (the rulebook drops another country's rows),
 * or no answer at all when [failing] or for [failingYears] (no connection and nothing saved). [delayMs] makes it slow,
 * as a phone on a poor connection. Records what was asked.
 */
class FakeNagerDate(
    private val rows: List<JsonObject> = GB_2026,
    private val failing: Boolean = false,
    private val failingYears: Set<Int> = emptySet(),
    private val delayMs: Long = 0,
    /** When set, every answer waits until the test completes it: "slow" for exactly as long as the test needs. */
    private val held: CompletableDeferred<Unit>? = null,
) : NagerDateSource {
    val asked = mutableListOf<Pair<Int, String>>()

    override suspend fun publicHolidays(year: Int, country: String): JsonArray? {
        synchronized(asked) { asked += year to country }
        if (delayMs > 0) delay(delayMs)
        held?.await()
        if (failing || year in failingYears) return null
        return JsonArray(rows.filter { (it["date"] as? JsonPrimitive)?.content?.startsWith("$year-") == true })
    }

    companion object {
        /** A raw Nager.Date row; [counties] null for a national holiday. [country] null leaves `countryCode` out. */
        fun row(date: String, name: String, counties: List<String>? = null, country: String? = "GB"): JsonObject = JsonObject(buildMap<String, JsonElement> {
            put("date", JsonPrimitive(date))
            put("localName", JsonPrimitive(name))
            put("name", JsonPrimitive(name))
            country?.let { put("countryCode", JsonPrimitive(it)) }
            put("global", JsonPrimitive(counties == null))
            put("counties", counties?.let { JsonArray(it.map(::JsonPrimitive)) } ?: JsonNull)
        })

        /** Some of the UK's 2026 rows: two national days, England & Wales' and Scotland's own. */
        val GB_2026 = listOf(
            row("2026-08-03", "Summer Bank Holiday", listOf("GB-SCT")),
            row("2026-08-31", "Summer Bank Holiday", listOf("GB-ENG", "GB-WLS")),
            row("2026-11-30", "Saint Andrew's Day", listOf("GB-SCT")),
            row("2026-12-25", "Christmas Day"),
            row("2026-12-28", "Boxing Day"),
        )
    }
}
