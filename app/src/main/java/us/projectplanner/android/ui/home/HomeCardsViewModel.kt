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
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.projectplanner.android.R
import us.projectplanner.android.data.HomeCardsData
import us.projectplanner.android.data.HomeCardsState
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.OnboardingDismisser
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SignedInPerson
import us.projectplanner.android.data.signedInPerson
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.safeExternalUrl
import us.projectplanner.android.rulebook.settingsHeaderText
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.nav.SaysWhatFailed
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/** Why Getting started's Hide did not hide the card (shown under the items, as iOS `hideError`). */
enum class HideProblem {
    /** The server refused it: "Could not hide the card. Try again." (iOS wording). */
    NotHidden,

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    RulesUnavailable,
}

/** The card's own words, for the app to say. */
internal fun HideProblem.late(): LateReason = when (this) {
    HideProblem.NotHidden -> LateReason.Own(R.string.home_getting_started_hide_failed)
    HideProblem.RulesUnavailable -> LateReason.NoRules()
}

/** The Home avatar: the person's letters ([homeInitials]) and safe photo URL. */
data class HomeAvatar(val initials: String, val photoUrl: String?)

/**
 * Home's letters as the iPhone (`HomeView.profileInitials`) and the website (`UserAvatar`) draw them: the first letter of
 * the first name and of the surname, with neither of them the email's first two. Display only: the rulebook gives none
 * for this circle (known issue #167).
 */
internal fun homeInitials(person: SignedInPerson, email: String?): String =
    listOf(person.firstName, person.surname).joinToString("") { it.orEmpty().trim().take(1) }
        .ifEmpty { email.orEmpty().trim().take(2) }
        .uppercase()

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
 * The avatar of [person]: [homeInitials] and the `safeExternalUrl` photo the Settings hub shows. Null without the
 * rulebook's answer.
 */
internal suspend fun homeAvatar(engine: RulebookEngine, person: SignedInPerson, email: String?): HomeAvatar? {
    val photo = engine.safeExternalUrl(person.photoUrl) ?: return null
    return HomeAvatar(homeInitials(person, email), photo.value)
}

/**
 * Home's admin cards ([HomeCardsData]) and the avatar that opens the profile page. iOS: `HomeView` with
 * `GettingStartedHomeCard`, `OrgComplianceHomeReminderCard` and the header's `ProfilePhotoAvatar`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HomeCardsViewModel @Inject constructor(private val dismisser: OnboardingDismisser) : ViewModel(), SaysWhatFailed {
    private val data = MutableStateFlow<HomeCardsData?>(null)

    /** [signedInPerson] of the open session, with what [homeAvatar] needs beside it. */
    private class Me(val engine: RulebookEngine, val email: String?, val live: Flow<SignedInPerson>)

    private val me = MutableStateFlow<Me?>(null)
    private val _emailGreeting = MutableStateFlow<String?>(null)
    private var session: Session? = null

    private val _hideProblem = MutableStateFlow<HideProblem?>(null)

    /** The last Hide's problem, null when there is none (cleared by the next Hide). */
    val hideProblem: StateFlow<HideProblem?> = _hideProblem.asStateFlow()

    /** Said over the app when it comes once another tab is open ([SaysWhatFailed]): Hide's line, under the card that came back. */
    override val failed: Flow<LateReason?> get() = _hideProblem.map { it?.late() }

    override fun failedTold() {
        _hideProblem.value = null
    }

    val cards: StateFlow<HomeCardsState> = data
        .flatMapLatest { it?.state ?: flowOf(HomeCardsState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeCardsState.Loading)

    /** The signed-in person's name and photo, live; null until Home opens. */
    val person: StateFlow<SignedInPerson?> = me
        .flatMapLatest { it?.live ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val avatar: StateFlow<HomeAvatar?> = person
        .mapLatest { now ->
            val asked = me.value
            if (now == null || asked == null) null else homeAvatar(asked.engine, now, asked.email)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The greeting's name for an account with no first name ([greetingFromEmail]), null until the rulebook answers. */
    val emailGreeting: StateFlow<String?> = _emailGreeting.asStateFlow()

    fun open(session: Session, shared: SessionDataViewModel) {
        if (data.value != null) return
        val cards = HomeCardsData(shared.engine, shared.organization(session), shared.listener, session, hidden = dismisser.hidden)
        this.session = session
        data.value = cards
        me.value = Me(shared.engine, session.email ?: session.user.text("email"), signedInPerson(shared.engine, shared.listener, session))
        viewModelScope.launch { _emailGreeting.value = greetingFromEmail(shared.engine, session) }
    }

    /**
     * The confirm's Hide (iOS `GettingStartedHomeCard.hide`): the card hides as soon as the write is handed to Firestore
     * and is never waited on; the server's answer plays the haptic, and a refusal brings the card back with the iOS words.
     */
    fun hide() {
        val cards = data.value ?: return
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
        data.value?.retry()
    }
}
