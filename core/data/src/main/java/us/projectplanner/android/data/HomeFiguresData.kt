package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.HomeOverviewPill
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canViewStaffWarnings
import us.projectplanner.android.rulebook.dailyOverviewScopeFor
import us.projectplanner.android.rulebook.homeOverviewCatalog
import us.projectplanner.android.rulebook.homeOverviewChosenMetrics
import us.projectplanner.android.rulebook.homeOverviewMetricValue
import us.projectplanner.android.rulebook.homeOverviewMetrics
import us.projectplanner.android.rulebook.homeOverviewPills
import us.projectplanner.android.rulebook.homeTodayStatus
import us.projectplanner.android.rulebook.homeWarningsStatusLabel
import us.projectplanner.android.rulebook.isAdminOutsideOperativeMode
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.visibleTasksForViewer

/** Where Home's warnings count stands (the same scan as the Warnings page, [WarningsData]). */
sealed interface HomeWarningsCount {
    /** Not an admin or manager (`canViewStaffWarnings` false): no scan, no chip. */
    data object NotStaff : HomeWarningsCount

    /** The scan is running: the chip says "Scanning…", a warnings figure shows "–". */
    data object Scanning : HomeWarningsCount

    /** The scan had no answer from the rulebook: the chip is left out, a warnings figure shows "–". */
    data object Unavailable : HomeWarningsCount

    /** The active warnings the Warnings page lists. */
    data class Count(val active: Int) : HomeWarningsCount
}

/** One metric an admin may choose, with its number now (`homeOverviewMetricValue`; null: the scan is running). */
data class HomeCustomiseMetric(val id: String, val catalogTitle: String, val pillTitle: String, val value: Int?)

/**
 * The admin's "Dashboard metrics" sheet (iOS `AdminHomeOverviewCustomizeSheet`): the metrics they show now
 * (`homeOverviewChosenMetrics`), how many may be shown (`HOME_OVERVIEW_METRICS_MAX`) and every metric in the rulebook's
 * order (`HOME_OVERVIEW_METRIC_IDS`, `HOME_OVERVIEW_CATALOG_TITLES`, `HOME_OVERVIEW_PILL_TITLES`).
 */
data class HomeCustomise(val chosen: List<String>, val max: Int, val metrics: List<HomeCustomiseMetric>)

/** Home's "Today's overview" figures, status pill and chips (RULEBOOK 1.124.0 §23). */
sealed interface HomeFiguresState {
    data object Loading : HomeFiguresState

    /** The engine had no answer: the figures say "Couldn't load the rules — try again". Never a guess. */
    data object RulesUnavailable : HomeFiguresState

    data class Ready(
        /**
         * `homeOverviewPills`, every row in its order. A row with no number shows "–": the Warnings figure while the
         * scan runs, and "Open Tasks (My Tasks)" until the rulebook can count it (proposal P208).
         */
        val figures: List<HomeOverviewPill>,
        /** `homeTodayStatus`: "Heads up" or "On track". */
        val status: String,
        /** `homeWarningsStatusLabel`: "Scanning…", "All clear" or "N active". Null: no Warnings chip. */
        val warningsChip: String?,
        /** The ⚙ sheet's metrics; null when the viewer is not an admin (`isAdminOutsideOperativeMode`). */
        val customise: HomeCustomise?,
        val fromCache: Boolean,
    ) : HomeFiguresState

}

/**
 * What this phone stored for an admin's chosen figures, under the rulebook's key (`homeOverviewMetricsStorageKey`).
 * An admin's figures wait for it, so the defaults never flash before the saved choice.
 */
sealed interface HomeStoredChoice {
    /** The key or the phone's store has not answered yet. */
    data object Loading : HomeStoredChoice

    /** The rulebook gave no key: the figures say "Couldn't load the rules — try again". */
    data object Unavailable : HomeStoredChoice

