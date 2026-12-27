package us.projectplanner.android.ui.settings

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import us.projectplanner.android.data.OrganizationData
import us.projectplanner.android.data.PlannedRows
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.AccountDeleter
import us.projectplanner.android.data.AccountDeletionRunner
import us.projectplanner.android.data.AccountHandingOver
import us.projectplanner.android.data.DeletionOutcome
import us.projectplanner.android.data.DeletionStart
import us.projectplanner.android.data.EditUserData
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.SuperAdminSuccessor
import us.projectplanner.android.data.UserEditSave
import us.projectplanner.android.data.UserEditor
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.di.ForPages
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.ui.components.LoadingRow
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.barButtonFontSize
import us.projectplanner.android.ui.components.rememberTypedText
import us.projectplanner.android.ui.people.SuperAdminChoosing
import us.projectplanner.android.ui.people.SuperAdminDialogs
import us.projectplanner.android.ui.people.peopleData
import us.projectplanner.android.ui.session.SessionDataViewModel
import java.util.UUID
import javax.inject.Inject

/**
 * The company's people and its document once both are known. Whoever is at home in another company is read after the first
 * list: "the company goes with the account" must not be said while somebody is still to be named, so they are waited for, for
 * [waitMs] at most.
 */
internal suspend fun Flow<Pair<Live, PlannedRows>>.whoIsHere(waitMs: Long): Pair<Live, PlannedRows> {
    val known = filter { (people, company) ->
        val peopleKnown = people is Live.RulesUnavailable || (people is Live.Rows && (!people.fromCache || people.failedSources > 0))
        peopleKnown && (company.documents.isNotEmpty() || !company.fromCache || company.failedSources > 0)
    }
    return withTimeoutOrNull(waitMs) { known.first { (people, _) -> people !is Live.Rows || !people.moreToCome } } ?: known.first()
}

/**
 * Delete my account (A22, iOS `DeleteMyAccountView`), from Settings and from the gates (iOS `GateAccountActions`).
 * What the page offers is the rulebook's `accountDeletionPath` for the open organisation (`AccountDeleter.start`); a
 * press goes through `AccountDeleter.delete` (rulebook checks, Firebase reauthentication, web `POST
 * /api/account/delete`). Online only: `account.delete` is not in the rulebook's offline table, so `offlineAvailability`
 * answers online only and the page shows `OFFLINE_ONLINE_ONLY_MESSAGE`. The press is sent by the app-wide
 * [AccountDeletionRunner]: one at a time, shown as "Deleting…" on every visit until it answers, and after the server
 * deletes the login this phone's queue is cleared and the person is signed out (iOS `finishDeletedLogin`) even if the
 * page has gone.
 *
 * A Super Admin of a company with other people chooses the next one here ([DeleteHandoverController]; web's dialog), and the
 * Delete button comes only once the server says it was passed on. A gate has no roster, so there the sentence stands alone.
 */
