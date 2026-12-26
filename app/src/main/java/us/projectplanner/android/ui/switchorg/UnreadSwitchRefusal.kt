package us.projectplanner.android.ui.switchorg

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import us.projectplanner.android.data.SessionRepository.SwitchCheck
import us.projectplanner.android.ui.push.NoticeCompanyNotOpenedAlert
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Why a company chosen on the Switch organisation page did not open, for somebody who had left the page before the answer (iOS
 * `organizationSwitchErrorMessage`, whose alert stands over any page), until they have read it.
 */
@Singleton
class UnreadSwitchRefusal @Inject constructor() {
    /** [uid]: whose switch it was; nobody else is told of it. */
    data class Refusal(val uid: String, val check: SwitchCheck)

    private val waiting = MutableStateFlow<Refusal?>(null)
    val refusal: StateFlow<Refusal?> = waiting.asStateFlow()

    fun say(uid: String, check: SwitchCheck) {
        waiting.value = Refusal(uid, check)
    }

    fun read() {
        waiting.value = null
    }
}

@HiltViewModel
class UnreadSwitchRefusalViewModel @Inject constructor(private val unread: UnreadSwitchRefusal) : ViewModel() {
    val refusal: StateFlow<UnreadSwitchRefusal.Refusal?> = unread.refusal
    fun read() = unread.read()
}

/** Over every page and gate of [uid]'s app. */
@Composable
internal fun UnreadSwitchRefusalHost(uid: String, viewModel: UnreadSwitchRefusalViewModel = hiltViewModel(key = "switch.refusal")) {
    val refusal by viewModel.refusal.collectAsStateWithLifecycle()
    refusal?.takeIf { it.uid == uid }?.let { NoticeCompanyNotOpenedAlert(it.check, onDismiss = viewModel::read) }
}
