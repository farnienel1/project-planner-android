package us.projectplanner.android.ui.schedule

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.MyScheduleState
import us.projectplanner.android.data.StoredFileFetcher
import us.projectplanner.android.data.WeekBookings
import us.projectplanner.android.data.WeekCalendar
import us.projectplanner.android.data.weekCalendar
import us.projectplanner.android.rulebook.RulebookEngine
import java.io.File
import java.util.UUID

/** Writes the calendar file's text under the rulebook's name ([WeekCalendarFiles] in the app). Null: it could not be written. */
fun interface WeekCalendarWriter {
    suspend fun write(fileName: String, text: String): File?
}

/** The "Calendar" alert after "Add this week to Calendar". */
sealed interface WeekCalendarNotice {
    /** The rulebook's words: "No bookings this week to add.", and any booking left out. */
    data class Message(val text: String) : WeekCalendarNotice

    /** "Couldn't load the rules — try again". */
    data object RulesUnavailable : WeekCalendarNotice

    /** The file could not be written on this phone. */
    data object Failed : WeekCalendarNotice

    /**
     * Some of the week's bookings may be missing (offline, a failed read, or no server answer in time): said before
     * anything is shared. [file] is shared only if the person says so ([WeekCalendarController.shareAnyway]); null when
     * there is nothing to share. [leftOutMessage] names the bookings the rule left out (empty: none).
     */
    data class MayBeMissing(val file: File?, val leftOutMessage: String = "") : WeekCalendarNotice
}

data class WeekCalendarUi(
    /** True while the file is made. */
    val preparing: Boolean = false,
    /** The file to hand to the share sheet, once. */
    val share: File? = null,
    /** True from handing the file over until the page is back in front of the person. */
    val sheetOpen: Boolean = false,
    val notice: WeekCalendarNotice? = null,
) {
    /** A press does nothing now: one press, one share sheet. */
    val busy: Boolean get() = preparing || share != null || sheetOpen || notice is WeekCalendarNotice.MayBeMissing
}

/**
 * My Schedule's "Add this week to Calendar" (parity A27; rulebook 1.153.0, P430; owner choice P431: share an `.ics`):
 * [weekCalendar] asks the rulebook for the week's file, this writes it and gives it to the share sheet once. No calendar
 * permission is asked. A missing answer shares nothing and says "Couldn't load the rules — try again".
 */
class WeekCalendarController(
    private val engine: RulebookEngine,
    private val scope: CoroutineScope,
    private val writer: WeekCalendarWriter,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val _ui = MutableStateFlow(WeekCalendarUi())
    val ui: StateFlow<WeekCalendarUi> = _ui
    private var job: Job? = null

    /**
     * [timeZone] is the organisation's (`organizationTimeZone`). Nothing while the week's bookings are still loading: the
     * button says so ([MyScheduleUi.Ready.bookingsLoading]).
     */
    fun export(week: MyScheduleState.Ready, organizationName: String?, timeZone: String) {
        if (_ui.value.busy || week.bookings == WeekBookings.Loading) return
        _ui.value = WeekCalendarUi(preparing = true)
        job = scope.launch {
            _ui.value = when (val made = weekCalendar(engine, week, organizationName, timeZone, nowMs())) {
                null -> WeekCalendarUi(notice = WeekCalendarNotice.RulesUnavailable)
                is WeekCalendar.Empty -> WeekCalendarUi(notice = WeekCalendarNotice.Message(made.message))
                is WeekCalendar.NoneYet -> WeekCalendarUi(notice = WeekCalendarNotice.MayBeMissing(null, made.leftOutMessage))
                is WeekCalendar.File -> when (val file = writer.write(made.name, made.text)) {
                    null -> WeekCalendarUi(notice = WeekCalendarNotice.Failed)
                    else -> if (made.mayBeMissing) {
                        WeekCalendarUi(notice = WeekCalendarNotice.MayBeMissing(file, made.leftOutMessage))
                    } else {
                        // A booking left out is named under the share sheet, seen when it closes (web shows it beside the button).
                        WeekCalendarUi(share = file, notice = made.leftOutMessage.takeIf(String::isNotBlank)?.let(WeekCalendarNotice::Message))
                    }
                }
            }
        }
    }

    /** The share sheet has the file. */
    fun shared() = _ui.update { it.copy(share = null, sheetOpen = true) }

    /** The page is in front again (the share sheet closed, or none could be opened). */
    fun pageBack() = _ui.update { it.copy(sheetOpen = false) }

    /** "Share" on [WeekCalendarNotice.MayBeMissing]: the file goes to the share sheet, once. */
    fun shareAnyway() = _ui.update { ui -> (ui.notice as? WeekCalendarNotice.MayBeMissing)?.let { WeekCalendarUi(share = it.file) } ?: ui }

    fun noticeShown() = _ui.update { it.copy(notice = null) }

    /** A new visit of the page: nothing of the last one is shared or shown. */
    fun reset() {
        job?.cancel()
        _ui.value = WeekCalendarUi()
    }
}

/**
 * Writes the file into its own folder in the viewer's temporary folder (`cache/viewer/schedule-{random}/{fileName}`,
 * shared through `ViewerFileProvider` and swept after an hour), byte for byte as the rulebook gave it.
 */
class WeekCalendarFiles(private val folder: () -> File) : WeekCalendarWriter {
    override suspend fun write(fileName: String, text: String): File? = withContext(Dispatchers.IO) {
        val dir = File(folder(), "schedule-${UUID.randomUUID()}")
        try {
            dir.mkdirs()
            File(dir, fileName).apply { writeBytes(text.toByteArray(Charsets.UTF_8)) }
        } catch (e: CancellationException) {
            dir.deleteRecursively()
            throw e
        } catch (_: Exception) {
            dir.deleteRecursively()
            null
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
internal object WeekCalendarModule {
    @Provides
    fun weekCalendarWriter(@ApplicationContext context: Context): WeekCalendarWriter =
        WeekCalendarFiles { File(context.cacheDir, StoredFileFetcher.VIEWER_FOLDER) }
}

const val CALENDAR_MIME = "text/calendar"

/**
 * One share sheet for the calendar file. Mail and file apps take a shared file (ACTION_SEND); calendar apps mostly take
 * one only when it is opened (ACTION_VIEW), so the sheet offers those too, as its alternate.
 */
internal fun calendarChooser(uri: Uri): Intent {
    val send = Intent(Intent.ACTION_SEND).setType(CALENDAR_MIME).putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val open = Intent(Intent.ACTION_VIEW).setDataAndType(uri, CALENDAR_MIME).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return Intent.createChooser(send, null)
        .putExtra(Intent.EXTRA_ALTERNATE_INTENTS, arrayOf(open))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

/** Shares [file] through [calendarChooser]. False: no share sheet opened. */
internal fun shareCalendarFile(context: Context, file: File): Boolean {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.viewerfiles", file)
    return try {
        context.startActivity(calendarChooser(uri))
        true
    } catch (_: ActivityNotFoundException) {
        // No app can take it: nothing happens, as the app's other share sheets.
        false
    }
}
