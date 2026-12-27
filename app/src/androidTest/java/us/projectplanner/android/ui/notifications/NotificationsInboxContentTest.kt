package us.projectplanner.android.ui.notifications

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assert
import us.projectplanner.android.ui.assertLiftedTile
import us.projectplanner.android.ui.assertNoUnnamedToggles
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.assertIsNamedSwitch
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import us.projectplanner.android.ui.textOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.InboxRow
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.NotificationToggle
import us.projectplanner.android.ui.feedback.FeedbackSettingsActions
import us.projectplanner.android.ui.feedback.FeedbackSettingsUi
import java.time.Instant
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.OnPhone
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.theme.ProjectPlannerTheme
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.offline.WithSignal

@RunWith(AndroidJUnit4::class)
class NotificationsInboxContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val row = InboxRow(
        id = "n1", type = "booked_onto_job", title = "Booked onto a job", message = "You are on Acme Street on Friday",
        detail = null, createdAtMs = Instant.parse("2026-12-08T09:00:00Z").toEpochMilli(), isRead = false, destination = null,
    )

    @Test fun rowsShowAndOpen() {
        val opened = mutableListOf<String>()
        rule.setContent { NotificationsInboxContent(AccountLoad.Ready(listOf(row)), "Europe/London", onBack = {}, onOpen = { opened += it.id }) }
        rule.onNodeWithText("Booked onto a job").assertIsDisplayed()
        rule.onNodeWithTag("notifications.row.n1").performClick()
        assertEquals(listOf("n1"), opened)
    }

    /** Web `NotificationsPopover`: "Mark all read" is there only while a row is unread. */
    @Test fun markAllReadShowsWhileARowIsUnread() {
        var presses = 0
        var rows by mutableStateOf(listOf(row, row.copy(id = "n2", isRead = true)))
        rule.setContent { NotificationsInboxContent(AccountLoad.Ready(rows), "Europe/London", onBack = {}, onMarkAllRead = { presses++ }, onOpen = {}) }
        rule.onNodeWithTag("notifications.markAllRead").assertIsDisplayed().performClick()
        assertEquals(1, presses)
        rule.runOnIdle { rows = rows.map { it.copy(isRead = true) } }
        rule.onNodeWithTag("notifications.row.n1").assertIsDisplayed()
        rule.onNodeWithTag("notifications.markAllRead").assertDoesNotExist()
    }

    /** No answer from the rules: nothing was marked, and the page says so under the button. */
    @Test fun markAllReadSaysWhenTheRulesGaveNoAnswer() {
        var noRules by mutableStateOf(false)
        rule.setContent { NotificationsInboxContent(AccountLoad.Ready(listOf(row)), "Europe/London", onBack = {}, markAllNoRules = noRules, onOpen = {}) }
        rule.onNodeWithTag("notifications.markAllNoRules").assertDoesNotExist()
        rule.runOnIdle { noRules = true }
        rule.onNodeWithTag("notifications.markAllNoRules").assertIsDisplayed()
    }

    /** A long message stops at six lines with "…", and "Show more" (iOS footnote, 13) opens it whole. */
    @Test fun aLongMessageIsCutWithAnEllipsisUntilShowMore() {
        val long = row.copy(message = (1..60).joinToString(" ") { "Bring your harness on day $it." })
        rule.setContent { ProjectPlannerTheme { NotificationsInboxContent(AccountLoad.Ready(listOf(long)), "Europe/London", onBack = {}, onOpen = {}) } }
        val cut = layoutOf(long.message)
        assertEquals(6, cut.lineCount)
        assertTrue("the sixth line ends in an ellipsis", cut.isLineEllipsized(5))
        assertEquals(13.sp, layoutOf("Show more").layoutInput.style.fontSize)
        rule.onNodeWithTag("notificationRow.showLess", useUnmergedTree = true).performClick()
        assertFalse(layoutOf(long.message).let { it.isLineEllipsized(it.lineCount - 1) })
        assertEquals(13.sp, layoutOf("Show less").layoutInput.style.fontSize)
    }

    /** At the largest text far fewer letters fit the six lines than the iPhone's 180: "Show more" is there whenever the words did not fit. */
    @Test fun wordsThatDoNotFitCanBeShownWhole() {
        val words = "You have been taken off Acme Street on Friday and put on Station Road instead, from eight in the morning until half past four with Olu and Max."
        assertTrue(words.length < 180)
        var large by mutableStateOf(false)
        rule.setContent {
            // OnPhone draws its page once: another text size needs a page of its own.
            key(large) {
                OnPhone(if (large) PhoneCondition.LargeTextSmallScreen else PhoneCondition.SmallScreen) {
                    NotificationsInboxContent(AccountLoad.Ready(listOf(row.copy(message = words))), "Europe/London", onBack = {}, onOpen = {})
                }
            }
        }
        rule.onNodeWithTag("notificationRow.showLess", useUnmergedTree = true).assertDoesNotExist()
        assertTrue("it fits at normal text", layoutOf(words).run { !isLineEllipsized(lineCount - 1) })
        rule.runOnIdle { large = true }
        val cut = layoutOf(words)
        assertEquals("the six lines are full at the largest", 6, cut.lineCount)
        assertTrue("and its words do not fit them", cut.isLineEllipsized(5))
        rule.onNodeWithTag("notifications.page").performScrollToNode(hasTestTag("notificationRow.showLess"))
        rule.onNodeWithTag("notificationRow.showLess", useUnmergedTree = true).performClick()
        rule.onNode(hasText(words), useUnmergedTree = true).assertTextNotCut()
        rule.onNodeWithText("Show less", useUnmergedTree = true).assertExists()
    }

    private fun layoutOf(text: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        return layouts.single()
    }

    /**
     * iOS `NotificationsView`: the inline "Notifications" title over the navy band, the light sheet over it, and each
     * row's time as `.abbreviated` / `.shortened` in British English, in the organisation's zone.
     */
    @Test fun theInboxLooksLikeTheIPhone() {
        var twentyFourHour by mutableStateOf(true)
        rule.setContent { NotificationsInboxContent(AccountLoad.Ready(listOf(row)), "Europe/London", onBack = {}, twentyFourHour = twentyFourHour, onOpen = {}) }
        rule.onNodeWithTag("notifications.title").assertTextEquals("Notifications")
        // iOS: a sheet closed with "Done", no back chevron.
        rule.onNodeWithTag("notifications.done").assertTextEquals("Done")
        rule.onNodeWithTag("notifications.back").assertDoesNotExist()
        rule.onNodeWithTag("notifications.contentSheet").assertExists()
        rule.onNodeWithTag("notifications.row.n1.date", useUnmergedTree = true).assertTextEquals("8 Dec 2026 at 09:00")
        // As the iPhone, the time follows the phone's 12 / 24-hour setting.
        twentyFourHour = false
        rule.onNodeWithTag("notifications.row.n1.date", useUnmergedTree = true).assertTextEquals("8 Dec 2026 at 9:00 am")
    }

    @Test fun anEmptyInboxSaysSo() {
        rule.setContent { NotificationsInboxContent(AccountLoad.Ready(emptyList()), "Europe/London", onBack = {}, onOpen = {}) }
        rule.onNodeWithTag("notifications.empty").assertIsDisplayed()
        rule.assertLiftedTile("notifications.empty", PPFamily.System)
    }

    /** A notice's job is being found, then either no rulebook answer, on a phone at each condition. */
    @Test fun findingANoticesJobSaysSoAndCanBeLeft() {
        var backs = 0
        var unavailable by mutableStateOf(false)
        rule.showUnderEachCondition(content = { NoticeJobContent(unavailable, onBack = { backs++ }) }) {
            unavailable = false
            rule.onNodeWithTag("noticeJob.loading").assertUsable()
            unavailable = true
            rule.onNodeWithText("Couldn't load the rules — try again").assertUsable()
            rule.onNodeWithTag("noticeJob.back").assertUsable().performClick()
        }
        assertEquals(PhoneCondition.entries.size, backs)
    }

    private val toggle = NotificationToggle("bookedOntoJob", "Booked onto a job", "When you are booked", on = false)

    @Test fun myNotificationTogglesCanBeFlipped() {
        val flips = mutableListOf<Pair<String, Boolean>>()
        rule.setContent {
            MyNotificationsContent(
                AccountLoad.Ready(listOf(toggle)), onBack = {},
                actions = NotificationActions(onFlip = { row, on -> flips += row.key to on }),
            )
        }
        rule.onNodeWithText("Booked onto a job").assertIsDisplayed()
        rule.onNodeWithTag("settingsNotificationsHub.row.bookedOntoJob.toggle").assertIsEnabled().assertIsOff().performClick()
        assertEquals(listOf("bookedOntoJob" to true), flips)
        rule.onNodeWithTag("settingsNotificationsHub.save").assertIsNotEnabled()
    }

    /** iOS `SettingsStickySaveBar`: what Save does, until a switch is flipped; then that it would be lost. */
    @Test fun myNotificationsBarSaysWhatSaveDoesAsIos() {
        var edit by mutableStateOf(NotificationsEdit())
        rule.setContent { MyNotificationsContent(AccountLoad.Ready(listOf(toggle)), onBack = {}, edit = edit) }
        rule.onNodeWithTag("settingsNotificationsHub.save.sentence").assertTextEquals("Changes are only saved when you press Save.")
        rule.runOnIdle { edit = NotificationsEdit(draft = mapOf("bookedOntoJob" to true)) }
        rule.onNodeWithTag("settingsNotificationsHub.save.sentence").assertTextEquals("Save your changes, or they will be lost if you leave.")
    }

    @Test fun aFlippedSwitchShowsTheDraftAndSaveIsOn() {
        var saved = 0
        val edit = NotificationsEdit(draft = mapOf("bookedOntoJob" to true))
        rule.setContent {
            MyNotificationsContent(AccountLoad.Ready(listOf(toggle)), onBack = {}, edit = edit, actions = NotificationActions(onSave = { saved++ }))
        }
        rule.onNodeWithTag("settingsNotificationsHub.row.bookedOntoJob.toggle").assertIsOn()
        rule.onNodeWithTag("settingsNotificationsHub.save").assertIsEnabled().performClick()
        assertEquals(1, saved)
    }

    @Test fun theNotificationsCheckShowsThePermission() {
        rule.setContent {
            MyNotificationsContent(AccountLoad.Ready(listOf(toggle)), onBack = {}, check = NotificationsCheckUi(NotificationPermission.Allowed))
        }
        rule.onNodeWithTag("settingsNotificationsHub.page").performScrollToNode(hasTestTag("notificationsCheck"))
        rule.onNodeWithTag("notificationsCheck.permission.value", useUnmergedTree = true).assertTextEquals("Allowed")
        rule.onNodeWithText("later update", substring = true, useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("notificationsCheck.openSettings").assertDoesNotExist()
    }

    @Test fun notificationsTurnedOffOfferTheSettings() {
        var opened = 0
        rule.setContent {
            MyNotificationsContent(AccountLoad.Ready(listOf(toggle)), onBack = {}, check = NotificationsCheckUi(NotificationPermission.TurnedOff, onOpenSettings = { opened++ }))
        }
        rule.onNodeWithTag("settingsNotificationsHub.page").performScrollToNode(hasTestTag("notificationsCheck.openSettings"))
        rule.onNodeWithTag("notificationsCheck.permission.value", useUnmergedTree = true).assertTextEquals("Turned off in phone settings")
        rule.onNodeWithTag("notificationsCheck.openSettings").assertTextEquals("Open notification settings").performClick()
        assertEquals(1, opened)
    }

    @Test fun soundsAndHapticsSwitchAndPlayASample() {
        val sounds = mutableListOf<Boolean>()
        val haptics = mutableListOf<Boolean>()
        var samples = 0
        val actions = FeedbackSettingsActions(onSounds = { sounds += it }, onHaptics = { haptics += it }, onSample = { samples++ })
        rule.setContent {
            MyNotificationsContent(AccountLoad.Ready(listOf(toggle)), onBack = {}, feedback = FeedbackSettingsUi(sounds = true, haptics = false) to actions)
        }
        rule.onNodeWithTag("settingsNotificationsHub.page").performScrollToNode(hasTestTag("settingsFeedback.playSample"))
        rule.onNodeWithText("SOUNDS & HAPTICS").assertExists()
        rule.onNodeWithText("Applies to this phone only.").assertExists()
        rule.onNodeWithTag("settingsFeedback.sounds").assertIsOn().performClick()
        rule.onNodeWithTag("settingsFeedback.haptics").assertIsOff().performClick()
        rule.onNodeWithTag("settingsFeedback.playSample").assertIsEnabled().performClick()
        assertEquals(listOf(false), sounds)
        assertEquals(listOf(true), haptics)
        assertEquals(1, samples)
        // The switches are not part of the page's Save.
        rule.onNodeWithTag("settingsNotificationsHub.save").assertIsNotEnabled()
    }

    @Test fun playASampleIsGreyWithBothOff() {
        rule.setContent {
            MyNotificationsContent(AccountLoad.Ready(listOf(toggle)), onBack = {}, feedback = FeedbackSettingsUi(sounds = false, haptics = false) to FeedbackSettingsActions())
        }
        rule.onNodeWithTag("settingsNotificationsHub.page").performScrollToNode(hasTestTag("settingsFeedback.playSample"))
        rule.onNodeWithTag("settingsFeedback.playSample").assertIsNotEnabled()
    }

    @Test fun aRefusedSaveShowsNotSaved() {
        val edit = NotificationsEdit(draft = mapOf("bookedOntoJob" to true), alert = "Missing or insufficient permissions.")
        rule.setContent { MyNotificationsContent(AccountLoad.Ready(listOf(toggle)), onBack = {}, edit = edit) }
        rule.onNodeWithText("Not saved").assertIsDisplayed()
        rule.onNodeWithText("Your notification settings were not saved. Missing or insufficient permissions.").assertIsDisplayed()
    }

    @Test fun aQueuedSaveSaysSo() {
        val edit = NotificationsEdit(queued = mapOf("bookedOntoJob" to true), savedOffline = true)
        rule.setContent { MyNotificationsContent(AccountLoad.Ready(listOf(toggle)), onBack = {}, edit = edit) }
        rule.onNodeWithTag("settingsNotificationsHub.row.bookedOntoJob.toggle").assertIsOn()
        rule.onNodeWithTag("settingsNotificationsHub.message").assertIsDisplayed()
    }

    /**
     * Each notification switch, and Sounds and Haptics, is one switch named by its words (iOS `Toggle` in
     * `SettingsNotificationsHubView` and `FeedbackSettingsCard`): TalkBack never reads a bare "Switch, off", and a tap on
     * the words flips it.
     */
    @Test fun everySwitchOnThePageIsNamedAndItsWordsFlipIt() {
        val flips = mutableListOf<Pair<String, Boolean>>()
        val sounds = mutableListOf<Boolean>()
        rule.setContent {
            MyNotificationsContent(
                AccountLoad.Ready(listOf(toggle)), onBack = {},
                actions = NotificationActions(onFlip = { row, on -> flips += row.key to on }),
                feedback = FeedbackSettingsUi(sounds = true, haptics = false) to FeedbackSettingsActions(onSounds = { sounds += it }),
            )
        }
        rule.onNodeWithTag("settingsNotificationsHub.row.bookedOntoJob.toggle").assertIsNamedSwitch("Booked onto a job")
            .assert(hasText("When you are booked", substring = true))
        rule.onNodeWithText("When you are booked", useUnmergedTree = true).performClick()
        assertEquals(listOf("bookedOntoJob" to true), flips)
        rule.onNodeWithTag("settingsNotificationsHub.page").performScrollToNode(hasTestTag("settingsFeedback.playSample"))
        rule.onNodeWithTag("settingsFeedback.sounds").assertIsNamedSwitch("Sounds").assertIsOn()
        rule.onNodeWithTag("settingsFeedback.haptics").assertIsNamedSwitch("Haptics").assertIsOff()
        rule.onNodeWithText("Sounds", useUnmergedTree = true).performClick()
        assertEquals(listOf(false), sounds)
        rule.assertNoUnnamedToggles()
    }

    /** While a save is under way the switch is off for taps, and still says what it is. */
    @Test fun aSwitchWhileSavingIsNamedAndOff() {
        rule.setContent {
            MyNotificationsContent(AccountLoad.Ready(listOf(toggle)), onBack = {}, edit = NotificationsEdit(draft = mapOf("bookedOntoJob" to true), saving = true))
        }
        rule.onNodeWithTag("settingsNotificationsHub.row.bookedOntoJob.toggle").assertIsNamedSwitch("Booked onto a job").assertIsOn().assertIsNotEnabled()
    }

    /**
     * Launch checklist 6.7: the inbox at the largest text, in dark mode, on a small phone and all together: Done, the
     * title and a notification (its title, message and time drawn whole) can be reached and pressed.
     */
    @Test fun staysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val opened = mutableListOf<String>()
        var backs = 0
        rule.showUnderEachCondition(content = {
            NotificationsInboxContent(AccountLoad.Ready(listOf(row)), "Europe/London", onBack = { backs++ }, onOpen = { opened += it.id })
        }) { condition ->
            rule.onNodeWithTag("notifications.done").assertUsable().performClick()
            rule.onNodeWithTag("notifications.title").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("notifications.markAllRead").assertUsable()
            rule.textOf("notifications.markAllRead").assertTextNotCut()
            rule.onNodeWithTag("notifications.page").performScrollToNode(hasTestTag("notifications.row.n1"))
            rule.onNodeWithTag("notifications.row.n1").assertUsable().performClick()
            rule.assertTextsNotCut("notifications.row.n1")
            if (condition.dark) rule.textOf("notifications.row.n1").assertStandsOutInDark()
        }
        val times = PhoneCondition.entries.size
        assertEquals(times, backs)
        assertEquals(List(times) { "n1" }, opened)
    }

    /** Known issue #1227: an inbox this phone had never read was "No notifications". */
    @Test fun anInboxThatWasNotReadIsNotAnEmptyOne() {
        rule.setContent { WithSignal(online = false) { NotificationsInboxContent(AccountLoad.Ready(emptyList(), unread = NotRead.WAITING), "Europe/London", onBack = {}, onOpen = {}) } }
        rule.onNodeWithTag("notifications.notRead").assertIsDisplayed()
        rule.onNodeWithTag("notifications.notRead.title").assertTextEquals("Couldn’t load notifications")
        rule.onNodeWithTag("notifications.empty").assertDoesNotExist()
    }
}
