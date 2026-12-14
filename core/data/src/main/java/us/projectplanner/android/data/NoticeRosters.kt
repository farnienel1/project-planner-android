package us.projectplanner.android.data

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.organizationTimeZone
import us.projectplanner.android.rulebook.parseCompanyDetails
import us.projectplanner.android.rulebook.parseUsers
import us.projectplanner.android.rulebook.text
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** One organisation's `users` (top-level `users` where `organizationId` is it), read from the server once. */
fun interface OrganizationUsersQuery {
    suspend fun users(organizationId: String): QueryRead
}

/** [OrganizationUsersQuery] on Firestore: the query the roster listener runs, from the server, at most [limit]. Read only. */
class FirestoreOrganizationUsersQuery(
    private val db: FirebaseFirestore,
    private val limit: Duration = 8.seconds,
) : OrganizationUsersQuery {
    override suspend fun users(organizationId: String): QueryRead = try {
        withTimeoutOrNull(limit) { db.collection("users").whereEqualTo("organizationId", organizationId).get(Source.SERVER).await() }
            ?.let { snap -> QueryRead.Found(snap.documents.map { it.id to it.data.orEmpty() }) }
            ?: QueryRead.Failed(IllegalStateException("took longer than $limit"))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        QueryRead.Failed(e)
    }
}

/**
 * The roster a leave request's notices are worked out from ([NoticeRosterSource]; iOS `holidayRequestTargets`): the
 * open session's users list when the request is that organisation's and that account's ([ReplaySessionContext], iOS
 * `userStore.organizationUsers`), else that organisation's users read from the server once, each through
 * `parseUserDocument` with that organisation's zone (`organizationTimeZone` of `parseCompanyDetails`' country) and leave
 * defaults (iOS reads another organisation's roster from the server the same way). Null when it could not be read or
 * is empty: no notice is written, as iOS ("roster … did not load").
 */
class SessionNoticeRosters(
    private val engine: RulebookEngine,
    private val context: ReplaySessionContext,
    private val signedInUid: () -> String?,
    private val reader: DocumentReader,
    private val query: OrganizationUsersQuery,
) : NoticeRosterSource {
    override suspend fun roster(organizationId: String): List<JsonObject>? {
        val org = organizationId.trim()
        if (org.isEmpty() || '/' in org) return null
        val uid = signedInUid()?.trim().orEmpty()
        if (uid.isNotEmpty()) context.current(org, uid)?.roster()?.takeIf { it.isNotEmpty() }?.let { return it }
        return fromServer(org)
    }

    private suspend fun fromServer(org: String): List<JsonObject>? {
        val organization = (reader.serverThenCache("organizations/$org") as? DocumentRead.Found)?.let { FirestoreJson.document(it.data) }
        val country = organization?.let { engine.parseCompanyDetails(it)?.text("countryCode") }
        val zone = engine.organizationTimeZone(country) ?: return null
        val documents = (query.users(org) as? QueryRead.Found)?.documents ?: return null
        val stored = documents.map { (id, data) -> StoredDocument(id, FirestoreJson.document(data)) }
        return engine.parseUsers(stored, organizationAnnualLeaveDefaultsMap(organization), zone)?.takeIf { it.isNotEmpty() }
    }
}
