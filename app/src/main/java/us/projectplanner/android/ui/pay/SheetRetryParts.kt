package us.projectplanner.android.ui.pay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.data.PayFailed
import us.projectplanner.android.data.PayInputFailed
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetLabour
import us.projectplanner.android.data.SheetNoSignal
import us.projectplanner.android.ui.components.LoadingRow
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PageRefresh

/** Which words say why a timesheet's figures are missing once a read behind them failed ([sheetFailure]). */
internal sealed interface SheetFailure {
    /**
     * A signed sheet whose bookings could not be read, or any sheet whose bookings never came for want of a signal: the
     * iPhone's words for it, "you may be offline" (iOS `SignedTimesheetCheckAvailability.unavailableMessage`).
     */
    data object BookingCheck : SheetFailure

    data class Pay(val input: PayInputFailed) : SheetFailure

    /** The rulebook's own words. */
    data class Said(val message: String) : SheetFailure
}

/**
 * What the failure banner of [sheet] says, in the iPhone's order (`MyTimesheetView`, `OperativeTimesheetReviewView`), or
 * null while nothing failed and the signal may still bring it ([SheetDetail.noSignal]). Words only: that nothing is signed meanwhile is the rulebook's (`timesheetSnapshotReady`).
 */
internal fun sheetFailure(sheet: SheetDetail): SheetFailure? {
    val own = sheet.waitingLabour()
    val wait = sheet.manager?.wait
    val inputs = sheet.manager?.request?.inputs
    val message = own?.message ?: wait?.message ?: return null
    val bookingsFailed = own?.failed ?: (inputs?.bookingsFailed == true)
    val payFailed = if (own != null) own.payFailed else inputs?.payFailed
    return when {
        bookingsFailed && (sheet.operativeSigned || sheet.managerSigned) -> SheetFailure.BookingCheck
        // The message is the rulebook's own then (`PAY_NOT_READ_MESSAGE`).
        payFailed == PayInputFailed.NOT_READ -> SheetFailure.Said(message)
        payFailed != null -> SheetFailure.Pay(payFailed)
        bookingsFailed || wait?.failed == true -> SheetFailure.Said(message)
        sheet.noSignal == SheetNoSignal.BOOKINGS -> SheetFailure.BookingCheck
        // The rulebook has only its loading words for these two, and they will not load without a signal.
        sheet.noSignal == SheetNoSignal.PAY_HISTORY -> SheetFailure.Pay(PayInputFailed.HISTORY)
        sheet.noSignal == SheetNoSignal.PAY_DETAILS -> SheetFailure.Pay(PayInputFailed.PROFILE)
        else -> null
    }
}

/** Why [message], what the own sheet's labour waits for, will not come by itself: its words stand in the place of "Loading…" (#793). Else null. */
internal fun failureBehind(sheet: SheetDetail, message: String): SheetFailure? = if (message == sheet.waitingLabour()?.message) sheetFailure(sheet) else null

/** What the person's own labour still waits for, with or without the phone's last bookings under it. */
internal fun SheetDetail.waitingLabour(): SheetLabour.Waiting? = labour as? SheetLabour.Waiting ?: (labour as? SheetLabour.Ready)?.held

@Composable
internal fun SheetFailure.words(sheet: SheetDetail): String = when (this) {
    SheetFailure.BookingCheck -> stringResource(R.string.pay_sheet_check_unavailable)
    is SheetFailure.Pay -> when (input) {
        PayInputFailed.HISTORY -> stringResource(R.string.pay_history_failed)
        PayInputFailed.PROFILE, PayInputFailed.NOT_READ -> payFailedText(if (sheet.review == null) PayFailed.OWN else PayFailed.THEIRS, sheet.personName)
    }
    is SheetFailure.Said -> message
}

/** iOS `PayInputsFailureBanner`: what could not be read ([tag] is its words'), and Retry, which asks for it again. */
@Composable
internal fun SheetFailureBanner(message: String, tag: String, refresh: PageRefresh?) {
    Row(Modifier.fillMaxWidth().background(PPInk.AmberTint).padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Icons.Rounded.Warning, contentDescription = null, tint = PPInk.Amber, modifier = Modifier.size(20.dp))
        Column {
            Text(message, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink, modifier = Modifier.testTag(tag))
            refresh?.let {
                TextButton(
                    onClick = it.onRefresh,
                    enabled = !it.refreshing,
                    contentPadding = PaddingValues(0.dp),
                    colors = ButtonDefaults.textButtonColors(contentColor = PPInk.BlueText, disabledContentColor = PPInk.Ink2),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("pay.sheet.retry"),
                ) {
                    Text(
                        stringResource(if (it.refreshing) R.string.loading else R.string.pay_retry),
                        style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

/**
 * iOS `TimesheetPeriodLoadFailedView`: the sheet itself could not be read ([SheetDetail.unread]), so this stands in place
 * of the whole page: no blank sheet to sign or add to.
 */
@Composable
internal fun SheetUnread(refresh: PageRefresh?) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp).testTag("pay.sheet.unread"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(Icons.Rounded.CloudOff, contentDescription = null, tint = PPInk.Red, modifier = Modifier.size(34.dp))
        Text(
            stringResource(R.string.pay_sheet_unread), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink,
            textAlign = TextAlign.Center, modifier = Modifier.testTag("pay.sheet.unread.words"),
        )
        if (refresh?.refreshing == true) LoadingRow("pay.sheet.unread")
        else refresh?.let {
            Button(
                onClick = it.onRefresh,
                colors = ButtonDefaults.buttonColors(containerColor = PPInk.BlueFill, contentColor = Color.White),
                modifier = Modifier.heightIn(min = 48.dp).testTag("pay.sheet.unread.retry"),
            ) { Text(stringResource(R.string.pay_retry), fontWeight = FontWeight.SemiBold) }
        }
    }
}
