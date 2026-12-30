package us.projectplanner.android.ui.pay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import us.projectplanner.android.ui.applock.ShareOnceUnlocked
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.spokenByItsRow
import us.projectplanner.android.ui.nav.startsAgainAfter
import us.projectplanner.android.ui.viewer.FileViewerDialog
import us.projectplanner.android.ui.viewer.rememberFileViewerRequest
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.projectplanner.android.data.OvertimeReportItem
import us.projectplanner.android.data.OvertimeWaiting
import us.projectplanner.android.data.SavedReports
import us.projectplanner.android.rulebook.OvertimeReportCheck
import us.projectplanner.android.rulebook.PayePagesCopy
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.dates.OrganizationDayPickerDialog
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Box
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Outbox
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.WatchLater
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.SignalWifiStatusbarConnectedNoInternet4
import androidx.compose.material.icons.rounded.TimerOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import us.projectplanner.android.R
import us.projectplanner.android.data.ManagerAction
import us.projectplanner.android.data.MyTimesheets
import us.projectplanner.android.data.NotSavedNotice
import us.projectplanner.android.data.OvertimeHub
import us.projectplanner.android.data.OvertimeLines
import us.projectplanner.android.data.OwnPayWait
import us.projectplanner.android.data.OwnSheetChange
import us.projectplanner.android.data.PayFailed
import us.projectplanner.android.data.PayRanges
import us.projectplanner.android.data.PersonRow
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.making
import us.projectplanner.android.data.SheetEntry
import us.projectplanner.android.data.SheetLabour
import us.projectplanner.android.data.SheetLabourLine
import us.projectplanner.android.data.SheetLabourTotals
import us.projectplanner.android.data.SheetLineRate
import us.projectplanner.android.data.SheetLeaveLine
import us.projectplanner.android.data.SheetNotice
import us.projectplanner.android.data.SheetRow
import us.projectplanner.android.data.TimesheetsLanding
import us.projectplanner.android.data.UserTimesheets
import us.projectplanner.android.ui.components.Avatar
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.InfoRow
import us.projectplanner.android.ui.components.IosHStack
import us.projectplanner.android.ui.components.IosLineLimitShrink
import us.projectplanner.android.ui.components.IosRowChevron
import us.projectplanner.android.ui.components.LoadingRow
import us.projectplanner.android.ui.components.MenuRow
import us.projectplanner.android.ui.components.NavyEyebrow
import us.projectplanner.android.ui.components.NavyPageTitle
import us.projectplanner.android.ui.components.NavyPill
import us.projectplanner.android.ui.components.NavyStat
import us.projectplanner.android.ui.components.NavyStats
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.notReadLine
import us.projectplanner.android.ui.components.OvertimeTile
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PPSegment
import us.projectplanner.android.ui.components.PPSegmentedControl
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.PageRefresh
import us.projectplanner.android.ui.schedulewizard.WizardHoursSheetHost
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.StatusPill
import us.projectplanner.android.ui.components.UnavailableNotice
import us.projectplanner.android.ui.components.iosShrinksTo
import us.projectplanner.android.ui.components.iosSpacer
import us.projectplanner.android.ui.components.statTint
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.materials.SearchField
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.offline.ConnectionRefreshViewModel
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPSystem

/** The User Timesheets tabs (iOS `ManagerTimesheetListTab`). */
enum class UserTimesheetsTab { Awaiting, Signed, Exported }

/** The first day [page] shows bookings of: an overtime range's, or the person's own timesheet's ([ownPage]); else null. */
internal fun firstDayToDownload(page: Page, ownPage: Boolean): String? =
    page.arg("start")?.takeIf { it.isNotBlank() && (page.route == Routes.OVERTIME_LINES || (page.route == Routes.TIMESHEET && ownPage)) }

/**
 * Draws one pay page from its route. Nothing here writes; the overtime lines page ([OvertimeLinesPage], parity A68), the
 * claims pages and Review Timesheet's ✓ / ✕ ([PayViewModel.decide], A67) write through their own controllers.
 */
@Composable
fun PayPage(page: Page, session: Session, shared: SessionDataViewModel) {
    val nav = LocalNavigator.current
    val vm: PayViewModel = hiltViewModel()
    vm.open(session, shared)
    vm.startsAgainAfter(shared.openPages) { it.route == Routes.TIMESHEET || it.route == Routes.PAYE_CLAIMS }
    val person = page.arg("person") ?: session.uid
    // The booking download reaches back to the first day of the timesheet or overtime on screen (iOS
    // `PayInputsLoad.ensurePeriodBookings` → `noteScheduleNeedsDate`): an operative's jobs are read from the bookings
    // held (`jobQueryPlan`), so an earlier day's job would have no number or name on the sheet they sign.
    val periodStart = firstDayToDownload(page, ownPage = person == session.uid)
    LaunchedEffect(periodStart) { if (periodStart != null) shared.need("pay", listOf(periodStart)) }
    // A range of one kind: overtime lines, else the price work / expenses list (iOS `OvertimeLinesView`, `PayeClaimsRangeView`).
    val openRange = { kind: String, start: String, end: String ->
        if (kind == "overtime") nav.open(Routes.OVERTIME_LINES, "person" to person, "start" to start, "end" to end)
        else nav.open(Routes.PAYE_CLAIMS, "person" to person, "kind" to kind, "start" to start, "end" to end)
    }
    when (page.route) {
        Routes.TIMESHEETS -> {
            val state by vm.state("landing") { it.landing }.collectAsStateWithLifecycle()
            TimesheetsLandingContent(
                state,
                onBack = nav::back,
                onMine = { nav.open(Routes.MY_TIMESHEETS) },
                onOvertime = { nav.open(Routes.OVERTIME) },
                onUsers = { nav.open(Routes.USER_TIMESHEETS) },
            )
        }
        Routes.MY_TIMESHEETS -> {
            val state by vm.state("mine") { it.myTimesheets }.collectAsStateWithLifecycle()
            MyTimesheetsContent(state, onBack = nav::back, onOpen = { doc, start, end ->
                nav.open(Routes.TIMESHEET, "doc" to doc, "person" to session.uid, "start" to start, "end" to end)
            })
        }
        Routes.USER_TIMESHEETS -> {
            val state by vm.state("users") { it.userTimesheets }.collectAsStateWithLifecycle()
            var tab by rememberSaveable { mutableStateOf(noticeTab(page)) }
            OpenNoticeSheet(page, state, vm.noticePages::sheet)
            val export = rememberTimesheetExport(session, shared) { tab = UserTimesheetsTab.Exported }
            UserTimesheetsContent(state, tab, session.timeZone, onTab = { tab = it }, onBack = nav::back, onOpen = { row ->
                nav.open(Routes.TIMESHEET, "doc" to row.documentId, "person" to row.personId, "start" to row.startDayKey, "end" to row.endDayKey)
            }, export = export)
        }
        Routes.TIMESHEET -> {
            val doc = page.arg("doc").orEmpty()
            val refresher: ConnectionRefreshViewModel = hiltViewModel(key = "pay.sheet.refresh")
            val asking by refresher.refreshing.collectAsStateWithLifecycle()
            // The days too: after a change of schedule, two pay runs with the same first day share a sheet's id.
            val (start, end) = page.arg("start") to page.arg("end")
            val read by vm.sheet(doc, person, start, end).collectAsStateWithLifecycle()
            vm.shows(page.visit, doc)
            val review by vm.review.collectAsStateWithLifecycle()
            val signing by vm.signing.collectAsStateWithLifecycle()
            val removal by vm.removal.collectAsStateWithLifecycle()
            val hoursSheet by vm.hoursSheet.collectAsStateWithLifecycle()
            var signOpen by rememberSignPageOpen(doc, signing.forSheet(doc))
            val reviewOpen = rememberReviewOpen(doc, review.forSheet(doc))
            var editing by reviewOpen.editing
            var managerSignOpen by reviewOpen.signOpen
            var makingOn by reviewOpen.makingOn
            val changing by vm.ownEntries.collectAsStateWithLifecycle()
            val state = remember(read, makingOn) { read.making(makingOn) }
            val version by vm.versionToOpen.collectAsStateWithLifecycle()
            OpensVersion(page, version, onOpened = vm::versionOpened)
            val correcting by vm.correcting.collectAsStateWithLifecycle()
            val note = rememberOwnNote(vm, (state as? PageState.Ready)?.value?.note)
            // The document is the person's own: a reviewer's page has no use for it.
            val document = if (person == session.uid) rememberOwnDocument(session, doc, shared.openPages) else OwnDocumentActions()
            OwnEntryFormRoute(vm, doc, read)
            val notSaved by remember(vm, doc) { vm.notSaved(doc) }.collectAsStateWithLifecycle(null)
            SheetContent(
                state,
                notSaved = notSaved,
                onCloseNotSaved = { vm.closeNotSaved(doc) },
                onBack = nav::back,
                someoneElses = person != session.uid,
                refresh = PageRefresh(asking) { refresher.refresh() },
                sign = SheetSignActions(
                    ui = signing.forSheet(doc),
                    open = signOpen,
                    onOpen = { if (it) vm.signOpened(doc); signOpen = it },
                    // Their own price work, expense or note save is answered first, so they sign the sheet with it on.
                    waiting = changing.forSheet(doc).busy || note.unsaved,
                    onSign = vm::sign,
                ),
                entries = OwnEntriesActions(
                    ui = changing.forSheet(doc),
                    onAdd = { own, kind, late -> vm.openEntry(own, kind, late) },
                    onEdit = { own, entry -> vm.openEntry(own, entry.kind, entry.late, entry) },
                    onDelete = vm::deleteEntry,
                ),
                correct = SheetCorrectionActions(correcting.forSheet(doc)) { exported ->
                    // The update takes this page's place, as the iPhone's page becomes the new version.
                    vm.startRevision(doc, exported, page.visit)
                },
                document = document,
                note = note,
                review = SheetReviewActions(
                    ui = review.forSheet(doc),
                    onDecide = { entry, decision -> (state as? PageState.Ready)?.value?.let { vm.decide(it, entry, decision) } },
                    editing = editing,
                    onEditing = { if (it != null) vm.reviewOpened(doc); editing = it },
                    onEditAmount = vm::editAmount,
                ),
                manager = ManagerReviewActions(
                    signOpen = managerSignOpen,
                    onSignOpen = { if (it) vm.reviewOpened(doc); managerSignOpen = it },
                    editing = editing,
                    onEditing = { if (it != null) vm.reviewOpened(doc); editing = it },
                    onSave = vm::managerSave,
                    removal = removal.forSheet(doc),
                    onAskRemoval = vm::askRemoval,
                    onRemove = vm::removeBooking,
                    onCloseRemoval = vm::closeRemoval,
                    onEditHours = vm::editHours,
                    onMakeChanges = { if (it != null) vm.reviewOpened(doc); makingOn = it },
                    onCancelChanges = vm::cancelChanges,
                    onCreateRevision = { request -> vm.createRevision(request, page.visit) },
                    onSendRevision = vm::sendRevision,
                    onCancelRevision = { request, previousId -> vm.cancelRevision(request, previousId, page.visit) },
                ),
            )
            val ready = (state as? PageState.Ready)?.value
            val managed = ready?.manager
            RebuildSignedCopyOnce(doc, needed = managed?.rebuildsSignedCopy == true, idle = review.busy == null && editing == null && !managerSignOpen && hoursSheet == null) {
                managed?.let { vm.managerSave(it.request, REBUILD_KEY, ManagerAction.RebuildSignedCopy) }
            }
            val ownRebuild = ready?.signing?.rebuild
            RebuildSignedCopyOnce(doc, needed = ownRebuild != null, idle = !signOpen && !signing.saving && !changing.forSheet(doc).busy) {
                ownRebuild?.let(vm::rebuildOwnSignedCopy)
            }
            // iOS presents Edit Hours as a full sheet over the timesheet.
            hoursSheet?.takeIf { it.documentId == doc }?.let { open ->
                Dialog(onDismissRequest = open.sheet::cancel, properties = DialogProperties(usePlatformDefaultWidth = false)) { WizardHoursSheetHost(open.sheet) }
            }
        }
        Routes.OVERTIME -> {
            val state by vm.state("overtime") { it.overtimeHub }.collectAsStateWithLifecycle()
            OvertimeHubContent(
                state,
                onBack = nav::back,
                onMine = { nav.open(Routes.OVERTIME_PERSON, "person" to session.uid) },
                onUsers = { nav.open(Routes.OVERTIME_PEOPLE) },
            )
        }
        Routes.OVERTIME_PEOPLE -> {
            val state by vm.state("overtimePeople") { it.overtimePeople }.collectAsStateWithLifecycle()
            val hub by vm.state("overtime") { it.overtimeHub }.collectAsStateWithLifecycle()
            val title = (hub as? PageState.Ready)?.value?.usersLabel ?: stringResource(R.string.pay_overtime)
            OvertimePeopleContent(state, title, onBack = nav::back, onOpen = { nav.open(Routes.OVERTIME_PERSON, "person" to it) })
        }
        Routes.OVERTIME_PERSON -> {
            val state by vm.state("ranges|$person") { it.ranges(person) }.collectAsStateWithLifecycle()
            val hub by vm.state("overtime") { it.overtimeHub }.collectAsStateWithLifecycle()
            val mineLabel = (hub as? PageState.Ready)?.value?.mineLabel
            OvertimePersonContent(state, if (person == session.uid) mineLabel else null, onBack = nav::back, onKind = { kind ->
                nav.open(Routes.PAY_RANGES, "person" to person, "kind" to kind)
            })
        }
        Routes.PAY_RANGES -> PayRangesPage(vm, person, page.arg("kind") ?: "overtime", openRange)
        Routes.PAYE_PAST_PAYRUNS -> {
            val kind = page.arg("kind") ?: "overtime"
            val state by vm.state("ranges|$person") { it.ranges(person) }.collectAsStateWithLifecycle()
            LaunchedEffect(vm) { shared.openPages.startAgainAfter(vm.savedReports, vm.viewModelScope) { it.route == Routes.PAYE_PAST_PAYRUNS } }
            // The saved reports of the kind follow the payruns (iOS `OvertimePastPayrunsView`, `PayeClaimsPastPayrunsView`).
            val reports = if (kind == "overtime") rememberOvertimeReportItems(vm, person) else rememberClaimReportItems(vm, person, kind)
            PastPayrunsContent(state, kind, onBack = nav::back, onRange = { start, end -> openRange(kind, start, end) }, reports = reports)
        }
        Routes.PAYE_CUSTOM_RANGE -> {
            val kind = page.arg("kind") ?: "overtime"
            PayCustomRangePage(vm, person, kind, onBack = nav::back, onView = { start, end -> openRange(kind, start, end) })
        }
        Routes.OVERTIME_LINES -> {
            val start = page.arg("start").orEmpty()
            val end = page.arg("end").orEmpty()
            OvertimeLinesPage(session, shared, person, start, end, onBack = nav::back)
        }
        Routes.NOTICE_OVERTIME -> NoticeOvertimePage(page, person, vm.noticePages::overtime)
        Routes.PAYE_CLAIMS -> PayeClaimsRoute(vm, page, person, onBack = nav::back)
    }
}

