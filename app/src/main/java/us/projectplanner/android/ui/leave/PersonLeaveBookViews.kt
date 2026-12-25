package us.projectplanner.android.ui.leave

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.rulebook.HolidayTimeSlot
import us.projectplanner.android.rulebook.OtherLeaveRemoveCopy
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.RulesUnavailableRow

// Booking and changing a Team person's leave from their calendar (parity A63; iOS `OperativeAnnualLeaveCalendarView`
// `bookPanel`, `changePanel`, `slotPicker` and their alerts). Drawing only: whether the viewer may book is
// `canBookLeaveFor` ([BookPanelUi.mayBook]), the save is [us.projectplanner.android.data.PersonLeaveBooker]'s.

/** What the book and change panels call. */
internal data class PersonLeaveBookActions(
    /** "Book leave" on the confirm alert: the day and slot. */
    val onBook: (dayKey: String, slot: String) -> Unit = { _, _ -> },
    /** "Save change" on the confirm alert: the record and its new slot. */
    val onChange: (recordId: String, slot: String) -> Unit = { _, _ -> },
    /** "Remove" on "Remove annual leave?": the record (iOS `removeApprovedBooking`). */
    val onRemove: (recordId: String) -> Unit = {},
)

/** A confirm alert waiting for an answer (iOS `showBookConfirm` / `showChangeConfirm`). */
internal sealed interface BookConfirm {
    data class Book(val dayKey: String, val dayText: String, val slot: String) : BookConfirm
    data class Change(val recordId: String, val dayText: String, val slot: String) : BookConfirm

    companion object {
        /** The question kept while Android draws the page anew (the phone turned). */
        val Saver = listSaver<BookConfirm?, String>(
            save = { asked ->
                when (asked) {
                    is Book -> listOf("book", asked.dayKey, asked.dayText, asked.slot)
                    is Change -> listOf("change", asked.recordId, asked.dayText, asked.slot)
                    null -> emptyList()
                }
            },
            restore = { (kind, id, dayText, slot) -> if (kind == "book") Book(id, dayText, slot) else Change(id, dayText, slot) },
        )
    }
}

/** Why a tapped day cannot be booked (iOS `AnnualLeaveCalendarRules.blockReason`): a bank holiday by name, or a weekend. */
internal sealed interface PersonDayBlocked {
    data object Weekend : PersonDayBlocked
    data class BankHoliday(val name: String) : PersonDayBlocked

    companion object {
        /** Kept while Android draws the page anew: a bank holiday by its name, a weekend by an empty one. */
        val Saver: Saver<PersonDayBlocked?, String> = Saver(
            save = { why -> why?.let { (it as? BankHoliday)?.name.orEmpty() } },
            restore = { name -> if (name.isEmpty()) Weekend else BankHoliday(name) },
        )

        /** A bank holiday first (so one on a weekend shows its name), then a weekend, as iOS; else null. Display only. */
        fun of(cell: LeaveDayCell): PersonDayBlocked? = when {
            cell.bankHoliday != null -> BankHoliday(cell.bankHoliday)
            cell.isWeekend -> Weekend
            else -> null
        }
    }
}

/**
 * iOS `bookPanel(for:)`: "Book annual leave for {name}", the day, Full day / AM / PM, iOS's "Only this person's line
 * manager or an admin can book their annual leave." when `canBookLeaveFor` says no, and the blue "Confirm annual leave
 * booking" (off then, while saving, and offline with the rulebook's online-only words under it).
 */
@Composable
internal fun BookDayPanel(dayText: String, panel: BookPanelUi, slot: String, onSlot: (String) -> Unit, onConfirm: () -> Unit) {
    val tag = "personLeave.book"
    PanelCard(tag) {
        Text(
            stringResource(R.string.person_leave_book_title, panel.personName),
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = LeavePalette.Ink, modifier = Modifier.testTag("$tag.title"),
        )
        Text(dayText, style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("$tag.day"))
        SlotPicker(slot, onSlot, enabled = !panel.saving, tag = tag)
        if (!panel.mayBook) {
            Text(
                stringResource(R.string.person_leave_book_not_allowed),
                style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("$tag.notAllowed"),
            )
        }
        ConfirmButton(stringResource(R.string.person_leave_book_confirm_button), panel.enabled, "$tag.confirm", onConfirm)
        PanelProblems(panel, tag)
    }
}

/**
 * iOS `changePanel(for:)`: "Change approved booking", "{day} · currently {slot}", the slot picker and the blue "Confirm
 * annual leave booking change" (off while the slot is the stored one, as iOS). Shown to anyone who can open the day; the
 * save is allowed only when `canBookLeaveFor` says so (iOS gates a ghost's change the same way; the line under the
 * button says why otherwise). Under it iOS's red "Remove this annual leave day" (`OTHER_LEAVE_REMOVE_COPY`), only on a
 * day whose record `canDecideLeave` lets the viewer remove ([ApprovedDayUi.removable]); offline it is off with the
 * rulebook's online-only words (`annual_leave.remove_for_other`, 1.137.0 P411; the iPhone queued it).
 */
