package us.projectplanner.android.ui.people

import us.projectplanner.android.ui.session.SendTurn
import kotlinx.coroutines.launch
import kotlinx.coroutines.CompletableDeferred
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import us.projectplanner.android.data.MemberDetailsShown
import us.projectplanner.android.data.TradePick
import us.projectplanner.android.rulebook.StaffTradeType
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertHasNoClickAction
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AllowanceToggle
import us.projectplanner.android.data.NameEdit
import us.projectplanner.android.data.EditUserState
import us.projectplanner.android.data.OwnEmailAsking
import us.projectplanner.android.data.OwnEmailRequest
import us.projectplanner.android.data.PersonState
import us.projectplanner.android.data.ProfilePay
import us.projectplanner.android.data.SensitiveFields
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SuperAdminChange
import us.projectplanner.android.data.SuperAdminSuccessor
import us.projectplanner.android.data.UnsentInvite
import us.projectplanner.android.data.UserDeleteResult
import us.projectplanner.android.data.UserDeleting
import us.projectplanner.android.data.UserEdit
import us.projectplanner.android.data.UserEditSave
import us.projectplanner.android.data.UserEditing
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.DeleteUserQuestion
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.GhostUpgradeWords
import us.projectplanner.android.rulebook.LineManagerCandidate
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.PermissionToggleRow
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.LocalAskAgain
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PageRefresh
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.PageHost
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.profile.PhotoAlert
import us.projectplanner.android.ui.profile.ProfilePhotoUi
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import kotlin.math.abs
import us.projectplanner.android.rulebook.SuperAdminQuestion
import us.projectplanner.android.rulebook.VisitingManagerAccess
import us.projectplanner.android.ui.setContentWithoutKeyboard

/**
 * Edit user, the line managers picker and Change user type (parity A56, A60) for fixed states: what shows, what is
 * greyed out, and that every row stays whole and usable at the largest text, in dark mode and on a small phone. The
 * words and locks are canned stand-ins for the rulebook's answers; nothing here decides a rule.
 */
