package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.OwnQualificationReminder
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.assignedQualificationExpiriesEach
import us.projectplanner.android.rulebook.ownQualificationReminders
import us.projectplanner.android.rulebook.ownQualificationRemindersHeading
import us.projectplanner.android.rulebook.text

/**
 * An `operatives` row as `qualificationExpiryRows` and `ownQualificationReminders` take it, with the rulebook's
 * `assignedQualificationExpiries`. iOS: `Operative.rulebookQualificationRow`. Null: no answer.
 */
internal suspend fun RulebookEngine.qualificationExpiryOperative(row: JsonObject): JsonObject? = qualificationExpiryOperatives(listOf(row))?.single()

/** [qualificationExpiryOperative] of each of [rows], in order, asked together (known issue #1421). Null: no answer for one of them. */
internal suspend fun RulebookEngine.qualificationExpiryOperatives(rows: List<JsonObject>): List<JsonObject>? =
    rows.zip(assignedQualificationExpiriesEach(rows) ?: return null) { row, expiries ->
        JsonObject(mapOf(
            "id" to (row["id"] ?: JsonNull),
            "isActive" to (row["isActive"] ?: JsonPrimitive(true)),
            "email" to JsonPrimitive(row.text("email").orEmpty().trim().lowercase()),
            "name" to (row["name"] ?: JsonPrimitive("")),
            "expiries" to JsonArray(expiries),
        ))
    }

/** "Qualification reminders" above a person's own tasks (iOS `TasksDetailView.qualificationExpiryBannerItems`). */
sealed interface OwnQualificationReminders {
    /** Nothing runs out within a month, the person is not in operative mode, or it is still loading: no section, as iOS. */
    data object None : OwnQualificationReminders

    /** Somebody in operative mode, and no answer for their qualifications. */
    data object RulesUnavailable : OwnQualificationReminders

    /** [heading]: `OWN_QUALIFICATION_REMINDERS_HEADING`. [rows] in the rulebook's order. */
    data class Shown(val heading: String, val rows: List<OwnQualificationReminder>) : OwnQualificationReminders
}

/**
 * The signed-in operative's own qualifications that have run out or do within a month (RULEBOOK 1.179.0 §34, P791), for the
 * Tasks hub: `ownQualificationReminders` over every `operatives` row of their account (`bookingIdsForAccount`), asked again
 * at the organisation's midnight. Who is in operative mode is `taskViewerRole`'s answer.
 */
class OwnQualificationRemindersData(
    private val engine: RulebookEngine,
    org: OrganizationData,
    private val session: Session,
    nowMs: () -> Long = System::currentTimeMillis,
) {
    private data class Inputs(val viewer: ViewerState, val operatives: Live, val nowMs: Long)

    val state: Flow<OwnQualificationReminders> = combine(org.viewer, org.operatives, organizationMidnights(engine, session.timeZone, nowMs)) { viewer, operatives, now ->
        Inputs(viewer, operatives, now)
    }
        .mapLatestAgain(org.asked, { it == OwnQualificationReminders.RulesUnavailable }) { build(engine, session.timeZone, it.viewer, it.operatives, it.nowMs) }
        .distinctUntilChanged()

    internal companion object {
        suspend fun build(engine: RulebookEngine, timeZone: String, viewer: ViewerState, operatives: Live, nowMs: Long): OwnQualificationReminders {
            // Who this person is not known: the tasks under this say so themselves, from the same answer.
            if (viewer !is ViewerState.Ready || operatives !is Live.Rows || !operativeMode(viewer.viewer.viewer)) return OwnQualificationReminders.None
            // `bookingIdsForAccount` lists an id once whatever its letter case, so a row is matched in either spelling.
            val ids = viewer.viewer.allOwnBookingIds.map { it.lowercase() }.toSet()
            val own = operatives.items.filter { it.text("id")?.lowercase() in ids }
            if (own.isEmpty()) return OwnQualificationReminders.None
            val no = OwnQualificationReminders.RulesUnavailable
            val rows = own.map { engine.qualificationExpiryOperative(it) ?: return no }
            val reminders = engine.ownQualificationReminders(rows, DailyOverviewInput.iso(nowMs), timeZone) ?: return no
            if (reminders.isEmpty()) return OwnQualificationReminders.None
            return OwnQualificationReminders.Shown(engine.ownQualificationRemindersHeading() ?: return no, reminders)
        }
    }
}