@HiltViewModel
class DeleteMyAccountViewModel @Inject constructor(
    private val deleter: AccountDeleter,
    private val runner: AccountDeletionRunner,
    private val gate: OfflineGate,
    private val connectivity: Connectivity,
    @param:ForPages private val engine: RulebookEngine,
    private val handingOver: AccountHandingOver,
    private val config: PlatformConfigRepository,
    private val editor: UserEditor,
) : ViewModel() {
    private val formState = MutableStateFlow(DeleteAccountForm())

    /** Choosing the next Super Admin; null at a gate, which has no roster. */
    private var handover: DeleteHandoverController? = null
    private val passing = MutableStateFlow(PassingOn())

    /** The page; "Deleting…" whenever a press is being sent, from this visit or an earlier one. */
    val form: StateFlow<DeleteAccountForm> = combine(formState, runner.deleting, passing) { f, sending, on -> f.copy(deleting = sending, passing = on) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, formState.value.copy(deleting = runner.deleting.value))

    private val blockedState = MutableStateFlow<String?>(null)

    /** The rulebook's online-only message while offline; null when the button may be used. */
    val blocked: StateFlow<String?> = blockedState.asStateFlow()

    private var uid: String? = null
    private var organizationId: String? = null

    /** What the rulebook said before anything was typed; kept so a new visit starts from it. */
    private var start: DeletionStart? = null
    private var startJob: Job? = null
    private var visit: String? = null
    private var discards = 0

    /**
     * From Settings: asks `accountDeletionPath` once the organisation's users and its document have answered from the
     * server (or failed and are retrying), as iOS asks once with what its stores hold.
     */
    fun openForSession(session: Session, shared: SessionDataViewModel) {
        if (uid != null) return
        uid = session.uid
        watchOffline()
        val org = shared.organization(session)
        handover = DeleteHandoverController(
            viewModelScope, passing,
            // Everyone who is on the roster, those at home in another company too, before anybody is left out of it.
            passOn = { next ->
                handingOver.handOver(session, org.storedPeople(), next.id, makeAdmin = if (next.makeAdmin) ({ makeAdministrator(session, shared, org, next.id) }) else null)
            },
            check = { handingOver.check(session, org.storedPeople()) },
        ) { answer ->
            start = answer
            formState.update { it.withStart(answer) }
        }
        organizationId = session.organizationId
        formState.update { it.copy(organizationId = session.organizationId) }
        startJob = viewModelScope.launch {
            flow { emit(startOf(session, shared, org)) }
                // "Couldn't load the rules — try again" has its Try again: the same question once more.
                .startedAgain(shared.listener.retryAsks) { it == DeletionStart.RulesUnavailable }
                .collect { answer ->
                    start = answer
                    formState.update { it.withStart(answer) }
                }
        }
    }

    private suspend fun OrganizationData.storedPeople(): List<JsonObject> =
        (withTimeoutOrNull(WHOLE_ROSTER_WAIT_MILLIS) { storedRoster.first { it.whole } } ?: storedRoster.first()).people()

    private suspend fun makeAdministrator(session: Session, shared: SessionDataViewModel, org: OrganizationData, id: String): UserEditSave {
        val data = EditUserData(shared.engine, shared.listener, session, peopleData(session, shared, config, this), org)
        return makeAdministrator(session, data.state(id, payHistory = false), editor)
    }

    private suspend fun startOf(session: Session, shared: SessionDataViewModel, org: OrganizationData): DeletionStart {
        val (users, orgRows) = combine(org.users, shared.listener.listenOrganization(session.organizationId)) { u, o -> u to o }.whoIsHere(WHOLE_ROSTER_WAIT_MILLIS)
        return if (users !is Live.Rows) {
            DeletionStart.RulesUnavailable
        } else {
            deleter.start(
                uid = session.uid,
                viewer = session.user,
                viewerDocument = session.userDocument,
                roster = users.items,
                organizationId = session.organizationId,
                organizationName = session.organizationName,
                organization = orgRows.documents.firstOrNull()?.data,
            )
        }
    }

    /**
     * From a gate (deactivated, lapsed, no organisation, company refused, terms): no roster is loaded there, so nothing is
     * asked before the press; the server decides and its answers (hand over, company names) shape the page, as iOS
     * when it has no organisation loaded.
     */
    fun openForGate(userId: String) {
        if (uid != null) return
        uid = userId
        watchOffline()
        start = DeletionStart.Delete
        formState.update { it.withStart(DeletionStart.Delete) }
    }

    private fun watchOffline() {
        viewModelScope.launch {
            connectivity.isOnline.collect { online ->
                blockedState.value = when (val g = gate.gate(AccountDeleter.ACTION, online)) {
                    ActionGate.Enabled -> null
                    is ActionGate.Disabled -> g.message
                    ActionGate.RulesUnavailable -> if (online) null else engine.offlineOnlineOnlyMessage()
                }
            }
        }
    }

    /** As Change password: a new visit starts with an empty form; rotation keeps the visit and what was typed. */
    fun enter(visit: String) {
        if (this.visit == visit) return
        if (this.visit != null) discard()
        this.visit = visit
    }

    /**
     * Leaving the page: typed passwords and names do not stay in memory. A delete already sent still finishes, and the
     * page stays on "Deleting…" until it answers ([AccountDeletionRunner.deleting]), so it cannot be sent twice.
     */
    fun discard() {
        discards++
        handover?.leave()
        val known = start
        formState.value = DeleteAccountForm(organizationId).let { if (known == null) it else it.withStart(known) }
    }

    fun confirmationChanged(text: String) = formState.update { it.copy(confirmation = text) }

    fun passwordChanged(text: String) = formState.update { it.copy(password = text) }

    fun companyNameChanged(orgId: String, text: String) = formState.update { it.copy(typedNames = it.typedNames + (orgId to text)) }

    fun delete() {
        val id = uid ?: return
        val pressed = form.value
        if (!pressed.canPress || blockedState.value != null) return
        val generation = discards
        handover?.pressed()
        val sent = runner.send(id, pressed.confirmation, pressed.password, pressed.companies, pressed.typedNames) { outcome ->
            // iOS `Feedback.saved(refusal: result.failureMessage)`.
            Feedback.saved(FeedbackOutcomes.accountDeletion(outcome))
            // Deleted: the runner has already cleared the queue and signed out; the page is about to go.
            if (outcome == DeletionOutcome.Deleted) formState.value = DeleteAccountForm(organizationId)
            // A visit left since the press does not get the answer (its fields were cleared).
            else if (generation == discards) {
                formState.update { it.after(outcome) }
                // The server names this company after all: who may take over is looked up. Another one is handed over from there.
                if (outcome is DeletionOutcome.Handover && formState.value.isOpen(outcome)) handover?.lookUpChoices()
            }
        }
        if (sent) formState.update { it.copy(message = null, pressRulesUnavailable = false) }
    }

    /** "Change Super Admin" on this page. */
    val superAdmin: SuperAdminChoosing = object : SuperAdminChoosing {
        override fun openSuperAdminPicker() { if (form.value.offersSuperAdmin && blockedState.value == null) handover?.openSuperAdminPicker() }
        override fun closeSuperAdminPicker() { handover?.closeSuperAdminPicker() }
        override fun pickSuperAdmin(successor: SuperAdminSuccessor) { handover?.pickSuperAdmin(successor) }
        override fun cancelSuperAdminChange() { handover?.cancelSuperAdminChange() }
        override fun changeSuperAdmin() { if (form.value.offersSuperAdmin && blockedState.value == null) handover?.changeSuperAdmin() }
    }

    fun checkHandoverAgain() {
        if (blockedState.value == null) handover?.checkAgain()
    }

    private companion object {
        const val WHOLE_ROSTER_WAIT_MILLIS = 8_000L
    }
}

