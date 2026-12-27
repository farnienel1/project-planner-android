package us.projectplanner.android.ui.people

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.Work
import androidx.compose.ui.focus.onFocusChanged
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import us.projectplanner.android.R
import us.projectplanner.android.data.NameEdit
import us.projectplanner.android.data.PreviousRate
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PageRefresh
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.rememberFollowingText
import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.dates.OrganizationDayPickerDialog

// The name, employment type and day rate on Edit user (parity A56): iOS `ManageUserNameEditRow`,
// `ManageUserDayRateEditRow`, the "Employment type" menu, "Employment date", `dayRateHistoryChromeBlock` and the pay
// alerts of `EditUserDialogModifier`. Words exactly as iOS; who may change what and what is written are the rulebook's.

/** "First name" and "Surname", with the note that the name is this company's own (RULEBOOK §11). */
@Composable
internal fun NameRows(name: NameEdit, organizationName: String, enabled: Boolean, actions: EditUserActions, tag: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp).testTag("$tag.detail.name"), verticalAlignment = Alignment.CenterVertically) {
        IconChip(Icons.Rounded.Person, PPInk.Violet, PPInk.VioletTint)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TypedField(stringResource(R.string.edit_user_first_name), name.firstName, enabled, WORDS, "$tag.firstName", onType = actions::setFirstName)
            TypedField(stringResource(R.string.edit_user_surname), name.surname, enabled, WORDS, "$tag.surname", onType = actions::setSurname)
        }
    }
    val company = organizationName.ifBlank { stringResource(R.string.edit_user_this_company) }
    Text(
        stringResource(R.string.edit_user_name_note, company), fontSize = 11.sp, color = PPInk.Ink2,
        modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 8.dp).testTag("$tag.nameNote"),
    )
}

/** "Mobile number", typed (iOS `ManageUserDetailTextFieldRow`, placeholder "Optional"). */
@Composable
internal fun MobileRow(mobile: String, enabled: Boolean, actions: EditUserActions, tag: String, none: String? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp).testTag("$tag.detail.mobile"), verticalAlignment = Alignment.CenterVertically) {
        IconChip(Icons.Rounded.Phone, PPInk.Green, PPInk.GreenTint)
        Spacer(Modifier.width(12.dp))
        TypedField(
            stringResource(R.string.edit_user_mobile), mobile, enabled, KeyboardOptions(keyboardType = KeyboardType.Phone), "$tag.mobile",
            // [none]: of somebody whose own company is another one, "Not set", "…" or "Not loaded" (`memberDetailText`).
            hint = none ?: stringResource(R.string.edit_user_optional), onType = actions::setMobile,
        )
    }
}

/** "Email", typed (iOS `ManageUserDetailTextFieldRow`, placeholder "name@company.com"). */
@Composable
internal fun EmailRow(email: String, enabled: Boolean, actions: EditUserActions, tag: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp).testTag("$tag.detail.email"), verticalAlignment = Alignment.CenterVertically) {
        IconChip(Icons.Rounded.Email, PPInk.Blue, PPInk.BlueTint)
        Spacer(Modifier.width(12.dp))
        TypedField(
            stringResource(R.string.edit_user_email), email, enabled, EMAIL, "$tag.email",
            hint = stringResource(R.string.account_actions_email_hint), onType = actions::setEmail,
        )
    }
}

/**
 * "Employment type" (a menu for whoever may change it) and "Employment date". Somebody of another company whose type nobody has
 * chosen here has "Not set", in the menu too: a type is chosen, never assumed (1.189.0).
 */
