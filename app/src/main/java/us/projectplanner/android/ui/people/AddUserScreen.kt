package us.projectplanner.android.ui.people

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Construction
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PersonSearch
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material.icons.rounded.Work
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.AddUserData
import us.projectplanner.android.data.AddUserResult
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.PermissionToggleRow
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.NavyStat
import us.projectplanner.android.ui.components.NavyStats
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PPSwitch
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.StepTracker
import us.projectplanner.android.ui.components.TrackerStep
import us.projectplanner.android.ui.components.barButtonFontSize
import us.projectplanner.android.ui.components.spokenByItsRow
import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.components.rememberTypedText
import us.projectplanner.android.ui.files.KeepFilledForm
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont
import java.text.DateFormatSymbols
import java.util.Locale

/** The Add user wizard (parity A57), iOS `AddUserView`. */
@Composable
fun AddUserScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: AddUserViewModel,
    operativeOnly: Boolean,
    startAsGhost: Boolean,
    onClose: () -> Unit,
    page: Page? = null,
) {
    // Somebody looks an address up in another app and Android closes this one behind it. First, as `open` starts from what it kept.
    KeepFilledForm(now = viewModel::filled, reopen = viewModel::reopen)
    LaunchedEffect(session) { viewModel.open(session, shared, operativeOnly, startAsGhost, shared.openPages.isOpen(page)) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    AddUserContent(ui, viewModel.actions, onClose)
}

private const val TAG = "addUser"

/** Add user for one state, with no live data (tests). */
@Composable
internal fun AddUserContent(ui: PageState<AddUserUi>, actions: AddUserActions, onClose: () -> Unit) {
    val ready = (ui as? PageState.Ready)?.value
    var pickingLineManagers by rememberSaveable { mutableStateOf(false) }
    // The phone's Back is the wizard's own Back after the first step, as on Book labour: it closed the page and what was
    // typed was lost. While the person is being added it closes the page, as Cancel does (known issue #886).
    BackHandler(enabled = ready != null && ready.step > 1 && ready.form.created == null && !ready.form.saving) { actions.back() }
    Column(Modifier.fillMaxSize().background(PPInk.Page)) {
        Box(Modifier.weight(1f)) { WizardPage(ui, actions, onClose) { pickingLineManagers = true } }
        if (ready != null && ready.form.created == null) Footer(ready, actions)
    }
    if (ready != null && pickingLineManagers) {
        LineManagersSheet(ready.candidates, ready.form.lineManagerIds, ready.form.hasNoLineManager, ready.lineManagerOptions) { ids, none ->
            actions.setLineManagers(ids, none)
            pickingLineManagers = false
        }
    }
    if (ready != null && ready.form.sameName != null && !LocalAppLockCovering.current) {
        // RULEBOOK 1.36.0 §11 (owner decision 10 Nov): a warning only. Add anyway saves; Cancel returns to the form.
        AlertDialog(
            onDismissRequest = actions::dismissSameName,
            title = { Text(ready.duplicateWords.title) },
            text = { Text((listOf(ready.duplicateWords.message) + ready.sameNameLines).joinToString("\n"), modifier = Modifier.testTag("$TAG.duplicateName.message")) },
            confirmButton = {
                TextButton(onClick = { actions.create(nameConfirmed = true) }, modifier = Modifier.testTag("$TAG.duplicateName.confirm")) {
                    Text(ready.duplicateWords.confirm)
                }
            },
            dismissButton = { TextButton(onClick = actions::dismissSameName) { Text(ready.duplicateWords.cancel) } },
        )
    }
    ready?.form?.former?.takeUnless { LocalAppLockCovering.current }?.let { offer ->
        // RULEBOOK 1.59.0 §11: both answers save; Cancel, a tap outside or Back returns to the form and adds nobody. The
        // iPhone's three buttons in its order, under each other: side by side they do not fit.
        AlertDialog(
            onDismissRequest = actions::dismissFormer,
            title = { Text(offer.title) },
            text = { Text(offer.message, modifier = Modifier.testTag("$TAG.formerPerson.message")) },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = { actions.answerFormer(link = false) }, modifier = Modifier.testTag("$TAG.formerPerson.separate")) { Text(offer.keepSeparate) }
                    TextButton(onClick = { actions.answerFormer(link = true) }, modifier = Modifier.testTag("$TAG.formerPerson.link")) { Text(offer.link) }
                    TextButton(onClick = actions::dismissFormer, modifier = Modifier.testTag("$TAG.formerPerson.cancel")) { Text(stringResource(R.string.add_user_cancel)) }
                }
            },
        )
    }
}

