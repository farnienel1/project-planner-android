package us.projectplanner.android.ui.applock

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import us.projectplanner.android.R
import us.projectplanner.android.data.AppAccessGiving
import us.projectplanner.android.data.AppAccessResult
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SessionRepository.SwitchCheck
import us.projectplanner.android.data.ToolboxRemindOutcome
import us.projectplanner.android.data.ToolboxSignOutcome
import us.projectplanner.android.data.UnsentInvite
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.RefusedReplay
import us.projectplanner.android.ui.booking.BookingEditNotice
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.clients.ClientAlert
import us.projectplanner.android.ui.clients.ClientAlertDialog
import us.projectplanner.android.ui.clients.JobTypeNotAdded
import us.projectplanner.android.ui.clients.JobTypeNotAddedDialog
import us.projectplanner.android.ui.clients.JobTypeProblem
import us.projectplanner.android.ui.deadlines.DeadlineAlert
import us.projectplanner.android.ui.deadlines.DeadlineAlertDialog
import us.projectplanner.android.ui.leave.BookDone
import us.projectplanner.android.ui.leave.BookDoneAlert
import us.projectplanner.android.ui.leave.LeaveDecisionAlert
import us.projectplanner.android.ui.leave.LeaveDecisionAlertDialog
import us.projectplanner.android.ui.materials.CatalogueAlert
import us.projectplanner.android.ui.materials.CatalogueAlertDialog
import us.projectplanner.android.ui.materials.MaterialLineAlert
import us.projectplanner.android.ui.materials.MaterialLineAlertDialog
import us.projectplanner.android.ui.materials.WholesalerAlert
import us.projectplanner.android.ui.materials.WholesalerAlertDialog
import us.projectplanner.android.ui.offline.OfflineFrame
import us.projectplanner.android.ui.offline.OfflineSyncUi
import us.projectplanner.android.ui.pay.EntryFormGone
import us.projectplanner.android.ui.pay.EntryFormWaiting
import us.projectplanner.android.ui.pay.OwnDocumentActions
import us.projectplanner.android.ui.pay.OwnDocumentDialogs
import us.projectplanner.android.ui.pay.OwnDocumentUi
import us.projectplanner.android.ui.pay.OwnDocumentWords
import us.projectplanner.android.ui.people.LateInvitationAlertHost
import us.projectplanner.android.ui.people.LateInvitations
import us.projectplanner.android.ui.people.LateInvitationsViewModel
import us.projectplanner.android.ui.people.ManageUsersDeleteNotice
import us.projectplanner.android.ui.people.ResourceAccountActionWords
import us.projectplanner.android.ui.people.UserDeleteNoticeHost
import us.projectplanner.android.ui.people.UserDeleteNotices
import us.projectplanner.android.ui.people.UserDeleteNoticesViewModel
import us.projectplanner.android.ui.profile.PhotoAlert
import us.projectplanner.android.ui.profile.ProfilePhotoDialogs
import us.projectplanner.android.ui.profile.ProfilePhotoUi
import us.projectplanner.android.ui.push.NoticeCompanyNotOpenedAlert
import us.projectplanner.android.ui.push.NoticeCompanyOpeningCover
import us.projectplanner.android.ui.qualifications.LibraryEntryNotSaved
import us.projectplanner.android.ui.qualifications.LibraryEntryProblem
import us.projectplanner.android.ui.site.MissingPhotosQuestion
import us.projectplanner.android.ui.site.RemindOutcomeAlert
import us.projectplanner.android.ui.site.SignOutcomeAlert
import us.projectplanner.android.ui.subcontractors.FirmNotSaved
import us.projectplanner.android.ui.subcontractors.FirmNotSavedDialog
import us.projectplanner.android.ui.tasks.TaskAlert
import us.projectplanner.android.ui.tasks.TaskAlertDialog

/**
 * Review of #62: a dialog that opens by itself while the app lock (or its privacy cover) is up must not be added above
 * the lock's window. It waits, and shows once the app is unlocked.
 */
