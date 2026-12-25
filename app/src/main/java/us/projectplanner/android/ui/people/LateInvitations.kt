package us.projectplanner.android.ui.people

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.projectplanner.android.R
import us.projectplanner.android.data.AppAccessGiving
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UnsentInvite
import us.projectplanner.android.data.UserAdder
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.namedAlertTitle
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Invitations of "Give app access" that did not go, or whose set-up email did not, once Edit user had been left; a sign-up
 * email asked for again or a password reset email, there or on a row of Manage users, that did not go: the person who sent
 * one is told over the page they are on, once each. Kept for who sent it in which organisation, so nobody else who signs in on this
 * phone, and no other organisation, is told. Display only: the words are the page's own.
 */
@Singleton
class LateInvitations @Inject constructor() {
    /**
     * [id]: this one and no other, also beside one with the same words. [person]: whose invitation. [message]: what came of
     * it. [unsent]: the invitation while only its set-up email has not gone; null: nothing to send again. [sending]: that
     * email is on its way again. [closed]: OK was pressed meanwhile. [passwordReset]: a password reset email, no invitation.
     */
    data class Failed(
        val id: Long,
        val uid: String,
        val organizationId: String,
        val person: String,
        val message: String,
        val unsent: UnsentInvite? = null,
        val sending: Boolean = false,
        val closed: Boolean = false,
        val passwordReset: Boolean = false,
    )

    private val ids = AtomicLong()
    private val untold = MutableStateFlow<List<Failed>>(emptyList())

    fun failed(session: Session, person: String, why: String, unsent: UnsentInvite?, passwordReset: Boolean = false) {
        val failed = Failed(ids.incrementAndGet(), session.uid, session.organizationId, person, why, unsent, passwordReset = passwordReset)
        untold.update { it + failed }
    }

    /** The first one [session]'s person has not been told of; null: none. */
    fun first(session: Session): Flow<Failed?> =
        untold.map { all -> all.firstOrNull { it.uid == session.uid && it.organizationId == session.organizationId && !it.closed } }.distinctUntilChanged()

    /** OK on [id]. One whose email is on its way again closes too, and is told again only if that fails. */
    fun told(id: Long) = untold.update { all ->
        all.mapNotNull { if (it.id != id) it else if (it.sending) it.copy(closed = true) else null }
    }

    /** The email of [id] starts on its way again: its invitation; null when it has none, or is on its way already (a second tap). */
    fun sendingAgain(id: Long): UnsentInvite? {
        val unsent = untold.value.firstOrNull { it.id == id && !it.sending }?.unsent ?: return null
        untold.update { all -> all.map { if (it.id == id) it.copy(sending = true) else it } }
        return unsent
    }

    /**
     * What came of [sendingAgain]: on the alert where it is still shown; closed meanwhile, only a failure, after any others.
     * [message] null: it stopped with no answer, and the alert says what it said before.
     */
    fun sentAgain(id: Long, message: String?, sent: Boolean) = untold.update { all ->
        val before = all.firstOrNull { it.id == id } ?: return@update all
        val now = before.copy(message = message ?: before.message, unsent = before.unsent.takeUnless { sent }, sending = false, closed = false)
        when {
            !before.closed -> all.map { if (it.id == id) now else it }
            sent -> all - before
            else -> all - before + now
        }
    }
}

@HiltViewModel
class LateInvitationsViewModel internal constructor(
    internal val invitations: LateInvitations,
    private val giving: AppAccessGiving,
    internal val online: StateFlow<Boolean>,
    private val words: AccountActionWords,
) : ViewModel() {
    @Inject constructor(invitations: LateInvitations, adder: UserAdder, connectivity: Connectivity, @ApplicationContext context: Context) :
        this(invitations, adder, connectivity.isOnline, ResourceAccountActionWords(context.resources))

    /** Edit user's "Send the email again" ([AccountActionsController.sendSetupEmailAgain]), in its words. Once started it finishes. */
    fun sendAgain(id: Long) {
        val unsent = invitations.sendingAgain(id) ?: return
        viewModelScope.launch {
            withContext(NonCancellable) {
                val problem = try {
                    giving.resendSetupEmail(unsent)
                } catch (e: Throwable) {
                    invitations.sentAgain(id, null, sent = false)
                    throw e
                }
                invitations.sentAgain(id, if (problem == null) words.invited(unsent.email) else words.emailNotSent(problem), sent = problem == null)
            }
        }
    }
}

/** The alert over any page while an invitation that failed late has not been told (not while the app lock covers it). */
@Composable
fun LateInvitationAlertHost(session: Session, viewModel: LateInvitationsViewModel = hiltViewModel()) {
    val failed by remember(viewModel, session) { viewModel.invitations.first(session) }.collectAsStateWithLifecycle(null)
    val online by viewModel.online.collectAsStateWithLifecycle()
    val shown = failed ?: return
    if (LocalAppLockCovering.current) return
    LateInvitationAlert(shown, online, onSendAgain = { viewModel.sendAgain(shown.id) }, onOk = { viewModel.invitations.told(shown.id) })
}

@Composable
internal fun LateInvitationAlert(failed: LateInvitations.Failed, online: Boolean, onSendAgain: () -> Unit, onOk: () -> Unit) {
    AlertDialog(
        onDismissRequest = onOk,
        // iOS `.alert`: a tap beside it does nothing.
        properties = DialogProperties(dismissOnClickOutside = false),
        title = {
            // Manage users' own title for a password reset: whoever gets one has no invitation.
            val title = stringResource(if (failed.passwordReset) R.string.manage_users_reset_title else R.string.account_actions_late_title)
            Text(namedAlertTitle(title, failed.person), modifier = Modifier.testTag("lateInvitation.title"))
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) { Text(failed.message, modifier = Modifier.testTag("lateInvitation.message")) }
        },
        confirmButton = { TextButton(onClick = onOk, modifier = Modifier.testTag("lateInvitation.ok")) { Text(stringResource(R.string.ok)) } },
        dismissButton = failed.unsent?.let {
            {
                TextButton(onClick = onSendAgain, enabled = online && !failed.sending, modifier = Modifier.heightIn(min = 48.dp).testTag("lateInvitation.sendAgain")) {
                    Text(stringResource(if (failed.sending) R.string.add_user_success_sending else R.string.add_user_success_send_again))
                }
            }
        },
    )
}
