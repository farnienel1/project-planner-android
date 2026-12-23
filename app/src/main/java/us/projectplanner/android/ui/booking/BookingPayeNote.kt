package us.projectplanner.android.ui.booking

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.BookingPersonPay
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.textConstant

/** The rulebook's words for the PAYE line: "This user is PAYE and is not paid hourly." */
internal const val PAYE_NOTE = "BOOKING_PERSON_PAYE_NOTE"

/**
 * Shows the PAYE line on a labour booking's Edit booking when the person is PAYE on the booking's day
 * ([BookingPersonPay], `bookingPersonIsPayeOnDay`; P73; iOS `LabourBookingEditOptions.isPaye`). The editor opens without
 * waiting for it; a viewer who may not see this person's pay (`canViewPersonPay`), not known, or no rulebook answer, is
 * no line. Any other booking keeps what the editor set itself.
 *
 * Runs in [scope] (the editor's own, cancelled when it closes).
 */
fun followPayeNote(
    scope: CoroutineScope,
    engine: RulebookEngine,
    pay: BookingPersonPay,
    session: Session,
    users: List<JsonObject>,
    operatives: List<JsonObject>,
    controller: BookingEditorController,
): Job = scope.launch {
    val target = controller.target
    if (pay.isPaye(session.organizationId, session.user, target.booking, target.dayKey, users, operatives, session.timeZone) == true) {
        controller.setPayeNote(engine.textConstant(PAYE_NOTE))
    }
}
