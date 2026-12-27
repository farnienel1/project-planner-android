package us.projectplanner.android.ui.site

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.LocationOff
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.WbSunny
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import us.projectplanner.android.ui.components.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SiteMapJobDay
import us.projectplanner.android.data.SiteMapJobView
import us.projectplanner.android.data.SiteMapPage
import us.projectplanner.android.data.SiteMapUnplacedJob
import us.projectplanner.android.data.WeekBookings
import us.projectplanner.android.rulebook.MapPoint
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.booking.BookingEditNotice
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.components.CardLook
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.InfoRow
import us.projectplanner.android.ui.components.LoadingRow
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PPSwitch
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.SectionTitle
import us.projectplanner.android.ui.components.cardRows
import us.projectplanner.android.ui.components.ownKeys
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.map.JOB_SPAN
import us.projectplanner.android.ui.map.London
import us.projectplanner.android.ui.map.MapPin
import us.projectplanner.android.ui.map.OsmMap
import us.projectplanner.android.ui.map.OsmMapState
import us.projectplanner.android.ui.map.PinPickerDialog
import us.projectplanner.android.ui.map.WithMapTiles
import us.projectplanner.android.ui.map.rememberOsmMapState
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPSystem
import kotlin.math.PI
import kotlin.math.cos

internal fun JsonObject.idText(): String? = text("id")

/** What the site map's controls do. */
data class SiteMapActions(
    val onBack: () -> Unit = {},
    val onShift: (Int) -> Unit = {},
    val onCompleted: (Boolean) -> Unit = {},
    val onSelect: (String?) -> Unit = {},
    val onRetryLookups: () -> Unit = {},
    val onAskPin: (SiteMapUnplacedJob) -> Unit = {},
    val onClosePin: () -> Unit = {},
    val onUsePin: (MapPoint) -> Unit = {},
    /** "Try again": the rules had no answer, or some bookings could not be loaded. */
    val onRetry: () -> Unit = {},
    /** OK on "the pin was not saved". */
    val onPinNotSavedSeen: () -> Unit = {},
)

@Composable
fun SiteMapScreen(viewModel: SiteMapViewModel, session: Session, shared: SessionDataViewModel, onBack: () -> Unit) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    WithMapTiles {
        SiteMapContent(
            ui,
            SiteMapActions(
                onBack, viewModel::shift, viewModel::showCompleted, viewModel::select, viewModel::retryLookups,
                viewModel::askPin, viewModel::closePin, viewModel::usePin, viewModel::retry, viewModel::dismissPinNotSaved,
            ),
            notice, viewModel::noticeShown,
        )
    }
}

/** iOS system `.blue` / `.red` (light or dark with the app). */
private fun kindColour(kind: String): Color = if (kind == "smallWorks") PPSystem.Red else PPSystem.Blue

/** iOS opens the map about 10 miles each way around the office. */
private const val OFFICE_RADIUS_METRES = 16_093.0
private const val METRES_PER_DEGREE = 111_320.0

/** Without an office pin: the country's capital, 0.12 degrees across (iOS `defaultMapSpan`). */
private const val DEFAULT_SPAN = 0.12

/** The card just opened is on the page for this long before it takes the focus: a screen reader has to know it first. */
private const val CARD_FOCUS_WAIT_MS = 250L

/** Moves a screen reader (or a keyboard) to the card when its job was opened from a row further down the page. */
private class CardFocus(private val list: LazyListState) {
    /** One more for each job opened from its row: the name is then a new one, which can take the focus again. */
    var turn by mutableIntStateOf(0)
        private set
    private var asked = false
    private val requester = FocusRequester()
    private var place: LayoutCoordinates? = null

    /** On the card's name, which takes the focus. */
    val name: Modifier = Modifier.onPlaced { place = it }.focusRequester(requester).focusable()

    fun ask() {
        asked = true
        turn++
    }

    /** Not once the page is being moved, or the name is out of view: the focus would pull the page back. */
    suspend fun give() {
        if (!asked) return
        asked = false
        delay(CARD_FOCUS_WAIT_MS)
        val inView = place?.let { it.isAttached && !it.boundsInRoot().isEmpty } == true
        if (inView && !list.isScrollInProgress) requester.requestFocus()
    }
}

