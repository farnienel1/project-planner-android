package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.HomeOverviewPill
import us.projectplanner.android.rulebook.HomeTaskLimitBanner
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canViewStaffWarnings
import us.projectplanner.android.rulebook.dailyOverviewScopeFor
import us.projectplanner.android.rulebook.homeOverviewCatalog
import us.projectplanner.android.rulebook.homeOverviewChosenMetrics
import us.projectplanner.android.rulebook.homeOverviewMetricValue
import us.projectplanner.android.rulebook.homeOverviewMetrics
import us.projectplanner.android.rulebook.homeOverviewPills
import us.projectplanner.android.rulebook.homePendingTasks
import us.projectplanner.android.rulebook.homeTaskLimitBanner
import us.projectplanner.android.rulebook.homeTodayStatus
import us.projectplanner.android.rulebook.homeWarningsStatusLabel
import us.projectplanner.android.rulebook.isAdminOutsideOperativeMode
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.visibleTasksForViewer
import java.util.concurrent.atomic.AtomicReference

/** Where Home's warnings count stands (the same scan as the Warnings page, [WarningsData]). */
sealed interface HomeWarningsCount {
    /** Not an admin or manager (`canViewStaffWarnings` false): no scan, no chip. */
    data object NotStaff : HomeWarningsCount

    /** The scan is running: the chip says "Scanning…", a warnings figure shows "–". */
    data object Scanning : HomeWarningsCount

    /** The scan had no answer from the rulebook: the chip and a warnings figure show "–". */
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
         * scan runs. "Open Tasks (My Tasks)" is `homePendingTasks`' count (P208).
         */
        val figures: List<HomeOverviewPill>,
        /** `homeTodayStatus`: "Heads up" or "On track". */
        val status: String,
        /** The ⚙ sheet's metrics; null when the viewer is not an admin (`isAdminOutsideOperativeMode`). */
        val customise: HomeCustomise?,
        val fromCache: Boolean,
        /** `homeTaskLimitBanner`: the admins' task-limit banner (P209); null when there is none. */
        val taskLimit: HomeTaskLimitBanner? = null,
    ) : HomeFiguresState

}

/**
 * Home's Warnings and Tasks chips (iOS `homeSecondaryStatusRow`, HomeView.swift:887–913), drawn whether or not the
 * figures loaded. A chip with no number shows "–" (as iOS `WarningsDisplayPhase.homeMetricValue`) and still opens its
 * page.
 */
data class HomeChips(
    /** `canViewStaffWarnings` answered yes: the Warnings chip is drawn. */
    val showWarnings: Boolean = false,
    /** `homeWarningsStatusLabel`: "Scanning…", "All clear" or "N active". Null: the scan had no answer ("–"). */
    val warnings: String? = null,
    /** `homePendingTasks`' label, "5 pending" (P208). Null: not read yet, or no answer ("–"). */
    val tasks: String? = null,
)

/** The figures and the chips built from one read of the inputs. */
data class HomeHeader(val figures: HomeFiguresState, val chips: HomeChips)

/**
 * The figures last worked out stand while the same lists are read again, as [answerStands]: when the app was away for some
 * seconds Home does not go back to its first look, and the open ⚙ sheet stays open (known issue #1241). Never over
 * "Couldn't load the rules", and never the Warnings chip: an "All clear" from before could be untrue by now (known issue #360).
 * Right before a `shareIn`: it remembers over its starts.
 */