@Composable
private fun WizardPage(ui: PageState<AddUserUi>, actions: AddUserActions, onClose: () -> Unit, onPickLineManagers: () -> Unit) {
    val ready = (ui as? PageState.Ready)?.value
    // Each step opens at its top (on the iPhone the header stays over the scrolled step); a turn of the phone keeps the place.
    val list = rememberSaveable(ready?.step ?: 1, ready?.form?.created != null, saver = LazyListState.Saver) { LazyListState() }
    PPPage(
        title = stringResource(R.string.add_user_title),
        tag = TAG,
        onBack = null,
        plainBar = true,
        inlineTitle = true,
        // iOS `wizardHeader`: Cancel, the title, then "Step 1 of 4" (the tracker says it to a screen reader).
        leading = {
            TextButton(onClick = onClose, modifier = Modifier.testTag("$TAG.cancel")) {
                Text(stringResource(R.string.add_user_cancel), fontSize = barButtonFontSize(), color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        },
        actions = {
            if (ready != null) {
                Text(
                    stringResource(R.string.add_user_step_of, ready.step, AddUserForm.STEPS), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    color = Color.White.copy(alpha = 0.78f), maxLines = 1,
                    // The gap iOS's `Spacer`s keep beside the title.
                    modifier = Modifier.padding(horizontal = 12.dp).clearAndSetSemantics { testTag = "$TAG.stepOf" },
                )
            }
        },
        header = { if (ready != null && ready.form.created == null) WizardHeader(ready) },
        listState = list,
    ) {
        stateItems(ui, TAG) { value ->
            val created = value.form.created
            if (created != null) {
                item { Success(value, created, actions, onClose) }
                return@stateItems
            }
            item {
                Text(
                    stringResource(stepTitle(value.step)), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = PPInk.Ink,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 4.dp).testTag("$TAG.stepTitle"),
                )
            }
            when (value.step) {
                1 -> item { TypeStep(value, actions) }
                2 -> item { DetailsStep(value, actions, onPickLineManagers) }
                3 -> item { AccessStep(value, actions) }
                else -> item { ReviewStep(value) }
            }
        }
    }
}

private fun stepTitle(step: Int): Int = when (step) {
    1 -> R.string.add_user_step_type
    2 -> R.string.add_user_step_details
    3 -> R.string.add_user_step_access
    else -> R.string.add_user_step_review
}

@Composable
private fun levelTitle(level: String): String = stringResource(
    when (level) {
        AddUserData.ADMIN -> R.string.add_user_admin
        AddUserData.OPERATIVE -> R.string.add_user_operative
        else -> R.string.add_user_manager
    },
)

@Composable
private fun employmentTitle(type: String): String =
    stringResource(if (type == AddUserForm.PAYE) R.string.add_user_paye else R.string.add_user_self_employed)

// MARK: Header

/** iOS `wizardHeader`: the live user card and the display-only step tracker. */
@Composable
private fun WizardHeader(ui: AddUserUi) {
    val f = ui.form
    val name = "${f.firstName} ${f.surname}".trim()
    Column(Modifier.padding(top = 12.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("$TAG.userCard")) {
            // iOS `PPInitialsAvatar(family: headerFamily)`; the empty person in a ring until a name is typed.
            val avatar = Modifier.size(44.dp).clip(CircleShape)
            Box(if (name.isEmpty()) avatar.border(1.dp, Color.White.copy(alpha = 0.3f), CircleShape) else avatar.background(levelFamily(f.level).gradient), contentAlignment = Alignment.Center) {
                if (name.isEmpty()) Icon(Icons.Rounded.Person, null, tint = Color.White)
                else Text(initialsOfName(name), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name.ifEmpty { stringResource(R.string.add_user_new_user) }, style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded)
                val sub = when {
                    name.isEmpty() -> stringResource(R.string.add_user_new_user_hint)
                    ui.review -> f.email
                    else -> ""
                }
                if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.78f))
                if (name.isNotEmpty() && !ui.review) HeaderChips(ui)
            }
        }
        Spacer(Modifier.height(14.dp))
        if (ui.review) {
            // iOS `PPStatRow(items: reviewHeaderStats)` (AddUserView.swift:372–374), over the tracker.
            val leave = if (f.leaveEnabled) stringResource(R.string.add_user_stat_leave_days, ui.leaveDaysReview) else stringResource(R.string.add_user_off)
            NavyStats(
                listOf(
                    NavyStat(levelTitle(f.level), stringResource(R.string.add_user_stat_type), "$TAG.stat.type"),
                    NavyStat(stringResource(R.string.add_user_stat_modules_value, ui.summary.count { it.on }, ui.summary.size), stringResource(R.string.add_user_stat_modules), "$TAG.stat.modules"),
                    NavyStat(leave, stringResource(R.string.add_user_stat_leave), "$TAG.stat.leave"),
                ),
                Modifier.testTag("$TAG.reviewStats"), compact = true,
            )
            Spacer(Modifier.height(14.dp))
        }
        val titles = listOf(R.string.add_user_tracker_type, R.string.add_user_tracker_details, R.string.add_user_tracker_access, R.string.add_user_tracker_review)
        val current = stringResource(titles[ui.step - 1])
        val label = stringResource(R.string.add_user_step_of, ui.step, AddUserForm.STEPS)
        StepTracker(
            titles.mapIndexed { index, title -> TrackerStep(index + 1, stringResource(title), done = index + 1 < ui.step, current = index + 1 == ui.step) },
            Modifier.semantics { contentDescription = "$label, $current" }.testTag("$TAG.stepTracker"), doneColour = StepDone,
        )
    }
}

/** iOS `PPAddUserColor.stepDone`. */
private val StepDone = Color(0xFF3B7BF0)

/** iOS `headerChips`: ghost, account type, employment type, trade and line manager, as chosen so far. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeaderChips(ui: AddUserUi) {
    val f = ui.form
    val chips = buildList {
        if (ui.ghostMode) add(ui.ghostWords.toggleLabel)
        add(levelTitle(f.level))
        if (!ui.enterAgain.employmentType) add(employmentTitle(f.employmentType))
        ui.tradeReview?.takeIf { f.tradePreset.isNotBlank() }?.let { add(it) }
        if (f.lineManagerIds.isNotEmpty() || f.hasNoLineManager) add(stringResource(R.string.add_user_line_manager_chip, ui.lineManagerLabel))
    }
    FlowRow(
        Modifier.padding(top = 4.dp).testTag("$TAG.headerChips"),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        chips.forEach {
            Text(
                it, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.16f)).padding(horizontal = 9.dp, vertical = 4.dp),
            )
        }
    }
}

/** iOS `headerFamily`. */
private fun levelFamily(level: String): PPFamily = when (level) {
    AddUserData.ADMIN -> PPFamily.Plan
    AddUserData.OPERATIVE -> PPFamily.Trade
    else -> PPFamily.People
}

// MARK: Step 1

@Composable
private fun TypeStep(ui: AddUserUi, actions: AddUserActions) {
    Column(Modifier.fillMaxWidth()) {
        if (ui.ghostToggleShown) GhostToggleCard(ui, actions)
        if ("accountType" in ui.visible) {
            Intro(stringResource(if (ui.operativeOnly) R.string.add_user_type_intro_operative else R.string.add_user_type_intro))
            if (!ui.operativeOnly) {
                TypeCard(ui, AddUserData.ADMIN, Icons.Rounded.Shield, PPFamily.Plan, R.string.add_user_admin_help, actions)
                TypeCard(ui, AddUserData.MANAGER, Icons.Rounded.Work, PPFamily.People, R.string.add_user_manager_help, actions)
            }
            TypeCard(ui, AddUserData.OPERATIVE, Icons.Rounded.Construction, PPFamily.Trade, R.string.add_user_operative_help, actions)
        } else {
            Intro(stringResource(R.string.add_user_ghost_type_text))
        }
    }
}

