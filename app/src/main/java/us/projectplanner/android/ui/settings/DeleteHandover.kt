package us.projectplanner.android.ui.settings

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import us.projectplanner.android.R
import us.projectplanner.android.data.DeletionStart
import us.projectplanner.android.data.EditUserState
import us.projectplanner.android.data.HandoverAnswer
import us.projectplanner.android.data.MadeAdministrator
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SuperAdminSuccessor
import us.projectplanner.android.data.SuperAdminTransferResult
import us.projectplanner.android.data.UserEditSave
import us.projectplanner.android.data.UserEditing
import us.projectplanner.android.data.UserEditor
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.people.ActionButton
import us.projectplanner.android.ui.people.SuperAdminChoosing

/** Passing Super Admin on from Delete my account, for one moment. */
data class PassingOn(
    /** The list of who may take over is open. */
    val picking: Boolean = false,
    /** Who was picked: "Change Super Admin?" is asked about them. */
    val next: SuperAdminSuccessor? = null,
    /** It is being sent, or looked up. */
    val busy: Boolean = false,
    /** What the server has now could not be asked, after something was sent: no Delete and no second choice until it is known. */
    val unsure: Boolean = false,
    val note: Note? = null,
) {
    sealed interface Note {
        /** [checked]: the server says so, and the account may be deleted. */
        data class PassedOn(val name: String, val checked: Boolean) : Note
        data object MayDelete : Note
        data object StillSuperAdmin : Note
        data object Unconfirmed : Note
        data object CheckFailed : Note
        data object ChooseAnAdministrator : Note
        data object RulesUnavailable : Note
        /** The rulebook refused it: nothing was changed. */
        data object Refused : Note
        data class NotPassedOn(val why: String) : Note
        /** They were made an administrator, or may have been ([known] false), and Super Admin did not pass on; [then]: what is said after it. */
        data class Administrator(val name: String, val known: Boolean, val then: Note? = null) : Note
    }
}

/**
 * The member picked as the next Super Admin is made an administrator first, with Edit user's own change of user type and
 * checks. [states]: Edit user's answers about them; without their profile nothing is sent, and it says so.
 */
internal suspend fun makeAdministrator(session: Session, states: Flow<EditUserState>, editing: UserEditing): UserEditSave {
    val person = withTimeoutOrNull(PERSON_WAIT_MILLIS) { states.firstOrNull { it != EditUserState.Loading } }
    return when (person) {
        is EditUserState.Ready ->
            if (person.sections.changeUserType) editing.changeType(session, person, "admin", emptyMap()) else UserEditSave.Failed(UserEditor.NOT_ALLOWED)
        EditUserState.RulesUnavailable -> UserEditSave.RulesUnavailable
        null, EditUserState.Loading, is EditUserState.NotFound, is EditUserState.Unread -> UserEditSave.Failed(UserEditor.PROFILE_UNREAD)
    }
}

/** How long the person's profile is waited for before nothing is sent. */
internal const val PERSON_WAIT_MILLIS = 8_000L

/**
 * The next Super Admin, chosen on Delete my account (A22, web's `HandoverSuperAdminDialog`). [passOn] is the transfer (after
 * making them an administrator, for [SuperAdminSuccessor.makeAdmin]) and a look at the server after it, [check] that look alone. The Delete button comes only through [started], with what the server
 * has; while it could not be asked the page is [PassingOn.unsure], also on the next visit.
 */
