package us.projectplanner.android.data

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.memberLineManagerPath
import us.projectplanner.android.rulebook.organizationTimeZone
import us.projectplanner.android.rulebook.parseCompanyDetails
import us.projectplanner.android.rulebook.parseUsers
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.withOrganizationLineManagers
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** One organisation's `users` (top-level `users` where `organizationId` is it), read from the server once. */
fun interface OrganizationUsersQuery {
    suspend fun users(organizationId: String): QueryRead

    /** Every document of the company's own collection [name], for whether somebody of another company is active here. */
    suspend fun list(organizationId: String, name: String): QueryRead = QueryRead.Failed(IllegalStateException("not read"))
}

/** [OrganizationUsersQuery] on Firestore: the query the roster listener runs, from the server, at most [limit]. Read only. */
class FirestoreOrganizationUsersQuery(
    private val db: FirebaseFirestore,
    private val limit: Duration = 8.seconds,
) : OrganizationUsersQuery {
    override suspend fun users(organizationId: String): QueryRead = read(db.collection("users").whereEqualTo("organizationId", organizationId))

    override suspend fun list(organizationId: String, name: String): QueryRead = read(db.collection("organizations/$organizationId/$name"))

    private suspend fun read(asked: Query): QueryRead = try {
        withTimeoutOrNull(limit) { asked.get(Source.SERVER).await() }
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
 * defaults (iOS reads another organisation's roster from the server the same way), with the people on the roster whose own
 * document names another company (known issue #594, `rosterMembersForOrganization`), read by id. Null when it could not be read or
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
        return fromServer(org, uid)
    }

    private suspend fun fromServer(org: String, uid: String): List<JsonObject>? {
        val organization = read("organizations/$org")
        val country = organization?.let { engine.parseCompanyDetails(it)?.text("countryCode") }
        val zone = engine.organizationTimeZone(country) ?: return null
        val documents = (query.users(org) as? QueryRead.Found)?.documents ?: return null
        val listed = documents.map { (id, data) -> StoredDocument(id, FirestoreJson.document(data)) }
        val others = unlisted(org, listed, organization, uid) ?: return null
        return engine.parseUsers(listed + others, organizationAnnualLeaveDefaultsMap(organization), zone)?.takeIf { it.isNotEmpty() }
    }

    /**
     * The people on [org]'s roster whom [listed] does not give, at their level, with their line manager and whether they are
     * active there ([AnchoredPeople], `withOrganizationLineManager`). One that cannot be read is left out, so the others are
     * still told, as on iOS. Null: no answer.
     */
    private suspend fun unlisted(org: String, listed: List<StoredDocument>, organization: JsonObject?, uid: String): List<StoredDocument>? {
        // A company's document that names nobody, or could not be read, has nobody else to look for.
        val named = organization?.takeIf { !(it["members"] as? JsonObject).isNullOrEmpty() || !it.text("creatorUserId").isNullOrBlank() } ?: return emptyList()
        val own = listed.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }
        val here = (AnchoredPeople(engine, visitors, org, readsDetails = false).readEach(own, named, uid) ?: return null).documents
        if (here.isEmpty()) return here
        val records = here.mapNotNull { person ->
            val path = engine.memberLineManagerPath(org, person.id) ?: return@mapNotNull null
            read(path)?.let { StoredDocument(person.id, it) }
        }
        return engine.withOrganizationLineManagers(here, org, records)
    }

    /** [AnchoredPeople]'s reads through this source's own: a document from the server, else this phone's copy. */
    private val visitors = object : UserDeleteReads {
        override suspend fun document(path: String): ServerRead<JsonObject?> = when (val read = reader.serverThenCache(path)) {
            is DocumentRead.Found -> ServerRead.Found(FirestoreJson.document(read.data))
            DocumentRead.Missing -> ServerRead.Found(null)
            is DocumentRead.Failed -> ServerRead.Failed(if (read.refused) "permission-denied" else null, read.error.toString())
        }

        override suspend fun query(
            collectionPath: String, equals: List<Pair<String, String>>, inField: String?, inValues: List<String>, limit: Long?,
        ): ServerRead<List<StoredDocument>> {
            val (organizationId, name) = collectionPath.removePrefix("organizations/").split('/')
            return when (val read = query.list(organizationId, name)) {
                is QueryRead.Found -> ServerRead.Found(read.documents.map { (id, data) -> StoredDocument(id, FirestoreJson.document(data)) })
                is QueryRead.Failed -> ServerRead.Failed(null, read.error.toString())
            }
        }
    }

    private suspend fun read(path: String): JsonObject? =
        (reader.serverThenCache(path) as? DocumentRead.Found)?.let { FirestoreJson.document(it.data) }
}
