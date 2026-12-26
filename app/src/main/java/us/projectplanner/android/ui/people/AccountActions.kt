package us.projectplanner.android.ui.people

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.MarkEmailUnread
import androidx.compose.material.icons.rounded.WorkspacePremium
import us.projectplanner.android.data.SignUpPerson
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.R
import us.projectplanner.android.data.AppAccessGiving
import us.projectplanner.android.data.AppAccessResult
import us.projectplanner.android.data.AuthResult
import us.projectplanner.android.data.EditUserState
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SignUpEmailResending
import us.projectplanner.android.data.SignUpEmailResult
import us.projectplanner.android.data.SuperAdminChange
import us.projectplanner.android.data.SuperAdminSuccessor
import us.projectplanner.android.data.SuperAdminTransferResult
import us.projectplanner.android.data.SuperAdminTransferring
import us.projectplanner.android.data.UnsentInvite
import us.projectplanner.android.rulebook.GhostUpgradeWords
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canUpgradeGhost
import us.projectplanner.android.rulebook.ghostUpgradeWords
import us.projectplanner.android.rulebook.superAdminChangedText
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.rememberTypedText
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.feedback.Feedback

/** The "Give app access" box: the email as typed and why it was refused. */
data class AppAccessForm(val email: String, val error: String? = null)

/** The title of "Resend sign-up email": iOS says it of a manager or an operative, "Resend verification email" of an administrator. */
enum class SignUpEmailRow { SIGN_UP, VERIFICATION }

/** Edit user's account actions that change nothing on the page itself (iOS `actionsChromeSection`). */
data class AccountActionsUi(
    /** "Send password reset": somebody with a login who has set a password, to whoever may edit them. */
    val passwordReset: Boolean = false,
    /** "Give app access" (`canUpgradeGhost`) with its words; null: not offered. */
    val appAccess: GhostUpgradeWords? = null,
    /** "Annual leave report": an admin, about a manager or an operative. */
    val leaveReport: Boolean = false,
    val online: Boolean = true,
    val busy: Boolean = false,
    /** What the last action came to. */
    val note: String? = null,
    val form: AppAccessForm? = null,
    /** The set-up email that did not go: "Send the email again". */
    val unsent: UnsentInvite? = null,
    /** "Change Super Admin" with who may take over; null: not offered. */
    val superAdmin: SuperAdminChange? = null,
    /** The list of who may take over is open. */
    val pickingSuperAdmin: Boolean = false,
    /** Who was picked: "Change Super Admin?" is asked about them. */
    val nextSuperAdmin: SuperAdminSuccessor? = null,
    /** Super Admin was passed on: the page closes, as the iPhone's (`dismiss()`). */
    val passedOn: Boolean = false,
    /** "Resend sign-up email": somebody with a login who has not set a password, to whoever may edit them; null: not offered. */
    val signUpEmail: SignUpEmailRow? = null,
) {
    val any: Boolean get() = passwordReset || signUpEmail != null || appAccess != null || leaveReport || superAdmin != null || note != null
}

/** "Change Super Admin": the list of who may take over, and the question ([SuperAdminDialogs]). */
interface SuperAdminChoosing {
    fun openSuperAdminPicker() = Unit
    fun closeSuperAdminPicker() = Unit
    fun pickSuperAdmin(successor: SuperAdminSuccessor) = Unit
    fun cancelSuperAdminChange() = Unit
    fun changeSuperAdmin() = Unit
}

interface AccountActions : SuperAdminChoosing {
    fun sendPasswordReset() = Unit
    fun resendSignUpEmail() = Unit
    fun openAppAccess() = Unit
    fun typeAppAccessEmail(email: String) = Unit
    fun closeAppAccess() = Unit
    fun giveAppAccess() = Unit
    fun sendSetupEmailAgain() = Unit
}

object NoAccountActions : AccountActions

