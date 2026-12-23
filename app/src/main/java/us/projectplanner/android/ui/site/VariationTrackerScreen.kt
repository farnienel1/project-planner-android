package us.projectplanner.android.ui.site

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.data.VariationEditor
import us.projectplanner.android.data.VariationRenumberer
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

/**
 * The Tracker page (iOS `VariationTrackerView`): the job's variations live ([VariationsData]), its order, numbers, lock and
 * Reopen ([VariationTrackerController]) and their gate (`offlineAvailability('variations.renumber')`). One per page.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class VariationTrackerViewModel @Inject constructor(
    private val writer: FirestoreWriter,
    private val offlineGate: OfflineGate,
    private val connectivity: Connectivity,
    private val renumberer: VariationRenumberer,
    private val editor: VariationEditor,
) : ViewModel() {
    private val data = MutableStateFlow<VariationsData?>(null)
    private val actions = MutableStateFlow<VariationTrackerActions?>(null)
    private val _controller = MutableStateFlow<VariationTrackerController?>(null)

    /** What the page does, once [open] has run. */
    internal val controller: StateFlow<VariationTrackerController?> = _controller

    val state: StateFlow<SiteState<VariationsPage>> = data
        .flatMapLatest { it?.page ?: flowOf(SiteState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SiteState.Loading)

    /** The online-only gate of every change on the page, with the connection now; null until it is known. */
    val gate: StateFlow<ActionGate?> = actions
        .flatMapLatest { a -> a?.let { connectivity.isOnline.mapLatest { _ -> a.gate() } } ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun open(session: Session, shared: SessionDataViewModel, jobId: String, kind: String) {
        if (data.value != null) return
        data.value = VariationsData(shared.engine, shared.organization(session), shared.listener, session, jobId, kind, viewModelScope, withTracker = true)
        val tracker = VariationTrackerActions(shared.engine, writer, offlineGate, connectivity.isOnline, session)
        actions.value = tracker
        _controller.value = VariationTrackerController(shared.engine, renumberer, editor, tracker::unlockOrder, session, viewModelScope)
    }
}

@Composable
fun VariationTrackerScreen(viewModel: VariationTrackerViewModel, session: Session, shared: SessionDataViewModel, jobId: String, kind: String, onBack: () -> Unit) {
    LaunchedEffect(session, jobId) { viewModel.open(session, shared, jobId, kind) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val gate by viewModel.gate.collectAsStateWithLifecycle()
    val controller by viewModel.controller.collectAsStateWithLifecycle()
    val page = state.asPage()
    controller?.let { c ->
        LaunchedEffect(c, page) { (page as? PageState.Ready)?.value?.let(c::setPage) }
        LaunchedEffect(c, gate) { c.setGate(gate) }
        val ui by c.ui.collectAsStateWithLifecycle()
        VariationTrackerContent(page, gate, ui, c, onBack)
        ui.sheet?.let { NumberChangeSheet(it, ui.words, c) }
    }
}

/**
 * The page for one state (tests drive this), as iOS `VariationTrackerView`: the navy header, the info card (with the
 * number note, the order lock and Unlock order), the banner, then the rows in the tracker's order — Open ones dragged
 * after a long press or moved by ↑ ↓ — and "This order is not saved yet." at the foot when a drag ended outside the list.
 */
@Composable
internal fun VariationTrackerContent(state: PageState<VariationsPage>, gate: ActionGate?, ui: TrackerUi, actions: VariationTrackerPageActions, onBack: () -> Unit) {
    val waiting = ui.pendingRows != null && ui.dragging == null && !ui.busy
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) { TrackerPage(state, gate, ui, actions, onBack) }
        if (waiting) PendingOrderBar(canSave = gate == ActionGate.Enabled, actions)
    }
}

