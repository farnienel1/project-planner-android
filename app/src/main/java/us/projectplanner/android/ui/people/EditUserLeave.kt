package us.projectplanner.android.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.R
import us.projectplanner.android.data.LeaveBalance
import us.projectplanner.android.data.LeaveEntitlement
import us.projectplanner.android.data.LeaveEntitlementChange
import us.projectplanner.android.data.PersonLeaveState
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.leaveDaysText
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPSwitch
import us.projectplanner.android.ui.components.ReasonOrRetry
import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.components.swiftDecimals
import us.projectplanner.android.ui.dates.OrganizationDayPickerDialog
import java.text.DateFormatSymbols
import java.util.Locale

// The leave entitlement editor on Edit user (parity A64): iOS `AnnualLeaveEntitlementEditor` (`.form`) inside
// `EditUserView.annualLeaveEntitlementSection`, with the remaining line and the start date. Words exactly as iOS; the
// months, their check, the days read from what was typed and every write are the rulebook's.

/** The editor's state for one person, with what the draft changed. */
data class LeaveEntitlementUi(
    val daysText: String,
    val startMonth: Int,
    val endMonth: Int,
    val carriesOver: Boolean,
    /** `validateLeaveYearMonths` for the months shown, null when they are a 12-month year. */
    val yearError: String?,
    /** The start date, for an admin (iOS `canUseAdminAccountTools`); null for anyone else. */
    val startDate: StartDateUi?,
    /** Days per year were typed and not saved yet. */
    val daysEdited: Boolean = false,
)

/** [dayKey] null: none is set. [text] `englishDayKeyText`. */
data class StartDateUi(val dayKey: String?, val text: String)

/** "Remaining this leave year" (iOS `remainingLeaveLine`): the balance the person's own leave page shows. */
sealed interface LeaveRemaining {
    /** Not shown: the viewer may not see their leave history (`canViewAnnualLeaveAdjustments`), or they have no allowance saved. */
    data object None : LeaveRemaining
    data object Counting : LeaveRemaining
    /** `leaveDaysText(remaining)`. */
    data class Days(val text: String) : LeaveRemaining
    data object AdjustmentsFailed : LeaveRemaining
    data object HolidaysMissing : LeaveRemaining
    /** Their leave was not read (`NotRead`): what is left is not known. */
    data object LeaveNotRead : LeaveRemaining
    /** Their leave settings in this company were not read: the rulebook's [message]. */
    data class DetailsNotRead(val message: String) : LeaveRemaining
    data object RulesUnavailable : LeaveRemaining

