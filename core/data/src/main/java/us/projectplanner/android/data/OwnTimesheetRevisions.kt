package us.projectplanner.android.data

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.SavePlanWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.ownTimesheetRevisionCreateFields
import us.projectplanner.android.rulebook.textConstant

/** What starting an update to an exported timesheet came to. The screen words each one. */
sealed interface OwnRevisionOutcome {
    /** The update is there to be signed: made now, or open already (on another device, or by a press whose answer was lost). */
    data class Open(val documentId: String, val created: Boolean) : OwnRevisionOutcome

    /** Offline: `OFFLINE_ONLINE_ONLY_MESSAGE` (signing is online only). Nothing written. */
    data class Offline(val message: String) : OwnRevisionOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : OwnRevisionOutcome

    /** The version is not exported any more, or gone (`TIMESHEET_REVISION_NOT_EXPORTED_MESSAGE`). Nothing written. */
    data class Refused(val message: String) : OwnRevisionOutcome

    /** Another press is still being answered: this one did nothing. */
    data object AlreadyRunning : OwnRevisionOutcome

    /** The server refused it or it could not be sent; [message] is why in the rulebook's words, if it has any. */
    data class Failed(val message: String?) : OwnRevisionOutcome
}

/**
 * "Correct this timesheet" on the person's own exported sheet once an update is due (parity A65, RULEBOOK §8 1.55.0; web
 * `createTimesheetRevision` with `writerIsSubject`, iOS `MyTimesheetView.createRevisionAndOpen`). One transaction reads the exported
 * version again and the document the update would be; the update is written whole, as `timesheetRevisionCreateFields` says, with
 * the server's `revisionCreatedAt` and `writeMetadataFields(uid, 'android')`. Nothing else is written, and the exported version
 * never changes. An update that is there already is opened, never written again, so a second press (or a run Firestore repeats
 * because an answer was lost) makes no second one.
 */
class OwnTimesheetRevisions(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val gate: OfflineGate,
    private val online: StateFlow<Boolean>,
    private val scope: CoroutineScope,
) {
    private val running = AtomicBoolean(false)

    private sealed interface Step {
        data class Open(val documentId: String, val created: Boolean) : Step
        data object NotExported : Step
    }

    /** [exportedDocumentId]: the pay run's latest version, exported (`canCreateTimesheetRevision` allowed it on the page). */
    suspend fun start(session: Session, exportedDocumentId: String): OwnRevisionOutcome {
        if (!running.compareAndSet(false, true)) return OwnRevisionOutcome.AlreadyRunning
        // In the app's scope: leaving the page does not stop it half way.
        return scope.async {
            try {
                make(session, exportedDocumentId)
            } finally {
                running.set(false)
            }
        }.await()
    }

    private suspend fun make(session: Session, exportedDocumentId: String): OwnRevisionOutcome {
        when (val g = gate.gate(ACTION, online.value)) {
            is ActionGate.Disabled -> return OwnRevisionOutcome.Offline(g.message)
            ActionGate.RulesUnavailable -> return OwnRevisionOutcome.RulesUnavailable
            ActionGate.Enabled -> Unit
        }
        val notExported = engine.textConstant("TIMESHEET_REVISION_NOT_EXPORTED_MESSAGE") ?: return OwnRevisionOutcome.RulesUnavailable
        fun path(id: String) = "organizations/${session.organizationId}/settings/$id"
        val result = writer.transaction<Step>(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(path(exportedDocumentId)) ?: return@transaction Step.NotExported
            val made = (engine.ownTimesheetRevisionCreateFields(exportedDocumentId, stored, session.uid) ?: noAnswer()).value
                ?: return@transaction Step.NotExported
            if (read(path(made.documentId)) != null) return@transaction Step.Open(made.documentId, created = false)
            fun texts(list: List<String>) = JsonArray(list.map(::JsonPrimitive))
            // The plan's own shape, so every copied time is written back to the nanosecond: the rules compare each one.
            val write = SavePlanWrite.from(JsonObject(mapOf(
                "update" to made.fields,
                "timestampFields" to texts(made.timestampFields),
                "deleteKeys" to JsonArray(emptyList()),
                "serverTimestampFields" to texts(made.serverTimestampFields - UPDATED_AT),
            )), { ms -> timestampOf(ms) }) { s, n -> timestamp(s, n) } ?: noAnswer()
            create(path(made.documentId), write.write.set, withMetadata = true, serverTimeFields = write.serverTimeFields, tokens = write.tokens)
            Step.Open(made.documentId, created = true)
        }
        return when (result) {
            is TransactionResult.Committed -> when (val step = result.value) {
                is Step.Open -> OwnRevisionOutcome.Open(step.documentId, step.created)
                Step.NotExported -> OwnRevisionOutcome.Refused(notExported)
            }
            is TransactionResult.Failed ->
                if (result.code == "unavailable") engine.offlineOnlineOnlyMessage()?.let(OwnRevisionOutcome::Offline) ?: OwnRevisionOutcome.RulesUnavailable
                else OwnRevisionOutcome.Failed(engine.failureWords(NotSaved.CORRECTION, result))
            else -> OwnRevisionOutcome.RulesUnavailable
        }
    }

    private companion object {
        /** The action signing a timesheet has in `OFFLINE_ACTIONS` ([OwnTimesheetSaver]). */
        const val ACTION = "approvals.timesheet_signing"

        /** The metadata writes it with the server's time already. */
        const val UPDATED_AT = "updatedAt"
    }
}