@Composable
private fun TrackerPage(state: PageState<VariationsPage>, gate: ActionGate?, ui: TrackerUi, actions: VariationTrackerPageActions, onBack: () -> Unit) {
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
            item { InfoCard(t, gate, ui.busy, actions::unlockOrder) }
            ui.message?.let { m -> item { MessageBanner(m, ui.words?.reopen, ui.busy, actions) } }
            item { GroupTitle(stringResource(R.string.variation_tracker_group)) }
            item { PPCard(tag = "variationTracker.rows") { TrackerRows(t, gate, ui, actions) } }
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
        gate == ActionGate.RulesUnavailable -> stringResource(R.string.engine_failed)
        else -> stringResource(R.string.variation_tracker_info_drag)
    }
    val movable = VariationTrackerController.canMove(tracker, gate)
    PPCard(tag = "variationTracker.infoCard", radius = 16.dp) {
        Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            IconTile(if (movable) Icons.Rounded.SwapVert else Icons.Rounded.Lock, PPFamily.Trade)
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

/** iOS `messageBanner`: green tick, grey lock or orange triangle, the text, Reopen under it where offered, and ✕. */
@Composable
private fun MessageBanner(message: TrackerMessage, reopen: String?, busy: Boolean, actions: VariationTrackerPageActions) {
    val (icon, tint) = when (message.tone) {
        TrackerMessage.Tone.Ok -> Icons.Rounded.CheckCircle to PPInk.Green
        TrackerMessage.Tone.Locked -> Icons.Rounded.Lock to PPInk.Ink2
        TrackerMessage.Tone.Warn -> Icons.Rounded.Warning to PPInk.Amber
    }
    PPCard(tag = "variationTracker.message", radius = 16.dp) {
        Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    message.text ?: stringResource(
                        when (message.fallback) {
                            TrackerMessage.Fallback.RulesUnavailable -> R.string.engine_failed
                            TrackerMessage.Fallback.NotSaved -> R.string.variation_tracker_not_unlocked
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = PPInk.Ink,
                    modifier = Modifier.padding(vertical = 8.dp).testTag("variationTracker.message.text"),
                )
                val id = message.reopenId
                if (id != null && reopen != null) {
                    TextButton(
                        onClick = { actions.reopen(id) },
                        enabled = !busy,
                        contentPadding = PaddingValues(horizontal = 0.dp),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("variationTracker.reopen"),
                    ) { Text(reopen, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold) }
                }
            }
            val dismiss = stringResource(R.string.variation_tracker_dismiss)
            IconButton(onClick = actions::dismissMessage, modifier = Modifier.testTag("variationTracker.message.dismiss").semantics { contentDescription = dismiss }) {
                Icon(Icons.Rounded.Close, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(16.dp))
            }
        }
    }
}

