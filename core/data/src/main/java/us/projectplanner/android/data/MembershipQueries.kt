package us.projectplanner.android.data

import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** One query read: the documents found (id and data), or a failure. */
sealed interface QueryRead {
    data class Found(val documents: List<Pair<String, Map<String, Any?>>>) : QueryRead
    data class Failed(val error: Throwable) : QueryRead
}

/**
 * The three reads iOS `fetchOrganizationsForCurrentUser` makes to find a person's companies, each from the server with
 * an 8-second limit (`sessionProbeQuery`). Never a scan of the whole `organizations` collection. Reading only: what the
 * documents mean is the rulebook's job ([OrganizationMemberships]).
 */
interface MembershipQueries {
    /** `organizations` where `members.{uid}` is not "". */
    suspend fun listedIn(uid: String): QueryRead

    /** `organizations` where `creatorUserId` is [uid]. */
    suspend fun createdBy(uid: String): QueryRead

    /** `users/{uid}/orgMemberships`. */
    suspend fun memberships(uid: String): QueryRead
}

class FirestoreMembershipQueries(
    private val db: FirebaseFirestore,
    private val limit: Duration = 8.seconds,
) : MembershipQueries {
    override suspend fun listedIn(uid: String): QueryRead =
        read(db.collection("organizations").whereNotEqualTo(FieldPath.of("members", uid), ""))

    override suspend fun createdBy(uid: String): QueryRead =
        read(db.collection("organizations").whereEqualTo("creatorUserId", uid))

    override suspend fun memberships(uid: String): QueryRead =
        read(db.collection("users").document(uid).collection("orgMemberships"))

    private suspend fun read(query: Query): QueryRead = try {
        withTimeoutOrNull(limit) { query.get(Source.SERVER).await() }
            ?.let { snap -> QueryRead.Found(snap.documents.map { it.id to it.data.orEmpty() }) }
            ?: QueryRead.Failed(IllegalStateException("took longer than $limit"))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        QueryRead.Failed(e)
    }
}