@Composable
internal fun EmploymentRows(pay: EditPayUi, enabled: Boolean, actions: EditUserActions, tag: String) {
    if (pay.canChange) {
        var open by remember { mutableStateOf(false) }
        Box {
            ChevronRow(
                Icons.Rounded.Work, PPInk.Blue, PPInk.BlueTint, stringResource(R.string.edit_user_employment_type), pay.employmentTitle(),
                enabled = enabled, tag = "$tag.detail.employment",
            ) { open = true }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                pay.typeNotSet?.let { label ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        onClick = { open = false; actions.setEmploymentType("") },
                        modifier = Modifier.testTag("$tag.employment.notSet"),
                    )
                }
                listOf(AddUserForm.PAYE, AddUserForm.SELF_EMPLOYED).forEach { type ->
                    DropdownMenuItem(
                        text = { Text(employmentTitle(type)) },
                        onClick = { open = false; actions.setEmploymentType(type) },
                        modifier = Modifier.testTag("$tag.employment.$type"),
                    )
                }
            }
        }
    } else {
        StaticRow(Icons.Rounded.Work, PPInk.Blue, PPInk.BlueTint, stringResource(R.string.edit_user_employment_type), pay.employmentTitle(), "$tag.detail.employment")
    }
    RowDivider(start = 58.dp)
    StaticRow(Icons.Rounded.CalendarMonth, PPInk.Amber, PPInk.AmberTint, stringResource(R.string.edit_user_employment_date), pay.employmentDate, "$tag.detail.employmentDate")
}

/**
 * The person's private pay could not be read: said in place of the employment type and the rate, which can then not be
 * changed (a blank would read as "no rate"). Retry asks again; the page fills in by itself once the pay is in. [message]: the
 * rulebook's words, on the page of somebody of another company (`EditUserState.Ready.payNotRead`).
 */
@Composable
internal fun PayNotLoaded(refresh: PageRefresh?, tag: String, message: String? = null) {
    // Retry goes under the words: beside them, the largest text on a small phone had to split a word.
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp).testTag("$tag.payNotLoaded"), verticalAlignment = Alignment.Top) {
        IconChip(Icons.Rounded.Payments, PPInk.RedText, PPInk.RedTint)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                message ?: stringResource(R.string.edit_user_pay_not_loaded), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2,
                modifier = Modifier.testTag("$tag.payNotLoaded.text"),
            )
            refresh?.let {
                TextButton(onClick = it.onRefresh, enabled = !it.refreshing, modifier = Modifier.align(Alignment.End).testTag("$tag.payNotLoaded.retry")) {
                    Text(stringResource(if (it.refreshing) R.string.loading else R.string.pay_retry))
                }
            }
        }
    }
}

@Composable
private fun EditPayUi.employmentTitle(): String = if (employmentType.isEmpty()) typeNotSet.orEmpty() else employmentTitle(employmentType)

@Composable
private fun employmentTitle(type: String): String =
    stringResource(if (type == AddUserForm.PAYE) R.string.person_employment_paye else R.string.person_employment_self_employed)

/** The rate field with the organisation's currency sign, the rulebook's refusal in red and its note on day and hourly pay. */
@Composable
internal fun RateField(pay: EditPayUi, enabled: Boolean, actions: EditUserActions, tag: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp).testTag("$tag.dayRate"), verticalAlignment = Alignment.CenterVertically) {
        IconChip(Icons.Rounded.Payments, PPInk.RedText, PPInk.RedTint)
        Spacer(Modifier.width(12.dp))
        TypedField(
            stringResource(if (pay.hourly) R.string.person_hourly_rate else R.string.person_day_rate), pay.rateText, enabled,
            KeyboardOptions(keyboardType = KeyboardType.Decimal), "$tag.dayRate.field",
            hint = stringResource(R.string.edit_user_rate_hint), sign = pay.currencySymbol, onType = actions::setRate,
        )
    }
    pay.rateError?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.RedText, modifier = Modifier.padding(horizontal = 14.dp).spokenWhenItAppears().testTag("$tag.payRateRequired"))
    }
    Text(pay.saveNote, fontSize = 11.sp, color = PPInk.Ink2, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 10.dp).testTag("$tag.payBasisNote"))
}

/** iOS `dayRateHistoryChromeBlock`, "Previous rates": newest first, the day it starts and the amount, each "/day" or "/hr" by its own basis. */
@Composable
internal fun PreviousRates(rates: List<PreviousRate>, tag: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp).testTag("$tag.previousRates"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.edit_user_previous_rates), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2)
        rates.forEach { rate ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(rate.day, fontSize = 11.sp, color = PPInk.Ink2)
                Spacer(Modifier.width(8.dp))
                val amount = rate.amount?.let { stringResource(if (rate.hourly) R.string.person_rate_per_hour else R.string.person_rate_per_day, it) }
                Text(amount ?: stringResource(R.string.edit_user_rate_not_set), fontSize = 11.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink)
            }
        }
    }
}