@Composable
internal fun ChangeDayPanel(
    day: ApprovedDayUi,
    panel: BookPanelUi,
    slot: String,
    onSlot: (String) -> Unit,
    onRemove: () -> Unit = {},
    onConfirm: () -> Unit,
) {
    val tag = "personLeave.change"
    PanelCard(tag) {
        Text(
            stringResource(R.string.person_leave_change_title),
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = LeavePalette.Ink, modifier = Modifier.testTag("$tag.title"),
        )
        Text(
            stringResource(R.string.person_leave_change_day, day.dayText, day.slot),
            style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("$tag.day"),
        )
        SlotPicker(slot, onSlot, enabled = !panel.saving, tag = tag)
        if (!panel.mayBook) {
            Text(
                stringResource(R.string.person_leave_book_not_allowed),
                style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("$tag.notAllowed"),
            )
        }
        ConfirmButton(stringResource(R.string.person_leave_change_confirm_button), panel.enabled && slot != day.slot, "$tag.confirm", onConfirm)
        PanelProblems(panel, tag)
        if (day.removable) RemoveDayButton(panel, onRemove, "$tag.remove")
    }
}

/**
 * iOS's "Remove this annual leave day": a red ✕ and the words on a faint red tint, full width (`HolidayChrome.pending`).
 * Off while saving and offline (the rulebook's online-only words under it); "Couldn't load the rules — try again" when
 * the rulebook gave no words or no offline answer.
 */
@Composable
private fun RemoveDayButton(panel: BookPanelUi, onRemove: () -> Unit, tag: String) {
    val copy = panel.removeCopy
    if (copy != null) {
        val enabled = panel.removeEnabled
        val ink = if (enabled) PPInk.RedText else LeavePalette.Ink2
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                .background(if (enabled) PPInk.RedTint else LeavePalette.Line)
                .clickable(enabled = enabled, role = Role.Button, onClick = onRemove)
                .padding(vertical = 12.dp, horizontal = 12.dp).testTag(tag),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Cancel, contentDescription = null, tint = ink)
            Text(copy.buttonLabel, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = ink)
        }
    }
    panel.removeOnlineOnlyMessage?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("$tag.offline"))
    }
    if (copy == null || panel.removeRulesUnavailable) {
        RulesUnavailableRow(tag, modifier = Modifier, color = PPInk.RedText, style = MaterialTheme.typography.bodySmall, wordsTag = "$tag.rulesMissing")
    }
}

/**
 * iOS `AnnualLeaveRemoveBookingConfirm`: a warning sign and "Remove annual leave?", "Are you sure you want to remove this
 * user's annual leave booking? It has already been approved and booked in.", Keep it and a red Remove. Every word is
 * the rulebook's (`OTHER_LEAVE_REMOVE_COPY`).
 */
@Composable
internal fun RemoveOtherLeaveDialog(copy: OtherLeaveRemoveCopy, onKeep: () -> Unit, onRemove: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        icon = { Icon(Icons.Rounded.Warning, contentDescription = null, tint = PPInk.Amber) },
        title = { Text(copy.confirmTitle, modifier = Modifier.testTag("annualLeaveRemoveBookingConfirm.title")) },
        text = {
            Text(
                copy.confirmMessage,
                modifier = Modifier.verticalScroll(rememberScrollState()).testTag("annualLeaveRemoveBookingConfirm.message"),
            )
        },
        confirmButton = {
            TextButton(onClick = onRemove, modifier = Modifier.testTag("annualLeaveRemoveBookingConfirm.remove")) {
                Text(copy.confirmLabel, color = PPInk.RedText, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onKeep, modifier = Modifier.testTag("annualLeaveRemoveBookingConfirm.keepIt")) { Text(copy.keepLabel) }
        },
        modifier = Modifier.testTag("annualLeaveRemoveBookingConfirm"),
    )
}

@Composable
private fun PanelCard(tag: String, content: @Composable () -> Unit) {
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(LeavePalette.Card)
            .padding(14.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { content() }
}

/** The online-only words (iOS `.onlineOnly`) or the rules' failure under the button. */
@Composable
private fun PanelProblems(panel: BookPanelUi, tag: String) {
    panel.onlineOnlyMessage?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("$tag.offline"))
    }
    if (panel.rulesUnavailable) {
        RulesUnavailableRow(tag, modifier = Modifier, color = PPInk.RedText, style = MaterialTheme.typography.bodySmall, wordsTag = "$tag.rulesMissing")
    }
}

/** iOS's full-width blue button (`HolidayChrome.accent`, white words); greyed out when [enabled] is false. */
@Composable
private fun ConfirmButton(label: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
        color = if (enabled) Color.White else LeavePalette.Ink2,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
            .background(if (enabled) PPInk.BlueFill else LeavePalette.Line)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 14.dp, horizontal = 12.dp).testTag(tag),
    )
}

