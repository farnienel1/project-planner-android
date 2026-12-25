package us.projectplanner.android.ui.pay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.data.OwnRevisionOutcome
import us.projectplanner.android.data.OwnSheetCorrection
import us.projectplanner.android.data.TimesheetEntryKinds
import us.projectplanner.android.rulebook.OwnTimesheetCorrection
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.spokenWhenItAppears

/** Starting an update to the exported sheet [documentId]: what is running and the last refusal's words. */
data class SheetCorrectionUi(val documentId: String? = null, val busy: Boolean = false, val message: String? = null) {
    fun forSheet(sheetId: String): SheetCorrectionUi = if (documentId == sheetId) this else SheetCorrectionUi()

    companion object {
        /** What [outcome] leaves on the sheet [sheetId]; an update that opened leaves nothing there. */
        internal fun of(sheetId: String, outcome: OwnRevisionOutcome, words: (Int) -> String) = SheetCorrectionUi(
            documentId = sheetId,
            message = when (outcome) {
                is OwnRevisionOutcome.Open, OwnRevisionOutcome.AlreadyRunning -> null
                is OwnRevisionOutcome.Offline -> outcome.message
                OwnRevisionOutcome.RulesUnavailable -> words(R.string.engine_failed)
                is OwnRevisionOutcome.Refused -> outcome.message
                is OwnRevisionOutcome.Failed -> outcome.message ?: words(R.string.own_correct_failed)
            },
        )
    }
}

/** "Correct this timesheet": the existing actions it runs (iOS `personCorrectionEntry`). */
internal data class SheetCorrectionActions(
    val ui: SheetCorrectionUi = SheetCorrectionUi(),
    /** Make the update to the exported version and open it. */
    val onRevision: (exportedDocumentId: String) -> Unit = {},
)

/**
 * iOS `TimesheetCorrectionEntryView`, inside the status card: the button (or, with no button, the words alone) and one line
 * saying exactly what will happen. Late extras ask which kind first, then go the way "Add" goes ([onAddLate]).
 */
@Composable
internal fun OwnCorrectionEntry(correction: OwnSheetCorrection, actions: SheetCorrectionActions, onAddLate: (kind: String) -> Unit) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    val option = correction.option
    if (choosing) LateExtraChoice(option.label, onClose = { choosing = false }) { kind -> choosing = false; onAddLate(kind) }
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (option.hasButton) {
            Button(
                onClick = {
                    when (option.action) {
                        OwnTimesheetCorrection.REVIEW_AND_SIGN_AGAIN -> correction.exportedDocumentId?.let(actions.onRevision)
                        OwnTimesheetCorrection.ADD_LATE_EXTRAS -> choosing = true
                    }
                },
                enabled = !actions.ui.busy,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PPInk.BlueFill, contentColor = Color.White),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pay.sheet.correct"),
            ) {
                Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(
                    if (actions.ui.busy) stringResource(R.string.own_correct_working) else option.label,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp),
                )
            }
        } else {
            Text(option.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("pay.sheet.correct.label"))
        }
        option.help?.takeIf(String::isNotBlank)?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("pay.sheet.correct.help"))
        }
        actions.ui.message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.RedText, modifier = Modifier.spokenWhenItAppears().testTag("pay.sheet.correct.message"))
        }
    }
}

/** iOS's confirmation dialog: "Add price work", "Add expense", "Cancel". */
@Composable
private fun LateExtraChoice(title: String, onClose: () -> Unit, onChoose: (String) -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        confirmButton = {
            Column(Modifier.fillMaxWidth()) {
                TextButton(onClick = { onChoose(TimesheetEntryKinds.PRICE_WORK) }, modifier = Modifier.fillMaxWidth().testTag("pay.sheet.correct.priceWork")) { Text(stringResource(R.string.pay_entry_save_price_work)) }
                TextButton(onClick = { onChoose(TimesheetEntryKinds.EXPENSE) }, modifier = Modifier.fillMaxWidth().testTag("pay.sheet.correct.expense")) { Text(stringResource(R.string.pay_entry_save_expense)) }
                TextButton(onClick = onClose, modifier = Modifier.fillMaxWidth().testTag("pay.sheet.correct.cancel")) { Text(stringResource(R.string.pay_claims_cancel)) }
            }
        },
    )
}
