package us.projectplanner.android.crash

import com.google.firebase.crashlytics.FirebaseCrashlytics
import java.util.IdentityHashMap

/**
 * Crash reports carry no error message (owner's request of 23 Dec 2026: no personal data). An error's message, and its
 * causes', can hold a person's id, an email, a day or an amount (list keys, page keys, parsing errors), so the crash
 * reporter is handed a copy of the error with each class name and stack trace and no message. The app records nothing
 * else in Crashlytics (no user id, keys, logs or `recordException`).
 */
object CrashReportScrub {
    /**
     * Wraps the uncaught-error handler Crashlytics installed (it does so as it starts, so [crashlytics] is asked for
     * first). Only where reports are collected (release builds): a debug build keeps its messages for the developer.
     */
    fun install(crashlytics: FirebaseCrashlytics) {
        if (!crashlytics.isCrashlyticsCollectionEnabled) return
        val reporter = Thread.getDefaultUncaughtExceptionHandler() ?: return
        Thread.setDefaultUncaughtExceptionHandler { thread, error -> reporter.uncaughtException(thread, safeCopy(error)) }
    }

    /** [withoutMessages], or if making the copy fails, the class name and stack trace alone: the crash always goes on. */
    internal fun safeCopy(error: Throwable): Throwable = try {
        withoutMessages(error)
    } catch (e: Throwable) {
        Unnamed(error.javaClass.name).also { it.stackTrace = error.stackTrace }
    }

    /** A copy of [error], its causes and suppressed errors: same classes and stack traces, no messages. */
    fun withoutMessages(error: Throwable): Throwable = copy(error, IdentityHashMap())

    private fun copy(error: Throwable, seen: MutableMap<Throwable, Throwable>): Throwable {
        seen[error]?.let { return it }
        val cause = error.cause?.takeIf { it !== error }
        val made = sameClass(error) ?: Unnamed(error.javaClass.name)
        seen[error] = made
        made.stackTrace = error.stackTrace
        val withCause = if (cause == null) made else try {
            made.initCause(copy(cause, seen))
        } catch (e: IllegalStateException) {
            Unnamed(error.javaClass.name).also {
                it.stackTrace = error.stackTrace
                it.initCause(copy(cause, seen))
            }
        }
        seen[error] = withCause
        error.suppressed.forEach { withCause.addSuppressed(copy(it, seen)) }
        return withCause
    }

    /** The same class made with no message, when it has a public no-argument constructor and keeps no text of its own. */
    private fun sameClass(error: Throwable): Throwable? = try {
        error.javaClass.getConstructor().newInstance().takeIf { it.message == null && it.cause == null }
    } catch (e: Exception) {
        null
    } catch (e: LinkageError) {
        null
    }

    /** For a class that can't be made without a message: its name alone, which holds nothing personal. */
    class Unnamed(originalClass: String) : Throwable(originalClass)
}