/** iOS `slotPicker`: Full day / AM / PM, the chosen one blue-tinted with a blue edge. */
@Composable
private fun SlotPicker(slot: String, onSlot: (String) -> Unit, enabled: Boolean, tag: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            HolidayTimeSlot.FULL_DAY to stringResource(R.string.person_leave_slot_full_day),
            HolidayTimeSlot.AM to stringResource(R.string.person_leave_slot_am),
            HolidayTimeSlot.PM to stringResource(R.string.person_leave_slot_pm),
        ).forEach { (value, label) ->
            val on = value == slot
            val shape = RoundedCornerShape(10.dp)
            Text(
                label,
                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                color = if (on) PPInk.BlueText else LeavePalette.Ink,
                modifier = Modifier.weight(1f).heightIn(min = 44.dp).clip(shape)
                    .background(if (on) PPInk.BlueTint else LeavePalette.Card)
                    .border(if (on) 1.5.dp else 1.dp, if (on) PPInk.Blue else LeavePalette.Line, shape)
                    .semantics { selected = on }
                    .clickable(enabled = enabled, role = Role.RadioButton) { onSlot(value) }
                    .padding(vertical = 12.dp, horizontal = 4.dp)
                    .testTag("$tag.slot.${value.replace(' ', '_')}"),
            )
        }
    }
}

/** iOS's confirm alerts: "Confirm annual leave booking" / "… change", Cancel and "Book leave" / "Save change". */
@Composable
internal fun BookConfirmDialog(confirm: BookConfirm, personName: String, onCancel: () -> Unit, onYes: () -> Unit) {
    val (title, text, yes) = when (confirm) {
        is BookConfirm.Book -> Triple(
            stringResource(R.string.person_leave_book_confirm_title),
            stringResource(R.string.person_leave_book_confirm_message, confirm.slot, personName, confirm.dayText),
            stringResource(R.string.person_leave_book_confirm_yes),
        )
        is BookConfirm.Change -> Triple(
            stringResource(R.string.person_leave_change_confirm_title),
            stringResource(R.string.person_leave_change_confirm_message, confirm.dayText, confirm.slot),
            stringResource(R.string.person_leave_change_confirm_yes),
        )
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = { Text(text, modifier = Modifier.testTag("personLeave.confirm.text")) },
        confirmButton = { TextButton(onClick = onYes, modifier = Modifier.testTag("personLeave.confirm.yes")) { Text(yes) } },
        dismissButton = { TextButton(onClick = onCancel, modifier = Modifier.testTag("personLeave.confirm.cancel")) { Text(stringResource(R.string.cancel)) } },
        modifier = Modifier.testTag("personLeave.confirm"),
    )
}

/** iOS's "Success" / "Error" alerts after a book or change, with OK. */
@Composable
internal fun BookDoneAlert(done: BookDone, onShown: () -> Unit) {
    if (LocalAppLockCovering.current) return
    val (title, text) = when (done) {
        is BookDone.Saved -> stringResource(R.string.person_leave_success_title) to
            stringResource(if (done.changed) R.string.person_leave_booking_updated else R.string.person_leave_booked)
        is BookDone.Removed -> done.title to done.message
        is BookDone.Error -> stringResource(R.string.leave_book_error_title) to (done.message ?: stringResource(R.string.person_leave_book_failed))
        BookDone.NotAllowed -> stringResource(R.string.leave_book_error_title) to stringResource(R.string.person_leave_book_not_allowed)
        BookDone.RulesUnavailable -> stringResource(R.string.leave_book_error_title) to stringResource(R.string.engine_failed)
    }
    AlertDialog(
        onDismissRequest = onShown,
        title = { Text(title) },
        text = { Text(text, modifier = Modifier.testTag("personLeave.bookDone.text")) },
        confirmButton = { TextButton(onClick = onShown, modifier = Modifier.testTag("personLeave.bookDone.ok")) { Text(stringResource(R.string.ok)) } },
        modifier = Modifier.testTag("personLeave.bookDone"),
    )
}

/** iOS's tooltip alert for a day that cannot be booked: "Weekend" or the bank holiday's name, why, and OK. */
@Composable
internal fun DayBlockedAlert(blocked: PersonDayBlocked, onShown: () -> Unit) {
    val (title, text) = when (blocked) {
        PersonDayBlocked.Weekend -> stringResource(R.string.person_leave_weekend_title) to stringResource(R.string.person_leave_weekend_text)
        is PersonDayBlocked.BankHoliday -> blocked.name to stringResource(R.string.person_leave_bank_holiday_text, blocked.name)
    }
    AlertDialog(
        onDismissRequest = onShown,
        title = { Text(title) },
        text = { Text(text, modifier = Modifier.testTag("personLeave.blocked.text")) },
        confirmButton = { TextButton(onClick = onShown, modifier = Modifier.testTag("personLeave.blocked.ok")) { Text(stringResource(R.string.ok)) } },
        modifier = Modifier.testTag("personLeave.blocked"),
    )
}
