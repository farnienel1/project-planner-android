package us.projectplanner.android.ui.people

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.Apartment
import androidx.compose.material.icons.rounded.BeachAccess
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Circle
import androidx.compose.material.icons.rounded.Construction
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.EditCalendar
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Hardware
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.RecentActors
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.ToggleOn
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.ui.focus.onFocusChanged
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.EditUserState
import us.projectplanner.android.data.ProfilePay
import us.projectplanner.android.data.SensitiveFields
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.PermissionToggleRow
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.CardLook
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.WholePageDialog
import us.projectplanner.android.ui.components.more
import us.projectplanner.android.ui.components.scrollBar
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PPSwitch
import us.projectplanner.android.ui.components.PageRefresh
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.keepsMoreThanTheBar
import us.projectplanner.android.ui.components.rememberFollowingText
import us.projectplanner.android.ui.components.spokenAsChosen
import us.projectplanner.android.ui.components.spokenAsHeading
import us.projectplanner.android.ui.components.spokenAsTicked
import us.projectplanner.android.ui.components.spokenField
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.files.KeepFilledForm
import us.projectplanner.android.ui.leave.LeavePalette
import us.projectplanner.android.ui.offline.ConnectionRefreshViewModel
import us.projectplanner.android.ui.profile.ProfilePhotoCropping
import us.projectplanner.android.ui.profile.ProfilePhotoDialogs
import us.projectplanner.android.ui.profile.ProfilePhotoUi
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.profile.SensitiveEditor
import us.projectplanner.android.ui.profile.rememberProfilePhotoSource
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.settings.RemotePhoto
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont

// Edit user (parity A56, A60): iOS `EditUserView` (ManageUsersView.swift), its Change user type sheet and
// `LineManagersMultiSelectSheet`. Words exactly as iOS; every rule (rows, locks, line manager requirement, writes) is
// the rulebook's. The name, email, mobile, employment type and day rate are in EditUserPayRows.kt, the photo's change
// in ProfilePhotoChange.kt (one with My Profile's), Change Super Admin in SuperAdminChangeParts.kt.

@Composable
fun EditUserScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: EditUserViewModel,
    id: String,
    onBack: () -> Unit,
    onQualifications: () -> Unit,
    onLeaveReport: () -> Unit,
    refresher: ConnectionRefreshViewModel = hiltViewModel(key = "editUser.refresh"),
    page: Page? = null,
) {
    LaunchedEffect(session, id) { viewModel.open(session, shared, id, shared.openPages.isOpen(page)) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val closed by viewModel.closed.collectAsStateWithLifecycle()
    LaunchedEffect(closed) { if (closed) onBack() }
    val account by viewModel.account.collectAsStateWithLifecycle()
    LaunchedEffect(account.passedOn) { if (account.passedOn) onBack() }
    val remaining by viewModel.remaining.collectAsStateWithLifecycle()
    val refreshing by refresher.refreshing.collectAsStateWithLifecycle()
    val photo by viewModel.photoChange.ui.collectAsStateWithLifecycle()
    // The photo's camera and library are apps of their own: Android may close this one behind them (known issue #810).
    KeepFilledForm(now = viewModel::filled, reopen = viewModel::reopen)
    val source = rememberProfilePhotoSource(viewModel.photoChange)
    EditUserContent(
        ui, viewModel.actions ?: NoEditUserActions, onBack, onQualifications, remaining, account, viewModel.accountActions, onLeaveReport,
        refresh = PageRefresh(refreshing) { refresher.refresh() },
        photo = EditUserPhoto(photo, viewModel.photoChange::start, source.takePhoto, source.library, viewModel.photoChange::closeChoice, viewModel.photoChange::dismissAlert),
    )
    ProfilePhotoCropping(photo, viewModel.photoChange)
}

/** The camera on the person's photo (iOS `canUploadProfilePhoto`): what it is doing and what its buttons do. */
internal class EditUserPhoto(
    val state: ProfilePhotoUi = ProfilePhotoUi(),
    val onChange: () -> Unit = {},
    /** "Take Photo"; null on a phone with no camera. */
    val onTakePhoto: (() -> Unit)? = null,
    val onPhotoLibrary: () -> Unit = {},
    val onCloseChoice: () -> Unit = {},
    val onDismissAlert: () -> Unit = {},
)

/** One state of Edit user, with no live data (tests). [ui] null: the person is no longer in the roster. */
@Composable
internal fun EditUserContent(
    ui: PageState<EditUserUi>?,
    actions: EditUserActions,
    onCancel: () -> Unit,
    onQualifications: () -> Unit = {},
    remaining: LeaveRemaining = LeaveRemaining.Counting,
    account: AccountActionsUi = AccountActionsUi(),
    accountActions: AccountActions = NoAccountActions,
    onLeaveReport: () -> Unit = {},
    /** Asks again for what could not be read: Retry where the person's pay did not load. */
    refresh: PageRefresh? = null,
    photo: EditUserPhoto = EditUserPhoto(),
) {
    val tag = "editUser"
    val ready = (ui as? PageState.Ready)?.value
    // A new reason starts at its first line.
    val reasonScroll = remember(ready?.footSays) { ScrollState(0) }
    val reasonCut by remember(reasonScroll) { derivedStateOf { reasonScroll.more > 0 } }
    BoxWithConstraints(Modifier.fillMaxSize().background(PPInk.Page)) {
        // What the bar may take of the page: with the keyboard open on a small phone, large text would leave no room to type.
        val barAtMost = maxOf(maxHeight * SAVE_BAR_SHARE, SAVE_BAR_LEAST)
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                EditUserPage(ui, ready, actions, onCancel, onQualifications, remaining, account, accountActions, onLeaveReport, refresh, photo, reasonCut, tag)
            }
            // iOS `.safeAreaInset(edge: .bottom) { editUserSaveFooter }`: always in sight, above the keyboard too.
            if (ready != null && ready.offersSave && (ready.hasChanges || ready.waitsForEarlier || ready.blockingMessage != null || ready.rowNotice != null)) SaveBar(ready, actions, tag, barAtMost, reasonScroll)
        }
    }
    ready?.let { EditUserDialogs(it, actions, tag) }
    if (ready != null) {
        AppAccessDialog(account, accountActions, tag)
        SuperAdminDialogs(account.superAdmin, account.pickingSuperAdmin, account.nextSuperAdmin, enabled = account.online && !account.busy, accountActions, tag)
    }
    ProfilePhotoDialogs(photo.state, photo.onTakePhoto, photo.onPhotoLibrary, photo.onCloseChoice, photo.onDismissAlert, "editUserDialogModifier")
}

/** The share of the page (what the keyboard leaves of it) the foot may take, and the least it needs for Save at the largest text. */
private const val SAVE_BAR_SHARE = 0.4f
private val SAVE_BAR_LEAST = 96.dp

/**
 * iOS `editUserSaveFooter`: why Save will not go through in red, then Save, under a hairline at the foot of the page (the
 * bar's Save stays). No taller than [atMost]: Save is always whole, and a longer reason scrolls over it with a scroll bar
 * beside it; the page then says it whole too ([editUserItems]).
 */