/** Words of the account actions, as the iPhone's. */
interface AccountActionWords {
    fun resetSent(email: String): String
    fun resetNotSent(why: String): String
    fun signUpSent(email: String, row: SignUpEmailRow): String
    fun signUpNotSent(why: String): String
    val signUpUnconfirmed: String
    fun invited(email: String): String
    fun emailNotSent(why: String): String
    fun superAdminNotPassedOn(why: String): String
    val superAdminUnconfirmed: String
    val onlyTheSuperAdmin: String
    val chooseAnAdministrator: String
    val superAdminRefused: String
    val rules: String
}

internal class ResourceAccountActionWords(private val resources: android.content.res.Resources) : AccountActionWords {
    override fun resetSent(email: String) = resources.getString(R.string.account_actions_reset_sent, email)
    override fun resetNotSent(why: String) = resources.getString(R.string.account_actions_reset_not_sent, why)
    override fun signUpSent(email: String, row: SignUpEmailRow) =
        resources.getString(if (row == SignUpEmailRow.SIGN_UP) R.string.manage_users_sign_up_sent else R.string.account_actions_sign_up_admin_sent, email)
    override fun signUpNotSent(why: String) = resources.getString(R.string.account_actions_sign_up_not_sent, why)
    override val signUpUnconfirmed get() = resources.getString(R.string.account_actions_sign_up_unconfirmed)
    override fun invited(email: String) = resources.getString(R.string.account_actions_invited, email)
    override fun emailNotSent(why: String) = resources.getString(R.string.account_actions_email_not_sent, why)
    override fun superAdminNotPassedOn(why: String) = resources.getString(R.string.super_admin_not_passed_on, why)
    override val superAdminUnconfirmed get() = resources.getString(R.string.super_admin_unconfirmed)
    override val onlyTheSuperAdmin get() = resources.getString(R.string.super_admin_only)
    override val chooseAnAdministrator get() = resources.getString(R.string.super_admin_choose_administrator)
    override val superAdminRefused get() = resources.getString(R.string.super_admin_refused)
    override val rules get() = resources.getString(R.string.engine_failed)
}

