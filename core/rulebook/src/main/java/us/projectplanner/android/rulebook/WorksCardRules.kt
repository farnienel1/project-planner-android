package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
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

/** What `selfBookingPlaceSearch` keeps of each list on "Book yourself in"'s first page, in the order given. */
data class SelfBookingPlaceSearch(
    val locations: List<JsonObject>,
    val ownProjects: List<JsonObject>,
    val ownSmallWorks: List<JsonObject>,
    /** Under "My projects and small works" with none of the person's own jobs left (also when they have some and none matches). */
    val ownJobsMessage: String?,
    val projects: List<JsonObject>,
    val smallWorks: List<JsonObject>,
    /** "2 active": what "Projects" and "Small works" say, and open on. */
    val projectsCountText: String,
    val smallWorksCountText: String,
)

/**
 * `selfBookingPlaceSearch({ locations, ownProjects, ownSmallWorks, projects, smallWorks, query })` (RULEBOOK §10, 1.178.0,
 * P774): the rows of "Book yourself in"'s first page whose title holds what is typed. A place is `{ id, title }`, a job
 * `{ id, jobNumber, siteName }`. iOS: the filters inside `ManagerSelfBookingLocationPickerSheet` (`MyScheduleView.swift`),
 * which this replaces. Null: no answer.
 */
suspend fun RulebookEngine.selfBookingPlaceSearch(
    locations: List<JsonObject>,
    ownProjects: List<JsonObject>,
    ownSmallWorks: List<JsonObject>,
    projects: List<JsonObject>,
    smallWorks: List<JsonObject>,
    query: String,
): SelfBookingPlaceSearch? {
    val asked = JsonObject(mapOf(
        "locations" to JsonArray(locations),
        "ownProjects" to JsonArray(ownProjects),
        "ownSmallWorks" to JsonArray(ownSmallWorks),
        "projects" to JsonArray(projects),
        "smallWorks" to JsonArray(smallWorks),
        "query" to JsonPrimitive(query),
    ))
    val kept = call("selfBookingPlaceSearch", args(asked)).valueOrNull() as? JsonObject ?: return null
    val message = kept["ownJobsMessage"] ?: return null
    return SelfBookingPlaceSearch(
        locations = kept["locations"].objects() ?: return null,
        ownProjects = kept["ownProjects"].objects() ?: return null,
        ownSmallWorks = kept["ownSmallWorks"].objects() ?: return null,
        ownJobsMessage = if (message is JsonNull) null else message.asText() ?: return null,
        projects = kept["projects"].objects() ?: return null,
        smallWorks = kept["smallWorks"].objects() ?: return null,
        projectsCountText = kept["projectsCountText"].asText() ?: return null,
        smallWorksCountText = kept["smallWorksCountText"].asText() ?: return null,
    )
}

/** `SELF_BOOKING_SEARCH_PLACEHOLDER`: the grey words in that page's empty search box. Null: no answer. */
suspend fun RulebookEngine.selfBookingSearchPlaceholder(): String? = constant("SELF_BOOKING_SEARCH_PLACEHOLDER").valueOrNull().asText()

/** `SELF_BOOKING_NO_OWN_JOBS_MESSAGE`: what [SelfBookingPlaceSearch.ownJobsMessage] says. Null: no answer. */
suspend fun RulebookEngine.selfBookingNoOwnJobsMessage(): String? = constant("SELF_BOOKING_NO_OWN_JOBS_MESSAGE").valueOrNull().asText()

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

/**
 * The most roster JSON, in characters, one trip of `jobManagerDisplayName` calls may carry. Every call carries the whole roster
 * (there is no list-level export yet: known issue #12, proposal P29), so the roster's size sets how many jobs go per trip.
 */
const val MANAGER_NAMES_CHARS_PER_TRIP = SHARED_ARGUMENT_CHARS_PER_TRIP

/** How many `jobManagerDisplayName` calls go in one trip for a roster of [rosterChars] characters (at least one). */
fun managerNamesPerTrip(rosterChars: Int): Int = tripSizeCarrying(rosterChars)

/**
 * Every card of a list (`jobWorkStatus`, `worksCardProgress`, `worksCardDeadline`, `jobTypeDisplay` and
 * `jobManagerDisplayName` for each job), in [jobs] order. Null if any answer is missing.
 *
 * Only the cards whose inputs are not in [cache] are asked (known issue #13): the three dated answers by the job's JSON
 * with [nowIso] and [timeZone], the type chip by the job's JSON, the manager line by the job's JSON with [roster]. Those
 * are exactly the arguments each call carries, so a kept answer is the rulebook's own answer to the same call. Without a
 * cache every card is asked, as before. The job-only calls go [READ_EACH_PER_TRIP] to a trip. The manager names go in
 * their own trips, as many as keep roster × calls under [MANAGER_NAMES_CHARS_PER_TRIP] ([managerNamesPerTrip]).
 */
