package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.leaveSpanText
import us.projectplanner.android.rulebook.timesheetChangeDayLabel

/** Why a change was not saved, as the app says it under "Change not saved" when no page is left to say it on. */
sealed interface LateReason {
    /** The rulebook's words for a booking (`LATE_REFUSAL_MESSAGE`): "... Please check the booking and try again." */
    data object Booking : LateReason

    /** The same words, under whose booking and which day ("Sam Lee, Wed 9 Dec"): another booking may be open by then. */
    data class BookingOf(val about: String) : LateReason

    /** The words the page itself would have shown; [about]: what the change was about, as it is called on the page. */
    data class Words(val text: String, val about: String? = null) : LateReason

    /** The same, where the page's words are the app's own: the string [id], round the [detail] it takes. */
    data class Own(val id: Int, val about: String? = null, val detail: String? = null) : LateReason

    /** No rulebook answer: "Couldn't load the rules — try again". */
    data class NoRules(val about: String? = null) : LateReason

    /**
     * The change did go through, with a warning to read (a signed timesheet's day), or part of it can have (a catalogue
     * upload), or its page went before it had, and another form of it may be open by now: its page's own title, the string
     * [title], in place of "Change not saved" (iOS `OfflineStatusBanner`'s app-wide "Booking deleted"). [note]: a string to say
     * under [text].
     */
    data class Warning(val title: Int, val text: String, val note: Int? = null) : LateReason
}

/**
 * What was not saved and has no page to say it: a booking write the server refused after its wait had run out (the save
 * already showed "Pending sync"), and a save that ended refused, or failed, once its page had been left. iOS posts
 * `SDKPendingWrites.lateRefusalNotification` and shows its app-wide "Change not saved" alert once; the app's alert host
 * says each [LateReason] waiting here once, the same one never twice in a row. One per app ([BookingSaver]'s
 * `lateRefusal`).
 */
class LateRefusals(
    /** The account signed in now; null: not checked. */
    private val signedInUid: (() -> String?)? = null,
    /** The organisation open now; null when not known (between two sessions, say). */
    private val openOrganizationId: () -> String? = { null },
) {
    private val unseen = MutableStateFlow<List<LateReason>>(emptyList())

    /** Who asked for a save, and in which organisation. */
    private data class Asked(val uid: String, val organizationId: String)

    /** Who asked for each of [unseen] and where, for [opened]. */
    private val askedIn = java.util.concurrent.ConcurrentHashMap<LateReason, Asked>()

    /** Asked in a company that is not the open one: said once that person opens it again ([opened]), as it names its people and jobs. */
    private val elsewhere = MutableStateFlow<List<Pair<Asked, LateReason>>>(emptyList())

    /** What has not been said yet, oldest first. */
    val pending: StateFlow<List<LateReason>> = unseen.asStateFlow()

    /**
     * A save made in [session] did not go through once its page had been left. Not told to another account that has signed in
     * since; with another company opened since, told when its own is opened again.
     */
    fun refusedFor(session: Session, why: LateReason = LateReason.Booking) = refusedFor(session.uid, session.organizationId, why)

    /** The same for a save made by [uid] in the company [organizationId]. */
    fun refusedFor(uid: String, organizationId: String, why: LateReason) {
        if (signedInUid != null && signedInUid.invoke() != uid) return
        val asked = Asked(uid, organizationId.trim())
        if (anotherOrganizationIsOpen(asked.organizationId)) return keepFor(asked, why)
        if (why != LateReason.Booking) askedIn[why] = asked
        add(why)
    }

    /**
     * [organizationId] is open now: what its own saves left to be said is said, and what another company's did waits until that
     * one is open, as in [refusedFor]; both only to the person who asked. The rulebook's own sentence names nobody, and stays.
     */
    fun opened(organizationId: String) {
        val open = organizationId.trim()
        fun Asked.isHere() = this.organizationId == open && (signedInUid == null || signedInUid.invoke() == uid)
        for (why in unseen.value) askedIn[why]?.takeUnless { it.isHere() }?.let { asked ->
            told(why)
            keepFor(asked, why)
        }
        val kept = elsewhere.value.filter { it.first.isHere() }
        elsewhere.update { it - kept.toSet() }
        for ((asked, why) in kept) {
            if (why != LateReason.Booking) askedIn[why] = asked
            add(why)
        }
    }

    private fun keepFor(asked: Asked, why: LateReason) = elsewhere.update { if (asked to why in it) it else it + (asked to why) }

    /** As [BookingSaver]'s own check: the save's organisation and the open one, trimmed, both known and different. */
    private fun anotherOrganizationIsOpen(asked: String): Boolean {
        val open = openOrganizationId()?.trim().orEmpty()
        return open.isNotEmpty() && asked.isNotEmpty() && open != asked
    }

    private fun add(why: LateReason) = unseen.update { if (why in it) it else it + why }

    /** [why] was read: the next one, when there is one, is said after it. */
    fun told(why: LateReason) = unseen.update { it - why }

    /** Nothing waits any more (somebody else signs in). */
    fun shown() {
        elsewhere.value = emptyList()
        unseen.value = emptyList()
    }
}