/** One person's ranges of one [kind] ([PayRangesContent]) with, on overtime, the requests that wait for an answer. */
@Composable
private fun PayRangesPage(vm: PayViewModel, person: String, kind: String, openRange: (kind: String, start: String, end: String) -> Unit) {
    val nav = LocalNavigator.current
    val state by vm.state("ranges|$person") { it.ranges(person) }.collectAsStateWithLifecycle()
    // Each Try again asks the rules anew: a key of its own, as the page keeps one answer per key.
    var waitingAttempt by remember(person) { mutableIntStateOf(0) }
    val waiting = if (kind != "overtime") PageState.Ready(emptyList()) else {
        vm.state("overtimeWaiting|$person|$waitingAttempt") { it.overtimeWaiting(person) }.collectAsStateWithLifecycle().value
    }
    PayRangesContent(
        state,
        kind,
        onBack = nav::back,
        onRange = { start, end -> openRange(kind, start, end) },
        onPast = { nav.open(Routes.PAYE_PAST_PAYRUNS, "person" to person, "kind" to kind) },
        onCustom = { nav.open(Routes.PAYE_CUSTOM_RANGE, "person" to person, "kind" to kind) },
        // iOS `PayeClaimsRangeView(openAdd: true)`: the current payrun's list with the form already open.
        onAdd = { start, end -> nav.open(Routes.PAYE_CLAIMS, "person" to person, "kind" to kind, "start" to start, "end" to end, "add" to "1") },
        waiting = waiting,
        onRetryWaiting = { waitingAttempt++ },
    )
}

// MARK: - Shared bits

/**
 * iOS `TimesheetRevisionBadge` (SignedTimesheetChangeViews.swift:73–86): "REV N" in `.caption2.weight(.bold)` (11 pt),
 * 6 either side and 2 above and below, in `.systemIndigo` on a capsule of indigo at 14 %. On a card the words are
 * iOS's own indigo in light mode ([PPInk.IndigoTextOnCard]); elsewhere ([onCard] false: the timesheet page's header on
 * the page colour) indigo's text variant ([PPInk.IndigoText]), as iOS's is under 4.5:1 there (known issue #23).
 */
@Composable
private fun RevisionBadge(label: String, tag: String, start: Dp = 6.dp, onCard: Boolean = true) {
    if (label.isBlank()) return
    Text(
        label,
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, letterSpacing = 0.sp),
        fontWeight = FontWeight.Bold,
        color = if (onCard) PPInk.IndigoTextOnCard else PPInk.textFor(PPSystem.Indigo),
        modifier = Modifier.padding(start = start).clip(CircleShape).background(PPSystem.Indigo.copy(alpha = 0.14f)).padding(horizontal = 6.dp, vertical = 2.dp).testTag(tag),
    )
}

/** The words and colours of a `timesheetListBucket` answer. Colours only; the bucket is the rulebook's. */
private data class BucketLook(val text: String, val colour: Color, val tint: Color, val symbol: ImageVector)

@Composable
private fun bucketLook(bucket: String): BucketLook = when (bucket) {
    // iOS `statusPillCore` symbols (InvoicingView.swift:5574–5583).
    "exported" -> BucketLook(stringResource(R.string.pay_exported), PPInk.Slate, PPInk.SlateTint, Icons.Rounded.Outbox)
    "signed" -> BucketLook(stringResource(R.string.pay_signed_off), PPInk.Green, PPInk.GreenTint, Icons.Rounded.CheckCircle)
    "awaiting" -> BucketLook(stringResource(R.string.pay_pill_pending), PPInk.Amber, PPInk.AmberTint, Icons.Rounded.WatchLater)
    else -> BucketLook(stringResource(R.string.pay_pill_not_signed), PPInk.Ink2, PPInk.SlateTint, Icons.Rounded.RadioButtonUnchecked)
}

/**
 * iOS `statusLine` (InvoicingView.swift:8304–8322): "Operative signed" in `.green`, "Awaiting operative signature" in
 * `.orange`, `.caption.weight(.semibold)` (12 pt), 8 either side and 3 above and below, on a capsule of the colour at
 * 15 %, with no dot and no line limit. iOS draws it on its white header card; here it sits on the navy header, where
 * the system colour itself reads at 6:1 or better on its 15 % (green 6.0, orange 6.3), so it is not swapped for a
 * text variant.
 */
@Composable
private fun SignaturePill(text: String, colour: Color, tag: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, letterSpacing = 0.sp),
        fontWeight = FontWeight.SemiBold,
        // On the page now (no navy): the hue's 4.5:1 text variant (known issue #23).
        color = PPInk.textFor(colour),
        modifier = Modifier.clip(CircleShape).background(colour.copy(alpha = 0.15f)).padding(horizontal = 8.dp, vertical = 3.dp).testTag(tag),
    )
}

/**
 * iOS `statusPillLabel` (InvoicingView.swift:5542–5555), the status on a person's timesheet row: `HStack(spacing: 4)` of
 * the status symbol (`.caption2.weight(.bold)`, 11 pt) and the words (`.caption.weight(.semibold)`, 12 pt,
 * `lineLimit(1)`), 9 either side, `.frame(height: 24)` on a capsule of the colour at 14 %. Both sizes grow with the text
 * size, as Dynamic Type; the height stays 24 and larger words spill over it, as iOS's frame (nothing is clipped). No
 * `fixedSize()`: in a row it gives up width down to its symbol and "…" ([iosShrinksTo]).
 */
@Composable
private fun RowStatusPill(bucket: String, tag: String, modifier: Modifier = Modifier, changed: String? = null) {
    // iOS: `.systemYellow` with `exclamationmark.triangle.fill` where a booking changed since: "Update to sign" on an
    // exported sheet, "Bookings changed — sign again" on a signed one. The app's amber here, whose words read at 4.5:1.
    val look = changed?.let { BucketLook(it, PPInk.Amber, PPInk.AmberTint, Icons.Rounded.Warning) } ?: bucketLook(bucket)
    val style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val symbol = with(density) { 11.sp.toDp() }
    val ellipsis = with(density) { measurer.measure("…", style).size.width.toDp() }
    Row(
        modifier.iosShrinksTo(9.dp + symbol + 4.dp + ellipsis + 9.dp).height(24.dp).background(look.tint, CircleShape).padding(horizontal = 9.dp).testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(look.symbol, contentDescription = null, tint = look.colour, modifier = Modifier.size(symbol))
        Text(
            look.text, style = style, color = PPInk.textFor(look.colour), maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.wrapContentHeight(unbounded = true),
        )
    }
}

@Composable
private fun Note(text: String, tag: String, colour: Color = PPInk.Ink2) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = PPInk.textFor(colour), modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag(tag))
}

// MARK: - A65 Timesheets landing

