package us.projectplanner.android.data

/**
 * One [T] for the signed-in person in the open organisation, made on first use and given again until the session
 * changes. Another account or another organisation (a company switch) gets a new one, so a session's listeners are never
 * handed to another company. Plumbing only. The holder lives in the session's view-model store (`SessionDataViewModel`),
 * which is cleared on sign-out, a gate closing or a switch, and its scope then stops every listener its [T]s opened.
 */
class SessionKeyed<T : Any>(private val make: (Session) -> T) {
    private var opened: Pair<String, T>? = null

    @Synchronized
    fun get(session: Session): T {
        val key = "${session.uid}/${session.organizationId}"
        opened?.takeIf { it.first == key }?.let { return it.second }
        return make(session).also { opened = key to it }
    }
}