/**
 * Tells [refusals] of a booking the server refused after its wait had run out, named as Edit booking names it (its "Booking
 * not saved"): whose it is and which day. Told as [LateRefusals.refusedFor]: to the person who saved it, in its company.
 */
class LateBookingRefusals(
    private val engine: RulebookEngine,
    private val refusals: LateRefusals,
    /** Outlives the page, and the save, which is over by then. */
    private val scope: CoroutineScope,
) {
    /** [who]: the person's or firm's name; [dayKey]'s words are `timesheetChangeDayLabel`'s. What is not known is left out. */
    fun refused(session: Session, who: String?, dayKey: String) {
        scope.launch { refused(session, engine.named(AskedBooking(who, dayKey))) }
    }

    /** The same, already named; blank: the rulebook's words alone. */
    fun refused(session: Session, about: String) =
        refusals.refusedFor(session, if (about.isBlank()) LateReason.Booking else LateReason.BookingOf(about))

    /** A change to somebody's annual leave, named the same way; its days are `leaveSpanText`'s ("Mon 8 Dec – Fri 12 Dec"). */
    fun refused(leave: LateLeave) {
        scope.launch {
            val days = leave.record?.let { engine.leaveSpanText(it) }
            val about = listOfNotNull(leave.who?.trim(), days).filter { it.isNotEmpty() }.joinToString(", ")
            refusals.refusedFor(leave.uid, leave.organizationId, if (about.isEmpty()) LateReason.Booking else LateReason.BookingOf(about))
        }
    }
}

/**
 * A change to annual leave the server refused after its wait had run out: [uid] made it, in the company [organizationId]; [who]
 * is the name of the person whose leave it is, [record] that leave's days (null: an adjustment, which has none).
 */
data class LateLeave(val uid: String, val organizationId: String, val who: String?, val record: JsonObject? = null)

/** Whose booking and which day: "Sam Lee, Wed 9 Dec" (`timesheetChangeDayLabel`). What is not known is left out. */
private suspend fun RulebookEngine.named(booking: AskedBooking): String =
    listOfNotNull(booking.who?.trim(), timesheetChangeDayLabel(booking.dayKey)).filter { it.isNotEmpty() }.joinToString(", ")

/**
 * Each of [bookings] on its own line, as several refused late are said; one the [said] words name already (`bookingSaveOutcome` with
 * its label, 1.200.0) with its day alone, or not at all when they give that too. Null: none is known, or they are too many to read out.
 */
private suspend fun RulebookEngine.namedEach(bookings: List<AskedBooking>, said: String?): String? =
    if (bookings.size > MOST_NAMED) null else bookings.map { booking ->
        val label = booking.label?.takeIf { said != null && it in said }
        if (label == null) named(booking) else timesheetChangeDayLabel(booking.dayKey)?.takeUnless { it in label }.orEmpty()
    }.filter { it.isNotEmpty() }.distinct().joinToString("\n").ifEmpty { null }

private const val MOST_NAMED = 10

/**
 * What the app says of a booking save whose page has been left, in the words the page would have shown (`bookingSaveOutcome`),
 * under the bookings that were not saved, as far as the words do not name them. Null: everything asked for was saved. Asked once the page's own work may have been
 * stopped, so it is not stopped with it.
 */
suspend fun BookingSaveReport.lateReason(engine: RulebookEngine): LateReason? = lateReason(engine, outcome, notSaved)

/** The same for a firm's booking. */
suspend fun SubcontractorSaveReport.lateReason(engine: RulebookEngine): LateReason? = lateReason(engine, outcome, notSaved)

private suspend fun lateReason(engine: RulebookEngine, outcome: BookingSaveOutcome, notSaved: List<AskedBooking>): LateReason? {
    if (!outcome.leavesSomethingUnsaved) return null
    val said = (outcome as? BookingSaveOutcome.Finished)?.takeUnless { it.rulesUnavailable }?.text?.message
    return outcome.lateReason(withContext(NonCancellable) { engine.namedEach(notSaved, said) })
}

/**
 * [BookingSaveReport.lateReason], with the bookings [about] already named. A plan that could not book yet has no page left to
 * decide on: the rulebook's "Please check the booking and try again."
 */
fun BookingSaveOutcome.lateReason(about: String? = null): LateReason? = if (!leavesSomethingUnsaved) null else when (this) {
    is BookingSaveOutcome.Finished -> when {
        rulesUnavailable -> LateReason.NoRules(about)
        // Part of it was saved: the title says so ("Some bookings not saved"), which "Change not saved" does not.
        text.kind == BookingSaveOutcomeText.SAVED_WITH_PROBLEM -> LateReason.Words(text.message, about = listOfNotNull(text.title, about).joinToString("\n"))
        else -> LateReason.Words(text.message, about)
    }
    is BookingSaveOutcome.NotReady -> about?.let(LateReason::BookingOf) ?: LateReason.Booking
    BookingSaveOutcome.RulesUnavailable, BookingSaveOutcome.Unworded -> LateReason.NoRules(about)
}
