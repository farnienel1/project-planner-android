package us.projectplanner.android.ui.reminders

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.reminders.LocalReminderPlanner
import us.projectplanner.android.data.reminders.LocalReminderSchedule
import us.projectplanner.android.data.reminders.ReminderOwner
import us.projectplanner.android.data.reminders.ReminderPlan
import us.projectplanner.android.data.reminders.ReminderSources
import us.projectplanner.android.ui.deadlines.jobLine
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.settings.accountData
import javax.inject.Inject

/** The reminders' plans for the open session ([LocalReminderPlanner]), over the session's own lists. */
@HiltViewModel
class LocalRemindersViewModel @Inject constructor(
    private val config: PlatformConfigRepository,
    val schedule: LocalReminderSchedule,
) : ViewModel() {
    fun plans(session: Session, shared: SessionDataViewModel): Flow<ReminderPlan> {
        val account = accountData(session, shared, config, viewModelScope)
        val sources = ReminderSources.of(shared.organization(session), account.storedUser, account.organizationDocument)
        return LocalReminderPlanner(shared.engine, shared.listener, session, sources, ::jobLine).plans
    }
}

/**
 * Keeps this phone's reminders as planned while a session is open (iOS `ContentView`, which plans them again when its
 * stores, the toggles or the company's settings change). Draws nothing.
 */
@Composable
internal fun LocalRemindersHost(session: Session, viewModel: LocalRemindersViewModel = hiltViewModel(key = "reminders")) {
    val shared: SessionDataViewModel = hiltViewModel()
    LaunchedEffect(session) {
        followReminders(ReminderOwner(session.uid, session.organizationId), viewModel.schedule) { viewModel.plans(session, shared) }
    }
}

/** Opens [schedule] for [owner], then keeps each plan. The first plans wait, so they never slow the first screen (as iOS). */
internal suspend fun followReminders(owner: ReminderOwner, schedule: LocalReminderSchedule, plans: () -> Flow<ReminderPlan>) {
    schedule.open(owner)
    delay(FIRST_PLAN_AFTER_MS)
    plans().collect { schedule.replace(owner, it.kind, it.reminders) }
}

private const val FIRST_PLAN_AFTER_MS = 10_000L
