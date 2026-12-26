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

/** Something a save could not keep: `timesheetNotSavedMessage`; [message] null when the rulebook gave no words. */
data class NotSavedNotice(val message: String?)

/**
 * What saves of each timesheet could not keep because somebody else changed it at the same time (rulebook 1.190.0, point 41;
 * web `TimesheetPeriodPage`): shown until the person closes it or that same thing is saved. `timesheetSavePlan` works the list
 * out; this only holds it between saves, for one login, company and sheet, while the app is open.
 */
class TimesheetNotSaved(private val engine: RulebookEngine) {
    private val lists = MutableStateFlow<Map<String, JsonArray>>(emptyMap())

    private fun key(session: Session, documentId: String) = "${session.uid}/${session.organizationId}/$documentId"

    /** `notSavedShown` for the next `timesheetSavePlan`; no key while nothing is shown (an empty list is never sent). */
    internal fun shown(session: Session, documentId: String): Map<String, JsonElement> =
        lists.value[key(session, documentId)]?.let { mapOf("notSavedShown" to it) }.orEmpty()

    /** The save [plan] was for is on the server (or had nothing to write): its `notSaved` stands in place of what was shown. */
    internal fun saved(session: Session, documentId: String, plan: JsonObject?) {
        val list = (plan ?: return)["notSaved"] as? JsonArray
        lists.update { if (list.isNullOrEmpty()) it - key(session, documentId) else it + (key(session, documentId) to list) }
    }

    /** "Close" on the notice. */
    fun close(session: Session, documentId: String) = lists.update { it - key(session, documentId) }

    /** The notice over the sheet; null when there is nothing to say. */
    fun notice(session: Session, documentId: String): Flow<NotSavedNotice?> =
        lists.map { it[key(session, documentId)] }.distinctUntilChanged().map { list -> list?.let { NotSavedNotice(engine.timesheetNotSavedMessage(it)?.value) } }
}