@Composable
private fun GhostToggleCard(ui: AddUserUi, actions: AddUserActions) {
    var open by rememberSaveable { mutableStateOf(false) }
    Card {
        ToggleRow(
            Icons.Rounded.PersonSearch, PPInk.Amber, PPInk.AmberTint, ui.ghostWords.toggleLabel, ui.ghostWords.toggleHelp,
            ui.form.ghost, enabled = ui.invitesOn, tag = "$TAG.ghostToggle", family = PPFamily.Trade,
        ) { actions.setGhost(it) }
        if (ui.ghostWords.explanation.isNotEmpty()) {
            Text(
                stringResource(R.string.add_user_ghost_what), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Blue,
                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(role = Role.Button) { open = !open }
                    .padding(horizontal = 14.dp, vertical = 12.dp).testTag("$TAG.ghostExplanation"),
            )
            if (open) Text(ui.ghostWords.explanation, fontSize = 12.sp, color = PPInk.Ink2, modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp))
        }
    }
}

@Composable
private fun TypeCard(ui: AddUserUi, level: String, icon: ImageVector, family: PPFamily, help: Int, actions: AddUserActions) {
    val selected = ui.form.level == level
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.padding(horizontal = 18.dp, vertical = 5.dp).fillMaxWidth().clip(shape).background(PPInk.Card)
            .border(if (selected) 2.dp else 0.5.dp, if (selected) PPInk.Blue else PPInk.Line, shape)
            .selectable(selected = selected, enabled = !ui.operativeOnly, role = Role.RadioButton) { actions.selectLevel(level) }
            .padding(14.dp).testTag("$TAG.accountType.$level"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // iOS `accountTypeCard` (AddUserView.swift:636): the family's icon, lifted on the chosen type.
        IconTile(icon, family, size = 44.dp, lifted = selected)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(levelTitle(level), fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = PPInk.Ink)
            Text(stringResource(help), fontSize = 13.sp, color = PPInk.Ink2)
        }
        Box(
            Modifier.size(24.dp).clip(CircleShape).background(if (selected) PPInk.Blue else Color.Transparent)
                .border(2.dp, if (selected) PPInk.Blue else PPInk.Line, CircleShape),
            contentAlignment = Alignment.Center,
        ) { if (selected) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(14.dp)) }
    }
}

// MARK: Step 2

@Composable
private fun DetailsStep(ui: AddUserUi, actions: AddUserActions, onPickLineManagers: () -> Unit) {
    val f = ui.form
    Column(Modifier.fillMaxWidth()) {
        Intro(stringResource(R.string.add_user_details_intro))
        if (ui.enterAgain.any) EnterAgain(ui.enterAgain)
        Card {
            Field(stringResource(R.string.add_user_first_name), f.firstName, stringResource(R.string.add_user_first_name_hint), "$TAG.enterFirstName") { v -> actions.update { it.copy(firstName = v) } }
            RowDivider(start = 14.dp)
            Field(stringResource(R.string.add_user_surname), f.surname, stringResource(R.string.add_user_surname_hint), "$TAG.enterSurname") { v -> actions.update { it.copy(surname = v) } }
            if ("email" in ui.visible) {
                RowDivider(start = 14.dp)
                Field(stringResource(R.string.add_user_email), f.email, stringResource(R.string.add_user_email_hint), "$TAG.enterEmailAddress", KeyboardType.Email) { v -> actions.update { it.copy(email = v) } }
            }
            if ("mobileNumber" in ui.visible) {
                RowDivider(start = 14.dp)
                Field(stringResource(R.string.add_user_mobile), f.mobile, stringResource(R.string.add_user_mobile_hint), "$TAG.enterMobileNumber", KeyboardType.Phone) { v -> actions.update { it.copy(mobile = v) } }
            }
        }
        SectionTitle(stringResource(if (ui.ghostMode) R.string.add_user_pay_and_trade else R.string.add_user_employment))
        Card {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (ui.ghostMode) {
                    GhostPay(ui, actions)
                    if (ui.tradeShown) TradePicker(ui, actions)
                } else EmploymentFields(ui, actions)
            }
        }
        SectionTitle(stringResource(R.string.add_user_line_managers))
        Card {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(
                        when {
                            ui.ghostMode -> R.string.add_user_line_manager_ghost
                            ui.lineManagerRequired -> R.string.add_user_line_manager_required
                            else -> R.string.add_user_line_manager_optional
                        },
                    ),
                    fontSize = 13.sp, color = PPInk.Ink2,
                )
                val nothing = f.lineManagerIds.isEmpty() && !f.hasNoLineManager
                val shape = RoundedCornerShape(12.dp)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(shape).border(1.dp, if (nothing) PPInk.Blue else PPInk.Line, shape)
                        .alpha(if (ui.mayChangeLineManager) 1f else 0.55f)
                        .clickable(enabled = ui.mayChangeLineManager, role = Role.Button, onClick = onPickLineManagers)
                        .padding(horizontal = 12.dp, vertical = 10.dp).testTag("$TAG.chevronRight"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = if (nothing) Arrangement.Center else Arrangement.Start,
                ) {
                    if (nothing) {
                        Icon(Icons.Rounded.Add, null, tint = PPInk.Blue, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.add_user_choose_line_manager), fontWeight = FontWeight.SemiBold, color = PPInk.Blue)
                    } else {
                        Icon(Icons.Rounded.Person, null, tint = PPInk.Blue, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(ui.lineManagerLabel, fontWeight = FontWeight.Medium, color = PPInk.Ink, modifier = Modifier.weight(1f))
                    }
                }
                ui.lineManagerMessage?.let { Callout(it, "$TAG.blockingMessage") }
            }
        }
    }
}

