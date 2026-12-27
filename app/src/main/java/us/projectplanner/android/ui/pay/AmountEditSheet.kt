package us.projectplanner.android.ui.pay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import us.projectplanner.android.ui.components.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.data.SheetEntry
import us.projectplanner.android.data.TimesheetEntryKinds
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.ReasonOrRetry
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.components.swiftDecimals

/**
 * iOS `TimesheetManagerAmountEditSheet` (`TimesheetManagerReviewSupport.swift` :752): "Edit expense" / "Edit price work",
 * Cancel and Save, the entry's title, the currency sign beside a decimal "Amount" box opened with the amount it pays now
 * ([SheetEntry.editAmount], [amountField]), and "Original: …" under it. Save passes the text as typed; the
 * rule answers whether it is an amount (`timesheetReviewAmountEdit`, its own refusal words).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AmountEditSheet(
    entry: SheetEntry, currencySymbol: String, message: String?, saving: Boolean, onCancel: () -> Unit, onSave: (String) -> Unit, held: String? = null,
) {
    ModalBottomSheet(onDismissRequest = onCancel, modifier = Modifier.testTag("pay.review.amountEdit")) {
        AmountEditBody(entry, currencySymbol, onCancel, onSave, message, saving, held)
    }
}

/** The box's opening text: [amount], in whole pence already (`roundPennies`), with two decimals; blank for none. */
internal fun amountField(amount: Double?): String = amount?.let { swiftDecimals(it, 2) }.orEmpty()

/**
 * The sheet's content, on its own so a screen test can draw it without the sheet's window. [held]: why nothing can be saved just
 * now ([heldWords]), said in the box while Save waits.
 */
@Composable
internal fun AmountEditBody(
    entry: SheetEntry, currencySymbol: String, onCancel: () -> Unit, onSave: (String) -> Unit, message: String? = null, saving: Boolean = false,
    held: String? = null,
) {
    var text by rememberSaveable(SheetReviewUi.key(entry)) {
        mutableStateOf(amountField(entry.editAmount))
    }
    val title = stringResource(if (entry.kind == TimesheetEntryKinds.EXPENSE) R.string.pay_review_edit_expense else R.string.pay_review_edit_price_work)
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Cancel and Save on one line, the title on its own line under them, so large text wraps whole words only.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("pay.review.amountEdit.cancel")) { Text(stringResource(R.string.pay_review_cancel)) }
            TextButton(onClick = { onSave(text) }, enabled = !saving && held == null, modifier = Modifier.testTag("pay.review.amountEdit.save")) {
                Text(stringResource(R.string.pay_review_save), fontWeight = FontWeight.Bold)
            }
        }
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("pay.review.amountEdit.title"))
        Text(entry.title, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("pay.review.amountEdit.subtitle"))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // The sign is one or a few characters and never shares its width: the box takes the rest.
            Text(currencySymbol, color = PPInk.Ink, softWrap = false, modifier = Modifier.testTag("pay.review.amountEdit.symbol"))
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.pay_review_amount_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f).testTag("pay.review.amountEdit.amount"),
            )
        }
        message?.let {
            Text(it, color = PPInk.RedText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.spokenWhenItAppears().testTag("pay.review.amountEdit.message"))
        }
        held?.let { ReasonOrRetry(it, "pay.review.amountEdit.held", style = MaterialTheme.typography.bodyMedium) }
        entry.editAmountText?.let {
            Text(
                stringResource(R.string.pay_review_amount_original, it), style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2,
                modifier = Modifier.testTag("pay.review.amountEdit.original"),
            )
        }
    }
}