class DeleteHandoverController(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<PassingOn>,
    private val passOn: suspend (next: SuperAdminSuccessor) -> HandoverAnswer,
    private val check: suspend () -> DeletionStart?,
    private val started: (DeletionStart) -> Unit,
) : SuperAdminChoosing {
    override fun openSuperAdminPicker() = state.update { if (it.busy || it.unsure) it else it.copy(picking = true, next = null, note = null) }

    override fun closeSuperAdminPicker() = state.update { it.copy(picking = false) }

    override fun pickSuperAdmin(successor: SuperAdminSuccessor) = state.update { it.copy(picking = false, next = successor) }

    override fun cancelSuperAdminChange() = state.update { it.copy(next = null) }

    override fun changeSuperAdmin() {
        val next = state.value.next ?: return
        if (state.value.unsure) return
        once {
            val answer = passOn(next)
            Feedback.saved(answer.result == SuperAdminTransferResult.Changed)
            after(answer, next.shownName)
        }
    }

    /** "Check again": whether it was passed on, as the server has it now. */
    fun checkAgain() = once { found(check(), PassingOn.Note.StillSuperAdmin) }

    /**
     * The server answered a press of Delete with "hand over first": who may take over. Its answer stands, so the page offers
     * Delete again only through a hand-over.
     */
    fun lookUpChoices() = once {
        when (val start = check()) {
            null -> PassingOn(unsure = true, note = PassingOn.Note.CheckFailed)
            is DeletionStart.Handover -> PassingOn().also { started(start) }
            else -> PassingOn()
        }
    }

    /** Delete is pressed: what the last choice came to has been read, and may not stand beside the answer to this press. */
    fun pressed() = state.update { it.copy(note = null) }

    /** The page is left: what was open closes. One being sent goes on, and what is not known yet stays not known. */
    fun leave() = state.update { PassingOn(busy = it.busy, unsure = it.unsure, note = it.note.takeIf { _ -> it.unsure }) }

    /**
     * What a press came to. Somebody who was made an administrator on the way, or may have been, is named when Super Admin did
     * not pass to them; and with no answer from the server about who may be chosen now, the old list, where they are still a
     * member, stays away until there is one.
     */
    private fun after(answer: HandoverAnswer, name: String): PassingOn {
        val page = passed(answer, name)
        val known = answer.administrator == MadeAdministrator.YES
        return when {
            answer.administrator == MadeAdministrator.NO || answer.result == SuperAdminTransferResult.Changed -> page
            // Super Admin is not theirs to pass on any more: what the server has decides.
            answer.start != null && answer.start !is DeletionStart.Handover -> page
            else -> PassingOn(
                unsure = page.unsure || answer.start == null,
                // A lost answer is its own reason, and "the Super Admin did not change" is not said twice.
                note = PassingOn.Note.Administrator(name, known, page.note.takeIf { known && it != PassingOn.Note.Refused && it != PassingOn.Note.StillSuperAdmin }),
            )
        }
    }

    private fun passed(answer: HandoverAnswer, name: String): PassingOn {
        val result = answer.result
        val start = answer.start
        val why = when (result) {
            SuperAdminTransferResult.RulesUnavailable -> PassingOn.Note.RulesUnavailable
            SuperAdminTransferResult.Refused -> PassingOn.Note.Refused
            SuperAdminTransferResult.NoLongerASuccessor -> PassingOn.Note.ChooseAnAdministrator
            is SuperAdminTransferResult.Failed -> PassingOn.Note.NotPassedOn(result.message)
            else -> null
        }
        return when {
            start == DeletionStart.Delete && result == SuperAdminTransferResult.Changed ->
                PassingOn(note = PassingOn.Note.PassedOn(name, checked = true)).also { started(start) }
            start != null -> found(start, why ?: PassingOn.Note.StillSuperAdmin)
            result == SuperAdminTransferResult.Changed -> PassingOn(unsure = true, note = PassingOn.Note.PassedOn(name, checked = false))
            result == SuperAdminTransferResult.Unconfirmed -> PassingOn(unsure = true, note = PassingOn.Note.Unconfirmed)
            result == SuperAdminTransferResult.NoLongerSuperAdmin -> PassingOn(unsure = true, note = PassingOn.Note.CheckFailed)
            // Nothing was changed. Offline, the page's own online-only line says why.
            else -> PassingOn(note = why)
        }
    }

    /** What the server has now: [stillMine] is said when Super Admin is still theirs to pass on. */
    private fun found(start: DeletionStart?, stillMine: PassingOn.Note): PassingOn {
        if (start == null) return PassingOn(unsure = true, note = PassingOn.Note.CheckFailed)
        started(start)
        return when (start) {
            is DeletionStart.Handover -> PassingOn(note = stillMine)
            DeletionStart.Delete -> PassingOn(note = PassingOn.Note.MayDelete)
            // Nobody else is left: the page asks for the company's name.
            else -> PassingOn()
        }
    }

    /** One at a time: a second tap while one is being sent, from this visit or an earlier one, does nothing. */
    private fun once(work: suspend () -> PassingOn) {
        val before = state.value
        if (before.busy) return
        state.value = PassingOn(busy = true, unsure = before.unsure)
        scope.launch { state.value = work() }
    }
}