@Composable
private fun SaveBar(ui: EditUserUi, actions: EditUserActions, tag: String, atMost: Dp, reasonScroll: ScrollState) {
    Column(Modifier.fillMaxWidth().background(PPInk.Card).navigationBarsPadding().imePadding().testTag("$tag.saveBar")) {
        RowDivider(start = 0.dp)
        Column(Modifier.fillMaxWidth().heightIn(max = atMost).padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ui.footSays?.let {
                Text(
                    it, style = MaterialTheme.typography.bodySmall, color = PPInk.RedText,
                    modifier = Modifier.weight(1f, fill = false).spokenWhenItAppears().fillMaxWidth().scrollBar(reasonScroll, PPInk.Ink3).verticalScroll(reasonScroll).testTag("$tag.saveBlockingMessage"),
                )
            }
            Box(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(PPInk.BlueFill).alpha(if (ui.canSave) 1f else 0.55f)
                    .clickable(enabled = ui.canSave, role = Role.Button, onClick = actions::save).padding(vertical = 13.dp).testTag("$tag.saveFooter"),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(if (ui.saving) R.string.edit_user_saving else R.string.edit_user_save), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    }
}

/** Over Save: why it will not go through, and (RULEBOOK §11) that they were saved but their own roster row was not; Save stays on to copy it again. */
private val EditUserUi.footSays: String? get() = listOfNotNull(blockingMessage, rowNotice).joinToString("\n").ifEmpty { null }

@Composable
private fun EditUserPage(
    ui: PageState<EditUserUi>?,
    ready: EditUserUi?,
    actions: EditUserActions,
    onCancel: () -> Unit,
    onQualifications: () -> Unit,
    remaining: LeaveRemaining,
    account: AccountActionsUi,
    accountActions: AccountActions,
    onLeaveReport: () -> Unit,
    refresh: PageRefresh?,
    photo: EditUserPhoto,
    reasonCut: Boolean,
    tag: String,
) {
    PPPage(
        plainBar = true,
        inlineTitle = true,
        title = stringResource(if (ready?.operative == true) R.string.edit_operative_title else R.string.edit_user_title),
        tag = tag,
        onBack = null,
        // iOS: Cancel and Save are in the bar and Save at the foot as well. Where both leave too little to type in, the foot's stays.
        barStays = keepsMoreThanTheBar(),
        actions = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("$tag.cancel")) {
                Text(stringResource(R.string.edit_user_cancel), color = Color.White)
            }
            if (ready?.offersSave == true) {
                TextButton(onClick = actions::save, enabled = ready.canSave, modifier = Modifier.testTag("$tag.save")) {
                    Text(stringResource(R.string.edit_user_save), color = if (ready.canSave) Color.White else Color.White.copy(alpha = 0.55f), fontWeight = FontWeight.SemiBold)
                }
            }
        },
    ) {
        if (ui == null) {
            item {
                Text(stringResource(R.string.person_not_found), style = MaterialTheme.typography.titleMedium, color = PPInk.Ink, modifier = Modifier.padding(24.dp).testTag("$tag.notFound"))
            }
            return@PPPage
        }
        stateItems(ui, tag) { value -> editUserItems(value, actions, tag, onQualifications, remaining, account, accountActions, onLeaveReport, refresh, photo, reasonCut) }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.editUserItems(
    ui: EditUserUi,
    actions: EditUserActions,
    tag: String,
    onQualifications: () -> Unit,
    remaining: LeaveRemaining,
    account: AccountActionsUi,
    accountActions: AccountActions,
    onLeaveReport: () -> Unit,
    refresh: PageRefresh?,
    photo: EditUserPhoto,
    /** The reason over Save is longer than its room there. */
    reasonCut: Boolean,
) {
    val loaded = ui.loaded
    // This company's pay for somebody of another one could not be read (1.189.0): no editor opens on what is not known.
    loaded.payNotRead?.let { message ->
        item { Card { PayNotLoaded(refresh, tag, message) } }
        return
    }
    // These four come and go above the cards while somebody types: each always has its place in the list (empty when there
    // is nothing to say), and each card with a box has a key, so the box being typed in is never made anew.
    item {
        // RULEBOOK §2: every Manage Users change is online only (iOS `OfflinePolicy.onlineOnlyMessage`).
        if (!ui.online) OnlineOnlyLine(loaded.onlineOnlyMessage)
    }
    // A manager with Operatives whose own company is another one (1.201.1, P968; web `EditOperativeHere`): nothing else is theirs to change.
    if (loaded.onlyNameAndQualifications) return nameAndQualificationsItems(ui, actions, tag, onQualifications, photo, reasonCut)
    val outOfSync = loaded.outOfSyncMessage
    item {
        // RULEBOOK §11 `accountTypeSyncState`: Save finishes the partly saved user type.
        if (outOfSync != null && loaded.repairLevel != null) Row(
            Modifier.padding(horizontal = 18.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp))
                .background(PPInk.AmberTint).padding(12.dp).testTag("$tag.accountTypeOutOfSync"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Warning, null, tint = PPInk.AmberText, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(outOfSync, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.AmberText)
        }
    }
    // This company's own details of somebody whose own company is another one could not be read (web's banner, 1.195.0).
    item {
        loaded.details?.failed?.let { message ->
            Text(
                message, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.RedText,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(PPInk.RedTint).padding(12.dp)
                    .spokenWhenItAppears().testTag("$tag.detailsNotRead"),
            )
        }
    }
    item {
        // RULEBOOK §11 `memberDetailsFromInvitation`: Save alone keeps what is filled in.
        ui.invitationNotice?.let { message ->
            Text(
                message, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.AmberText,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(PPInk.AmberTint).padding(12.dp).spokenWhenItAppears().testTag("$tag.fromInvitation"),
            )
        }
    }
    // iOS `editUser.payLoading` and `editUserFormSections.disabled(payRecordLoading)`: until the person's pay is read, everything
    // under this line is grey and takes nothing ([EditUserUi.takesChanges]).
    item {
        if (ui.payLoading) Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp).testTag("$tag.payLoading"), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = PPInk.Ink2)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.edit_user_pay_loading), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
        }
    }
    item { HeaderCard(ui, photo, tag) }
    item { SectionTitle(stringResource(R.string.edit_user_details)) }
    item(key = "details") { DetailsCard(ui, actions, tag, refresh) }
    if (loaded.canEdit) {
        item {
            SectionTitle(stringResource(when {
                loaded.superAdmin -> R.string.edit_user_setup_super_admin
                loaded.level == TypeSheet.OPERATIVE -> R.string.edit_user_setup_operative
                loaded.level == TypeSheet.ADMIN -> R.string.edit_user_setup_admin
                else -> R.string.edit_user_setup_manager
            }))
        }
        item(key = "setup") { SetupCard(ui, actions, tag, onQualifications) }
    }
    // `editUserAccess(...).sections.allowance` (1.128.0, P226).
    if (loaded.sections.allowance) {
        item { SectionTitle(loaded.allowance.title) }
        if (loaded.details?.read == false) item {
            // Whether they have an allowance here, and which, is not known: nothing to change and no figure.
            Card { Text(loaded.details?.noneText.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(14.dp).testTag("$tag.leaveNotRead")) }
        } else item {
            Card {
                ToggleRow(Icons.Rounded.EventAvailable, PPInk.Blue, PPInk.BlueTint, loaded.allowance.title, loaded.allowance.description, ui.allowanceOn, enabled = !ui.payLoading, tag = "$tag.annualLeaveAllowance", onChange = actions::setAllowance)
                Text(loaded.allowance.note, style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2, modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp))
            }
        }
    }
    // The person's own allowance, leave year and start date (iOS `annualLeaveEntitlementSection`, parity A64).
    ui.entitlement?.let { entitlement ->
        item { SectionTitle(stringResource(R.string.edit_user_leave_section)) }
        item(key = "leaveEntitlement") { Card { LeaveEntitlementFields(entitlement, remaining, enabled = ui.takesChanges, actions, tag) } }
    }
    // RULEBOOK §8, §11: a ghost has no timesheets and no tax ids; another company's person has no such section here (`sensitiveProfileBoxesShown`).
    if (!loaded.ghost && loaded.sensitive != SensitiveFields.OtherCompanys && (loaded.canEdit || loaded.sensitive !is SensitiveFields.HeldByAdmin)) {
        item { SectionTitle(stringResource(R.string.edit_user_employment_timesheets)) }
        item(key = "taxIds") { TaxIdsCard(ui, actions, tag) }
    }
    // The Active switch writes the membership too: admins only (`sections.activeAction` and `adminMembershipWrite`, P226).
    if (loaded.sections.activeAction && loaded.sections.adminMembershipWrite) {
        item { SectionTitle(stringResource(R.string.edit_user_account_status)) }
        item {
            Card {
                ToggleRow(Icons.Rounded.ToggleOn, PPInk.Blue, PPInk.BlueTint, stringResource(R.string.edit_user_active), stringResource(R.string.edit_user_active_subtitle), ui.active, enabled = !ui.payLoading, tag = "$tag.active", onChange = actions::setActive)
            }
        }
    }
    // RULEBOOK §11: a ghost has no login, so no permissions to show.
    if (!loaded.ghost) permissionItems(ui, actions, tag)
    // iOS says it here as well as over Save (`lineManagerValidationMessage`, ManageUsersView.swift:2711).
    if (loaded.canEdit) ui.lineManagerMessage?.let { message ->
        item { Text(message, style = MaterialTheme.typography.bodySmall, color = PPInk.RedText, modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp).testTag("$tag.lineManagerMessage")) }
    }
    if (reasonCut && loaded.canEdit) ui.footSays?.takeIf { it != ui.lineManagerMessage }?.let { message -> refusedItem(message, tag) }
    // `editUserAccess(...).sections` (1.128.0, P226): Change user type and Deactivate / Reactivate.
    val changeType = loaded.sections.changeUserType
    val activeAction = loaded.sections.activeAction
    if (changeType || activeAction || ui.showsDelete || account.any) {
        item { SectionTitle(stringResource(R.string.edit_user_account_actions)) }
        accountActionRows(account, accountActions, tag, onLeaveReport, held = ui.payLoading)
        if (changeType) item {
            ActionButton(Icons.Rounded.SwapHoriz, PPInk.Violet, PPInk.VioletTint, stringResource(R.string.edit_user_change_type), stringResource(R.string.edit_user_change_type_subtitle), enabled = ui.online && ui.takesChanges, chevron = true, tag = "$tag.changeUserType", onClick = actions::openTypeSheet)
        }
        if (activeAction) item {
            ActionButton(
                Icons.Rounded.PauseCircle, PPInk.AmberText, PPInk.AmberTint,
                stringResource(if (loaded.active) R.string.edit_user_deactivate else R.string.edit_user_reactivate),
                stringResource(R.string.edit_user_deactivate_subtitle),
                enabled = ui.online && ui.takesChanges, chevron = false, tag = "$tag.activeAction", titleColour = PPInk.AmberText, border = PPInk.AmberTint,
                onClick = { if (loaded.active) actions.askDeactivate() else actions.setActiveNow(true) },
            )
        }
        // iOS `ManageUserAccountActionButton` "Delete user" (trash on the red chip, red title, no chevron), disabled offline.
        if (ui.showsDelete) item {
            ActionButton(
                Icons.Rounded.Delete, PPInk.RedText, PPInk.RedTint,
                stringResource(R.string.edit_user_delete),
                stringResource(R.string.edit_user_delete_subtitle),
                enabled = ui.online && ui.takesChanges && !ui.deleting, chevron = false, tag = "$tag.delete", titleColour = PPInk.RedText, border = PPInk.RedTint,
                onClick = actions::askDelete,
            )
        }
    }
    ui.note?.let { note ->
        item { Text(note, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 22.dp, vertical = 4.dp).testTag("$tag.note")) }
    }
}

