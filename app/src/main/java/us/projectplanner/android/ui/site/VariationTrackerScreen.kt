package us.projectplanner.android.ui.site

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.geometry.Rect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Numbers
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.onLongClick
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import us.projectplanner.android.ui.components.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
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
import us.projectplanner.android.data.UserDeleteReads
import us.projectplanner.android.data.VariationEditor
import us.projectplanner.android.data.VariationNotices
import us.projectplanner.android.data.VariationRenumbering
import us.projectplanner.android.data.VariationTracker
import us.projectplanner.android.data.VariationTrackerActions
import us.projectplanner.android.data.VariationTrackerLabels
import us.projectplanner.android.data.VariationTrackerRow
import us.projectplanner.android.data.VariationsData
import us.projectplanner.android.data.VariationsPage
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.OverviewTitle
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.nav.SaysWhatFailed
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import javax.inject.Inject

/**
 * The Tracker page (iOS `VariationTrackerView`): the job's variations live ([VariationsData]), its changes
 * ([VariationTrackerController] over [VariationTrackerActions]) and their gate
 * (`offlineAvailability('variations.renumber')`). One per page.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class VariationTrackerViewModel @Inject constructor(
    private val writer: FirestoreWriter,
    private val offlineGate: OfflineGate,
    private val connectivity: Connectivity,
    private val reads: UserDeleteReads,
    private val notices: VariationNotices,
    private val editor: VariationEditor,
) : ViewModel(), StartsAgain, SaysWhatFailed {
    private val data = MutableStateFlow<VariationsData?>(null)
    private val actions = MutableStateFlow<VariationTrackerActions?>(null)

    private val _controller = MutableStateFlow<VariationTrackerController?>(null)
    internal val controller: StateFlow<VariationTrackerController?> = _controller

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]). */
    override val failed: Flow<LateReason?>
        get() = _controller.flatMapLatest { c -> if (c == null) flowOf(null) else combine(c.message, c.number) { said, sheet -> sheet?.error ?: said } }
            .map { said ->
                val words = said?.text
                when {
                    said == null || said.tone == TrackerMessage.Tone.Ok -> null
                    // Saved, but the job's log did not update.
                    words != null && said.saved -> LateReason.Warning(R.string.variation_saved_title, words)
                    words != null -> LateReason.Words(words)
                    said.fallback == TrackerMessage.Fallback.NotSaved -> LateReason.Own(R.string.variation_tracker_not_unlocked)
                    said.fallback == TrackerMessage.Fallback.NoName -> LateReason.Own(R.string.variation_editor_no_name)
                    else -> LateReason.NoRules()
                }
            }

    override fun failedTold() {
        _controller.value?.closeNumber()
        _controller.value?.dismissMessage()
    }

    val state: StateFlow<SiteState<VariationsPage>> = data
        .flatMapLatest { it?.page ?: flowOf(SiteState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SiteState.Loading)

    /** The online-only gate of every change here, with the connection now; null until it is known. */
    val gate: StateFlow<ActionGate?> = actions
        .flatMapLatest { a -> a?.let { connectivity.isOnline.mapLatest { _ -> a.gate() } } ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun open(session: Session, shared: SessionDataViewModel, jobId: String, kind: String) {
        if (data.value != null) return
        data.value = VariationsData(shared.engine, shared.organization(session), shared.listener, session, jobId, kind, viewModelScope, withTracker = true)
        val changes = VariationTrackerActions(
            shared.engine, writer, offlineGate, connectivity.isOnline, session,
            VariationRenumbering(shared.engine, writer, reads, notices, session), editor, jobId,
        )
        actions.value = changes
        val controller = VariationTrackerController(viewModelScope, jobId, changes)
        _controller.value = controller
        viewModelScope.launch { state.collect { controller.setTracker((it as? SiteState.Ready)?.value?.tracker) } }
    }

    /** iOS `VariationTrackerView`: "Change number" is the view's own. */
    override fun startAgain() {
        _controller.value?.closeNumber()
    }
}

/** What a tap on the Tracker page does. */
internal data class VariationTrackerCalls(
    val onUnlock: () -> Unit = {},
    /** A Submitted or Closed row; true when Reopen may be offered with its words. */
    val onPinned: (VariationTrackerRow, Boolean) -> Unit = { _, _ -> },
    val onDismiss: () -> Unit = {},
    val onReopen: (VariationTrackerRow) -> Unit = {},
    /** ↑ (-1) or ↓ (1). */
    val onMoveBy: (String, Int) -> Unit = { _, _ -> },
    /** Dragged to this place among the open variations. */
    val onMoveTo: (String, Int) -> Unit = { _, _ -> },
    /** An open row: Change number. */
    val onNumber: (VariationTrackerRow) -> Unit = {},
)

@Composable
fun VariationTrackerScreen(viewModel: VariationTrackerViewModel, session: Session, shared: SessionDataViewModel, jobId: String, kind: String, onBack: () -> Unit) {
    LaunchedEffect(session, jobId) { viewModel.open(session, shared, jobId, kind) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val gate by viewModel.gate.collectAsStateWithLifecycle()
    val opened by viewModel.controller.collectAsStateWithLifecycle()
    val controller = opened
    if (controller == null) {
        VariationTrackerContent(state.asPage(), gate, busy = false, message = null, onBack = onBack, calls = VariationTrackerCalls())
        return
    }
    val busy by controller.busy.collectAsStateWithLifecycle()
    val message by controller.message.collectAsStateWithLifecycle()
    val moving by controller.moving.collectAsStateWithLifecycle()
    val number by controller.number.collectAsStateWithLifecycle()
    VariationTrackerContent(
        state = state.asPage(),
        gate = gate,
        busy = busy,
        message = message,
        moving = moving,
        onBack = onBack,
        calls = VariationTrackerCalls(
            onUnlock = controller::unlockOrder,
            onPinned = controller::showPinned,
            onDismiss = controller::dismissMessage,
            onReopen = controller::reopen,
            onMoveBy = controller::moveBy,
            onMoveTo = controller::moveTo,
            onNumber = controller::openNumber,
        ),
    )
    number?.let { sheet ->
        val shown = (state as? SiteState.Ready)?.value?.tracker ?: return@let
        VariationNumberSheet(sheet, shown.labels, canSave = shown.base != null, onType = controller::typeNumber, onCancel = controller::closeNumber, onSave = controller::saveNumber, onKeep = controller::keepNumber)
    }
}

/**
 * The page for one state (tests drive this), as iOS `VariationTrackerView`: the navy header, the info card (with the
 * number note, the order lock and Unlock order), the banner with Reopen, then the rows in the tracker's order. An open row
 * moves with ↑ ↓ or a long press and drag; a tap on it is Change number (iOS: its long-press menu). [moving]: the order
 * being saved.
 */
@Composable
internal fun VariationTrackerContent(
    state: PageState<VariationsPage>,
    gate: ActionGate?,
    busy: Boolean,
    message: TrackerMessage?,
    onBack: () -> Unit,
    calls: VariationTrackerCalls,
    moving: List<VariationTrackerRow>? = null,
) {
    val page = (state as? PageState.Ready)?.value
    val tracker = page?.tracker
    val list = rememberLazyListState()
    PPPage(
        title = stringResource(R.string.variation_tracker_title),
        tag = "variationTracker",
        onBack = onBack,
        listState = list,
        header = {
            // Not read: no "0 variations" over it.
            if (page != null && tracker != null && (state as? PageState.Ready)?.unread == null) {
                OverviewTitle(
                    eyebrow = jobLine(page.job.jobNumber, page.job.siteName),
                    count = "${tracker.count}",
                    label = pluralStringResource(R.plurals.variation_tracker_count, tracker.count),
                    tag = "variationTracker.header",
                    modifier = Modifier.padding(top = 12.dp),
                )
                Text(
                    stringResource(
                        R.string.variation_tracker_totals, tracker.hours,
                        pluralStringResource(R.plurals.variation_editor_materials, tracker.materials, tracker.materials), tracker.evidence,
                    ),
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
            val unread = ready.trackerUnread
            if (t == null && unread != null) {
                item { NotReadCard(unread, "variationTracker", record = true) }
                return@stateItems
            }
            if (t == null) {
                // The tracker was turned off while the page was open (iOS: the list's Tracker button goes away).
                item { EmptyCard(stringResource(R.string.variation_tracker_off), "variationTracker.off") }
                return@stateItems
            }
            // iOS `canDrag`, `busy` apart: the controls stay in their places, greyed, while a change saves.
            val canMove = t.base != null && !t.orderLocked && gate == ActionGate.Enabled
            // Its settings have not come yet: said in place of "Drag an open variation…", as nothing can be moved before they have.
            item { if (unread != null) NotReadCard(unread, "variationTracker", record = true) else InfoCard(t, gate, busy, canMove, calls.onUnlock) }
            message?.let { m -> item { MessageBanner(m, t.labels.reopen, canReopen = canMove && !busy, calls.onReopen, calls.onDismiss) } }
            item { GroupTitle(stringResource(R.string.variation_tracker_group)) }
            item { TrackerRows(moving ?: t.rows, t, canMove, busy, list, calls) }
        }
    }
}

/**
 * The rows; a drag drops the row among the open ones, by how many of them it is below. With the finger near the top or bottom of
 * what is in sight, [list] scrolls on under it, as the iPhone's does, so a row reaches every place of a long list in one drag.
 */
@Composable
private fun TrackerRows(rows: List<VariationTrackerRow>, tracker: VariationTracker, canMove: Boolean, busy: Boolean, list: ScrollableState, calls: VariationTrackerCalls) {
    val open = rows.filterNot { it.pinned }.map { it.id }
    val centres = remember { mutableStateMapOf<String, Float>() }
    var dragging by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    var held by remember { mutableStateOf<String?>(null) }
    val drop by rememberUpdatedState(calls.onMoveTo)
    // Where the finger holds the row, from its middle; the rows' own place on the page and the part of it in sight.
    var grip by remember { mutableFloatStateOf(0f) }
    var pulled by remember { mutableStateOf(false) }
    // How far the finger is from where it went down: the list scrolls only that way, so a row taken up from the bottom goes up at once.
    var moved by remember { mutableStateOf(Offset.Zero) }
    var whole by remember { mutableStateOf(Rect.Zero) }
    var inSight by remember { mutableStateOf(Rect.Zero) }
    val edge = with(LocalDensity.current) { SCROLL_EDGE.toPx() }
    // How far into the edge the finger is, up to 1; below nought at the top. 0 where there is no more to scroll to.
    fun near(): Float {
        val finger = dragging?.takeIf { pulled }?.let { centres[it] }?.plus(grip + offset) ?: return 0f
        return when {
            whole.bottom > inSight.bottom + 1f && finger > inSight.bottom - edge && moved.y > 0f -> (finger - inSight.bottom + edge) / edge
            whole.top < inSight.top - 1f && finger < inSight.top + edge && moved.y < 0f -> (finger - inSight.top - edge) / edge
            else -> 0f
        }.coerceIn(-1f, 1f)
    }
    val scrolls by remember(edge) { derivedStateOf { near() != 0f } }
    LaunchedEffect(scrolls) {
        var last = if (scrolls) withFrameNanos { it } else return@LaunchedEffect
        while (scrolls) {
            val now = withFrameNanos { it }
            // The row stays under the finger: what the page moves up, it goes further down.
            offset += list.dispatchRawDelta(near() * SCROLL_EDGES_A_SECOND * edge * (now - last) / 1_000_000_000f)
            last = now
        }
    }
    PPCard(
        tag = "variationTracker.rows",
        modifier = Modifier.onGloballyPositioned {
            whole = Rect(it.positionInRoot(), it.size.toSize())
            inSight = it.boundsInRoot()
        },
    ) {
        rows.forEachIndexed { index, row ->
            val movable = canMove && !row.pinned
            val drag = if (!movable || busy) Modifier else Modifier.pointerInput(row.id, open) {
                detectDragGesturesAfterLongPress(
                    onDragStart = {
                        dragging = row.id
                        offset = 0f
                        grip = it.y - size.height / 2f
                        pulled = false
                        moved = Offset.Zero
                    },
                    onDrag = { change, amount ->
                        change.consume()
                        offset += amount.y
                        moved += amount
                        if (moved.getDistance() >= viewConfiguration.touchSlop) pulled = true
                    },
                    onDragEnd = {
                        val at = centres[row.id]?.plus(offset)
                        dragging = null
                        // iOS `.contextMenu` beside `.onDrag`: a long press that never moved offers Change number.
                        if (!pulled) held = row.id
                        else if (at != null) drop(row.id, open.count { it != row.id && (centres[it] ?: Float.MAX_VALUE) < at })
                    },
                    onDragCancel = { dragging = null },
                )
            }
            Column(Modifier.zIndex(if (dragging == row.id) 1f else 0f)) {
                TrackerRow(
                    row = row,
                    onTap = if (tracker.canReorder && row.pinnedText != null) ({ calls.onPinned(row, canMove && !busy) }) else null,
                    onHold = if (movable && !busy) ({ calls.onNumber(row) }) else null,
                    holdLabel = tracker.labels.changeNumber,
                    modifier = Modifier
                        // Not `boundsInRoot`: a row off the screen has none, and would count as above every other.
                        .onGloballyPositioned { centres[row.id] = it.positionInRoot().y + it.size.height / 2f }
                        .graphicsLayer {
                            if (dragging == row.id) {
                                translationY = offset
                                alpha = 0.9f
                            }
                        },
                    drag = drag,
                    movable = movable,
                ) {
                    if (movable) {
                        val place = open.indexOf(row.id)
                        MoveButton(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.variation_tracker_move_up, row.number), "variationTracker.up.${row.id}", !busy && place > 0) { calls.onMoveBy(row.id, -1) }
                        MoveButton(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.variation_tracker_move_down, row.number), "variationTracker.down.${row.id}", !busy && place < open.lastIndex) { calls.onMoveBy(row.id, 1) }
                    }
                }
                // iOS `.contextMenu` with `variationNumberChangeButtonLabel` and its "number" symbol.
                DropdownMenu(expanded = held == row.id && movable && !busy, onDismissRequest = { held = null }) {
                    DropdownMenuItem(
                        text = { Text(tracker.labels.changeNumber) },
                        leadingIcon = { Icon(Icons.Rounded.Numbers, contentDescription = null) },
                        onClick = {
                            held = null
                            calls.onNumber(row)
                        },
                        modifier = Modifier.testTag("variationTracker.changeNumber.${row.id}"),
                    )
                }
                if (index < rows.lastIndex) RowDivider(start = 14.dp)
            }
        }
    }
}

/** How near the top or bottom a dragged row scrolls the page, and how fast at the very edge: so many times that room in a second. */
private val SCROLL_EDGE = 72.dp
private const val SCROLL_EDGES_A_SECOND = 8f

@Composable
private fun MoveButton(icon: ImageVector, label: String, tag: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp).testTag(tag).semantics { contentDescription = label }) {
        Icon(icon, contentDescription = null, tint = if (enabled) PPInk.Blue else PPInk.Ink3)
    }
}