@RunWith(AndroidJUnit4::class)
class AppLockDeferralTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val covering = mutableStateOf(true)

    private fun unlock() {
        rule.runOnIdle { covering.value = false }
        rule.waitForIdle()
    }

    @Test fun theMainWindowIsCoveredWhileLocked() {
        var taps = 0
        rule.setContent {
            AppLockMainWindowCover(covering.value) {
                Button(onClick = { taps++ }, modifier = Modifier.fillMaxSize().testTag("under.button")) { Text("Bookings") }
            }
        }
        // Covered: the page-coloured sheet is there, the content is hidden from the tree, and a tap does not reach it.
        rule.onNodeWithTag("appLock.mainWindowCover").assertIsDisplayed().performClick()
        rule.onNodeWithTag("under.button").assertDoesNotExist()
        rule.onNodeWithText("Bookings").assertDoesNotExist()
        assertEquals(0, taps)
        unlock()
        rule.onNodeWithTag("appLock.mainWindowCover").assertDoesNotExist()
        rule.onNodeWithTag("under.button").assertIsDisplayed().performClick()
        assertEquals(1, taps)
    }

    @Test fun aRefusedReplayAlertWaitsForTheUnlock() {
        val entry = OutboxEntry("a", "profile.own_fields", "partialUpdate", "o", "u", "users/u", JsonObject(emptyMap()), 0L)
        val ui = OfflineSyncUi(refused = listOf(RefusedReplay(entry, "This was deleted on another device.", 0L)))
        rule.setContent {
            CompositionLocalProvider(LocalAppLockCovering provides covering.value) {
                OfflineFrame(ui = ui, pendingSyncLabel = null, onRetryNow = {}, onRetry = {}, onDiscard = {}, onAcknowledge = {}) {}
            }
        }
        rule.onNodeWithText("This was deleted on another device.").assertDoesNotExist()
        unlock()
        rule.onNodeWithText("This was deleted on another device.").assertIsDisplayed()
        rule.onNodeWithTag("offlineBanner.refusedOK").assertIsDisplayed()
    }

    @Test fun aBookingAnswerAlertWaitsForTheUnlock() {
        val notice = BookingEditRouting.Notice(1, BookingEditRouting.Outcome.DeletedWithWarning("Inside a signed timesheet."))
        rule.setContent {
            CompositionLocalProvider(LocalAppLockCovering provides covering.value) {
                BookingEditNotice(notice, onShownId = {}, tag = "notice")
            }
        }
        rule.onNodeWithText("Inside a signed timesheet.").assertDoesNotExist()
        unlock()
        rule.onNodeWithText("Inside a signed timesheet.").assertIsDisplayed()
    }

    /** A refused edit: whose booking, which day and why; OK closes it. */
    @Test fun aBookingThatWasNotSavedSaysWhy() {
        var shown: Long? = null
        val outcome = BookingEditRouting.Outcome.NotSaved("Sam Lee, Wed 9 Dec", BookingEditRouting.Outcome.Message(BookingEditRouting.MessageKind.TEXT, "Refused by the server."))
        rule.setContent {
            CompositionLocalProvider(LocalAppLockCovering provides covering.value) {
                BookingEditNotice(BookingEditRouting.Notice(1, outcome), onShownId = { shown = it }, tag = "notice")
            }
        }
        rule.onNodeWithText("Booking not saved").assertDoesNotExist()
        unlock()
        rule.onNodeWithText("Booking not saved").assertIsDisplayed()
        rule.onNodeWithText("Sam Lee, Wed 9 Dec\nRefused by the server.").assertIsDisplayed()
        rule.onNodeWithTag("noticeOK").performClick()
        assertEquals(1L, shown)
    }

    /** An invitation that failed once Edit user was left: not told while locked, nor lost by it; OK then closes it. */
    @Test fun aLateInvitationAlertWaitsForTheUnlock() {
        val session = Session("a1", null, "org1", "Test Org", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
        val giving = object : AppAccessGiving {
            override suspend fun giveAppAccess(session: Session, ghost: JsonObject, email: String, passedOn: () -> Unit) = AppAccessResult.Offline
            override suspend fun resendSetupEmail(invite: UnsentInvite): String? = null
        }
        val late = LateInvitations().apply { failed(session, "Gus Ghost", "EMAIL IN USE", null) }
        val viewModel = LateInvitationsViewModel(late, giving, MutableStateFlow(true), ResourceAccountActionWords(rule.activity.resources))
        rule.setContent {
            CompositionLocalProvider(LocalAppLockCovering provides covering.value) { LateInvitationAlertHost(session, viewModel) }
        }
        rule.onNodeWithText("EMAIL IN USE").assertDoesNotExist()
        unlock()
        rule.onNodeWithText("EMAIL IN USE").assertIsDisplayed()
        rule.onNodeWithTag("lateInvitation.ok").performClick()
        rule.onNodeWithText("EMAIL IN USE").assertDoesNotExist()
    }

    /** What a delete left behind: not told while locked, nor lost by it, nor to another account that signs in; OK then closes it. */
    @Test fun aDeletesNoticeWaitsForTheUnlock() {
        val deleter = Session("a1", null, "org1", "Test Org", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
        val viewer = mutableStateOf(deleter)
        val viewModel = UserDeleteNoticesViewModel(UserDeleteNotices().apply { post(deleter, "BOOKINGS LEFT") })
        rule.setContent {
            CompositionLocalProvider(LocalAppLockCovering provides covering.value) { UserDeleteNoticeHost(viewer.value, viewModel) }
        }
        rule.onNodeWithText("BOOKINGS LEFT").assertDoesNotExist()
        rule.runOnIdle { viewer.value = deleter.copy(uid = "a2") }
        unlock()
        rule.onNodeWithText("BOOKINGS LEFT").assertDoesNotExist()
        rule.runOnIdle { viewer.value = deleter }
        rule.waitForIdle()
        rule.onNodeWithText("BOOKINGS LEFT").assertIsDisplayed()
        rule.onNodeWithTag("manageUsers.deleteNoticeOk").performClick()
        rule.onNodeWithText("BOOKINGS LEFT").assertDoesNotExist()
    }

    /** Each of the pages' boxes that opens on an answer: not up while locked, nor lost by it. Its words, and the box. */
    private fun answers() = listOf(
        box("DEADLINE") { DeadlineAlertDialog(DeadlineAlert.Late("Second fix", DeadlineAlert.Words("DEADLINE")), {}, {}) },
        box("QUALIFICATION") { LibraryEntryNotSaved(LibraryEntryProblem("First aid", "QUALIFICATION", "NOT SAVED")) {} },
        box("TASK") { TaskAlertDialog(TaskAlert.Failed("TASK", "Order the board"), {}, {}) },
        box("PHOTO") { ProfilePhotoDialogs(ProfilePhotoUi(alert = PhotoAlert.Message("PHOTO")), null, {}, {}, {}, "photo") },
        box("JOB TYPE") { JobTypeNotAddedDialog(JobTypeNotAdded("Rewire", JobTypeProblem.Message("JOB TYPE"))) {} },
        box(rule.activity.getString(R.string.engine_failed)) { EntryFormWaiting({}, {}) },
        box("ENTRY GONE") { EntryFormGone("ENTRY GONE") {} },
        box("CLIENT") { ClientAlertDialog(ClientAlert.NotSaved("CLIENT", "Harbour Homes"), {}, {}) },
        box("CATALOGUE") { CatalogueAlertDialog(CatalogueAlert.SaveFailed("CATALOGUE"), {}, {}) },
        box("MATERIAL") { MaterialLineAlertDialog(MaterialLineAlert.SaveFailed("MATERIAL"), {}, {}) },
        box("WHOLESALER") { WholesalerAlertDialog(WholesalerAlert.SaveFailed("WHOLESALER"), {}, {}) },
        box("FIRM") { FirmNotSavedDialog(FirmNotSaved("FIRM")) {} },
        box("LEAVE BOOKED") { BookDoneAlert(BookDone.Error("LEAVE BOOKED")) {} },
        box("LEAVE DECIDED") { LeaveDecisionAlertDialog(LeaveDecisionAlert.Failed("LEAVE DECIDED"), {}) },
        box("REMINDER") { RemindOutcomeAlert(ToolboxRemindOutcome.Offline("REMINDER")) {} },
        box("SIGNATURE") { SignOutcomeAlert(ToolboxSignOutcome.Offline("SIGNATURE")) {} },
        box("PERSON DELETED") { ManageUsersDeleteNotice("PERSON DELETED") {} },
        box("TIMESHEET MADE") { OwnDocumentDialogs(null, OwnDocumentActions(OwnDocumentWords("", "TIMESHEET MADE", "", ""), OwnDocumentUi(made = File("made.pdf")))) },
        box("PHOTOS MISSING") { MissingPhotosQuestion("PHOTOS MISSING", {}, {}) },
        box(rule.activity.getString(R.string.switch_org_loading_jobs)) { NoticeCompanyOpeningCover() },
        box("COMPANY LOCKED") { NoticeCompanyNotOpenedAlert(SwitchCheck.Refused("COMPANY LOCKED")) {} },
    )

    private fun box(words: String, content: @Composable () -> Unit) = words to content

    @Test fun thePagesAnswersWaitForTheUnlock() {
        val answers = answers()
        val shown = mutableStateOf(0)
        rule.setContent {
            CompositionLocalProvider(LocalAppLockCovering provides covering.value) { answers[shown.value].second() }
        }
        answers.forEachIndexed { index, (words, _) ->
            rule.runOnIdle {
                covering.value = true
                shown.value = index
            }
            rule.waitForIdle()
            rule.onNodeWithText(words).assertDoesNotExist()
            unlock()
            rule.onNodeWithText(words).assertIsDisplayed()
        }
    }

    private val shared = mutableListOf<String>()

    /** A file made while locked (a report, a workbook, a zip): the phone's share sheet opens after the unlock, once. */
    @Test fun aFileMadeWhileLockedIsSharedOnceAfterTheUnlock() {
        val made = mutableStateOf<String?>("report.pdf")
        rule.setContent {
            CompositionLocalProvider(LocalAppLockCovering provides covering.value) {
                ShareOnceUnlocked(made.value) { file ->
                    shared += file
                    made.value = null
                }
            }
        }
        rule.waitForIdle()
        assertEquals(emptyList<String>(), shared)
        unlock()
        assertEquals(listOf("report.pdf"), shared)
        // Locked and unlocked again: nothing more. One made with the app open goes at once.
        rule.runOnIdle { covering.value = true }
        rule.waitForIdle()
        unlock()
        assertEquals(listOf("report.pdf"), shared)
        rule.runOnIdle { made.value = "week.xlsx" }
        rule.waitForIdle()
        assertEquals(listOf("report.pdf", "week.xlsx"), shared)
    }

    /** Locked while the file is still being drawn (an overtime report): nothing opens as it is done, and the unlock starts it again. */
    @Test fun aFileStillBeingDrawnAsTheAppLocksIsSharedAfterTheUnlock() {
        covering.value = false
        val made = mutableStateOf<String?>("overtime.pdf")
        val drawn = CompletableDeferred<Unit>()
        var begun = 0
        rule.setContent {
            CompositionLocalProvider(LocalAppLockCovering provides covering.value) {
                ShareOnceUnlocked(made.value) { file ->
                    begun++
                    drawn.await()
                    shared += file
                    made.value = null
                }
            }
        }
        rule.waitForIdle()
        assertEquals(1, begun)
        rule.runOnIdle { covering.value = true }
        rule.waitForIdle()
        rule.runOnIdle { drawn.complete(Unit) }
        rule.waitForIdle()
        assertEquals(emptyList<String>(), shared)
        unlock()
        assertEquals(listOf("overtime.pdf"), shared)
        assertEquals(2, begun)
    }
}