internal fun openingArea(office: MapPoint?, capital: MapPoint? = null): OsmMapState.MapArea {
    if (office == null) return OsmMapState.MapArea(capital ?: London, DEFAULT_SPAN)
    val span = 2 * OFFICE_RADIUS_METRES / METRES_PER_DEGREE
    return OsmMapState.MapArea(office, span, span / cos(office.latitude * PI / 180).coerceAtLeast(0.01))
}

/**
 * iOS `OrgSitesMapView` for one state (tests drive this): the key and "Show completed jobs", the jobs that could not be
 * placed, the map with a pin for each job, the tapped job's card, and the jobs on the map as a list (web
 * `SiteMapJobButtons`; the iPhone has none, and no way of its own through pins on the same spot): two jobs at one postcode
 * have their pins exactly on top of each other, so each is opened from its row. The map asks for no pictures unless the
 * screen provides them ([us.projectplanner.android.ui.map.LocalMapTiles]).
 */
@Composable
internal fun SiteMapContent(ui: SiteMapUi, actions: SiteMapActions = SiteMapActions(), notice: BookingEditRouting.Notice? = null, onNoticeShown: (Long) -> Unit = {}) {
    Box(Modifier.fillMaxSize()) {
        MapPage(ui, actions)
        // Previous or Next with no answer from the rulebook: the short message Daily overview has (#1031).
        BookingEditNotice(notice, onNoticeShown, tag = "siteMap.notice", modifier = Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun MapPage(ui: SiteMapUi, actions: SiteMapActions) {
    val page = (ui.page as? PageState.Ready)?.value
    val unread = (ui.page as? PageState.Ready)?.unread
    var listing by rememberSaveable { mutableStateOf(false) }
    val chosen = page?.jobs?.firstOrNull { it.id == ui.selected && it.point != null }
    if (page != null) {
        // The chosen job left the map (another day, moved, finished): its card goes too, as iOS.
        LaunchedEffect(ui.selected, chosen == null) { if (ui.selected != null && chosen == null) actions.onSelect(null) }
    }
    val map = if (page != null) rememberOsmMapState { openingArea(page.office, page.capital) } else null
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val cardFocus = remember(list) { CardFocus(list) }
    /** A job opened from its pin or its row: the map goes to it and its card opens (iOS `didSelect`). */
    val open = { job: SiteMapJobView ->
        job.point?.let { map?.show(OsmMapState.MapArea(it, JOB_SPAN)) }
        actions.onSelect(job.id)
    }
    PPPage(plainBar = true, title = stringResource(R.string.site_map_title), tag = "siteMap", onBack = actions.onBack, listState = list) {
        if (ui.page is PageState.RulesUnavailable) item { Problem(stringResource(R.string.engine_failed), "siteMap.rulesUnavailable", actions.onRetry) }
        else stateItems(ui.page, "siteMap", saysUnread = true) { ready ->
            // One item, so the map is always the item after it ([MAP_ROW]).
            item {
                Column {
                    Controls(ui.completed, actions.onCompleted)
                    ready.unplacedText?.let { text -> UnplacedRow(text) { listing = true } }
                    if (ready.locating) Note(stringResource(R.string.site_map_locating), "siteMap.locating")
                }
            }
            if (map != null) item(key = "map") {
                OsmMap(
                    map,
                    pins = ready.jobs.mapNotNull { job ->
                        // Under the pin too, as the iPhone's markers have it.
                        val name = "${job.jobNumber} ${job.siteName}".trim()
                        job.point?.let { MapPin(job.id, it, stringResource(R.string.site_map_pin, name, kindText(job.kind)), kindColour(job.kind), name) }
                    },
                    tag = "siteMap.map",
                    // The rest of the page shows below it, so there is always somewhere to scroll from.
                    modifier = Modifier.fillMaxWidth().fillParentMaxHeight(if (chosen != null) 0.45f else 0.62f),
                    selectedPin = chosen?.id,
                    onPin = { id -> ready.jobs.firstOrNull { it.id == id }?.let(open) },
                    onTap = { actions.onSelect(null) },
                )
            }
            when {
                chosen != null -> item(key = "card") { JobCard(chosen, ready, ui.jobDay, actions, cardFocus) }
                // A finished job shows on a day it is booked on, so there may be one until the day's bookings are here.
                ready.jobs.isEmpty() && ready.bookings == WeekBookings.Loading -> item { LoadingRow("siteMap.jobs") }
                ready.jobs.isEmpty() && ready.bookings == WeekBookings.RulesUnavailable ->
                    item { Problem(stringResource(R.string.engine_failed), "siteMap.jobs.rulesUnavailable", actions.onRetry) }
                ready.jobs.isEmpty() && unread != null -> item { NotReadCard(unread, "siteMap.jobs") }
                ready.jobs.isEmpty() -> item { EmptyCard(stringResource(R.string.site_map_empty), "siteMap.empty") }
                else -> item { Hint() }
            }
            val placed = ready.jobs.filter { it.point != null }
            if (placed.isNotEmpty()) {
                item(key = "jobs") { SectionTitle(stringResource(R.string.site_map_jobs), Modifier.semantics { heading() }.testTag("siteMap.jobs"), rounded = false) }
                val keys = rowKeys(placed)
                itemsIndexed(placed, key = { index, _ -> keys[index] }) { index, job ->
                    PlacedJobRow(job, chosen = job.id == chosen?.id, first = index == 0, last = index == placed.lastIndex) {
                        open(job)
                        scope.launch {
                            list.animateScrollToItem(MAP_ROW)
                            cardFocus.ask()
                        }
                    }
                }
            }
        }
    }
    if (listing && page != null) UnplacedSheet(page.unplaced, actions, onClose = { listing = false })
    ui.pin?.let { draft ->
        // The pin dropped is kept under its job: it is never on another job's map after Android ended the app (known issue #1541).
        key(draft.job.kind, draft.job.id) {
            PinPickerDialog(
                pin = null,
                // Opens where the site map is looking (iOS `initialCoordinate: region.center`).
                start = map?.centre ?: page?.office ?: page?.capital,
                onCancel = actions.onClosePin,
                onUse = actions.onUsePin,
                saving = draft.saving,
                message = draft.error?.let { pinErrorText(it) },
            )
        }
    }
    ui.pinNotSaved?.takeUnless { LocalAppLockCovering.current }?.let { late ->
        AlertDialog(
            onDismissRequest = actions.onPinNotSavedSeen,
            // Its page has closed, so the alert says which job, as the list of jobs with no pin names it.
            title = { Text(late.job.siteName.ifEmpty { stringResource(R.string.site_map_untitled) }, modifier = Modifier.testTag("siteMap.pinNotSaved.title")) },
            text = { Text(pinErrorText(late.error), modifier = Modifier.testTag("siteMap.pinNotSaved")) },
            confirmButton = { TextButton(onClick = actions.onPinNotSavedSeen, modifier = Modifier.testTag("siteMap.pinNotSaved.ok")) { Text(stringResource(R.string.catalogue_ok)) } },
        )
    }
}

@Composable
private fun pinErrorText(error: SiteMapPinError): String = when (error) {
    is SiteMapPinError.Message -> error.text
    SiteMapPinError.RulesUnavailable -> stringResource(R.string.engine_failed)
    SiteMapPinError.NotUsable -> stringResource(R.string.site_map_pin_unusable)
    SiteMapPinError.Failed -> stringResource(R.string.site_map_pin_failed)
}

/**
 * The map's row: after the bar's, "Last updated"'s and the controls', which are always there ([stateItems]). A number, as a list
 * finds a row by its key only while that row is on the screen, and the map is not when a job far down is pressed.
 */
private const val MAP_ROW = 3

@Composable
private fun kindText(kind: String) = stringResource(if (kind == "smallWorks") R.string.site_map_small_works_kind else R.string.site_map_project)

/** iOS `mapControlsBar`: the two pins' key and "Show completed jobs". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Controls(completed: Boolean, onCompleted: (Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth().background(PPInk.Page).padding(horizontal = 16.dp, vertical = 6.dp)) {
        val key = stringResource(R.string.site_map_key)
        FlowRow(Modifier.clearAndSetSemantics { contentDescription = key }.testTag("siteMap.key"), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            KeyDot(PPSystem.Blue, stringResource(R.string.site_map_project))
            KeyDot(PPSystem.Red, stringResource(R.string.site_map_small_works))
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(completed, role = Role.Switch, onValueChange = onCompleted).testTag("siteMap.completed"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.site_map_show_completed), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.weight(1f).padding(end = 12.dp))
            PPSwitch(checked = completed, onCheckedChange = null)
        }
    }
}

@Composable
private fun KeyDot(colour: Color, text: String) {
    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(colour))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2)
    }
}

/** "2 jobs could not be placed on the map." and "See which". */
@Composable
private fun UnplacedRow(text: String, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(PPInk.Page).clickable(role = Role.Button, onClick = onOpen).heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 6.dp).testTag("siteMap.seeWhich"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.LocationOff, contentDescription = null, tint = PPInk.BlueText, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = PPInk.BlueText, modifier = Modifier.weight(1f).testTag("siteMap.unplacedText"))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.site_map_see_which), style = MaterialTheme.typography.bodySmall, color = PPInk.BlueText, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Note(text: String, tag: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.fillMaxWidth().background(PPInk.Page).padding(horizontal = 16.dp, vertical = 6.dp).testTag(tag))
}

@Composable
private fun Hint() {
    Row(Modifier.fillMaxWidth().padding(16.dp).testTag("siteMap.hint"), verticalAlignment = Alignment.CenterVertically) {
        IconTile(Icons.Rounded.LocationOn, PPFamily.Sites, size = 31.dp)
        Spacer(Modifier.width(12.dp))
        Text(stringResource(R.string.site_map_hint), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
    }
}

/** What is wrong, and "Try again" under it. */
@Composable
private fun Problem(text: String, tag: String, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.testTag(tag))
        TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp).testTag("$tag.retry")) {
            Text(stringResource(R.string.try_again), color = PPInk.BlueText, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** One key per row, from the job itself, so a row keeps its place when a job is added above it. The rulebook keeps each job once (`workDocuments`); a repeat gets a key of its own. */
private fun rowKeys(jobs: List<SiteMapJobView>): List<String> = ownKeys(jobs.map { "job.${it.kind}.${it.id}" })

/** A job on the map: opens the same card as its pin. */
@Composable
private fun PlacedJobRow(job: SiteMapJobView, chosen: Boolean, first: Boolean, last: Boolean, onOpen: () -> Unit) {
    val top = if (first) 16.dp else 0.dp
    val bottom = if (last) 16.dp else 0.dp
    Column(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom)).background(PPInk.Card)
            .then(if (chosen) Modifier.background(kindColour(job.kind).copy(alpha = 0.12f)) else Modifier)
            .selectable(chosen, role = Role.Button, onClick = onOpen).testTag("siteMap.job.${job.id}"),
    ) {
        if (!first) RowDivider(14.dp)
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(kindColour(job.kind)))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(job.siteName.ifEmpty { stringResource(R.string.site_map_untitled) }, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                Text(
                    listOf(job.jobNumber, kindText(job.kind)).filter { it.isNotEmpty() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2,
                )
            }
        }
    }
}

