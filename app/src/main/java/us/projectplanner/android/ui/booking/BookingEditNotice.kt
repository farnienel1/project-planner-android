package us.projectplanner.android.ui.booking

import us.projectplanner.android.ui.applock.LocalAppLockCovering
import androidx.compose.foundation.layout.padding
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R

/**
 * A booking save or delete's outcome, as iOS shows it (owner decision 14 Dec, Q23: match the iPhone): the sound and
 * haptic alone (played by the save itself), iOS's "Booking not saved" alert for a refused save, its "Booking not deleted"
 * alert for a refused labour delete from Edit booking, or the "Booking deleted" alert with the rulebook's signed-timesheet warning. The only short message left is
 * "Couldn't load the rules — try again" ([BookingEditRouting.shows]). Shape only: every text is a fixed iPhone word or
 * the result's own.
 *
 * Tags: `"$tag"` (the snackbar host) and `"$tag" + "OK"` (an alert's OK). Used by Daily Overview
 * (`dailyOverview.notice`) and My Schedule (`schedule.notice`).
 */
@Composable
fun BookingEditNotice(posted: BookingEditRouting.Notice?, onShownId: (Long) -> Unit, tag: String, modifier: Modifier = Modifier) {
    val snackbar = remember { SnackbarHostState() }
    val notice = posted?.outcome
    val onShown = { posted?.let { onShownId(it.id) }; Unit }
    val message = (notice as? BookingEditRouting.Outcome.Message)?.takeIf(BookingEditRouting::shows)?.let { bookingEditMessageText(it) }
    LaunchedEffect(posted) {
        when {
            notice == null -> Unit
            notice is BookingEditRouting.Outcome.Silent || notice is BookingEditRouting.Outcome.NotDeletedInEditor ||
                notice is BookingEditRouting.Outcome.NotSavedInEditor -> onShown()
            // iOS: the sound and haptic only (already played); nothing to show.
            notice is BookingEditRouting.Outcome.Message && message == null -> onShown()
            // Shown first, then cleared: clearing it first would change this effect's key and cancel the snackbar.
            message != null -> {
                snackbar.showSnackbar(message)
                onShown()
            }
        }
    }
    SnackbarHost(snackbar, modifier.padding(16.dp).testTag(tag))
    // The alerts wait while the app lock is over the app (a save's answer can arrive then).
    when (val shown = notice.takeIf { !LocalAppLockCovering.current }) {
        is BookingEditRouting.Outcome.NotSaved -> AlertDialog(
            onDismissRequest = onShown,
            title = { Text(stringResource(R.string.booking_not_saved_title)) },
            text = { Text(underBooking(shown.about, bookingEditMessageText(shown.why))) },
            confirmButton = {
                TextButton(onClick = onShown, modifier = Modifier.testTag("${tag}OK")) { Text(stringResource(R.string.ok)) }
            },
        )
        is BookingEditRouting.Outcome.NotDeleted -> AlertDialog(
            onDismissRequest = onShown,
            title = { Text(stringResource(R.string.booking_not_deleted)) },
            text = { Text(underBooking(posted?.about, shown.text ?: stringResource(R.string.booking_not_deleted_fallback))) },
            confirmButton = {
                TextButton(onClick = onShown, modifier = Modifier.testTag("${tag}OK")) { Text(stringResource(R.string.ok)) }
            },
        )
        is BookingEditRouting.Outcome.DeletedWithWarning -> AlertDialog(
            onDismissRequest = onShown,
            title = { Text(stringResource(R.string.booking_deleted)) },
            text = { Text(shown.warning) },
            confirmButton = {
                TextButton(onClick = onShown, modifier = Modifier.testTag("${tag}OK")) { Text(stringResource(R.string.ok)) }
            },
        )
        else -> Unit
    }
}

/** An alert's [words] under whose booking and which day it is [about], when that is known: a slow answer can show after another booking was opened. */
internal fun underBooking(about: String?, words: String): String = listOfNotNull(about?.takeIf(String::isNotBlank), words).joinToString("\n")

/** The words of [message]: its own (the rulebook's or the server's), or the fixed ones of its kind. */
@Composable
internal fun bookingEditMessageText(message: BookingEditRouting.Outcome.Message): String = when (message.kind) {
    BookingEditRouting.MessageKind.SAVED -> stringResource(R.string.booking_saved)
    BookingEditRouting.MessageKind.PENDING_SYNC -> stringResource(R.string.booking_pending_sync)
    BookingEditRouting.MessageKind.DELETED -> stringResource(R.string.booking_deleted)
    BookingEditRouting.MessageKind.NOT_ALLOWED -> stringResource(R.string.booking_not_allowed)
    BookingEditRouting.MessageKind.UNREADABLE -> stringResource(R.string.booking_unreadable)
    BookingEditRouting.MessageKind.RULES_UNAVAILABLE -> stringResource(R.string.engine_failed)
    BookingEditRouting.MessageKind.NOT_SAVED -> stringResource(R.string.booking_not_saved)
    BookingEditRouting.MessageKind.TEXT -> message.text ?: stringResource(R.string.booking_not_saved)
}
