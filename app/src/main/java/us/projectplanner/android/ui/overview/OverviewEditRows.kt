package us.projectplanner.android.ui.overview

import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.BookingAccess
import us.projectplanner.android.data.BookingEditor
import us.projectplanner.android.data.DailyOverviewState
import us.projectplanner.android.data.EditableBooking
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.jobOfBooking
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canScheduleOperatives
import us.projectplanner.android.rulebook.text

/** A row Edit booking can open, with the job its card names (null for Site survey). */
internal data class OverviewEditRow(val row: JsonObject, val booking: EditableBooking, val job: JsonObject?, val place: String?)

/** The rows of a day that open Edit booking (iOS DailyOverviewView.openEditSheet), and who may change each one. */
internal class OverviewEditRows(private val engine: RulebookEngine, private val editor: BookingEditor) {
    /**
     * The By project and Site survey rows that open Edit booking. "Other" rows stay read only, and an "Unknown job" card
     * (no loaded job) too, as iOS.
     */
    fun of(state: DailyOverviewState.Ready): List<OverviewEditRow> {
        val out = mutableListOf<OverviewEditRow>()
        for (card in state.day.objects("jobCards")) {
            val jobId = card.text("jobId") ?: continue
            val job = state.jobs.firstOrNull { it.text("id") == jobId } ?: continue
            val place = "${card.text("jobNumber").orEmpty()} ${card.text("siteName").orEmpty()}".trim()
            for (row in card.objects("people")) storedBooking(row, state)?.let { out += OverviewEditRow(row, it, job, place) }
        }
        for (row in state.day.objects("siteSurveyRows")) storedBooking(row, state)?.let { out += OverviewEditRow(row, it, null, null) }
        return out
    }

    /**
     * The job whose managers may change [edit]'s booking: the card's, or the small work of the same id when the booking
     * says it is on that one ([jobOfBooking]). Null: no answer.
     */
    suspend fun jobOf(edit: OverviewEditRow, state: DailyOverviewState.Ready): Answered<JsonObject>? {
        val id = edit.job?.text("id") ?: return Answered(null)
        return engine.jobOfBooking(edit.booking.stored, id, state.jobs, state.twinSmallWorks)
    }

    /**
     * `canScheduleOperatives` (iOS `canOpenJobScheduling`, `canBookLabour`) and `canWriteBooking` for each row's booking
     * ([BookingEditor.mayEdit]): the ids of the rows that open. No answer: not editable (never a guess).
     */
    suspend fun editable(session: Session, state: DailyOverviewState.Ready): Set<String> {
        if (engine.canScheduleOperatives(session.userDocument) != true) return emptySet()
        val viewer = state.viewer ?: return emptySet()
        return of(state).filter { edit ->
            val job = jobOf(edit, state) ?: return@filter false
            editor.mayEdit(BookingAccess(viewer, job.value, state.managers), edit.booking, session.timeZone) == true
        }.mapNotNull { it.row.text("id") }.toSet()
    }

    /**
     * A row's stored booking (iOS `RowDocuments`): labour (`op-`), manager schedule (`mgr-`) and subcontractor rows. A
     * subcontractor row carries no `bookingId`; its id is `sub-{booking id}` (`dailyOverviewDay`, iOS DailyOverviewView
     * `openEditSheet` reads it the same way).
     */
    private fun storedBooking(row: JsonObject, state: DailyOverviewState.Ready): EditableBooking? = when (row.text("kind")) {
        "operative" -> row.text("bookingId")?.let { id -> state.labourDocuments[id]?.let { EditableBooking(BookingCollection.LABOUR, id, it) } }
        "manager" -> row.text("bookingId")?.let { id -> state.managerDocuments[id]?.let { EditableBooking(BookingCollection.MANAGER_SCHEDULE, id, it) } }
        "subcontractor" -> row.text("id")?.takeIf { it.startsWith(SUB_ROW_PREFIX) }?.removePrefix(SUB_ROW_PREFIX)?.let { id ->
            state.subcontractorDocuments[id]?.let { EditableBooking(BookingCollection.SUBCONTRACTOR, id, it) }
        }
        else -> null
    }

    private companion object {
        /** `dailyOverviewDay`'s id prefix for a subcontractor booking row (`sub-{booking id}`). */
        const val SUB_ROW_PREFIX = "sub-"
    }
}