/** What the fields and the button call. No-ops by default (a page drawn for a test). */
data class DeleteAccountActions(
    val onConfirmation: (String) -> Unit = {},
    val onPassword: (String) -> Unit = {},
    val onCompanyName: (String, String) -> Unit = { _, _ -> },
    val onDelete: () -> Unit = {},
    val superAdmin: SuperAdminChoosing = object : SuperAdminChoosing {},
    /** Looks up again whether Super Admin was passed on. */
    val onCheckHandover: () -> Unit = {},
)

/** Settings › Personal › Delete my account (iOS `NavigationLink { DeleteMyAccountView() }`). */
@Composable
fun DeleteMyAccountScreen(session: Session, shared: SessionDataViewModel, viewModel: DeleteMyAccountViewModel, onBack: () -> Unit) {
    LaunchedEffect(session) { viewModel.openForSession(session, shared) }
    DeleteMyAccountPage(viewModel, onBack)
}

/**
 * A gate's Delete my account (iOS `GateAccountActions` sheet): "Close" in the bar (`.cancellationAction`,
 * `{idPrefix}.closeDelete`) in place of the back chevron, as the gates' Switch organisation page; the phone's Back
 * closes it too.
 */
@Composable
fun GateDeleteMyAccountScreen(uid: String, viewModel: DeleteMyAccountViewModel, onClose: () -> Unit) {
    LaunchedEffect(uid) { viewModel.openForGate(uid) }
    DeleteMyAccountPage(viewModel, onClose, closeButton = true)
}