/** What Android closed the app over and is not kept, as Edit user names it; each goes once it is entered again. */
@Composable
private fun EnterAgain(lost: PrivateEntries) {
    val what = listOfNotNull(
        stringResource(R.string.add_user_employment_type).takeIf { lost.employmentType }, stringResource(R.string.add_user_not_kept_basis).takeIf { lost.payBasis },
        stringResource(R.string.add_user_not_kept_rate).takeIf { lost.rate }, stringResource(R.string.profile_vat).takeIf { lost.vat },
        stringResource(R.string.profile_utr).takeIf { lost.utr },
    )
    Column(
        Modifier.padding(horizontal = 18.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(PPInk.BlueTint).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.edit_user_not_kept_title), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
        Text(
            stringResource(R.string.add_user_not_kept_message, what.joinToString(", ")), fontSize = 13.sp, color = PPInk.Ink,
            modifier = Modifier.spokenWhenItAppears().testTag("$TAG.notKept"),
        )
    }
}

@Composable
private fun EmploymentFields(ui: AddUserUi, actions: AddUserActions) {
    val f = ui.form
    Label(stringResource(R.string.add_user_employment_type))
    Pills(
        listOf(AddUserForm.PAYE to employmentTitle(AddUserForm.PAYE), AddUserForm.SELF_EMPLOYED to employmentTitle(AddUserForm.SELF_EMPLOYED)),
        // Neither while it is asked for again: the one the form starts on may not be the one that was chosen.
        if (ui.enterAgain.employmentType) "" else f.employmentType, "$TAG.employmentType",
    ) { v -> actions.update { it.copy(employmentType = v, employmentChosen = true) } }
    // `STAFF_TRADE_TYPES` and `staffTradeComplete` (1.128.0, P227): required for an operative or a manager
    // (`inviteDetailsError`), optional for a ghost.
    if (ui.tradeShown) TradePicker(ui, actions)
    val operative = ui.operativeOnly || f.level == AddUserData.OPERATIVE
    // The rate shows only to an adder who may set this person's pay (`canChangePersonPay`); otherwise none is sent.
    if (ui.maySetPay) {
        RateOf(ui, actions, "$TAG.payBasis", "$TAG.hourlyRate", operative, ui.rateRequired)
        Text(
            when {
                ui.rateRequired -> ui.rateRequiredMessage
                operative -> stringResource(R.string.add_user_rate_stored)
                else -> stringResource(R.string.add_user_rate_optional)
            },
            fontSize = 12.sp, color = PPInk.Ink2,
        )
    }
    if (ui.context.canEnterTaxIds && "taxIds" in ui.visible) {
        val max = ui.context.sensitiveMax
        SideBySide(
            {
                Label(stringResource(R.string.add_user_vat))
                BoxedInput(f.vat, stringResource(R.string.add_user_vat_hint), "$TAG.ifVATRegistered", max) { v -> actions.update { it.copy(vat = v) } }
            },
            {
                Label(stringResource(R.string.add_user_utr))
                BoxedInput(f.utr, stringResource(R.string.add_user_utr_hint), "$TAG.uniqueTaxpayerReference", max) { v -> actions.update { it.copy(utr = v) } }
            },
        )
    }
    if (!ui.operativeOnly) Info(stringResource(R.string.add_user_timesheets_info))
}

/** Day or hourly rate for a ghost (`ghostRate`: one basis, above 0). */
@Composable
private fun GhostPay(ui: AddUserUi, actions: AddUserActions) {
    RateOf(ui, actions, "$TAG.ghostPayBasis", "$TAG.ghostHourlyRate", operative = true, required = true)
    Text(ui.ghostWords.rateRequired, fontSize = 12.sp, color = PPInk.Ink2)
}

/** Day rate or Hourly rate, and the box for the one chosen (web `PayBasisFields`), with why it was refused under it. */
@Composable
private fun RateOf(ui: AddUserUi, actions: AddUserActions, basisTag: String, hourlyTag: String, operative: Boolean, required: Boolean) {
    val f = ui.form
    val hourly = f.payBasis == AddUserForm.HOURLY
    Label(
        stringResource(
            if (hourly) (if (required) R.string.add_user_hourly_rate_required else R.string.add_user_hourly_rate_optional)
            else (if (required) R.string.add_user_day_rate_required else R.string.add_user_day_rate_optional),
        ),
    )
    Pills(
        listOf(AddUserForm.DAY to stringResource(R.string.add_user_day_rate_pill), AddUserForm.HOURLY to stringResource(R.string.add_user_hourly_rate_pill)),
        if (ui.enterAgain.payBasis) "" else f.payBasis, basisTag,
    ) { v -> actions.update { it.copy(payBasis = v, payBasisChosen = true) } }
    if (hourly) {
        RateField(f.hourlyRate, stringResource(R.string.add_user_rate_hour_hint), stringResource(R.string.add_user_per_hour), hourlyTag, ui.context.currencySymbol) { v -> actions.update { it.copy(hourlyRate = v) } }
    } else {
        RateField(if (operative) f.operativeRate else f.managerRate, stringResource(R.string.add_user_rate_day_hint), stringResource(R.string.add_user_per_day), "$TAG.eG250", ui.context.currencySymbol) { v ->
            actions.update { if (operative) it.copy(operativeRate = v) else it.copy(managerRate = v) }
        }
    }
    RateError(ui)
}

/** Why the rate above was refused (`payRateRequiredError`, `typedMoney`). */
@Composable
private fun RateError(ui: AddUserUi) {
    ui.rateError?.let { Text(it, fontSize = 12.sp, color = PPInk.RedText, modifier = Modifier.spokenWhenItAppears().testTag("$TAG.payRateRequired")) }
}

// MARK: Step 3