internal fun Flow<HomeHeader>.figuresStand(): Flow<HomeHeader> {
    val last = AtomicReference<HomeHeader?>(null)
    return map { next ->
        if (next.figures == HomeFiguresState.Loading) last.get()?.let { it.copy(chips = it.chips.copy(warnings = next.chips.warnings)) } ?: next
        else next.also { last.set(it.takeIf { h -> h.figures is HomeFiguresState.Ready }) }
    }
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
    /** Every task of the organisation (the session's tasks listener): the task-limit banner counts them all. */
    val tasks: List<JsonObject>,
    val jobs: List<JsonObject>,
    /** The leave records (`parseHolidays`): the figures' leave and the requests `homePendingTasks` counts. */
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
 * `canViewStaffWarnings` and `homeWarningsStatusLabel` (the Warnings chip), `homePendingTasks` (the Tasks chip and
 * "Open Tasks (My Tasks)", P208), `homeTaskLimitBanner` (P209), `isAdminOutsideOperativeMode` (the ⚙), and
 * for the sheet `homeOverviewChosenMetrics`, `homeOverviewMetricValue` and the catalogue constants. iOS: `HomeView`
 * (`HomeOverviewMetrics.compute`, `overviewMetricPillsRow`, `todayOverviewIsHeadsUp`, `homeSecondaryStatusRow`), which
 * still picks the figures and the pill in Swift on 1.122.3; the shared rulebook wins where they differ.
 */
class HomeFiguresBuilder(private val engine: RulebookEngine, private val session: Session) {

    suspend fun build(inputs: HomeFiguresInputs): HomeFiguresState = header(inputs).figures

    /**
     * The figures and the chips from one read of the inputs. Each chip stands on its own (iOS `homeSecondaryStatusRow`
     * draws both whatever the figures do): a chip whose number had no answer shows "–" and still opens its page, while
     * the figures keep "Couldn't load the rules — try again" for their own missing answers.
     */
    suspend fun header(inputs: HomeFiguresInputs): HomeHeader {
        val role = inputs.viewer.viewer["role"] as? JsonObject
        val email = inputs.viewer.email ?: session.email
        val emailJson = email?.let(::JsonPrimitive) ?: JsonNull
        val visible = visibleTasks(inputs, emailJson)
        val roster = engine.rosterPeople(inputs.users)?.people
        // P208: "Open Tasks (My Tasks)" and the Tasks chip are `homePendingTasks` (iOS `assignedTasksCount`).
        val pending = if (role != null && roster != null && visible != null) pendingTasks(inputs, role, roster, visible, emailJson) else null
        val chips = chips(inputs.viewer, inputs.warnings).copy(tasks = pending?.label)
        return HomeHeader(figures(inputs, role, emailJson, visible, roster, pending), chips)
    }

    /**
     * The chips before the lists are read: the Warnings chip for people who may open Warnings (`canViewStaffWarnings`)
     * with `homeWarningsStatusLabel`'s words, and the Tasks chip with no number yet ("–").
     */
    suspend fun chips(viewer: ReadViewer, warnings: HomeWarningsCount): HomeChips {
        val role = viewer.viewer["role"] as? JsonObject ?: return HomeChips()
        if (warnings is HomeWarningsCount.NotStaff || engine.canViewStaffWarnings(role) != true) return HomeChips()
        val words = when (warnings) {
            is HomeWarningsCount.Count -> engine.homeWarningsStatusLabel(warnings.active)
            HomeWarningsCount.Scanning -> engine.homeWarningsStatusLabel(null)
            else -> null
        }
        return HomeChips(showWarnings = true, warnings = words)
    }

    private suspend fun figures(
        inputs: HomeFiguresInputs,
        role: JsonObject?,
        emailJson: kotlinx.serialization.json.JsonElement,
        visible: List<JsonObject>?,
        roster: List<JsonObject>?,
        pending: us.projectplanner.android.rulebook.HomePendingTasks?,
    ): HomeFiguresState {
        val no = HomeFiguresState.RulesUnavailable
        if (role == null) return no
        val operative = operativeMode(inputs.viewer.viewer)
        val admin = engine.isAdminOutsideOperativeMode(session.userDocument) ?: return no
        val chosen = when (val stored = inputs.chosen) {
            is HomeStoredChoice.Loaded -> stored.ids
            HomeStoredChoice.Loading -> if (admin) return HomeFiguresState.Loading else null
            HomeStoredChoice.Unavailable -> if (admin) return no else null
        }
        if (visible == null || roster == null || pending == null) return no
        val metrics = metrics(inputs, roster, visible, emailJson) ?: return no
        val count = (inputs.warnings as? HomeWarningsCount.Count)?.active
        val pills = engine.homeOverviewPills(
            operative, admin, chosen, metrics, count, assignedTasksCount = pending.count,
        ) ?: return no
        val status = engine.homeTodayStatus(pills) ?: return no
        val customise = if (admin) customise(chosen, metrics, count) ?: return no else null
        // P209: the admins' banner over every task of the organisation (the rulebook decides who sees it).
        val limit = engine.homeTaskLimitBanner(session.userDocument, inputs.jobs, inputs.tasks) ?: return no
        return HomeFiguresState.Ready(
            figures = pills,
            status = status,
            customise = customise,
            fromCache = inputs.fromCache,
            taskLimit = limit.value,
        )
    }

    /** The tasks the viewer may see, as the Tasks page asks (`TasksData`; iOS `taskStore.tasks`). Null: no answer. */
    private suspend fun visibleTasks(inputs: HomeFiguresInputs, emailJson: kotlinx.serialization.json.JsonElement): List<JsonObject>? {
        val levelViewer = JsonObject(session.userDocument + mapOf("id" to JsonPrimitive(session.uid), "email" to emailJson))
        return engine.visibleTasksForViewer(JsonObject(mapOf(
            "viewer" to levelViewer,
            "tasks" to JsonArray(inputs.tasks),
            "jobs" to JsonArray(inputs.jobs),
            "roster" to JsonArray(inputs.users),
            "operatives" to JsonArray(operativeRows(inputs)),
            "managers" to JsonArray(managerRows(inputs)),
        )))
    }

    private fun operativeRows(inputs: HomeFiguresInputs) = inputs.operatives.map { row ->
        JsonObject(mapOf("id" to (row["id"] ?: JsonNull), "email" to (row["email"] ?: JsonNull), "isActive" to (row["isActive"] ?: JsonNull)))
    }

    private fun managerRows(inputs: HomeFiguresInputs) =
        inputs.managers.map { row -> JsonObject(mapOf("id" to (row["id"] ?: JsonNull), "email" to (row["email"] ?: JsonNull))) }

    /**
     * `homePendingTasks` as iOS `HomeView.assignedTasksCount` counts: the viewer's own open tasks among those they see,
     * the leave requests they may decide (`leaveDecisionQueue` with the viewer's id and role, every leave record and the
     * users rows, as the Annual leave page asks), and the qualifications (each catalogue row's
     * `assignedQualificationExpiries`, now, the organisation's zone), always passed: the rulebook keeps the viewer's own
     * rows and counts them only for an operative (`permissionLevelOf(user)`). Null: no answer.
     */
    private suspend fun pendingTasks(
        inputs: HomeFiguresInputs,
        role: JsonObject,
        roster: List<JsonObject>,
        visible: List<JsonObject>,
        emailJson: kotlinx.serialization.json.JsonElement,
    ): us.projectplanner.android.rulebook.HomePendingTasks? {
        // Always passed: whose qualifications count is the rulebook's (`permissionLevelOf(user)`), not Kotlin's.
        val qualifications = run {
            val rows = engine.qualificationExpiryOperatives(inputs.operatives) ?: return null
            JsonObject(mapOf(
                "referenceIso" to JsonPrimitive(DailyOverviewInput.iso(inputs.nowMs)),
                "timeZone" to JsonPrimitive(session.timeZone),
                "operatives" to JsonArray(rows),
            ))
        }
        return engine.homePendingTasks(JsonObject(mapOf(
            "user" to session.userDocument,
            "viewer" to JsonObject(mapOf("id" to JsonPrimitive(session.uid), "email" to emailJson)),
            "roster" to JsonArray(roster),
            "operatives" to JsonArray(operativeRows(inputs)),
            "managers" to JsonArray(managerRows(inputs)),
            "tasks" to JsonArray(visible),
            "leave" to JsonObject(mapOf(
                "viewer" to JsonObject(mapOf("id" to JsonPrimitive(session.uid), "role" to role)),
                "requests" to JsonArray(inputs.leave),
                "roster" to JsonArray(inputs.users),
            )),
            "qualifications" to qualifications,
        )))
    }

    /** `homeOverviewMetrics` as iOS `HomeOverviewMetrics.compute` asks it. Null: no answer. */
    private suspend fun metrics(
        inputs: HomeFiguresInputs,
        roster: List<JsonObject>,
        visible: List<JsonObject>,
        emailJson: kotlinx.serialization.json.JsonElement,
    ): JsonObject? {
        val operativeRows = operativeRows(inputs)
        val managerRows = managerRows(inputs)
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
