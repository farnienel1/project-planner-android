package us.projectplanner.android.ui.people

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import us.projectplanner.android.data.AuthResult
import us.projectplanner.android.ui.feedback.Feedback

/** The purple key on Manage users' rows (iOS `ManageUserRowView.keyActionButton`). Display only. */
data class RowResetUi(
    /** Whose rows have the key (`PeopleData.passwordResettable`). */
    val offered: Set<String> = emptySet(),
    /** The person whose email is being sent: their key turns into a wheel, and no other is sent meanwhile. */
    val sending: String? = null,
    /** What came of it, for the "Email" alert (iOS `rowEmailFeedback`). */
    val said: String? = null,
)

/** The key's words, as the iPhone's. */
interface RowResetWords {
    fun sent(email: String): String
    fun notSent(why: String): String
    suspend fun offline(): String
}

/**
 * "Send password reset email" from a row of Manage users (parity A55; iOS `sendPasswordResetFromRow`): the
 * email Edit user sends too ([reset], by the person's id). [offered] is the rulebook's answer; online only, as iOS.
 */
class ManageUsersResetController(
    private val scope: CoroutineScope,
    offered: Flow<Set<String>>,
    private val reset: suspend (userId: String) -> AuthResult,
    private val online: StateFlow<Boolean>,
    private val words: RowResetWords,
    sharing: SharingStarted = SharingStarted.WhileSubscribed(5_000),
) {
    private val state = MutableStateFlow(RowResetUi())
    val ui: StateFlow<RowResetUi> = combine(offered, state) { ids, now -> now.copy(offered = ids) }.stateIn(scope, sharing, RowResetUi())

    fun send(id: String, email: String) {
        val address = email.trim()
        if (address.isEmpty() || !online.value || state.value.sending != null || id !in ui.value.offered) return
        state.value = RowResetUi(sending = id)
        scope.launch {
            val result = try {
                reset(id)
            } catch (e: Throwable) {
                state.value = RowResetUi()
                throw e
            }
            Feedback.saved(result == AuthResult.Done)
            val said = when (result) {
                AuthResult.Done -> words.sent(address)
                AuthResult.Offline -> words.offline()
                is AuthResult.Failed -> if (result.unconfirmed) result.message else words.notSent(result.message)
            }
            state.value = RowResetUi(said = said)
        }
    }

    fun saidShown() = state.update { it.copy(said = null) }
}