/**
 * iOS's `HStack` of a job's name and its kind: beside each other while the name keeps at least half the width and its
 * longest word fits, else the kind goes under the name (large text on a small phone). Look only.
 */
@Composable
private fun NameAndKind(gap: Dp, modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { (name, kind), constraints ->
        val width = constraints.maxWidth
        val space = gap.roundToPx()
        val kindPart = kind.measure(Constraints(maxWidth = width))
        val left = width - kindPart.width - space
        val beside = left * 2 >= width && name.minIntrinsicWidth(Constraints.Infinity) <= left
        val namePart = name.measure(Constraints(maxWidth = if (beside) left else width))
        if (beside) {
            val height = maxOf(namePart.height, kindPart.height)
            layout(width, height) {
                namePart.placeRelative(0, (height - namePart.height) / 2)
                kindPart.placeRelative(width - kindPart.width, (height - kindPart.height) / 2)
            }
        } else {
            val under = 6.dp.roundToPx()
            layout(width, namePart.height + under + kindPart.height) {
                namePart.placeRelative(0, 0)
                kindPart.placeRelative(0, namePart.height + under)
            }
        }
    }
}

/** iOS `infoCard`: the job, its figures for the day, who is on leave, the day's Previous / Next, and who is booked. */
@Composable
private fun JobCard(job: SiteMapJobView, page: SiteMapPage, state: PageState<SiteMapJobDay>, actions: SiteMapActions, focus: CardFocus) {
    // Figures of the day before a move (or of the job tapped before) are never shown as this one's, nor any while the
    // day's bookings are still on their way: "0" and "No bookings" would only mean "not downloaded yet".
    val day = (state as? PageState.Ready)?.value?.takeIf { it.jobId == job.id && page.mayShow(it) }
    LaunchedEffect(focus.turn) { focus.give() }
    val na = stringResource(R.string.site_map_na)
    Column(Modifier.fillMaxWidth().padding(top = 14.dp).testTag("siteMap.card")) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTile(Icons.Rounded.LocationOn, PPFamily.Sites, size = 36.dp)
            Spacer(Modifier.width(12.dp))
            NameAndKind(8.dp, Modifier.weight(1f)) {
                // iOS `infoCard`: `.headline` rounded bold (OrgSitesMapView.swift:112–114).
                key(focus.turn) {
                    Text(
                        job.siteName.ifEmpty { job.jobNumber }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded,
                        color = PPInk.Ink, modifier = focus.name.testTag("siteMap.card.name"),
                    )
                }
                Text(
                    kindText(job.kind), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.textFor(kindColour(job.kind)),
                    modifier = Modifier.clip(CircleShape).background(kindColour(job.kind).copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp).testTag("siteMap.card.kind"),
                )
            }
        }
        PPCard(Modifier.padding(top = 5.dp), radius = 16.dp) {
            InfoRow(stringResource(R.string.site_map_job_number), job.jobNumber.ifEmpty { na })
            RowDivider(14.dp)
            InfoRow(stringResource(R.string.site_map_job_name), job.siteName.ifEmpty { na })
            RowDivider(14.dp)
            InfoRow(stringResource(R.string.site_map_client), job.client.ifEmpty { na })
            if (!day?.manager.isNullOrEmpty()) {
                RowDivider(14.dp)
                InfoRow(stringResource(R.string.site_map_manager), day.manager, tag = "siteMap.card.manager")
            }
        }
        Tiles(if (page.bookingsKnown) job.peopleOnSite.toString() else null, day)
        if (state is PageState.RulesUnavailable || page.bookings == WeekBookings.RulesUnavailable) {
            Problem(stringResource(R.string.engine_failed), "siteMap.card.rulesUnavailable", actions.onRetry)
        } else if (page.bookings == WeekBookings.MayBeMissing) {
            Problem(stringResource(R.string.site_map_bookings_may_be_missing), "siteMap.card.mayBeMissing", actions.onRetry)
        }
        day?.onLeave?.takeIf { it.isNotEmpty() }?.let { names ->
            Text(
                stringResource(R.string.site_map_leave_names, names.joinToString(", ")),
                style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).testTag("siteMap.card.leave"),
            )
        }
        Row(Modifier.padding(horizontal = 16.dp).padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CalendarToday, contentDescription = null, tint = PPFamily.Plan.bottom, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(page.dayText, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, modifier = Modifier.testTag("siteMap.day"))
        }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DayButton(stringResource(R.string.site_map_previous), Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "siteMap.previous") { actions.onShift(-1) }
            DayButton(stringResource(R.string.site_map_next), Icons.AutoMirrored.Rounded.KeyboardArrowRight, "siteMap.next") { actions.onShift(1) }
        }
        if (day != null) People(day)
    }
}