    /** [ids] null: nothing stored (the rulebook's default is shown). */
    data class Loaded(val ids: List<String>?) : HomeStoredChoice
}

/** Everything one figures build reads, as the readers give it. */
class HomeFiguresInputs(
    val viewer: ReadViewer,
    val users: List<JsonObject>,
    val operatives: List<JsonObject>,
    val managers: List<JsonObject>,
    val bookings: List<JsonObject>,
    val managerBookings: List<JsonObject>,
    val tasks: List<JsonObject>,
    val jobs: List<JsonObject>,
    /** The leave records (`parseHolidays`). */
    val leave: List<JsonObject>,
    /** The region's bank holidays loaded so far (as iOS passes `OrganizationBankHolidays.dayKeys`). */
    val nonWorkingDayKeys: List<String>,
    /** What this phone stored for the admin's metrics. */
    val chosen: HomeStoredChoice,
    val warnings: HomeWarningsCount,
    val nowMs: Long,
    val fromCache: Boolean = false,
)

/**
 * Builds Home's figures from plain inputs. Every number, title, word and gate is the rulebook's:
 * `visibleTasksForViewer` (the tasks the viewer sees), `dailyOverviewScopeFor` (whose people count),
 * `homeOverviewMetrics` (the figures), `homeOverviewPills` (which three, with titles), `homeTodayStatus`,
 * `canViewStaffWarnings` and `homeWarningsStatusLabel` (the Warnings chip), `isAdminOutsideOperativeMode` (the ⚙), and
 * for the sheet `homeOverviewChosenMetrics`, `homeOverviewMetricValue` and the catalogue constants. iOS: `HomeView`
 * (`HomeOverviewMetrics.compute`, `overviewMetricPillsRow`, `todayOverviewIsHeadsUp`, `homeSecondaryStatusRow`), which
 * still picks the figures and the pill in Swift on 1.122.3; the shared rulebook wins where they differ.
 */
class HomeFiguresBuilder(private val engine: RulebookEngine, private val session: Session) {

    suspend fun build(inputs: HomeFiguresInputs): HomeFiguresState {
        val no = HomeFiguresState.RulesUnavailable
        val who = inputs.viewer.viewer
        val role = who["role"] as? JsonObject ?: return no
        val operative = operativeMode(who)
        val admin = engine.isAdminOutsideOperativeMode(session.userDocument) ?: return no
        val staff = engine.canViewStaffWarnings(role) ?: return no
        val chosen = when (val stored = inputs.chosen) {
            is HomeStoredChoice.Loaded -> stored.ids
            HomeStoredChoice.Loading -> if (admin) return HomeFiguresState.Loading else null
            HomeStoredChoice.Unavailable -> if (admin) return no else null
        }
        val metrics = metrics(inputs) ?: return no
        val count = (inputs.warnings as? HomeWarningsCount.Count)?.active
        val pills = engine.homeOverviewPills(
            // P208: the rulebook has no count for "Open Tasks (My Tasks)" (iOS `assignedTasksCount`: open tasks
            // assigned to the viewer plus their leave decisions), so none is passed and its figure shows "–".
            operative, admin, chosen, metrics, count, assignedTasksCount = null,
        ) ?: return no
        val status = engine.homeTodayStatus(pills) ?: return no
        val chip = when {
            !staff || inputs.warnings is HomeWarningsCount.Unavailable || inputs.warnings is HomeWarningsCount.NotStaff -> null
            else -> engine.homeWarningsStatusLabel(count) ?: return no
        }
        val customise = if (admin) customise(chosen, metrics, count) ?: return no else null
        return HomeFiguresState.Ready(
            figures = pills,
            status = status,
            warningsChip = chip,
            customise = customise,
            fromCache = inputs.fromCache,
        )
    }

