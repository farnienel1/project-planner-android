package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant

/**
 * The rulebook's `dailyOverviewDay` input (RULEBOOK §6, 1.118.0) from what Android already holds: the rulebook readers'
 * rows, `dailyOverviewSettings`' answer and the viewer. Shape only, no business meaning — every figure, filter, day and
 * text is the rulebook's. Web's twin is `dailyOverviewDayInputFrom` (`lib/daily-overview/buildDailyOverview.ts`); iOS
 * builds the same input (web `docs/ios-handoff/p16-daily-overview.md` §2).
 *
 * The one change to a row: the booking readers give the stored instant as `dateMs` (UTC milliseconds), and the input
 * reads it as `date`, ISO-8601 UTC. That is the same moment written another way, never a day or a zone. Clocks are
 * already "HH:mm" in the organisation zone (`bookingClock` inside the readers), and leave records carry their day keys.
 */
object DailyOverviewInput {
    fun build(
        dayKey: String,
        nowMs: Long,
        timeZone: String,
        jobs: List<JsonObject>,
        bookings: List<JsonObject>,
        managerSiteBookings: List<JsonObject>,
        holidays: List<JsonObject>,
        users: List<JsonObject>,
        userIdAliases: JsonObject?,
        operatives: List<JsonObject>,
        subcontractorBookings: List<JsonObject>,
        subcontractors: List<JsonObject>,
        /** `dailyOverviewSettings`' answer for this day. */
        settings: JsonObject,
        bankHolidayDayKeys: List<String>,
        /** `JobAccessViewer` (`ReadViewer.viewer`). */
        viewer: JsonObject?,
        enforcedReads: Boolean,
    ): JsonObject = JsonObject(
        mapOf(
            "dayKey" to JsonPrimitive(dayKey),
            "now" to JsonPrimitive(iso(nowMs)),
            "timeZone" to JsonPrimitive(timeZone),
            "jobs" to JsonArray(jobs),
            "bookings" to JsonArray(bookings.map(::withIsoDate)),
            "managerSiteBookings" to JsonArray(managerSiteBookings.map(::withIsoDate)),
            "holidays" to JsonArray(holidays),
            "users" to JsonArray(users),
            "userIdAliases" to (userIdAliases ?: JsonNull),
            "operatives" to JsonArray(operatives),
            "subcontractorBookings" to JsonArray(subcontractorBookings.map(::withIsoDate)),
            "subcontractors" to JsonArray(subcontractors),
            "settings" to JsonObject(settings + ("bankHolidayDayKeys" to JsonArray(bankHolidayDayKeys.map(::JsonPrimitive)))),
            "viewer" to (viewer ?: JsonNull),
            "enforcedReads" to JsonPrimitive(enforcedReads),
        ),
    )

    /** A booking row with `date` set from its `dateMs`: '' when it has none (such a booking is on no day, as on web). */
    fun withIsoDate(row: JsonObject): JsonObject {
        val ms = (row["dateMs"] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
        return JsonObject(row + ("date" to JsonPrimitive(ms?.let(::iso) ?: "")))
    }

    /** UTC milliseconds as ISO-8601 UTC. */
    fun iso(ms: Long): String = Instant.ofEpochMilli(ms).toString()

    /** For tests: `dateMs` from an ISO `date`, the reader's shape. */
    internal fun readerShaped(row: JsonObject): JsonObject {
        val date = (row["date"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val ms: JsonElement = date?.takeIf { it.isNotEmpty() }?.let { JsonPrimitive(Instant.parse(it).toEpochMilli()) } ?: JsonNull
        return JsonObject(row - "date" + ("dateMs" to ms))
    }
}
