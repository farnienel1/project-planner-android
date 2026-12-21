package us.projectplanner.android.ui.materials

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.dates.OrganizationDayPickerDialog

/**
 * iOS `MaterialRequiredDeliveryEditor` (`MaterialsSendListSheet.swift`): "What day and time is the material delivery
 * required", its note, a Day and a Time picker and the rulebook's line under them ("Friday 11 December at 08:00").
 *
 * Everything shown is the rulebook's ([DeliveryUi]): the day and time on the buttons, the line, and the new delivery
 * when a day or time is picked (`materialDeliveryInstant`, in [MaterialSendListController]). The day picker is the
 * app's organisation calendar; the time is typed as hours and minutes (iOS's wheel picks to the minute too). Without an
 * answer: "Couldn't load the rules — try again".
 *
 * Shown only with Order ([SendEmailUi.orderShown]): the delivery goes on orders only (`materialOrderIncludesDeliveryRequired`),
 * and Order's flag stays off until web P400 / P401 sync (owner 21 Dec 2026: Order ships at launch).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MaterialDeliveryEditor(delivery: DeliveryUi, onDay: (String) -> Unit, onTime: (Int) -> Unit, onRetry: () -> Unit) {
    var pickingDay by rememberSaveable { mutableStateOf(false) }
    var pickingTime by rememberSaveable { mutableStateOf(false) }
    PPCard(tag = TAG) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.materials_delivery_title), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink, modifier = Modifier.testTag("$TAG.title"))
            Text(stringResource(R.string.materials_delivery_note), fontSize = 11.sp, color = PPInk.Ink2, modifier = Modifier.testTag("$TAG.note"))
            if (delivery.ready) {
                PickerRow(stringResource(R.string.materials_delivery_day), delivery.dayText.orEmpty(), "$TAG.requiredDeliveryDate") { pickingDay = true }
                PickerRow(stringResource(R.string.materials_delivery_time), delivery.timeText.orEmpty(), "$TAG.requiredDeliveryTime") { pickingTime = true }
                Text(delivery.label.orEmpty(), fontSize = 12.sp, color = PPInk.Ink2, modifier = Modifier.testTag("$TAG.label"))
            }
            if (delivery.failed) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.engine_failed), fontSize = 12.sp, color = PPInk.Ink, modifier = Modifier.weight(1f).testTag("$TAG.rulesUnavailable"))
                    TextButton(onClick = onRetry, modifier = Modifier.testTag("$TAG.retry")) { Text(stringResource(R.string.try_again)) }
                }
            }
        }
    }
    if (pickingDay && delivery.dayKey != null) {
        OrganizationDayPickerDialog(
            initialKey = delivery.dayKey,
            okText = stringResource(R.string.materials_delivery_ok),
            cancelText = stringResource(R.string.materials_delivery_cancel),
            onDismiss = { pickingDay = false },
            onPicked = { pickingDay = false; onDay(it) },
            okTag = "$TAG.day.ok",
            cancelTag = "$TAG.day.cancel",
            tag = "$TAG.day.picker",
        )
    }
    val minutes = delivery.minutes
    if (pickingTime && minutes != null) {
        // Hours and minutes of the organisation's day, as the rulebook read them (`clockMinutesFromDeliveryInstant`);
        // the picked pair goes back as minutes after midnight to `materialDeliveryInstant`. 24-hour, as the rulebook's
        // times ("08:00").
        val state = rememberTimePickerState(initialHour = minutes / 60 % 24, initialMinute = minutes % 60, is24Hour = true)
        AlertDialog(
            onDismissRequest = { pickingTime = false },
            title = { Text(stringResource(R.string.materials_delivery_time)) },
            text = { TimeInput(state, modifier = Modifier.testTag("$TAG.time.input")) },
            confirmButton = {
                TextButton(onClick = { pickingTime = false; onTime(state.hour * 60 + state.minute) }, modifier = Modifier.testTag("$TAG.time.ok")) {
                    Text(stringResource(R.string.materials_delivery_ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { pickingTime = false }, modifier = Modifier.testTag("$TAG.time.cancel")) {
                    Text(stringResource(R.string.materials_delivery_cancel))
                }
            },
        )
    }
}

/** iOS `DatePicker("Day" / "Time")`: the label, then the value in a tinted button that opens the picker. */
@Composable
private fun PickerRow(label: String, value: String, tag: String, onClick: () -> Unit) {
    val description = stringResource(R.string.materials_delivery_change, label, value)
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 15.sp, color = PPInk.Ink, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(
            value,
            fontSize = 15.sp, color = PPInk.BlueText, textAlign = TextAlign.End,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description }
                .padding(horizontal = 10.dp, vertical = 6.dp).testTag(tag),
        )
    }
}

private const val TAG = "materialRequiredDeliveryDate"