/** iOS `pendingOrderBar`: a drag that ended outside the list left its order on screen, not saved. */
@Composable
private fun PendingOrderBar(canSave: Boolean, actions: VariationTrackerPageActions) {
    Box(Modifier.fillMaxWidth().background(PPInk.Page).padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 8.dp)) {
        PPCard(tag = "variationTracker.pendingOrder", radius = 16.dp) {
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.variation_tracker_not_saved),
                    style = MaterialTheme.typography.bodySmall,
                    color = PPInk.Ink2,
                    modifier = Modifier.padding(vertical = 8.dp).testTag("variationTracker.pendingOrder.text"),
                )
                Row {
                    TextButton(onClick = actions::undoOrder, modifier = Modifier.heightIn(min = 48.dp).testTag("variationTracker.undoOrder")) {
                        Text(stringResource(R.string.variation_tracker_undo), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = actions::saveOrder, enabled = canSave, modifier = Modifier.heightIn(min = 48.dp).testTag("variationTracker.saveOrder")) {
                        Text(stringResource(R.string.variation_tracker_save_order), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/**
 * The rows, Open ones moved as on the iPhone: a long press picks a row up and the rows make room as the finger passes
 * them, the numbers following; lifting it over the list saves. A long press that does not move offers Change number
 * (iOS's context menu).
 */
@Composable
private fun TrackerRows(tracker: VariationTracker, gate: ActionGate?, ui: TrackerUi, actions: VariationTrackerPageActions) {
    val movable = VariationTrackerController.canMove(tracker, gate)
    val rows = ui.pendingRows ?: tracker.rows
    val open = rows.filterNot { it.pinned }.map { it.id }
    val places = remember { HashMap<String, ClosedFloatingPointRange<Float>>() }
    val shown by rememberUpdatedState(rows.map { it.id })
    val movableNow by rememberUpdatedState(movable && !ui.busy)
    val openNow by rememberUpdatedState(open)
    val act by rememberUpdatedState(actions)
    // Change number is offered on an Open row while no order waits to be saved.
    val mayRenumber by rememberUpdatedState(ui.words != null && ui.pendingRows == null)
    var menu by remember { mutableStateOf<String?>(null) }

    BoxWithConstraints {
        // Beside each other the dot, number, heading, status and arrows need this much at the phone's text size.
        val stacked = movable && maxWidth < 107.dp + 186.dp * LocalDensity.current.fontScale
        val numberWidth = if (maxWidth >= 340.dp) 96.dp else 72.dp
        Column(
            Modifier.pointerInput(Unit) {
                var picked: String? = null
                var over: String? = null
                var at = Offset.Zero
                var travelled = Offset.Zero
                fun rowAt(y: Float) = shown.firstOrNull { id -> places[id]?.contains(y) == true }
                detectDragGesturesAfterLongPress(
                    onDragStart = { start ->
                        picked = rowAt(start.y)?.takeIf { movableNow && it in openNow }
                        over = picked
                        at = start
                        travelled = Offset.Zero
                        picked?.let { act.startDrag(it) }
                    },
                    onDrag = { change, amount ->
                        if (picked != null) {
                            change.consume()
                            at = change.position
                            travelled += amount
                            // Only on entering a row, so one taller than the row picked up does not swap back and forth.
                            val row = rowAt(at.y)
                            if (row != null && row != over) act.dragOver(row)
                            over = row
                        }
                    },
                    onDragEnd = {
                        picked?.let { id ->
                            if (travelled.getDistance() <= viewConfiguration.touchSlop && mayRenumber) menu = id
                            act.endDrag(inside = at.x >= 0 && at.x <= size.width && at.y >= 0 && at.y <= size.height)
                        }
                        picked = null
                    },
                    onDragCancel = {
                        if (picked != null) act.endDrag(inside = false)
                        picked = null
                    },
                )
            },
        ) {
            rows.forEachIndexed { index, row ->
                key(row.id) {
                    Box(
                        Modifier
                            .onGloballyPositioned { places[row.id] = it.positionInParent().y..(it.positionInParent().y + it.size.height) }
                            .alpha(if (ui.pendingRows != null && ui.dragging == row.id) 0.5f else 1f),
                    ) {
                        TrackerRow(
                            row, stacked, numberWidth,
                            place = if (movable && !row.pinned) RowPlace(open.indexOf(row.id), open.size) else null,
                            enabled = !ui.busy,
                            changeNumber = ui.words?.changeNumber?.takeIf { ui.pendingRows == null },
                            tapPinned = tracker.canReorder && row.pinnedText != null,
                            actions = actions,
                        )
                        DropdownMenu(expanded = menu == row.id, onDismissRequest = { menu = null }) {
                            DropdownMenuItem(
                                text = { Text(ui.words?.changeNumber.orEmpty()) },
                                leadingIcon = { Icon(Icons.Rounded.Tag, contentDescription = null) },
                                onClick = { menu = null; actions.openNumber(row.id) },
                                modifier = Modifier.testTag("variationTracker.changeNumber.${row.id}"),
                            )
                        }
                    }
                    if (index < rows.lastIndex) RowDivider(start = 14.dp)
                }
            }
        }
    }
}

/** Where a row that can be moved stands among the Open ones: ↑ is off on the first, ↓ on the last. */
private class RowPlace(val index: Int, val count: Int)

/** iOS `rowContent`: the handle, status dot, number (pin when it keeps its number), heading, status capsule and ↑ ↓. */
@Composable
private fun TrackerRow(
    row: VariationTrackerRow,
    stacked: Boolean,
    numberWidth: Dp,
    place: RowPlace?,
    enabled: Boolean,
    changeNumber: String?,
    tapPinned: Boolean,
    actions: VariationTrackerPageActions,
) {
    val colour = VariationColors.of(row.status)
    val hint = stringResource(R.string.variation_tracker_pinned_hint)
    val up = stringResource(R.string.variation_tracker_move_up)
    val down = stringResource(R.string.variation_tracker_move_down)
    // TalkBack: the same moves and Change number from the row's own actions (iOS `accessibilityAction`).
    val spoken = if (place == null || !enabled) emptyList() else listOfNotNull(
        CustomAccessibilityAction(up) { actions.moveBy(row.id, -1); true }.takeIf { place.index > 0 },
        CustomAccessibilityAction(down) { actions.moveBy(row.id, 1); true }.takeIf { place.index < place.count - 1 },
        changeNumber?.let { label -> CustomAccessibilityAction(label) { actions.openNumber(row.id); true } },
    )
    Row(
        Modifier.fillMaxWidth().heightIn(min = 50.dp)
            .then(
                if (tapPinned) Modifier.clickable(onClickLabel = hint, role = Role.Button) { actions.showPinned(row) } else Modifier,
            )
            .then(if (spoken.isEmpty()) Modifier else Modifier.semantics(mergeDescendants = true) { customActions = spoken })
            .padding(horizontal = 14.dp, vertical = if (place != null) 2.dp else 8.dp)
            .testTag("variationTracker.row.${row.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (place != null) {
            Icon(Icons.Rounded.DragHandle, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(17.dp).testTag("variationTracker.handle.${row.id}"))
        }
        Box(Modifier.size(10.dp).clip(CircleShape).background(colour))
        if (stacked) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                RowNumber(row, Modifier)
                RowHeading(row, Modifier)
                SitePill(statusTitle(row.status), colour, colour.copy(alpha = 0.14f), tag = "variationTracker.status.${row.id}")
            }
        } else {
            RowNumber(row, Modifier.widthIn(min = numberWidth))
            RowHeading(row, Modifier.weight(1f))
            SitePill(statusTitle(row.status), colour, colour.copy(alpha = 0.14f), tag = "variationTracker.status.${row.id}")
        }
        if (place != null) {
            Column {
                MoveButton(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.variation_tracker_move_number_up, row.number), enabled && place.index > 0, "variationTracker.up.${row.id}") { actions.moveBy(row.id, -1) }
                MoveButton(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.variation_tracker_move_number_down, row.number), enabled && place.index < place.count - 1, "variationTracker.down.${row.id}") { actions.moveBy(row.id, 1) }
            }
        }
    }
}