/** The whole page where only the name this company uses and the qualifications are changed ([EditUserState.Ready.onlyNameAndQualifications]). */
private fun androidx.compose.foundation.lazy.LazyListScope.nameAndQualificationsItems(
    ui: EditUserUi, actions: EditUserActions, tag: String, onQualifications: () -> Unit, photo: EditUserPhoto, reasonCut: Boolean,
) {
    item { HeaderCard(ui, photo, tag) }
    item { SectionTitle(stringResource(R.string.edit_user_details)) }
    item(key = "details") {
        Card {
            val name = ui.name
            if (name != null) NameRows(name, ui.loaded.organizationName, enabled = ui.takesChanges, actions, tag)
            else StaticRow(Icons.Rounded.Person, PPInk.Violet, PPInk.VioletTint, stringResource(R.string.edit_user_name), nameOf(ui.loaded.summary.person), "$tag.detail.name")
            if (ui.loaded.ghost) AppAccessRow(ui.loaded, tag)
        }
    }
    if (ui.loaded.visitor.editsQualifications) {
        item { SectionTitle(stringResource(R.string.edit_user_setup_operative)) }
        item(key = "setup") { Card { QualificationsRow(enabled = true, tag, onQualifications) } }
    }
    if (reasonCut) ui.footSays?.let { message -> refusedItem(message, tag) }
}

/** What the foot says, where it has no room for the whole of it (a phone on its side with the keyboard open). Spoken there. */
private fun androidx.compose.foundation.lazy.LazyListScope.refusedItem(message: String, tag: String) {
    item { Text(message, style = MaterialTheme.typography.bodySmall, color = PPInk.RedText, modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp).testTag("$tag.refusedMessage")) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeaderCard(ui: EditUserUi, photo: EditUserPhoto, tag: String) {
    val loaded = ui.loaded
    val person = loaded.summary.person
    Card {
        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // iOS `userInfoHeader`: `ProfilePhotoAvatar` when there is a photo, over the initials placeholder, with the
            // camera on its corner.
            Box(contentAlignment = Alignment.Center) {
                RemotePhoto(loaded.summary.photoUrl, 84.dp, Modifier.testTag("$tag.avatar")) {
                    // iOS `profileInitialsPlaceholder`: only the initials fade for somebody not active, never a photo.
                    Box(
                        Modifier.size(84.dp).alpha(if (loaded.active) 1f else 0.45f).clip(CircleShape)
                            .background(Brush.linearGradient(PeopleColors.Profile)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(initialsOf(person), fontSize = 26.sp, fontWeight = FontWeight.Medium, color = Color.White)
                    }
                }
                if (loaded.canChangePhoto) CameraButton(photo, tag, Modifier.align(Alignment.BottomEnd), enabled = !ui.payLoading)
                if (photo.state.uploading) {
                    val uploading = stringResource(R.string.profile_photo_uploading)
                    CircularProgressIndicator(
                        Modifier.clip(CircleShape).background(PPInk.Card.copy(alpha = 0.75f)).padding(8.dp).size(24.dp)
                            .semantics { contentDescription = uploading }.testTag("$tag.photoUploading"),
                        strokeWidth = 2.dp,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(nameOf(person), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("$tag.name"))
            Spacer(Modifier.height(8.dp))
            val verified = person["passwordSet"]?.toString() == "true"
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.testTag("$tag.chips")) {
                if (loaded.summary.levelLabel.isNotEmpty()) Chip(loaded.summary.levelLabel, levelIcon(loaded.level), PPInk.VioletText, PPInk.VioletTint)
                Chip(stringResource(if (verified) R.string.edit_user_verified else R.string.edit_user_pending), if (verified) Icons.Rounded.CheckCircle else Icons.Rounded.AccessTime, if (verified) PPInk.GreenText else PPInk.AmberText, if (verified) PPInk.GreenTint else PPInk.AmberTint)
                if (loaded.activeKnown) Chip(stringResource(if (loaded.active) R.string.edit_user_active else R.string.edit_user_inactive), Icons.Rounded.Circle, PPInk.BlueText, PPInk.BlueTint)
            }
        }
    }
}

/** iOS `editUser.cameraFill`: a white camera on a blue disc, 2 points outside the photo's corner; off while a photo is sent. */
@Composable
private fun CameraButton(photo: EditUserPhoto, tag: String, modifier: Modifier, enabled: Boolean) {
    val label = stringResource(R.string.edit_user_photo_change)
    // The finger's room (48) is wider than the disc (28): moved out by the difference, so the disc sits where the iPhone's does.
    Box(
        modifier.offset(12.dp, 12.dp).size(48.dp).clip(CircleShape)
            .alpha(if (enabled) 1f else 0.55f).clickable(enabled = enabled && !photo.state.uploading, role = Role.Button, onClick = photo.onChange)
            .testTag("$tag.camera"),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(Color.White).padding(2.5.dp).clip(CircleShape).background(PPInk.Blue), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.PhotoCamera, contentDescription = label, tint = Color.White, modifier = Modifier.size(13.dp))
        }
    }
}

/** iOS `roleHeaderIconName`: tools for an operative, the key badge for an administrator, a person for a manager. */
private fun levelIcon(level: String): ImageVector = when (level) {
    TypeSheet.OPERATIVE -> Icons.Rounded.Construction
    TypeSheet.ADMIN -> Icons.Rounded.Key
    else -> Icons.Rounded.Person
}

/** iOS `roleStatusChip`: an 11-point icon, 4 apart from the 11 medium word, on a capsule. */
@Composable
private fun Chip(text: String, icon: ImageVector, fg: Color, bg: Color) {
    Row(
        Modifier.clip(CircleShape).background(bg).padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(11.dp))
        Text(text, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = fg)
    }
}

