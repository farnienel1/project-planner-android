package us.projectplanner.android.ui.booking

import us.projectplanner.android.R
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.ui.booking.BookingEditRouting.MessageKind
import us.projectplanner.android.ui.booking.BookingEditRouting.Outcome

/**
 * What the app says of a booking's save or delete once its page has closed, in the words the page has for it; [about]: whose
 * booking and which day ("Sam Lee, Wed 9 Dec"). Null: it went through, so nothing is said. On the open page a delete that was
 * refused can be its sound alone (iOS `Feedback.play`), as the booking is still there to see; here nothing is, so it is said.
 */
internal fun Outcome.lateReason(about: String): LateReason? = when (this) {
    Outcome.Silent -> null
    is Outcome.Message -> refused(about)
    is Outcome.NotSaved -> why.refused(about, otherwise = R.string.booking_not_saved)
    is Outcome.NotDeleted -> text?.let { LateReason.Words(it, about) } ?: LateReason.Own(R.string.booking_not_deleted_fallback, about)
    is Outcome.NotDeletedInEditor -> why.refused(about)
    is Outcome.NotSavedInEditor -> why.refused(about, otherwise = R.string.booking_not_saved)
    is Outcome.DeletedWithWarning -> LateReason.Warning(R.string.booking_deleted, warning)
}

/** This message's words as [bookingEditMessageText] has them, when it is a refusal; [otherwise] when it was given none. */
private fun Outcome.Message.refused(about: String, otherwise: Int = R.string.booking_not_deleted_fallback): LateReason? = when (kind) {
    MessageKind.SAVED, MessageKind.PENDING_SYNC, MessageKind.DELETED -> null
    MessageKind.TEXT -> text?.let { LateReason.Words(it, about) } ?: LateReason.Own(otherwise, about)
    MessageKind.NOT_ALLOWED -> LateReason.Own(R.string.booking_not_allowed, about)
    MessageKind.UNREADABLE -> LateReason.Own(R.string.booking_unreadable, about)
    MessageKind.RULES_UNAVAILABLE -> LateReason.NoRules(about)
    MessageKind.NOT_SAVED -> LateReason.Own(otherwise, about)
}
