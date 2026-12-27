package us.projectplanner.android.ui.shell

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.InboxRow
import us.projectplanner.android.data.PlatformConfigRepository
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.bookingCreatedNoticeType
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.schedule.askUntilAnswered
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.settings.accountData
import javax.inject.Inject

/**
 * The toast: [id] tells two toasts with the same words apart. [visible] goes false when its 3 seconds are up; the words
 * stay so the toast keeps them while it slides away.
 */
data class BookingToast(val id: Long, val text: String, val visible: Boolean = true)

/**
 * The green toast an operative sees when they are booked (parity A9; iOS `ContentView` `.overlay(alignment: .top)` on
 * `NotificationService.bookingToastMessage`, ContentView.swift :129–149 and :447–455). The rows are the inbox's
 * ([us.projectplanner.android.data.AccountData.inbox], the rulebook's `parseNotificationDocument` and
 * `visibleSortedInboxNotifications`); which one raises a toast is [BookingToastTracker]. Shown for 3 seconds.
 *
 * The time of the newest row handled is kept on this phone (iOS `UserDefaults`
 * `NotificationService.lastProcessedNotificationAtV1`), so a booking that arrived while the app was closed still
 * raises a toast when it opens.
 */
@HiltViewModel
class BookingToastViewModel @Inject constructor(
    private val config: PlatformConfigRepository,
    @ApplicationContext context: Context,
) : ViewModel() {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val shown = MutableStateFlow<BookingToast?>(null)
    val toast: StateFlow<BookingToast?> = shown.asStateFlow()
    private var started = false
    private var hide: Job? = null
    private var nextId = 0L

    /**
     * iOS `UserStore.isOperativeMode()`: the latest session's `permissionLevelOf` answer (as the More sheet,
     * `menuStateFor`). Updated on every [open], so a role change (a new [Session]) is read by the next inbox list.
     */
    private var operativeMode = false

    fun open(session: Session, shared: SessionDataViewModel) {
        operativeMode = session.permissionLevel == OPERATIVE_LEVEL
        if (started) return
        started = true
        val data = accountData(session, shared, config, viewModelScope)
        val tracker = BookingToastTracker(if (prefs.contains(KEY)) prefs.getLong(KEY, 0L) else null)
        viewModelScope.launch {
            raiseBookingToasts(
                engine = shared.engine,
                asked = shared.listener.retryAsks,
                inbox = data.inbox,
                operativeMode = { operativeMode },
                tracker = tracker,
                onCutoff = { at -> prefs.edit { putLong(KEY, at) } },
                onToast = ::show,
            )
        }
    }

    private fun show(text: String) {
        shown.value = BookingToast(nextId++, text)
        hide?.cancel()
        hide = viewModelScope.launch {
            delay(SHOWN_MS)
            shown.value = shown.value?.copy(visible = false)
        }
    }

    internal companion object {
        const val FILE = "notificationAlerts"
        const val KEY = "NotificationService.lastProcessedNotificationAtV1"
        const val OPERATIVE_LEVEL = "operative"
        const val SHOWN_MS = 3_000L
    }
}

/**
 * [collectBookingToasts], once the rulebook has said which stored type a booking's notice has (never guessed). Asked until it
 * answers, as the pages ask ([askUntilAnswered]; [asked]: a Try again asks at once): with one answer missed at the start no
 * booking was said until the app was opened again. A booking that comes meanwhile is in the first list read after the answer.
 */
internal suspend fun raiseBookingToasts(
    engine: RulebookEngine,
    asked: Flow<Unit>?,
    inbox: Flow<AccountLoad<List<InboxRow>>>,
    operativeMode: () -> Boolean,
    tracker: BookingToastTracker,
    onCutoff: (Long) -> Unit,
    onToast: (String) -> Unit,
) {
    val bookingType = askUntilAnswered({}, asked) { engine.bookingCreatedNoticeType() }
    collectBookingToasts(inbox, operativeMode, tracker, bookingType, onCutoff, onToast)
}

/**
 * Feeds each inbox list to [tracker] and raises its toast. [operativeMode] is read at every list, never fixed when the
 * feed starts, so a role change takes effect on the next list. [onCutoff] keeps the newest handled time on the phone.
 */
internal suspend fun collectBookingToasts(
    inbox: Flow<AccountLoad<List<InboxRow>>>,
    operativeMode: () -> Boolean,
    tracker: BookingToastTracker,
    bookingType: String,
    onCutoff: (Long) -> Unit,
    onToast: (String) -> Unit,
) {
    inbox.collect { load ->
        val rows = (load as? AccountLoad.Ready)?.value ?: return@collect
        val before = tracker.cutoffMs
        val text = tracker.onRows(rows, operativeMode(), bookingType)
        tracker.cutoffMs?.takeIf { it != before }?.let(onCutoff)
        if (!text.isNullOrBlank()) onToast(text)
    }
}

/**
 * The shell's toast layer, over every tab and page. Hidden while the app lock covers the app: a toast raised then is
 * not kept for later; its 3 seconds run under the lock and it is lost (as iOS, whose lock screen covers the overlay).
 */
@Composable
fun BookingToastHost(session: Session) {
    val model: BookingToastViewModel = hiltViewModel(key = "bookingToast")
    val shared: SessionDataViewModel = hiltViewModel()
    LaunchedEffect(session) { model.open(session, shared) }
    val toast by model.toast.collectAsStateWithLifecycle()
    val covered = LocalAppLockCovering.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(
            visible = toast?.visible == true && !covered,
            enter = slideInVertically(tween(200)) { -it } + fadeIn(tween(200)),
            exit = slideOutVertically(tween(200)) { -it } + fadeOut(tween(200)),
        ) {
            BookingToastBanner(toast?.text.orEmpty())
        }
    }
}

/**
 * iOS's toast: a calendar icon and the row's message (`.subheadline`) in white, 14 × 12 padding, on
 * green with a 12 radius and a soft shadow, 16 in from the sides and 10 below the top. iOS's `Color.green` at 95 % is
 * 2.2:1 under white words, so the fill is [PPInk.GreenFill] (4.5:1 or more, `InkContrastTest`; known issue #23). iOS
 * cuts the message at 2 lines; here it wraps in full so the largest text is never cut (readability check).
 */
@Composable
fun BookingToastBanner(text: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(top = 10.dp)
            .shadow(6.dp, shape)
            .clip(shape)
            .background(PPInk.GreenFill)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("bookingToast"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.CalendarMonth, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
        Text(
            text,
            style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp),
            color = Color.White,
            modifier = Modifier.weight(1f).spokenWhenItAppears().testTag("bookingToast.text"),
        )
    }
}
