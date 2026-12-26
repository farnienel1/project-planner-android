package us.projectplanner.android.data.write

import com.google.android.gms.tasks.Task
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.FirestoreJson
import us.projectplanner.android.rulebook.ServerCopy
import us.projectplanner.android.rulebook.ServerCopyState

/**
 * [WriteSink] on Firestore: a partial `update` of one document, a `set` (merged or whole) where the rules ask, one
 * transaction (a booking delete with its tombstone, a Replace), or one write batch (all or nothing).
 */
class FirestoreWriteSink(private val db: FirebaseFirestore) : WriteSink {
    override val serverTimestamp: Any get() = FieldValue.serverTimestamp()
    override val deleteField: Any get() = FieldValue.delete()

    /** Epoch milliseconds → `Timestamp(seconds, nanoseconds)`, floored so an instant before 1970 keeps its milliseconds. */
    override fun timestamp(epochMs: Long): Any {
        val seconds = Math.floorDiv(epochMs, 1000L)
        return Timestamp(seconds, ((epochMs - seconds * 1000L) * 1_000_000L).toInt())
    }

    override fun timestamp(seconds: Long, nanoseconds: Int): Any = Timestamp(seconds, nanoseconds)

    override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) {
        db.document(path).update(fields).addOnCompleteListener { task -> onComplete(task.exception) }
    }

    override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) {
        val ref = db.document(path)
        val task = if (merge) ref.set(fields, SetOptions.merge()) else ref.set(fields)
        task.addOnCompleteListener { done -> onComplete(done.exception) }
    }

    override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) {
        db.runTransaction { tx ->
            body(object : TransactionScope {
                override fun read(path: String): JsonObject? {
                    val snapshot = tx.get(db.document(path))
                    return if (snapshot.exists()) FirestoreJson.document(snapshot.data) else null
                }

                override fun set(path: String, fields: Map<String, Any?>) {
                    tx.set(db.document(path), fields)
                }

                override fun update(path: String, fields: Map<String, Any?>) {
                    tx.update(db.document(path), fields)
                }

                override fun setMerge(path: String, fields: Map<String, Any?>) {
                    tx.set(db.document(path), fields, SetOptions.merge())
                }

                override fun delete(path: String) {
                    tx.delete(db.document(path))
                }
            })
            Unit
        }.addOnCompleteListener { done -> onComplete(done.exception) }
    }

    override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) {
        val batch = db.batch()
        for (op in ops) {
            val ref = db.document(op.path)
            when (op) {
                is SinkOp.SetDoc -> if (op.merge) batch.set(ref, op.fields, SetOptions.merge()) else batch.set(ref, op.fields)
                is SinkOp.UpdateDoc -> batch.update(ref, op.fields)
                is SinkOp.DeleteDoc -> batch.delete(ref)
            }
        }
        batch.commit().addOnCompleteListener { done -> onComplete(done.exception) }
    }

    override fun arrayRemove(values: List<String>): Any = FieldValue.arrayRemove(*values.toTypedArray())

    override fun arrayUnion(values: List<Any?>): Any = FieldValue.arrayUnion(*values.toTypedArray())

    override fun waitForPendingWrites(onComplete: (Throwable?) -> Unit) {
        db.waitForPendingWrites().addOnCompleteListener { done -> onComplete(done.exception) }
    }

    override fun serverCopy(path: String, by: LookBy?, onRead: (ServerCopy) -> Unit) {
        val document = db.document(path)
        if (by == null) {
            document.get(Source.SERVER).addOnCompleteListener { onRead(copyOf(it, it.takeIf { read -> read.isSuccessful }?.result)) }
        } else {
            document.parent.whereEqualTo(by.field, by.value).get(Source.SERVER).addOnCompleteListener {
                onRead(copyOf(it, it.takeIf { read -> read.isSuccessful }?.result?.documents?.firstOrNull { row -> row.id == document.id }))
            }
        }
    }

    private fun copyOf(read: Task<*>, row: DocumentSnapshot?): ServerCopy {
        if (!read.isSuccessful) {
            val refused = read.exception?.let(::errorCode) == "permission-denied"
            return ServerCopy(if (refused) ServerCopyState.REFUSED else ServerCopyState.UNREACHED)
        }
        // Firestore lays this phone's own unsent writes over the server's copy: such a copy proves nothing.
        val unsent = row?.metadata?.hasPendingWrites() == true
        val fields = row?.takeIf { it.exists() }?.let { FirestoreJson.document(it.data) } ?: return ServerCopy(ServerCopyState.MISSING, unsent = unsent)
        return ServerCopy(ServerCopyState.FOUND, fields, unsent)
    }

    /** `NOT_FOUND` → `not-found`, the code text web and the rulebook use. */
    override fun errorCode(error: Throwable): String? =
        (error as? FirebaseFirestoreException)?.code?.name?.lowercase()?.replace('_', '-')
}