/** Somebody without a login: what "Pending" at the top means for them. */
@Composable
private fun AppAccessRow(loaded: EditUserState.Ready, tag: String) {
    RowDivider(start = 58.dp)
    StaticRow(Icons.Rounded.Person, PPInk.Violet, PPInk.VioletTint, stringResource(R.string.edit_user_app_access), loaded.summary.ghostBadge, "$tag.detail.appAccess")
}

@Composable
private fun DetailsCard(ui: EditUserUi, actions: EditUserActions, tag: String, refresh: PageRefresh?) {
    val loaded = ui.loaded
    val person = loaded.summary.person
    Card {
        val name = ui.name
        if (name != null) NameRows(name, loaded.organizationName, enabled = ui.takesChanges, actions, tag)
        else StaticRow(Icons.Rounded.Person, PPInk.Violet, PPInk.VioletTint, stringResource(R.string.edit_user_name), nameOf(person), "$tag.detail.name")
        if (!loaded.canWriteName && loaded.canEdit) {
            // RULEBOOK §11 `canWriteMemberName`: the name is locked for writers the rules refuse.
            Text(loaded.nameRefusedMessage, fontSize = 11.sp, color = PPInk.Ink2, modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 8.dp).testTag("$tag.nameRefused"))
        }
        if (!loaded.ghost) {
            RowDivider(start = 58.dp)
            val email = ui.email
            if (email != null) EmailRow(email, enabled = ui.takesChanges, actions, tag)
            else StaticRow(Icons.Rounded.Email, PPInk.Blue, PPInk.BlueTint, stringResource(R.string.edit_user_email), person.textOrDash("email"), "$tag.detail.email")
            loaded.emailElsewhereMessage?.let {
                // Whose email it is to change (`homeCompanyEditRefusal`, 1.187.0), as web's field says under it.
                Text(it, fontSize = 11.sp, color = PPInk.Ink2, modifier = Modifier.padding(start = 58.dp, end = 14.dp, bottom = 8.dp).testTag("$tag.emailElsewhere"))
            }
            RowDivider(start = 58.dp)
            val mobile = ui.mobile
            val none = loaded.details?.noneText?.takeIf { person.text("mobileNumber").isNullOrBlank() }
            if (mobile != null) MobileRow(mobile, enabled = ui.takesChanges && loaded.details?.read != false, actions, tag, none)
            else StaticRow(Icons.Rounded.Phone, PPInk.Green, PPInk.GreenTint, stringResource(R.string.edit_user_mobile), none ?: person.textOrDash("mobileNumber"), "$tag.detail.mobile")
        } else AppAccessRow(loaded, tag)
        RowDivider(start = 58.dp)
        val lastActive = (person["lastSeenAtMs"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull()
            ?.let { PersonViewModel.lastActive(it.toLong(), ui.zone) } ?: "—"
        StaticRow(Icons.Rounded.CalendarMonth, PPInk.Amber, PPInk.AmberTint, stringResource(R.string.edit_user_last_active), lastActive, "$tag.detail.lastActive")
        val pay = loaded.summary.pay
        val shown = ui.pay
        if (!loaded.ghost && shown != null) {
            RowDivider(start = 58.dp)
            EmploymentRows(shown, enabled = ui.takesChanges, actions, tag)
        } else if (!loaded.ghost && pay is ProfilePay.Shown) {
            RowDivider(start = 58.dp)
            val employment = pay.typeNotSet ?: stringResource(if (pay.employmentType == "paye") R.string.person_employment_paye else R.string.person_employment_self_employed)
            StaticRow(Icons.Rounded.Work, PPInk.Blue, PPInk.BlueTint, stringResource(R.string.edit_user_employment_type), employment, "$tag.detail.employment")
        } else if (!loaded.ghost && pay is ProfilePay.NotLoaded) {
            RowDivider(start = 58.dp)
            PayNotLoaded(refresh, tag)
        }
    }
}

@Composable
private fun QualificationsRow(enabled: Boolean, tag: String, onQualifications: () -> Unit) = NavigationRow(
    Icons.Rounded.School, PPInk.Blue, PPInk.BlueTint, stringResource(R.string.qualifications_title),
    stringResource(R.string.person_qualifications_row_subtitle), enabled = enabled, tag = "$tag.qualifications", onClick = onQualifications,
)

@Composable
private fun SetupCard(ui: EditUserUi, actions: EditUserActions, tag: String, onQualifications: () -> Unit) {
    val loaded = ui.loaded
    var picking by rememberSaveable { mutableStateOf(false) }
    Card {
        // The Super Admin needs no line manager and never sets their own (RULEBOOK §8, §16).
        if (!loaded.superAdmin) {
            ChevronRow(
                Icons.Rounded.PersonAdd, PPInk.Violet, PPInk.VioletTint,
                stringResource(R.string.edit_user_line_managers_row), ui.lineManagerLabel.orEmpty(),
                enabled = loaded.canChangeLineManager && !ui.payLoading, tag = "$tag.lineManagers",
            ) { picking = true }
            if (ui.lineManagerLabel == null) {
                RulesUnavailableRow("$tag.lineManagers", modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp), style = MaterialTheme.typography.bodySmall)
            }
            if (!loaded.canChangeLineManager) {
                Text(loaded.lineManagerLockedMessage, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp).testTag("$tag.lineManagerLocked"))
            }
            RowDivider(start = 58.dp)
        }
        val pay = loaded.summary.pay
        val editable = ui.pay?.takeIf { it.canChange }
        if (editable != null) {
            RateField(editable, enabled = ui.takesChanges, actions, tag)
            RowDivider(start = 58.dp)
        } else if (pay is ProfilePay.Shown) {
            val rate = pay.rate?.let {
                if (pay.basis == "hourly") stringResource(R.string.person_rate_per_hour, it) else stringResource(R.string.person_rate_per_day, it)
            } ?: pay.rateNotSet ?: "—"
            StaticRow(Icons.Rounded.Payments, PPInk.RedText, PPInk.RedTint, stringResource(if (pay.basis == "hourly") R.string.person_hourly_rate else R.string.person_day_rate), rate, "$tag.dayRate")
            RowDivider(start = 58.dp)
        }
        // The trade (1.146.0, P303): editable where `editUserAccess(...).sections.trade`, the rulebook's list
        // (`STAFF_TRADE_TYPES`) and its label (`staffTradeLabel`); otherwise read only.
        if (loaded.canEdit && loaded.sections.trade) TradePicker(ui, actions, tag)
        else StaticRow(Icons.Rounded.Bolt, PPInk.RedText, PPInk.RedTint, stringResource(R.string.edit_user_trade), loaded.summary.trade, "$tag.trade")
        RowDivider(start = 58.dp)
        ui.pay?.previousRates?.takeIf { it.isNotEmpty() }?.let { rates ->
            PreviousRates(rates, tag)
            RowDivider(start = 58.dp)
        }
        QualificationsRow(enabled = !ui.payLoading, tag, onQualifications)
    }
    if (picking) {
        // As the list opened: Done with the same people picks nobody, though a colleague chose others while it was open.
        val openedIds = rememberSaveable { ArrayList(ui.selectedLineManagers) }
        val openedNone = rememberSaveable { ui.noLineManager }
        LineManagersSheet(
            candidates = loaded.candidates,
            selected = ui.selectedLineManagers,
            none = ui.noLineManager,
            options = loaded.lineManagerOptions,
            onDone = { ids, none ->
                picking = false
                if (none != openedNone || ids.toSet() != openedIds.toSet()) actions.setLineManagers(ids, none)
            },
        )
    }
}