@Composable
internal fun TimesheetsLandingContent(
    state: PageState<TimesheetsLanding>,
    onBack: () -> Unit,
    onMine: () -> Unit,
    onOvertime: () -> Unit,
    onUsers: () -> Unit,
) {
    val ready = (state as? PageState.Ready)?.value
    PPPage(
        title = stringResource(R.string.pay_timesheets_title),
        tag = "pay.landing",
        onBack = onBack,
        header = {
            // iOS `hubNavyHeader` (InvoicingView.swift:233–249): the run for who has timesheets, else the page's title large.
            if (ready != null && (ready.showsMine || ready.showsUsers)) PayRunHeader(ready)
            else if (ready != null) NavyPageTitle(stringResource(R.string.pay_timesheets_title), "pay.landing", Modifier.padding(top = 16.dp))
        },
    ) {
        stateItems(state, "pay.landing") { landing ->
            // iOS `ownPayWaitingCard` (InvoicingView.swift:57): until the viewer's own pay is known, a line manager also
            // keeps their team's tiles and anyone else sees only this card, never "Timesheets unavailable".
            landing.ownPay?.let { wait ->
                item { OwnPayWaitCard(wait) }
                if (!landing.showsUsers) return@stateItems
            }
            val nothing = !landing.showsMine && !landing.showsUsers
            if (nothing && !landing.overtimeButton) {
                item {
                    UnavailableNotice(Icons.Rounded.Lock, stringResource(R.string.pay_unavailable_title), "pay.landing.unavailable", detail = stringResource(R.string.pay_unavailable_body))
                }
                return@stateItems
            }
            if (nothing) item {
                FollowsEmploymentType("pay.landing.disabled")
            }
            item {
                PPCard(tag = "pay.landing.tiles") {
                    var first = true
                    // iOS: a manager's landing uses `managerTile` (semibold, InvoicingView.swift:533), an operative's
                    // `timesheetEntryCard` (`PPMenuRowLabel`, regular, :310).
                    val titleWeight = if (landing.showsUsers) FontWeight.SemiBold else FontWeight.Normal
                    if (landing.showsMine) {
                        Box {
                            MenuRow(
                                stringResource(R.string.pay_my_timesheets),
                                Icons.Rounded.AccessTime,
                                "pay.landing.mine",
                                onMine,
                                family = PPFamily.Plan,
                                titleWeight = titleWeight,
                                subtitle = stringResource(if (landing.showsUsers) R.string.pay_my_timesheets_subtitle else R.string.pay_my_timesheets_operative_subtitle),
                            )
                            // iOS (InvoicingView.swift:396–402, 458–464): beside a manager's chevron, 30 from the edge; in an operative's top right corner, 8 from it.
                            landing.mineChange?.let { change ->
                                if (landing.showsUsers) ChangedTriangle(change, "pay.landing.mine.changed", Modifier.align(Alignment.CenterEnd).padding(end = 20.dp), corner = false)
                                else ChangedTriangle(change, "pay.landing.mine.changed", Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 2.dp))
                            }
                        }
                        first = false
                    }
                    if (landing.overtimeButton) {
                        if (!first) RowDivider()
                        MenuRow(
                            landing.overtimeLabel,
                            Icons.Rounded.Payments,
                            "pay.landing.overtime",
                            onOvertime,
                            family = PPFamily.Plan,
                            titleWeight = titleWeight,
                            subtitle = stringResource(
                                when {
                                    landing.overtimeMine && landing.overtimeUsers -> R.string.pay_overtime_mine_and_team
                                    landing.overtimeMine -> R.string.pay_overtime_mine
                                    else -> R.string.pay_overtime_team
                                },
                            ),
                        )
                        first = false
                    }
                    if (landing.showsUsers) {
                        if (!first) RowDivider()
                        MenuRow(
                            stringResource(if (landing.seesEvery) R.string.pay_user_timesheets else R.string.pay_operative_timesheets),
                            Icons.Rounded.Groups,
                            "pay.landing.users",
                            onUsers,
                            // iOS "Review, sign off and export …" (InvoicingView.swift:500–501).
                            subtitle = stringResource(if (landing.seesEvery) R.string.pay_user_timesheets_subtitle_admin else R.string.pay_user_timesheets_subtitle_manager),
                            // iOS draws the count as a white caption on a brand capsule (InvoicingView.swift:546–553).
                            badge = landing.awaiting?.takeIf { it > 0 }?.let { stringResource(R.string.pay_new_count, it) },
                            family = PPFamily.People,
                            titleWeight = titleWeight,
                        )
                    }
                }
            }
            if (landing.showsUsers) item {
                // iOS: the three figures share one card, a hairline between them (InvoicingView.swift:512–528).
                PPCard(Modifier.padding(vertical = 3.dp), tag = "pay.landing.counts") {
                    val dash = stringResource(R.string.pay_count_unknown)
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                        CountCell(landing.awaiting?.toString() ?: dash, stringResource(R.string.pay_awaiting_sign_off), PPInk.textFor(PPInk.Amber), "pay.landing.awaiting")
                        CountDivider()
                        CountCell(landing.signed?.toString() ?: dash, stringResource(R.string.pay_signed_off), PPInk.textFor(PPInk.Green), "pay.landing.signed")
                        CountDivider()
                        CountCell(landing.exported?.toString() ?: dash, stringResource(R.string.pay_exported), PPInk.Ink2, "pay.landing.exported")
                    }
                }
            }
        }
    }
}

/**
 * iOS `paymentSummaryCard` (InvoicingView.swift:263–308): the run in `.title` rounded bold on at most two lines shrinking to
 * 70 %, the pay day's pill and the office's note.
 */
@Composable
private fun PayRunHeader(landing: TimesheetsLanding) {
    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        NavyEyebrow(stringResource(R.string.pay_current_payment_run))
        val style = MaterialTheme.typography.headlineMedium
        Text(
            landing.run.label, style = style, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
            autoSize = IosLineLimitShrink(style.fontSize, minScale = 0.7f), modifier = Modifier.padding(top = 2.dp).testTag("pay.landing.run"),
        )
        landing.payDay?.let { day ->
            NavyPill(
                day.weekday?.let { stringResource(R.string.pay_paid_every, it) } ?: stringResource(R.string.pay_paid_on_days, day.days.joinToString(" & ")),
                Modifier.padding(top = 12.dp).testTag("pay.landing.payDay"), Icons.Rounded.Payments,
            )
        }
        landing.note?.let {
            Row(
                Modifier.fillMaxWidth().padding(top = 16.dp).clip(RoundedCornerShape(16.dp)).background(PPColor.OnNavyFill).border(0.5.dp, PPColor.OnNavyStroke, RoundedCornerShape(16.dp)).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Rounded.FormatQuote, contentDescription = null, tint = PPColor.OnNavySecondary, modifier = Modifier.size(16.dp))
                Text(it, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.9f), maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("pay.landing.note"))
            }
        }
    }
}

/** iOS `statMiniCard` (InvoicingView.swift:567–583): the figure in `.title` rounded bold over its `.caption` label on at most two lines. */
@Composable
private fun RowScope.CountCell(value: String, label: String, colour: Color, tag: String) {
    Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 12.dp).testTag(tag), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = colour)
        Text(label, style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("$tag.label"))
    }
}

@Composable
private fun CountDivider() = Box(Modifier.padding(vertical = 12.dp).width(0.5.dp).fillMaxHeight().background(PPInk.Line))

/** The viewer's own pay details being read, or not readable (iOS `ownPayWaitingCard`). */
@Composable
private fun OwnPayWaitCard(wait: OwnPayWait, tag: String = "pay.landing.ownPay") {
    if (!wait.failed) return LoadingRow(tag, wait.loadingText)
    UnavailableNotice(
        if (wait.offline) Icons.Rounded.WifiOff else Icons.Rounded.SignalWifiStatusbarConnectedNoInternet4, stringResource(R.string.pay_details_unavailable_title), "$tag.failed",
        detail = stringResource(if (wait.offline) R.string.pay_own_details_offline else R.string.pay_own_details_failed),
    )
}

// MARK: - A65 My Timesheets

/** Why somebody on PAYE has no timesheets of their own (iOS `InvoicingView`): on Timesheets, and on My Timesheets opened from an old notification. */
@Composable
private fun FollowsEmploymentType(tag: String) {
    PPCard(tag = tag) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Icons.Rounded.TimerOff, PPFamily.Trade, size = 38.dp)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.pay_disabled_title), fontWeight = FontWeight.Bold, color = PPInk.Ink)
            }
            Text(stringResource(R.string.pay_disabled_body), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(top = 10.dp))
        }
    }
}

@Composable
internal fun MyTimesheetsContent(state: PageState<MyTimesheets>, onBack: () -> Unit, onOpen: (doc: String, start: String, end: String) -> Unit) {
    val ready = (state as? PageState.Ready)?.value
    val unread = (state as? PageState.Ready)?.unread
    PPPage(
        title = stringResource(R.string.pay_my_timesheets),
        tag = "pay.mine",
        onBack = onBack,
        header = {
            if (ready != null) {
                // iOS `myTimesheetsNavyHeader` (InvoicingView.swift:2643–2661).
                NavyPageTitle(if (ready.runUnsure) stringResource(R.string.pay_count_unknown) else PayFormat.compactRun(ready.run.startDayKey, ready.run.endDayKey), "pay.mine", Modifier.padding(top = 16.dp), eyebrow = stringResource(R.string.pay_current_pay_run_period))
                val dash = stringResource(R.string.pay_count_unknown).takeIf { ready.ownPay != null || unread != null }
                NavyStats(
                    listOf(
                        NavyStat(dash ?: "${ready.pending.size}", stringResource(R.string.pay_pending_manager_signature), "pay.mine.pendingCount", tint = statTint(ready.pending.isNotEmpty())),
                        NavyStat(dash ?: "${ready.past.size}", stringResource(R.string.pay_past_timesheets), "pay.mine.pastCount"),
                    ),
                    Modifier.padding(top = 18.dp),
                )
            }
        },
    ) {
        stateItems(state, "pay.mine", saysUnread = true) { mine ->
            mine.ownPay?.let { wait ->
                item { OwnPayWaitCard(wait, "pay.mine.ownPay") }
                return@stateItems
            }
            item {
                // Not while their sheets could not be read: there may be one of this run.
                if (mine.noneThisRun && unread == null) FollowsEmploymentType("pay.mine.disabled")
                else HubCard(
                    // RULEBOOK §4.5: not said, and not opened, while nobody knows which run is theirs. Why stands here, or in the list's own card below.
                    stringResource(R.string.pay_current_pay_run_period), mine.runUnread.let { why -> if (why == null) mine.run.label else if (unread == null) notReadLine(why) else null }, stringResource(R.string.pay_current_period_detail),
                    Icons.Rounded.CalendarMonth, PPFamily.Plan, "pay.mine.current", mine.current.takeUnless { mine.runUnsure },
                    onOpen = if (mine.runUnsure) null else ({ onOpen(mine.currentDocumentId, mine.run.startDayKey, mine.run.endDayKey) }),
                )
            }
            // Without the stored sheets every earlier run would read as one with no sheet yet.
            if (unread != null) {
                item { NotReadCard(unread, "pay.mine") }
                return@stateItems
            }
            if (mine.pending.isNotEmpty()) {
                item { GroupTitle(stringResource(R.string.pay_pending_timesheets)) }
                items(mine.pending.size) { i ->
                    val row = mine.pending[i]
                    HubCard(
                        PayFormat.compactRun(row.startDayKey, row.endDayKey),
                        row.change?.status ?: stringResource(R.string.pay_timesheet_pending_manager_signature),
                        row.change?.message ?: stringResource(R.string.pay_you_signed_waiting),
                        Icons.Rounded.WatchLater, PPFamily.Trade, "pay.mine.pending.${row.key}", row,
                    ) { onOpen(row.documentId, row.startDayKey, row.endDayKey) }
                }
            }
            if (mine.past.isNotEmpty()) item { GroupTitle(stringResource(R.string.pay_past_timesheets)) }
            items(mine.past.size) { i ->
                val row = mine.past[i]
                // iOS `pastSubtitle`. Its "Partially signed" never comes: the rulebook lists every sheet the person signed as signed or awaiting.
                val status = row.change?.status ?: when (row.bucket) {
                    "exported" -> stringResource(R.string.pay_exported)
                    "signed" -> stringResource(R.string.pay_signed_off)
                    "awaiting" -> stringResource(R.string.pay_timesheet_pending_manager_signature)
                    else -> stringResource(R.string.pay_saved_draft)
                }
                HubCard(
                    PayFormat.compactRun(row.startDayKey, row.endDayKey), status, stringResource(R.string.pay_past_detail),
                    Icons.Rounded.History, PPFamily.System, "pay.mine.past.${row.key}", row,
                ) { onOpen(row.documentId, row.startDayKey, row.endDayKey) }
            }
        }
    }
}

private fun LazyListScope.items(count: Int, content: @Composable (Int) -> Unit) {
    repeat(count) { i -> item { content(i) } }
}

