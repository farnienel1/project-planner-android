package us.projectplanner.android.ui.people

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import us.projectplanner.android.data.EditUserState
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UserDeleteResult
import us.projectplanner.android.data.UserDeleting
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import us.projectplanner.android.ui.feedback.personDelete

/**
 * What the Manage users list shows for a row's Delete (iOS `ManageUsersView` row `.contextMenu` / `.swipeActions`
 * "Delete", then the "Delete User" alert and "Could not delete"). Display only.
 */
data class RowDeleteUi(
    /** The row whose long-press menu is open: shown only when the person may be deleted and the phone is online. */
    val menuFor: String? = null,
    /** "Delete User" is open for this person. */
    val confirm: RowDeleteTarget? = null,
    /** A delete is being sent (the alert's Delete is greyed out). */
    val busy: Boolean = false,
    /** iOS "Could not delete": a refused or failed delete's message. */
    val error: String? = null,
)

data class RowDeleteTarget(val id: String, val name: String)

/**
 * Manage users' row Delete (parity A55, known issue #250). Every decision is the rulebook's: whether the row offers
 * Delete is [EditUserState.Ready.deleteAllowed], `userDeleteRefusal` (iOS `userStore.canDeleteUser(user)`, which
 * asks the same rule), and the delete is [UserDeleting]
 * (`UserDeleter`: `userDeleteRefusal`, `lineManagerChangeBlock`, `userDeleteWrites`, `formerPersonRecordFields`; iOS
 * `UserStore.deleteUser`). Online only, as iOS (`smartCache.isOnline`).
 *
 * [load] gives a person's Edit user state (the same reads Edit user makes); the menu opens once it has answered.
 */
class ManageUsersDeleteController(
    private val scope: CoroutineScope,
    private val session: Session,
    private val load: (String) -> Flow<EditUserState>,
    private val deleting: UserDeleting,
    private val notices: UserDeleteNotices,
    private val online: StateFlow<Boolean>,
) {
    private val _ui = MutableStateFlow(RowDeleteUi())
    val ui: StateFlow<RowDeleteUi> = _ui.asStateFlow()

    /** The loaded person behind [RowDeleteUi.menuFor], with the row id it was loaded for. */
    private var loaded: Pair<String, EditUserState.Ready>? = null

    /** The person "Delete User" names ([RowDeleteUi.confirm]); a later long press never replaces it. */
    private var confirming: Pair<String, EditUserState.Ready>? = null
    private var asking: Job? = null

    /** A long press on a row: opens its menu when the rulebook allows the delete (else nothing, as iOS's empty menu). */
    fun longPress(id: String) {
        if (!online.value || _ui.value.busy || _ui.value.confirm != null) return
        asking?.cancel()
        loaded = null
        _ui.value = _ui.value.copy(menuFor = null)
        asking = scope.launch {
            val state = withTimeoutOrNull(LOAD_WAIT_MS) { load(id).first { it !is EditUserState.Loading } }
            val ready = state as? EditUserState.Ready
            if (ready == null || !ready.deleteAllowed || !online.value) {
                // Refused, or no answer from the rules: the row offers nothing (never a guess).
                return@launch
            }
            loaded = id to ready
            _ui.value = _ui.value.copy(menuFor = id)
        }
    }

    fun dismissMenu() {
        loaded = null
        _ui.value = _ui.value.copy(menuFor = null)
    }

    /** The menu's Delete: iOS `userToDelete = user; showingDeleteConfirmation = true`. */
    fun chooseDelete(name: String) {
        asking?.cancel()
        val id = _ui.value.menuFor ?: return
        val person = loaded?.takeIf { it.first == id } ?: return
        loaded = null
        confirming = person
        _ui.value = _ui.value.copy(menuFor = null, confirm = RowDeleteTarget(id, name))
    }

    fun cancel() {
        confirming = null
        _ui.value = _ui.value.copy(confirm = null)
    }

    /** The page has closed: its menu and its question go. A delete that is running goes on, and what it says is kept. */
    fun close() {
        asking?.cancel()
        dismissMenu()
        if (!_ui.value.busy) cancel()
    }

    /** The alert's Delete: the rulebook's delete, then "Could not delete" with its message when it did not go ahead. */
    fun confirm() {
        val target = _ui.value.confirm ?: return
        // Only the person the alert names is ever deleted.
        val person = confirming?.takeIf { it.first == target.id }?.second ?: return
        if (_ui.value.busy || !online.value) return
        _ui.value = _ui.value.copy(busy = true)
        scope.launch {
            val result = deleting.delete(session, person)
            Feedback.saved(FeedbackOutcomes.personDelete(result))
            confirming = null
            val error = when (result) {
                is UserDeleteResult.Deleted -> {
                    result.notice?.let { notices.post(session.organizationId, it) }
                    null
                }
                is UserDeleteResult.Refused -> result.message
                is UserDeleteResult.Failed -> result.message
                UserDeleteResult.Offline -> person.onlineOnlyMessage
                UserDeleteResult.RulesUnavailable -> EditUserController.RULES_UNAVAILABLE
            }
            _ui.value = RowDeleteUi(error = error)
        }
    }

    fun errorShown() {
        _ui.value = _ui.value.copy(error = null)
    }

    companion object {
        /** How long a long press waits for the person's reads before offering nothing. */
        const val LOAD_WAIT_MS = 10_000L
    }
}