@Composable
private fun RowNumber(row: VariationTrackerRow, modifier: Modifier) {
    val keeps = stringResource(R.string.variation_tracker_keeps_number)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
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
}

@Composable
private fun RowHeading(row: VariationTrackerRow, modifier: Modifier) = Text(
    row.heading.ifEmpty { stringResource(R.string.variation_tracker_untitled) },
    style = MaterialTheme.typography.bodyMedium,
    color = PPInk.Ink,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    modifier = modifier,
)

@Composable
private fun MoveButton(icon: ImageVector, label: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Box(
        Modifier.width(40.dp).height(34.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }.testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = PPInk.BlueText, modifier = Modifier.size(20.dp).alpha(if (enabled) 1f else 0.35f)) }
}

// MARK: - Change number (iOS `VariationNumberChangeSheet`)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NumberChangeSheet(sheet: NumberSheet, words: TrackerWords?, actions: VariationTrackerPageActions) {
    val saving by rememberUpdatedState(sheet.saving)
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { it != SheetValue.Hidden || !saving })
    ModalBottomSheet(onDismissRequest = actions::closeNumber, sheetState = state, containerColor = PPInk.Page, modifier = Modifier.testTag("variationNumberChange")) {
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() }
        NumberChangeBody(sheet, words, actions, Modifier.focusRequester(focus))
    }
    if (sheet.question != null) NumberReuseDialog(sheet.question, words, actions)
}

/** The sheet's content, on its own so a screen test can draw it without the sheet's window. */
@Composable
internal fun NumberChangeBody(sheet: NumberSheet, words: TrackerWords?, actions: VariationTrackerPageActions, field: Modifier = Modifier) {
    val title = words?.changeNumber.orEmpty()
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = actions::closeNumber, enabled = !sheet.saving, modifier = Modifier.testTag("variationNumberChange.cancel")) { Text(stringResource(R.string.variation_editor_cancel)) }
            if (sheet.saving) CircularProgressIndicator(Modifier.padding(end = 12.dp).size(22.dp).testTag("variationNumberChange.saving"), strokeWidth = 2.dp)
            else TextButton(onClick = actions::saveNumber, modifier = Modifier.testTag("variationNumberChange.save")) { Text(stringResource(R.string.variation_editor_save), fontWeight = FontWeight.Bold) }
        }
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("variationNumberChange.title"))
        OutlinedTextField(
            value = sheet.typed,
            onValueChange = actions::setNumber,
            placeholder = { Text(sheet.number, color = PPInk.Ink2) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { actions.saveNumber() }),
            modifier = field.fillMaxWidth().semantics { contentDescription = title }.testTag("variationNumberChange.field"),
        )
        val error = if (sheet.rulesUnavailable) stringResource(R.string.engine_failed) else sheet.error
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.AmberText, modifier = Modifier.testTag("variationNumberChange.error")) }
    }
}

/** The rulebook's question before a number another variation had is used again: "Use it again" / Cancel. */
@Composable
internal fun NumberReuseDialog(question: String, words: TrackerWords?, actions: VariationTrackerPageActions) {
    AlertDialog(
        onDismissRequest = actions::dismissQuestion,
        title = { Text(words?.changeNumber.orEmpty()) },
        text = { Text(question, modifier = Modifier.testTag("variationNumberChange.question")) },
        confirmButton = { TextButton(onClick = actions::useNumberAgain, modifier = Modifier.testTag("variationNumberChange.useAgain")) { Text(words?.useAgain.orEmpty()) } },
        dismissButton = { TextButton(onClick = actions::dismissQuestion, modifier = Modifier.testTag("variationNumberChange.keep")) { Text(stringResource(R.string.variation_editor_cancel)) } },
    )
}