/** iOS `hubCard` (`InvoicingView.swift:2679`): this pay run in plan, pending in trade, past in system, at 38; [sheet] is the stored one, if any. No [onOpen]: it opens nothing. */
@Composable
private fun HubCard(title: String, status: String?, detail: String, icon: ImageVector, family: PPFamily, tag: String, sheet: SheetRow?, onOpen: (() -> Unit)?) {
    Box {
        PPCard(radius = 20.dp, tag = tag, onClick = onOpen) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                IconTile(icon, family, size = 38.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                    // "REV 1" goes under the status when there is no room beside it: at the largest text a word is never split.
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        if (status != null) Text(status, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.status"))
                        RevisionBadge(sheet?.revisionLabel.orEmpty(), "$tag.rev", start = 0.dp)
                    }
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                }
                if (onOpen != null) {
                    Spacer(Modifier.width(8.dp))
                    IosRowChevron()
                }
            }
        }
        // The card's own margins ([PPCard]).
        sheet?.change?.let { ChangedTriangle(it, "$tag.changed", Modifier.align(Alignment.TopEnd).padding(top = 5.dp, end = 16.dp)) }
    }
}

/**
 * iOS `SignedTimesheetChangedTriangle` (SignedTimesheetChangeViews.swift:12–46): a yellow triangle whose tap says what
 * changed, with OK. The words are the rulebook's; the tap area is Android's 48, the triangle in its [corner] (on a card, 6
 * from its top right one) or its middle.
 */
@Composable
private fun ChangedTriangle(change: OwnSheetChange, tag: String, modifier: Modifier, corner: Boolean = true) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box(modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { open = true }.testTag(tag), contentAlignment = if (corner) Alignment.TopEnd else Alignment.Center) {
        Icon(Icons.Rounded.Warning, contentDescription = change.label, tint = PPInk.Amber, modifier = Modifier.padding(top = if (corner) 12.dp else 0.dp, end = if (corner) 12.dp else 0.dp).size(16.dp))
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(change.label) },
        text = { Text(change.message) },
        confirmButton = { TextButton(onClick = { open = false }, modifier = Modifier.testTag("$tag.ok")) { Text(stringResource(R.string.ok)) } },
    )
}

// MARK: - A66 User / Operative Timesheets

/** iOS `Picker("Status")` in its segmented style: Awaiting sign-off, Signed off, Exported. */
@Composable
private fun StatusPicker(tab: UserTimesheetsTab, onTab: (UserTimesheetsTab) -> Unit) = PPSegmentedControl(
    segments = UserTimesheetsTab.entries.map { PPSegment("pay.users.tab.${it.name.lowercase()}") },
    selectedIndex = tab.ordinal,
    onSelect = { onTab(UserTimesheetsTab.entries[it]) },
    modifier = Modifier.padding(horizontal = 16.dp).padding(top = 16.dp).fillMaxWidth(),
) { i, selected ->
    Text(
        stringResource(listOf(R.string.pay_awaiting_sign_off, R.string.pay_signed_off, R.string.pay_exported)[i]),
        fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = PPInk.Ink, textAlign = TextAlign.Center,
        maxLines = 2, overflow = TextOverflow.Ellipsis, autoSize = IosLineLimitShrink(13.sp, minScale = 0.5f),
    )
}

@Composable
internal fun UserTimesheetsContent(
    state: PageState<UserTimesheets>,
    tab: UserTimesheetsTab,
    timeZone: String,
    onTab: (UserTimesheetsTab) -> Unit,
    onBack: () -> Unit,
    onOpen: (SheetRow) -> Unit,
    /** Email and export, and Download PDF (`TimesheetExportParts.kt`). */
    export: TimesheetExportActions? = null,
) {
    val ready = (state as? PageState.Ready)?.value
    val exportedUi = rememberExportedListUi()
    TimesheetRebuildQuestion(export)
    PPPage(
        // iOS `.navigationTitle("User Timesheets")` for a line manager too, whose tile says "Operative Timesheets" (InvoicingView.swift:5319, 500).
        title = stringResource(R.string.pay_user_timesheets),
        tag = "pay.users",
        onBack = onBack,
        header = {
            val dash = stringResource(R.string.pay_count_unknown)
            // Lists that were not read have no figures.
            val counted = (state as? PageState.Ready)?.takeIf { it.unread == null }?.value
            // iOS `userTimesheetsNavyHeader`: `PPNavyPageTitle(eyebrow: "Pay period", title: week.title)`.
            ready?.run?.let { run ->
                NavyPageTitle(PayFormat.compactRun(run.startDayKey, run.endDayKey), "pay.users", Modifier.padding(top = 16.dp), eyebrow = stringResource(R.string.pay_period))
            }
            NavyStats(
                listOf(
                    NavyStat(counted?.awaiting?.size?.toString() ?: dash, stringResource(R.string.pay_awaiting_sign_off), "pay.users.stat.awaiting", tint = statTint(counted?.awaiting?.isNotEmpty() == true)),
                    NavyStat(counted?.signed?.size?.toString() ?: dash, stringResource(R.string.pay_signed_off), "pay.users.stat.signed"),
                    NavyStat(counted?.exported?.size?.toString() ?: dash, stringResource(R.string.pay_exported), "pay.users.stat.exported"),
                ),
                Modifier.padding(top = 18.dp),
            )
        },
    ) {
        stateItems(state, "pay.users") { users ->
            val (rows, help) = when (tab) {
                UserTimesheetsTab.Awaiting -> users.awaiting to R.string.pay_help_awaiting
                UserTimesheetsTab.Signed -> users.signed to R.string.pay_help_signed
                UserTimesheetsTab.Exported -> users.exported to R.string.pay_help_exported
            }
            // iOS: the "Status" segmented control, then what the chosen list is in `.caption` (InvoicingView.swift:4986–4996).
            item { StatusPicker(tab, onTab) }
            item {
                Text(
                    stringResource(help), style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("pay.users.section.${tab.name.lowercase()}"),
                )
            }
            // `timesheetExportSection` draws the button under Signed off whenever a sheet is there.
            timesheetExportMessage(export, buttonSaysSo = tab == UserTimesheetsTab.Signed && rows.isNotEmpty())
            if (tab == UserTimesheetsTab.Exported) {
                exportedList(users, exportedUi, timeZone, export) { UserSheetRow(it, timeZone, users.todayKey, onOpen) }
            } else if (rows.isEmpty()) item {
                when (tab) {
                    UserTimesheetsTab.Awaiting -> PPCard {
                        UnavailableNotice(Icons.Rounded.CheckCircleOutline, stringResource(R.string.pay_empty_awaiting_title), "pay.users.empty", detail = stringResource(R.string.pay_empty_awaiting_body))
                    }
                    else -> EmptyCard(stringResource(R.string.pay_empty_signed), "pay.users.empty")
                }
            } else item {
                PPCard(tag = "pay.users.list") {
                    rows.forEachIndexed { i, row ->
                        if (i > 0) RowDivider(66.dp)
                        UserSheetRow(row, timeZone, users.todayKey, onOpen)
                    }
                }
            }
            if (tab == UserTimesheetsTab.Signed) timesheetExportSection(rows, export)
        }
    }
}

@Composable
private fun UserSheetRow(row: SheetRow, timeZone: String, todayKey: String, onOpen: (SheetRow) -> Unit) {
    // iOS signed-off row (`HStack(spacing: 12)`, InvoicingView.swift:5240–5258): avatar, the words (no line limit),
    // `Spacer()`, then `statusPill(for:)` (:5557–5563): "REV N" 4 from the status, then the chevron. The width is shared as
    // `HStack` shares it ([IosHStack]): the words and the "REV N" + pill group share the row, least flexible first,
    // and the spacer gets only what they leave. Neither "REV N" nor the pill has `fixedSize()` on iOS, so when the row
    // is too narrow for both the pill shrinks to one line with "…".
    IosHStack(
        // iOS `opensReview`: someone who has left has no page to open; their PDF stays.
        Modifier.fillMaxWidth().then(if (row.left == null) Modifier.clickable(role = Role.Button) { onOpen(row) } else Modifier)
            .padding(horizontal = 14.dp, vertical = 11.dp).testTag("pay.users.row.${row.key}"),
        spacing = 12.dp,
    ) {
        Avatar(row.name, size = 40.dp, rounded = true)
        Column(Modifier.testTag("pay.users.row.${row.key}.words")) {
            Text(row.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            row.left?.chip?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = PPInk.AmberText, modifier = Modifier.testTag("pay.users.row.${row.key}.former"))
            }
            val period = PayFormat.compactRun(row.startDayKey, row.endDayKey)
            val meta = if (row.bucket == "exported" && row.exportedAtMs != null) {
                stringResource(R.string.pay_exported_stamp, period, PayFormat.stamp(row.exportedAtMs, timeZone, todayKey))
            } else row.figures?.let { stringResource(R.string.pay_sheet_figures, period, it) } ?: period
            Text(meta, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("pay.users.row.${row.key}.meta"))
            row.lineManager?.let { Text(stringResource(R.string.pay_line_manager, it), style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2) }
        }
        // iOS's `Spacer()` keeps about 8 in an `HStack`; here it keeps none, so the row still fits at the largest text
        // on a 320 dp phone (owner question in #191).
        Spacer(Modifier.iosSpacer())
        // iOS `statusPill(for:)`: `HStack(spacing: 4)` of "REV N" (`TimesheetRevisionBadge`, no `fixedSize()`,
        // SignedTimesheetChangeViews.swift:77–82) and the status pill (:5557–5563), neither fixed: they share too.
        IosHStack(Modifier.iosShrinksTo().testTag("pay.users.row.${row.key}.group"), spacing = 4.dp) {
            RevisionBadge(row.revisionLabel, "pay.users.row.${row.key}.rev", start = 0.dp)
            RowStatusPill(row.bucket, "pay.users.row.${row.key}.status", changed = row.updateDue)
        }
        if (row.left == null) IosRowChevron()
    }
}

// MARK: - A65 own timesheet / A67 Review timesheet

/**
 * [version] takes the place of [page], the timesheet page it was asked on: on the screen that shows that page when the answer
 * comes, also when the phone was turned meanwhile, or once a page opened over it closes. If they closed the page nothing opens,
 * not even when they visit it again.
 */
@Composable
internal fun OpensVersion(page: Page, version: VersionToOpen?, onOpened: () -> Unit) {
    val nav = LocalNavigator.current
    LaunchedEffect(page.visit, version) {
        if (version == null || version.visit != page.visit || nav.top?.visit != page.visit) return@LaunchedEffect
        onOpened()
        nav.back()
        nav.open(page.copy(args = page.args + ("doc" to version.documentId)))
    }
}

/**
 * A timesheet. When the viewer reviews it ([SheetDetail.review], `timesheetWriterIsReviewer`) it is iOS's Review
 * Timesheet: with the pay run's labour read ([SheetDetail.manager]) all of it through [manager] ([managerReviewItems]),
 * else ✓ / ✕ on its price work and expenses through [review] ([reviewEntries]), the signatures and the sign-off section
 * ([reviewSignOff]). The person's own sheet ends with its signing part through [sign] ([ownSheetSigning]). [someoneElses]
 * sheet is called Review Timesheet from the start, before it is read (iOS `OperativeTimesheetReviewView`); the viewer's own
 * under an older login id ([SheetDetail.signElsewhere]) is not, once that is known.
 */
