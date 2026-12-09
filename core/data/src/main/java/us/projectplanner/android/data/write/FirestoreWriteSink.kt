package us.projectplanner.android.data.write

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException

/** [WriteSink] on Firestore: a partial `update` of one document. */
class FirestoreWriteSink(private val db: FirebaseFirestore) : WriteSink {
    override val serverTimestamp: Any get() = FieldValue.serverTimestamp()
    override val deleteField: Any get() = FieldValue.delete()

    override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) {
        db.document(path).update(fields).addOnCompleteListener { task -> onComplete(task.exception) }
    }

    /** `NOT_FOUND` → `not-found`, the code text web and the rulebook use. */
    override fun errorCode(error: Throwable): String? =
        (error as? FirebaseFirestoreException)?.code?.name?.lowercase()?.replace('_', '-')
}
