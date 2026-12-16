package us.projectplanner.android.ui.site

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.data.TrackerUnlockResult
import us.projectplanner.android.data.VariationTracker
import us.projectplanner.android.data.VariationTrackerActions
import us.projectplanner.android.data.VariationTrackerRow
import us.projectplanner.android.data.VariationsData
import us.projectplanner.android.data.VariationsPage
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.ui.clients.OverviewTitle
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import javax.inject.Inject

/**
 * A banner under the info card (iOS `TrackerMessage`). [text] null is worded by the screen: "Couldn't load the rules —
 * try again" ([Fallback.RulesUnavailable]), or that the order was not unlocked ([Fallback.NotSaved]).
 */
internal data class TrackerMessage(val text: String?, val tone: Tone, val fallback: Fallback = Fallback.RulesUnavailable) {
    enum class Tone { Ok, Warn, Locked }
    enum class Fallback { RulesUnavailable, NotSaved }
}

/**
 * The Tracker page (iOS `VariationTrackerView`): the job's variations live ([VariationsData]), the Unlock order write
 * ([VariationTrackerActions]) and its gate (`offlineAvailability('variations.renumber')`). One per page.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class VariationTrackerViewModel @Inject constructor(
    private val writer: FirestoreWriter,
    private val offlineGate: OfflineGate,
    private val connectivity: Connectivity,
) : ViewModel() {
    private val data = MutableStateFlow<VariationsData?>(null)
    private val actions = MutableStateFlow<VariationTrackerActions?>(null)
    private var jobId = ""

    val state: StateFlow<SiteState<VariationsPage>> = data
        .flatMapLatest { it?.page ?: flowOf(SiteState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SiteState.Loading)

    /** The online-only gate of Unlock order, with the connection now; null until it is known. */
    val gate: StateFlow<ActionGate?> = actions
        .flatMapLatest { a -> a?.let { connectivity.isOnline.mapLatest { _ -> a.gate() } } ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    private val _message = MutableStateFlow<TrackerMessage?>(null)
    internal val message: StateFlow<TrackerMessage?> = _message

    fun open(session: Session, shared: SessionDataViewModel, jobId: String, kind: String) {
        if (data.value != null) return
        this.jobId = jobId
        data.value = VariationsData(shared.engine, shared.organization(session), shared.listener, session, jobId, kind, viewModelScope, withTracker = true)
        actions.value = VariationTrackerActions(shared.engine, writer, offlineGate, connectivity.isOnline, session)
    }

    /** iOS `unlockOrder()`: one at a time; the result is the banner. */
    fun unlockOrder() {
        val a = actions.value ?: return
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            _message.value = when (val result = a.unlockOrder(jobId)) {
                is TrackerUnlockResult.Unlocked -> TrackerMessage(result.message, TrackerMessage.Tone.Ok)
                is TrackerUnlockResult.OnlineOnly -> TrackerMessage(result.message, TrackerMessage.Tone.Warn)
                is TrackerUnlockResult.Failed -> TrackerMessage(result.message?.takeIf { it.isNotBlank() }, TrackerMessage.Tone.Warn, TrackerMessage.Fallback.NotSaved)
                TrackerUnlockResult.RulesUnavailable -> TrackerMessage(null, TrackerMessage.Tone.Warn)
            }
            _busy.value = false
        }
    }

    /** A pinned row was tapped: its `variationPinnedMoveText` (iOS `showPinned`). */
    fun showPinned(row: VariationTrackerRow) {
        row.pinnedText?.let { _message.value = TrackerMessage(it, TrackerMessage.Tone.Locked) }
    }

    fun dismissMessage() {
        _message.value = null
    }
}

