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

private fun notRead(empty: Boolean, failedSources: Int, serverAnswered: Boolean): NotRead? = when {
    !empty -> null
    failedSources > 0 -> NotRead.FAILED
    !serverAnswered -> NotRead.WAITING
    else -> null
}

/** A list made from several [reads], with nothing in it: one of them not read is enough not to know. A failed one is said first. */
internal fun notReadAmong(vararg reads: PlannedRows): NotRead? = reads.mapNotNull { it.notRead() }.maxOrNull()