@RunWith(AndroidJUnit4::class)
class EditUserContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    // A roster row as the rulebook's user reader gives it: `displayName` is what the page names the person by
    // (`nameOf`, iOS `fullName`), so the delete alert reads "…delete Olly Operative?" and not the email.
    private val person = json("""{"id":"o1","firstName":"Olly","surname":"Operative","displayName":"Olly Operative","email":"o1@x.test","mobileNumber":"07700 900123","passwordSet":true}""")

    private fun loaded(canEdit: Boolean = true, canChangeLineManager: Boolean = true, viewerIsAdmin: Boolean = true, canDelete: Boolean = false, trade: Boolean = true) = EditUserState.Ready(
        summary = PersonState.Ready(person, "Operative", "", "active", "—", "Mia Manager", ProfilePay.Shown("paye", "day", "£180.00"), emptyList(), false, 0, false),
        stored = person, person = person, roster = emptyList(), storedRoster = emptyList(), members = null,
        level = "operative", isSelf = false, viewerIsAdmin = viewerIsAdmin, ghost = false, superAdmin = false, canEdit = canEdit,
        // `editUserAccess(...).sections` as the rulebook answers an admin on an operative, or View only.
        sections = if (canEdit) EditUserSections(canChangeLineManager, true, true, true, viewerIsAdmin, true, viewerIsAdmin, trade = trade) else EditUserSections.NONE,
        canChangeLineManager = canChangeLineManager, canWriteName = true,
        permissionRows = listOf(
            PermissionToggleRow("materials", "Materials", "Request materials for their jobs.", true, true, true, null),
            PermissionToggleRow("siteAudit", "Site audit", "Complete site audits.", true, true, false, null),
        ),
        candidates = listOf(LineManagerCandidate("m1", "Mia Manager", "manager", "mia@x.test"), LineManagerCandidate("m2", "Max Manager", "manager")),
        selectedLineManagerIds = listOf("m1"), hasNoLineManager = false,
        lineManagerOptions = LineManagerOptions(required = true, allowsNoLineManager = false, noLineManagerLabel = "No line manager", noLineManagerHelp = "For directors."),
        outOfSyncMessage = null, repairLevel = null,
        allowance = AllowanceToggle("Annual leave allowance", "Turn off annual leave allowances using this toggle.", "When off, this person can still book and see annual leave.", on = true),
        sensitive = SensitiveFields.Shown("GB123456789", "", "•••••6789", "", 20), active = true,
        lineManagerLockedMessage = "Only an admin can change the line manager once the person has been added.",
        adminLockedMessage = "Admins have every permission.", nameRefusedMessage = "Only an admin can change this name.",
        onlineOnlyMessage = "You're offline. This needs an internet connection.", pendingSyncLabel = "Pending sync", offline = false,
        canDelete = canDelete,
        tradePreset = "Electrician",
        // `STAFF_TRADE_TYPES` (first and last of the rulebook's list).
        tradeTypes = listOf(StaffTradeType("Electrician", "Electrician"), StaffTradeType("Plumber", "Plumber"), StaffTradeType("Other", "Other")),
    )

    /** As `deleteUserQuestion` answers for Olly since 1.201.0 (the contract's own sentences). */
    private val question = DeleteUserQuestion(
        "Delete user?",
        "Delete Olly Operative? Their bookings from today on are removed; past ones stay. If they also work for another company on Project Planner, they lose their access there too. This cannot be undone.",
        "Cancel", "Delete",
    )

    private fun ui(
        loaded: EditUserState.Ready = loaded(), online: Boolean = true, hasChanges: Boolean = false, typeSheet: TypeSheet? = null,
        confirmDelete: Boolean = false, trade: TradePick = TradePick("Electrician", ""), tradeLabel: String = "Electrician",
        tradeCustomShown: Boolean = false, rowNotice: String? = null, question: DeleteUserQuestion? = this.question,
    ) = EditUserUi(
        loaded = loaded, draft = EditUserDraft(), operative = true, rows = loaded.permissionRows, lineManagerLabel = "Mia Manager",
        selectedLineManagers = loaded.selectedLineManagerIds, noLineManager = false, allowanceOn = true, active = true,
        hasChanges = hasChanges, online = online, saving = false, blockingMessage = null, note = null, typeSheet = typeSheet,
        confirmDeactivate = false, zone = "Europe/London", confirmDelete = confirmDelete, deleteQuestion = question,
        trade = trade, tradeLabel = tradeLabel, tradeCustomShown = tradeCustomShown, rowNotice = rowNotice,
    )

    private class Recorder : EditUserActions by NoEditUserActions {
        val calls = mutableListOf<String>()
        override fun setToggle(field: String, on: Boolean) { calls += "toggle $field $on" }
        override fun save() { calls += "save" }
        override fun openTypeSheet() { calls += "type" }
        override fun askDeactivate() { calls += "deactivate" }
        override fun setLineManagers(ids: List<String>, none: Boolean) { calls += "lineManagers $ids $none" }
        override fun chooseKind(kind: String) { calls += "kind $kind" }
        override fun askDelete() { calls += "askDelete" }
        override fun confirmDelete() { calls += "confirmDelete" }
        override fun cancelDelete() { calls += "cancelDelete" }
        override fun setTradePreset(value: String) { calls += "trade $value" }
        override fun setTradeCustom(text: String) { calls += "tradeCustom $text" }
    }

    /** Parity A59: "Qualifications" under the trade opens the person's qualifications, for whoever may edit them. */
    @Test fun qualificationsOpenFromTheSetupCard() {
        var opened = 0
        rule.setContent { EditUserContent(PageState.Ready(ui()), Recorder(), onCancel = {}, onQualifications = { opened++ }) }
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.qualifications"))
        rule.onNodeWithTag("editUser.qualifications").performClick()
        assertEquals(1, opened)
    }

    /** iOS `userInfoHeader`: the camera on the photo, for whoever may change it, and its "Profile photo" choice and alert. */
    @Test fun theCameraChangesThePersonsPhoto() {
        val taps = mutableListOf<String>()
        var state by mutableStateOf(ProfilePhotoUi())
        val photo = { EditUserPhoto(state, { taps += "change" }, null, { taps += "library" }, { taps += "close" }, { taps += "ok" }) }
        rule.showUnderEachCondition(content = { EditUserContent(PageState.Ready(ui(loaded().copy(canChangePhoto = true))), Recorder(), onCancel = {}, photo = photo()) }) { _ ->
            rule.onNodeWithTag("editUser.camera").assertUsable()
            rule.onNodeWithTag("editUser.name").assertUsable()
        }
        rule.onNodeWithTag("editUser.camera").performClick()
        assertEquals(listOf("change"), taps)

        rule.runOnIdle { state = ProfilePhotoUi(choosing = true) }
        // No camera on this phone: "Take Photo" is not offered.
        rule.onNodeWithTag("editUserDialogModifier.takePhoto").assertDoesNotExist()
        rule.onNodeWithText("Photo Library").performClick()
        rule.onNodeWithTag("editUserDialogModifier.cancel").performClick()
        assertEquals(listOf("change", "library", "close"), taps)

        rule.runOnIdle { state = ProfilePhotoUi(uploading = true) }
        rule.onNodeWithTag("editUser.photoUploading").assertIsDisplayed()
        rule.onNodeWithTag("editUser.camera").assertIsNotEnabled()

        rule.runOnIdle { state = ProfilePhotoUi(alert = PhotoAlert.Updated) }
        rule.onNodeWithText("Profile photo updated.").assertIsDisplayed()
        rule.onNodeWithTag("editUserDialogModifier.ok").performClick()
        assertEquals("ok", taps.last())
    }

    /**
     * 1.195.0: what this company has of somebody whose own company is another one. Until it is read, and when it could not be, the
     * number, the trade and the leave settings say so and take nothing, and no leave figure is shown; "Not set" is typed over.
     */
    @Test fun whatIsNotKnownOfSomebodyOfAnotherCompanyIsSaidAndNotChanged() {
        val message = "This person's details here could not be loaded. Check your connection and try again."
        val nothing = JsonObject(person - "mobileNumber")
        fun visitor(text: String, read: Boolean, failed: String?) = loaded().let {
            it.copy(person = nothing, summary = it.summary.copy(person = nothing), stored = nothing, canChangeMobile = true, details = MemberDetailsShown(text, read, failed), tradePreset = "", canEdit = true)
        }
        val states = listOf(visitor("…", read = false, failed = null), visitor("Not loaded", read = false, failed = message), visitor("Not set", read = true, failed = null))
        var state by mutableStateOf(states.first())
        val content = @androidx.compose.runtime.Composable {
            EditUserContent(PageState.Ready(ui(state, tradeLabel = state.details!!.noneText).copy(mobile = "")), Recorder(), onCancel = {})
        }
        rule.showUnderEachCondition(content = { content() }) { condition ->
            for (shown in states) {
                rule.runOnIdle { state = shown }
                val words = shown.details!!
                fun to(tag: String) = rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag(tag))
                to("editUser.mobile")
                rule.onNodeWithTag("editUser.mobile").apply { if (words.read) assertIsEnabled() else assertIsNotEnabled() }
                rule.onNodeWithTag("editUser.detail.mobile").assert(hasAnyDescendant(hasText(words.noneText)))
                to("editUser.trade")
                rule.onNodeWithTag("editUser.trade").apply { if (words.read) assertIsEnabled() else assertIsNotEnabled() }
                if (words.read) {
                    to("editUser.annualLeaveAllowance")
                    rule.onNodeWithTag("editUser.leaveNotRead").assertDoesNotExist()
                } else {
                    to("editUser.leaveNotRead")
                    rule.onNodeWithTag("editUser.leaveNotRead").assertTextEquals(words.noneText)
                    rule.onNodeWithTag("editUser.annualLeaveAllowance").assertDoesNotExist()
                }
                if (words.failed == null) rule.onNodeWithTag("editUser.detailsNotRead").assertDoesNotExist()
                else {
                    to("editUser.detailsNotRead")
                    rule.onNodeWithTag("editUser.detailsNotRead").assertTextEquals(message)
                    rule.textOf("editUser.detailsNotRead").assertTextNotCut()
                    if (condition.dark) rule.textOf("editUser.detailsNotRead").assertStandsOutInDark()
                }
            }
        }
    }

    @Test fun theCameraIsNotShownToWhoeverMayNotChangeThePhoto() {
        rule.setContent { EditUserContent(PageState.Ready(ui()), Recorder(), onCancel = {}) }
        rule.onNodeWithTag("editUser.avatar").assertIsDisplayed()
        rule.onNodeWithTag("editUser.camera").assertDoesNotExist()
    }

    /** RULEBOOK §11: saved, but their own roster row not. The page says so and Save stays on to copy it again. */
    @Test fun aRowLeftBehindIsSaidAndSaveStaysOn() {
        val actions = Recorder()
        val notice = "Sam Lee's profile was saved, but updating their Operatives record failed: Missing or insufficient permissions. Open their profile and check it."
        rule.showUnderEachCondition(content = { EditUserContent(PageState.Ready(ui(hasChanges = true, rowNotice = notice)), actions, onCancel = {}) }) { _ ->
            // Beside Save, wherever the page is scrolled to.
            val foot = rule.onNodeWithTag("editUser.saveBlockingMessage").assertIsDisplayed().assertTextContains(notice)
            // Whole there, or else in the page too.
            if (foot.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue() > 0f) {
                rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.refusedMessage"))
                rule.textOf("editUser.refusedMessage").assertTextNotCut()
            } else {
                rule.textOf("editUser.saveBlockingMessage").assertTextNotCut()
            }
            rule.onNodeWithTag("editUser.saveFooter").assertUsable()
        }
        rule.onNodeWithTag("editUser.saveFooter").performClick()
        assertEquals(listOf("save"), actions.calls.takeLast(1))
    }

    /** Saved but for their own roster row, and then a second Save refused: the foot says both. */
    @Test fun aRefusalAndTheRowLeftBehindAreBothSaid() {
        rule.setContent { EditUserContent(PageState.Ready(ui(hasChanges = true, rowNotice = "Their row was not updated.").copy(blockingMessage = "Enter a first name.")), Recorder(), onCancel = {}) }
        rule.onNodeWithTag("editUser.saveBlockingMessage").assertIsDisplayed().assertTextEquals("Enter a first name.\nTheir row was not updated.")
    }

    /** 1.195.0: what was typed when somebody of another company was invited is filled in; the page says so, and Save keeps it. */
    @Test fun whatWasFilledInFromTheInvitationIsSaid() {
        val actions = Recorder()
        val notice = "The details typed when this person was invited are filled in below. Check them and save to keep them for this company."
        rule.showUnderEachCondition(content = { EditUserContent(PageState.Ready(ui(hasChanges = true).copy(invitationNotice = notice)), actions, onCancel = {}) }) { _ ->
            rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.fromInvitation"))
            rule.onNodeWithTag("editUser.fromInvitation").assertTextContains(notice)
            rule.textOf("editUser.fromInvitation").assertTextNotCut()
            rule.onNodeWithTag("editUser.saveFooter").assertUsable()
        }
        rule.onNodeWithTag("editUser.saveFooter").performClick()
        assertEquals(listOf("save"), actions.calls.takeLast(1))
    }

    /** 1.146.0 (P303): the trade is picked from the rulebook's list where `sections.trade`, with "Other"'s own words. */
    @Test fun theTradeIsPickedFromTheRulebooksList() {
        val actions = Recorder()
        rule.setContent { EditUserContent(PageState.Ready(ui()), actions, onCancel = {}) }
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.trade"))
        rule.onNodeWithTag("editUser.trade").assertUsable().assertTextContains("Trade type").assertTextContains("Electrician").performClick()
        rule.onNodeWithTag("editUser.trade.Plumber").performClick()
        assertEquals(listOf("trade Plumber"), actions.calls)
        rule.onAllNodesWithTag("editUser.tradeCustom").assertCountEquals(0)
    }

    @Test fun otherAsksForTheTradeName() {
        val actions = Recorder()
        rule.setContentWithoutKeyboard {
            EditUserContent(PageState.Ready(ui(trade = TradePick("Other", ""), tradeLabel = "Other", tradeCustomShown = true)), actions, onCancel = {})
        }
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.tradeCustom"))
        rule.onNodeWithText("Enter trade name").assertExists()
        rule.onNodeWithTag("editUser.tradeCustom").performTextInput("Rigger")
        assertEquals(listOf("tradeCustom Rigger"), actions.calls)
    }

    @Test fun aTradeTheViewerMayNotChangeIsReadOnly() {
        val actions = Recorder()
        rule.setContent { EditUserContent(PageState.Ready(ui(loaded(trade = false))), actions, onCancel = {}) }
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.trade"))
        rule.onNodeWithTag("editUser.trade").assertHasNoClickAction()
    }

    @Test fun theTradeNameStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            EditUserContent(
                PageState.Ready(ui(hasChanges = true, trade = TradePick("Other", "Scaffold inspector"), tradeLabel = "Scaffold inspector", tradeCustomShown = true)),
                NoEditUserActions, onCancel = {},
            )
        }) { _ ->
            listOf("editUser.trade", "editUser.tradeCustom").forEach { tag ->
                rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
            }
            rule.textOf("editUser.trade").assertTextNotCut()
        }
    }

    @Test fun theEditPageShowsEachSectionAndPassesTaps() {
        val actions = Recorder()
        rule.setContent { EditUserContent(PageState.Ready(ui(hasChanges = true)), actions, onCancel = {}) }
        rule.onNodeWithTag("editUser.name").assertUsable()
        rule.onNodeWithTag("editUser.detail.email").assertUsable()
        rule.onNodeWithTag("editUser.lineManagers").assertUsable()
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.permission.siteAudit"))
        rule.onNodeWithTag("editUser.permission.siteAudit").performClick()
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.changeUserType"))
        rule.onNodeWithTag("editUser.changeUserType").performClick()
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.activeAction"))
        rule.onNodeWithTag("editUser.activeAction").performClick()
        rule.onNodeWithTag("editUser.saveFooter").assertUsable().performClick()
        assertEquals(listOf("toggle siteAudit true", "type", "deactivate", "save"), actions.calls)
    }

    /** The iPhone's bar stays, with Cancel and Save, beside the Save at the foot. */
    @Test fun cancelAndSaveStayInSightDownThePage() {
        val actions = Recorder()
        var cancelled = 0
        rule.setContent { EditUserContent(PageState.Ready(ui(hasChanges = true)), actions, onCancel = { cancelled++ }) }
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.activeAction"))
        rule.onNodeWithTag("editUser.activeAction").assertIsDisplayed()
        rule.onNodeWithTag("editUser.save").assertIsDisplayed().performClick()
        rule.onNodeWithTag("editUser.cancel").assertIsDisplayed().performClick()
        assertEquals(listOf("save"), actions.calls)
        assertEquals(1, cancelled)
    }

    /** iOS `editUserSaveFooter`: why Save will not go through stands above Save, in sight at the top of the page and at its end. */
    @Test fun whySaveWillNotGoThroughStandsOverSaveAtTheFoot() {
        val why = "Choose a line manager before saving."
        rule.showUnderEachCondition(content = {
            EditUserContent(PageState.Ready(ui(hasChanges = true).copy(blockingMessage = why, saveBlocked = true)), NoEditUserActions, onCancel = {})
        }) { condition ->
            listOf("editUser.name", "editUser.activeAction").forEach { place ->
                rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag(place))
                rule.onNodeWithTag("editUser.saveBlockingMessage").assertIsDisplayed().assertTextContains(why)
                rule.textOf("editUser.saveBlockingMessage").assertTextNotCut()
                rule.onNodeWithTag("editUser.saveFooter").assertIsNotEnabled()
            }
            if (condition.dark) rule.textOf("editUser.saveBlockingMessage").assertStandsOutInDark()
        }
    }

    /** Edit user in what a keyboard leaves of a phone ([room]), at the largest text. */
    private fun showInRoom(room: DpSize, page: () -> EditUserUi) = rule.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
            Box(Modifier.size(room).consumeWindowInsets(WindowInsets.systemBars)) {
                EditUserContent(PageState.Ready(page()), NoEditUserActions, onCancel = {})
            }
        }
    }

    private fun assertALineInSight(tag: String) {
        val node = rule.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        assertTrue("$tag is a text", node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
        val line = layouts.first().getLineBottom(0)
        assertTrue("$tag: ${node.boundsInRoot.height} px in sight, its first line is $line px", node.boundsInRoot.height >= line)
    }

    /** Whether the scroll bar is drawn in the margin right of the reason over Save. */
    private fun reasonHasScrollBar(): Boolean {
        val bar = rule.onNodeWithTag("editUser.saveBar").captureToImage().toPixelMap()
        val x = bar.width - with(rule.density) { 8.dp.roundToPx() }
        val ink = PPInk.Ink3
        return (0 until bar.height).any { y -> bar[x, y].let { maxOf(abs(it.red - ink.red), abs(it.green - ink.green), abs(it.blue - ink.blue)) < 0.02f } }
    }

    /** At the largest text a long reason scrolls over Save, with a bar that shows it does, and the page keeps its room and says it whole. */
    @Test fun withTheKeyboardOpenAtTheLargestTextThereIsRoomToType() {
        var page by mutableStateOf(ui(hasChanges = true).copy(blockingMessage = LONGEST_REASON, saveBlocked = false))
        // Tall enough for about two lines of the reason, so a line is in sight whatever the phone's font.
        showInRoom(DpSize(320.dp, 400.dp)) { page }
        val room = rule.onNodeWithTag("editUser.page").getBoundsInRoot().height
        assertTrue("room to type: $room", room >= 180.dp)
        rule.onNodeWithTag("editUser.saveBlockingMessage").assertTextContains(LONGEST_REASON)
        assertALineInSight("editUser.saveBlockingMessage")
        assertTrue("a scroll bar beside the long reason", reasonHasScrollBar())
        val save = rule.onNodeWithTag("editUser.saveFooter").assertIsDisplayed().getBoundsInRoot().height
        assertTrue("Save is whole: $save", save >= 48.dp)
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.refusedMessage"))
        rule.onNodeWithTag("editUser.refusedMessage").assertTextEquals(LONGEST_REASON)

        page = page.copy(blockingMessage = "Try again.")
        rule.waitForIdle()
        assertFalse("nothing to scroll in a short reason", reasonHasScrollBar())
        rule.onNodeWithTag("editUser.refusedMessage").assertDoesNotExist()
    }

    /** A phone on its side with the keyboard open: over Save there is no room for a line, so a refused save is read inside the page. */
    @Test fun inAVeryLowPageARefusedSaveIsReadInsideThePage() {
        showInRoom(DpSize(560.dp, 180.dp)) { ui(hasChanges = true).copy(blockingMessage = LONGEST_REASON, saveBlocked = false) }
        val save = rule.onNodeWithTag("editUser.saveFooter").assertIsDisplayed().getBoundsInRoot().height
        assertTrue("Save is whole: $save", save >= 48.dp)
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.refusedMessage"))
        rule.onNodeWithTag("editUser.refusedMessage").assertTextEquals(LONGEST_REASON)
        assertALineInSight("editUser.refusedMessage")
    }

    /** iOS `editUserFormSections`: the missing line manager is said inside the page too; a refused save only where the foot cannot show it whole. */
    @Test fun theMissingLineManagerIsSaidInsideThePageToo() {
        val why = "Choose a line manager before saving."
        var page by mutableStateOf(ui(hasChanges = true).copy(blockingMessage = why, lineManagerMessage = why, saveBlocked = true))
        rule.setContent { EditUserContent(PageState.Ready(page), NoEditUserActions, onCancel = {}) }
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.lineManagerMessage"))
        rule.onNodeWithTag("editUser.lineManagerMessage").assertUsable().assertTextEquals(why)
        page = page.copy(blockingMessage = "Olly reports to them.", lineManagerMessage = null, saveBlocked = false)
        rule.waitForIdle()
        rule.onNodeWithTag("editUser.lineManagerMessage").assertDoesNotExist()
        rule.onNodeWithTag("editUser.saveBlockingMessage").assertTextEquals("Olly reports to them.")
    }

    /** The lines above the cards come and go while somebody types: the box keeps the keyboard. */
    @Test fun whatComesAndGoesAboveTheCardsLeavesTheBoxBeingTypedIn() {
        val own = loaded()
        var page by mutableStateOf(ui(own, online = false).copy(mobile = "07700 900100"))
        rule.setContent { EditUserContent(PageState.Ready(page), NoEditUserActions, onCancel = {}) }
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.mobile"))
        rule.onNodeWithTag("editUser.mobile").performClick().assertIsFocused()
        listOf(
            "the phone came online" to page.copy(online = true),
            "the phone went offline" to page.copy(online = false),
            "the user type is out of step" to page.copy(loaded = own.copy(outOfSyncMessage = "Only partly saved.", repairLevel = "manager")),
            "their invitation was read" to page.copy(invitationNotice = "Filled in."),
        ).forEach { (what, next) ->
            page = next
            rule.waitForIdle()
            assertEquals(what, true, rule.onNodeWithTag("editUser.mobile").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused))
        }
    }

    /** iOS `ManageUserExpandablePermissionToggleRow`: the name shows and hides what it is; only the switch changes it. */
    @Test fun aPermissionsNameShowsWhatItIsAndOnlyTheSwitchChangesIt() {
        val actions = Recorder()
        rule.setContent { EditUserContent(PageState.Ready(ui()), actions, onCancel = {}) }
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.permission.siteAudit"))
        rule.onNodeWithTag("editUser.permission.siteAudit.help").assertDoesNotExist()
        rule.onNodeWithTag("editUser.permission.siteAudit.text").performClick()
        rule.onNodeWithTag("editUser.permission.siteAudit.help").assertExists()
        rule.onNodeWithTag("editUser.permission.siteAudit.text").performClick()
        rule.onNodeWithTag("editUser.permission.siteAudit.help").assertDoesNotExist()
        assertEquals(emptyList<String>(), actions.calls)
        rule.onNodeWithTag("editUser.permission.siteAudit").performClick()
        assertEquals(listOf("toggle siteAudit true"), actions.calls)
    }

    /** iOS `lockedPermissionTap`: the row's own note, else the administrator's words, else "… is always on for managers." */
    @Test fun aLockedPermissionSaysWhyWhenItsSwitchIsTapped() {
        val locked = PermissionToggleRow("materials", "Materials", "Orders materials.", true, false, true, null)
        val noted = PermissionToggleRow("annualLeaveSelfBook", "Annual Leave Management", "Books their own.", true, false, false, "Only somebody else can change this.")
        var level by mutableStateOf(TypeSheet.MANAGER)
        rule.setContent {
            EditUserContent(PageState.Ready(ui(loaded().copy(level = level, permissionRows = listOf(locked, noted)))), NoEditUserActions, onCancel = {})
        }
        fun tapSays(field: String, why: String) {
            rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.permission.$field"))
            // TalkBack reads it in the switch's place: the permission, a switch, on or off.
            val row = listOf(locked, noted).first { it.field == field }
            val over = rule.onNodeWithTag("editUser.permission.$field.locked")
            over.assertContentDescriptionEquals(row.label).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            if (row.value) over.assertIsOn() else over.assertIsOff()
            over.performClick()
            rule.onNodeWithTag("editUser.adminLocked").assertTextEquals(why)
            rule.onNodeWithText("OK").performClick()
        }
        tapSays("materials", "Materials is always on for managers.")
        tapSays("annualLeaveSelfBook", "Only somebody else can change this.")
        level = TypeSheet.ADMIN
        rule.waitForIdle()
        tapSays("materials", "Admins have every permission.")
    }

    /** iOS `editUser.payLoading`: nothing is saved before the person's pay is read. */
    @Test fun whileThePayIsReadThePageSaysSoAndSaveWaits() {
        var pay by mutableStateOf<ProfilePay>(ProfilePay.Loading)
        rule.setContent {
            val own = loaded()
            EditUserContent(PageState.Ready(ui(own.copy(summary = own.summary.copy(pay = pay)), hasChanges = true)), NoEditUserActions, onCancel = {})
        }
        rule.onNodeWithTag("editUser.payLoading").assertIsDisplayed()
        rule.onNodeWithText("Loading pay…").assertIsDisplayed()
        rule.onNodeWithTag("editUser.saveFooter").assertIsNotEnabled()
        pay = ProfilePay.Hidden
        rule.waitForIdle()
        rule.onNodeWithTag("editUser.payLoading").assertDoesNotExist()
        rule.onNodeWithTag("editUser.saveFooter").assertUsable()
    }

    /** iOS `editUserFormSections.disabled(payRecordLoading)`: the whole form is grey until the pay is in, not Save alone. */
    @Test fun whileThePayIsReadNothingOnTheFormTakesAnything() {
        val calls = mutableListOf<String>()
        val actions = object : EditUserActions by NoEditUserActions {
            override fun setToggle(field: String, on: Boolean) { calls += "toggle" }
            override fun setActive(on: Boolean) { calls += "active" }
            override fun setAllowance(on: Boolean) { calls += "allowance" }
            override fun askDeactivate() { calls += "deactivate" }
            override fun askDelete() { calls += "delete" }
            override fun openTypeSheet() { calls += "type" }
        }
        val own = loaded(canDelete = true)
        var pay by mutableStateOf<ProfilePay>(ProfilePay.Loading)
        rule.setContent {
            EditUserContent(
                PageState.Ready(ui(own.copy(summary = own.summary.copy(pay = pay))).copy(mobile = "07700 900100")), actions, onCancel = {},
                onQualifications = { calls += "qualifications" }, account = AccountActionsUi(passwordReset = true, leaveReport = true), onLeaveReport = { calls += "report" },
            )
        }
        fun to(tag: String) = rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag(tag)).let { rule.onNodeWithTag(tag) }
        val greyed = listOf("mobile", "lineManagers", "trade", "qualifications", "permission.materials", "passwordReset", "leaveReport", "changeUserType", "activeAction", "delete")
        for (row in greyed) to("editUser.$row").assertIsNotEnabled()
        for (switch in listOf("annualLeaveAllowance", "active")) to("editUser.$switch").performClick()
        assertEquals(emptyList<String>(), calls)
        pay = ProfilePay.Shown("paye", "day", "£180.00")
        rule.waitForIdle()
        for (row in greyed) to("editUser.$row").assertIsEnabled()
        for (pressed in listOf("annualLeaveAllowance", "active", "qualifications", "leaveReport", "activeAction")) to("editUser.$pressed").performClick()
        assertEquals(listOf("allowance", "active", "qualifications", "report", "deactivate"), calls)
    }

    @Test fun aLockedLineManagerSaysWhy() {
        rule.setContent { EditUserContent(PageState.Ready(ui(loaded(canChangeLineManager = false))), NoEditUserActions, onCancel = {}) }
        rule.onNodeWithTag("editUser.lineManagers").assertIsNotEnabled()
        rule.onNodeWithTag("editUser.lineManagerLocked").assertUsable()
    }

    /**
     * A manager with Operatives whose own company is another one (1.201.1, P968): the name used here, the qualifications and Save. None of the
     * rest is on the page, though the state has it, and a pay that could not be read holds nothing back.
     */
    @Test fun aManagerOfAnotherCompanyChangesTheNameUsedHereAndTheQualifications() {
        val calls = mutableListOf<String>()
        val actions = object : EditUserActions by NoEditUserActions {
            override fun setFirstName(text: String) { calls += "first $text" }
            override fun save() { calls += "save" }
        }
        val here = loaded(canEdit = false, viewerIsAdmin = false).copy(organizationName = "Example Build", visitor = VisitingManagerAccess(visiting = true, editsName = true, editsQualifications = true))
            .let { it.copy(ghost = true, summary = it.summary.copy(pay = ProfilePay.NotLoaded, ghostBadge = "No app login")) }
        val page = ui(here, hasChanges = true).copy(name = NameEdit("Olly", "Operative"))
        val shown = listOf("name", "firstName", "surname", "nameNote", "detail.appAccess", "qualifications")
        fun to(tag: String) = rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.$tag")).let { rule.onNodeWithTag("editUser.$tag") }
        rule.showUnderEachCondition(content = { EditUserContent(PageState.Ready(page), actions, onCancel = {}, onQualifications = { calls += "qualifications" }) }) { _ ->
            for (tag in shown) to(tag).assertUsable()
            rule.onNodeWithTag("editUser.saveFooter").assertUsable()
        }
        to("nameNote").assertTextEquals("The name Example Build uses for them. Their other companies keep their own.")
        to("detail.appAccess").assert(hasAnyDescendant(hasText("No app login")))
        // The last row is in sight, and nothing under it.
        to("qualifications").performClick()
        for (tag in listOf(
            "detail.email", "detail.mobile", "detail.lastActive", "detail.employment", "payNotLoaded", "lineManagers", "dayRate", "trade", "annualLeaveAllowance", "vatNumber", "active",
            "noPermission", "changeType", "activeAction", "delete", "camera",
        )) rule.onNodeWithTag("editUser.$tag").assertDoesNotExist()
        to("firstName").performTextReplacement("Oliver")
        rule.onNodeWithTag("editUser.saveFooter").performClick()
        assertEquals(listOf("qualifications", "first Oliver", "save"), calls)
    }

    @Test fun viewOnlyHasNoSaveAndSaysSo() {
        rule.setContent { EditUserContent(PageState.Ready(ui(loaded(canEdit = false, viewerIsAdmin = false))), NoEditUserActions, onCancel = {}) }
        rule.onNodeWithTag("editUser.save").assertDoesNotExist()
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.noPermission"))
        rule.onNodeWithTag("editUser.noPermission").assertUsable()
    }

    @Test fun offlineSaysTheChangeNeedsTheInternet() {
        rule.setContent { EditUserContent(PageState.Ready(ui(online = false, hasChanges = true)), NoEditUserActions, onCancel = {}) }
        rule.onNodeWithTag("offlinePolicy.onlineOnlyMessage").assertUsable()
        rule.onNodeWithTag("editUser.save").assertIsNotEnabled()
    }

    @Test fun theLineManagersPickerAsksForOneWhenTheRulebookRequiresIt() {
        val picked = mutableListOf<Pair<List<String>, Boolean>>()
        rule.setContent {
            LineManagersSheet(loaded().candidates, listOf("m1"), none = false, options = loaded().lineManagerOptions, onDone = { ids, none -> picked += ids to none })
        }
        // iOS: the email under the name, only where there is a name for it to stand under.
        rule.onNodeWithTag("lineManagersMultiSelect.row.m1.email", useUnmergedTree = true).assertTextEquals("mia@x.test")
        rule.onNodeWithTag("lineManagersMultiSelect.row.m2.email", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("lineManagersMultiSelect.row.m2").performClick()
        rule.onNodeWithTag("lineManagersMultiSelect.clearAll").performClick()
        rule.onNodeWithText("Line manager required").assertUsable()
        rule.onNodeWithTag("lineManagersMultiSelect.ok").performClick()
        rule.onNodeWithTag("lineManagersMultiSelect.row.m2").performClick()
        rule.onNodeWithTag("lineManagersMultiSelect.done").performClick()
        assertEquals(listOf(listOf("m2") to false), picked)
    }

    /** The iPhone's bar stays: down a long list Done is still there. */
    @Test fun doneStaysInSightDownTheLineManagers() {
        val picked = mutableListOf<Pair<List<String>, Boolean>>()
        val many = (1..30).map { LineManagerCandidate("m$it", "Manager $it", "manager") }
        rule.setContent { LineManagersSheet(many, listOf("m1"), none = false, options = loaded().lineManagerOptions, onDone = { ids, none -> picked += ids to none }) }
        rule.onNodeWithTag("lineManagersMultiSelect.page").performScrollToNode(hasTestTag("lineManagersMultiSelect.clearAll"))
        rule.onNodeWithTag("lineManagersMultiSelect.row.m30").assertIsDisplayed()
        rule.onNodeWithTag("lineManagersMultiSelect.done").assertIsDisplayed().performClick()
        assertEquals(listOf(listOf("m1") to false), picked)
    }

    /** Turning the phone draws the page anew: the ticks stay. */
    @Test fun theLineManagersTickedStayWhenThePhoneIsTurned() {
        val picked = mutableListOf<Pair<List<String>, Boolean>>()
        val tester = StateRestorationTester(rule)
        tester.setContent {
            LineManagersSheet(loaded().candidates, listOf("m1"), none = false, options = loaded().lineManagerOptions, onDone = { ids, none -> picked += ids to none })
        }
        rule.onNodeWithTag("lineManagersMultiSelect.row.m2").performClick()
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("lineManagersMultiSelect.done").performClick()
        assertEquals(listOf(listOf("m1", "m2") to false), picked)
    }

    /** Upright the bar stays, on its side it goes with the page. Failed before: another list was drawn then, and the sheet closed with its ticks. */
    @Test fun theLineManagersStayOpenWithTheirTicksWhenTheBarNoLongerStays() {
        val actions = Recorder()
        var height = 800
        val tester = StateRestorationTester(rule)
        tester.setContent {
            CompositionLocalProvider(LocalConfiguration provides Configuration(LocalConfiguration.current).apply { screenHeightDp = height }) {
                EditUserContent(PageState.Ready(ui()), actions, onCancel = {})
            }
        }
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.lineManagers"))
        rule.onNodeWithTag("editUser.lineManagers").performClick()
        rule.onNodeWithTag("lineManagersMultiSelect.row.m2").performClick()
        height = 360
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("lineManagersMultiSelect.done").performClick()
        assertEquals(listOf("lineManagers [m1, m2] false"), actions.calls)
    }

    /** Known issue #1561. Failed before: the same people were chosen again, over a colleague's choice made while the list was open. */
    @Test fun doneOnTheLineManagersWithoutAChangeChoosesNobody() {
        val actions = Recorder()
        rule.setContent { EditUserContent(PageState.Ready(ui()), actions, onCancel = {}) }
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.lineManagers"))
        rule.onNodeWithTag("editUser.lineManagers").performClick()
        rule.onNodeWithTag("lineManagersMultiSelect.row.m2").performClick()
        rule.onNodeWithTag("lineManagersMultiSelect.row.m2").performClick()
        rule.onNodeWithTag("lineManagersMultiSelect.done").performClick()
        rule.onNodeWithTag("lineManagersMultiSelect.done").assertDoesNotExist()
        assertEquals(emptyList<String>(), actions.calls)
    }

    @Test fun changeUserTypeListsTheRulebooksRowsForTheChosenType() {
        val actions = Recorder()
        val sheet = TypeSheet("operative", "manager", listOf(PermissionToggleRow("operatives", "Operatives", "Manage operatives.", true, true, false, null)))
        var shown by mutableStateOf(sheet)
        rule.setContent { ChangeUserTypeSheet(shown, "Olly Operative", actions) }
        rule.onNodeWithText(
            "Choose how this account should behave in the app. Permissions are set as when somebody of that type is added. Existing annual leave, approved and pending, is kept.",
        ).assertUsable()
        rule.onNodeWithTag("changeUserType.row.operatives").assertUsable()
        rule.onNodeWithTag("changeUserType.kind.admin").performClick()
        rule.onNodeWithTag("changeUserType.apply").assertUsable().assertIsEnabled()
        assertEquals(listOf("kind admin"), actions.calls)
        // The rows of the type just tapped are on their way: Apply waits, another type can still be tapped.
        rule.runOnIdle { shown = sheet.copy(asking = true) }
        rule.onNodeWithTag("changeUserType.apply").assertIsNotEnabled()
        rule.onNodeWithTag("changeUserType.kind.admin").assertIsEnabled()
        rule.runOnIdle { shown = sheet.copy(busy = true) }
        for (kind in TypeSheet.KINDS) rule.onNodeWithTag("changeUserType.kind.$kind").assertIsNotEnabled()
    }

    /** Launch checklist 6.7: Edit user at the largest text, in dark mode, on a small phone and all together. */
    @Test fun editUserStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            EditUserContent(PageState.Ready(ui(hasChanges = true)), NoEditUserActions, onCancel = {})
        }) { condition ->
            rule.onNodeWithTag("editUser.cancel").assertUsable()
            rule.onNodeWithTag("editUser.save").assertUsable()
            rule.onNodeWithTag("editUser.name").assertUsable().assertTextNotCut()
            listOf("editUser.detail.email", "editUser.detail.mobile", "editUser.lineManagers", "editUser.dayRate", "editUser.trade",
                "editUser.annualLeaveAllowance", "editUser.permission.materials", "editUser.permission.siteAudit",
                "editUser.changeUserType", "editUser.activeAction").forEach { tag ->
                rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
            }
            // iOS `safeAreaInset(edge: .bottom)`: Save is in sight wherever the page is.
            rule.onNodeWithTag("editUser.saveFooter").assertUsable()
            if (condition.dark) {
                rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.detail.email"))
                rule.textOf("editUser.detail.email").assertStandsOutInDark()
            }
        }
    }

    /** The mobile is typed by whoever may edit the person, and shown to read by anyone else. */
    @Test fun theMobileIsAFieldOnlyForWhoeverMayEditThePerson() {
        var page by mutableStateOf(ui().copy(mobile = "07700 900100"))
        rule.setContent { EditUserContent(PageState.Ready(page), NoEditUserActions, onCancel = {}) }
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.detail.mobile"))
        rule.onNodeWithTag("editUser.mobile").assertTextContains("07700 900100")
        page = page.copy(mobile = null)
        rule.waitForIdle()
        rule.onNodeWithTag("editUser.detail.mobile").assertExists()
        rule.onNodeWithTag("editUser.mobile").assertDoesNotExist()
    }

    /** 1.182.0 (P776): another person's email is typed by whoever may change it, and shown to read by anyone else. */
    @Test fun theEmailIsAFieldOnlyForWhoeverMayChangeIt() {
        var page by mutableStateOf(ui().copy(email = "o1@x.test"))
        var typed = ""
        val actions = object : EditUserActions by NoEditUserActions {
            override fun setEmail(text: String) { typed = text }
        }
        rule.setContentWithoutKeyboard { EditUserContent(PageState.Ready(page), actions, onCancel = {}) }
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.detail.email"))
        rule.onNodeWithTag("editUser.email").assertTextContains("o1@x.test").performTextReplacement("olly@x.test")
        assertEquals("olly@x.test", typed)
        page = page.copy(email = null)
        rule.waitForIdle()
        rule.onNodeWithTag("editUser.detail.email").assertExists()
        rule.onNodeWithTag("editUser.email").assertDoesNotExist()
    }

    /** Review of #718: the numbers could not be read, so the page says so in place of both fields. */
    @Test fun billingDetailsThatCouldNotBeReadShowNoFields() {
        rule.showUnderEachCondition(content = {
            EditUserContent(PageState.Ready(ui(loaded().copy(sensitive = SensitiveFields.NotLoaded))), NoEditUserActions, onCancel = {})
        }) { condition ->
            rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.taxIdsNotLoaded"))
            rule.onNodeWithText("Billing details could not be loaded. Try again later.").assertIsDisplayed()
            rule.onNodeWithTag("editUser.taxIdsNotLoaded").assertTextNotCut()
            rule.onNodeWithTag("sensitiveField.editUser.vatNumber.input").assertDoesNotExist()
            rule.onNodeWithTag("sensitiveField.editUser.utrNumber.input").assertDoesNotExist()
            if (condition.dark) rule.textOf("editUser.taxIdsNotLoaded").assertStandsOutInDark()
        }
    }

    /**
     * Known issue #877: somebody at home in another company, rulebook 1.179.0 (P796). What this company keeps for them is
     * there, their pay (1.181.0, P811; empty while this company has given them no rate), and the camera and the mobile as on the
     * iPhone; VAT and UTR and Delete user are not there, wherever the page is scrolled to.
     */
    @Test fun anotherCompanysPersonShowsOnlyWhatThisCompanyKeeps() {
        val own = loaded(canDelete = true).copy(canChangePhoto = true)
        var shown by mutableStateOf(own)
        var mobile by mutableStateOf<String?>(null)
        val pay = EditPayUi("self_employed", "", hourly = false, rateText = "", currencySymbol = "£", canChange = true, saveNote = "", rateError = null, previousRates = emptyList())
        rule.setContent { EditUserContent(PageState.Ready(ui(shown).copy(mobile = mobile, pay = pay)), NoEditUserActions, onCancel = {}) }
        fun scrollTo(tag: String) = rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag(tag))
        val theirs = listOf("sensitiveField.editUser.utrNumber.input", "editUser.delete")
        (theirs + "editUser.camera").forEach(::scrollTo)

        shown = own.copy(
            summary = own.summary.copy(pay = ProfilePay.Shown("self_employed", "day", null)), sensitive = SensitiveFields.OtherCompanys,
            canChangeMobile = true, canDelete = false, active = false,
        )
        mobile = "07700 900100"
        rule.waitForIdle()
        listOf("editUser.camera", "editUser.mobile", "editUser.dayRate.field", "editUser.lineManagers", "editUser.changeUserType", "editUser.activeAction").forEach(::scrollTo)
        rule.onNodeWithText("Reactivate user").assertIsDisplayed()
        for (tag in theirs) assertThrows(tag, AssertionError::class.java) { scrollTo(tag) }
        scrollTo("editUser.chips")
        rule.onNodeWithText("Inactive").assertIsDisplayed()
    }

    /** 1.189.0: nobody has chosen this person's type in this company. The picker says so and offers it, and either type can be chosen. */
    @Test fun aTypeNobodyHasChosenIsNotSetInThePicker() {
        val pay = EditPayUi(
            "", "Not set", hourly = false, rateText = "", currencySymbol = "£", canChange = true, saveNote = "", rateError = null, previousRates = emptyList(), typeNotSet = "Not set",
        )
        var shown by mutableStateOf(pay)
        val picked = mutableListOf<String>()
        val actions = object : EditUserActions by NoEditUserActions {
            override fun setEmploymentType(type: String) { picked += type }
        }
        rule.showUnderEachCondition(content = { EditUserContent(PageState.Ready(ui().copy(pay = shown)), actions, onCancel = {}) }) { condition ->
            rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.detail.employment"))
            rule.onNodeWithTag("editUser.detail.employment").assertUsable().assertTextContains("Not set").performClick()
            for (type in listOf("notSet", "paye", "self_employed")) rule.onNodeWithTag("editUser.employment.$type").assertUsable()
            if (condition.dark) rule.textOf("editUser.employment.notSet").assertStandsOutInDark()
            rule.onNodeWithTag("editUser.employment.self_employed").performClick()
        }
        rule.onNodeWithTag("editUser.detail.employment").performClick()
        rule.onNodeWithTag("editUser.employment.notSet").performClick()
        assertEquals(listOf("self_employed", ""), picked.distinct())
        // Once one is stored there is no way back to none.
        shown = pay.copy(employmentType = "paye", typeNotSet = null)
        rule.waitForIdle()
        rule.onNodeWithTag("editUser.detail.employment").assertTextContains("PAYE").performClick()
        rule.onNodeWithTag("editUser.employment.notSet").assertDoesNotExist()
    }

    /** 1.189.0 (7c): their pay here could not be read. The page is the rulebook's sentence and Retry: nothing to type, nothing to save. */
    @Test fun payOfAnotherCompanysPersonThatCouldNotBeReadIsAllThePageSays() {
        var asked = 0
        val words = "This person's pay here could not be read. Check your connection and try again."
        val unread = ui(loaded(canDelete = true).let { it.copy(payNotRead = words, summary = it.summary.copy(pay = ProfilePay.NotLoaded)) }, hasChanges = true)
        rule.showUnderEachCondition(content = {
            EditUserContent(PageState.Ready(unread), NoEditUserActions, onCancel = {}, refresh = PageRefresh(refreshing = false) { asked++ })
        }) { condition ->
            rule.textOf("editUser.payNotLoaded.text").assertTextEquals(words).assertTextNotCut()
            if (condition.dark) rule.textOf("editUser.payNotLoaded.text").assertStandsOutInDark()
            val before = asked
            rule.onNodeWithTag("editUser.payNotLoaded.retry").assertUsable().performClick()
            assertEquals(before + 1, asked)
            for (tag in listOf("editUser.detail.employment", "editUser.dayRate", "editUser.lineManagers", "editUser.activeAction", "editUser.delete")) {
                rule.onNodeWithTag(tag).assertDoesNotExist()
            }
            rule.onNodeWithTag("editUser.save").assertDoesNotExist()
        }
    }

    /** 1.189.0 (7c): their pay here is not this viewer's to see. The rest of the page is there to change, without rate, history and type. */
    @Test fun refusedPayOfAnotherCompanysPersonLeavesTheRestToEdit() {
        val refused = ui(loaded().let { it.copy(summary = it.summary.copy(pay = ProfilePay.Hidden)) }, hasChanges = true)
        rule.setContent { EditUserContent(PageState.Ready(refused), NoEditUserActions, onCancel = {}) }
        fun scrollTo(tag: String) = rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag(tag))
        listOf("editUser.trade", "editUser.lineManagers").forEach(::scrollTo)
        for (tag in listOf("editUser.detail.employment", "editUser.dayRate.field", "editUser.dayRate", "editUser.payNotLoaded")) {
            assertThrows(tag, AssertionError::class.java) { scrollTo(tag) }
        }
    }

    /** 1.187.0: somebody else's email that is another company's to change is to read, with the rulebook's words under it, whole and readable. */
    @Test fun whoseEmailItIsToChangeIsSaidUnderIt() {
        val words = "Change this in Olly's own company."
        rule.showUnderEachCondition(content = { EditUserContent(PageState.Ready(ui(loaded().copy(emailElsewhereMessage = words))), NoEditUserActions, onCancel = {}) }) { condition ->
            rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.emailElsewhere"))
            rule.onNodeWithTag("editUser.emailElsewhere").assertTextEquals(words).assertTextNotCut()
            rule.onNodeWithTag("editUser.detail.email").assertExists()
            rule.onNodeWithTag("editUser.email").assertDoesNotExist()
            if (condition.dark) rule.textOf("editUser.emailElsewhere").assertStandsOutInDark()
        }
    }

    /** A viewer who may not read whether the person is active here is not told either way. */
    @Test fun whetherSomebodyIsActiveHereIsLeftOutWhereItIsNotKnown() {
        var shown by mutableStateOf(loaded(canEdit = false).copy(sensitive = SensitiveFields.OtherCompanys))
        rule.setContent { EditUserContent(PageState.Ready(ui(shown)), NoEditUserActions, onCancel = {}) }
        rule.onNodeWithText("Active").assertIsDisplayed()
        shown = shown.copy(activeKnown = false)
        rule.waitForIdle()
        rule.onNodeWithTag("editUser.chips").assertIsDisplayed()
        rule.onNodeWithText("Verified").assertIsDisplayed()
        rule.onNodeWithText("Active").assertDoesNotExist()
        rule.onNodeWithText("Inactive").assertDoesNotExist()
    }

    /** RULEBOOK §8 `privatePay`: pay that could not be read is said, with Retry, never shown as "no rate" to type over. */
    @Test fun payThatCouldNotBeReadSaysSoWithRetryAndNoRateField() {
        var asked = 0
        val unread = loaded().let { it.copy(summary = it.summary.copy(pay = ProfilePay.NotLoaded)) }
        rule.showUnderEachCondition(content = {
            EditUserContent(PageState.Ready(ui(unread)), NoEditUserActions, onCancel = {}, refresh = PageRefresh(refreshing = false) { asked++ })
        }) { condition ->
            rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.payNotLoaded"))
            rule.textOf("editUser.payNotLoaded.text").assertTextNotCut()
            if (condition.dark) rule.textOf("editUser.payNotLoaded.text").assertStandsOutInDark()
            rule.onNodeWithTag("editUser.detail.employment").assertDoesNotExist()
            val before = asked
            rule.onNodeWithTag("editUser.payNotLoaded.retry").assertUsable().performClick()
            assertEquals(before + 1, asked)
            rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.trade"))
            rule.onNodeWithTag("editUser.dayRate").assertDoesNotExist()
        }
    }

    /** iOS Edit user's "Delete user" row and its "Delete user?" alert (parity A56). */
    @Test fun deleteUserAsksFirstAndPassesTheAnswer() {
        val actions = Recorder()
        rule.setContent { EditUserContent(PageState.Ready(ui(loaded(canDelete = true))), actions, onCancel = {}) }
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.delete"))
        rule.onNodeWithTag("editUser.delete").assertUsable().performClick()
        assertEquals(listOf("askDelete"), actions.calls)
    }

    @Test fun theDeleteRowIsHiddenWhenTheRulebookRefuses() {
        rule.setContent { EditUserContent(PageState.Ready(ui(loaded(canDelete = false))), NoEditUserActions, onCancel = {}) }
        rule.onNodeWithTag("editUser.delete").assertDoesNotExist()
    }

    @Test fun theDeleteRowIsGreyedOutOffline() {
        rule.setContent { EditUserContent(PageState.Ready(ui(loaded(canDelete = true), online = false)), NoEditUserActions, onCancel = {}) }
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.delete"))
        rule.onNodeWithTag("editUser.delete").assertIsNotEnabled()
    }

    @Test fun theDeleteDialogUsesTheRulebooksWords() {
        val actions = Recorder()
        rule.setContent { EditUserContent(PageState.Ready(ui(loaded(canDelete = true), confirmDelete = true)), actions, onCancel = {}) }
        rule.onNodeWithText("Delete user?").assertUsable()
        rule.onNodeWithText(question.message).assertUsable()
        rule.onNodeWithTag("editUser.deleteCancel").assertUsable()
        rule.onNodeWithTag("editUser.deleteConfirm").assertUsable().performClick()
        assertEquals(listOf("confirmDelete"), actions.calls)
    }

    /** The rulebook gave no words: that is said with Try again, and there is no Delete. */
    @Test fun withoutTheRulebooksQuestionThereIsTryAgainAndNoDelete() {
        val pressed = mutableListOf<String>()
        val actions = object : EditUserActions by NoEditUserActions {
            override fun askDelete() { pressed += "again" }
            override fun cancelDelete() { pressed += "cancel" }
        }
        rule.showUnderEachCondition(content = {
            EditUserContent(PageState.Ready(ui(loaded(canDelete = true), confirmDelete = true, question = null)), actions, onCancel = {})
        }) { _ ->
            rule.onNodeWithTag("editUser.deleteQuestion.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again").assertTextNotCut()
            rule.onNodeWithTag("editUser.deleteQuestion.retry").assertUsable().performClick()
            rule.onNodeWithTag("editUser.deleteCancel").assertUsable().performClick()
            rule.onNodeWithTag("editUser.deleteConfirm").assertDoesNotExist()
        }
        assertEquals(List(PhoneCondition.entries.size) { listOf("again", "cancel") }.flatten(), pressed)
    }

    @Test fun theDeletedAlertClosesOnItsOk() {
        var shown = 0
        rule.setContent { ManageUsersDeleteNotice("The former person record was skipped.") { shown++ } }
        rule.onNodeWithTag("manageUsers.deleteNotice").assertUsable()
        rule.onNodeWithTag("manageUsers.deleteNoticeOk").assertUsable().performClick()
        assertEquals(1, shown)
    }

    /** A page that saves, with canned answers, for the tests that go through [EditUserController]. */
    private val editing = object : UserEditing {
        override val connection = MutableStateFlow(true)
        override suspend fun save(session: Session, edit: UserEdit): UserEditSave = UserEditSave.Saved()
        override suspend fun changeType(session: Session, loaded: EditUserState.Ready, kind: String, screen: Map<String, Boolean>): UserEditSave = UserEditSave.Saved()
    }
    private val rules = object : EditUserRules {
        override suspend fun lineManagerLabel(person: JsonObject, roster: List<JsonObject>): String? = "Mia Manager"
        override suspend fun lineManagerRequired(person: JsonObject, roster: List<JsonObject>): Answered<String>? = Answered(null)
        override suspend fun typeRows(kind: String, stored: JsonObject, isSelf: Boolean): List<PermissionToggleRow>? = null
        override suspend fun lineManagerFields(ids: List<String>, none: Boolean, writerUserId: String): JsonObject? = null
        override suspend fun tradeLabel(preset: String, custom: String): String? = preset
        override suspend fun tradeNeedsWords(preset: String): Boolean? = false
        override suspend fun rowNotUpdated(person: JsonObject, reason: String?): String? = null
        override suspend fun deleteQuestion(session: Session, loaded: EditUserState.Ready): DeleteUserQuestion? = question
    }

    /** Known issue #1431: your own email is a box too. Save has the new address confirmed, says where the link went, and OK closes the page. */
    @Test fun yourOwnEmailIsTypedAndTheLinkIsSaidToBeSent() {
        val asked = mutableListOf<String>()
        val you = Session("o1", null, "org1", "Test Org", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
        val controller = EditUserController(
            MainScope(), you, editing, rules, MutableStateFlow<EditUserState>(loaded().copy(isSelf = true, canChangeOwnEmail = true)),
            ownEmail = OwnEmailAsking { _, _, typed ->
                asked += typed
                OwnEmailRequest.Sent("We sent a link to $typed.")
            },
        )
        rule.setContentWithoutKeyboard {
            val ui by controller.ui.collectAsStateWithLifecycle()
            EditUserContent(ui, controller, onCancel = {})
        }
        rule.waitUntil(5_000) { controller.ui.value is PageState.Ready }
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.detail.email"))
        rule.onNodeWithTag("editUser.email").assertTextContains("o1@x.test").performTextReplacement("olly@x.test")
        rule.waitUntil(5_000) { rule.runOnIdle { (controller.ui.value as PageState.Ready).value.canSave } }
        rule.onNodeWithTag("editUser.save").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("editUser.emailSent").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("editUser.emailSent").assertTextEquals("We sent a link to olly@x.test.").assertIsDisplayed()
        assertEquals(listOf("olly@x.test"), asked)
        assertFalse(controller.closed.value)
        rule.onNodeWithTag("editUser.emailSent.ok").performClick()
        rule.waitForIdle()
        assertTrue(controller.closed.value)
    }

    /** Known issue #1747: the first page's save is still on its way, so this one says "Saving…" and takes nothing; then Change user type is there again. */
    @Test fun aPageOpenedAgainSaysSavingUntilTheFirstSaveIsOver() {
        val over = CompletableDeferred<Unit>()
        val turn = SendTurn(MainScope())
        rule.runOnIdle { turn.begin(MainScope(), null).runs(turn.launch { over.await() }) }
        val admin = Session("a1", null, "org1", "Test Org", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
        val controller = EditUserController(MainScope(), admin, editing, rules, MutableStateFlow<EditUserState>(loaded()), sends = turn)
        rule.setContent {
            val ui by controller.ui.collectAsStateWithLifecycle()
            EditUserContent(ui, controller, onCancel = {})
        }
        rule.waitUntil(5_000) { controller.ui.value is PageState.Ready }
        rule.onNodeWithText("Saving…").assertExists()
        rule.onNodeWithTag("editUser.save").assertIsNotEnabled()
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.changeUserType"))
        rule.onNodeWithTag("editUser.changeUserType").assertIsNotEnabled()
        rule.runOnIdle { over.complete(Unit) }
        rule.waitUntil(5_000) { rule.runOnIdle { !(controller.ui.value as PageState.Ready).value.saving } }
        rule.onNodeWithText("Saving…").assertDoesNotExist()
        rule.onNodeWithTag("editUser.changeUserType").assertIsEnabled()
    }

    /**
     * Edit user opened from Warnings, and a delete that stopped half way: the page closes, and what was left behind is told over
     * Warnings, which has no alert of its own for it.
     */
    @Test fun aDeletesNoticeIsToldOverThePageEditUserWasOpenedFrom() {
        val left = "Olly Operative was deleted, but removing their future bookings failed: no signal. Check the schedule."
        val admin = Session("a1", null, "org1", "Test Org", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
        val deleting = object : UserDeleting {
            override suspend fun delete(session: Session, loaded: EditUserState.Ready, stillShown: suspend () -> Boolean): UserDeleteResult = UserDeleteResult.Deleted(left, complete = false)
        }
        val notices = UserDeleteNotices()
        val told = UserDeleteNoticesViewModel(notices)
        val controller = EditUserController(MainScope(), admin, editing, rules, MutableStateFlow<EditUserState>(loaded(canDelete = true)), deleting, notices)
        rule.setContent {
            PageHost(
                selectTab = {},
                tabs = {
                    val nav = LocalNavigator.current
                    TextButton(onClick = { nav.open(Routes.WARNINGS) }, modifier = Modifier.testTag("tab")) { Text("Home") }
                },
                page = { page ->
                    val nav = LocalNavigator.current
                    if (page.route == Routes.WARNINGS) {
                        TextButton(onClick = { nav.open(Routes.EDIT_USER, "id" to "o1") }, modifier = Modifier.testTag("warnings")) { Text("Open operative") }
                    } else {
                        val ui by controller.ui.collectAsStateWithLifecycle()
                        val closed by controller.closed.collectAsStateWithLifecycle()
                        LaunchedEffect(closed) { if (closed) nav.back() }
                        EditUserContent(ui, controller, onCancel = nav::back)
                    }
                },
                always = { UserDeleteNoticeHost(admin, told) },
            )
        }
        rule.onNodeWithTag("tab").performClick()
        rule.onNodeWithTag("warnings").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("editUser.page").fetchSemanticsNodes().isNotEmpty() && controller.ui.value is PageState.Ready }
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.delete"))
        rule.onNodeWithTag("editUser.delete").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("editUser.deleteConfirm").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("editUser.deleteConfirm").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("manageUsers.deleteNotice").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("manageUsers.deleteNotice").assertTextEquals(left).assertIsDisplayed()
        rule.onNodeWithTag("editUser.page").assertDoesNotExist()
        rule.onNodeWithTag("manageUsers.deleteNoticeOk").performClick()
        rule.onNodeWithTag("manageUsers.deleteNotice").assertDoesNotExist()
        rule.onNodeWithTag("warnings").assertIsDisplayed()
    }

    private val appAccess = GhostUpgradeWords("Give app access", "Send this person an invitation. They stay bookable as they are until they accept.")

    /** iOS `actionsChromeSection`: Send password reset and Annual leave report; `giveAppAccessSheet`. */
    @Test fun theAccountActionsAreHandedOn() {
        val calls = mutableListOf<String>()
        val account = object : AccountActions {
            override fun sendPasswordReset() { calls += "reset" }
            override fun openAppAccess() { calls += "access" }
            override fun sendSetupEmailAgain() { calls += "again" }
        }
        val shown = AccountActionsUi(
            passwordReset = true, appAccess = appAccess, leaveReport = true, note = "App access was given, but the set-up email was not sent: 500. Use Resend on their profile.",
            unsent = UnsentInvite("org1", "gus@x.test", "i1", "a1"),
        )
        rule.setContent { EditUserContent(PageState.Ready(ui()), NoEditUserActions, onCancel = {}, account = shown, accountActions = account, onLeaveReport = { calls += "report" }) }
        listOf("passwordReset", "leaveReport", "giveAppAccess", "sendEmailAgain").forEach { row ->
            rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.$row"))
            rule.onNodeWithTag("editUser.$row").assertUsable().performClick()
        }
        assertEquals(listOf("reset", "report", "access", "again"), calls)
        rule.onNodeWithTag("editUser.accountNote").assertTextNotCut()
    }

    /** A set-up email that failed once the page was left: the alert over any page says whose invitation. */
    @Test fun aLateInvitationAlertNamesThePerson() {
        val why = "App access was given, but the set-up email was not sent: 500. Use Resend on their profile."
        val failed = LateInvitations.Failed(1, "a1", "org1", "Gus Ghost", why, UnsentInvite("org1", "gus@x.test", "i1", "a1"))
        val pressed = mutableListOf<String>()
        rule.showUnderEachCondition(content = { LateInvitationAlert(failed, online = true, onSendAgain = { pressed += "again" }, onOk = { pressed += "ok" }) }) { _ ->
            rule.onNodeWithTag("lateInvitation.title").assertTextEquals("Invitation: Gus Ghost").assertTextNotCut()
            rule.onNodeWithTag("lateInvitation.message").assertTextEquals(why).assertTextNotCut()
            rule.textOf("lateInvitation.sendAgain").assertTextEquals("Send the email again").assertTextNotCut()
            pressed.clear()
            rule.onNodeWithTag("lateInvitation.sendAgain").assertUsable().performClick()
            rule.onNodeWithTag("lateInvitation.ok").assertUsable().performClick()
            rule.runOnIdle { assertEquals(listOf("again", "ok"), pressed) }
        }
    }

    /** "Send the email again" is there only while there is an email to send, and greyed out offline and on its way; OK never is. */
    @Test fun aLateInvitationIsSentAgainOnlyWhileItCanBe() {
        val unsent = LateInvitations.Failed(1, "a1", "org1", "Gus Ghost", "WHY", UnsentInvite("org1", "gus@x.test", "i1", "a1"))
        var failed by mutableStateOf(unsent)
        var online by mutableStateOf(false)
        rule.setContent { LateInvitationAlert(failed, online, onSendAgain = {}, onOk = {}) }
        rule.onNodeWithTag("lateInvitation.sendAgain").assertIsNotEnabled()
        rule.runOnIdle { online = true; failed = unsent.copy(sending = true) }
        rule.onNodeWithTag("lateInvitation.sendAgain").assertIsNotEnabled()
        rule.textOf("lateInvitation.sendAgain").assertTextEquals("Sending…")
        rule.onNodeWithTag("lateInvitation.ok").assertIsEnabled()
        rule.runOnIdle { failed = unsent.copy(unsent = null) }
        rule.onNodeWithTag("lateInvitation.sendAgain").assertDoesNotExist()
        rule.onNodeWithTag("lateInvitation.ok").assertIsEnabled()
        // Manage users' password reset: its own title, as whoever gets one has no invitation.
        rule.runOnIdle { failed = unsent.copy(unsent = null, passwordReset = true) }
        rule.onNodeWithTag("lateInvitation.title").assertTextEquals("Email: Gus Ghost")
    }

    @Test fun theAccountActionsAreGreyedOutOfflineButTheReportOpens() {
        rule.setContent { EditUserContent(PageState.Ready(ui()), NoEditUserActions, onCancel = {}, account = AccountActionsUi(passwordReset = true, leaveReport = true, online = false)) }
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.passwordReset"))
        rule.onNodeWithTag("editUser.passwordReset").assertIsNotEnabled()
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.leaveReport"))
        rule.onNodeWithTag("editUser.leaveReport").assertUsable()
        rule.onNodeWithTag("editUser.giveAppAccess").assertDoesNotExist()
    }

    @Test fun giveAppAccessAsksForTheEmail() {
        val calls = mutableListOf<String>()
        var typed by mutableStateOf("")
        val account = object : AccountActions {
            // Kept as the real page keeps it: a box that forgets what was typed is told "" again by the keyboard.
            override fun typeAppAccessEmail(email: String) { calls += email; typed = email }
            override fun giveAppAccess() { calls += "send" }
            override fun closeAppAccess() { calls += "close" }
        }
        rule.setContentWithoutKeyboard {
            val shown = AccountActionsUi(appAccess = appAccess, form = AppAccessForm(typed, "Enter an email address."))
            EditUserContent(PageState.Ready(ui()), NoEditUserActions, onCancel = {}, account = shown, accountActions = account)
        }
        rule.onNodeWithTag("editUser.giveAppAccess.email").performTextInput("gus@x.test")
        rule.onNodeWithTag("editUser.giveAppAccess.error").assertTextEquals("Enter an email address.")
        rule.onNodeWithTag("editUser.giveAppAccess.send").assertUsable().performClick()
        rule.onNodeWithTag("editUser.giveAppAccess.cancel").assertUsable().performClick()
        assertEquals(listOf("gus@x.test", "send", "close"), calls)
    }

    /** While the invitation is being sent only Send waits: Cancel still closes the box, as the iPhone's. */
    @Test fun cancelIsFreeWhileTheInvitationIsBeingSent() {
        var closed = 0
        val account = object : AccountActions {
            override fun closeAppAccess() { closed++ }
        }
        rule.setContent {
            val shown = AccountActionsUi(appAccess = appAccess, busy = true, form = AppAccessForm("gus@x.test"))
            EditUserContent(PageState.Ready(ui()), NoEditUserActions, onCancel = {}, account = shown, accountActions = account)
        }
        rule.onNodeWithTag("editUser.giveAppAccess.send").assertIsNotEnabled()
        rule.onNodeWithTag("editUser.giveAppAccess.cancel").performClick()
        assertEquals(1, closed)
    }

    /** Launch checklist 6.7 for the account actions and the app access box. */
    @Test fun theAccountActionsStayUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val shown = AccountActionsUi(passwordReset = true, appAccess = appAccess, leaveReport = true, note = "Password reset email sent to o1@x.test.")
        rule.showUnderEachCondition(content = {
            EditUserContent(PageState.Ready(ui()), NoEditUserActions, onCancel = {}, account = shown)
        }) { condition ->
            listOf("passwordReset", "leaveReport", "giveAppAccess").forEach { row ->
                rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.$row"))
                rule.onNodeWithTag("editUser.$row").assertUsable()
                if (condition.dark) rule.textOf("editUser.$row").assertStandsOutInDark()
            }
            rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.accountNote"))
            rule.onNodeWithTag("editUser.accountNote").assertTextNotCut()
        }
    }

    /** iOS "Resend sign-up email (verification code)" and, for an administrator, "Resend verification email" (parity A56). */
    @Test fun theSignUpEmailRowIsWholeAndSends() {
        var row by mutableStateOf(SignUpEmailRow.SIGN_UP)
        var sent = 0
        val account = object : AccountActions { override fun resendSignUpEmail() { sent++ } }
        rule.showUnderEachCondition(content = {
            EditUserContent(PageState.Ready(ui()), NoEditUserActions, onCancel = {}, account = AccountActionsUi(signUpEmail = row), accountActions = account)
        }) { condition ->
            rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.resendSignUp"))
            rule.onNodeWithTag("editUser.resendSignUp").assertUsable().performClick()
            rule.assertTextsNotCut("editUser.resendSignUp")
            if (condition.dark) rule.textOf("editUser.resendSignUp").assertStandsOutInDark()
        }
        assertEquals(PhoneCondition.entries.size, sent)
        rule.onNodeWithText("Resend sign-up email (verification code)").assertExists()
        rule.runOnIdle { row = SignUpEmailRow.VERIFICATION }
        rule.onNodeWithText("Resend verification email").assertExists()
    }

    @Test fun theAppAccessBoxStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            EditUserContent(PageState.Ready(ui()), NoEditUserActions, onCancel = {}, account = AccountActionsUi(appAccess = appAccess, form = AppAccessForm("gus@x.test")))
        }) { _ ->
            rule.onNodeWithTag("editUser.giveAppAccess.send").assertUsable()
            rule.onNodeWithTag("editUser.giveAppAccess.cancel").assertUsable()
        }
    }

    private val successors = SuperAdminChange(
        listOf(SuperAdminSuccessor("b1", "Bea Boss", "bea@x.test"), SuperAdminSuccessor("c1", "", "cal@x.test")), "You need another administrator first.",
        subtitle = "The rulebook's line.",
    )

    /** `superAdminChangeQuestion` of Bea, which the page's data puts on each person ([SuperAdminSuccessor.question]). */
    private val beasQuestion = SuperAdminQuestion(
        "Change Super Admin?", "Bea Boss will become the Super Admin. You will stay an administrator. Other permission toggles stay as they are.", "Cancel", "Change Super Admin",
    )

    /** iOS "Change Super Admin": the row, the list (name, then email), "Change Super Admin?". */
    @Test fun changeSuperAdminPicksAPersonThenAsks() {
        val calls = mutableListOf<String>()
        var shown by mutableStateOf(AccountActionsUi(superAdmin = successors))
        val account = object : AccountActions {
            override fun openSuperAdminPicker() { shown = shown.copy(pickingSuperAdmin = true) }
            override fun pickSuperAdmin(successor: SuperAdminSuccessor) { shown = shown.copy(pickingSuperAdmin = false, nextSuperAdmin = successor.copy(question = beasQuestion)) }
            override fun changeSuperAdmin() { calls += shown.nextSuperAdmin!!.id }
            override fun cancelSuperAdminChange() { calls += "cancel" }
        }
        rule.setContent { EditUserContent(PageState.Ready(ui()), NoEditUserActions, onCancel = {}, account = shown, accountActions = account) }
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.changeSuperAdminRow"))
        rule.onNodeWithTag("editUser.changeSuperAdminRow").assertTextEquals("Change Super Admin", "The rulebook's line.").assertUsable().performClick()
        rule.onNodeWithTag("editUser.superAdminPicker.person.c1").assertTextEquals("cal@x.test")
        rule.onNodeWithTag("editUser.superAdminPicker.person.b1").assertTextEquals("Bea Boss", "bea@x.test").assertUsable().performClick()
        rule.onNodeWithTag("editUser.superAdminPicker.page").assertDoesNotExist()
        rule.onNodeWithTag("editUser.changeSuperAdmin.message").assertTextEquals("Bea Boss will become the Super Admin. You will stay an administrator. Other permission toggles stay as they are.")
        rule.onNodeWithText("Change Super Admin?").assertExists()
        rule.onNodeWithTag("editUser.changeSuperAdmin").assertTextEquals("Change Super Admin").assertUsable().performClick()
        rule.onNodeWithTag("editUser.changeSuperAdmin.cancel").assertTextEquals("Cancel").assertUsable().performClick()
        assertEquals(listOf("b1", "cancel"), calls)
    }

    @Test fun changeSuperAdminIsHiddenGreyedOutOfflineAndSaysWhenNobodyCanTakeOver() {
        var shown by mutableStateOf(AccountActionsUi(passwordReset = true))
        rule.setContent { EditUserContent(PageState.Ready(ui()), NoEditUserActions, onCancel = {}, account = shown) }
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.passwordReset"))
        rule.onNodeWithTag("editUser.changeSuperAdminRow").assertDoesNotExist()
        shown = AccountActionsUi(superAdmin = successors, online = false)
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.changeSuperAdminRow"))
        rule.onNodeWithTag("editUser.changeSuperAdminRow").assertIsNotEnabled()
        shown = AccountActionsUi(superAdmin = successors.copy(successors = emptyList()), pickingSuperAdmin = true)
        rule.onNodeWithTag("editUser.superAdminPicker.empty").assertTextEquals("You need another administrator first.")
    }

    @Test fun changeSuperAdminStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val listed = "editUser.superAdminPicker.person.b1"
        rule.showUnderEachCondition(content = {
            EditUserContent(PageState.Ready(ui()), NoEditUserActions, onCancel = {}, account = AccountActionsUi(superAdmin = successors, pickingSuperAdmin = true))
        }) { condition ->
            rule.onNodeWithTag(listed).assertUsable()
            rule.textOf(listed).assertTextNotCut()
            if (condition.dark) rule.textOf(listed).assertStandsOutInDark()
        }
    }

    @Test fun theSuperAdminQuestionStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            EditUserContent(PageState.Ready(ui()), NoEditUserActions, onCancel = {}, account = AccountActionsUi(superAdmin = successors, nextSuperAdmin = successors.successors.first().copy(question = beasQuestion)))
        }) { _ ->
            rule.onNodeWithTag("editUser.changeSuperAdmin").assertUsable()
            rule.onNodeWithTag("editUser.changeSuperAdmin.cancel").assertUsable()
        }
    }

    /** Launch checklist 6.7 for the delete row and alert. */
    @Test fun deleteUserStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            EditUserContent(PageState.Ready(ui(loaded(canDelete = true))), NoEditUserActions, onCancel = {})
        }) { condition ->
            rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.delete"))
            rule.onNodeWithTag("editUser.delete").assertUsable()
            if (condition.dark) rule.textOf("editUser.delete").assertStandsOutInDark()
        }
    }

    /** Launch checklist 6.7 for the "Delete user?" alert. */
    @Test fun theDeleteDialogStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            EditUserContent(PageState.Ready(ui(loaded(canDelete = true), confirmDelete = true)), NoEditUserActions, onCancel = {})
        }) { _ ->
            rule.onNodeWithTag("editUser.deleteMessage").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("editUser.deleteConfirm").assertUsable()
            rule.onNodeWithTag("editUser.deleteCancel").assertUsable()
        }
    }

    /** Known issue #792: the line managers' names, and the user type sheet's rows, have a Try again. */
    @Test fun answersThatDidNotComeHaveATryAgain() {
        var asks = 0
        var shown by mutableStateOf(ui().copy(lineManagerLabel = null))
        rule.setContent { CompositionLocalProvider(LocalAskAgain provides { asks++ }) { EditUserContent(PageState.Ready(shown), Recorder(), onCancel = {}) } }
        rule.onNodeWithTag("editUser.page").performScrollToNode(hasTestTag("editUser.lineManagers.retry"))
        rule.onNodeWithTag("editUser.lineManagers.retry").performClick()
        assertEquals(1, asks)
        shown = ui().copy(typeSheet = TypeSheet(storedKind = TypeSheet.OPERATIVE, kind = TypeSheet.OPERATIVE, rows = null))
        rule.onNodeWithTag("changeUserType.page").performScrollToNode(hasTestTag("changeUserType.retry"))
        rule.onNodeWithTag("changeUserType.retry").performClick()
        assertEquals(2, asks)
    }

    private companion object {
        /** A long reason a save is refused with (each name makes it longer): `LINE_MANAGER_REPORTS_BLOCK_MESSAGE` and the people's names, as `UserEditor.blockMessage` puts them. */
        const val LONGEST_REASON = "This user is the line manager for the users below. Give each of them another line manager first, then try again." +
            "\n\n• Olly Operative\n• Alexandra Featherstone\n• Pat Pending"
    }
}