    companion object {
        suspend fun of(engine: RulebookEngine, state: PersonLeaveState): LeaveRemaining = when (state) {
            PersonLeaveState.Loading -> Counting
            PersonLeaveState.RulesUnavailable -> RulesUnavailable
            PersonLeaveState.NotOnTeam -> None
            is PersonLeaveState.Ready -> of(engine, state.balance)
        }

        suspend fun of(engine: RulebookEngine, balance: LeaveBalance): LeaveRemaining = when (balance) {
            LeaveBalance.Loading -> Counting
            LeaveBalance.AdjustmentsFailed -> AdjustmentsFailed
            LeaveBalance.HolidaysMissing -> HolidaysMissing
            LeaveBalance.LeaveNotRead -> LeaveNotRead
            is LeaveBalance.DetailsNotRead -> DetailsNotRead(balance.message)
            is LeaveBalance.Shown -> {
                val has = (balance.balance["hasAllowance"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
                val remaining = (balance.balance["remaining"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
                when {
                    has == false -> None
                    has == null || remaining == null -> RulesUnavailable
                    else -> engine.leaveDaysText(remaining)?.let { Days(it) } ?: RulesUnavailable
                }
            }
        }
    }
}

/**
 * The days a year as the field starts, iOS `formatAnnualLeaveDaysText`: first to the nearest tenth, a half going up (12.25
 * is "12.3" here, unlike Add user's field), then a whole number without its decimal ("22.5", "22.96" is "23").
 */
internal fun leaveDaysField(days: Double): String {
    val tenths = Math.round(days * 10) / 10.0
    return if (kotlin.math.abs(tenths - Math.rint(tenths)) < 0.001) Math.rint(tenths).toLong().toString() else swiftDecimals(tenths, 1)
}

/** iOS `AnnualLeaveEntitlementDraft.editedFields`: "25" and "25.0" are the same figure; anything else typed is a change. */
internal fun sameFigure(typed: String, shown: String): Boolean {
    if (typed.trim() == shown.trim()) return true
    fun number(text: String) = text.replace(',', '.').trim().toDoubleOrNull()
    val a = number(typed) ?: return false
    val b = number(shown) ?: return false
    return kotlin.math.abs(a - b) <= 0.0001
}

/**
 * What of this draft differs from [current], or null when nothing does (iOS `editedFields(since:)`,
 * `employmentStartDateDirty`): the start date only for a viewer who may set it ([mayDate]).
 */
internal fun LeaveEntitlementChange.against(current: LeaveEntitlement, mayDate: Boolean): LeaveEntitlementChange? = LeaveEntitlementChange(
    daysText = daysText?.takeUnless { sameFigure(it, leaveDaysField(current.daysPerYear)) },
    startMonth = startMonth?.takeIf { it != current.startMonth },
    endMonth = endMonth?.takeIf { it != current.endMonth },
    carriesOver = carriesOver?.takeIf { it != current.carriesOver },
    startDay = startDay?.takeIf { mayDate && it.value != current.startDayKey },
).takeIf { it.any }

/** English short month names (iOS `shortMonthSymbols`); the months are the rulebook's numbers. */
private fun monthShort(month: Int): String = DateFormatSymbols(Locale.UK).shortMonths.getOrNull(month - 1).orEmpty()

private fun monthLong(month: Int): String = DateFormatSymbols(Locale.UK).months.getOrNull(month - 1).orEmpty()

/** The card's contents (inside Edit user's [Card]); [tag] "editUser". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LeaveEntitlementFields(ui: LeaveEntitlementUi, remaining: LeaveRemaining, enabled: Boolean, actions: EditUserActions, tag: String) {
    // What is typed is held here as it is typed; the draft follows it (a rotation reads it back from the draft). Once the
    // draft has no days (saved), the stored figure shows again, with anybody else's later change.
    var typed by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(ui.daysEdited) { if (!ui.daysEdited) typed = null }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    val body = MaterialTheme.typography.bodySmall
    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FieldTitle(stringResource(R.string.edit_user_leave_days))
            val shape = RoundedCornerShape(10.dp)
            val value = typed ?: ui.daysText
            val label = stringResource(R.string.edit_user_leave_days)
            Box(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(shape).background(PPInk.Page).border(0.5.dp, PPInk.Line, shape).padding(horizontal = 12.dp, vertical = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) Text(stringResource(R.string.edit_user_leave_days_hint), style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink2)
                BasicTextField(
                    value = value,
                    onValueChange = { typed = it; actions.setLeaveDays(it) },
                    enabled = enabled,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = PPInk.Ink),
                    cursorBrush = SolidColor(PPInk.Blue),
                    modifier = Modifier.fillMaxWidth().spokenField(label, value).testTag("$tag.leaveDays"),
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FieldTitle(stringResource(R.string.edit_user_leave_year))
            Text(stringResource(R.string.edit_user_leave_year_note), style = body, color = PPInk.Ink2)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                MonthMenu(stringResource(R.string.edit_user_leave_from), ui.startMonth, enabled, "$tag.leaveStart", actions::setLeaveStartMonth)
                Text("→", style = MaterialTheme.typography.bodyLarge, color = PPInk.Ink2)
                MonthMenu(stringResource(R.string.edit_user_leave_to), ui.endMonth, enabled, "$tag.leaveEnd", actions::setLeaveEndMonth)
            }
            ui.yearError?.let { Text(it, style = body, color = PPInk.RedText, modifier = Modifier.spokenWhenItAppears().testTag("$tag.leaveYearError")) }
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(value = ui.carriesOver, enabled = enabled, role = Role.Switch, onValueChange = actions::setLeaveCarriesOver).testTag("$tag.leaveCarryOver"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FieldTitle(stringResource(R.string.edit_user_leave_carry))
                Text(stringResource(R.string.edit_user_leave_carry_note), style = body, color = PPInk.Ink2)
            }
            Spacer(Modifier.width(8.dp))
            PPSwitch(checked = ui.carriesOver, onCheckedChange = null, enabled = enabled)
        }
        if (remaining != LeaveRemaining.None) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FieldTitle(stringResource(R.string.edit_user_leave_remaining))
                ReasonOrRetry(
                    remainingText(remaining), "$tag.remainingLeave", color = PPInk.Ink,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                )
                Text(stringResource(R.string.edit_user_leave_remaining_note), style = body, color = PPInk.Ink2)
            }
        }
        ui.startDate?.let { start ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FieldTitle(stringResource(R.string.edit_user_start_date))
                if (start.dayKey == null) {
                    PlainButton(stringResource(R.string.edit_user_start_date_set), enabled, "$tag.startDate.set", actions::setStartDateToday)
                } else {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                        PlainButton(start.text, enabled, "$tag.startDate") { pickingDate = true }
                        PlainButton(stringResource(R.string.edit_user_start_date_clear), enabled, "$tag.startDate.clear") { actions.setStartDate(null) }
                    }
                }
                Text(stringResource(R.string.edit_user_start_date_note), style = body, color = PPInk.Ink2)
            }
        }
    }
    val day = ui.startDate?.dayKey
    if (pickingDate && day != null) {
        OrganizationDayPickerDialog(
            initialKey = day, okText = stringResource(R.string.org_ok), cancelText = stringResource(R.string.edit_user_cancel),
            onDismiss = { pickingDate = false }, onPicked = { pickingDate = false; actions.setStartDate(it) },
            okTag = "$tag.startDate.ok", cancelTag = "$tag.startDate.cancel", tag = "$tag.startDate.picker",
        )
    }
}

@Composable
private fun remainingText(remaining: LeaveRemaining): String = when (remaining) {
    is LeaveRemaining.Days -> remaining.text
    LeaveRemaining.AdjustmentsFailed -> stringResource(R.string.holidays_adjustments_failed)
    LeaveRemaining.HolidaysMissing -> stringResource(R.string.person_leave_balance_holidays_hidden)
    LeaveRemaining.LeaveNotRead -> stringResource(R.string.figure_not_known)
    is LeaveRemaining.DetailsNotRead -> remaining.message
    LeaveRemaining.RulesUnavailable -> stringResource(R.string.engine_failed)
    LeaveRemaining.Counting, LeaveRemaining.None -> stringResource(R.string.edit_user_leave_counting)
}

@Composable
private fun FieldTitle(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)

@Composable
private fun PlainButton(text: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp).testTag(tag)) {
        Text(text, fontWeight = FontWeight.Medium, color = if (enabled) PPInk.Blue else PPInk.Ink2)
    }
}

@Composable
private fun MonthMenu(title: String, month: Int, enabled: Boolean, tag: String, onSelect: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val spoken = monthLong(month)
    Box {
        Text(
            monthShort(month), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = if (enabled) PPInk.Blue else PPInk.Ink2,
            modifier = Modifier.heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.DropdownList) { open = true }
                .semantics { contentDescription = title; stateDescription = spoken }.padding(horizontal = 6.dp, vertical = 12.dp).testTag(tag),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            (1..12).forEach { m ->
                DropdownMenuItem(text = { Text(monthShort(m)) }, onClick = { open = false; onSelect(m) }, modifier = Modifier.testTag("$tag.$m"))
            }
        }
    }
}
