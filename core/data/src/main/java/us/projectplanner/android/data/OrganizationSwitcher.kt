package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicInteger

/** A switch the person started: reopen [uid]'s session with [organizationId] as the explicit choice. */
data class SwitchTarget(val uid: String, val organizationId: String, val attempt: Int)

/**
 * iOS `queueOrganizationSwitch`: one switch at a time, started from Settings, a gate or a tapped push, and carried out by
 * the app root (`SessionViewModel` reopens the session with [target], so every gate runs again for that organisation and
 * every view model of the old one is cleared). Before anything changes, [request] asks the rulebook-backed
 * [SessionRepository.switchCheck]; a refused switch changes nothing. Switching writes nothing to Firestore (RULEBOOK §14
 * "Switching organisation is per device"): the choice is remembered on this phone only, by the rulebook's
 * `chooseSessionOrganization` `persistOrganizationId`.
 */
class OrganizationSwitcher(private val sessions: SessionRepository) {
    private val attempts = AtomicInteger(0)
    private val current = MutableStateFlow<SwitchTarget?>(null)

    /** The switch the session is being opened for, until the next sign-out. */
    val target: StateFlow<SwitchTarget?> = current.asStateFlow()

    suspend fun request(uid: String, organizationId: String): SessionRepository.SwitchCheck {
        val check = sessions.switchCheck(uid, organizationId)
        if (check is SessionRepository.SwitchCheck.Allowed) {
            current.value = SwitchTarget(uid, check.organizationId, attempts.incrementAndGet())
        }
        return check
    }

    /** Signed out: the next person starts from their own remembered or document organisation. */
    fun clear() {
        current.value = null
    }
}