@Composable
private fun AccessStep(ui: AddUserUi, actions: AddUserActions) {
    val f = ui.form
    Column(Modifier.fillMaxWidth()) {
        if ("permissions" in ui.visible) {
            when (f.level) {
                AddUserData.ADMIN -> Intro(stringResource(R.string.add_user_access_admin))
                AddUserData.MANAGER -> Intro(stringResource(R.string.add_user_access_manager))
                else -> Column(
                    Modifier.padding(horizontal = 18.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(PPInk.BlueTint).padding(12.dp),
                ) {
                    Text(stringResource(R.string.add_user_operative_mode_info), fontSize = 14.sp, color = PPInk.Ink)
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(R.string.add_user_operative_mode_extra), fontSize = 13.sp, color = PPInk.Ink2)
                }
            }
            SectionTitle(stringResource(R.string.add_user_modules))
            Card {
                ui.permissionRows.forEachIndexed { index, row ->
                    if (index > 0) RowDivider(start = 60.dp)
                    ModuleRow(row) { actions.setToggle(row.field, it) }
                    row.note?.let { Text(it, fontSize = 12.sp, color = PPInk.Ink2, modifier = Modifier.padding(start = 60.dp, end = 14.dp, bottom = 8.dp).testTag("$TAG.permissionNote.${row.field}")) }
                }
            }
        } else {
            Intro(stringResource(R.string.add_user_ghost_no_permissions))
        }
        SectionTitle(stringResource(R.string.add_user_allowance))
        Card {
            ToggleRow(Icons.Rounded.WbSunny, PPInk.Amber, PPInk.AmberTint, ui.allowanceTitle, "", f.leaveEnabled, enabled = true, tag = "$TAG.annualLeaveAllowance", family = PPFamily.Trade) { on ->
                actions.update { it.copy(leaveEnabled = on) }
            }
            Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(PPInk.SlateTint).padding(12.dp)) {
                Text(ui.allowanceDescription, fontSize = 12.sp, color = PPInk.Ink2)
                Spacer(Modifier.height(8.dp))
                Text(ui.allowanceNote, fontSize = 12.sp, color = PPInk.Ink2)
            }
            if (f.leaveEnabled) {
                Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SideBySide(
                        {
                            Label(stringResource(R.string.add_user_days_per_year))
                            RateField(f.leaveDays, stringResource(R.string.add_user_days_hint), stringResource(R.string.add_user_days), "$TAG.leaveDays", "") { v -> actions.update { it.copy(leaveDays = v) } }
                        },
                        {
                            Label(stringResource(R.string.add_user_leave_year))
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                MonthPicker(f.leaveStart, stringResource(R.string.add_user_from_month), "$TAG.leaveStart") { actions.setLeaveStart(it) }
                                Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, tint = PPInk.Ink2, modifier = Modifier.size(14.dp))
                                MonthPicker(f.leaveEnd, stringResource(R.string.add_user_to_month), "$TAG.leaveEnd") { actions.setLeaveEnd(it) }
                            }
                        },
                    )
                    ui.leaveDaysError?.let { Text(it, fontSize = 12.sp, color = PPInk.RedText, modifier = Modifier.spokenWhenItAppears().testTag("$TAG.leaveDaysError")) }
                    Text(stringResource(R.string.add_user_leave_year_note), fontSize = 12.sp, color = PPInk.Ink2)
                }
                PlainToggleRow(stringResource(R.string.add_user_carries_over), stringResource(R.string.add_user_carries_over_note), f.leaveCarries, "$TAG.carriesOver") { on ->
                    actions.update { it.copy(leaveCarries = on) }
                }
            }
        }
    }
}

/**
 * iOS `PPToggleRow`: blue when on, grey when off; a tap on the name shows or hides what it is. A module locked on says
 * "Included" in place of the switch; one locked off keeps a switch that cannot be used.
 */
@Composable
private fun ModuleRow(row: PermissionToggleRow, onChange: (Boolean) -> Unit) {
    var open by rememberSaveable(row.field) { mutableStateOf(false) }
    val tag = "$TAG.permission.${row.field}"
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconChip(permissionIcon(row.field).first, if (row.value) PPInk.Blue else PPInk.Slate, if (row.value) PPInk.BlueTint else PPInk.SlateTint)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .clickable(role = Role.Button, onClickLabel = stringResource(if (open) R.string.add_user_module_hide else R.string.add_user_module_show)) { open = !open }
                    .testTag("$tag.text"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(row.label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (!row.editable && !row.value) PPInk.Ink2 else PPInk.Ink, modifier = Modifier.weight(1f, fill = false))
                Icon(Icons.Rounded.KeyboardArrowDown, null, tint = PPInk.Ink2, modifier = Modifier.padding(start = 5.dp).size(16.dp).rotate(if (open) 0f else -90f))
            }
            if (open) Text(row.help, fontSize = 12.sp, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.help"))
        }
        Spacer(Modifier.width(8.dp))
        if (row.value && !row.editable) {
            val said = stringResource(R.string.add_user_module_included_label, row.label)
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(PPInk.GreenTint).padding(horizontal = 9.dp, vertical = 5.dp)
                    .clearAndSetSemantics { contentDescription = said; testTag = "$tag.included" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Lock, null, tint = PPInk.GreenText, modifier = Modifier.size(12.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.add_user_module_included), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = PPInk.GreenText)
            }
        } else {
            PPSwitch(checked = row.value, onCheckedChange = onChange, enabled = row.editable, modifier = Modifier.testTag(tag).semantics { contentDescription = row.label })
        }
    }
}

/** A switch with a title and a line under it, and no icon (iOS `Toggle` in the leave card). */
@Composable
private fun PlainToggleRow(title: String, note: String, on: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = on, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 14.dp, vertical = 10.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            Text(note, fontSize = 12.sp, color = PPInk.Ink2)
        }
        Spacer(Modifier.width(8.dp))
        PPSwitch(checked = on, onCheckedChange = null)
    }
}