/**
 * Send password reset or Resend sign-up email, Change Super Admin, Give app access and the way to the Annual leave report on Edit user (iOS
 * `EditUserView` `actionsChromeSection`). Who sees each comes from the page's own rulebook answers: `editUserAccess(...).canEdit`,
 * `parseUserDocument`'s `ghost` and `passwordSet`, `permissionLevelOf`, `canUpgradeGhost`, and [EditUserState.Ready.superAdminChange].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AccountActionsController(
    private val scope: CoroutineScope,
    private val session: Session,
    private val engine: RulebookEngine,
    states: Flow<EditUserState>,
    private val giving: AppAccessGiving,
    /** The app's own reset email to the person with this id, through the website (`StaffPasswordResetSender`). */
    private val reset: suspend (userId: String) -> AuthResult,
    online: Flow<Boolean>,
    private val words: AccountActionWords,
    /** As [EditUserController]'s: until the page closes. An email being sent runs in [scope]. */
    sharing: SharingStarted = SharingStarted.Eagerly,
    private val superAdmins: SuperAdminTransferring? = null,
    /** Whether the page is still open; once it has closed, an invitation or an email that did not go is [late]'s to tell. */
    private val pageOpen: () -> Boolean = { true },
    /**
     * Whose invitation, why it or its set-up email did not go, and the invitation when only its email did not; or whose
     * password reset email did not go, and why ([LateInvitations]).
     */
    private val late: (person: String, why: String, unsent: UnsentInvite?, passwordReset: Boolean) -> Unit = { _, _, _, _ -> },
    /** The open invitation once more (P694); the iPhone writes a new one each time. */
    private val signUp: SignUpEmailResending? = null,
) : AccountActions {
    private data class Shown(
        val passwordReset: Boolean, val appAccess: GhostUpgradeWords?, val leaveReport: Boolean,
        val superAdmin: SuperAdminChange? = null, val signUpEmail: SignUpEmailRow? = null,
    )
    private data class Chrome(
        val busy: Boolean = false,
        val note: String? = null,
        val form: AppAccessForm? = null,
        val unsent: UnsentInvite? = null,
        val pickingSuperAdmin: Boolean = false,
        val nextSuperAdmin: SuperAdminSuccessor? = null,
        val passedOn: Boolean = false,
    )

    private val chrome = MutableStateFlow(Chrome())
    private val loaded = MutableStateFlow<EditUserState.Ready?>(null)

    private val shown: Flow<Shown> = states.mapLatest { state ->
        val ready = state as? EditUserState.Ready
        loaded.value = ready
        if (ready == null) Shown(false, null, false) else {
            val viewer = JsonObject(session.userDocument + ("id" to JsonPrimitive(session.uid)))
            // iOS `canShowCredentialActions`: one row or the other, by whether they have set a password.
            val credentials = ready.canEdit && !ready.ghost && !ready.person.text("email").isNullOrBlank()
            val signedUp = ready.person.isTrue("passwordSet")
            Shown(
                passwordReset = credentials && signedUp,
                appAccess = if (ready.ghost && engine.canUpgradeGhost(viewer, ready.stored) == true) engine.ghostUpgradeWords() else null,
                leaveReport = ready.viewerIsAdmin && !ready.superAdmin && ready.level != ADMIN_LEVEL,
                superAdmin = ready.superAdminChange.takeIf { superAdmins != null },
                signUpEmail = when {
                    signUp == null || !credentials || signedUp -> null
                    ready.superAdmin || ready.level == ADMIN_LEVEL -> SignUpEmailRow.VERIFICATION
                    else -> SignUpEmailRow.SIGN_UP
                },
            )
        }
    }.distinctUntilChanged()

    val ui: StateFlow<AccountActionsUi> = combine(shown, chrome, online) { s, c, connected ->
        AccountActionsUi(s.passwordReset, s.appAccess, s.leaveReport, connected, c.busy, c.note, c.form, c.unsent, s.superAdmin, c.pickingSuperAdmin, c.nextSuperAdmin, c.passedOn, s.signUpEmail)
    }.stateIn(scope, sharing, AccountActionsUi())

    private val offlineWords get() = loaded.value?.onlineOnlyMessage ?: words.rules

    override fun sendPasswordReset() {
        val page = loaded.value ?: return
        val id = page.person.text("id") ?: return
        val email = page.person.text("email")?.trim()?.ifEmpty { null } ?: return
        if (!ui.value.passwordReset) return
        once {
            // Once started it finishes, as the iPhone's; the page left meanwhile, a failure is told over the page the person is on.
            val problem = withContext(NonCancellable) { resetProblem(reset(id)).also { why -> tellIfLeft(page, why, null, passwordReset = true) } }
            Feedback.saved(problem == null)
            it.copy(note = problem ?: words.resetSent(email), unsent = null)
        }
    }

    /** Why the password reset email did not go; null when it did. */
    private fun resetProblem(result: AuthResult): String? = when (result) {
        AuthResult.Done -> null
        AuthResult.Offline -> offlineWords
        is AuthResult.Failed -> if (result.unconfirmed) result.message else words.resetNotSent(result.message)
    }

    override fun resendSignUpEmail() {
        val page = loaded.value ?: return
        val id = page.person.text("id") ?: return
        val email = page.person.text("email")?.trim()?.ifEmpty { null } ?: return
        val resending = signUp ?: return
        val row = ui.value.signUpEmail ?: return
        once {
            // Asked again meanwhile, from here opened anew or from Manage users: the answer is told there.
            var passedOn = false
            // Once started it finishes, as the iPhone's; the page left meanwhile, a failure is told over the page the person is on.
            val problem = withContext(NonCancellable) {
                signUpProblem(resending.resendSignUpEmail(session, SignUpPerson(id, email)) { passedOn = true }).also { why -> if (!passedOn) tellIfLeft(page, why, null) }
            }
            Feedback.saved(problem == null)
            it.copy(note = problem ?: words.signUpSent(email, row), unsent = null)
        }
    }

    /** Why the sign-up email did not go; null when it did. */
    private fun signUpProblem(result: SignUpEmailResult): String? = when (result) {
        SignUpEmailResult.Sent -> null
        SignUpEmailResult.Offline -> offlineWords
        SignUpEmailResult.RulesUnavailable -> words.rules
        is SignUpEmailResult.NoInvitation -> result.message
        is SignUpEmailResult.NotSent -> words.signUpNotSent(result.why)
        SignUpEmailResult.Unconfirmed -> words.signUpUnconfirmed
    }

    override fun openAppAccess() {
        // One being sent may still be on its way behind a closed box: a second one waits for its answer.
        if (ui.value.appAccess == null || chrome.value.busy) return
        // iOS pre-fills the address kept from when the person was turned into a ghost.
        chrome.update { it.copy(form = AppAccessForm(loaded.value?.stored?.text("inviteEmailHint").orEmpty()), note = null) }
    }

    override fun typeAppAccessEmail(email: String) = chrome.update { it.copy(form = it.form?.copy(email = email)) }

    /**
     * Cancel and back: closes the box, also while the invitation is on its way, which carries on (iOS's Cancel is never
     * greyed out). What came of it is then the note on the page, as long as the page stays open. Left meanwhile, a failure
     * is told over the page the person is on ([late]): Edit user opened again is a new page, without this one's note.
     */
    override fun closeAppAccess() = chrome.update { it.copy(form = null) }

    override fun giveAppAccess() {
        val page = loaded.value ?: return
        val form = chrome.value.form ?: return
        once {
            // Asked again from this person's page opened anew: the answer is told there, or by it once it is left too.
            var passedOn = false
            // Once started it finishes, its set-up email too, even if the box and the page close (Cancel, then Back) meanwhile.
            val result = withContext(NonCancellable) {
                giving.giveAppAccess(session, page.stored, form.email.trim()) { passedOn = true }
                    .also { if (!passedOn) tellIfLeft(page, problem(it), (it as? AppAccessResult.Given)?.invite) }
            }
            val problem = problem(result)
            // The box closes by itself once the phone's own copy says they are invited, before the server has answered.
            val boxOpen = chrome.value.form != null && ui.value.appAccess != null
            // iOS `Feedback.saved(refusal:)`: an email that did not go is not a success, though the invitation exists.
            Feedback.saved(problem == null)
            when {
                // The invitation exists even when its email did not go: the box closes and the note says to send it again.
                result is AppAccessResult.Given -> it.copy(form = null, unsent = result.invite.takeIf { problem != null }, note = problem ?: words.invited(result.email))
                boxOpen -> it.copy(form = form.copy(error = problem))
                else -> it.copy(form = null, note = problem, unsent = null)
            }
        }
    }

    /** Why the invitation, or its set-up email, did not go; null when both did. */
    private fun problem(result: AppAccessResult): String? = when (result) {
        is AppAccessResult.Given -> result.emailProblem?.let(words::emailNotSent)
        is AppAccessResult.Refused -> result.message
        AppAccessResult.Offline -> offlineWords
        AppAccessResult.RulesUnavailable -> words.rules
    }

    /** [invite]: the invitation, when it was written and only its set-up email can have failed. */
    private fun tellIfLeft(page: EditUserState.Ready, problem: String?, invite: UnsentInvite?, passwordReset: Boolean = false) {
        if (problem != null && !(scope.isActive && pageOpen())) late(nameOf(page.person), problem, invite, passwordReset)
    }

    override fun sendSetupEmailAgain() {
        val unsent = chrome.value.unsent ?: return
        val page = loaded.value ?: return
        once {
            val problem = withContext(NonCancellable) { giving.resendSetupEmail(unsent)?.let(words::emailNotSent).also { tellIfLeft(page, it, unsent) } }
            it.copy(note = problem ?: words.invited(unsent.email), unsent = unsent.takeIf { problem != null })
        }
    }

    override fun openSuperAdminPicker() {
        if (ui.value.superAdmin == null || chrome.value.busy) return
        chrome.update { it.copy(pickingSuperAdmin = true, nextSuperAdmin = null, note = null) }
    }

    override fun closeSuperAdminPicker() = chrome.update { it.copy(pickingSuperAdmin = false) }

    /** The list closes and "Change Super Admin?" is asked, as the iPhone's sheet and alert. */
    override fun pickSuperAdmin(successor: SuperAdminSuccessor) = chrome.update { it.copy(pickingSuperAdmin = false, nextSuperAdmin = successor) }

    override fun cancelSuperAdminChange() = chrome.update { it.copy(nextSuperAdmin = null) }

    /** iOS `transferSuperAdmin(to:)`: the note under the row, and the page closes once it is done. */
    override fun changeSuperAdmin() {
        val page = loaded.value ?: return
        val next = chrome.value.nextSuperAdmin ?: return
        val passing = superAdmins ?: return
        chrome.update { it.copy(nextSuperAdmin = null) }
        once {
            val result = passing.transfer(session, page.storedRoster, next.id)
            Feedback.saved(result == SuperAdminTransferResult.Changed)
            val said = when (result) {
                // The page closes on it.
                SuperAdminTransferResult.Changed -> engine.superAdminChangedText(JsonObject(mapOf("firstName" to JsonPrimitive(next.name), "email" to JsonPrimitive(next.email)))) ?: words.rules
                SuperAdminTransferResult.Offline -> offlineWords
                SuperAdminTransferResult.RulesUnavailable -> words.rules
                SuperAdminTransferResult.Refused -> words.superAdminRefused
                SuperAdminTransferResult.NoLongerSuperAdmin -> words.onlyTheSuperAdmin
                SuperAdminTransferResult.NoLongerASuccessor -> words.chooseAnAdministrator
                SuperAdminTransferResult.Unconfirmed -> words.superAdminUnconfirmed
                is SuperAdminTransferResult.Failed -> words.superAdminNotPassedOn(result.message)
            }
            it.copy(note = said, unsent = null, passedOn = result == SuperAdminTransferResult.Changed)
        }
    }

    /** One action at a time: a second tap while one is being sent does nothing. */
    private fun once(work: suspend (Chrome) -> Chrome) {
        if (chrome.value.busy) return
        chrome.update { it.copy(busy = true) }
        scope.launch {
            val before = chrome.value
            val after = try { work(before) } catch (e: Throwable) { chrome.update { it.copy(busy = false) }; throw e }
            chrome.value = after.copy(busy = false)
        }
    }

    private fun JsonObject.isTrue(name: String) = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == true

    private companion object {
        const val ADMIN_LEVEL = "admin"
    }
}

