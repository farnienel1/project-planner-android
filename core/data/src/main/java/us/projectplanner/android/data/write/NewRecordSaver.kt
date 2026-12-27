package us.projectplanner.android.data.write

import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.NewRecordOutcome
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.ServerCopy
import us.projectplanner.android.rulebook.ServerCopyState
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.newRecordSaveOutcome
import us.projectplanner.android.rulebook.text

/**
 * A new document of one form ([NewRecordSaver.save]).
 *
 * @property form what the form makes: the same words are the same document until its answer was seen.
 * @property folder `organizations/{orgId}/{collection}`.
 * @property fields the rulebook's fields: written, and compared with what the server has.
 * @property lookBy how it is looked for on the server; null: by its id.
 * @property id the document's id, where the form made it itself; null: it is made here.
 * @property changedLater the security rules let others change the document once it is there: a second send may never write over it.
 */
data class NewRecord(
    val form: String,
    val folder: String,
    val fields: JsonObject,
    val uid: String,
    val withMetadata: Boolean,
    val serverTimeFields: List<String>,
    val lookBy: LookBy? = null,
    val id: String? = null,
    val changedLater: Boolean = false,
)

/** What one press came to. */
sealed interface NewRecordSave {
    /** No rulebook answer: nothing is known, and nothing was written unless an earlier press wrote it. */
    data object RulesUnavailable : NewRecordSave

    /** The writer refused it before anything was sent (a programming mistake). */
    data object NotAllowed : NewRecordSave

    /**
     * `newRecordSaveOutcome`'s [outcome] for the document [id].
     *
     * @property stored what the server has, once it is saved.
     * @property kept the late answer to an earlier press: this press wrote nothing.
     */
    class Answer internal constructor(
        val outcome: NewRecordOutcome,
        val id: String,
        val stored: JsonObject? = null,
        val kept: Boolean = false,
        private val onSeen: () -> Unit = {},
        private val running: (suspend () -> Answer?)? = null,
    ) : NewRecordSave {
        val saved: Boolean get() = outcome == NewRecordOutcome.SAVED || outcome == NewRecordOutcome.OTHER_SAVED

        /** Somebody saw this answer: the next press of the form is a new document. Until then that press gets this answer. */
        fun seen() = onSeen()

        /** After [NewRecordOutcome.UNKNOWN]: waits for the server's late answer. Null when none is coming. */
        suspend fun later(): Answer? = running?.invoke()
    }
}

/**
 * Saves a NEW document that the security rules let the app add but never change: an annual leave adjustment, a saved
 * claim or overtime report, a report about a file (RULEBOOK §1 "A save whose answer was lost", 1.186.0). When the answer
 * is lost, Firestore sends the write again and the rules refuse the second one, so a refusal alone never means "not
 * saved": the server's copy is read ([FirestoreWriter.serverCopy]) and `newRecordSaveOutcome` says what it means.
 *
 * The id is made here once for [NewRecord.form] (or by the form: [NewRecord.id]) and kept until its answer was seen ([NewRecordSave.Answer.seen]), so
 * pressing again writes the same document and never a second one. An answer nobody saw (it came after the wait, or the
 * page had closed) is kept with the id: the next press gets it and writes nothing. A document the server says is not
 * there keeps nothing. There is no time limit, but it is kept in memory, as on the website: an app closed by the phone
 * starts with a new id.
 *
 * One for the whole app: a page that is closed and opened again must find its form's id here.
 */