@Composable
private fun DeleteMyAccountPage(viewModel: DeleteMyAccountViewModel, onBack: () -> Unit, closeButton: Boolean = false) {
    val visit = rememberSaveable { UUID.randomUUID().toString() }
    LaunchedEffect(visit) { viewModel.enter(visit) }
    val form by viewModel.form.collectAsStateWithLifecycle()
    val blocked by viewModel.blocked.collectAsStateWithLifecycle()
    DeleteMyAccountContent(
        form, blocked,
        onBack = {
            viewModel.discard()
            onBack()
        },
        actions = DeleteAccountActions(viewModel::confirmationChanged, viewModel::passwordChanged, viewModel::companyNameChanged, viewModel::delete, viewModel.superAdmin, viewModel::checkHandoverAgain),
        closeButton = closeButton,
    )
}

/** iOS `DeleteMyAccountView` for one state (tests). */
@Composable
internal fun DeleteMyAccountContent(
    form: DeleteAccountForm,
    blocked: String?,
    onBack: () -> Unit,
    actions: DeleteAccountActions = DeleteAccountActions(),
    /** True on a gate (iOS's sheet): [onBack] is the bar's "Close" (`deleteMyAccount.close`), with no back chevron. */
    closeButton: Boolean = false,
) {
    // A gate draws this page outside `PageHost`, which makes the keyboard's room for every page over the tabs. Under it the
    // room is already taken, so it is never counted twice.
    Box(Modifier.imePadding(), propagateMinConstraints = true) { DeleteMyAccountList(form, blocked, onBack, actions, closeButton) }
    if (form.offersSuperAdmin) {
        SuperAdminDialogs(form.superAdmin, form.passing.picking, form.passing.next, enabled = blocked == null && !form.passing.busy, actions.superAdmin, "deleteMyAccount")
    }
}