/** The rows, in the iPhone's order: password reset or the sign-up email, Change Super Admin, Annual leave report, Give app access (Change user type follows). [held]: the page is not to be used yet, so every one is grey. */
internal fun LazyListScope.accountActionRows(ui: AccountActionsUi, actions: AccountActions, tag: String, onLeaveReport: () -> Unit, held: Boolean = false) {
    val enabled = ui.online && !ui.busy && !held
    if (ui.passwordReset) item(key = "account.passwordReset") {
        ActionButton(
            Icons.Rounded.Key, PPInk.Blue, PPInk.BlueTint, stringResource(R.string.account_actions_password_reset), stringResource(R.string.account_actions_password_reset_note),
            enabled = enabled, chevron = true, tag = "$tag.passwordReset", onClick = actions::sendPasswordReset,
        )
    }
    ui.signUpEmail?.let { row ->
        item(key = "account.signUpEmail") {
            val signUp = row == SignUpEmailRow.SIGN_UP
            ActionButton(
                if (signUp) Icons.Rounded.MarkEmailUnread else Icons.Rounded.Email, PPInk.Blue, PPInk.BlueTint,
                stringResource(if (signUp) R.string.account_actions_sign_up else R.string.account_actions_sign_up_admin), stringResource(R.string.account_actions_sign_up_note),
                enabled = enabled, chevron = true, tag = "$tag.resendSignUp", onClick = actions::resendSignUpEmail,
            )
        }
    }
    ui.superAdmin?.let { change ->
        item(key = "account.superAdmin") {
            ActionButton(
                Icons.Rounded.WorkspacePremium, PPInk.Violet, PPInk.VioletTint, stringResource(R.string.super_admin_change), change.subtitle,
                enabled = enabled, chevron = true, tag = "$tag.changeSuperAdminRow", onClick = actions::openSuperAdminPicker,
            )
        }
    }
    if (ui.leaveReport) item(key = "account.leaveReport") {
        ActionButton(
            Icons.AutoMirrored.Rounded.TrendingUp, PPInk.Violet, PPInk.VioletTint, stringResource(R.string.account_actions_leave_report), null,
            enabled = !held, chevron = true, tag = "$tag.leaveReport", onClick = onLeaveReport,
        )
    }
    ui.appAccess?.let { words ->
        item(key = "account.appAccess") {
            ActionButton(
                Icons.Rounded.MarkEmailUnread, PPInk.Blue, PPInk.BlueTint, words.label, words.help,
                enabled = enabled, chevron = true, tag = "$tag.giveAppAccess", onClick = actions::openAppAccess,
            )
        }
    }
    ui.note?.let { note ->
        item(key = "account.note") {
            Column(Modifier.padding(horizontal = 22.dp, vertical = 4.dp)) {
                Text(note, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.accountNote"))
                if (ui.unsent != null) TextButton(onClick = actions::sendSetupEmailAgain, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp).testTag("$tag.sendEmailAgain")) {
                    Text(stringResource(R.string.add_user_success_send_again))
                }
            }
        }
    }
}