private val WORDS = KeyboardOptions(capitalization = KeyboardCapitalization.Words)
private val EMAIL = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Email)

/**
 * A small label over a one-line field. What is typed is held here as it is typed, never overwritten by the draft coming
 * back a key late; it shows [value] again once it is left ([rememberFollowingText]).
 */
@Composable
private fun TypedField(
    label: String, value: String, enabled: Boolean, keyboard: KeyboardOptions, tag: String,
    hint: String = "", sign: String = "", onType: (String) -> Unit,
) {
    val typed = rememberFollowingText(value, enabled)
    Column(Modifier.fillMaxWidth()) {
        Text(label, fontSize = 11.sp, color = PPInk.Ink2)
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            // iOS `ManageUserDetailTextFieldRow`: 13 medium.
            val style = MaterialTheme.typography.bodySmall
            if (sign.isNotEmpty()) {
                Text(sign, style = style, fontWeight = FontWeight.Medium, color = PPInk.Ink2)
                Spacer(Modifier.width(4.dp))
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (typed.text.isEmpty() && hint.isNotEmpty()) Text(hint, style = style, color = PPInk.Ink2)
                BasicTextField(
                    value = typed.text,
                    onValueChange = { typed.type(it); onType(it) },
                    enabled = enabled,
                    singleLine = true,
                    keyboardOptions = keyboard,
                    textStyle = style.copy(color = PPInk.Ink, fontWeight = FontWeight.Medium),
                    cursorBrush = SolidColor(PPInk.Blue),
                    modifier = Modifier.fillMaxWidth().onFocusChanged { typed.focused(it.isFocused) }.spokenField(label, typed.text).testTag(tag),
                )
            }
        }
    }
}