class NewRecordSaver(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    /** Outlives every page: a press waits here for its answer after its page has gone. */
    private val scope: CoroutineScope,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
    /** The longest a press waits, its look at the server included (the website's 15 seconds). */
    private val waitMillis: Long = FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS,
    /** Waits until there is a signal; false: this account is not the one signed in any more. Null: not known here. */
    private val signalBack: (suspend (uid: String) -> Boolean)? = null,
) {
    /** A form's document: [known] what is saved, once that is known; [told] whether `onSaved` has run for it. */
    private class OpenForm(val id: String) {
        var known: JsonObject? = null
        var told = false
    }

    private val open = HashMap<String, OpenForm>()

    /** What one write came to once the server had been looked at; [stored] with a saved one. */
    private class Settled(val outcome: NewRecordOutcome?, val stored: JsonObject? = null, val refused: NewRecordSave? = null)

    /**
     * Writes [record], or gives the answer nobody has seen yet to an earlier press of the same form. [onSaved] runs once
     * for each document known to be saved, also when that is known only after the page has gone; the press does not wait
     * for it.
     */
    suspend fun save(record: NewRecord, onSaved: suspend (NewRecordSave.Answer) -> Unit = {}): NewRecordSave {
        val key = keyOf(record)
        val mine = synchronized(open) { open.getOrPut(key) { OpenForm(record.id ?: newId()) } }
        keptAnswer(key, mine, record)?.let { return it }
        val running = scope.async {
            attempt(record, mine.id).also { settled ->
                val answer = answerOf(settled, key, mine) as? NewRecordSave.Answer ?: return@also
                if (answer.saved) {
                    val first = synchronized(open) {
                        mine.known = answer.stored
                        !mine.told.also { mine.told = true }
                    }
                    if (first) scope.launch { onSaved(answer) }
                } else if (answer.outcome == NewRecordOutcome.NOT_SAVED) {
                    drop(key, mine)
                }
            }
        }
        val settled = withTimeoutOrNull(waitMillis) { running.await() } ?: answered(running)
        if (settled != null && settled.outcome != NewRecordOutcome.UNKNOWN) return answerOf(settled, key, mine)
        // Not known by this press: an earlier one's answer may have come meanwhile.
        keptAnswer(key, mine, record)?.let { return it }
        val late = suspend { (answerOf(running.await(), key, mine) as? NewRecordSave.Answer)?.takeIf { it.outcome != NewRecordOutcome.UNKNOWN } }
        return NewRecordSave.Answer(NewRecordOutcome.UNKNOWN, mine.id, running = late.takeIf { settled == null })
    }

    /**
     * Saves somebody's own report, the frozen copy that is written once (`payeClaimReports`, `overtimeReports`): the same
     * [snapshot] is the same report. Looked for by its `userId`.
     */
    suspend fun saveOwnReport(folder: String, snapshot: JsonObject, uid: String): NewRecordSave = save(ownReport(folder, snapshot, uid))

    /** The document of an earlier press for the same report whose answer nobody has seen: it may be saved already. Null: there is none. */
    fun unseenOwnReport(folder: String, snapshot: JsonObject, uid: String): String? = synchronized(open) { open[keyOf(ownReport(folder, snapshot, uid))]?.id }

    private fun ownReport(folder: String, snapshot: JsonObject, uid: String) = NewRecord(
        form = snapshot.toString(), folder = folder, fields = snapshot, uid = uid, withMetadata = true,
        serverTimeFields = listOf("generatedAt"), lookBy = LookBy("userId", snapshot.text("userId").orEmpty()),
    )

    private fun keyOf(record: NewRecord) = "${record.uid}|${record.folder}|${record.form}"

    /** The answer to an earlier press that nobody has seen: compared with what this press asks for. Null: there is none. */
    private suspend fun keptAnswer(key: String, mine: OpenForm, record: NewRecord): NewRecordSave? {
        val stored = synchronized(open) { mine.known } ?: return null
        val outcome = engine.newRecordSaveOutcome(record.fields, ServerCopy(ServerCopyState.FOUND, stored)) ?: return NewRecordSave.RulesUnavailable
        return NewRecordSave.Answer(outcome, mine.id, stored, kept = true, onSeen = { drop(key, mine) })
    }

    private fun answerOf(settled: Settled, key: String, mine: OpenForm): NewRecordSave =
        settled.refused ?: settled.outcome?.let { NewRecordSave.Answer(it, mine.id, settled.stored, onSeen = { drop(key, mine) }) } ?: NewRecordSave.RulesUnavailable

    private fun drop(key: String, mine: OpenForm) {
        synchronized(open) { if (open[key] === mine) open.remove(key) }
    }

    /** Sends the write, waits for its answer however long, and looks at the server after anything but a yes. */
    private suspend fun attempt(record: NewRecord, id: String): Settled {
        val path = "${record.folder}/$id"
        if (record.changedLater) return attemptUnlessThere(record, path)
        val late = LateServerAnswer()
        var sent = false
        try {
            val result = writer.create(
                path, record.fields, record.uid, SyncWriteTrigger.USER_ACTION, record.withMetadata,
                serverTimeFields = record.serverTimeFields, wait = null, onSettledAfterTimeout = late.onSettled,
                onSending = { sent = true }, looksBack = false,
            )
            val saved = result == WriteResult.Saved || (result == WriteResult.PendingSync && late.await() == null)
            if (saved) return Settled(NewRecordOutcome.SAVED, record.fields)
            if (!sent) return Settled(null, refused = if (result == WriteResult.RulesUnavailable) NewRecordSave.RulesUnavailable else NewRecordSave.NotAllowed)
            val copy = writer.serverCopy(path, record.lookBy)
            return Settled(engine.newRecordSaveOutcome(record.fields, copy), copy.fields)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Not taken by Firestore: it never left this phone. Sent, and the look went wrong: nobody can say yet.
            return Settled(if (sent) NewRecordOutcome.UNKNOWN else NewRecordOutcome.NOT_SAVED)
        }
    }

    /** [attempt] for a record that is [NewRecord.changedLater]: what an earlier press stored, changed since or not, is the answer. */
    private suspend fun attemptUnlessThere(record: NewRecord, path: String): Settled {
        val copy = when (val result = writer.createUnlessThere(path, record.fields, record.uid, SyncWriteTrigger.USER_ACTION, record.withMetadata, record.serverTimeFields)) {
            TransactionResult.RulesUnavailable -> return Settled(null, refused = NewRecordSave.RulesUnavailable)
            TransactionResult.NotAllowed -> return Settled(null, refused = NewRecordSave.NotAllowed)
            is TransactionResult.Committed -> ServerCopy(ServerCopyState.FOUND, result.value ?: return Settled(NewRecordOutcome.SAVED, record.fields))
            is TransactionResult.Failed -> lookFor(record, path)
        }
        return Settled(engine.newRecordSaveOutcome(record.fields, copy), copy.fields)
    }

    /** What the server has at [path]; not reached, once more when the signal is back, as Firestore has nothing of it left to answer. */
    private suspend fun lookFor(record: NewRecord, path: String): ServerCopy {
        val copy = writer.serverCopy(path, record.lookBy)
        return if (copy.state == ServerCopyState.UNREACHED && signalBack?.invoke(record.uid) == true) writer.serverCopy(path, record.lookBy) else copy
    }

    /** The answer came at the very moment the wait ran out: it is the answer. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun answered(running: Deferred<Settled>): Settled? = if (running.isCompleted) running.getCompleted() else null
}
