package us.projectplanner.android.data

import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.jobManagerUserIds
import us.projectplanner.android.rulebook.noticePersonName
import us.projectplanner.android.rulebook.parseJobs
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.variationAddedNotices
import us.projectplanner.android.rulebook.variationRenumberedNotices

/** Who hears about a variation change, told once it is saved. Returns at once and never holds up or fails the save. */
fun interface VariationNotices {
    /** "New variation added" for the saved [row]. */
    fun added(session: Session, job: VariationJob, row: JsonObject)

    /** "Variation numbers updated" on [job], whose name is the one stored on its variations ("" when none has one). */
    fun renumbered(session: Session, job: VariationJob) = Unit

    companion object {
        val None = VariationNotices { _, _, _ -> }
    }
}

/**
 * [VariationNotices] through the rulebook (RULEBOOK §22 "Notices", §13; iOS `NotificationService.notifyVariationAdded`,
 * `notifyVariationRenumbered`; web `createVariation`, `applyVariationOrder`, `changeVariationNumber`).
 * `variationAddedNotices` / `variationRenumberedNotices` decide who is told (admins and the job's own managers by
 * `receivesJobNotification`, never the person who did it) and the words. Kotlin gathers its inputs: the organisation's
 * people ([NoticeRosterSource]) and the job's managers' user ids (`jobManagerUserIds` over the job as the open session
 * holds it, else as stored). Each row is written by the notice writer every other notice uses ([NoticeRowWriter],
 * `notificationCreateDocument`), at a new document id. Best effort: no answer or no roster writes nothing.
 */
class VariationNotifier(
    private val engine: RulebookEngine,
    private val context: ReplaySessionContext,
    private val rosters: NoticeRosterSource,
    private val reader: DocumentReader,
    private val rows: NoticeRowWriter,
    private val scope: CoroutineScope,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
) : VariationNotices {

    override fun added(session: Session, job: VariationJob, row: JsonObject) = tell { sendAdded(session, job, row) }

    override fun renumbered(session: Session, job: VariationJob) = tell { sendRenumbered(session, job) }

    private fun tell(send: suspend () -> NoticeReport) {
        scope.launch {
            try {
                send()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Best effort, as web and iOS: the change is saved; its notice is not retried.
            }
        }
    }

    /** The rows for a new variation, written; what was written. */
    suspend fun sendAdded(session: Session, job: VariationJob, row: JsonObject): NoticeReport {
        val org = session.organizationId
        val roster = rosters.roster(org) ?: return NoticeReport(notWritten = 1)
        val managers = managerUserIds(session, job, roster) ?: return NoticeReport(rulesUnavailable = true)
        val notices = engine.variationAddedNotices(org, row, roster, managers, session.uid) ?: return NoticeReport(rulesUnavailable = true)
        return write(session, notices)
    }

    /** The rows for changed numbers, written, naming the person as every notice does (`noticePersonName`); what was written. */
    suspend fun sendRenumbered(session: Session, job: VariationJob): NoticeReport {
        val org = session.organizationId
        val roster = rosters.roster(org) ?: return NoticeReport(notWritten = 1)
        val managers = managerUserIds(session, job, roster) ?: return NoticeReport(rulesUnavailable = true)
        val name = engine.noticePersonName(session.user) ?: return NoticeReport(rulesUnavailable = true)
        val notices = engine.variationRenumberedNotices(org, job.id, job.name.ifBlank { null }, name, roster, managers, session.uid)
            ?: return NoticeReport(rulesUnavailable = true)
        return write(session, notices)
    }

    private suspend fun write(session: Session, notices: List<JsonObject>): NoticeReport {
        if (notices.isEmpty()) return NoticeReport()
        val inputs = notices.map { JsonObject(it + ("id" to JsonPrimitive(newId()))) }
        return rows.rows(session.organizationId, session.uid, inputs, SyncWriteTrigger.USER_ACTION)
    }

    /** The job's managers as users; null without a rulebook answer. A job that cannot be read has none to tell. */
    private suspend fun managerUserIds(session: Session, job: VariationJob, roster: List<JsonObject>): List<String>? {
        val access = context.current(session.organizationId, session.uid)?.bookingAccess()
        // The variation's own job: a small work whose id a project has too is not that project.
        val loaded = (if (job.kind == VariationJob.SMALL_WORKS) access?.twinSmallWorks.orEmpty() else emptyList()) + access?.jobs.orEmpty()
        val row = loaded.firstOrNull { it.text("id") == job.id } ?: storedJob(session, job) ?: return emptyList()
        return engine.jobManagerUserIds(row, access?.managers.orEmpty(), roster)
    }

    private suspend fun storedJob(session: Session, job: VariationJob): JsonObject? {
        val found = reader.serverThenCache(siteDocumentPath(session.organizationId, job.kind, job.id)) as? DocumentRead.Found ?: return null
        return engine.parseJobs(listOf(StoredDocument(job.id, FirestoreJson.document(found.data))), job.kind, session.timeZone)?.singleOrNull()
    }
}
