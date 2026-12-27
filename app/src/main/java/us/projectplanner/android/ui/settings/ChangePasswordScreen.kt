package us.projectplanner.android.ui.settings

import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.components.spokenFor
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import us.projectplanner.android.R
import us.projectplanner.android.data.AuthRepository
import us.projectplanner.android.data.OwnAccountWriter
import us.projectplanner.android.data.PasswordChangeResult
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.passwordPolicyError
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.rememberTypedText
import us.projectplanner.android.ui.auth.SignedOutNotice
import us.projectplanner.android.ui.session.OneSignOut
import us.projectplanner.android.ui.session.SessionDataViewModel
import java.util.UUID
import javax.inject.Inject

/**
 * Sign-in & password (A21, iOS `ChangePasswordView`): the current password, a new one twice, and Save. The new
 * password's length rule is the rulebook's `passwordPolicyError` (iOS `CanonicalBusinessEngine.passwordPolicyError`);
 * Firebase checks the current one (`reauthenticate`) and sets the new one (`updatePassword`). Online only
 * (`account.password`): offline the Save bar shows the rulebook's `OFFLINE_ONLINE_ONLY_MESSAGE`.
 */
@HiltViewModel
class ChangePasswordViewModel @Inject constructor(
    private val auth: AuthRepository,
    private val gate: OfflineGate,
    private val connectivity: Connectivity,
    private val signedOutNotice: SignedOutNotice,
    private val oneSignOut: OneSignOut,
) : ViewModel() {
    private var session: Session? = null
    private var engine: RulebookEngine? = null

    private val formState = MutableStateFlow(PasswordForm())
    val form: StateFlow<PasswordForm> = formState.asStateFlow()

    private val blockedState = MutableStateFlow<String?>(null)

    /** The rulebook's online-only message while offline; null when Save may be used. */
    val blocked: StateFlow<String?> = blockedState.asStateFlow()

    private val closeState = MutableStateFlow(false)

    /** True two seconds after the password changed: the page closes (iOS `asyncAfter(.now() + 2) { dismiss() }`). */
    val close: StateFlow<Boolean> = closeState.asStateFlow()

    fun open(session: Session, shared: SessionDataViewModel) {
        if (this.session != null) return
        this.session = session
        val e = shared.engine
        engine = e
        viewModelScope.launch {
            connectivity.isOnline.collect { online ->
                blockedState.value = when (val g = gate.gate(OwnAccountWriter.PASSWORD_ACTION, online)) {
                    ActionGate.Enabled -> null
                    is ActionGate.Disabled -> g.message
                    ActionGate.RulesUnavailable -> if (online) null else e.offlineOnlineOnlyMessage()
                }
            }
        }
    }

    private var visit: String? = null

    /** Bumped by [discard]: a change that ends after it neither shows its note nor closes the page. */
    private var discards = 0

    /**
     * The page was entered for [visit] (a token the page keeps with `rememberSaveable`, forgotten when it closes). The
     * view model outlives the page, so a new visit starts with an empty form and [close] off, even when the last one
     * was left by system back or by a tab switch; rotation keeps the visit and what was typed.
     */
    fun enter(visit: String) {
        if (this.visit == visit) return
        if (this.visit != null) discard()
        this.visit = visit
    }

    /**
     * Leaving the page (Continue on "Unsaved changes", a clean Back, or the close after a change): the form goes back
     * to its first state, so typed passwords do not stay in memory, and [close] is reset so the page can open again.
     */
    fun discard() {
        discards++
        formState.value = PasswordForm()
        closeState.value = false
    }

    fun currentChanged(text: String) = formState.update { it.copy(current = text, problem = null, failure = null, changed = false) }

    fun newChanged(text: String) = formState.update { it.copy(new = text, problem = null, failure = null, changed = false) }

    fun confirmChanged(text: String) = formState.update { it.copy(confirm = text, problem = null, failure = null, changed = false) }

    fun save() {
        val s = session ?: return
        val e = engine ?: return
        if (blockedState.value != null) return
        // Read at the tap: somebody who leaves while the rules are asked is shown nothing more on their next visit.
        val generation = discards
        viewModelScope.launch { formState.saveOnce(policy = { e.passwordPolicyError(it, s.email) }) { send(e, it, generation) } }
    }

    private suspend fun send(engine: RulebookEngine, start: PasswordForm, generation: Int) {
        val result = auth.changePassword(start.current, start.new)
        // An expired session signs the person out, and the sign-in page says why (iOS `sessionExpiredMessage`). They did not
        // choose it, so their site audit drafts stay (iOS `signOutRemovingPushToken(reason: .sessionExpired)`).
        if (result is PasswordChangeResult.SessionExpired) {
            signedOutNotice.say(result.message)
            oneSignOut.finish(chosen = false)
        }
        // The person left while this was sending: the form is already empty, and nothing more is shown.
        if (generation != discards) return
        // iOS `ChangePasswordView`: `Feedback.saved(true)` / `saved(false)`.
        Feedback.saved(FeedbackOutcomes.password(result))
        when (result) {
            PasswordChangeResult.Changed -> {
                // The typed passwords are cleared at once; only "Password changed successfully" stays.
                formState.value = PasswordForm(changed = true)
                delay(CLOSE_AFTER_MS)
                if (generation == discards) closeState.value = true
            }
            PasswordChangeResult.Offline -> formState.update {
                it.copy(saving = false, failure = engine.offlineOnlineOnlyMessage())
            }
            is PasswordChangeResult.SessionExpired -> formState.update { it.copy(saving = false, failure = result.message) }
            is PasswordChangeResult.Failed -> formState.update { it.copy(saving = false, failure = result.message) }
        }
    }

    private companion object {
        const val CLOSE_AFTER_MS = 2_000L
    }
}

