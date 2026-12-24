package us.projectplanner.android.ui.notifications

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assert
import us.projectplanner.android.ui.assertNoUnnamedToggles
import us.projectplanner.android.ui.assertIsNamedSwitch
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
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
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import us.projectplanner.android.ui.textOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.InboxRow
import us.projectplanner.android.data.NotificationToggle
import us.projectplanner.android.ui.feedback.FeedbackSettingsActions
import us.projectplanner.android.ui.feedback.FeedbackSettingsUi
import java.time.Instant
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut

@RunWith(AndroidJUnit4::class)
class NotificationsInboxContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val row = InboxRow(
        id = "n1", type = "booked_onto_job", title = "Booked onto a job", message = "You are on Acme Street on Friday",
        detail = null, createdAtMs = Instant.parse("2026-12-08T09:00:00Z").toEpochMilli(), isRead = false, destination = null,
    )

    /** Known issue #37: Android has no Clients page, so a "New client" notice says where to look instead of doing nothing. */
    @Test fun aNewClientNoticeSaysWhereToLook() {
        var closed = 0
        rule.showUnderEachCondition(content = { ClientsElsewhereDialog { closed++ } }) {
            rule.onNodeWithText("Clients aren't on Android yet. To see this client, use the iPhone or web app.").assertTextNotCut()
            rule.onNodeWithTag("notifications.clientsElsewhere.ok").assertUsable().performClick()
        }
        assertEquals(PhoneCondition.entries.size, closed)
    }

    @Test fun rowsShowAndOpen() {
        val opened = mutableListOf<String>()
        rule.setContent { NotificationsInboxContent(AccountLoad.Ready(listOf(row)), "Europe/London", onBack = {}, onOpen = { opened += it.id }) }
        rule.onNodeWithText("Booked onto a job").assertIsDisplayed()
        rule.onNodeWithTag("notifications.row.n1").performClick()
        assertEquals(listOf("n1"), opened)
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
        rule.onNodeWithTag("notificationsCheck.comingLater", useUnmergedTree = true).assertExists()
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
            rule.onNodeWithTag("notifications.page").performScrollToNode(hasTestTag("notifications.row.n1"))
            rule.onNodeWithTag("notifications.row.n1").assertUsable().performClick()
            rule.assertTextsNotCut("notifications.row.n1")
            if (condition.dark) rule.textOf("notifications.row.n1").assertStandsOutInDark()
        }
        val times = PhoneCondition.entries.size
        assertEquals(times, backs)
        assertEquals(List(times) { "n1" }, opened)
    }
}