/** iOS `tradeTypePickSection`: "Trade type" with the trade list, and "Enter trade name" when the trade needs its own words. */
@Composable
private fun TradePicker(ui: EditUserUi, actions: EditUserActions, tag: String) {
    var open by remember { mutableStateOf(false) }
    Box {
        ChevronRow(
            Icons.Rounded.Bolt, PPInk.RedText, PPInk.RedTint, stringResource(R.string.edit_user_trade), ui.tradeLabel,
            enabled = ui.takesChanges && ui.loaded.details?.read != false, tag = "$tag.trade",
        ) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ui.loaded.tradeTypes.forEach { trade ->
                DropdownMenuItem(
                    text = { Text(trade.label) },
                    onClick = { open = false; actions.setTradePreset(trade.value) },
                    modifier = Modifier.testTag("$tag.trade.${trade.value}"),
                )
            }
        }
    }
    if (ui.tradeCustomShown) {
        val typed = rememberFollowingText(ui.trade.custom, ui.takesChanges)
        Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = 60.dp, end = 14.dp, bottom = 10.dp), contentAlignment = Alignment.CenterStart) {
            if (typed.text.isEmpty()) Text(stringResource(R.string.edit_user_trade_custom_hint), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
            BasicTextField(
                value = typed.text,
                onValueChange = {
                    typed.type(it)
                    actions.setTradeCustom(it)
                },
                enabled = ui.takesChanges,
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = PPInk.Ink, fontWeight = FontWeight.Medium),
                cursorBrush = SolidColor(PPInk.Blue),
                modifier = Modifier.fillMaxWidth().onFocusChanged { typed.focused(it.isFocused) }.spokenField(stringResource(R.string.edit_user_trade_custom_hint), typed.text).testTag("$tag.tradeCustom"),
            )
        }
    }
}

@Composable
private fun TaxIdsCard(ui: EditUserUi, actions: EditUserActions, tag: String) {
    Card {
        when (val sensitive = ui.loaded.sensitive) {
            is SensitiveFields.HeldByAdmin -> {
                HeldRow(Icons.Rounded.Description, PPInk.Violet, PPInk.VioletTint, stringResource(R.string.edit_user_vat), sensitive.copy, "$tag.vatNumber")
                RowDivider(start = 58.dp)
                HeldRow(Icons.Rounded.Tag, PPInk.Amber, PPInk.AmberTint, stringResource(R.string.edit_user_utr), sensitive.copy, "$tag.utrNumber")
            }
            SensitiveFields.OtherCompanys -> Unit
            // As My Profile (web's words there): the numbers could not be read, so there is nothing to type over.
            SensitiveFields.NotLoaded -> Text(
                stringResource(R.string.profile_billing_not_loaded),
                fontSize = 13.sp, color = PPInk.Ink2,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp).testTag("$tag.taxIdsNotLoaded"),
            )
            is SensitiveFields.Shown -> {
                // `sections.sensitive`: admins edit VAT and UTR (P226).
                val enabled = ui.loaded.sections.sensitive && !ui.payLoading
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 14.dp)) {
                    IconChip(Icons.Rounded.Description, PPInk.Violet, PPInk.VioletTint)
                    SensitiveEditor(
                        label = stringResource(R.string.edit_user_vat), placeholder = stringResource(R.string.edit_user_vat_placeholder),
                        saved = sensitive.vat, masked = sensitive.vatMasked, draft = ui.draft.vat, enabled = enabled, tag = "$tag.vatNumber", maxLength = sensitive.maxLength,
                        onType = { actions.setVat(ui.draft.vat.copy(typed = it, removed = if (it.isNotEmpty()) false else ui.draft.vat.removed)) },
                        onRemoved = { actions.setVat(ui.draft.vat.copy(typed = "", removed = it)) },
                    )
                }
                RowDivider(start = 58.dp)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 14.dp)) {
                    IconChip(Icons.Rounded.Tag, PPInk.Amber, PPInk.AmberTint)
                    SensitiveEditor(
                        label = stringResource(R.string.edit_user_utr), placeholder = stringResource(R.string.edit_user_utr_placeholder),
                        saved = sensitive.utr, masked = sensitive.utrMasked, draft = ui.draft.utr, enabled = enabled, tag = "$tag.utrNumber", maxLength = sensitive.maxLength,
                        onType = { actions.setUtr(ui.draft.utr.copy(typed = it, removed = if (it.isNotEmpty()) false else ui.draft.utr.removed)) },
                        onRemoved = { actions.setUtr(ui.draft.utr.copy(typed = "", removed = it)) },
                    )
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.permissionItems(ui: EditUserUi, actions: EditUserActions, tag: String) {
    val loaded = ui.loaded
    val rows = ui.rows.filter { it.visible }
    when {
        loaded.superAdmin -> {
            item { SectionTitle(stringResource(R.string.edit_user_permissions)) }
            item {
                Card {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
                        IconChip(Icons.Rounded.Lock, PeopleColors.Orange, PeopleColors.Orange.copy(alpha = 0.12f))
                        Spacer(Modifier.width(12.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.edit_user_super_admin), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PeopleColors.Orange)
                            Text(stringResource(R.string.edit_user_super_admin_note), fontSize = 11.sp, color = PPInk.Ink2)
                        }
                    }
                    PermissionRows(rows, loaded, held = ui.payLoading, actions, tag)
                }
            }
        }
        !loaded.canEdit -> item {
            Text(stringResource(R.string.edit_user_no_permission), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp).testTag("$tag.noPermission"))
        }
        else -> {
            item { SectionTitle(stringResource(R.string.edit_user_permissions)) }
            if (!loaded.viewerIsAdmin) item {
                Text(stringResource(R.string.edit_user_operative_only_note), fontSize = 11.sp, color = PPInk.Ink2, modifier = Modifier.padding(start = 22.dp, end = 18.dp, bottom = 4.dp))
            }
            item { Card { PermissionRows(rows, loaded, held = ui.payLoading, actions, tag) } }
        }
    }
}