    /** `homeOverviewMetrics` as iOS `HomeOverviewMetrics.compute` asks it. Null: no answer. */
    private suspend fun metrics(inputs: HomeFiguresInputs): JsonObject? {
        val roster = engine.rosterPeople(inputs.users)?.people ?: return null
        val email = inputs.viewer.email ?: session.email
        val emailJson = email?.let(::JsonPrimitive) ?: JsonNull
        val operativeRows = inputs.operatives.map { row ->
            JsonObject(mapOf("id" to (row["id"] ?: JsonNull), "email" to (row["email"] ?: JsonNull), "isActive" to (row["isActive"] ?: JsonNull)))
        }
        val managerRows = inputs.managers.map { row -> JsonObject(mapOf("id" to (row["id"] ?: JsonNull), "email" to (row["email"] ?: JsonNull))) }
        // The tasks the viewer may see, as the Tasks page asks (`TasksData`; iOS `taskStore.tasks`).
        val levelViewer = JsonObject(session.userDocument + mapOf("id" to JsonPrimitive(session.uid), "email" to emailJson))
        val visible = engine.visibleTasksForViewer(JsonObject(mapOf(
            "viewer" to levelViewer,
            "tasks" to JsonArray(inputs.tasks),
            "jobs" to JsonArray(inputs.jobs),
            "roster" to JsonArray(inputs.users),
            "operatives" to JsonArray(operativeRows),
            "managers" to JsonArray(managerRows),
        ))) ?: return null
        // Whose people count on site and on leave (iOS `DailyOverviewScopeSupport.scope`).
        val people = bookingPersonInputFromRoster(roster, inputs.operatives)
        val scope = engine.dailyOverviewScopeFor(scopeInputFor(inputs.viewer, inputs.users, people, emptyList(), emptyList())) ?: return null
        return engine.homeOverviewMetrics(JsonObject(mapOf(
            "nowMs" to JsonPrimitive(inputs.nowMs),
            "timeZone" to JsonPrimitive(session.timeZone),
            "viewer" to JsonObject(mapOf("id" to JsonPrimitive(session.uid), "email" to emailJson)),
            "roster" to JsonArray(roster),
            "operatives" to JsonArray(operativeRows),
            "managers" to JsonArray(managerRows),
            "tasks" to JsonArray(visible),
            "bookings" to JsonArray(inputs.bookings.map { b ->
                bookingDay(b, "operativeId", mapOf("status" to (b["status"] ?: JsonNull)))
            }),
            "managerSiteBookings" to JsonArray(inputs.managerBookings.map { b ->
                bookingDay(b, "userId", mapOf("locationType" to (b["locationType"] ?: JsonNull)))
            }),
            "holidays" to JsonArray(inputs.leave),
            "nonWorkingDayKeys" to JsonArray(inputs.nonWorkingDayKeys.map(::JsonPrimitive)),
            "scope" to scope,
        )))
    }

    /** A booking as `homeOverviewMetrics` reads it: the person, the reader's day key and stored moment (the rulebook picks). */
    private fun bookingDay(booking: JsonObject, personField: String, extra: Map<String, kotlinx.serialization.json.JsonElement>) = JsonObject(buildMap {
        put(personField, booking[personField] ?: JsonNull)
        booking.text("dayKey")?.let { put("dayKey", JsonPrimitive(it)) }
        put("date", booking["dateMs"] ?: JsonNull)
        putAll(extra)
    })

    /** The ⚙ sheet: the catalogue with each metric's number now. Null: no answer. */
    private suspend fun customise(stored: List<String>?, metrics: JsonObject, warnings: Int?): HomeCustomise? {
        val catalog = engine.homeOverviewCatalog() ?: return null
        val chosen = engine.homeOverviewChosenMetrics(stored) ?: return null
        val rows = catalog.metrics.map { metric ->
            val value = engine.homeOverviewMetricValue(metric.id, metrics, warnings) ?: return null
            HomeCustomiseMetric(metric.id, metric.catalogTitle, metric.pillTitle, value.value)
        }
        return HomeCustomise(chosen, catalog.max, rows)
    }
}
