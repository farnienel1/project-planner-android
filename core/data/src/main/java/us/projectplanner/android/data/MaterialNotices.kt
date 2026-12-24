package us.projectplanner.android.data

import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.materialAddedNotices

/** Who hears that a material was added to a job, told once it is saved. Returns at once and never holds up or fails the save. */
fun interface MaterialNotices {
    /** [materialName] as typed, [addedByName] as the line stores it (`addedBy`), [kind] the job's collection when it is known. */
    fun added(session: Session, jobId: String, materialName: String, addedByName: String, kind: String?)

    companion object {
        val None = MaterialNotices { _, _, _, _, _ -> }
    }
}

/**
 * [MaterialNotices] through the rulebook (P341; iOS `NotificationService.notifyMaterialAdded`, web
 * `lib/materials/materialOrderNotifications.ts`): `materialAddedNotices` decides who is told (the job's managers, never the
 * person who added it) and the words. The job and the company's managers are the open session's. Each row is written by the
 * notice writer every other notice uses ([NoticeRowWriter]), at a new document id. Best effort, as web and iOS: without the
 * job, a roster or an answer nobody is told, the line stands, and [log] says so (counts and the reason, no names).
 */
class MaterialNotifier(
    private val engine: RulebookEngine,
    private val context: ReplaySessionContext,
    private val rosters: NoticeRosterSource,
    private val rows: NoticeRowWriter,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit = {},
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
) : MaterialNotices {
    override fun added(session: Session, jobId: String, materialName: String, addedByName: String, kind: String?) {
        scope.launch {
            try {
                val sent = sendAdded(session, jobId, materialName, addedByName, kind)
                if (sent.rulesUnavailable) log("material_order_placed: no rulebook answer; not sent")
                if (sent.notWritten > 0) log("material_order_placed: ${sent.notWritten} not written")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("material_order_placed: not sent (${e.javaClass.simpleName})")
            }
        }
    }

    suspend fun sendAdded(session: Session, jobId: String, materialName: String, addedByName: String, kind: String?): NoticeReport {
        val access = context.current(session.organizationId, session.uid)?.bookingAccess() ?: return NoticeReport(notWritten = 1)
        val job = (engine.jobWithId(access.jobsFor(kind), jobId) ?: return NoticeReport(rulesUnavailable = true)).value
            ?: return NoticeReport(notWritten = 1)
        val roster = rosters.roster(session.organizationId) ?: return NoticeReport(notWritten = 1)
        val notices = engine.materialAddedNotices(session.organizationId, job, materialName, addedByName, session.uid, access.managers, roster)
            ?: return NoticeReport(rulesUnavailable = true)
        if (notices.isEmpty()) return NoticeReport()
        val inputs = notices.map { JsonObject(it + ("id" to JsonPrimitive(newId()))) }
        return rows.rows(session.organizationId, session.uid, inputs, SyncWriteTrigger.USER_ACTION)
    }
}
