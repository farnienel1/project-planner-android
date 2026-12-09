package us.projectplanner.android.data.write

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions

/** [WriteSink] on Firestore: a partial `update` of one document, or a `set` (merged or whole) where the rules ask. */
class FirestoreWriteSink(private val db: FirebaseFirestore) : WriteSink {
    override val serverTimestamp: Any get() = FieldValue.serverTimestamp()
    override val deleteField: Any get() = FieldValue.delete()

    override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) {
        db.document(path).update(fields).addOnCompleteListener { task -> onComplete(task.exception) }
    }

    override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) {
        val ref = db.document(path)
        val task = if (merge) ref.set(fields, SetOptions.merge()) else ref.set(fields)
        task.addOnCompleteListener { done -> onComplete(done.exception) }
    }

    /** `NOT_FOUND` → `not-found`, the code text web and the rulebook use. */
    override fun errorCode(error: Throwable): String? =
        (error as? FirebaseFirestoreException)?.code?.name?.lowercase()?.replace('_', '-')
}
