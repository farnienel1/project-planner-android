package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import us.projectplanner.android.rulebook.ReplaceSignedQuestion

/**
 * The question before a Replace of a booking on a signed timesheet (`bookingReplaceSignedTimesheetQuestion`, rulebook 1.190.0,
 * point 4), asked over the app as the website's own browser question is: whichever page the save was started on, and also once that
 * page has been left. [BookingSaver] waits for the answer with nothing written yet. One per app, as its saves run one at a time.
 */
class ReplaceQuestions {
    class Asked internal constructor(val question: ReplaceSignedQuestion) {
        internal val answer = CompletableDeferred<Boolean>()
    }

    private val asked = MutableStateFlow<Asked?>(null)

    /** The question on screen. */
    val open: StateFlow<Asked?> = asked.asStateFlow()

    /** Whether the person said to replace anyway. */
    suspend fun ask(question: ReplaceSignedQuestion): Boolean {
        val mine = Asked(question)
        asked.value = mine
        try {
            return mine.answer.await()
        } finally {
            asked.update { if (it === mine) null else it }
        }
    }

    /** One of its two buttons. */
    fun answer(to: Asked, replace: Boolean) {
        to.answer.complete(replace)
    }

    /** The session it was asked in is over: nobody is there to say yes, so nothing is replaced. */
    fun giveUp() {
        asked.value?.answer?.complete(false)
    }
}