@Composable
private fun ColumnScope.PermissionRows(rows: List<PermissionToggleRow>, loaded: EditUserState.Ready, held: Boolean, actions: EditUserActions, tag: String) {
    var lockedMessage by rememberSaveable { mutableStateOf<String?>(null) }
    rows.forEachIndexed { index, row ->
        if (index > 0) RowDivider(start = 58.dp)
        val editable = row.editable && loaded.sections.permissions && !held
        val rowTag = "$tag.permission.${row.field}"
        if (loaded.superAdmin) {
            // iOS's Super Admin card: `ManageUserPermissionToggleRow`, its line always in sight.
            val icon = permissionIcon(row.field)
            ToggleRow(icon.first, icon.second, icon.third, row.label, row.help, row.value, enabled = editable, tag = rowTag) { actions.setToggle(row.field, it) }
        } else {
            // iOS `lockedPermissionTap`: a locked switch says why it cannot be changed.
            val why = row.note ?: if (loaded.level == TypeSheet.ADMIN) loaded.adminLockedMessage else stringResource(R.string.edit_user_always_on_for_managers, row.label)
            ExpandingToggleRow(row, row.value, enabled = editable, tag = rowTag, onLockedTap = if (!row.editable && !held) ({ lockedMessage = why }) else null) { actions.setToggle(row.field, it) }
        }
        row.note?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2, modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 8.dp).testTag("$tag.permissionNote.${row.field}")) }
    }
    lockedMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { lockedMessage = null },
            title = { Text(stringResource(R.string.edit_user_admin_access)) },
            text = { Text(message, modifier = Modifier.testTag("$tag.adminLocked")) },
            confirmButton = { TextButton(onClick = { lockedMessage = null }) { Text(stringResource(R.string.edit_user_ok)) } },
        )
    }
}

/** iOS `EditUserView.permissionIcon`: each toggle's symbol and chip colours (the administrator toggle's key: known issue #911). */
internal fun permissionIcon(field: String): Triple<ImageVector, Color, Color> = when (field) {
    "projects" -> Triple(Icons.Rounded.Folder, PPInk.Blue, PPInk.BlueTint)
    "smallWorks" -> Triple(Icons.Rounded.Hardware, PPInk.Blue, PPInk.BlueTint)
    "weeklyReports" -> Triple(Icons.Rounded.Description, PPInk.Green, PPInk.GreenTint)
    "dailyOverview" -> Triple(Icons.Rounded.EditCalendar, PPInk.Green, PPInk.GreenTint)
    "subContractors" -> Triple(Icons.Rounded.Groups, PPInk.Green, PPInk.GreenTint)
    "annualLeaveSelfBook" -> Triple(Icons.Rounded.BeachAccess, PPInk.Blue, PPInk.BlueTint)
    "timesheetSelfSign" -> Triple(Icons.Rounded.Draw, PPInk.Blue, PPInk.BlueTint)
    "operatives" -> Triple(Icons.Rounded.RecentActors, PPInk.Violet, PPInk.VioletTint)
    "qualifications" -> Triple(Icons.Rounded.WorkspacePremium, LeavePalette.Leave, LeavePalette.LeaveTint)
    "wholesalersOrderHistory" -> Triple(Icons.Rounded.Apartment, PPInk.Amber, PPInk.AmberTint)
    "materials" -> Triple(Icons.Rounded.Inventory2, PPInk.Amber, PPInk.AmberTint)
    "siteAudit" -> Triple(Icons.Rounded.Checklist, PPInk.Green, PPInk.GreenTint)
    else -> Triple(Icons.Rounded.ToggleOn, PPInk.Blue, PPInk.BlueTint)
}

/**
 * iOS `ManageUserExpandablePermissionToggleRow`: a tap on the name shows or hides what it is, and only the switch changes
 * it; a locked switch answers a tap with [onLockedTap]. What takes that tap lies over the switch, so TalkBack reads it in
 * the switch's place: it says what the switch would.
 */
@Composable
private fun ExpandingToggleRow(row: PermissionToggleRow, on: Boolean, enabled: Boolean, tag: String, onLockedTap: (() -> Unit)? = null, onChange: (Boolean) -> Unit) {
    var open by rememberSaveable(row.field) { mutableStateOf(false) }
    val (icon, tint, background) = permissionIcon(row.field)
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconChip(icon, tint, background)
            Spacer(Modifier.width(12.dp))
            val ink = if (enabled) PPInk.Ink else PPInk.Ink2
            if (row.help.isEmpty()) {
                Text(row.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ink, modifier = Modifier.weight(1f))
            } else {
                Row(
                    Modifier.weight(1f).heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClickLabel = stringResource(if (open) R.string.add_user_module_hide else R.string.add_user_module_show)) { open = !open }
                        .testTag("$tag.text"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(row.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ink, modifier = Modifier.weight(1f, fill = false))
                    Icon(Icons.Rounded.KeyboardArrowDown, null, tint = PPInk.Ink2, modifier = Modifier.padding(start = 6.dp).size(16.dp).rotate(if (open) 0f else -90f))
                }
            }
            Spacer(Modifier.width(12.dp))
            Box {
                PPSwitch(checked = on, onCheckedChange = onChange, enabled = enabled, modifier = Modifier.testTag(tag).semantics { contentDescription = row.label })
                if (!enabled && onLockedTap != null) Box(
                    Modifier.matchParentSize().semantics {
                        contentDescription = row.label
                        toggleableState = ToggleableState(on)
                    }.clickable(role = Role.Switch, onClick = onLockedTap).testTag("$tag.locked"),
                )
            }
        }
        if (open) Text(row.help, fontSize = 11.sp, color = PPInk.Ink2, modifier = Modifier.padding(start = 58.dp, end = 14.dp, top = 2.dp, bottom = 6.dp).testTag("$tag.help"))
    }
}

@Composable
private fun EditUserDialogs(ui: EditUserUi, actions: EditUserActions, tag: String) {
    if (ui.confirmDeactivate) {
        AlertDialog(
            onDismissRequest = actions::cancelDeactivate,
            title = { Text(stringResource(R.string.edit_user_deactivate_title)) },
            text = { Text(stringResource(R.string.edit_user_deactivate_message, nameOf(ui.loaded.summary.person))) },
            confirmButton = {
                TextButton(onClick = { actions.setActiveNow(false) }, modifier = Modifier.testTag("$tag.deactivateConfirm")) {
                    Text(stringResource(R.string.edit_user_deactivate_confirm), color = PPInk.RedText)
                }
            },
            dismissButton = { TextButton(onClick = actions::cancelDeactivate) { Text(stringResource(R.string.edit_user_cancel)) } },
        )
    }
    if (ui.confirmDelete) {
        // iOS `EditUserDialogModifier` asks in its own words (`deleteUserAlertMessage`).
        DeleteQuestionDialog(ui.deleteQuestion, enabled = ui.online && !ui.deleting, onConfirm = actions::confirmDelete, onCancel = actions::cancelDelete, onRetry = actions::askDelete, tag = tag)
    }
    ui.question?.let { PayQuestionDialog(it, actions, tag) }
    ui.typeSheet?.let { ChangeUserTypeSheet(it, nameOf(ui.loaded.summary.person), actions) }
}

