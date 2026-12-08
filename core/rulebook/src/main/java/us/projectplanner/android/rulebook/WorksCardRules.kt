package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

// Job list cards and list search (RULEBOOK §21, 1.122.0, P19; web `lib/canonical/worksCards.ts`). iOS: the
// `CanonicalBusinessEngine` wrappers of the same names (P19 Part B, web hand-off `docs/ios-handoff/v1.122.0.md`), which
// replace `WorksListProgress`, `WorksDashboardDeadline`, `WorksDashboardJobTypeStyle`,
// `WorksDashboardCard.managerDisplayName` and `searchFilteredProjects` / `searchFilteredSmallWorks`. Kotlin only passes
// inputs and returns answers. A job is the row `parseJobDocument` returns.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asInt(): Int? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toInt()

private fun JsonElement?.textList(): List<String>? = (this as? JsonArray)?.map { it.asText() ?: return null }

/**
 * The roster `jobManagerDisplayName` reads: the `managers` catalogue rows, every users document of the organisation
 * (`parseManagerDocument` / `parseUserDocument` rows, not folded) and the open organisation's id. Pass no users only
 * while the roster has not loaded.
 */
fun jobManagerRoster(managers: List<JsonObject>, users: List<JsonObject>, organizationId: String): JsonObject = JsonObject(mapOf(
    "managers" to JsonArray(managers),
    "users" to JsonArray(users),
    "organizationId" to JsonPrimitive(organizationId),
))

/** `worksCardProgress(job, now, timeZone)`: the ring's percent, 0–100, on the organisation day. */
suspend fun RulebookEngine.worksCardProgress(job: JsonObject, nowIso: String, timeZone: String): Int? =
    call("worksCardProgress", args(job, JsonPrimitive(nowIso), JsonPrimitive(timeZone))).valueOrNull().asInt()

/** `worksCardDeadline(job, now, timeZone)`: `{ kind, days, label, tone }` (the days chip; an empty label shows nothing). */
suspend fun RulebookEngine.worksCardDeadline(job: JsonObject, nowIso: String, timeZone: String): JsonObject? =
    call("worksCardDeadline", args(job, JsonPrimitive(nowIso), JsonPrimitive(timeZone))).valueOrNull() as? JsonObject

/** `jobTypeSwatch(label)`: the colour name of a type label (`proj`, `blue`, `teal`, `amber`, `violet`, `sw`, `slate`). */
suspend fun RulebookEngine.jobTypeSwatch(label: String): String? =
    call("jobTypeSwatch", args(JsonPrimitive(label)), memo = true).valueOrNull().asText()

/** `jobTypeDisplay(job)`: `{ label, swatch }`, the card's type chip. */
suspend fun RulebookEngine.jobTypeDisplay(job: JsonObject): JsonObject? =
    call("jobTypeDisplay", args(job)).valueOrNull() as? JsonObject

/** `jobManagerDisplayNames(job, roster)`: the names of the job's current managers, in order. */
suspend fun RulebookEngine.jobManagerDisplayNames(job: JsonObject, roster: JsonObject): List<String>? =
    call("jobManagerDisplayNames", args(job, roster)).valueOrNull().textList()

/** `jobManagerDisplayName(job, roster)`: the manager line ('' hides the row). */
suspend fun RulebookEngine.jobManagerDisplayName(job: JsonObject, roster: JsonObject): String? =
    call("jobManagerDisplayName", args(job, roster)).valueOrNull().asText()

/** `worksListSearch(jobs, query)`: the jobs the search keeps, in order (every job for an empty query). */
suspend fun RulebookEngine.worksListSearch(jobs: List<JsonObject>, query: String): List<JsonObject>? =
    call("worksListSearch", args(JsonArray(jobs), JsonPrimitive(query))).valueOrNull().objects()

/** What one job card shows, all from the rulebook. */
data class WorksCard(
    /** `jobWorkStatus`: `active`, `upcoming`, `completed` or `inactive`. */
    val status: String,
    /** `worksCardProgress`, 0–100. */
    val progress: Int,
    /** `worksCardDeadline`: its `label` ('' shows nothing) and `tone` (`ok`, `soon`, `over`, `done`). */
    val deadlineLabel: String,
    val deadlineTone: String,
    /** `jobTypeDisplay`: its `label` ('' shows nothing) and `swatch`. */
    val typeLabel: String,
    val typeSwatch: String,
    /** `jobManagerDisplayName` ('' hides the row). */
    val manager: String,
)

/** The per-job calls that take only the job (small): asked [READ_EACH_PER_TRIP] calls to a trip. */
private val CARD_CALLS = listOf("jobWorkStatus", "worksCardProgress", "worksCardDeadline", "jobTypeDisplay")

/**
 * The most script source one trip of `jobManagerDisplayName` calls may hold. Every call carries the whole roster
 * (there is no list-level export yet: known issue #12, proposal P29), so the roster's size sets how many jobs go per trip.
 */
const val MANAGER_NAMES_BYTES_PER_TRIP = 1_000_000

/** How many `jobManagerDisplayName` calls go in one trip for a roster of [rosterChars] characters (at least one). */
fun managerNamesPerTrip(rosterChars: Int): Int =
    (MANAGER_NAMES_BYTES_PER_TRIP / rosterChars.coerceAtLeast(1)).coerceIn(1, READ_EACH_PER_TRIP)

/**
 * Every card of a list (`jobWorkStatus`, `worksCardProgress`, `worksCardDeadline`, `jobTypeDisplay` and
 * `jobManagerDisplayName` for each job), in [jobs] order. Null if any answer is missing.
 *
 * The four job-only calls go [READ_EACH_PER_TRIP] to a trip. The manager names go in their own trips, as many as keep
 * roster × calls under [MANAGER_NAMES_BYTES_PER_TRIP] ([managerNamesPerTrip]).
 */
suspend fun RulebookEngine.worksCards(jobs: List<JsonObject>, nowIso: String, timeZone: String, roster: JsonObject): List<WorksCard>? {
    if (jobs.isEmpty()) return emptyList()
    val now = JsonPrimitive(nowIso)
    val zone = JsonPrimitive(timeZone)
    val answers = jobs.chunked(READ_EACH_PER_TRIP / CARD_CALLS.size).flatMap { part ->
        batch(part.flatMap { job ->
            listOf(
                RuleCall("jobWorkStatus", args(job, now, zone)),
                RuleCall("worksCardProgress", args(job, now, zone)),
                RuleCall("worksCardDeadline", args(job, now, zone)),
                RuleCall("jobTypeDisplay", args(job)),
            )
        })
    }
    if (answers.size != jobs.size * CARD_CALLS.size) return null
    val managers = jobs.chunked(managerNamesPerTrip(roster.toString().length)).flatMap { part ->
        batch(part.map { job -> RuleCall("jobManagerDisplayName", args(job, roster)) })
    }
    if (managers.size != jobs.size) return null
    return answers.chunked(CARD_CALLS.size).mapIndexed { index, one ->
        val deadline = one[2].valueOrNull() as? JsonObject ?: return null
        val type = one[3].valueOrNull() as? JsonObject ?: return null
        WorksCard(
            status = one[0].valueOrNull().asText() ?: return null,
            progress = one[1].valueOrNull().asInt() ?: return null,
            deadlineLabel = deadline["label"].asText() ?: return null,
            deadlineTone = deadline["tone"].asText() ?: return null,
            typeLabel = type["label"].asText() ?: return null,
            typeSwatch = type["swatch"].asText() ?: return null,
            manager = managers[index].valueOrNull().asText() ?: return null,
        )
    }
}
