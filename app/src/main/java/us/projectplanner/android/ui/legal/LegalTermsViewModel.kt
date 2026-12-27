package us.projectplanner.android.ui.legal

import us.projectplanner.android.ui.feedback.Feedback
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import us.projectplanner.android.data.LegalPackWriter
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.ServerWaitState
import us.projectplanner.android.ui.components.followServerAnswer
import javax.inject.Inject

data class LegalTermsUi(
    val userId: String? = null,
    val accepted: Set<String> = emptySet(),
    val authorisedToBind: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null,
    /** The acceptance is saved on this phone and waiting for the server (known issue #128); the gate stays. */
    val serverWait: ServerWaitState? = null,
) {
    /**
     * iOS `PolicyAcceptanceView.canWelcome`: every document of [pack] ticked, the authority switch on for a super admin,
     * and no save running. Form completeness (which boxes are ticked), not a business rule: whether the terms must be
     * accepted at all is the rulebook's `legalPackNeedsAcceptance`.
     */
    fun canWelcome(pack: LegalPack, isSuperAdmin: Boolean): Boolean =
        pack.documents.all { it.id in accepted } && (!isSuperAdmin || authorisedToBind) && !saving && serverWait == null
}

/** iOS `PolicyAcceptanceView` + `PolicyAcceptanceDraft`: the ticks survive a rebuild, and clear for another person. */
@HiltViewModel
class LegalTermsViewModel @Inject constructor(
    val pack: LegalPack,
    private val writer: LegalPackWriter,
) : ViewModel() {
    private val _ui = MutableStateFlow(LegalTermsUi())
    val ui: StateFlow<LegalTermsUi> = _ui.asStateFlow()

    /** An acceptance on its way. */
    private var accepting: Job? = null

    fun keepFor(userId: String) {
        if (_ui.value.userId == userId) return
        // What came of the former person's acceptance is never said to this one; once sent, it stays sent.
        accepting?.cancel()
        _ui.value = LegalTermsUi(userId = userId)
    }

    fun accept(documentId: String) = _ui.update { it.copy(accepted = it.accepted + documentId) }

    fun setAuthorised(value: Boolean) = _ui.update { it.copy(authorisedToBind = value) }

    fun dismissError() = _ui.update { it.copy(error = null) }

    fun canWelcome(isSuperAdmin: Boolean): Boolean = _ui.value.canWelcome(pack, isSuperAdmin)

    /** One partial update of `users/{uid}`; then [onSaved] opens the session again, which now finds the terms accepted. */
    fun welcome(session: Session, isSuperAdmin: Boolean, onSaved: () -> Unit) {
        if (!canWelcome(isSuperAdmin)) return
        _ui.update { it.copy(saving = true, error = null) }
        accepting = viewModelScope.launch {
            val result = writer.accept(
                userId = session.uid,
                // As web and iOS: the email stored on users/{uid}, else the sign-in email.
                email = session.user.text("email")?.ifBlank { null } ?: session.email,
                organizationName = session.organizationName,
                version = pack.version,
                authorisedToBind = isSuperAdmin && _ui.value.authorisedToBind,
            )
            show(result, onSaved)
        }
    }

    private suspend fun show(result: LegalPackWriter.Result, onSaved: () -> Unit) {
        // iOS `PolicyAcceptanceView`: `Feedback.saved(true)` / `saved(false)`.
        if (result !is LegalPackWriter.Result.WaitingForServer) Feedback.saved(result == LegalPackWriter.Result.Saved)
        when (result) {
            LegalPackWriter.Result.Saved -> {
                _ui.update { it.copy(saving = false) }
                onSaved()
            }
            LegalPackWriter.Result.RulesUnavailable ->
                _ui.update { it.copy(saving = false, serverWait = null, error = "Couldn't load the rules — try again") }
            is LegalPackWriter.Result.Failed -> _ui.update { it.copy(saving = false, serverWait = null, error = result.message) }
            is LegalPackWriter.Result.WaitingForServer -> {
                // Owner decision 17 Nov: never "Saving…" for ever; the amber note, red after about 90 s.
                _ui.update { it.copy(saving = false, serverWait = ServerWaitState.WAITING) }
                val late = followServerAnswer(result.confirmation) {
                    _ui.update { if (it.serverWait != null) it.copy(serverWait = ServerWaitState.NOT_CONFIRMED) else it }
                }
                // Never said to the next person ([keepFor]); refused, the former one is asked for the terms again.
                currentCoroutineContext().ensureActive()
                _ui.update { it.copy(serverWait = null) }
                show(late, onSaved)
            }
        }
    }
}