@Composable
internal fun SheetContent(
    state: PageState<SheetDetail>, onBack: () -> Unit, refresh: PageRefresh? = null, sign: SheetSignActions = SheetSignActions(), review: SheetReviewActions = SheetReviewActions(),
    manager: ManagerReviewActions = ManagerReviewActions(),
    entries: OwnEntriesActions = OwnEntriesActions(), correct: SheetCorrectionActions = SheetCorrectionActions(),
    document: OwnDocumentActions = OwnDocumentActions(), note: OwnNoteActions = OwnNoteActions(),
    someoneElses: Boolean = false, notSaved: NotSavedNotice? = null, onCloseNotSaved: () -> Unit = {},
) {
    var ask by rememberSaveable(stateSaver = EntryAsk.Saver) { mutableStateOf(null) }
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    var viewing by rememberFileViewerRequest()
    viewing?.let { FileViewerDialog(it) { viewing = null } }
    val ready = (state as? PageState.Ready)?.value
    val reviewing = review.copy(onOpenFile = { viewing = it })
    // The ⚙ box and the amount typed in it stay while the sheet, then its bookings, are read again (the app was left for a
    // minute): until both are in, nothing on it may be decided ([ManagerSheet.wait]). Save waits, and the box says why.
    val held = state.heldWords()
    keptWhileLoading("pay.sheet.amount", held != null, ready)?.let { ReviewAmountEdit(it, review, held) }
    SignTimesheetSheet(state, sign)
    ManagerReviewSheets(state, review.ui, manager)
    ReviewQuestion(state, asking, review.ui, manager, onClose = { asking = null })
    OwnDocumentDialogs(ready?.ownDocument, document)
    ready?.ownEntries?.let { own -> ask?.let { asked -> OwnEntryQuestion(own, asked, entries, onClose = { ask = null }) } }
    val list = rememberLazyListState()
    BringsTheCardIntoSight(notSaved.takeIf { ready?.unread == false }, list)
    PPPage(
        systemBar = true,
        listState = list,
        title = stringResource(if (ready?.review != null || someoneElses && ready?.signElsewhere != true) R.string.pay_review_title else R.string.pay_timesheet_title),
        tag = "pay.sheet",
        onBack = onBack,
        subtitle = ready?.personName,
        header = {
            if (ready != null && !ready.unread) {
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    // On the page (iOS has the system bar here, InvoicingView.swift:3850–3851), not the navy.
                    Text(PayFormat.compactRun(ready.startDayKey, ready.endDayKey), color = PPInk.Ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("pay.sheet.period"))
                    RevisionBadge(ready.revisionLabel, "pay.sheet.rev", onCard = false)
                }
                // iOS `statusLine` (InvoicingView.swift:8933): the signature pill alone; whose turn it is, is the card under it.
                Box(Modifier.padding(top = 10.dp)) {
                    if (ready.operativeSigned) SignaturePill(stringResource(R.string.pay_operative_signed), PPSystem.Green, "pay.sheet.operativeSigned")
                    else SignaturePill(stringResource(R.string.pay_awaiting_operative_signature), PPSystem.Orange, "pay.sheet.awaitingOperative")
                }
                // Signed, and changed since: whose turn it is says it on the card under this. Only where there is no such card does
                // the list's own pill say it here, on its own line so the words are whole.
                ready.signAgain?.takeIf { ready.cards?.status == null && ready.manager?.cards?.status == null }?.let { RowStatusPill(ready.bucket, "pay.sheet.status", Modifier.padding(top = 6.dp), changed = it) }
            }
        },
    ) {
        stateItems(state, "pay.sheet") { sheet ->
            if (sheet.unread) {
                item { SheetUnread(refresh) }
                return@stateItems
            }
            if (notSaved != null) item(key = NOT_SAVED_KEY) { NotSavedCard(notSaved, onCloseNotSaved) }
            sheet.manager?.let { managed ->
                managerReviewItems(sheet, managed, reviewing, manager.copy(onAsk = { asking = it }), refresh)
                return@stateItems
            }
            if (sheet.review?.canDecide == true) item { Note(stringResource(R.string.pay_review_help), "pay.review.help") }
            val labour = sheet.labour
            if (labour != null) {
                // The person's own sheet (iOS `MyTimesheetView`): the notes card, then "This period" with its lines and totals.
                ownSheetTopCards(sheet, correct, document, entries.ui.signatureRemoved) { kind -> ask = EntryAsk.Add(kind, late = true) }
                item { GroupTitle(stringResource(R.string.pay_this_period)) }
                item {
                    SheetLabourCard(
                        labour, sheet.cards?.leave.orEmpty(),
                        // Without the server's bookings no leave was worked out either: it is said, never left out silently.
                        leaveNotLoaded = sheet.cards?.leaveNotLoaded == true || (labour as? SheetLabour.Ready)?.held != null,
                        failure = sheetFailure(sheet)?.words(sheet), refresh = refresh,
                    )
                }
                sheet.payRuns?.let { runs -> item { SheetPayRunsCard(runs) } }
            } else {
                item { GroupTitle(stringResource(R.string.pay_this_period)) }
                item { Note(stringResource(R.string.pay_labour_not_shown), "pay.sheet.labourNotShown", PPInk.Ink2) }
            }
            if (labour == null && sheet.total != null) item {
                PPCard(radius = 16.dp, tag = "pay.sheet.totals") {
                    InfoRow(stringResource(R.string.pay_hours_subtotal), sheet.labourTotal, "pay.sheet.labour")
                    sheet.extrasLabel?.let { InfoRow(it, sheet.extrasTotal, "pay.sheet.extras") }
                    InfoRow(stringResource(R.string.pay_total), sheet.total, "pay.sheet.total")
                }
            }
            if (sheet.review != null) {
                reviewEntries(sheet, reviewing)
                sheet.managerNote?.let { note ->
                    item { GroupTitle(stringResource(R.string.pay_note_to_manager)) }
                    item { PPCard(radius = 14.dp, tag = "pay.sheet.note") { Text(note, modifier = Modifier.padding(14.dp), color = PPInk.Ink) } }
                }
                reviewSignatures(sheet)
                reviewSignOff(sheet)
                return@stateItems
            }
            val titles = sheet.entryTitles
            if (titles != null) {
                ownEntries(sheet, titles, entries.ui.busy, onOpen = { viewing = it }) { ask = it }
                sheet.ownEntries?.let { own -> ownEntriesAdding(own, entries.ui, onOpen = { viewing = it }) { ask = it } }
            } else sheet.listTitles?.let {
                entriesCard(it.priceWork, sheet.priceWork, "pay.sheet.priceWork")
                entriesCard(it.expenses, sheet.expenses, "pay.sheet.expenses")
            }
            val own = sheet.note
            if (own != null) item(key = "note") { OwnNoteCard(own, note) }
            else sheet.managerNote?.let { note ->
                item { GroupTitle(stringResource(R.string.pay_note_to_manager)) }
                item { PPCard(radius = 14.dp, tag = "pay.sheet.note") { Text(note, modifier = Modifier.padding(14.dp), color = PPInk.Ink) } }
            }
            sheet.signing?.let { signing ->
                ownSheetSigning(sheet, signing, sign)
                ownDocument(sheet, document)
                return@stateItems
            }
            item { GroupTitle(stringResource(R.string.pay_signatures)) }
            item {
                PPCard(radius = 14.dp, tag = "pay.sheet.signatures") {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (sheet.operativeSigned) {
                            Text(
                                stringResource(R.string.pay_signed_by, sheet.operativeSignedBy.ifBlank { stringResource(R.string.pay_operative_fallback) }, PayFormat.day(sheet.operativeSignedDayKey)),
                                color = PPInk.GreenText, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("pay.sheet.signedBy"),
                            )
                        } else {
                            Text(stringResource(R.string.pay_operative_not_signed), color = PPInk.AmberText, modifier = Modifier.testTag("pay.sheet.notSigned"))
                            // Their own older login's sheet, opened from User timesheets: no button here (known issue #575), so the page says where.
                            if (sheet.signElsewhere) Text(stringResource(R.string.pay_sign_elsewhere), color = PPInk.Ink2, modifier = Modifier.testTag("pay.sheet.signElsewhere"))
                        }
                        if (sheet.managerSigned) {
                            Text(
                                stringResource(R.string.pay_manager_signed, sheet.managerSignedBy.ifBlank { stringResource(R.string.pay_line_manager_fallback) }, PayFormat.day(sheet.managerSignedDayKey)),
                                color = PPInk.Ink2, modifier = Modifier.testTag("pay.sheet.managerSigned"),
                            )
                        }
                    }
                }
            }
        }
    }
}

private const val NOT_SAVED_KEY = "notSaved"

/** The card's place in the list: under the bar ([PPPage]) and "Last updated" ([stateItems]), which always has its row. */
private const val NOT_SAVED_ROW = 2

/**
 * The save was pressed anywhere down the sheet, and what it could not keep is said at the top ([NotSavedCard]): the page goes
 * there, once for each such save ([NotSavedNotice.loss]), and not again when the phone is turned.
 */
@Composable
private fun BringsTheCardIntoSight(notice: NotSavedNotice?, list: LazyListState) {
    var told by rememberSaveable { mutableLongStateOf(0) }
    LaunchedEffect(notice?.loss) {
        val loss = notice?.loss ?: return@LaunchedEffect
        if (loss == told) return@LaunchedEffect
        told = loss
        // Once the card has been laid out: it may stand in sight already.
        withFrameNanos {}
        val shown = snapshotFlow { list.layoutInfo }.first { it.totalItemsCount > NOT_SAVED_ROW }
        val whole = shown.visibleItemsInfo.any { it.key == NOT_SAVED_KEY && it.offset >= 0 && it.offset + it.size <= shown.viewportEndOffset }
        if (!whole) list.animateScrollToItem(NOT_SAVED_ROW)
    }
}

/** Something a save could not keep because somebody else changed it at the same time (rulebook 1.190.0, point 41): amber, until "Close". */
@Composable
internal fun NotSavedCard(notice: NotSavedNotice, onClose: () -> Unit) {
    SheetPartCard(radius = 12.dp, tag = "pay.sheet.notSaved") {
        Column(Modifier.fillMaxWidth().padding(start = 12.dp, top = 10.dp, end = 12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.padding(top = 5.dp).size(8.dp).clip(CircleShape).background(PPSystem.Orange))
                Text(
                    notice.message ?: stringResource(R.string.engine_failed), color = PPInk.Ink, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f).testTag("pay.sheet.notSaved.message"),
                )
            }
            TextButton(onClick = onClose, modifier = Modifier.align(Alignment.End).testTag("pay.sheet.notSaved.close")) { Text(stringResource(R.string.close)) }
        }
    }
}

/** The page while the reviewer makes changes ([ManagerSheet.making]). */
internal fun PageState<SheetDetail>.making(signedOff: String?): PageState<SheetDetail> {
    val ready = this as? PageState.Ready ?: return this
    val managed = ready.value.manager ?: return this
    return PageState.Ready(ready.value.copy(manager = managed.making(signedOff)), ready.offline)
}

/** iOS `TimesheetNoticesCard`: bookings changed since signing, overlapping bookings: a small coloured dot, then plain words. */
@Composable
internal fun SheetNoticesCard(notices: List<SheetNotice>) {
    SheetPartCard(radius = 12.dp, tag = "pay.sheet.notices") {
        notices.forEachIndexed { i, notice ->
            if (i > 0) RowDivider(0.dp)
            Row(
                Modifier.fillMaxWidth().testTag("pay.sheet.notice.${notice.id}").padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.padding(top = 5.dp).size(8.dp).clip(CircleShape).background(if (notice.info) PPInk.Blue else PPSystem.Orange))
                Text(notice.text, color = PPInk.Ink, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            }
        }
    }
}

/**
 * iOS `MyTimesheetView` "This period" card (InvoicingView.swift:3318–3455): each labour line (day, title, times, hours
 * and rate, overlap chip, amount), then Hours subtotal, extras and Total. A line manager's change shows the new amount in
 * the decision's colour under the old one, struck through ([AdjustedAmount]). While the
 * bookings or pay inputs load, or when the rules could not work the lines out, the card says so instead; [failure]: their
 * read failed, and [refresh] asks again.
 */
