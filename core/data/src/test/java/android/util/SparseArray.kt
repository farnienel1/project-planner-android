package android.util

/** Android's own, for tests without a phone: Firestore keeps its error codes in one. */
class SparseArray<E> {
    private val rows = HashMap<Int, E>()
    fun put(key: Int, value: E) { rows[key] = value }
    fun get(key: Int): E? = rows[key]
    fun get(key: Int, otherwise: E): E = rows[key] ?: otherwise
}
