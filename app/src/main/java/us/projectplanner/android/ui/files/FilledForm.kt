package us.projectplanner.android.ui.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UploadSource

/**
 * What a form held when Android closed the app behind the camera, a file picker or another app. Those are apps of their own
 * here, and a phone short of memory closes this one while they are open; on the iPhone they open inside the app, so nothing
 * is lost there. Android opens the app again on the same page, and the page gives this back to its form.
 */
class FilledForm internal constructor(private var before: String? = null) {
    /** Android closed the app over the form, and it is not open again yet: what was typed is here alone. */
    val waiting: Boolean get() = before != null

    /** What the form held, once; null when Android did not close the app. */
    fun take(): String? = before.also { before = null }

    /** [now] is what the form holds. Until it is open again, what it held before stays kept. */
    internal fun toKeep(now: String?): String? = (now ?: before)?.takeIf { it.length <= MOST_KEPT }
}

/**
 * Keeps [now] with the page (its text only: the picked files stay where they are). [now] is null while the form is closed,
 * and while it is being saved: a form brought back then could save the same thing twice. A turn of the phone leaves the form
 * open, so there is nothing to give back; the form must take no notice of it all the same.
 */
@Composable
fun rememberFilledForm(vararg inputs: Any?, now: () -> String?): FilledForm {
    val latest by rememberUpdatedState(now)
    val saver = remember { Saver<FilledForm, String>(save = { it.toKeep(latest()) }, restore = { FilledForm(it) }) }
    val form = rememberSaveable(*inputs, saver = saver) { FilledForm() }
    LaunchedEffect(form) { if (latest() != null) form.take() }
    return form
}

/**
 * [rememberFilledForm] for a form that needs nothing read before it opens: [reopen] has what it held as soon as the page is
 * drawn again. Put it above the page's picker, so the form is open before the file picked behind it arrives. [reopen] takes no
 * notice of what it is given while the form is open (a turn of the phone).
 */
@Composable
fun KeepFilledForm(vararg inputs: Any?, now: () -> String?, reopen: (String) -> Unit) {
    val filled = rememberFilledForm(*inputs, now = now)
    DisposableEffect(filled) {
        filled.take()?.let(reopen)
        onDispose { }
    }
}

/**
 * True from the first time [now] is, for as long as the page is drawn. For a page's picker and [KeepFilledForm] that wait for
 * the page to be read: a picker let go of while it is open would lose what is picked.
 */
@Composable
internal fun rememberOnceTrue(now: Boolean): Boolean {
    var once by remember { mutableStateOf(now) }
    LaunchedEffect(now) { if (now) once = true }
    return once || now
}

/** Android stops an app whose pages keep about 1 MB between them: a form longer than this (in characters) is not kept. */
internal const val MOST_KEPT = 200_000

internal val filledJson = Json { ignoreUnknownKeys = true }

internal inline fun <reified T> T.asFilled(): String = filledJson.encodeToString(serializer<T>(), this)

/** Null when it cannot be read (kept by an older version of the app): the form then opens as new. */
internal inline fun <reified T> readFilled(text: String?): T? = text?.let { runCatching { filledJson.decodeFromString(serializer<T>(), it) }.getOrNull() }

/** Whom a form was filled in for: it goes back to that person in that company, and to nobody else. [record]: the client, job … whose page it is on. */
@Serializable
data class FilledFor(val uid: String, val organizationId: String, val record: String? = null) {
    companion object {
        fun of(session: Session, record: String? = null) = FilledFor(session.uid, session.organizationId, record)
    }
}

/**
 * Android can bring a page back a day or two later, so the clean-ups of picks a day old leave this file or folder alone for
 * three days. No longer: nothing says when a page is not coming back (the app swiped away), and these are people's documents.
 */
internal fun File.keepForPage(): File = apply { setLastModified(System.currentTimeMillis() + 2 * 24 * 60 * 60 * 1000L) }

/** The app's own copy of a picked file, by where it is. */
@Serializable
data class FilledFile(val path: String, val name: String, val type: String? = null, val photo: Boolean = false) {
    /** Null when the copy is gone from the phone. */
    fun source(): UploadSource? = File(path).takeIf { it.length() > 0 }?.let { UploadSource(it, name, type, photo) }

    companion object {
        fun of(source: UploadSource) = FilledFile(source.file.keepForPage().path, source.fileName, source.declaredType, source.photo)
    }
}