/** Under the red sentence: which other company it is about, what the last choice came to, and "Change Super Admin" or "Check again". */
internal fun LazyListScope.handoverRows(form: DeleteAccountForm, enabled: Boolean, actions: DeleteAccountActions) {
    val passing = form.passing
    form.handoverElsewhere?.let { name ->
        item(key = "handover.elsewhere") {
            Text(
                stringResource(R.string.delete_account_handover_elsewhere, name.ifBlank { stringResource(R.string.delete_account_that_organisation) }),
                style = SettingsText.Subheadline, color = PPInk.Ink,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("deleteMyAccount.handoverElsewhere"),
            )
        }
    }
    passing.note?.let { note ->
        item(key = "handover.note") {
            val done = note is PassingOn.Note.PassedOn || note == PassingOn.Note.MayDelete
            if (done) Text(
                noteText(note), style = SettingsText.Subheadline, color = PPInk.Ink,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).spokenWhenItAppears().testTag("deleteMyAccount.handoverNote"),
            ) else RedLine(noteText(note), "deleteMyAccount.handoverNote")
        }
    }
    if (form.offersSuperAdmin) item(key = "handover.choose") {
        ActionButton(
            Icons.Rounded.WorkspacePremium, PPInk.Violet, PPInk.VioletTint,
            stringResource(if (passing.busy) R.string.delete_account_passing_on else R.string.super_admin_change), form.superAdmin?.subtitle,
            enabled = enabled && !passing.busy, chevron = true, tag = "deleteMyAccount.changeSuperAdminRow", onClick = actions.superAdmin::openSuperAdminPicker,
        )
    }
    if (passing.unsure) item(key = "handover.check") {
        TextButton(onClick = actions.onCheckHandover, enabled = enabled && !passing.busy, modifier = Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp).testTag("deleteMyAccount.checkHandover")) {
            Text(stringResource(if (passing.busy) R.string.delete_account_checking_handover else R.string.delete_account_check_again), fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun noteText(note: PassingOn.Note): String = when (note) {
    is PassingOn.Note.PassedOn -> stringResource(if (note.checked) R.string.delete_account_passed_on else R.string.delete_account_passed_on_unchecked, note.name)
    PassingOn.Note.MayDelete -> stringResource(R.string.delete_account_may_delete)
    PassingOn.Note.StillSuperAdmin -> stringResource(R.string.delete_account_not_passed_on)
    PassingOn.Note.Unconfirmed -> stringResource(R.string.delete_account_unconfirmed)
    PassingOn.Note.CheckFailed -> stringResource(R.string.delete_account_check_failed)
    PassingOn.Note.ChooseAnAdministrator -> stringResource(R.string.super_admin_choose_administrator)
    PassingOn.Note.RulesUnavailable -> stringResource(R.string.engine_failed)
    PassingOn.Note.Refused -> stringResource(R.string.super_admin_refused)
    is PassingOn.Note.NotPassedOn -> stringResource(R.string.super_admin_not_passed_on, note.why)
    is PassingOn.Note.Administrator -> stringResource(
        when {
            !note.known -> R.string.delete_account_maybe_administrator
            // Whether Super Admin passed on isn't known either: only what is known is said before it.
            note.then == PassingOn.Note.Unconfirmed || note.then == PassingOn.Note.CheckFailed -> R.string.delete_account_made_administrator
            else -> R.string.delete_account_only_administrator
        },
        note.name,
    ) + note.then?.let { " " + noteText(it) }.orEmpty()
}
