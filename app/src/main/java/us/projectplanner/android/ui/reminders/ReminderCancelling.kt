package us.projectplanner.android.ui.reminders

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import us.projectplanner.android.data.SwitchTarget
import us.projectplanner.android.data.reminders.LocalReminderSchedule
import us.projectplanner.android.data.reminders.ReminderOwner

/**
 * Cancels the phone's reminders on every sign-out, ours or Firebase's, and on every switch of company, whoever starts
 * it. Runs for the app's life in [scope]. At launch Firebase may say "nobody" before it has read the account, so only a
 * change from somebody to nobody (or to somebody else) is a sign-out.
 */
fun LocalReminderSchedule.cancelWithTheAccount(scope: CoroutineScope, uid: Flow<String?>, switches: Flow<SwitchTarget?>) {
    scope.launch {
        var last: String? = null
        uid.distinctUntilChanged().collect { now ->
            if (last != null && now != last) clear()
            last = now
        }
    }
    scope.launch { switches.filterNotNull().collect { keepOnly(ReminderOwner(it.uid, it.organizationId)) } }
}
