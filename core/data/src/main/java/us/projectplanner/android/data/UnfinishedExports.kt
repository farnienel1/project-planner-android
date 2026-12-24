package us.projectplanner.android.data

/**
 * The timesheet export this phone has not finished, for each account and organisation (web `exportDelivery.ts` keeps the same
 * in the browser): written before the first sheet is stamped and removed when the run has said what it came to. One still
 * here when User timesheets opens means the app was closed on the way, so some PDFs or the email may not have gone.
 *
 * Names only: no pay and no document. Everything goes at sign-out. The app keeps it in its own preferences file; a fake in tests.
 */
interface UnfinishedExports {
    /** Saved for good when it returns: the app may be closed straight after. */
    fun start(owner: String, names: List<String>)
    fun end(owner: String)

    /** Whose timesheets the unfinished export held, or null. */
    fun names(owner: String): List<String>?
    fun clear()

    companion object {
        /** One person in one organisation. */
        fun owner(session: Session) = "${session.uid}/${session.organizationId}"
    }
}