/** What the fields and Save call. No-ops by default (a page drawn for a test). */
data class PasswordActions(
    val onCurrent: (String) -> Unit = {},
    val onNew: (String) -> Unit = {},
    val onConfirm: (String) -> Unit = {},
    val onSave: () -> Unit = {},
)

@Composable
fun ChangePasswordScreen(session: Session, shared: SessionDataViewModel, viewModel: ChangePasswordViewModel, title: String, onBack: () -> Unit) {
    val visit = rememberSaveable { UUID.randomUUID().toString() }
    LaunchedEffect(visit) { viewModel.enter(visit) }
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val form by viewModel.form.collectAsStateWithLifecycle()
    val blocked by viewModel.blocked.collectAsStateWithLifecycle()
    val close by viewModel.close.collectAsStateWithLifecycle()
    // Every way out through the page empties the form and resets `close` (the view model outlives the page).
    val leave = {
        viewModel.discard()
        onBack()
    }
    LaunchedEffect(close) { if (close) leave() }
    ChangePasswordContent(
        title, form, blocked, leave,
        PasswordActions(viewModel::currentChanged, viewModel::newChanged, viewModel::confirmChanged, viewModel::save),
        stillUnsaved = { viewModel.form.value.dirty },
    )
}

/** iOS `ChangePasswordView` for one state (tests). */
@Composable
internal fun ChangePasswordContent(
    title: String,
    form: PasswordForm,
    blocked: String?,
    onBack: () -> Unit,
    actions: PasswordActions = PasswordActions(),
    stillUnsaved: () -> Boolean = { true },
) {
    val problem = when (val p = form.problem) {
        is PasswordProblem.Policy -> p.message
        PasswordProblem.Mismatch -> stringResource(R.string.password_mismatch)
        PasswordProblem.RulesUnavailable -> stringResource(R.string.engine_failed)
        null -> form.failure
    }
    // iOS `.settingsUnsavedLeave(isDirty:)`: Back asks first while any field is typed in.
    UnsavedLeaveGuard(dirty = form.dirty, onLeave = onBack, stillUnsaved = stillUnsaved) { back ->
        WithSaveBar(
            bar = { StickySaveBar(dirty = form.dirty, saving = form.saving, onSave = actions.onSave, tag = "changePassword.save", blockedMessage = blocked, said = problem?.let { text -> { SaveNoteLine(text, ok = false, tag = "changePassword.error", side = 0.dp) } }) },
        ) {
            // iOS `.navigationBarTitleDisplayMode(.inline)` on `.ppNavyNavigationBar()`.
            PPPage(plainBar = true, title = title, tag = "changePassword", onBack = back, inlineTitle = true) {
                item { GroupTitle(stringResource(R.string.password_section)) }
                item {
                    SettingsCard {
                        Text(
                            stringResource(R.string.password_intro),
                            style = MaterialTheme.typography.bodyMedium,
                            color = PPInk.Ink2,
                            modifier = Modifier.padding(start = SettingsCardInset, end = SettingsCardInset, top = 12.dp),
                        )
                        SecureRow(stringResource(R.string.password_current), stringResource(R.string.password_current_hint), form.current, !form.saving, "changePassword.current", actions.onCurrent)
                        CardDivider()
                        SecureRow(stringResource(R.string.password_new), stringResource(R.string.password_new_hint), form.new, !form.saving, "changePassword.new", actions.onNew)
                        CardDivider()
                        SecureRow(stringResource(R.string.password_confirm), stringResource(R.string.password_confirm_hint), form.confirm, !form.saving, "changePassword.confirm", actions.onConfirm)
                    }
                }
                if (form.changed) {
                    item { SaveNoteLine(stringResource(R.string.password_changed), ok = true, tag = "changePassword.changed") }
                }
            }
        }
    }
}

/**
 * iOS `labeledSecure`: a label above a password field with its placeholder, and `CustomSecureField`'s grey eye that
 * shows or hides what was typed (`eye.slash` while hidden, `eye` while shown; each field on its own).
 */
@Composable
internal fun SecureRow(label: String, placeholder: String, value: String, enabled: Boolean, tag: String, onChange: (String) -> Unit) {
    var shown by rememberSaveable(tag) { mutableStateOf(false) }
    val typed = rememberTypedText(value)
    Column(Modifier.fillMaxWidth().padding(horizontal = SettingsCardInset, vertical = 10.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                if (typed.text.isEmpty()) {
                    Text(placeholder, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
                }
                BasicTextField(
                    value = typed.text,
                    onValueChange = {
                        typed.type(it)
                        onChange(it)
                    },
                    enabled = enabled,
                    singleLine = true,
                    visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = PPInk.Ink),
                    // The field's own cursor is black, so it could not be seen on a dark card.
                    cursorBrush = SolidColor(PPInk.Blue),
                    modifier = Modifier.fillMaxWidth().spokenField(label, if (shown) typed.text else "").testTag(tag),
                )
            }
            Box(
                Modifier
                    .size(36.dp)
                    .clickable(role = Role.Button) { shown = !shown }
                    .testTag("$tag.eye"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (shown) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                    contentDescription = spokenFor(stringResource(if (shown) R.string.hide_password else R.string.show_password), label),
                    tint = PPInk.Ink3,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
