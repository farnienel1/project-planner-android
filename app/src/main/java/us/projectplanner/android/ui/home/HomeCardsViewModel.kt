package us.projectplanner.android.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.HomeCardsData
import us.projectplanner.android.data.HomeCardsState
import us.projectplanner.android.data.OnboardingDismisser
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.safeExternalUrl
import us.projectplanner.android.rulebook.settingsHeaderText
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/** Why Getting started's Hide did not hide the card (shown under the items, as iOS `hideError`). */
enum class HideProblem {
    /** The server refused it: "Could not hide the card. Try again." (iOS wording). */
    NotHidden,

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    RulesUnavailable,
}

/** The Home avatar: the person's name (for initials) and safe photo URL, as the Settings header shows them. */
data class HomeAvatar(val name: String, val photoUrl: String?)

/**
 * Whom Home greets when the account has no first name (iOS `HomeView.greetingFirstName`): the email's first part, as the
 * rulebook writes it (`settingsHeaderText` of an account with no name). Null with a first name (the greeting uses that),
 * without an email, or without the rulebook's answer: the page then says "there", as the iPhone.
 */
internal suspend fun greetingFromEmail(engine: RulebookEngine, session: Session): String? {
    if (!session.user.text("firstName").isNullOrBlank()) return null
    val email = (session.user.text("email") ?: session.email)?.takeIf { it.isNotBlank() } ?: return null
    return engine.settingsHeaderText(
        firstName = null, surname = null, email = email, organizationName = null,
        level = session.permissionLevel, isSuperAdmin = false,
    )?.displayName
}

/**
 * Home's admin cards ([HomeCardsData]) and the avatar that opens the profile page. iOS: `HomeView` with
 * `GettingStartedHomeCard`, `OrgComplianceHomeReminderCard` and the header's `ProfilePhotoAvatar`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HomeCardsViewModel @Inject constructor(private val dismisser: OnboardingDismisser) : ViewModel() {
    private val data = MutableStateFlow<Pair<HomeCardsData, Flow<HomeAvatar?>>?>(null)
    private val _emailGreeting = MutableStateFlow<String?>(null)
    private var session: Session? = null

    private val _hideProblem = MutableStateFlow<HideProblem?>(null)

    /** The last Hide's problem, null when there is none (cleared by the next Hide). */
    val hideProblem: StateFlow<HideProblem?> = _hideProblem.asStateFlow()

    val cards: StateFlow<HomeCardsState> = data
        .flatMapLatest { it?.first?.state ?: flowOf(HomeCardsState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeCardsState.Loading)

    val avatar: StateFlow<HomeAvatar?> = data
        .flatMapLatest { it?.second ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The greeting's name for an account with no first name ([greetingFromEmail]), null until the rulebook answers. */
    val emailGreeting: StateFlow<String?> = _emailGreeting.asStateFlow()

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        val cards = HomeCardsData(shared.engine, shared.organization(session), shared.listener, session, hidden = dismisser.hidden)
        this.session = session
        data.value = cards to avatar(shared.engine, session)
        viewModelScope.launch { _emailGreeting.value = greetingFromEmail(shared.engine, session) }
    }

    /**
     * The confirm's Hide (iOS `GettingStartedHomeCard.hide`): the card hides as soon as the write is handed to Firestore
     * and is never waited on; the server's answer plays the haptic, and a refusal brings the card back with the iOS words.
     */
    fun hide() {
        val cards = data.value?.first ?: return
        val session = session ?: return
        _hideProblem.value = null
        viewModelScope.launch {
            // A send already under way finishes even if Home is left (as every other send in the app).
            val outcome = withContext(NonCancellable) {
                val answer = dismisser.dismiss(session.organizationId, session.uid, onSending = cards::hideLocally)
                // Here, so a refusal brings the card back even when this page has gone.
                if (answer == OnboardingDismisser.Outcome.Failed || answer == OnboardingDismisser.Outcome.RulesUnavailable) cards.undoHide()
                answer
            }
            when (outcome) {
                OnboardingDismisser.Outcome.Saved -> Feedback.saved(true)
                OnboardingDismisser.Outcome.Failed -> {
                    _hideProblem.value = HideProblem.NotHidden
                    Feedback.saved(false)
                }
                OnboardingDismisser.Outcome.RulesUnavailable -> _hideProblem.value = HideProblem.RulesUnavailable
                // As iOS: no signed-in user or organisation, nothing written and nothing shown.
                OnboardingDismisser.Outcome.NotSent -> Unit
            }
        }
    }

    /** "Try again" under "Couldn't load the rules": the cards ask the rulebook again. */
    fun retry() {
        data.value?.first?.retry()
    }

    /**
     * The avatar from the signed-in users document only (no listeners): the same name and `safeExternalUrl` photo the
     * Settings hub shows, without a second set of organisation and config listeners. Null without the rulebook's answer.
     */
    private fun avatar(engine: RulebookEngine, session: Session): Flow<HomeAvatar?> = flow {
        val photo = engine.safeExternalUrl(session.user.text("profilePhotoURL"))
        if (photo == null) {
            emit(null)
            return@flow
        }
        // As the Settings header: the stored name, else the email's first part.
        val displayName = session.user.text("displayName")?.trim()?.ifEmpty { null }
        val email = session.email ?: session.user.text("email")
        val name = displayName ?: email?.substringBefore('@')?.replaceFirstChar { it.uppercase() } ?: ""
        emit(HomeAvatar(name, photo.value))
    }
}