@Composable
private fun DeleteMyAccountList(
    form: DeleteAccountForm,
    blocked: String?,
    onBack: () -> Unit,
    actions: DeleteAccountActions,
    closeButton: Boolean,
) {
    val editable = !form.deleting
    // iOS `.navigationBarTitleDisplayMode(.inline)` on `.ppNavyNavigationBar()`.
    PPPage(
        plainBar = true,
        title = stringResource(R.string.delete_account_title),
        tag = "deleteMyAccount",
        onBack = onBack.takeUnless { closeButton },
        inlineTitle = true,
        // iOS `ToolbarItem(placement: .cancellationAction)`: "Close" at the start of the bar, the title centred.
        leading = if (!closeButton) null else ({
            TextButton(onClick = onBack, modifier = Modifier.testTag("deleteMyAccount.close")) {
                // 17, growing with the text size up to 1.3× ([barButtonFontSize]), so "Close" never crowds the title.
                Text(stringResource(R.string.close), color = Color.White, fontSize = barButtonFontSize(), maxLines = 1)
            }
        }),
    ) {
        item {
            SettingsCard(Modifier.padding(top = 8.dp), tag = "deleteMyAccount.consequences") {
                Column(Modifier.padding(horizontal = SettingsCardInset, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    listOf(R.string.delete_account_consequence_1, R.string.delete_account_consequence_2, R.string.delete_account_consequence_3)
                        .forEach { Text(stringResource(it), style = SettingsText.Subheadline, color = PPInk.Ink) }
                }
            }
        }
        // Offline the answer cannot come before the signal does: the online-only line stands alone, not beside a spinner without end.
        if (form.loading && blocked == null) item { LoadingRow("deleteMyAccount") }
        if (form.rulesUnavailable) item {
            RulesUnavailableRow("deleteMyAccount", modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = PPInk.RedText, style = SettingsText.Subheadline)
        }
        form.handover?.let { text -> item { RedLine(text, "deleteMyAccount.handoverRequired") } }
        handoverRows(form, enabled = blocked == null, actions)
        if (form.companies.isNotEmpty()) {
            form.companyMessage?.let { text ->
                item {
                    Text(
                        text,
                        style = SettingsText.Subheadline,
                        color = PPInk.Ink,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("deleteMyAccount.deleteWithCompany"),
                    )
                }
            }
            item {
                SettingsCard {
                    form.companies.forEachIndexed { index, company ->
                        if (index > 0) CardDivider()
                        PlainRow(
                            label = stringResource(R.string.delete_account_type_company, company.orgName),
                            placeholder = company.orgName,
                            value = form.typedNames[company.orgId].orEmpty(),
                            enabled = editable,
                            capitalise = false,
                            tag = "deleteMyAccount.companyName.${company.orgId}",
                        ) { actions.onCompanyName(company.orgId, it) }
                    }
                }
            }
        }
        item {
            SettingsCard(Modifier.padding(top = 4.dp)) {
                PlainRow(
                    label = stringResource(R.string.delete_account_type_delete),
                    placeholder = stringResource(R.string.delete_account_type_delete_hint),
                    value = form.confirmation,
                    enabled = editable,
                    capitalise = true,
                    tag = "deleteMyAccount.confirmation",
                    onChange = actions.onConfirmation,
                )
                CardDivider()
                SecureRow(
                    stringResource(R.string.delete_account_password), stringResource(R.string.delete_account_password),
                    form.password, editable, "deleteMyAccount.password", actions.onPassword,
                )
            }
        }
        form.message?.let { text -> item { RedLine(text, "deleteMyAccount.message") } }
        if (form.pressRulesUnavailable) item { RedLine(stringResource(R.string.engine_failed), "deleteMyAccount.pressRulesUnavailable") }
        blocked?.let { text ->
            item {
                Text(
                    text,
                    style = SettingsText.Footnote,
                    color = PPInk.Ink2,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("deleteMyAccount.offline"),
                )
            }
        }
        if (form.showsDelete && !form.rulesUnavailable) {
            item { DeleteButton(form.deleting, enabled = form.canPress && blocked == null, onClick = actions.onDelete) }
        }
    }
}

/** A sentence in red that comes up by itself; TalkBack says it then. */
@Composable
internal fun RedLine(text: String, tag: String) {
    Text(
        text,
        style = SettingsText.Subheadline,
        color = PPInk.RedText,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).spokenWhenItAppears().testTag(tag),
    )
}

/** iOS: full width, 52 tall, white semibold on red, radius 16; a white spinner and "Deleting…" while it sends. */
@Composable
private fun DeleteButton(deleting: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .padding(horizontal = 16.dp)
            .padding(top = 16.dp)
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (enabled || deleting) PPInk.RedFill else PPInk.RedFill.copy(alpha = 0.45f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .testTag("deleteMyAccount.submit"),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (deleting) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
            Text(
                stringResource(if (deleting) R.string.delete_account_deleting else R.string.delete_account_button),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
            )
        }
    }
}

/** iOS `labeledField` with a plain text field (no autocorrect; DELETE in capitals). */
@Composable
private fun PlainRow(
    label: String,
    placeholder: String,
    value: String,
    enabled: Boolean,
    capitalise: Boolean,
    tag: String,
    onChange: (String) -> Unit,
) {
    val typed = rememberTypedText(value)
    Column(Modifier.fillMaxWidth().padding(horizontal = SettingsCardInset, vertical = 10.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink)
        // iOS `RoundedBorderTextFieldStyle`: a thin line around the field, corners 5.
        Box(Modifier.fillMaxWidth().padding(top = 6.dp).border(1.dp, PPInk.Line, RoundedCornerShape(5.dp)).padding(horizontal = 7.dp, vertical = 6.dp)) {
            if (typed.text.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
            BasicTextField(
                value = typed.text,
                onValueChange = {
                    typed.type(it)
                    onChange(it)
                },
                enabled = enabled,
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = if (capitalise) KeyboardCapitalization.Characters else KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                ),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = PPInk.Ink),
                // The field's own cursor is black, so it could not be seen on a dark card.
                cursorBrush = SolidColor(PPInk.Blue),
                modifier = Modifier.fillMaxWidth().spokenField(label, typed.text).testTag(tag),
            )
        }
    }
}