/** Two fields beside each other; one above the other at large text (iOS `dynamicTypeSize.isAccessibilitySize`). */
@Composable
private fun SideBySide(first: @Composable ColumnScope.() -> Unit, second: @Composable ColumnScope.() -> Unit) {
    val gap = Arrangement.spacedBy(6.dp)
    if (LocalDensity.current.fontScale >= LARGE_TEXT) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = gap, content = first)
            Column(verticalArrangement = gap, content = second)
        }
    } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = gap, content = first)
        Column(Modifier.weight(1f), verticalArrangement = gap, content = second)
    }
}

// MARK: Step 4

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewStep(ui: AddUserUi) {
    val f = ui.form
    Column(Modifier.fillMaxWidth()) {
        Intro(stringResource(if (ui.ghostMode) R.string.add_user_review_intro_ghost else R.string.add_user_review_intro))
        Card {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                Text(stringResource(R.string.add_user_account), fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = PPInk.Ink)
                when {
                    ui.ghostMode -> ReviewRow(stringResource(R.string.add_user_type), "${levelTitle(f.level)} · ${ui.ghostWords.toggleLabel}", divider = false)
                    ui.operativeOnly -> Text(stringResource(R.string.add_user_operative_by_manager), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.padding(vertical = 10.dp))
                    else -> ReviewRow(stringResource(R.string.add_user_type), levelTitle(f.level), divider = false)
                }
                ReviewRow(stringResource(R.string.add_user_name), "${f.firstName} ${f.surname}".trim())
                if ("email" in ui.visible) ReviewRow(stringResource(R.string.add_user_review_email), f.email)
                ReviewRow(stringResource(R.string.add_user_review_employment), employmentTitle(f.employmentType))
                if (f.mobile.isNotBlank()) ReviewRow(stringResource(R.string.add_user_review_mobile), f.mobile)
                ReviewRow(stringResource(R.string.add_user_review_line_manager), ui.lineManagerLabel)
                val hourly = f.payBasis == AddUserForm.HOURLY
                val operative = ui.operativeOnly || f.level == AddUserData.OPERATIVE
                val rate = if (hourly) f.hourlyRate else if (operative) f.operativeRate else f.managerRate
                if (rate.isNotBlank() && (ui.ghostMode || ui.maySetPay)) ReviewRow(stringResource(if (hourly) R.string.add_user_review_hourly_rate else R.string.add_user_review_day_rate), rate)
                ui.tradeReview?.let { ReviewRow(stringResource(R.string.add_user_review_trade), it) }
                // iOS shows it where the trade is asked: an operative, a manager or a ghost, never an administrator.
                if (ui.tradeShown) {
                    if (f.leaveEnabled) {
                        ReviewRow(
                            stringResource(R.string.add_user_review_leave), stringResource(R.string.add_user_review_leave_days, ui.leaveDaysReview),
                            notes = listOf(
                                "${shortMonth(f.leaveStart)} → ${shortMonth(f.leaveEnd)}",
                                stringResource(if (f.leaveCarries) R.string.add_user_review_carries else R.string.add_user_review_no_carry),
                            ),
                        )
                    } else ReviewRow(stringResource(R.string.add_user_review_leave), stringResource(R.string.add_user_off))
                }
            }
        }
        if ("permissions" in ui.visible) {
            Card {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.add_user_summary), fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = PPInk.Ink)
                    val allowed = ui.summary.filter { it.on }
                    val denied = ui.summary.filter { !it.on }
                    Text(stringResource(R.string.add_user_can_access, allowed.size).uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = PPInk.GreenText)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        allowed.forEach { AccessChipView(it.label, allowed = true) }
                    }
                    Text(stringResource(R.string.add_user_cannot_access, denied.size).uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = PPInk.RedText)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        denied.forEach { AccessChipView(it.label, allowed = false) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewRow(label: String, value: String, divider: Boolean = true, notes: List<String> = emptyList()) {
    if (divider) RowDivider(start = 0.dp)
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.Top) {
        Text(label, fontSize = 14.sp, color = PPInk.Ink2)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, textAlign = TextAlign.End)
            notes.forEach { Text(it, fontSize = 12.sp, color = PPInk.Ink2, textAlign = TextAlign.End) }
        }
    }
}

/** iOS `PPAccessChip`: a green tick, or a red cross on a grey chip. */
@Composable
private fun AccessChipView(text: String, allowed: Boolean) {
    val said = stringResource(if (allowed) R.string.add_user_can_access_one else R.string.add_user_cannot_access_one, text)
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(if (allowed) PPInk.GreenTint else PPInk.SlateTint).padding(horizontal = 9.dp, vertical = 5.dp)
            .semantics(mergeDescendants = true) { contentDescription = said },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (allowed) Icons.Rounded.Check else Icons.Rounded.Close, null, tint = if (allowed) PPInk.GreenText else PPInk.RedText, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (allowed) PPInk.GreenText else PPInk.Ink, modifier = Modifier.spokenByItsRow())
    }
}

// MARK: Footer and success

