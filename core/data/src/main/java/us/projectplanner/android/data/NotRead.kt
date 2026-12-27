package us.projectplanner.android.data

/**
 * Why nobody can say that a list with nothing in it is empty. A page never says "No … yet", and a figure never 0, while it has
 * one of these: "Not loaded yet", "Could not load this list" and "–" stand there instead (as Warnings and Home, known issue
 * 365). Read state only, no rule: what is in the list is still the rulebook's answer.
 */
enum class NotRead {
    /** Nothing is kept on this phone and the server has not answered: without a signal the list shows once it is back. */
    WAITING,

    /** The read failed or was refused, and nothing is kept on this phone. */
    FAILED,
}

/** Null: these rows were read (the server has answered, or this phone keeps some of them), so nothing in them is nothing. */
fun PlannedRows.notRead(): NotRead? = notRead(documents.isEmpty(), failedSources, serverAnswered)

/** As [PlannedRows.notRead]. */
fun Live.Rows.notRead(): NotRead? = notRead(items.isEmpty(), failedSources, serverAnswered)

/**
 * Why nobody can say that what is not among these rows is not there, however many others are: a page of one record never says
 * "not found" while it has one of these. Null: the server answered without it, so it is not there or not this person's to see.
 */
fun Live.Rows.missingNotRead(): NotRead? = notRead(empty = true, failedSources, serverAnswered && !moreToCome)

/** As [Live.Rows.missingNotRead]. */
internal fun PlannedRows.missingNotRead(): NotRead? = notRead(empty = true, failedSources, serverAnswered)

/** Why it is not there once the page has [waited] for the server as long as it does: not another wait, it could not be read. */
internal fun NotRead.after(waited: Boolean): NotRead = if (waited) NotRead.FAILED else this

/**
 * As [notRead], for a figure worked out from a whole list (a leave balance, the hours of a week): also while one of the list's
 * reads has said nothing yet, so that what is here is only a part of it.
 */
fun Live.Rows.wholeNotRead(): NotRead? = notRead() ?: NotRead.WAITING.takeIf { !everySourceSpoke }

private fun notRead(empty: Boolean, failedSources: Int, serverAnswered: Boolean): NotRead? = when {
    !empty -> null
    failedSources > 0 -> NotRead.FAILED
    !serverAnswered -> NotRead.WAITING
    else -> null
}

/** A list made from several [reads], with nothing in it: one of them not read is enough not to know. A failed one is said first. */
internal fun notReadAmong(vararg reads: PlannedRows): NotRead? = reads.mapNotNull { it.notRead() }.maxOrNull()

/** As [missingNotRead], for a record that may stand in any of these [reads]. */
internal fun missingNotReadAmong(vararg reads: PlannedRows): NotRead? = reads.mapNotNull { it.missingNotRead() }.maxOrNull()

/** As the other [notReadAmong], where the reads are one list to the person: null as soon as one of them has something in it. */
internal fun notReadAmong(vararg reads: Live.Rows): NotRead? = if (reads.any { it.items.isNotEmpty() }) null else reads.mapNotNull { it.notRead() }.maxOrNull()
