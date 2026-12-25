package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.MainMenuDetailsInput
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.assignedQualificationExpiriesEach
import us.projectplanner.android.rulebook.mainMenuRowDetails
import us.projectplanner.android.rulebook.text

/** The More sheet's row details. */
sealed interface MenuDetails {
    /** A list or the viewer has not answered yet: no row shows a detail, the menu works as usual. */
    data object Loading : MenuDetails

    /** The engine had no answer: one "Couldn't load the rules — try again" line, the menu still works. */
    data object RulesUnavailable : MenuDetails

    /** The detail of each row id the rulebook gave one (`mainMenuRowDetails`; a row with none is not in [details]). */
    data class Ready(val details: Map<String, String>) : MenuDetails
}

/**
 * The More sheet's row details from the session's own lists (no read of its own): the clients, jobs, operatives,
 * managers and viewer of [org], through `mainMenuRowDetails` (RULEBOOK §35, 1.137.0, P381). iOS: `MainMenuCatalog.subtitle`
 * and `toolBadge` over `ProjectStore` and `OperativeStore` (MainMenuCatalog.swift :409–514). Now is [nowMs] in ISO-8601 UTC
 * and the zone is the organisation's ([Session.timeZone]), never the phone's. Kotlin counts nothing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MainMenuDetailsData(
    engine: RulebookEngine,
    org: OrganizationData,
    session: Session,
    nowMs: () -> Long = System::currentTimeMillis,
) {
    private val builder = MainMenuDetailsBuilder(engine, session.timeZone, nowMs)

    val details: Flow<MenuDetails> = combine(org.clients, org.jobs, org.operatives, org.managers, org.viewer) { clients, jobs, operatives, managers, viewer ->
        MainMenuDetailsBuilder.Inputs(clients, jobs, operatives, managers, viewer)
    }
        .distinctUntilChanged()
        .mapLatest(builder::build)
        .distinctUntilChanged()
}

/**
 * [MainMenuDetailsData]'s answer for one set of lists: Loading until every list and the viewer answered (rows from the
 * phone's cache count, as iOS's stores show what they hold), RulesUnavailable when one of them or the rulebook had no
 * answer, else `mainMenuRowDetails`' words. [timeZone] is the organisation's.
 */
class MainMenuDetailsBuilder(
    private val engine: RulebookEngine,
    private val timeZone: String,
    private val nowMs: () -> Long,
) {
    data class Inputs(val clients: Live, val jobs: Live?, val operatives: Live, val managers: Live, val viewer: ViewerState)

    /** The operatives the qualification rows were last made from, and those rows. */
    private var qualificationCache: Pair<List<JsonObject>, List<JsonObject>>? = null

    suspend fun build(inputs: Inputs): MenuDetails {
        val lists = listOf(inputs.clients, inputs.jobs, inputs.operatives, inputs.managers)
        if (inputs.viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable }) return MenuDetails.RulesUnavailable
        val viewer = inputs.viewer as? ViewerState.Ready ?: return MenuDetails.Loading
        val (clients, jobs, operatives, managers) = lists.map { it as? Live.Rows ?: return MenuDetails.Loading }
        val qualifications = qualificationRows(operatives.items) ?: return MenuDetails.RulesUnavailable
        val answer = engine.mainMenuRowDetails(MainMenuDetailsInput(
            clients = clients.items,
            jobs = jobs.everyJob,
            operatives = operatives.items,
            managers = managers.items,
            qualifications = qualifications,
            viewer = viewer.viewer.viewer,
            referenceIso = DailyOverviewInput.iso(nowMs()),
            timeZone = timeZone,
        )) ?: return MenuDetails.RulesUnavailable
        return MenuDetails.Ready(answer)
    }

    /**
     * Each operatives row as iOS `Operative.rulebookQualificationRow` passes it (as the Warnings page builds them): the
     * rulebook's `assignedQualificationExpiries` for the expiries. Kept until the operatives change. Null without an answer.
     */
    private suspend fun qualificationRows(operatives: List<JsonObject>): List<JsonObject>? {
        qualificationCache?.takeIf { it.first == operatives }?.let { return it.second }
        val expiriesOfEach = engine.assignedQualificationExpiriesEach(operatives) ?: return null
        val rows = operatives.zip(expiriesOfEach) { row, expiries ->
            JsonObject(mapOf(
                "id" to (row["id"] ?: JsonNull),
                "isActive" to (row["isActive"] ?: JsonPrimitive(true)),
                "email" to JsonPrimitive(row.text("email").orEmpty().trim().lowercase()),
                "name" to (row["name"] ?: JsonPrimitive("")),
                "expiries" to JsonArray(expiries),
            ))
        }
        qualificationCache = operatives to rows
        return rows
    }
}
