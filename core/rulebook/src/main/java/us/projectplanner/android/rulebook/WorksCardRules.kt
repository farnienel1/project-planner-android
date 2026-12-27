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
 * The roster `jobManagerDisplayName` reads: the `managers` catalogue rows, everyone on the organisation's roster
 * (`parseManagerDocument` / `parseUserDocument` rows, not folded) and the open organisation's id. Pass no users only
 * while the roster has not loaded. Somebody whose own company is another one is named too: until 1.198.0 the rule left out a row
 * that named another company, so each of [users] is given as [organizationId]'s, whose roster they are on. The rule no longer
 * reads whose they are, and answers the same.
 */
fun jobManagerRoster(managers: List<JsonObject>, users: List<JsonObject>, organizationId: String): JsonObject {
    val open = JsonPrimitive(organizationId)
    return JsonObject(mapOf(
        "managers" to JsonArray(managers),
        "users" to JsonArray(users.map { if (it["organizationId"] == open) it else JsonObject(it + ("organizationId" to open)) }),
        "organizationId" to open,
    ))
}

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

/** What one job card shows, all from the rulebook (`worksCards`). */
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

/** One row of `worksCards`' answer; null when it is not as the rulebook writes it. */
private fun worksCardOf(row: JsonElement): WorksCard? {
    val card = row as? JsonObject ?: return null
    val deadline = card["deadline"] as? JsonObject ?: return null
    val type = card["type"] as? JsonObject ?: return null
    return WorksCard(
        status = card["status"].asText() ?: return null,
        progress = card["progress"].asInt() ?: return null,
        deadlineLabel = deadline["label"].asText() ?: return null,
        deadlineTone = deadline["tone"].asText() ?: return null,
        typeLabel = type["label"].asText() ?: return null,
        typeSwatch = type["swatch"].asText() ?: return null,
        manager = card["managerName"].asText() ?: return null,
    )
}

/**
 * `worksCards({ jobs, roster, now, timeZone })` (RULEBOOK §21, 1.190.0, P29): every card of a list, in [jobs] order. The
 * roster and the day are read once for the whole list, not once a card. Null if any answer is missing. iOS:
 * `CanonicalBusinessEngine.worksCards`.
 *
 * Only the cards whose inputs are not in [cache] are asked (known issue #13): a card is kept by its job's JSON, for one
 * [nowIso], [timeZone] and [roster]. Those are exactly the inputs the rule takes for that card, so a kept card is the
 * rulebook's own. Without a cache every card is asked. A very long list goes [READ_EACH_PER_TRIP] jobs to a call.
 */
suspend fun RulebookEngine.worksCards(
    jobs: List<JsonObject>,
    nowIso: String,
    timeZone: String,
    roster: JsonObject,
    cache: WorksListAnswerCache = WorksListAnswerCache(),
): List<WorksCard>? {
    if (jobs.isEmpty()) return emptyList()
    val held = cache.held(jobs, nowIso, timeZone, roster)
    val calls = jobs.filter { it !in held.cards }.distinct().chunked(READ_EACH_PER_TRIP)
    val answers = batchInTrips(calls.map { some ->
        RuleCall("worksCards", args(JsonObject(mapOf(
            "jobs" to JsonArray(some),
            "roster" to roster,
            "now" to JsonPrimitive(nowIso),
            "timeZone" to JsonPrimitive(timeZone),
        ))))
    }, perTrip = 1)
    // Every new card is read before any is kept: one missing answer fails the list.
    val cards = HashMap(held.cards)
    calls.forEachIndexed { index, some ->
        val rows = answers[index].valueOrNull() as? JsonArray ?: return null
        if (rows.size != some.size) return null
        some.forEachIndexed { i, job -> cards[job] = worksCardOf(rows[i]) ?: return null }
    }
    cache.keep(held, cards)
    return jobs.map(cards::getValue)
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

/**
 * The rulebook's answers for one Projects or Small works list, kept by the exact arguments they were asked with (known
 * issue #13). The Android twin of iOS `WorksListScreenCache` (`Project Planner/Core/WorksListScreenCache.swift`),
 * which keeps a list screen's answers until an input changes; here each card is kept on its own, so a change to one job
 * asks for that job's card only.
 *
 * A pure memo: it never works out or changes an answer, it only hands back what the rulebook said for the same call.
 *  - The cards are kept for one (`now`, `timeZone`, roster): another moment (the organisation's midnight), zone or roster
 *    drops them all, so the ring, days chip and status roll over with the day and a renamed manager shows at once. The rule
 *    answers a whole list in one call, so asking for them again is one call.
 *  - After each list, only the jobs of that list are kept, so it never holds more cards than the last list showed.
 *  - The tab answers keep the last [tabLists] lists of jobs (the list and the ⚙ picker), least recently used first out.
 *  - [openOrganization] with another organisation, and [clear], drop everything.
 * Answers are kept only when the whole list was answered; a missing answer keeps nothing new.
 */
class WorksListAnswerCache(private val tabLists: Int = 4) {
    /** The arguments `worksTabCounts` / `worksInTab` share. */
    data class TabsKey(val jobs: List<JsonObject>, val nowIso: String, val timeZone: String)

    /** What the cards were worked out from besides the job itself. */
    internal data class CardsFor(val nowIso: String, val timeZone: String, val roster: JsonObject)

    /** What the cache held for one call of [worksCards], and the generation (moment, zone, roster) it belongs to. */
    internal class Held(val cardsFor: CardsFor, val jobs: Set<JsonObject>, val cards: Map<JsonObject, WorksCard>)

    private var organizationId: String? = null
    private var cardsFor: CardsFor? = null
    private var cards: Map<JsonObject, WorksCard> = emptyMap()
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
        cardsFor = null
        cards = emptyMap()
        tabs.clear()
    }

    /** How many cards are kept now (tests: the cache stays the size of the last list). */
    @Synchronized fun cardsKept(): Int = cards.size

    /** How many tab answers are kept now. */
    @Synchronized fun tabListsKept(): Int = tabs.size

    @Synchronized internal fun held(jobs: List<JsonObject>, nowIso: String, timeZone: String, roster: JsonObject): Held {
        val wanted = jobs.toSet()
        val asked = CardsFor(nowIso, timeZone, roster)
        return Held(asked, wanted, if (cardsFor == asked) cards.filterKeys { it in wanted } else emptyMap())
    }

    /** Keeps a whole list's cards, and only that list's jobs. */
    @Synchronized internal fun keep(held: Held, cards: Map<JsonObject, WorksCard>) {
        cardsFor = held.cardsFor
        this.cards = cards.filterKeys { it in held.jobs }
    }

    @Synchronized internal fun tabs(key: TabsKey): WorksTabs? = tabs[key]

    @Synchronized internal fun keepTabs(key: TabsKey, answer: WorksTabs) {
        tabs[key] = answer
    }
}