/** iOS `.bordered` capsule with its chevron. */
@Composable
private fun DayButton(text: String, icon: ImageVector, tag: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick, shape = CircleShape, modifier = Modifier.heightIn(min = 48.dp).testTag(tag),
        colors = ButtonDefaults.textButtonColors(containerColor = PPInk.Card, contentColor = PPInk.BlueText),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun People(day: SiteMapJobDay) {
    if (day.people.isEmpty()) {
        Text(
            stringResource(R.string.site_map_no_bookings), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2,
            modifier = Modifier.padding(horizontal = 16.dp).testTag("siteMap.card.noBookings"),
        )
        return
    }
    Column(Modifier.padding(horizontal = 16.dp).testTag("siteMap.card.people"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        day.people.forEach { person ->
            Column {
                Text(person.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                if (person.times.isNotEmpty()) Text(person.times, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
            }
        }
    }
}

/** iOS's four summary tiles: across the page, or two by two on a narrow phone or with large text. "…" for a figure not known yet. */
@Composable
private fun Tiles(onSite: String?, day: SiteMapJobDay?) {
    val waiting = "…"
    val overtime = when {
        day == null -> waiting
        day.overtimeRate != null -> stringResource(R.string.site_map_overtime_value, day.overtimeHours, day.overtimeRate.orEmpty())
        else -> stringResource(R.string.site_map_hours_value, day.overtimeHours)
    }
    val tiles = listOf(
        Tile(Icons.Rounded.People, onSite ?: waiting, stringResource(R.string.site_map_on_site), "onSite"),
        Tile(Icons.Rounded.Schedule, day?.let { stringResource(R.string.site_map_hours_value, it.hours) } ?: waiting, stringResource(R.string.site_map_hours), "hours"),
        Tile(Icons.Rounded.LocalFireDepartment, overtime, stringResource(R.string.site_map_overtime), "overtime"),
        Tile(Icons.Rounded.WbSunny, day?.onLeave?.size?.toString() ?: waiting, stringResource(R.string.site_map_on_leave), "onLeave"),
    )
    // The width the card really has, not the phone's (a split screen, a small phone).
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) {
        val across = if (maxWidth >= 348.dp && LocalDensity.current.fontScale <= 1.15f) 4 else 2
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            tiles.chunked(across).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { row.forEach { tile -> SummaryTile(tile, Modifier.weight(1f)) } }
            }
        }
    }
}

@Composable
private fun SummaryTile(tile: Tile, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(PPInk.Card).semantics(mergeDescendants = true) {}.padding(10.dp).testTag("siteMap.tile.${tile.tag}"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(tile.icon, contentDescription = null, tint = PPColor.Brand, modifier = Modifier.size(16.dp))
        Text(tile.value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink)
        Text(tile.label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2)
    }
}

private class Tile(val icon: ImageVector, val value: String, val label: String, val tag: String)

/** iOS `unplacedSheet` ("Jobs without an address"). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UnplacedSheet(jobs: List<SiteMapUnplacedJob>, actions: SiteMapActions, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, containerColor = PPInk.Page) { UnplacedList(jobs, actions, onClose) }
}

@Composable
internal fun UnplacedList(jobs: List<SiteMapUnplacedJob>, actions: SiteMapActions, onClose: () -> Unit) {
    LazyColumn(Modifier.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal)).testTag("siteMap.unplaced")) {
        item(key = "title") {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.site_map_unplaced_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose, modifier = Modifier.testTag("siteMap.unplaced.done")) { Text(stringResource(R.string.site_map_unplaced_done), color = PPInk.BlueText, fontWeight = FontWeight.SemiBold) }
            }
        }
        if (jobs.isEmpty()) item(key = "none") { EmptyCard(stringResource(R.string.site_map_unplaced_none), "siteMap.unplaced.none") }
        else {
            cardRows(jobs, "job", { "${it.kind}.${it.id}" }, CardLook(radius = 16.dp), divider = { RowDivider(14.dp) }) { _, job -> UnplacedJobRow(job, actions) }
            item(key = "footer") {
                Text(
                    pluralStringResource(R.plurals.site_map_unplaced_footer, jobs.size, jobs.size),
                    style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
        }
        // The room for Android's own buttons moves with the page, as before.
        item(key = "foot") { Spacer(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) }
    }
}

@Composable
private fun UnplacedJobRow(job: SiteMapUnplacedJob, actions: SiteMapActions) {
    val tag = "siteMap.unplaced.${job.id}"
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp).testTag(tag)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(kindColour(job.kind)))
            Spacer(Modifier.width(8.dp))
            Text(job.siteName.ifEmpty { stringResource(R.string.site_map_untitled) }, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
        }
        Text(
            listOf(
                job.jobNumber.ifEmpty { "—" },
                stringResource(if (job.kind == "smallWorks") R.string.site_map_small_works else R.string.site_map_project),
                job.address.ifEmpty { stringResource(R.string.site_map_no_address) },
                job.reason,
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(start = 17.dp, top = 2.dp).testTag("$tag.detail"),
        )
        when {
            job.lookupFailed -> RowButton(stringResource(R.string.site_map_retry), "$tag.retry", actions.onRetryLookups)
            job.canSetPin -> RowButton(stringResource(R.string.site_map_set_pin), "$tag.setPin") { actions.onAskPin(job) }
            else -> Text(
                stringResource(R.string.site_map_ask_admin), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2,
                modifier = Modifier.padding(start = 17.dp, top = 6.dp).testTag("$tag.askAdmin"),
            )
        }
    }
}

@Composable
private fun RowButton(text: String, tag: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.padding(start = 5.dp).testTag(tag)) { Text(text, color = PPInk.BlueText, fontWeight = FontWeight.SemiBold) }
}