/** iOS `changeUserTypeSheet`: the intro, the three types, the rulebook's rows for the chosen type, Apply. */
@Composable
internal fun ChangeUserTypeSheet(sheet: TypeSheet, name: String, actions: EditUserActions) {
    val tag = "changeUserType"
    WholePageDialog(onDismissRequest = actions::closeTypeSheet) {
        Box(Modifier.fillMaxSize().background(PPInk.Page)) {
            PPPage(
                plainBar = true, inlineTitle = true, title = stringResource(R.string.change_type_title), tag = tag, onBack = null,
                actions = {
                    TextButton(onClick = actions::closeTypeSheet, modifier = Modifier.testTag("$tag.close")) { Text(stringResource(R.string.change_type_close), color = Color.White) }
                },
            ) {
                item { Text(stringResource(R.string.change_type_intro), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.padding(20.dp)) }
                item { KindPicker(sheet.kind, enabled = !sheet.busy, actions::chooseKind, tag) }
                item {
                    Text(
                        stringResource(when (sheet.kind) {
                            TypeSheet.ADMIN -> R.string.change_type_admin_access
                            TypeSheet.MANAGER -> R.string.change_type_manager_access
                            else -> R.string.change_type_operative_access
                        }),
                        fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 8.dp),
                    )
                }
                val rows = sheet.rows
                if (rows == null) {
                    item { RulesUnavailableRow(tag, modifier = Modifier.padding(20.dp)) }
                } else item {
                    Card {
                        rows.forEachIndexed { index, row ->
                            if (index > 0) RowDivider(start = 58.dp)
                            ExpandingToggleRow(row, sheet.value(row), enabled = !sheet.busy, tag = "$tag.row.${row.field}") { actions.setTypeToggle(row.field, it) }
                        }
                    }
                }
                item {
                    Text(
                        stringResource(when (sheet.kind) {
                            TypeSheet.ADMIN -> R.string.change_type_admin_note
                            TypeSheet.OPERATIVE -> R.string.change_type_operative_note
                            else -> R.string.change_type_leave_note
                        }),
                        style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    )
                }
                sheet.message?.let { item { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.RedText, modifier = Modifier.padding(horizontal = 20.dp).spokenWhenItAppears().testTag("$tag.message")) } }
                item {
                    val enabled = sheet.canApply
                    Box(
                        Modifier.padding(20.dp).fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(PPInk.BlueFill)
                            .alpha(if (enabled) 1f else 0.55f).clickable(enabled = enabled, role = Role.Button) { actions.applyType() }
                            .padding(vertical = 12.dp).testTag("$tag.apply"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(stringResource(if (sheet.busy) R.string.edit_user_saving else R.string.change_type_apply), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    }
                }
            }
            if (sheet.confirmPromote) {
                AlertDialog(
                    onDismissRequest = actions::cancelPromote,
                    // iOS: a key on a purple square over the question (ManageUsersView.swift:3027–3032).
                    icon = {
                        Box(Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(PPInk.VioletTint).testTag("$tag.promoteIcon"), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Key, contentDescription = null, tint = PPInk.VioletText, modifier = Modifier.size(28.dp))
                        }
                    },
                    title = { Text(stringResource(R.string.change_type_promote_title)) },
                    text = { Text(stringResource(R.string.change_type_promote_message, name)) },
                    confirmButton = { TextButton(onClick = { actions.applyType(confirmed = true) }, modifier = Modifier.testTag("$tag.promoteYes")) { Text(stringResource(R.string.change_type_promote_yes)) } },
                    dismissButton = { TextButton(onClick = actions::cancelPromote) { Text(stringResource(R.string.change_type_cancel)) } },
                )
            }
        }
    }
}

/** iOS segmented "Account type" picker: Operative, Manager, Administrator. */
@Composable
private fun KindPicker(selected: String, enabled: Boolean, onSelect: (String) -> Unit, tag: String) {
    Row(Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(PPInk.SlateTint).padding(2.dp).testTag("$tag.accountType")) {
        TypeSheet.KINDS.forEach { kind ->
            val on = kind == selected
            Box(
                Modifier.weight(1f).heightIn(min = 36.dp).clip(RoundedCornerShape(7.dp)).background(if (on) PPInk.Card else Color.Transparent)
                    .spokenAsChosen(on).clickable(enabled = enabled, role = Role.Tab) { onSelect(kind) }.padding(vertical = 8.dp).testTag("$tag.kind.$kind"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(when (kind) { TypeSheet.ADMIN -> R.string.change_type_admin; TypeSheet.MANAGER -> R.string.change_type_manager; else -> R.string.change_type_operative }),
                    fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = PPInk.Ink,
                )
            }
        }
    }
}

/**
 * iOS `LineManagersMultiSelectSheet`: the pink note, "No line manager" when the rulebook allows it
 * (`lineManagerOptions`), the candidates (`lineManagerCandidates`), Clear all, and Done, which asks for a choice while
 * the rulebook says one is required.
 */
@Composable
internal fun LineManagersSheet(
    candidates: List<us.projectplanner.android.rulebook.LineManagerCandidate>,
    selected: List<String>,
    none: Boolean,
    options: us.projectplanner.android.rulebook.LineManagerOptions,
    onDone: (List<String>, Boolean) -> Unit,
) {
    val tag = "lineManagersMultiSelect"
    // What is ticked is kept when the phone is turned (a list of its own: only some kinds of list can be kept).
    var ids by rememberSaveable { mutableStateOf<List<String>>(ArrayList(selected)) }
    var noManager by rememberSaveable { mutableStateOf(none) }
    var alert by rememberSaveable { mutableStateOf(false) }
    val valid = noManager || ids.isNotEmpty() || !options.required
    WholePageDialog(onDismissRequest = { if (valid) onDone(ids, noManager) else alert = true }) {
        Box(Modifier.fillMaxSize().background(PPInk.Page)) {
            PPPage(
                plainBar = true, inlineTitle = true, title = stringResource(R.string.line_managers_title), tag = tag, onBack = null, barStays = true,
                actions = {
                    TextButton(onClick = { if (valid) onDone(ids, noManager) else alert = true }, modifier = Modifier.testTag("$tag.done")) {
                        Text(stringResource(R.string.line_managers_done), color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                },
            ) {
                item {
                    Text(
                        stringResource(R.string.line_managers_info), style = MaterialTheme.typography.bodyMedium, color = LeavePalette.Ink2,
                        modifier = Modifier.padding(16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(LeavePalette.LeaveTint).padding(14.dp),
                    )
                }
                if (options.allowsNoLineManager) item {
                    PickCard(selected = noManager, tag = "$tag.noLineManager", onClick = { noManager = true; ids = emptyList(); onDone(emptyList(), true) }) {
                        Column(Modifier.weight(1f)) {
                            Text(options.noLineManagerLabel, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = LeavePalette.Ink)
                            Text(options.noLineManagerHelp, style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2)
                        }
                    }
                }
                item { Text(stringResource(R.string.line_managers_title), fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 4.dp)) }
                if (candidates.isEmpty()) item {
                    Text(stringResource(R.string.line_managers_none_available), style = MaterialTheme.typography.bodyMedium, color = LeavePalette.Ink2, modifier = Modifier.padding(horizontal = 16.dp).testTag("$tag.empty"))
                }
                candidates.forEach { candidate ->
                    item(key = candidate.id) {
                        val on = candidate.id in ids
                        PickCard(selected = on, tag = "$tag.row.${candidate.id}", onClick = {
                            noManager = false
                            ids = if (on) ids - candidate.id else ids + candidate.id
                        }) {
                            Box(Modifier.size(38.dp).clip(CircleShape).background(LeavePalette.LeaveTint), contentAlignment = Alignment.Center) {
                                Text(initialsOfName(candidate.name), fontSize = 12.sp, fontWeight = FontWeight.Black, color = LeavePalette.LeaveText)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(candidate.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = LeavePalette.Ink)
                                candidate.email?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = LeavePalette.Ink2, modifier = Modifier.testTag("$tag.row.${candidate.id}.email")) }
                            }
                        }
                    }
                }
                item {
                    Text(
                        stringResource(R.string.line_managers_clear_all), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.RedText,
                        modifier = Modifier.padding(16.dp).clickable(role = Role.Button) { ids = emptyList(); noManager = false; if (options.required) alert = true }.padding(4.dp).testTag("$tag.clearAll"),
                    )
                }
            }
            if (alert) {
                AlertDialog(
                    onDismissRequest = { alert = false },
                    title = { Text(stringResource(R.string.line_managers_required_title)) },
                    text = { Text(stringResource(if (options.allowsNoLineManager) R.string.line_managers_required_either else R.string.line_managers_required_select)) },
                    confirmButton = { TextButton(onClick = { alert = false }, modifier = Modifier.testTag("$tag.ok")) { Text(stringResource(R.string.edit_user_ok)) } },
                )
            }
        }
    }
}