/** iOS `PPWizardBottomBar`, always at the bottom: the online-only line and a refused save's message, then Back and Next / Create User. */
@Composable
private fun Footer(ui: AddUserUi, actions: AddUserActions) {
    val f = ui.form
    Column(
        Modifier.fillMaxWidth().background(PPInk.Card).navigationBarsPadding().imePadding().padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // From the first step, so nobody fills in the form to be told at the last one (iOS: on the last only).
        if (!ui.online) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("offlinePolicy.onlineOnlyMessage")) {
                Icon(Icons.Rounded.WifiOff, null, tint = PPInk.Ink2, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text(ui.onlineOnlyMessage, fontSize = 12.sp, color = PPInk.Ink2)
            }
        }
        f.errorMessage?.let { Callout(it, "$TAG.blockingMessage") }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val backShape = RoundedCornerShape(15.dp)
            Box(
                Modifier.heightIn(min = 52.dp).clip(backShape).border(1.dp, PPInk.Line, backShape).background(PPInk.Card)
                    .alpha(if (f.step > 1) 1f else 0.45f).clickable(enabled = f.step > 1 && !f.saving, role = Role.Button, onClick = actions::back)
                    .padding(horizontal = 20.dp).testTag("$TAG.back"),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.add_user_back), fontWeight = FontWeight.SemiBold, color = PPInk.Ink) }
            val enabled = ui.canProceed && !f.saving && !(ui.review && !ui.online)
            val disabledTitle = ui.disabledTitle
            val title = when {
                !ui.canProceed && disabledTitle != null -> disabledTitle
                f.step == 1 -> stringResource(R.string.add_user_next_details)
                f.step == 2 -> stringResource(R.string.add_user_next_access)
                f.step == 3 -> stringResource(R.string.add_user_next_review)
                f.saving -> stringResource(R.string.add_user_creating)
                ui.ghostMode -> stringResource(R.string.add_user_add_ghost)
                else -> stringResource(R.string.add_user_create)
            }
            val shape = RoundedCornerShape(15.dp)
            Row(
                Modifier.weight(1f).heightIn(min = 52.dp).clip(shape).background(if (enabled) PPInk.BlueFill else PPInk.SlateTint)
                    .clickable(enabled = enabled, role = Role.Button) { if (ui.review) actions.create() else actions.next(f.step) }
                    .padding(horizontal = 14.dp, vertical = 8.dp).testTag("$TAG.next"),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (ui.review) Icon(if (ui.ghostMode) Icons.Rounded.PersonAdd else Icons.Rounded.Email, null, tint = if (enabled) Color.White else PPInk.Ink2, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(title, fontWeight = FontWeight.SemiBold, color = if (enabled) Color.White else PPInk.Ink2)
                if (!ui.review) {
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, tint = if (enabled) Color.White else PPInk.Ink2, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun Success(ui: AddUserUi, created: AddUserResult.Created, actions: AddUserActions, onClose: () -> Unit) {
    val f = ui.form
    val emailProblem = created.emailProblem
    val name = created.savedAs ?: "${f.firstName} ${f.surname}".trim()
    Column(Modifier.fillMaxWidth().padding(24.dp).testTag("$TAG.success"), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Spacer(Modifier.height(24.dp))
        Icon(Icons.Rounded.CheckCircle, null, tint = PPInk.Green, modifier = Modifier.size(80.dp))
        Text(stringResource(R.string.add_user_success), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = PPInk.Ink, textAlign = TextAlign.Center)
        when {
            ui.ghostMode -> Text(stringResource(R.string.add_user_success_ghost, name), fontSize = 14.sp, color = PPInk.Ink2, textAlign = TextAlign.Center)
            emailProblem != null -> Text(
                stringResource(R.string.add_user_success_email_problem, f.email.trim().lowercase(), emailProblem), fontSize = 14.sp, color = PPInk.RedText,
                textAlign = TextAlign.Center, modifier = Modifier.testTag("$TAG.success.emailNotSent"),
            )
            else -> Text(stringResource(R.string.add_user_success_invite, f.email.trim().lowercase()), fontSize = 14.sp, color = PPInk.Ink2, textAlign = TextAlign.Center)
        }
        if (created.unsent != null) {
            TextButton(onClick = actions::sendEmailAgain, enabled = !f.resending && ui.online, modifier = Modifier.heightIn(min = 48.dp).testTag("$TAG.success.sendAgain")) {
                Text(stringResource(if (f.resending) R.string.add_user_success_sending else R.string.add_user_success_send_again), fontWeight = FontWeight.SemiBold)
            }
        }
        created.notSaved?.let {
            Text(
                stringResource(R.string.add_user_success_not_saved, name, it), fontSize = 14.sp, color = PPInk.RedText,
                textAlign = TextAlign.Center, modifier = Modifier.testTag("$TAG.success.notSaved"),
            )
        }
        created.notLinked?.let {
            Text(
                it.why, fontSize = 14.sp, color = PPInk.RedText,
                textAlign = TextAlign.Center, modifier = Modifier.testTag("$TAG.success.notLinked"),
            )
            TextButton(onClick = actions::linkAgain, enabled = !f.linking && ui.online, modifier = Modifier.heightIn(min = 48.dp).testTag("$TAG.success.linkAgain")) {
                Text(if (f.linking) stringResource(R.string.add_user_success_linking) else it.offer.link, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(12.dp))
        val shape = RoundedCornerShape(15.dp)
        Box(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(shape).background(PPInk.BlueFill).clickable(role = Role.Button, onClick = onClose).testTag("$TAG.done"),
            contentAlignment = Alignment.Center,
        ) { Text(stringResource(R.string.add_user_done), color = Color.White, fontWeight = FontWeight.SemiBold) }
    }
}

// MARK: Parts

@Composable
private fun Intro(text: String) {
    Text(text, fontSize = 14.sp, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
}

@Composable
private fun Label(text: String) {
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2)
}

@Composable
private fun Info(text: String) {
    Text(text, fontSize = 13.sp, color = PPInk.Ink, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(PPInk.BlueTint).padding(12.dp))
}

@Composable
private fun Callout(text: String, tag: String) {
    Text(
        text, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PPInk.RedText,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(PPInk.RedTint).padding(12.dp).testTag(tag),
    )
}

@Composable
private fun Field(label: String, value: String, hint: String, tag: String, keyboard: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Label(label)
        Spacer(Modifier.height(4.dp))
        Input(value, hint, tag, keyboard, spoken = label, onChange = onChange)
    }
}

@Composable
private fun Input(value: String, hint: String, tag: String, keyboard: KeyboardType = KeyboardType.Text, capitals: Boolean = false, max: Int = Int.MAX_VALUE, spoken: String = hint, onChange: (String) -> Unit) {
    val typed = rememberTypedText(value)
    Box(Modifier.fillMaxWidth().heightIn(min = 30.dp), contentAlignment = Alignment.CenterStart) {
        if (typed.text.isEmpty()) Text(hint, fontSize = 15.sp, color = PPInk.Ink2)
        BasicTextField(
            value = typed.text,
            onValueChange = {
                val kept = it.take(max)
                typed.type(kept)
                onChange(kept)
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = keyboard,
                capitalization = if (capitals) KeyboardCapitalization.Characters else if (keyboard == KeyboardType.Text) KeyboardCapitalization.Words else KeyboardCapitalization.None,
                autoCorrectEnabled = false,
            ),
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = PPInk.Ink),
            cursorBrush = SolidColor(PPInk.Blue),
            modifier = Modifier.fillMaxWidth().spokenField(spoken, typed.text).testTag(tag),
        )
    }
}

/**
 * A rate box with the organisation's currency sign before it ([symbol], `currencySymbol` of
 * `resolveOrganizationCurrency`); no sign at all while the rulebook has not answered, never a guessed one.
 */
@Composable
private fun RateField(value: String, hint: String, unit: String, tag: String, symbol: String, onChange: (String) -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(Modifier.fillMaxWidth().clip(shape).background(PPInk.Page).border(0.5.dp, PPInk.Line, shape).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (symbol.isNotEmpty()) {
            Text(symbol, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.currency"))
            Spacer(Modifier.width(6.dp))
        }
        Box(Modifier.weight(1f)) { Input(value, hint, tag, KeyboardType.Decimal, onChange = onChange) }
        Text(unit, fontSize = 12.sp, color = PPInk.Ink2)
    }
}

@Composable
private fun Pills(items: List<Pair<String, String>>, selected: String, tag: String, onSelect: (String) -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(Modifier.fillMaxWidth().clip(shape).background(PPInk.Page).padding(3.dp)) {
        items.forEach { (id, title) ->
            val on = id == selected
            Box(
                Modifier.weight(1f).heightIn(min = 40.dp).clip(RoundedCornerShape(10.dp)).background(if (on) PPInk.Card else Color.Transparent)
                    .selectable(selected = on, role = Role.RadioButton) { onSelect(id) }.testTag("$tag.$id"),
                contentAlignment = Alignment.Center,
            ) { Text(title, fontSize = 14.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = if (on) PPInk.Ink else PPInk.Ink2) }
        }
    }
}

/** A tax number's own box (iOS `ppFormField`). */
@Composable
private fun BoxedInput(value: String, hint: String, tag: String, max: Int, onChange: (String) -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(Modifier.fillMaxWidth().clip(shape).background(PPInk.Page).border(0.5.dp, PPInk.Line, shape).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Input(value, hint, tag, capitals = true, max = max, onChange = onChange)
    }
}

/** English short month names, as iOS `shortMonthSymbols` (display only; the months are the rulebook's numbers). */
private fun shortMonth(month: Int): String = DateFormatSymbols(Locale.UK).shortMonths.getOrNull(month - 1).orEmpty()

/** Text this large puts the side-by-side fields one above the other (iOS's accessibility text sizes). */
private const val LARGE_TEXT = 1.5f

/** The trade picker (iOS `StaffTradeTypeFormSection`): the rulebook's list, and "Other"'s own words when it needs them. */
@Composable
private fun TradePicker(ui: AddUserUi, actions: AddUserActions) {
    val f = ui.form
    var open by remember { mutableStateOf(false) }
    val chosen = ui.tradeTypes.firstOrNull { it.value == f.tradePreset }?.label ?: f.tradePreset
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val shape = RoundedCornerShape(12.dp)
        Box {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(shape).background(PPInk.Page).border(0.5.dp, PPInk.Line, shape)
                    .clickable(role = Role.Button) { open = true }.padding(horizontal = 12.dp, vertical = 8.dp).testTag("$TAG.tradeType"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconTile(Icons.Rounded.Construction, PPFamily.Trade, size = 32.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(if (ui.ghostMode) R.string.add_user_trade_type else R.string.add_user_trade_type_required), fontSize = 12.sp, color = PPInk.Ink2)
                    Text(chosen.ifEmpty { stringResource(R.string.add_user_trade_select) }, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                }
                Icon(Icons.Rounded.UnfoldMore, null, tint = PPInk.Ink2, modifier = Modifier.size(18.dp))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                ui.tradeTypes.forEach { trade ->
                    DropdownMenuItem(
                        text = { Text(trade.label) },
                        onClick = {
                            open = false
                            actions.update { it.copy(tradePreset = trade.value, tradeCustom = if (trade.value == it.tradePreset) it.tradeCustom else "") }
                        },
                        modifier = Modifier.testTag("$TAG.tradeType.${trade.value}"),
                    )
                }
            }
        }
        if (ui.tradeCustomShown) {
            Input(f.tradeCustom, stringResource(R.string.add_user_trade_custom_hint), "$TAG.tradeCustom") { v -> actions.update { it.copy(tradeCustom = v) } }
            TradeSuggestions(f.tradeCustom, "$TAG.tradeCustom", ui.organizationId) { v -> actions.update { it.copy(tradeCustom = v) } }
        }
        Text(
            stringResource(if (ui.ghostMode) R.string.add_user_trade_optional_note else R.string.add_user_trade_required_note),
            fontSize = 12.sp, color = PPInk.Ink2, modifier = Modifier.testTag("$TAG.tradeNote"),
        )
    }
}

/** iOS `monthPill`: the short month in a pill, with [label] and the month read out (`accessibilityValue`). */
@Composable
private fun MonthPicker(month: Int, label: String, tag: String, onSelect: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val shown = shortMonth(month)
    val shape = RoundedCornerShape(50)
    Box {
        Box(
            Modifier.widthIn(min = 60.dp).heightIn(min = 48.dp).clip(shape).background(PPInk.Page).border(0.5.dp, PPInk.Line, shape)
                .clickable(role = Role.Button) { open = true }.semantics { contentDescription = label; stateDescription = shown }.padding(horizontal = 12.dp).testTag(tag),
            contentAlignment = Alignment.Center,
        ) { Text(shown, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = PPInk.Blue, modifier = Modifier.spokenByItsRow()) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            (1..12).forEach { m ->
                DropdownMenuItem(text = { Text(shortMonth(m)) }, onClick = { open = false; onSelect(m) }, modifier = Modifier.testTag("$tag.$m"))
            }
        }
    }
}