/** iOS `giveAppAccessSheet`: the email the invitation goes to. */
@Composable
internal fun AppAccessDialog(ui: AccountActionsUi, actions: AccountActions, tag: String) {
    val form = ui.form ?: return
    val words = ui.appAccess ?: return
    val typed = rememberTypedText(form.email)
    AlertDialog(
        onDismissRequest = actions::closeAppAccess,
        modifier = Modifier.testTag("$tag.giveAppAccess.sheet"),
        title = { Text(words.label) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = typed.text,
                    onValueChange = {
                        typed.type(it)
                        actions.typeAppAccessEmail(it)
                    },
                    enabled = !ui.busy, singleLine = true,
                    label = { Text(stringResource(R.string.account_actions_email)) }, placeholder = { Text(stringResource(R.string.account_actions_email_hint)) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth().testTag("$tag.giveAppAccess.email"),
                )
                Text(words.help, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                form.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.RedText, modifier = Modifier.spokenWhenItAppears().testTag("$tag.giveAppAccess.error")) }
            }
        },
        confirmButton = {
            TextButton(onClick = actions::giveAppAccess, enabled = ui.online && !ui.busy, modifier = Modifier.testTag("$tag.giveAppAccess.send")) {
                Text(stringResource(if (ui.busy) R.string.add_user_success_sending else R.string.account_actions_send_invitation), fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = actions::closeAppAccess, modifier = Modifier.testTag("$tag.giveAppAccess.cancel")) { Text(stringResource(R.string.account_actions_cancel)) }
        },
    )
}