suspend fun RulebookEngine.worksCards(
    jobs: List<JsonObject>,
    nowIso: String,
    timeZone: String,
    roster: JsonObject,
    cache: WorksListAnswerCache = WorksListAnswerCache(),
): List<WorksCard>? {
    if (jobs.isEmpty()) return emptyList()
    val now = JsonPrimitive(nowIso)
    val zone = JsonPrimitive(timeZone)
    val held = cache.held(jobs, nowIso, timeZone, roster)
    val datedMissing = jobs.filter { it !in held.dated }.distinct()
    val typeMissing = jobs.filter { it !in held.types }.distinct()
    val managerMissing = jobs.filter { it !in held.managers }.distinct()
    val calls = datedMissing.flatMap { job ->
        listOf(
            RuleCall("jobWorkStatus", args(job, now, zone)),
            RuleCall("worksCardProgress", args(job, now, zone)),
            RuleCall("worksCardDeadline", args(job, now, zone)),
        )
    } + typeMissing.map { job -> RuleCall("jobTypeDisplay", args(job)) }
    val answers = batchInTrips(calls)
    if (answers.size != calls.size) return null
    val managerAnswers = batchInTrips(
        managerMissing.map { job -> RuleCall("jobManagerDisplayName", args(job, roster)) },
        perTrip = managerNamesPerTrip(roster.toString().length),
    )
    if (managerAnswers.size != managerMissing.size) return null
    // Every new answer is read before any is kept: one missing answer fails the list as it always has.
    val dated = HashMap(held.dated)
    datedMissing.forEachIndexed { index, job ->
        val one = answers.subList(index * 3, index * 3 + 3)
        val deadline = one[2].valueOrNull() as? JsonObject ?: return null
        dated[job] = DatedCard(
            status = one[0].valueOrNull().asText() ?: return null,
            progress = one[1].valueOrNull().asInt() ?: return null,
            deadlineLabel = deadline["label"].asText() ?: return null,
            deadlineTone = deadline["tone"].asText() ?: return null,
        )
    }
    val types = HashMap(held.types)
    typeMissing.forEachIndexed { index, job ->
        val type = answers[datedMissing.size * 3 + index].valueOrNull() as? JsonObject ?: return null
        types[job] = TypeChip(label = type["label"].asText() ?: return null, swatch = type["swatch"].asText() ?: return null)
    }
    val managers = HashMap(held.managers)
    managerMissing.forEachIndexed { index, job -> managers[job] = managerAnswers[index].valueOrNull().asText() ?: return null }
    cache.keep(held, dated, types, managers)
    return jobs.map { job ->
        val d = dated.getValue(job)
        val t = types.getValue(job)
        WorksCard(d.status, d.progress, d.deadlineLabel, d.deadlineTone, t.label, t.swatch, managers.getValue(job))
    }
}

/** `worksTabCounts` and `worksInTab` for `active`, `upcoming` and `completed` of one list of jobs. */
data class WorksTabs(
    /** `worksTabCounts(jobs, now, timeZone)`: `{ all, active, upcoming, completed }`. */
    val counts: JsonObject,
    /** `worksInTab(jobs, tab, now, timeZone)` by tab (`all` is the jobs themselves). */
    val tabs: Map<String, List<JsonObject>>,
)

/** The tabs [worksTabs] asks `worksInTab` for, in order. */
val WORKS_TABS: List<String> = listOf("active", "upcoming", "completed")

/**
 * `worksTabCounts(jobs, now, timeZone)` and `worksInTab(jobs, tab, now, timeZone)` for each of [WORKS_TABS], asked only
 * when [cache] has no answer for these exact arguments (known issue #13; iOS `WorksListScreenCache.answers` keeps
 * `worksTabCounts` and `jobs(_:chip:)` keeps `worksInTab` until the inputs change). Null if any answer is missing.
 */
suspend fun RulebookEngine.worksTabs(
    jobs: List<JsonObject>,
    nowIso: String,
    timeZone: String,
    cache: WorksListAnswerCache = WorksListAnswerCache(),
): WorksTabs? {
    val key = WorksListAnswerCache.TabsKey(jobs, nowIso, timeZone)
    cache.tabs(key)?.let { return it }
    val counts = worksTabCounts(jobs, nowIso, timeZone) ?: return null
    val tabs = WORKS_TABS.associateWith { tab -> worksInTab(jobs, tab, nowIso, timeZone) ?: return null }
    return WorksTabs(counts, tabs).also { cache.keepTabs(key, it) }
}