/** iOS `infoCard`: who changes the order, the number note, and the lock with Unlock order. */
@Composable
private fun InfoCard(tracker: VariationTracker, gate: ActionGate?, busy: Boolean, canMove: Boolean, onUnlock: () -> Unit) {
    val info = when {
        // iOS `infoText`: no job (`project == nil`) first.
        !tracker.jobLoaded -> stringResource(R.string.variation_tracker_info_read_only)
        !tracker.canReorder -> stringResource(R.string.variation_tracker_info_managers)
        gate is ActionGate.Disabled -> gate.message
        else -> stringResource(R.string.variation_tracker_info_drag)
    }
    PPCard(tag = "variationTracker.infoCard") {
        Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            IconTile(if (canMove) Icons.Rounded.SwapVert else Icons.Rounded.Lock, PPFamily.Trade)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(info, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.testTag("variationTracker.info"))
                if (canMove) {
                    Text(stringResource(R.string.variation_tracker_info_tap), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("variationTracker.tapNote"))
                }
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

/** iOS `messageBanner`: green tick, grey lock or orange triangle, the text, Reopen for a Submitted or Closed row, and ✕. */
@Composable
private fun MessageBanner(message: TrackerMessage, reopenLabel: String, canReopen: Boolean, onReopen: (VariationTrackerRow) -> Unit, onDismiss: () -> Unit) {
    val (icon, tint) = when (message.tone) {
        TrackerMessage.Tone.Ok -> Icons.Rounded.CheckCircle to PPInk.Green
        TrackerMessage.Tone.Locked -> Icons.Rounded.Lock to PPInk.Ink2
        TrackerMessage.Tone.Warn -> Icons.Rounded.Warning to PPInk.Amber
    }
    PPCard(tag = "variationTracker.message") {
        Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(messageText(message), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink, modifier = Modifier.spokenWhenItAppears().testTag("variationTracker.message.text"))
                message.reopen?.let { row ->
                    TextButton(onClick = { onReopen(row) }, enabled = canReopen, modifier = Modifier.heightIn(min = 48.dp).testTag("variationTracker.message.reopen")) {
                        Text(reopenLabel, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            val dismiss = stringResource(R.string.variation_tracker_dismiss)
            IconButton(onClick = onDismiss, modifier = Modifier.testTag("variationTracker.message.dismiss").semantics { contentDescription = dismiss }) {
                Icon(Icons.Rounded.Close, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun messageText(message: TrackerMessage): String = message.text ?: stringResource(
    when (message.fallback) {
        TrackerMessage.Fallback.RulesUnavailable -> R.string.engine_failed
        TrackerMessage.Fallback.NotSaved -> R.string.variation_tracker_not_unlocked
        TrackerMessage.Fallback.NoName -> R.string.variation_editor_no_name
    },
)

/**
 * iOS `rowContent`: the handle, status dot, number (pin when it keeps its number), the heading on one line, the status
 * capsule, then ↑ ↓. Two lines, with more of the heading, where the text is larger or the phone narrower than leaves a word
 * of it. [onHold]: what TalkBack's long press does (iOS `.accessibilityAction(named:)`).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrackerRow(
    row: VariationTrackerRow,
    onTap: (() -> Unit)?,
    onHold: (() -> Unit)?,
    holdLabel: String,
    modifier: Modifier = Modifier,
    drag: Modifier = Modifier,
    movable: Boolean = false,
    controls: @Composable RowScope.() -> Unit,
) {
    val colour = VariationColors.of(row.status)
    val pinnedHint = stringResource(R.string.variation_tracker_pinned_hint)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val oneLine = maxWidth >= ONE_LINE_WIDTH * LocalDensity.current.fontScale
        Row(
            Modifier.fillMaxWidth().heightIn(min = 50.dp)
                .then(if (onTap != null) Modifier.clickable(onClickLabel = pinnedHint, role = Role.Button, onClick = onTap) else Modifier)
                .then(
                    if (onHold == null) Modifier
                    else Modifier.semantics(mergeDescendants = true) {
                        onLongClick(holdLabel) {
                            onHold()
                            true
                        }
                    },
                )
                .then(drag)
                .padding(start = 14.dp, end = if (movable) 6.dp else 14.dp, top = 8.dp, bottom = 8.dp)
                .testTag("variationTracker.row.${row.id}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (movable) {
                // iOS `line.3.horizontal`, hidden from the screen reader: the two arrows say what moves.
                Icon(Icons.Rounded.Menu, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(18.dp).testTag("variationTracker.handle.${row.id}"))
                Spacer(Modifier.width(10.dp))
            }
            Box(Modifier.size(10.dp).clip(CircleShape).background(colour))
            Spacer(Modifier.width(10.dp))
            if (oneLine) {
                TrackerNumber(row, Modifier.widthIn(min = 56.dp, max = 96.dp))
                Spacer(Modifier.width(10.dp))
                TrackerHeading(row, lines = 1, Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                TrackerStatus(row, colour)
            } else Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    TrackerNumber(row)
                    TrackerStatus(row, colour)
                }
                TrackerHeading(row, lines = 2)
            }
            controls()
        }
    }
}

/** From this width (at the ordinary text size) a row's number, status and arrows leave room for a word or two of its heading. */
private val ONE_LINE_WIDTH = 345.dp

@Composable
private fun TrackerNumber(row: VariationTrackerRow, modifier: Modifier = Modifier) {
    val keeps = stringResource(R.string.variation_tracker_keeps_number)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            row.number,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = PPInk.Ink,
            modifier = Modifier.weight(1f, fill = false).testTag("variationTracker.number.${row.id}"),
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
}

@Composable
private fun TrackerHeading(row: VariationTrackerRow, lines: Int, modifier: Modifier = Modifier) = Text(
    row.heading.ifEmpty { stringResource(R.string.variation_tracker_untitled) },
    style = MaterialTheme.typography.bodyMedium,
    color = PPInk.Ink,
    maxLines = lines,
    overflow = TextOverflow.Ellipsis,
    modifier = modifier.testTag("variationTracker.heading.${row.id}"),
)

@Composable
private fun TrackerStatus(row: VariationTrackerRow, colour: Color) =
    SitePill(statusTitle(row.status), colour, colour.copy(alpha = 0.14f), tag = "variationTracker.status.${row.id}")

// MARK: - Change number

/**
 * iOS `VariationNumberChangeSheet`: `VARIATION_NUMBER_CHANGE_BUTTON_LABEL`, the number as it is now to type over, why it was
 * refused, and the question before a number another variation had is used again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VariationNumberSheet(
    ui: NumberChangeUi, labels: VariationTrackerLabels, canSave: Boolean, onType: (String) -> Unit, onCancel: () -> Unit, onSave: (Boolean) -> Unit, onKeep: () -> Unit,
) {
    val saving by rememberUpdatedState(ui.saving)
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { it != SheetValue.Hidden || !saving })
    ModalBottomSheet(onDismissRequest = onCancel, sheetState = sheet) {
        VariationNumberBody(ui, labels, onType, onCancel, onSave, canSave)
    }
    ui.question?.let { VariationReuseDialog(it, labels, onUse = { onSave(true) }, onKeep = onKeep, canUse = canSave) }
}

/**
 * The sheet's content, on its own so a screen test can draw it without the sheet's window. [canSave]: the tracker's settings are read;
 * while they are read again (the page came back) Save waits, greyed.
 */
@Composable
internal fun VariationNumberBody(
    ui: NumberChangeUi, labels: VariationTrackerLabels, onType: (String) -> Unit, onCancel: () -> Unit, onSave: (Boolean) -> Unit, canSave: Boolean = true,
) {
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Cancel and Save on one line, the title under them, so large text wraps whole words only.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            TextButton(onClick = onCancel, enabled = !ui.saving, modifier = Modifier.testTag("variationNumberChange.cancel")) { Text(stringResource(R.string.variation_editor_cancel)) }
            TextButton(onClick = { onSave(false) }, enabled = canSave && !ui.saving, modifier = Modifier.testTag("variationNumberChange.save")) {
                if (ui.saving) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Text(stringResource(R.string.variation_editor_save), fontWeight = FontWeight.Bold)
            }
        }
        Text(labels.changeNumber, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("variationNumberChange.title"))
        val title = labels.changeNumber
        OutlinedTextField(
            value = ui.typed,
            onValueChange = onType,
            enabled = !ui.saving,
            placeholder = { Text(ui.row.number) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (canSave) onSave(false) }),
            modifier = Modifier.fillMaxWidth().testTag("variationNumberChange.field").spokenField(title, ui.typed),
        )
        ui.error?.let {
            Text(messageText(it), style = MaterialTheme.typography.bodyMedium, color = PPInk.AmberText, modifier = Modifier.spokenWhenItAppears().testTag("variationNumberChange.error"))
        }
    }
}

/** iOS alert on `needsConfirm`: the rulebook's question, `VARIATION_NUMBER_REUSE_CONFIRM_BUTTON_LABEL` and Cancel. */
@Composable
internal fun VariationReuseDialog(question: String, labels: VariationTrackerLabels, onUse: () -> Unit, onKeep: () -> Unit, canUse: Boolean = true) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(labels.changeNumber) },
        text = { Text(question, modifier = Modifier.testTag("variationNumberChange.question")) },
        confirmButton = { TextButton(onClick = onUse, enabled = canUse, modifier = Modifier.testTag("variationNumberChange.useAgain")) { Text(labels.useAgain) } },
        dismissButton = { TextButton(onClick = onKeep, modifier = Modifier.testTag("variationNumberChange.keep")) { Text(stringResource(R.string.variation_editor_cancel)) } },
    )
}
