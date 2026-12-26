package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.timesheetNotSavedMessage
import us.projectplanner.android.rulebook.timesheetSavePlan
import java.util.concurrent.atomic.AtomicLong

/**
 * Something a save could not keep: `timesheetNotSavedMessage`; [message] null when the rulebook gave no words. [loss]: which save
 * lost something last, another number for each, so the page goes to the words again when the same thing is lost twice.
 */
data class NotSavedNotice(val message: String?, val loss: Long = 0)

/** `timesheetSavePlan`'s answer for one save, and whether that save itself could not keep something ([TimesheetNotSaved.plan]). */
internal class PlannedSave(val plan: JsonObject, val lost: Boolean)

/**
 * What saves of each timesheet could not keep because somebody else changed it at the same time (rulebook 1.190.0, point 41;
 * web `TimesheetPeriodPage`): shown until the person closes it or that same thing is saved. `timesheetSavePlan` works the list
 * out; this only holds it between saves, for one login, company and sheet, while the app is open.
 */
class TimesheetNotSaved(private val engine: RulebookEngine) {
    private data class Left(val list: JsonArray, val loss: Long, val lastSaveLost: Boolean)

    private val sheets = MutableStateFlow<Map<String, Left>>(emptyMap())

    /** Starts at the time, so a number that a page kept from before the app was closed never comes back. */
    private val losses = AtomicLong(System.currentTimeMillis())

    private fun key(session: Session, documentId: String) = "${session.uid}/${session.organizationId}/$documentId"

    private val JsonObject.notSaved: JsonArray? get() = (this["notSaved"] as? JsonArray)?.takeIf { it.isNotEmpty() }

    /**
     * `timesheetSavePlan` of [input], given what is shown now (`notSavedShown`; left out while nothing is, as an empty list is never
     * sent): its `notSaved` is everything there is to say after the save. That names what an earlier save lost too, so with
     * something shown the rule is asked once more without it, for what this save itself loses. Null: no answer.
     */
    internal suspend fun plan(session: Session, documentId: String, input: Map<String, JsonElement>): PlannedSave? {
        val shown = sheets.value[key(session, documentId)]?.list
        val plan = engine.timesheetSavePlan(JsonObject(if (shown == null) input else input + ("notSavedShown" to shown))) ?: return null
        val own = if (shown == null || plan.notSaved == null) plan else engine.timesheetSavePlan(JsonObject(input)) ?: return null
        return PlannedSave(plan, lost = own.notSaved != null)
    }

    /**
     * The save [planned] was for is on the server (or had nothing to write): its `notSaved` stands in place of what was shown. Null:
     * it was there already, so nothing was planned, and what is shown stays.
     */
    internal fun saved(session: Session, documentId: String, planned: PlannedSave?) {
        val key = key(session, documentId)
        val loss = if (planned?.lost == true) losses.incrementAndGet() else null
        sheets.update { now ->
            val shown = now[key]
            val list = if (planned == null) shown?.list else planned.plan.notSaved
            if (list == null) now - key else now + (key to Left(list, loss ?: shown?.loss ?: 0, lastSaveLost = loss != null))
        }
    }

    /** Whether the last save of this sheet could not keep something: the notice says so, and the phone does not say "saved". */
    fun lastSaveLost(session: Session, documentId: String): Boolean = sheets.value[key(session, documentId)]?.lastSaveLost == true

    /** "Close" on the notice. */
    fun close(session: Session, documentId: String) = sheets.update { it - key(session, documentId) }

    /** The notice over the sheet; null when there is nothing to say. */
    fun notice(session: Session, documentId: String): Flow<NotSavedNotice?> =
        sheets.map { it[key(session, documentId)]?.let { left -> left.list to left.loss } }.distinctUntilChanged()
            .map { left -> left?.let { (list, loss) -> NotSavedNotice(engine.timesheetNotSavedMessage(list)?.value, loss) } }
}