/** `jobWorkStatus`, `worksCardProgress` and `worksCardDeadline` of one job: the card's answers that read the day. */
internal data class DatedCard(val status: String, val progress: Int, val deadlineLabel: String, val deadlineTone: String)

/** `jobTypeDisplay` of one job. */
internal data class TypeChip(val label: String, val swatch: String)

/**
 * The rulebook's answers for one Projects or Small works list, kept by the exact arguments they were asked with (known
 * issue #13). The Android twin of iOS `WorksListScreenCache` (`Project Planner/Core/WorksListScreenCache.swift`),
 * which keeps a list screen's answers until an input changes; here each card is kept on its own, so a change to one job
 * asks for that job's card only.
 *
 * A pure memo: it never works out or changes an answer, it only hands back what the rulebook said for the same call.
 *  - The dated card answers are kept for one (`now`, `timeZone`): another moment (the organisation's midnight) or zone
 *    drops them all, so the ring, days chip and status roll over with the day.
 *  - The manager lines are kept for one roster: any change to the roster JSON drops them all.
 *  - After each list, only the jobs of that list are kept, so it never holds more cards than the last list showed.
 *  - The tab answers keep the last [tabLists] lists of jobs (the list and the ⚙ picker), least recently used first out.
 *  - [openOrganization] with another organisation, and [clear], drop everything.
 * Answers are kept only when the whole list was answered; a missing answer keeps nothing new.
 */
class WorksListAnswerCache(private val tabLists: Int = 4) {
    /** The arguments `worksTabCounts` / `worksInTab` share. */
    data class TabsKey(val jobs: List<JsonObject>, val nowIso: String, val timeZone: String)

    /** What the cache held for one call of [worksCards], and the generation (moment, zone, roster) it belongs to. */
    internal class Held(
        val nowIso: String,
        val timeZone: String,
        val roster: JsonObject,
        val jobs: Set<JsonObject>,
        val dated: Map<JsonObject, DatedCard>,
        val types: Map<JsonObject, TypeChip>,
        val managers: Map<JsonObject, String>,
    )

    private var organizationId: String? = null
    private var datedFor: Pair<String, String>? = null
    private var managersFor: JsonObject? = null
    private var dated: Map<JsonObject, DatedCard> = emptyMap()
    private var types: Map<JsonObject, TypeChip> = emptyMap()
    private var managers: Map<JsonObject, String> = emptyMap()
    private val tabs = object : LinkedHashMap<TabsKey, WorksTabs>(tabLists, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TabsKey, WorksTabs>?) = size > tabLists
    }

    /** Drops every answer kept for another organisation (a switch keeps nothing of the last one). */
    @Synchronized fun openOrganization(id: String) {
        if (organizationId != id) clear()
        organizationId = id
    }

    /** Drops every answer (sign-out, another organisation). */
    @Synchronized fun clear() {
        organizationId = null
        datedFor = null
        managersFor = null
        dated = emptyMap()
        types = emptyMap()
        managers = emptyMap()
        tabs.clear()
    }

    /** How many cards are kept now (tests: the cache stays the size of the last list). */
    @Synchronized fun cardsKept(): Int = maxOf(dated.size, types.size, managers.size)

    /** How many tab answers are kept now. */
    @Synchronized fun tabListsKept(): Int = tabs.size

    @Synchronized internal fun held(jobs: List<JsonObject>, nowIso: String, timeZone: String, roster: JsonObject): Held {
        val wanted = jobs.toSet()
        return Held(
            nowIso, timeZone, roster, wanted,
            dated = if (datedFor == (nowIso to timeZone)) dated.filterKeys { it in wanted } else emptyMap(),
            types = types.filterKeys { it in wanted },
            managers = if (managersFor == roster) managers.filterKeys { it in wanted } else emptyMap(),
        )
    }

    /** Keeps a whole list's answers, and only that list's jobs. */
    @Synchronized internal fun keep(
        held: Held,
        dated: Map<JsonObject, DatedCard>,
        types: Map<JsonObject, TypeChip>,
        managers: Map<JsonObject, String>,
    ) {
        datedFor = held.nowIso to held.timeZone
        managersFor = held.roster
        this.dated = dated.filterKeys { it in held.jobs }
        this.types = types.filterKeys { it in held.jobs }
        this.managers = managers.filterKeys { it in held.jobs }
    }

    @Synchronized internal fun tabs(key: TabsKey): WorksTabs? = tabs[key]

    @Synchronized internal fun keepTabs(key: TabsKey, answer: WorksTabs) {
        tabs[key] = answer
    }
}