@Composable
internal fun SheetLabourCard(
    labour: SheetLabour, leave: List<SheetLeaveLine> = emptyList(), leaveNotLoaded: Boolean = false, failure: String? = null, refresh: PageRefresh? = null,
) {
    PPCard(radius = 16.dp, tag = "pay.sheet.labourCard") {
        when (labour) {
            is SheetLabour.Waiting -> if (failure != null) SheetFailureBanner(failure, "pay.sheet.labour.waiting", refresh)
            else Text(labour.message, color = PPInk.Ink2, modifier = Modifier.padding(14.dp).testTag("pay.sheet.labour.waiting"))
            is SheetLabour.Failed -> Text(labour.message, color = PPInk.RedText, modifier = Modifier.padding(14.dp).testTag("pay.sheet.labour.failed"))
            is SheetLabour.Ready -> {
                // The last bookings the phone has, without a subtotal or Total: the iPhone's banner over them, with Retry.
                if (labour.held != null) SheetFailureBanner(failure ?: labour.held?.message.orEmpty(), "pay.sheet.labour.waiting", refresh)
                if (labour.lines.isEmpty() && leave.isEmpty()) {
                    Text(
                        stringResource(R.string.pay_no_bookings_period),
                        style = MaterialTheme.typography.bodySmall,
                        color = PPInk.Ink2,
                        modifier = Modifier.padding(14.dp).testTag("pay.sheet.labour.empty"),
                    )
                }
                labour.lines.forEachIndexed { i, line ->
                    if (i > 0) RowDivider()
                    SheetLabourLineRow(line)
                }
                SheetLeaveRows(leave, divider = labour.lines.isNotEmpty())
                if (leaveNotLoaded) SheetLeaveNotLoaded(divider = labour.lines.isNotEmpty() || leave.isNotEmpty())
                // Nothing says whether the phone holds every booking of the pay run, and a total short of some reads as the pay.
                if (labour.held == null) SheetLabourTotalsRows(labour.totals)
            }
        }
    }
}

@Composable
private fun SheetLabourLineRow(line: SheetLabourLine) {
    val struck = if (line.removed) TextDecoration.LineThrough else null
    val rateText = line.overtimeText ?: stringResource(
        R.string.pay_hours_rate_line,
        line.hours,
        when (val rate = line.rate) {
            SheetLineRate.Paye -> stringResource(R.string.pay_rate_paye)
            SheetLineRate.NotSet -> stringResource(R.string.pay_rate_not_set)
            is SheetLineRate.PerDay -> stringResource(R.string.pay_rate_per_day, rate.money)
            is SheetLineRate.PerHour -> stringResource(R.string.pay_rate_per_hour, rate.money)
        },
    )
    val day = PayFormat.day(line.dayKey)
    val dayStyle = LocalTextStyle.current.copy(fontWeight = FontWeight.Bold)
    val smallStyle = MaterialTheme.typography.bodySmall
    val rateStyle = smallStyle.copy(fontWeight = FontWeight.Medium)
    val chipStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
    val overlapText = stringResource(R.string.pay_overlaps_booking)
    val chipPadding = with(LocalDensity.current) { 16.dp.roundToPx() }
    val measurer = rememberTextMeasurer()
    // The widest word of the line's texts (a word ends at a space, a hyphen or a slash): the column beside the amount
    // must be at least this wide, or "07:30–16:00" would be split mid-word.
    val longestWord = remember(measurer, day, line.title, line.times, rateText, line.overlapping, dayStyle, smallStyle, chipStyle) {
        fun widest(text: String, style: androidx.compose.ui.text.TextStyle) = text.split(WORD_BREAK).filter { it.isNotBlank() }
            .maxOfOrNull { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width } ?: 0
        maxOf(
            widest(day, dayStyle), widest(line.title, smallStyle), widest(line.times, smallStyle), widest(rateText, rateStyle),
            if (line.overlapping) widest(overlapText, chipStyle) + chipPadding else 0,
        )
    }
    AmountBesideOrUnder(
        Modifier.fillMaxWidth()
            .background(if (line.overlapping) PPInk.AmberTint else Color.Transparent)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("pay.sheet.line.${line.id}"),
        longestWord = longestWord,
        main = {
            // One group, so TalkBack reads all of the line's words before the amount beside them.
            Column(
                Modifier.semantics { isTraversalGroup = true }.testTag("pay.sheet.line.${line.id}.words"),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(day, fontWeight = FontWeight.Bold, color = PPInk.Ink, textDecoration = struck)
                Text(line.title, style = smallStyle, color = PPInk.Ink2, textDecoration = struck)
                if (line.times.isNotBlank()) Text(line.times, style = smallStyle, color = PPInk.Ink2, textDecoration = struck)
                Text(
                    rateText,
                    style = smallStyle,
                    fontWeight = FontWeight.Medium,
                    color = if (line.rateHighlighted) PPInk.AmberText else PPInk.Ink,
                    textDecoration = struck,
                    modifier = Modifier.testTag("pay.sheet.line.${line.id}.rate"),
                )
                if (line.overlapping) {
                    Text(
                        overlapText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = PPInk.AmberText,
                        modifier = Modifier.clip(CircleShape).background(PPInk.AmberTint).padding(horizontal = 8.dp, vertical = 3.dp)
                            .testTag("pay.sheet.line.${line.id}.overlap"),
                    )
                }
            }
        },
    ) {
        val was = line.amountWas
        if (was != null) AdjustedAmount(line.amount, was, line.decision, "pay.sheet.line.${line.id}.amount")
        else Text(line.amount, fontWeight = FontWeight.Bold, color = PPInk.Ink, textDecoration = struck, modifier = Modifier.testTag("pay.sheet.line.${line.id}.amount"))
    }
}

/** Where a word may end on a line: after a space, a hyphen or a slash (the readability check's own rule). */
private val WORD_BREAK = Regex("\\s+|(?<=[-/])")

/**
 * A labour line as iOS's `HStack(alignment: .top) { VStack { … }; Spacer(); amount }`: the words at the start and the
 * amount at the top end, 8 apart, while the widest word ([longestWord]) fits beside the amount. With the largest text on
 * a small phone it does not, so the words take the card's whole width and the amount goes under them at the end: no word
 * is split and the text is never made smaller.
 */
@Composable
internal fun AmountBesideOrUnder(modifier: Modifier, longestWord: Int, main: @Composable () -> Unit, amount: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(contents = listOf(main, amount), modifier = modifier) { (mainParts, amountParts), constraints ->
        val gap = 8.dp.roundToPx()
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val amountPlaced = amountParts.single().measure(loose)
        val beside = width - gap - amountPlaced.width
        if (longestWord <= beside) {
            val mainPlaced = mainParts.single().measure(loose.copy(maxWidth = beside))
            layout(width, maxOf(mainPlaced.height, amountPlaced.height)) {
                mainPlaced.placeRelative(0, 0)
                amountPlaced.placeRelative(width - amountPlaced.width, 0)
            }
        } else {
            val mainPlaced = mainParts.single().measure(loose)
            val under = 2.dp.roundToPx()
            layout(width, mainPlaced.height + under + amountPlaced.height) {
                mainPlaced.placeRelative(0, 0)
                amountPlaced.placeRelative(maxOf(0, width - amountPlaced.width), mainPlaced.height + under)
            }
        }
    }
}

