package android.util

/** Android's own, for tests without a phone: a `StorageException` writes a line when it is made. */
object Log {
    @JvmStatic fun e(tag: String?, message: String?): Int = 0
    @JvmStatic fun e(tag: String?, message: String?, error: Throwable?): Int = 0
}