/** iOS "Change Employment Type?", the "Employment type" start sheet, "Rate change", "PAYE day rate" and "Check your email". */
@Composable
internal fun PayQuestionDialog(question: PayQuestion, actions: EditUserActions, tag: String) {
    // What a save said waits for the app lock; the questions a tap opened keep what was chosen in them.
    if ((question == PayQuestion.AlreadySaved || question is PayQuestion.NotKept || question is PayQuestion.EmailSent) && LocalAppLockCovering.current) return
    val cancel: @Composable () -> Unit = {
        TextButton(onClick = actions::closeQuestion, modifier = Modifier.testTag("$tag.payQuestion.cancel")) { Text(stringResource(R.string.edit_user_cancel)) }
    }
    when (question) {
        PayQuestion.PayeRate -> AlertDialog(
            onDismissRequest = actions::closeQuestion,
            title = { Text(stringResource(R.string.edit_user_paye_rate_title)) },
            text = { Text(stringResource(R.string.edit_user_paye_rate_message), Modifier.testTag("$tag.payeRate")) },
            confirmButton = { TextButton(onClick = actions::closeQuestion, modifier = Modifier.testTag("$tag.payeRate.ok")) { Text(stringResource(R.string.edit_user_ok)) } },
        )
        PayQuestion.AlreadySaved -> AlertDialog(
            onDismissRequest = actions::closeQuestion,
            title = { Text(stringResource(R.string.edit_user_pay_already_saved_title)) },
            text = { Text(stringResource(R.string.edit_user_pay_already_saved_message), Modifier.testTag("$tag.payAlreadySaved")) },
            confirmButton = { TextButton(onClick = actions::closeQuestion, modifier = Modifier.testTag("$tag.payAlreadySaved.ok")) { Text(stringResource(R.string.edit_user_ok)) } },
        )
        is PayQuestion.NotKept -> AlertDialog(
            onDismissRequest = actions::closeQuestion,
            title = { Text(stringResource(R.string.edit_user_not_kept_title)) },
            text = {
                val what = listOfNotNull(
                    stringResource(R.string.profile_vat).takeIf { question.vat }, stringResource(R.string.profile_utr).takeIf { question.utr },
                    stringResource(R.string.edit_user_employment_type).takeIf { question.employmentType }, stringResource(R.string.person_day_rate).takeIf { question.rate },
                )
                Text(stringResource(R.string.edit_user_not_kept_message, what.joinToString(", ")), Modifier.testTag("$tag.notKept"))
            },
            confirmButton = { TextButton(onClick = actions::closeQuestion, modifier = Modifier.testTag("$tag.notKept.ok")) { Text(stringResource(R.string.edit_user_ok)) } },
        )
        // iOS tells it over Manage users, once this page has closed.
        is PayQuestion.EmailSent -> AlertDialog(
            onDismissRequest = actions::closeQuestion,
            title = { Text(stringResource(R.string.check_your_email)) },
            text = { Text(question.message, Modifier.testTag("$tag.emailSent")) },
            confirmButton = { TextButton(onClick = actions::closeQuestion, modifier = Modifier.testTag("$tag.emailSent.ok")) { Text(stringResource(R.string.edit_user_ok)) } },
        )
        PayQuestion.SelfBookOff -> AlertDialog(
            onDismissRequest = actions::closeQuestion,
            title = { Text(stringResource(R.string.edit_user_self_book_off_title)) },
            text = { Text(stringResource(R.string.edit_user_self_book_off_message), Modifier.testTag("$tag.selfBookOff")) },
            confirmButton = { TextButton(onClick = actions::confirmSelfBookOff, modifier = Modifier.testTag("$tag.selfBookOff.yes")) { Text(stringResource(R.string.edit_user_self_book_off_continue)) } },
            dismissButton = cancel,
        )
        is PayQuestion.ConfirmEmployment -> AlertDialog(
            onDismissRequest = actions::closeQuestion,
            title = { Text(stringResource(R.string.edit_user_employment_confirm_title)) },
            text = {
                Text(
                    stringResource(R.string.edit_user_employment_confirm_message, employmentTitle(question.type)),
                    Modifier.testTag("$tag.employmentConfirm"),
                )
            },
            confirmButton = { TextButton(onClick = actions::confirmEmployment, modifier = Modifier.testTag("$tag.employmentConfirm.yes")) { Text(stringResource(R.string.edit_user_employment_confirm)) } },
            dismissButton = cancel,
        )
        is PayQuestion.EmploymentStart -> {
            var picking by rememberSaveable { mutableStateOf(false) }
            StartDialog(
                stringResource(R.string.edit_user_employment_type), stringResource(R.string.edit_user_employment_start_message, employmentTitle(question.type)),
                question.days, actions, "$tag.employmentStart", cancel,
            ) {
                TextButton(onClick = { picking = true }, modifier = Modifier.testTag("$tag.employmentStart.pick")) { Text(stringResource(R.string.edit_user_employment_pick)) }
            }
            if (picking) OrganizationDayPickerDialog(
                initialKey = question.days.today, okText = stringResource(R.string.edit_user_employment_use_date), cancelText = stringResource(R.string.edit_user_cancel),
                onDismiss = { picking = false }, onPicked = { picking = false; actions.startPayChange(it) },
                okTag = "$tag.employmentStart.useDate", cancelTag = "$tag.employmentStart.pickCancel", tag = "$tag.employmentStart.picker",
            )
        }
        is PayQuestion.RateStart -> StartDialog(
            stringResource(R.string.edit_user_rate_change_title), stringResource(R.string.edit_user_rate_change_message),
            question.days, actions, "$tag.rateStart", cancel,
        )
    }
}

@Composable
private fun StartDialog(
    title: String, message: String, days: StartDays, actions: EditUserActions, tag: String, cancel: @Composable () -> Unit,
    more: @Composable () -> Unit = {},
) = AlertDialog(
    onDismissRequest = actions::closeQuestion,
    title = { Text(title) },
    text = {
        Column {
            Text(message, Modifier.testTag(tag))
            TextButton(onClick = { actions.startPayChange(days.today) }, modifier = Modifier.testTag("$tag.today")) { Text(stringResource(R.string.edit_user_start_today)) }
            TextButton(onClick = { actions.startPayChange(days.tomorrow) }, modifier = Modifier.testTag("$tag.tomorrow")) { Text(stringResource(R.string.edit_user_start_tomorrow)) }
            more()
        }
    },
    confirmButton = {},
    dismissButton = cancel,
)