@Composable
private fun SheetLabourTotalsRows(totals: SheetLabourTotals) {
    RowDivider()
    TotalsRow(Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp).testTag("pay.sheet.labourTotal"), label = {
        Text(stringResource(R.string.pay_hours_subtotal), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
    }) {
        Text(totals.labour, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
    }
    totals.extras?.let { extras ->
        TotalsRow(Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp).testTag("pay.sheet.extrasTotal"), label = {
            Text(totals.extrasLabel, color = PPInk.Ink)
        }) {
            // iOS: what the person entered struck through above what the line manager approved, in green.
            val was = totals.extrasWas
            if (was != null) AmountOverOld(extras, was, PPInk.GreenText, "pay.sheet.extrasTotal.amount")
            else Text(extras, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
        }
    }
    Spacer(Modifier.height(10.dp))
    RowDivider()
    TotalsRow(Modifier.padding(14.dp).testTag("pay.sheet.grandTotal"), label = {
        Text(stringResource(R.string.pay_total), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
    }) {
        Text(totals.total, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink)
    }
    totals.note?.let {
        Text(
            it, style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2, textAlign = TextAlign.End,
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp).testTag("pay.sheet.totalNote"),
        )
    }
}

/** iOS `TimesheetAdjustedAmountText`: the amount after the line manager's decision, in its colour, under the old one. */
@Composable
internal fun AdjustedAmount(amount: String, was: String, decision: String, tag: String) =
    AmountOverOld(amount, was, PPInk.textFor(if (decision == "declined") PPInk.Red else PPInk.Blue), tag)

/** [was] small, grey and struck through, above [amount] in [colour]; read out as "was …, now …". */
@Composable
private fun AmountOverOld(amount: String, was: String, colour: Color, tag: String) {
    val spoken = stringResource(R.string.pay_amount_changed_spoken, was, amount)
    Column(Modifier.testTag(tag).semantics(mergeDescendants = true) { contentDescription = spoken }, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(was, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, textDecoration = TextDecoration.LineThrough, modifier = Modifier.spokenByItsRow())
        Text(amount, fontWeight = FontWeight.Bold, color = colour, modifier = Modifier.spokenByItsRow())
    }
}

/**
 * A totals line: the label at the start and the amount at the end, as iOS's `HStack { label; Spacer(); amount }`. When
 * both do not fit side by side at their own widths (the largest text on a small phone), the label takes the whole width
 * on its own line and the amount goes under it at the end, so no word is ever split; the text is never made smaller.
 */
@Composable
internal fun TotalsRow(modifier: Modifier, label: @Composable () -> Unit, value: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(contents = listOf(label, value), modifier = modifier.fillMaxWidth()) { (labelParts, valueParts), constraints ->
        val gap = 8.dp.roundToPx()
        val width = constraints.maxWidth
        val labelPart = labelParts.single()
        val valuePart = valueParts.single()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val valuePlaced = valuePart.measure(loose)
        val labelWide = labelPart.maxIntrinsicWidth(constraints.maxHeight)
        if (labelWide + gap + valuePlaced.width <= width) {
            val labelPlaced = labelPart.measure(loose.copy(maxWidth = width - gap - valuePlaced.width))
            val height = maxOf(labelPlaced.height, valuePlaced.height)
            layout(width, height) {
                labelPlaced.placeRelative(0, (height - labelPlaced.height) / 2)
                valuePlaced.placeRelative(width - valuePlaced.width, (height - valuePlaced.height) / 2)
            }
        } else {
            val labelPlaced = labelPart.measure(loose)
            layout(width, labelPlaced.height + valuePlaced.height) {
                labelPlaced.placeRelative(0, 0)
                valuePlaced.placeRelative(maxOf(0, width - valuePlaced.width), labelPlaced.height)
            }
        }
    }
}

private fun LazyListScope.entriesCard(title: String, entries: List<SheetEntry>, tag: String) {
    item { GroupTitle(title) }
    item {
        PPCard(radius = 16.dp, tag = tag) {
            if (entries.isEmpty()) Text(stringResource(R.string.pay_no_entries), color = PPInk.Ink2, modifier = Modifier.padding(14.dp))
            entries.forEachIndexed { i, entry ->
                if (i > 0) RowDivider()
                Row(Modifier.fillMaxWidth().padding(14.dp).testTag("$tag.${entry.id}"), verticalAlignment = Alignment.CenterVertically) {
                    // Words only, as iOS `managerExtraRow` (InvoicingView.swift:7513–7568).
                    Column(Modifier.weight(1f)) {
                        Text(entry.title, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, textDecoration = if (entry.decision == "declined") TextDecoration.LineThrough else null)
                        if (entry.details.isNotBlank()) Text(entry.details, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                        entry.dayKey?.let { Text(PayFormat.day(it), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
                        DecisionLabel(entry.decision)
                    }
                    entry.amount?.let { Text(it, fontWeight = FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.testTag("$tag.${entry.id}.amount")) }
                }
            }
        }
    }
}

/** iOS `TimesheetManagerReviewSupport` decision labels (a pending decision reads as approved there too). */
@Composable
internal fun DecisionLabel(decision: String) {
    val (text, colour) = when (decision) {
        "approved", "pending" -> stringResource(R.string.pay_decision_approved) to PPInk.Green
        "declined" -> stringResource(R.string.pay_decision_declined) to PPInk.Red
        "edited" -> stringResource(R.string.pay_decision_edited) to PPInk.Blue
        else -> stringResource(R.string.pay_decision_awaiting) to PPInk.Amber
    }
    Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = PPInk.textFor(colour))
}

// MARK: - A68 Overtime

@Composable
internal fun OvertimeHubContent(state: PageState<OvertimeHub>, onBack: () -> Unit, onMine: () -> Unit, onUsers: () -> Unit) {
    val ready = (state as? PageState.Ready)?.value
    PPPage(plainBar = true, title = ready?.hubLabel ?: stringResource(R.string.pay_overtime), tag = "pay.overtime", onBack = onBack) {
        stateItems(state, "pay.overtime") { hub ->
            hub.banner?.let { item { Note(it, "pay.overtime.banner", PPInk.Amber) } }
            if (!hub.mine && !hub.users) {
                item { Note(stringResource(R.string.pay_overtime_no_access), "pay.overtime.noAccess") }
                return@stateItems
            }
            if (hub.mine) item { OvertimeTile(hub.mineLabel, "pay.overtime.mine", onMine, subtitle = stringResource(R.string.pay_overtime_mine_subtitle)) }
            if (hub.users) item {
                OvertimeTile(
                    hub.usersLabel, "pay.overtime.users", onUsers,
                    // As iOS and web: a viewer with their own overtime manages people; otherwise they see everyone (`access.mine`).
                    subtitle = stringResource(if (hub.mine) R.string.pay_overtime_users_subtitle_manager else R.string.pay_overtime_users_subtitle_admin),
                )
            }
        }
    }
}

/** Everyone, PAYE, Self-employed (iOS `OvertimeUsersListView`'s filter). */
private val OvertimePeopleFilters = listOf(R.string.ot_filter_everyone, R.string.ot_filter_paye, R.string.ot_filter_self_employed)

/** iOS `OvertimeUsersListView`: search by name, a PAYE / self-employed filter, and each person with their pay type. */
@Composable
internal fun OvertimePeopleContent(state: PageState<List<PersonRow>>, title: String, onBack: () -> Unit, onOpen: (String) -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    PPPage(plainBar = true, title = title, tag = "pay.overtimePeople", onBack = onBack) {
        stateItems(state, "pay.overtimePeople") { everyone ->
            item { SearchField(search, stringResource(R.string.ot_search_people), "overtime.users.search") { search = it } }
            item {
                PPSegmentedControl(
                    segments = OvertimePeopleFilters.indices.map { PPSegment("overtime.users.filter.$it") },
                    selectedIndex = filter,
                    onSelect = { filter = it },
                    modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp).fillMaxWidth(),
                ) { i, selected ->
                    Text(
                        stringResource(OvertimePeopleFilters[i]),
                        fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = PPInk.Ink, textAlign = TextAlign.Center,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, autoSize = IosLineLimitShrink(13.sp, minScale = 0.5f),
                    )
                }
            }
            val query = search.trim()
            // Somebody whose pay type is not known is in neither list (web `UsersList`).
            val people = everyone.filter { (filter == 0 || it.paye == (filter == 1)) && it.name.contains(query, ignoreCase = true) }
            if (people.isEmpty()) item { EmptyCard(stringResource(R.string.pay_nobody_to_show), "pay.overtimePeople.empty") }
            else items(people.size) { i ->
                val person = people[i]
                OvertimeTile(
                    person.name, "pay.overtimePeople.row.${person.id}", { onOpen(person.id) },
                    subtitle = if (person.payUnread) stringResource(R.string.person_pay_not_loaded)
                    else if (person.payLoading) stringResource(R.string.loading)
                    else person.typeNotSet ?: person.paye?.let { stringResource(if (it) R.string.ot_filter_paye else R.string.ot_filter_self_employed) },
                )
            }
        }
    }
}

@Composable
internal fun OvertimePersonContent(state: PageState<PayRanges>, mineTitle: String?, onBack: () -> Unit, onKind: (String) -> Unit) {
    val ready = (state as? PageState.Ready)?.value
    PPPage(plainBar = true, title = mineTitle ?: ready?.personName ?: stringResource(R.string.pay_overtime), tag = "pay.overtimePerson", onBack = onBack) {
        stateItems(state, "pay.overtimePerson") { ranges ->
            if (!ranges.visible) {
                item { Note(stringResource(R.string.pay_person_not_visible), "pay.overtimePerson.notVisible") }
                return@stateItems
            }
            ranges.payFailed?.let { whose ->
                item { Note(payFailedText(whose, ranges.personName), "pay.overtimePerson.payFailed") }
                return@stateItems
            }
            item { OvertimeTile(stringResource(R.string.pay_overtime), "overtime.person.overtime", { onKind("overtime") }) }
            item { OvertimeTile(stringResource(R.string.pay_expenses), "overtime.person.expenses", { onKind("expense") }) }
            item { OvertimeTile(stringResource(R.string.pay_price_work_tile), "overtime.person.priceWork", { onKind("priceWork") }) }
        }
    }
}

/** A pay type that could not be read, in the iPhone's words (`PrivatePayOverlayReadiness.ownFailedMessage`, `personFailedMessage`). */
@Composable
internal fun payFailedText(whose: PayFailed, personName: String): String = when (whose) {
    PayFailed.OWN -> stringResource(R.string.pay_own_details_failed)
    PayFailed.THEIRS -> stringResource(R.string.pay_person_details_failed, personName)
}

/** The page title of one kind's ranges (iOS `OvertimeScreenScaffold(title:)`). */
@Composable
private fun kindTitle(kind: String): String = stringResource(when (kind) {
    "expense" -> R.string.pay_expenses
    "priceWork" -> R.string.pay_price_work_tile
    else -> R.string.pay_overtime
})

/**
 * Nothing but a note when the viewer may not see the person, or the person is self-employed and this is overtime (iOS
 * `OvertimeRangesView`). A self-employed person's price work and expenses are the entries on their timesheets: the note says
 * so on the ranges page ([claimsNote]) and the page goes on (iOS `PayeClaimsSectionView`). True when the page goes on.
 */
private fun LazyListScope.rangesShown(ranges: PayRanges, kind: String, tag: String, claimsNote: Boolean = false): Boolean {
    if (!ranges.visible) {
        item { Note(stringResource(R.string.pay_person_not_visible), "$tag.notVisible") }
        return false
    }
    ranges.payFailed?.let { whose ->
        item { Note(payFailedText(whose, ranges.personName), "$tag.payFailed") }
        return false
    }
    if (!ranges.paye) {
        val overtime = kind == "overtime"
        if (overtime || claimsNote) item {
            // Nobody chose their type here: never called self-employed.
            if (ranges.typeNotSet) Note(stringResource(if (overtime) R.string.pay_type_not_set_overtime else R.string.pay_type_not_set_claims, ranges.personName), "$tag.typeNotSet")
            else Note(stringResource(if (overtime) R.string.pay_self_employed_overtime else R.string.pay_self_employed_claims, ranges.personName), "$tag.selfEmployed")
        }
        return kind != "overtime"
    }
    return true
}

/**
 * One person's ranges of one kind (iOS `OvertimeRangesView` :388, `PayeClaimsSectionView` :95): the current payrun's
 * label (`payePayrunLabel`, else `PAYE_PAYDAY_NOT_SET_MESSAGE`) and the three tiles, Current PAYE payrun, Past PAYE
 * payruns (greyed when there is neither a current nor a past payrun, as iOS's `disabled:`) and Custom date range; on the
 * person's own price work or expenses a fourth, Add ([onAdd]), greyed while no payday is set.
 */
@Composable
internal fun PayRangesContent(
    state: PageState<PayRanges>,
    kind: String,
    onBack: () -> Unit,
    onRange: (start: String, end: String) -> Unit,
    onPast: () -> Unit = {},
    onCustom: () -> Unit = {},
    onAdd: (start: String, end: String) -> Unit = { _, _ -> },
    /** Overtime only: the requests that wait for an answer, each opening its own days. No answer from the rules says so: it is not "none". */
    waiting: PageState<List<OvertimeWaiting>> = PageState.Ready(emptyList()),
    onRetryWaiting: () -> Unit = {},
) {
    PPPage(plainBar = true, title = kindTitle(kind), tag = "pay.ranges", onBack = onBack, subtitle = (state as? PageState.Ready)?.value?.personName) {
        stateItems(state, "pay.ranges") { ranges ->
            if (!rangesShown(ranges, kind, "pay.ranges", claimsNote = true)) return@stateItems
            item { Note(ranges.current?.label ?: ranges.notSetMessage, "pay.ranges.current.label") }
            val add = ranges.addLabels[kind]?.takeIf { ranges.mine && ranges.paye }
            val current = ranges.current
            // With no payday set, Current and Add are not buttons on the iPhone either (OvertimeViews.swift:433).
            item { OvertimeTile(ranges.words.currentPayrun, "overtime.range.current", current?.let { run -> { onRange(run.start, run.end) } }, greyed = current == null) }
            // iOS: greyed but still a NavigationLink (OvertimeViews.swift:435).
            item { OvertimeTile(ranges.words.pastPayruns, "overtime.range.past", onPast, greyed = current == null && ranges.past.isEmpty()) }
            item { OvertimeTile(ranges.words.customRange, "overtime.range.custom", onCustom) }
            if (add != null) item {
                OvertimeTile(
                    add, "payeClaims.range.add", current?.let { run -> { onAdd(run.start, run.end) } },
                    subtitle = stringResource(R.string.pay_claims_online_only), greyed = current == null,
                )
            }
            if (add != null && ranges.current == null) {
                item { Note(stringResource(if (kind == "expense") R.string.pay_claims_no_payday_expense else R.string.pay_claims_no_payday_price_work), "pay.ranges.add.noPayday") }
            }
            val requests = (waiting as? PageState.Ready)?.value.orEmpty()
            if (requests.isNotEmpty() || waiting == PageState.RulesUnavailable) item { GroupTitle(ranges.words.waitingForApproval) }
            if (waiting == PageState.RulesUnavailable) item { RulesUnavailableRow("overtime.waiting", onRetryWaiting) }
            if (requests.isNotEmpty()) {
                items(requests.size) { i ->
                    val request = requests[i]
                    OvertimeTile(
                        request.title, "overtime.waiting.${request.id}", { onRange(request.start, request.end) },
                        subtitle = stringResource(R.string.ot_waiting_line, request.lines),
                    )
                }
            }
        }
    }
}

/**
 * Past PAYE payruns (G73; iOS `OvertimePastPayrunsView` :492, `PayeClaimsPastPayrunsView` :161): `payePastPayruns`,
 * newest first, each with its `payePayrunPaidText`; none: `PAYE_PAGES_COPY`'s sentence when a payday is set, else
 * `PAYE_PAYDAY_NOT_SET_MESSAGE`. [reports] are the saved reports of the kind, under the payruns.
 */
@Composable
internal fun PastPayrunsContent(
    state: PageState<PayRanges>,
    kind: String,
    onBack: () -> Unit,
    onRange: (start: String, end: String) -> Unit,
    reports: LazyListScope.(PayePagesCopy) -> Unit = {},
) {
    PPPage(
        plainBar = true,
        title = stringResource(R.string.pay_past_paye_payruns),
        tag = "pay.past",
        onBack = onBack,
        subtitle = (state as? PageState.Ready)?.value?.let { "${it.personName} · ${kindTitle(kind)}" },
    ) {
        stateItems(state, "pay.past") { ranges ->
            if (!rangesShown(ranges, kind, "pay.past")) return@stateItems
            if (ranges.past.isEmpty()) {
                item {
                    Note(if (ranges.current != null) ranges.words.noPastPayruns else ranges.notSetMessage, "pay.past.empty")
                }
            } else {
                items(ranges.past.size) { i ->
                    val run = ranges.past[i]
                    OvertimeTile(run.title, "overtime.range.past.${run.start}", { onRange(run.start, run.end) }, subtitle = run.paidText)
                }
            }
            reports(ranges.words)
        }
    }
}

/**
 * The saved overtime reports on Past PAYE payruns (iOS `OvertimePastPayrunsView`, "SAVED OVERTIME REPORTS"): each the
 * range and the rulebook's `total` and `generated` lines with "Share PDF"; a tap draws the PDF from `overtimeReportRows`
 * and shares it, as the lines page does ([OvertimeLinesPage]).
 */
@Composable
internal fun rememberOvertimeReportItems(vm: PayViewModel, person: String): LazyListScope.(PayePagesCopy) -> Unit {
    val state by vm.state("overtimeReports|$person") { it.overtimeReports(person) }.collectAsStateWithLifecycle()
    return rememberOvertimeReportItems(state, vm.overtimeSharing, vm::overtimeReportPdf)
}

/** [sharing] outlives what is drawn: a report still being made ([make]) as the phone is turned is made again, and shared. */
@Composable
internal fun rememberOvertimeReportItems(
    state: PageState<SavedReports<OvertimeReportItem>>, sharing: MutableStateFlow<OvertimeReportSharing>, make: suspend (OvertimeReportShare) -> File?,
): LazyListScope.(PayePagesCopy) -> Unit {
    val context = LocalContext.current
    val now by sharing.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { runCatching { OvertimeReportPdf.clean(context) } } }
    // Something else was opened: the share sheet must not come up by itself on the way back.
    DisposableEffect(sharing) { onDispose { if (activity?.isChangingConfigurations != true) sharing.value = OvertimeReportSharing() } }
    ShareOnceUnlocked(now.report) { report ->
        val file = make(report)
        if (file != null) OvertimeReportPdf.share(context, file)
        sharing.value = OvertimeReportSharing(failed = file == null)
    }
    val busy = now.report != null
    return { words -> overtimeReportItems(state, words, busy, now.failed) { if (!busy) sharing.value = OvertimeReportSharing(OvertimeReportShare(it.rows, it.start, it.end)) } }
}

/** What [rememberOvertimeReportItems] draws. Separate so the page tests can draw it from a made-up state. */
internal fun LazyListScope.overtimeReportItems(
    state: PageState<SavedReports<OvertimeReportItem>>,
    words: PayePagesCopy,
    busy: Boolean,
    shareFailed: Boolean,
    onShare: (OvertimeReportItem) -> Unit,
) {
    when (state) {
        PageState.Loading -> Unit
        PageState.RulesUnavailable -> item { RulesUnavailableRow("pay.past.reports") }
        is PageState.RecordUnread -> item { NotReadCard(state.why, "pay.past.reports") }
        is PageState.Ready -> {
            val saved = state.value
            if (saved.failed) item { Note(words.savedReportsFailed, "pay.past.reports.failed") }
            if (saved.items.isNotEmpty()) {
                item { GroupTitle(words.savedOvertimeReports) }
                if (saved.items.any { it.check == OvertimeReportCheck.Unread }) item { Note(words.savedReportsUnchecked, "pay.past.reports.unchecked") }
                items(saved.items.size) { i ->
                    val report = saved.items[i]
                    CheckedReportTile(
                        report.rangeTitle, listOf(stringResource(R.string.ot_report_hours, report.rows.text("totalValue").orEmpty()), report.generated), report.check,
                        checking = words.savedReportChecking, outOfDate = report.outOfDateLabel, tag = "pay.past.reports.${report.id}", outOfDateTag = "pay.past.reports.outOfDate",
                    ) { if (!busy) onShare(report) }
                }
            }
        }
    }
    // The PDF could not be drawn or written: the lines page's words (known issue #72 (5)).
    if (shareFailed) item { Note(stringResource(R.string.engine_failed), "pay.past.reports.shareFailed") }
}

/**
 * Custom date range (G71; iOS `OvertimeCustomRangeView` :571, `PayeClaimsCustomRangeView` :252): Start and End, both
 * the organisation's today at first, picked on the organisation's calendar; "View …" asks `payeCustomRange` for the two
 * days in order and opens that range. The rulebook refusing the days does nothing, as iOS; no answer shows "Couldn't
 * load the rules — try again".
 */
@Composable
private fun PayCustomRangePage(vm: PayViewModel, person: String, kind: String, onBack: () -> Unit, onView: (start: String, end: String) -> Unit) {
    val state by vm.state("ranges|$person") { it.ranges(person) }.collectAsStateWithLifecycle()
    val today = (state as? PageState.Ready)?.value?.todayKey?.takeIf(String::isNotBlank)
    var start by rememberSaveable { mutableStateOf<String?>(null) }
    var end by rememberSaveable { mutableStateOf<String?>(null) }
    val startKey = start ?: today
    val endKey = end ?: today
    val startText by produceState<String?>(null, startKey) { value = startKey?.let { vm.dayText(it) } }
    val endText by produceState<String?>(null, endKey) { value = endKey?.let { vm.dayText(it) } }
    var labelAsked by remember { mutableStateOf(0) }
    val viewLabel by produceState<PageState<String>>(PageState.Loading, kind, labelAsked) {
        value = PageState.Loading
        value = vm.rangeButtonLabel(kind)?.let { PageState.Ready(it) } ?: PageState.RulesUnavailable
    }
    var rulesMissing by rememberSaveable { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    PayCustomRangeContent(
        state, kind, startKey, endKey, startText, endText, viewLabel, rulesMissing,
        onStart = { start = it; rulesMissing = false },
        onEnd = { end = it; rulesMissing = false },
        onView = {
            val from = startKey
            val to = endKey
            if (from != null && to != null && !asking) {
                asking = true
                scope.launch {
                    val answer = vm.customRange(from, to)
                    asking = false
                    rulesMissing = answer == null
                    answer?.value?.let { (a, b) -> onView(a, b) }
                }
            }
        },
        onBack = onBack,
        onRetryLabel = { labelAsked++ },
    )
}

/**
 * What [PayCustomRangePage] shows; the days are `YYYY-MM-DD` and their words the rulebook's ([PayViewModel.dayText]).
 * [viewLabel]: the button's words, the rulebook's too ([PayViewModel.rangeButtonLabel]); [onRetryLabel] asks for them again.
 */
@Composable
internal fun PayCustomRangeContent(
    state: PageState<PayRanges>,
    kind: String,
    startKey: String?,
    endKey: String?,
    startText: String?,
    endText: String?,
    viewLabel: PageState<String>,
    rulesMissing: Boolean,
    onStart: (String) -> Unit,
    onEnd: (String) -> Unit,
    onView: () -> Unit,
    onBack: () -> Unit,
    onRetryLabel: () -> Unit = {},
) {
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    PPPage(
        plainBar = true,
        title = stringResource(R.string.pay_custom_date_range),
        tag = "pay.custom",
        onBack = onBack,
        subtitle = (state as? PageState.Ready)?.value?.let { "${it.personName} · ${kindTitle(kind)}" },
    ) {
        stateItems(state, "pay.custom") { ranges ->
            if (!rangesShown(ranges, kind, "pay.custom")) return@stateItems
            item {
                PPCard(tag = "pay.custom.days") {
                    CustomDayRow(ranges.words.rangeStart, startText ?: startKey.orEmpty(), "pay.custom.start") { picking = "start" }
                    RowDivider(start = 20.dp)
                    CustomDayRow(ranges.words.rangeEnd, endText ?: endKey.orEmpty(), "pay.custom.end") { picking = "end" }
                }
            }
            if (viewLabel == PageState.RulesUnavailable) item { RulesUnavailableRow("pay.custom.view", onRetry = onRetryLabel) }
            if (viewLabel is PageState.Ready) item {
                // iOS: a green button, `.headline`, the width of the page, 12 above and below, corner 12.
                Button(
                    onClick = onView,
                    enabled = startKey != null && endKey != null,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PPInk.GreenFill, contentColor = Color.White),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp).fillMaxWidth().heightIn(min = 48.dp).testTag("pay.custom.view"),
                ) {
                    Text(viewLabel.value, fontWeight = FontWeight.SemiBold)
                }
            }
            // The button above asked for these days: Try again asks the same.
            if (rulesMissing) item { RulesUnavailableRow("pay.custom", onRetry = onView, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
        }
    }
    picking?.let { which ->
        // The organisation's calendar (known issue #135): day keys in and out, never the phone's zone. iOS sets
        // `OrganizationRulebookContext.timeZone` on the claims pickers; End is not bounded by Start (the rule orders them).
        OrganizationDayPickerDialog(
            initialKey = if (which == "start") startKey else endKey,
            okText = stringResource(R.string.pay_claims_ok),
            cancelText = stringResource(R.string.pay_claims_cancel),
            onDismiss = { picking = null },
            onPicked = { key ->
                if (which == "start") onStart(key) else onEnd(key)
                picking = null
            },
            okTag = "pay.custom.$which.ok",
            cancelTag = "pay.custom.$which.cancel",
            tag = "pay.custom.$which.calendar",
        )
    }
}

/** iOS `DatePicker(label, selection:, displayedComponents: .date)`: the label and the day, one control that opens the calendar. */
@Composable
private fun CustomDayRow(label: String, shown: String, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = PPInk.Ink, modifier = Modifier.weight(1f))
        Text(shown, color = PPInk.Blue, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("$tag.day"))
    }
}

