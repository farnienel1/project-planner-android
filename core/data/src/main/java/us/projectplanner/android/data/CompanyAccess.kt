package us.projectplanner.android.data

/** What the server says of a person in one of their companies that is not open on this phone ([CompanyAccessReader]). */
sealed interface CompanyAccess {
    /** It opens for them. [session]: who they are there now. Nothing on the phone changes company. */
    data class Opens(val session: Session) : CompanyAccess

    /** It does not open for them now: they were taken off it or deactivated there, or it is deleted or has lapsed. */
    data object Closed : CompanyAccess

    /** The server or the rulebook gave no answer, or the person has not accepted the terms yet. */
    data object NotKnown : CompanyAccess
}

/**
 * Reads whether a company opens for a person while another one is open, for what waits on this phone for it
 * ([SiteAuditSender]; known issue #1391). The steps and the rulebook answers are [SessionRepository.reopen]'s, as
 * [SessionAccessWatch] asks them; nothing this phone remembers is read or changed. Only the server's word counts.
 */
class CompanyAccessReader(
    private val reader: DocumentReader,
    /** [SessionRepository.reopen]. */
    private val reopen: suspend (user: SignedInUser, organizationId: String?, documents: DocumentReader) -> SessionGate,
) {
    suspend fun read(user: SignedInUser, organizationId: String): CompanyAccess {
        val server = ServerDocuments(reader, "organizations/$organizationId")
        return when (val gate = reopen(user, organizationId, server)) {
            // The rulebook chose another company: they are not a member of this one any more.
            is SessionGate.Open -> if (gate.session.uid == user.uid && gate.session.organizationId == organizationId) CompanyAccess.Opens(gate.session) else CompanyAccess.Closed
            // Its rules refuse somebody taken off a company its document, which leaves the gate with nothing to read.
            is SessionGate.Unreadable -> if (server.companyRefused) CompanyAccess.Closed else CompanyAccess.NotKnown
            is SessionGate.LegalTerms, is SessionGate.OrganizationRefused, SessionGate.RulesUnavailable -> CompanyAccess.NotKnown
            is SessionGate.Deactivated, is SessionGate.OrganizationDeleted, is SessionGate.SubscriptionLapsed, is SessionGate.TrialBlocked,
            SessionGate.NoOrganization, is SessionGate.OrganizationNotFound,
            -> CompanyAccess.Closed
        }
    }

    /** [reader] without this phone's own copies: one of those may still say what the company has since taken away. */
    private class ServerDocuments(private val reader: DocumentReader, private val company: String) : DocumentReader {
        /** The security rules refused the [company]'s document, as opposed to no answer. */
        var companyRefused = false
            private set

        override suspend fun serverThenCache(path: String): DocumentRead = noted(path, reader.serverThenCache(path)).let {
            if (it is DocumentRead.Found && it.fromCache) DocumentRead.Failed(IllegalStateException("the server did not answer for $path")) else it
        }

        override suspend fun serverOnly(path: String): DocumentRead = noted(path, reader.serverOnly(path))

        private fun noted(path: String, read: DocumentRead): DocumentRead = read.also { if (path == company && it is DocumentRead.Failed) companyRefused = it.refused }
    }
}