@Composable
private fun PickCard(selected: Boolean, tag: String, onClick: () -> Unit, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().clip(shape).background(PPInk.Card)
            .border(1.dp, if (selected) LeavePalette.Leave else LeavePalette.Line, shape)
            .spokenAsTicked(selected).clickable(role = Role.Checkbox, onClick = onClick).padding(12.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
        Spacer(Modifier.width(8.dp))
        Icon(
            if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null,
            tint = if (selected) LeavePalette.Leave else LeavePalette.Ink3, modifier = Modifier.size(24.dp),
        )
    }
}

/** iOS `initials(for:)` over a display name: the first letters of the first two words, "?" when none. */
internal fun initialsOfName(name: String): String =
    name.split(' ').filter { it.isNotBlank() }.take(2).mapNotNull { it.firstOrNull()?.uppercaseChar() }.joinToString("").ifEmpty { "?" }

private fun kotlinx.serialization.json.JsonObject.textOrDash(key: String): String =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.ifEmpty { null } ?: "—"

// MARK: iOS ManageUser chrome (ManageUserProfileChrome.swift): cards radius 18 with a 0.5 pt border, 34 pt icon chips.

@Composable
internal fun SectionTitle(text: String) {
    Text(
        text.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.4.sp, color = PPInk.Ink2,
        modifier = Modifier.padding(start = 22.dp, end = 18.dp, top = 14.dp, bottom = 4.dp).spokenAsHeading(),
    )
}

@Composable
internal fun Card(content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.padding(horizontal = 18.dp, vertical = 4.dp).fillMaxWidth().clip(shape).background(PPInk.Card).border(0.5.dp, PPInk.Line, shape), content = content)
}

/** [Card]'s look, for a long list on it that is drawn row by row ([us.projectplanner.android.ui.components.cardRows]). */
internal val PeopleCardLook = CardLook(side = 18.dp, above = 4.dp, below = 4.dp, radius = 18.dp, edged = true)

/** iOS `ManageUserIconChip`: 34 pt, radius 9 (shared by the people pages). */
@Composable
internal fun IconChip(icon: ImageVector, tint: Color, background: Color) {
    Box(Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(background), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
    }
}

@Composable
internal fun StaticRow(icon: ImageVector, tint: Color, background: Color, label: String, value: String, tag: String) {
    // iOS `ManageUserDetailStaticRow`: 11 over 13 medium, 2 apart, the value on at most two lines.
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        IconChip(icon, tint, background)
        Spacer(Modifier.width(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, fontSize = 11.sp, color = PPInk.Ink2)
            Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = PPInk.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** iOS `ManageUserNavigationSubtitleRow`: a bold 13 title over an 11 line, and a chevron. */
@Composable
private fun NavigationRow(icon: ImageVector, tint: Color, background: Color, title: String, subtitle: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconChip(icon, tint, background)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (enabled) PPInk.Ink else PPInk.Ink2)
            Text(subtitle, fontSize = 11.sp, color = PPInk.Ink2)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = PPInk.Ink3)
    }
}

@Composable
private fun HeldRow(icon: ImageVector, tint: Color, background: Color, label: String, copy: String, tag: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconChip(icon, tint, background)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(label, fontSize = 11.sp, color = PPInk.Ink2)
            Text(copy, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink2, modifier = Modifier.testTag("sensitiveField.$tag.heldByAdmin"))
        }
    }
}

@Composable
internal fun ChevronRow(icon: ImageVector, tint: Color, background: Color, label: String, value: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconChip(icon, tint, background)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, fontSize = 11.sp, color = PPInk.Ink2)
            // No answer: the words and their Try again are under the row, never an empty line here.
            if (value.isNotEmpty()) Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = if (enabled) PPInk.Ink else PPInk.Ink2)
        }
        if (enabled) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = PPInk.Ink3)
    }
}

/** iOS `ManageUserPermissionToggleRow`: chip, title, subtitle and a switch; the whole row is the target. */
@Composable
internal fun ToggleRow(
    icon: ImageVector,
    tint: Color,
    background: Color,
    title: String,
    subtitle: String,
    on: Boolean,
    enabled: Boolean,
    tag: String,
    /** Add user's rows (iOS AddUserView.swift:194, :1056): a 30-point gradient tile and `.subheadline` words, not this page's pale chip. */
    family: PPFamily? = null,
    onChange: (Boolean) -> Unit,
) {
    val base = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    val target = if (enabled) base.toggleable(value = on, role = Role.Switch, onValueChange = onChange) else base
    Row(target.padding(horizontal = 14.dp, vertical = 10.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        if (family != null) IconTile(icon, family, size = 30.dp) else IconChip(icon, tint, background)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = if (family != null) 15.sp else 13.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            if (subtitle.isNotEmpty()) Text(subtitle, fontSize = if (family != null) 12.sp else 11.sp, color = PPInk.Ink2)
        }
        Spacer(Modifier.width(8.dp))
        PPSwitch(checked = on, onCheckedChange = null, enabled = enabled)
    }
}

/** iOS `ManageUserAccountActionButton`: a card-like button with a chip, a 13 semibold title and an 11 subtitle, 14 all round. */
@Composable
internal fun ActionButton(
    icon: ImageVector,
    tint: Color,
    background: Color,
    title: String,
    subtitle: String?,
    enabled: Boolean,
    chevron: Boolean,
    tag: String,
    titleColour: Color = PPInk.Ink,
    /** iOS `borderColor`: the line round it, amber on Deactivate and red on Delete. */
    border: Color = PPInk.Line,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.padding(horizontal = 18.dp, vertical = 4.dp).fillMaxWidth().heightIn(min = 48.dp).clip(shape).background(PPInk.Card)
            .border(0.5.dp, border, shape).alpha(if (enabled) 1f else 0.55f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(14.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconChip(icon, tint, background)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = titleColour)
            if (subtitle != null) Text(subtitle, fontSize = 11.sp, color = PPInk.Ink2)
        }
        if (chevron) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = PPInk.Ink3)
    }
}