@Composable
fun VariationTrackerScreen(viewModel: VariationTrackerViewModel, session: Session, shared: SessionDataViewModel, jobId: String, kind: String, onBack: () -> Unit) {
    LaunchedEffect(session, jobId) { viewModel.open(session, shared, jobId, kind) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val gate by viewModel.gate.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    VariationTrackerContent(
        state = state.asPage(),
        gate = gate,
        busy = busy,
        message = message,
        onBack = onBack,
        onUnlock = viewModel::unlockOrder,
        onPinned = viewModel::showPinned,
        onDismiss = viewModel::dismissMessage,
    )
}

/**
 * The page for one state (tests drive this). iOS `VariationTrackerView` without its drag, ↑ ↓, Change number and Reopen
 * (known issue #159): the navy header, the info card (with the number note, the order lock and Unlock order), the
 * banner, then the rows in the tracker's order.
 */
@Composable
internal fun VariationTrackerContent(
    state: PageState<VariationsPage>,
    gate: ActionGate?,
    busy: Boolean,
    message: TrackerMessage?,
    onBack: () -> Unit,
    onUnlock: () -> Unit,
    onPinned: (VariationTrackerRow) -> Unit,
    onDismiss: () -> Unit,
) {
    val page = (state as? PageState.Ready)?.value
    val tracker = page?.tracker
    PPPage(
        title = stringResource(R.string.variation_tracker_title),
        tag = "variationTracker",
        onBack = onBack,
        header = {
            if (page != null && tracker != null) {
                OverviewTitle(
                    eyebrow = jobLine(page.job.jobNumber, page.job.siteName),
                    count = tracker.count,
                    label = pluralStringResource(R.plurals.variation_tracker_count, tracker.count),
                    subtitle = null,
                    tag = "variationTracker.header",
                )
                Text(
                    stringResource(R.string.variation_tracker_totals, SiteText.hours(tracker.hours), tracker.materials, tracker.evidence),
                    style = MaterialTheme.typography.bodySmall,
                    color = PPColor.OnNavySecondary,
                    modifier = Modifier.padding(top = 8.dp).testTag("variationTracker.totals"),
                )
            }
        },
    ) {
        stateItems(state, "variationTracker") { ready ->
            val t = ready.tracker
            if (!ready.allowed) {
                item { EmptyCard(stringResource(R.string.variations_not_allowed), "variationTracker.notAllowed") }
                return@stateItems
            }
            if (t == null) {
                // The tracker was turned off while the page was open (iOS: the list's Tracker button goes away).
                item { EmptyCard(stringResource(R.string.variation_tracker_off), "variationTracker.off") }
                return@stateItems
            }
            item { InfoCard(t, gate, busy, onUnlock) }
            message?.let { m -> item { MessageBanner(m, onDismiss) } }
            item { GroupTitle(stringResource(R.string.variation_tracker_group)) }
            item {
                PPCard(tag = "variationTracker.rows") {
                    t.rows.forEachIndexed { index, row ->
                        TrackerRow(row, tapPinned = t.canReorder && row.pinnedText != null) { onPinned(row) }
                        if (index < t.rows.lastIndex) RowDivider(start = 14.dp)
                    }
                }
            }
        }
    }
}

/** iOS `infoCard`: who changes the order, the number note, and the lock with Unlock order. */
@Composable
private fun InfoCard(tracker: VariationTracker, gate: ActionGate?, busy: Boolean, onUnlock: () -> Unit) {
    val info = when {
        // iOS `infoText`: no job (`project == nil`) first.
        !tracker.jobLoaded -> stringResource(R.string.variation_tracker_info_read_only)
        !tracker.canReorder -> stringResource(R.string.variation_tracker_info_managers)
        gate is ActionGate.Disabled -> gate.message
        // Android has no drag yet (known issue #159): the iPhone's read-only words.
        else -> stringResource(R.string.variation_tracker_info_read_only)
    }
    PPCard(tag = "variationTracker.infoCard", radius = 16.dp) {
        Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            IconTile(Icons.Rounded.Lock, PPFamily.Trade)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(info, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.testTag("variationTracker.info"))
                if (tracker.canReorder && tracker.numberNote.isNotEmpty()) {
                    Text(tracker.numberNote, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("variationTracker.numberNote"))
                }
                if (tracker.orderLocked) {
                    Text(
                        lockedText(tracker),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = PPInk.AmberText,
                        modifier = Modifier.testTag("variationTracker.locked"),
                    )
                    // Offered while the gate has an answer (no answer: not offered, as every online-only control).
                    if (tracker.canReorder && gate != null && gate != ActionGate.RulesUnavailable) {
                        TextButton(
                            onClick = onUnlock,
                            enabled = !busy && gate == ActionGate.Enabled,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("variationTracker.unlockOrder"),
                        ) {
                            Text(tracker.unlockLabel, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

/** iOS `lockedText`: "Locked by Sam · 15 Nov 2026. " + `VARIATION_ORDER_LOCKED_MESSAGE`. */
@Composable
private fun lockedText(tracker: VariationTracker): String {
    var line = if (tracker.lockedByName.isEmpty()) stringResource(R.string.variation_tracker_locked)
    else stringResource(R.string.variation_tracker_locked_by, tracker.lockedByName)
    if (tracker.lockedOn.isNotEmpty()) line += " · ${tracker.lockedOn}"
    return if (tracker.lockedMessage.isEmpty()) line else "$line. ${tracker.lockedMessage}"
}

/** iOS `messageBanner`: green tick, grey lock or orange triangle, the text and ✕. */
@Composable
private fun MessageBanner(message: TrackerMessage, onDismiss: () -> Unit) {
    val (icon, tint) = when (message.tone) {
        TrackerMessage.Tone.Ok -> Icons.Rounded.CheckCircle to PPInk.Green
        TrackerMessage.Tone.Locked -> Icons.Rounded.Lock to PPInk.Ink2
        TrackerMessage.Tone.Warn -> Icons.Rounded.Warning to PPInk.Amber
    }
    PPCard(tag = "variationTracker.message", radius = 16.dp) {
        Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                message.text ?: stringResource(
                    when (message.fallback) {
                        TrackerMessage.Fallback.RulesUnavailable -> R.string.engine_failed
                        TrackerMessage.Fallback.NotSaved -> R.string.variation_tracker_not_unlocked
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = PPInk.Ink,
                modifier = Modifier.weight(1f).padding(vertical = 8.dp).testTag("variationTracker.message.text"),
            )
            val dismiss = stringResource(R.string.variation_tracker_dismiss)
            IconButton(onClick = onDismiss, modifier = Modifier.testTag("variationTracker.message.dismiss").semantics { contentDescription = dismiss }) {
                Icon(Icons.Rounded.Close, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(16.dp))
            }
        }
    }
}

/** iOS `rowContent`: status dot, number (pin when it keeps its number), heading, status capsule. */
@Composable
private fun TrackerRow(row: VariationTrackerRow, tapPinned: Boolean, onTap: () -> Unit) {
    val colour = VariationColors.of(row.status)
    val hint = stringResource(R.string.variation_tracker_pinned_hint)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 50.dp)
            .then(
                if (tapPinned) Modifier.clickable(onClickLabel = hint, role = Role.Button, onClick = onTap) else Modifier,
            )
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag("variationTracker.row.${row.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(colour))
        val keeps = stringResource(R.string.variation_tracker_keeps_number)
        Row(Modifier.widthIn(min = 96.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                row.number,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = PPInk.Ink,
                modifier = Modifier.testTag("variationTracker.number.${row.id}"),
            )
            if (row.pinned) {
                Spacer(Modifier.width(4.dp))
                Icon(
                    Icons.Rounded.PushPin,
                    contentDescription = keeps,
                    tint = PPInk.Ink2,
                    modifier = Modifier.size(12.dp).testTag("variationTracker.pin.${row.id}"),
                )
            }
        }
        Text(
            row.heading.ifEmpty { stringResource(R.string.variation_tracker_untitled) },
            style = MaterialTheme.typography.bodyMedium,
            color = PPInk.Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        SitePill(statusTitle(row.status), colour, colour.copy(alpha = 0.14f), tag = "variationTracker.status.${row.id}")
    }
}