/** The read-only lines (wave 3). The route now draws [OvertimeLinesPage]; this stays for its content tests. */
@Composable
internal fun OvertimeLinesContent(state: PageState<OvertimeLines>, onBack: () -> Unit) {
    val ready = (state as? PageState.Ready)?.value
    PPPage(
        plainBar = true,
        title = stringResource(R.string.pay_overtime),
        tag = "pay.lines",
        onBack = onBack,
        subtitle = ready?.let { "${it.personName} · ${it.rangeTitle}" },
    ) {
        stateItems(state, "pay.lines") { page ->
            if (!page.visible) {
                item { Note(stringResource(R.string.pay_person_not_visible), "pay.lines.notVisible") }
                return@stateItems
            }
            if (page.lines.isEmpty()) {
                item { EmptyCard(page.emptyMessage, "pay.lines.empty") }
                return@stateItems
            }
            item { Note(stringResource(R.string.pay_total_hours, page.totalLabel, page.totalText), "pay.lines.total", PPInk.Ink) }
            items(page.lines.size) { i ->
                val line = page.lines[i]
                PPCard(tag = "pay.lines.row.${line.id}") {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(line.title, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                        Text(listOf(line.dayLabel, line.clock).filter(String::isNotBlank).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                        if (line.figures.isNotBlank()) Text(line.figures, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                        val (colour, tint) = when (line.state) {
                            "confirmed", "returnedApproved" -> PPInk.Green to PPInk.GreenTint
                            "returnedDeclined", "deleted", "cancelled" -> PPInk.Red to PPInk.RedTint
                            "returnedChanged" -> PPInk.Blue to PPInk.BlueTint
                            "waiting" -> PPInk.Violet to PPInk.VioletTint
                            else -> PPInk.Amber to PPInk.AmberTint
                        }
                        StatusPill(line.stateLabel, colour, tint, Modifier.testTag("pay.lines.row.${line.id}.state"))
                    }
                }
            }
        }
    }
}

// MARK: - A69 Price work and expenses: ClaimsScreens.kt
