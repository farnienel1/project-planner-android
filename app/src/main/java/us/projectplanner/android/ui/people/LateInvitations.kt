package us.projectplanner.android.ui.people

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.namedAlertTitle
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Invitations of "Give app access" that did not go, or whose set-up email did not, once Edit user had been left: the person
 * who sent one is told over the page they are on, once each. Kept for who sent it in which organisation, so nobody else
 * who signs in on this phone, and no other organisation, is told. Display only: the words are the page's own.
 */
@Singleton
class LateInvitations @Inject constructor() {
    /** [person]: whose invitation; [why] it did not go. */
    data class Failed(val uid: String, val organizationId: String, val person: String, val why: String)

    private val untold = MutableStateFlow<List<Failed>>(emptyList())

    fun failed(session: Session, person: String, why: String) = untold.update { it + Failed(session.uid, session.organizationId, person, why) }

    /** The first one [session]'s person has not been told of; null: none. */
    fun first(session: Session): Flow<Failed?> =
        untold.map { all -> all.firstOrNull { it.uid == session.uid && it.organizationId == session.organizationId } }.distinctUntilChanged()

    fun told(failed: Failed) = untold.update { it - failed }
}

@HiltViewModel
class LateInvitationsViewModel @Inject constructor(internal val invitations: LateInvitations) : ViewModel()

/** The alert over any page while an invitation that failed late has not been told (not while the app lock covers it). */
@Composable
fun LateInvitationAlertHost(session: Session, viewModel: LateInvitationsViewModel = hiltViewModel()) {
    val failed by remember(viewModel, session) { viewModel.invitations.first(session) }.collectAsStateWithLifecycle(null)
    val shown = failed ?: return
    if (LocalAppLockCovering.current) return
    LateInvitationAlert(shown) { viewModel.invitations.told(shown) }
}

@Composable
internal fun LateInvitationAlert(failed: LateInvitations.Failed, onOk: () -> Unit) {
    AlertDialog(
        onDismissRequest = onOk,
        title = { Text(namedAlertTitle(stringResource(R.string.account_actions_late_title), failed.person), modifier = Modifier.testTag("lateInvitation.title")) },
        text = { Text(failed.why, modifier = Modifier.testTag("lateInvitation.message")) },
        confirmButton = { TextButton(onClick = onOk, modifier = Modifier.testTag("lateInvitation.ok")) { Text(stringResource(R.string.ok)) } },
    )
}
