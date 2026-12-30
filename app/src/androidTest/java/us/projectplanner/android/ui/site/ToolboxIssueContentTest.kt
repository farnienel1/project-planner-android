package us.projectplanner.android.ui.site

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.HsRamsView
import us.projectplanner.android.data.HsScheduledTalk
import us.projectplanner.android.data.HsScheduledTalks
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.ToolboxIssueOutcome
import us.projectplanner.android.rulebook.RamsSignatureCopy
import us.projectplanner.android.rulebook.ToolboxIssueCopy
import us.projectplanner.android.rulebook.ToolboxPeopleGroup
import us.projectplanner.android.rulebook.ToolboxPerson
import us.projectplanner.android.rulebook.ToolboxPickerGroup
import us.projectplanner.android.rulebook.ToolboxPickerTalk
import us.projectplanner.android.rulebook.ToolboxRecipientChoices
import us.projectplanner.android.rulebook.ToolboxScheduleChoice
import us.projectplanner.android.rulebook.ToolboxScheduleTime
import us.projectplanner.android.rulebook.ToolboxTalkPicker
import us.projectplanner.android.ui.AppEnded
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.ui.offline.assertStandsOver
import us.projectplanner.android.ui.offline.assertTypingOutlastsTheSignal
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/**
 * Issuing a toolbox talk, sending one to more people and the scheduled talks (parity A54, iOS `HSIssueTalkSheet`,
 * `HSAddRecipientsSheet`, `HSScheduledTalksView`). The page's words and lists are the rulebook's answers for the
 * contract's samples (`toolboxTalkPicker`, `toolboxTalkRecipientChoices`, `toolboxScheduleTime`).
 */
@RunWith(AndroidJUnit4::class)
class ToolboxIssueContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val copy = ToolboxIssueCopy(
        issueTitle = "Issue toolbox talk", scheduleTitle = "Schedule toolbox talk", issueNow = "Issue now", scheduleTalk = "Schedule talk",
        addTitle = "Send to further operatives", addHeading = "People who have not received this talk yet", addRecipients = "Add recipients",
        signAsIssuer = "Sign as issuer", searchPeople = "Search people or trade", selectAll = "Select all", clearGroup = "Clear", liveChip = "Live",
    )
    private val ladders = ToolboxPickerTalk("TBT-GEN-001", "TBT-GEN-001", "Ladders", "TBT-GEN-001 · library · General")
    private val isolation = ToolboxPickerTalk("TBT-ELE-001", "TBT-ELE-001", "Isolation", "TBT-ELE-001 · library · Electrical")
    private val people = ToolboxRecipientChoices(
        trades = listOf("All", "General", "Electrician", "Glazier"),
        groups = listOf(
            ToolboxPeopleGroup("Electrician", listOf(ToolboxPerson("U-1", "Ann Test", "Electrician", false), ToolboxPerson("U-5", "Eve Test", "Electrician", false))),
            ToolboxPeopleGroup("Glazier", listOf(ToolboxPerson("U-2", "Bo Test", "Glazier", true))),
        ),
        eligibleUserIds = listOf("U-1", "U-2", "U-5"), emptyText = "No people match this search.",
    )
    private val issuePage = ToolboxIssuePage(
        copy = copy,
        library = ToolboxTalkPicker(
            "2 talks", listOf("All", "General", "Electrical"), listOf(ToolboxPickerGroup("General", listOf(ladders)), ToolboxPickerGroup("Electrical", listOf(isolation))),
            "Search toolbox talks", "No talks match this search.",
        ),
        libraryIncomplete = false, people = people, chosen = emptyList(), selectedText = "Select at least one recipient.",
        schedule = ToolboxSchedulePart(
            ToolboxScheduleChoice("2026-12-25", "08:00"), "25 Dec 2026", ToolboxScheduleTime(1_798_185_600_000, false, "Schedule talk", "Goes live Friday 25 Dec 2026 at 08:00"),
        ),
    )

    private var form by mutableStateOf(ToolboxIssueForm("NEW"))
    private var sent = 0
    private var closed = 0

    private val actions = object : ToolboxIssueActions {
        override fun edit(change: (ToolboxIssueForm) -> ToolboxIssueForm) { form = change(form) }
        override fun togglePerson(userId: String) = edit { it.copy(chosen = if (userId in it.chosen) it.chosen - userId else it.chosen + userId) }
        override fun setPeople(userIds: List<String>, on: Boolean) = edit { it.copy(chosen = if (on) (it.chosen + userIds).distinct() else it.chosen - userIds.toSet()) }
        override fun send() { sent++ }
        override fun close() { closed++ }
    }

    /** The page as the controller would give it for [form]: the chosen people named, and the count's words. */
    private fun pageFor(form: ToolboxIssueForm, page: ToolboxIssuePage = issuePage): PageState<ToolboxIssuePage> {
        val names = people.groups.flatMap { it.people }.associate { it.userId to it.name }
        return PageState.Ready(page.copy(
            chosen = form.chosen.map { ToolboxChosenPerson(it, names.getValue(it)) },
            selectedText = if (form.chosen.isEmpty()) "Select at least one recipient." else "${form.chosen.size} selected",
        ))
    }

    private fun show(page: ToolboxIssuePage = issuePage, sending: Boolean = false) =
        rule.setContentWithoutKeyboard { ToolboxIssueContent(form, pageFor(form, page), sending, actions) }

    private fun reach(tag: String, page: String = "toolboxIssue.page"): SemanticsNodeInteraction {
        rule.onNodeWithTag(page).performScrollToNode(hasTestTag(tag))
        return rule.onNodeWithTag(tag)
    }

    @Test fun aTalkIsPickedAndSentToTheChosenPeople() {
        // "Sign as issuer" starts ticked, which makes the sender one of its people ([onlyTheSenderCanSignIt]).
        form = form.copy(includeIssuer = false)
        show()
        rule.onNodeWithText("Issue toolbox talk").assertIsDisplayed()
        rule.onNodeWithText("Select a toolbox talk from the library to continue.").assertIsDisplayed()
        rule.onNodeWithTag("toolboxIssue.selected").assertTextEquals("Select at least one recipient.")
        rule.onNodeWithTag("toolboxIssue.send").assertIsNotEnabled().assertTextEquals("Issue now")

        rule.onNodeWithTag("toolboxIssue.viewLibrary").performClick()
        rule.onNodeWithTag("toolboxLibrary.count").assertTextEquals("2 talks")
        reach("toolboxLibrary.talk.TBT-ELE-001", "toolboxLibrary.page").performClick()
        assertEquals(isolation, form.talk)
        rule.onNodeWithText("Isolation").assertIsDisplayed()
        rule.onNodeWithTag("toolboxIssue.send").assertIsNotEnabled()

        reach("toolboxIssue.people.Glazier")
        rule.onNodeWithTag("toolboxIssue.person.U-2").assertIsOff().performClick()
        rule.onNodeWithTag("toolboxIssue.person.U-2").assertIsOn()
        rule.onNodeWithTag("toolboxIssue.selected").assertTextEquals("1 selected")
        rule.onNodeWithTag("toolboxIssue.send").assertIsEnabled().performClick()
        assertEquals(1, sent)
    }

    /** Issuing is online only (`offlineAvailability`): said over Issue, which stays in sight, before a talk is picked, and Issue is off however full the form is. */
    @Test fun withoutASignalItSaysSoOverTheButtonAndSendsNothing() {
        form = form.copy(talk = isolation, chosen = listOf("U-2"), includeIssuer = false)
        var online by mutableStateOf(false)
        rule.setContent { WithSignal(online) { ToolboxIssueContent(form, pageFor(form), false, actions) } }
        rule.onNodeWithTag("toolboxIssue.offline").assertUsable()
        rule.onNodeWithTag("toolboxIssue.offlineTop").assertDoesNotExist()
        rule.onNodeWithTag("toolboxIssue.send").assertIsNotEnabled()
        rule.assertStandsOver("toolboxIssue.offline", "toolboxIssue.send")
        rule.runOnIdle { online = true }
        rule.onNodeWithTag("toolboxIssue.offline").assertDoesNotExist()
        rule.onNodeWithTag("toolboxIssue.send").assertIsEnabled()
    }

    /** With large text the button scrolls with the page, out of sight at first: said at the top too. */
    @Test fun withLargeTextItIsSaidAtTheTopTooAndNothingIsCut() {
        rule.showUnderEachCondition(content = { WithSignal(false) { ToolboxIssueContent(form, pageFor(form), false, actions) } }) { condition ->
            if (condition.fontScale > 1.3f) {
                reach("toolboxIssue.offlineTop").assertUsable()
                rule.assertTextsNotCut("toolboxIssue.offlineTop")
                reach("toolboxIssue.offline")
            } else {
                rule.onNodeWithTag("toolboxIssue.offlineTop").assertDoesNotExist()
            }
            rule.onNodeWithTag("toolboxIssue.offline").assertUsable()
            rule.assertTextsNotCut("toolboxIssue.offline")
        }
    }

    /**
     * Failed before: the words at the top, and "Last updated" once the lists are this phone's own copy, were rows that came and
     * went, and the search below them was then a new field.
     */
    @Test fun theSignalGoingAndComingNeverTakesTheKeyboardFromTheSearch() {
        var online by mutableStateOf(true)
        rule.setContent {
            WithSignal(online) { ToolboxIssueContent(form, (pageFor(form) as PageState.Ready).copy(offline = !online), false, actions) }
        }
        reach("toolboxIssue.search")
        rule.assertTypingOutlastsTheSignal("toolboxIssue.search") { online = it }
        reach("toolboxIssue.lastUpdated").assertUsable()
    }

    @Test fun aWholeTradeIsSelectedAndCleared() {
        show()
        reach("toolboxIssue.group.Electrician")
        rule.onNodeWithTag("toolboxIssue.group.Electrician").assertTextEquals("Select all").performClick()
        assertEquals(listOf("U-1", "U-5"), form.chosen)
        rule.onNodeWithTag("toolboxIssue.group.Electrician").assertTextEquals("Clear").performClick()
        assertEquals(emptyList<String>(), form.chosen)
    }

    /** Known issue #1843, as the lists of #1738: only what is on the screen is drawn, and somebody far down is reached and stays ticked. */
    @Test fun aLongTradeIsDrawnRowByRow() {
        val many = (1..150).map { ToolboxPerson("P$it", "Person $it", "Glazier", live = it == 150) }
        // Somebody given twice does not stop the app.
        val page = issuePage.copy(people = people.copy(groups = listOf(ToolboxPeopleGroup("Glazier", many + many.first())), eligibleUserIds = many.map { it.userId }))
        rule.setContentWithoutKeyboard { ToolboxIssueContent(form, PageState.Ready(page), false, actions) }
        fun assertOnlySomeAreDrawn() {
            val row = Regex("toolboxIssue\\.person\\.P[0-9]+")
            val drawn = rule.onAllNodes(SemanticsMatcher("a person's row") { node -> node.config.getOrNull(SemanticsProperties.TestTag)?.let(row::matches) == true }).fetchSemanticsNodes().size
            assertTrue("$drawn rows are drawn", drawn in 1..60)
        }
        reach("toolboxIssue.search").performTextInput("person")
        reach("toolboxIssue.people.Glazier")
        rule.onNodeWithTag("toolboxIssue.person.P1").assertIsOff().assertTextEquals("Person 1")
        assertOnlySomeAreDrawn()
        reach("toolboxIssue.person.P150").assertIsDisplayed().assertIsOff().assertTextEquals("Person 150", "Live").performClick()
        rule.onNodeWithTag("toolboxIssue.person.P150").assertIsOn()
        assertOnlySomeAreDrawn()
        // Up to the search: its words and the keyboard are still there. Down again: still ticked.
        reach("toolboxIssue.search").assertTextContains("person", substring = true).assertIsFocused()
        reach("toolboxIssue.person.P150").assertIsOn()
        assertEquals(listOf("P150"), form.chosen)
        reach("toolboxIssue.group.Glazier").assertTextEquals("Select all").performClick()
        assertEquals(many.map { it.userId }.toSet(), form.chosen.toSet())
    }

    @Test fun aChosenPersonIsTakenOffFromTheirName() {
        form = form.copy(chosen = listOf("U-1", "U-2"))
        show()
        reach("toolboxIssue.chosen")
        rule.onNodeWithTag("toolboxIssue.chosen.U-1", useUnmergedTree = true).assertTextEquals("Ann Test")
        rule.onNodeWithTag("toolboxIssue.chosen.U-1.remove").performScrollTo().performClick()
        assertEquals(listOf("U-2"), form.chosen)
    }

    /** iOS `availableTrades`: "Live" straight after "All". The chip and the search go to the rulebook as they are. */
    @Test fun theChipsAndTheSearchAreHandedOver() {
        show()
        reach("toolboxIssue.trade")
        rule.onNodeWithTag("toolboxIssue.trade.Live").performScrollTo().performClick()
        assertEquals("Live", form.peopleTrade)
        rule.onNodeWithTag("toolboxIssue.trade.Glazier").performScrollTo().performClick()
        assertEquals("Glazier", form.peopleTrade)
        rule.onNodeWithTag("toolboxIssue.trade.All").performScrollTo().performClick()
        assertEquals(null, form.peopleTrade)
        reach("toolboxIssue.search").performTextInput("ann")
        assertEquals("ann", form.peopleSearch)
    }

    /** Known issue #1410. */
    @Test fun peopleThatWereNotReadAreNotNobody() {
        show(issuePage.copy(people = people.copy(groups = emptyList()), peopleUnread = NotRead.FAILED))
        reach("toolboxIssue.people.notRead")
        rule.onNodeWithTag("toolboxIssue.noPeople").assertDoesNotExist()
    }

    @Test fun nobodyMatching() {
        show(issuePage.copy(people = people.copy(groups = emptyList())))
        reach("toolboxIssue.noPeople")
        rule.onNodeWithText("No people match this search.").assertIsDisplayed()
    }

    /** Known issue #1543: Android ended the app over a new talk's time, or its library; the next new talk opens on its form. */
    @Test fun aNewTalkOpensWithoutTheLastOnesPickersAfterAndroidEndedTheApp() {
        val scheduled = ToolboxIssueForm("NEW", scheduled = true, time = ToolboxScheduleChoice("2026-12-25", "08:00"))
        val app = AppEnded<ToolboxIssueForm>(rule) { open -> open?.let { ToolboxIssueContent(it, PageState.Ready(issuePage), false, actions) } }
        app.open(scheduled)
        reach("toolboxIssue.time").performClick()
        rule.onNodeWithTag("toolboxIssue.time.input").assertExists()
        app.end()
        app.open(scheduled.copy(issueId = "NEXT"))
        reach("toolboxIssue.time")
        rule.onNodeWithTag("toolboxIssue.time.input").assertDoesNotExist()
        reach("toolboxIssue.viewLibrary").performClick()
        rule.onNodeWithTag("toolboxLibrary.page").assertExists()
        app.end()
        app.open(scheduled.copy(issueId = "THIRD"))
        rule.onNodeWithTag("toolboxLibrary.page").assertDoesNotExist()
    }

    @Test fun aTalkIsScheduledForADayAndTime() {
        form = form.copy(talk = ladders, chosen = listOf("U-1"))
        show()
        rule.onNodeWithTag("toolboxIssue.when.schedule").performClick()
        assertTrue(form.scheduled)
        assertEquals(ToolboxScheduleChoice("2026-12-25", "08:00"), form.time)
        rule.onNodeWithTag("toolboxIssue.title", useUnmergedTree = true).assertTextEquals("Schedule toolbox talk")
        rule.onNodeWithTag("toolboxIssue.send").assertIsEnabled().assertTextEquals("Schedule talk")
        reach("toolboxIssue.schedule")
        rule.onNodeWithText("25 Dec 2026").assertIsDisplayed()
        rule.onNodeWithText("Goes live Friday 25 Dec 2026 at 08:00").assertIsDisplayed()
        rule.onNodeWithTag("toolboxIssue.time").performClick()
        rule.onNodeWithTag("toolboxIssue.time.input").assertIsDisplayed()
        rule.onNodeWithTag("toolboxIssue.time.ok").performClick()
        assertEquals("08:00", form.time?.time)
        reach("toolboxIssue.when.now").performClick()
        assertFalse(form.scheduled)
    }

    /** The rulebook's words for a time that has passed, and no button while the choice is no real time. */
    @Test fun theButtonSaysWhatItWillDo() {
        form = form.copy(talk = ladders, chosen = listOf("U-1"), scheduled = true)
        var time by mutableStateOf(ToolboxScheduleTime(1_798_104_600_000, true, "Issue now (time is in the past)", ""))
        rule.setContent { ToolboxIssueContent(form, pageFor(form, issuePage.copy(schedule = issuePage.schedule.copy(time = time))), false, actions) }
        rule.onNodeWithTag("toolboxIssue.send").assertIsEnabled().assertTextEquals("Issue now (time is in the past)")
        rule.runOnIdle { time = ToolboxScheduleTime(null, false, "Schedule talk", "") }
        rule.onNodeWithTag("toolboxIssue.send").assertIsNotEnabled()
    }

    @Test fun onlyTheSenderCanSignIt() {
        form = form.copy(talk = ladders)
        show()
        // Ticked when the page opens, as on web.
        reach("toolboxIssue.issuer").assertIsOn()
        rule.onNodeWithTag("toolboxIssue.selected").assertDoesNotExist()
        rule.onNodeWithTag("toolboxIssue.send").assertIsEnabled()
        reach("toolboxIssue.issuer").performClick()
        assertFalse(form.includeIssuer)
        reach("toolboxIssue.issuer").assertIsOff()
        rule.onNodeWithTag("toolboxIssue.selected").assertIsDisplayed()
        rule.onNodeWithTag("toolboxIssue.send").assertIsNotEnabled()
    }

    @Test fun whileItIsBeingSentTheButtonIsOff() {
        form = form.copy(talk = ladders, chosen = listOf("U-1"))
        show(sending = true)
        rule.onNodeWithTag("toolboxIssue.send").assertIsNotEnabled().assertTextEquals("Sending…")
    }

    @Test fun morePeopleAreSentATalkAlreadyIssued() {
        form = ToolboxIssueForm("I1", adding = HsIssueView("I1", "Ladders", "T1", null, false, null, null, null, null, "awaiting", 1), chosen = listOf("U-2"))
        show(issuePage.copy(library = null))
        rule.onNodeWithText("Send to further operatives").assertIsDisplayed()
        rule.onNodeWithText("Ladders").assertIsDisplayed()
        rule.onNodeWithTag("toolboxIssue.viewLibrary").assertDoesNotExist()
        rule.onNodeWithTag("toolboxIssue.when.now").assertDoesNotExist()
        rule.onNodeWithTag("toolboxIssue.send").assertIsEnabled().assertTextEquals("Add recipients").performClick()
        assertEquals(1, sent)
    }

    /** iOS `HSAddRecipientsSheet` "Send RAMS for signatures": the RAMS and the people, with the rulebook's own chips and sentences. */
    private val ramsForm = ToolboxIssueForm("NEW", signing = RamsToSign(
        HsRamsView("R1", "Roof RAMS", "Roofing", "2", "Active", null, null, null, null, active = true),
        RamsSignatureCopy("Send for signatures", "Send RAMS for signatures", "Choose everyone who must sign this RAMS. Tracking uses signed signatures out of everyone it was sent to."),
        emptyList(),
    ))
    private val ramsPage = issuePage.copy(
        library = null, people = people.copy(trades = listOf("All", "Live", "General"), bookedText = "Nobody who can sign is booked on this job. Choose the people under \"All\"."),
    )

    @Test fun aRamsIsSentToThePeopleChosen() {
        form = ramsForm
        show(ramsPage)
        rule.onNodeWithText("Send RAMS for signatures").assertIsDisplayed()
        rule.onNodeWithText("Roofing · v2").assertIsDisplayed()
        reach("toolboxIssue.intro").assertIsDisplayed()
        reach("toolboxIssue.booked").assertTextEquals(ramsPage.people.bookedText!!)
        for (gone in listOf("viewLibrary", "when.now", "issuer")) rule.onNodeWithTag("toolboxIssue.$gone").assertDoesNotExist()
        rule.onNodeWithTag("toolboxIssue.send").assertIsNotEnabled().assertTextEquals("Send for signatures")
        reach("toolboxIssue.trade")
        rule.onAllNodesWithTag("toolboxIssue.trade.Live").assertCountEquals(1)
        rule.onNodeWithTag("toolboxIssue.trade.Live").performClick()
        assertEquals("Live", form.peopleTrade)
        reach("toolboxIssue.people.Glazier")
        rule.onNodeWithTag("toolboxIssue.person.U-2").performClick()
        rule.onNodeWithTag("toolboxIssue.send").assertIsEnabled().performClick()
        assertEquals(1, sent)
    }

    @Test fun aRamsThatWasNotSentIsNotCalledATalk() {
        rule.setContent { ToolboxIssueOutcomeAlert(ToolboxIssueEnd(ToolboxIssueOutcome.Failed(""), emptyList(), rams = true)) {} }
        rule.onNodeWithTag("toolboxIssue.outcome").assertTextEquals("The RAMS was not sent. Try again.")
    }

    /** 1.191.0: saved, but somebody's notice could not be written. OK closes it. */
    @Test fun aRamsNobodyWasToldOfSaysSoUntilItIsClosed() {
        val words = "The RAMS is saved, but 2 people could not be notified. They will still see it to sign in the app."
        var end by mutableStateOf<ToolboxIssueEnd?>(ToolboxIssueEnd(ToolboxIssueOutcome.Saved("I2", notTold = 2), listOf(words), rams = true))
        rule.setContent { end?.let { ToolboxIssueOutcomeAlert(it) { end = null } } }
        rule.onNodeWithTag("toolboxIssue.outcome").assertTextEquals(words)
        rule.onNodeWithTag("toolboxIssue.outcome.ok").performClick()
        rule.onNodeWithTag("toolboxIssue.outcome").assertDoesNotExist()
    }

    @Test fun theRamsPageStaysUsableUnderEachCondition() {
        form = ramsForm.copy(chosen = listOf("U-2"))
        rule.showUnderEachCondition(content = { ToolboxIssueContent(form, pageFor(form, ramsPage), false, actions) }) { condition ->
            for (tag in listOf("toolboxIssue.rams", "toolboxIssue.intro", "toolboxIssue.booked")) {
                reach(tag)
                rule.assertTextsNotCut(tag)
            }
            reach("toolboxIssue.people.Glazier")
            rule.onNodeWithTag("toolboxIssue.person.U-2").assertUsable()
            if (condition.fontScale > 1.3f) reach("toolboxIssue.footer")
            rule.onNodeWithTag("toolboxIssue.send").assertUsable()
            rule.textOf("toolboxIssue.send").assertTextNotCut()
        }
    }

    @Test fun withoutTheRulesItSaysSo() {
        var page by mutableStateOf<PageState<ToolboxIssuePage>>(PageState.Loading)
        rule.setContent { ToolboxIssueContent(form, page, false, actions) }
        rule.onNodeWithTag("toolboxIssue.loading").assertIsDisplayed()
        rule.onNodeWithTag("toolboxIssue.send").assertDoesNotExist()
        rule.runOnIdle { page = PageState.RulesUnavailable }
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithTag("toolboxIssue.back").performClick()
        assertEquals(1, closed)
    }

    @Test fun aLibraryThatCouldNotAllBeReadSaysSo() {
        show(issuePage.copy(libraryIncomplete = true, library = issuePage.library!!.copy(groups = emptyList(), countText = "0 talks")))
        rule.onNodeWithTag("toolboxIssue.viewLibrary").performClick()
        rule.onNodeWithTag("toolboxLibrary.incomplete").assertIsDisplayed()
        rule.onNodeWithText("No talks match this search.").assertIsDisplayed()
        rule.onNodeWithTag("toolboxLibrary.search").performTextInput("lad")
        assertEquals("lad", form.talkSearch)
        rule.onNodeWithTag("toolboxLibrary.trade.Electrical").performScrollTo().performClick()
        assertEquals("Electrical", form.talkTrade)
        rule.onNodeWithTag("toolboxLibrary.back").performClick()
        rule.onNodeWithTag("toolboxIssue.page").assertIsDisplayed()
    }

    /** iOS opens the library inside the form, which stays where it was scrolled to. */
    @Test fun theFormComesBackWhereItWasAfterTheLibrary() {
        rule.setContent { Box(Modifier.height(400.dp)) { ToolboxIssueContent(form, pageFor(form), false, actions) } }
        val link = rule.onNodeWithTag("toolboxIssue.viewLibrary")
        fun top() = link.getUnclippedBoundsInRoot().top
        val atFirst = top()
        val down = with(rule.density) { 60.dp.toPx() }
        rule.onNodeWithTag("toolboxIssue.page").performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, down) }
        val scrolled = top()
        assertTrue("the form was scrolled", scrolled < atFirst - 30.dp)
        // Not a tap: the form's bar may stand over the link by now.
        link.performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithTag("toolboxIssue.page").assertDoesNotExist()
        rule.onNodeWithTag("toolboxLibrary.back").performClick()
        assertEquals(scrolled.value, top().value, 1f)
    }

    // MARK: Scheduled talks

    private val scheduled = HsScheduledTalks(
        "Scheduled Toolbox Talks", "No scheduled toolbox talks.",
        listOf(HsScheduledTalk(HsIssueView("I2", "Ladders", "T1", null, false, null, null, null, null, "scheduled", 3), "Ladders", "Scheduled for 17 Dec 2026, 08:00", "3 recipients")),
    )

    @Test fun aScheduledTalkOpensItsPage() {
        val opened = mutableListOf<String>()
        rule.setContent { ScheduledTalksContent(scheduled, onClose = {}, onOpen = { opened += it.id }) }
        rule.onNodeWithText("Scheduled Toolbox Talks").assertIsDisplayed()
        rule.onNodeWithText("Scheduled for 17 Dec 2026, 08:00").assertIsDisplayed()
        rule.onNodeWithText("3 recipients").assertIsDisplayed()
        rule.onNodeWithTag("toolboxScheduled.talk.I2").performClick()
        assertEquals(listOf("I2"), opened)
    }

    @Test fun nothingScheduled() {
        rule.setContent { ScheduledTalksContent(scheduled.copy(talks = emptyList()), onClose = {}, onOpen = {}) }
        rule.onNodeWithText("No scheduled toolbox talks.").assertIsDisplayed()
    }

    // MARK: What a press came to

    @Test fun everyOutcomeIsSaid() {
        var end by mutableStateOf(ToolboxIssueEnd(ToolboxIssueOutcome.Refused("Choose a toolbox talk."), emptyList()))
        rule.setContent { ToolboxIssueOutcomeAlert(end, onClose = {}) }
        fun says(next: ToolboxIssueOutcome, words: String, rulebook: List<String> = emptyList()) {
            rule.runOnIdle { end = ToolboxIssueEnd(next, rulebook) }
            rule.onNodeWithTag("toolboxIssue.outcome").assertTextEquals(words)
        }
        says(ToolboxIssueOutcome.Refused("Choose a toolbox talk."), "Choose a toolbox talk.")
        says(ToolboxIssueOutcome.Offline("Connect to the internet to change this"), "Connect to the internet to change this")
        says(ToolboxIssueOutcome.RulesUnavailable, "Couldn't load the rules — try again")
        says(ToolboxIssueOutcome.Failed("Check your connection and try again."), "The talk was not sent. Check your connection and try again.")
        says(ToolboxIssueOutcome.Failed(""), "The talk was not sent. Try again.")
        // The rulebook's own sentences, one under the other; the screen adds none.
        says(ToolboxIssueOutcome.NobodyNew, "Nobody new.", listOf("Nobody new."))
        says(ToolboxIssueOutcome.Unconfirmed, "Not confirmed.", listOf("Not confirmed."))
        says(ToolboxIssueOutcome.Saved("I1", notTold = 2), "Two not told.", listOf("Two not told."))
        says(ToolboxIssueOutcome.AlreadySent("I1", addedNow = true, notTold = 1), "Already sent.\n\nOne not told.", listOf("Already sent.", "One not told."))
    }

    // MARK: Phone conditions

    @Test fun theIssuePageStaysUsableUnderEachCondition() {
        form = form.copy(talk = ladders, chosen = listOf("U-1"), scheduled = true)
        rule.showUnderEachCondition(content = { ToolboxIssueContent(form, pageFor(form), false, actions) }) { condition ->
            reach("toolboxIssue.viewLibrary").assertUsable()
            reach("toolboxIssue.schedule").assertUsable()
            rule.textOf("toolboxIssue.goesLive").assertTextNotCut()
            reach("toolboxIssue.people.Glazier")
            rule.onNodeWithTag("toolboxIssue.person.U-2").assertUsable()
            rule.assertTextsNotCut("toolboxIssue.person.U-2")
            reach("toolboxIssue.issuer").assertUsable()
            // With large text the button is the end of the page, not a bar over it.
            if (condition.fontScale > 1.3f) reach("toolboxIssue.footer")
            rule.onNodeWithTag("toolboxIssue.send").assertUsable()
            rule.textOf("toolboxIssue.send").assertTextNotCut()
        }
    }

    /** A trade beside "Select all" and a person's name beside "Live": those go under where a word would be split. */
    @Test fun aLongNameAndTradeAreWholeUnderEachCondition() {
        val long = ToolboxPeopleGroup("Groundworker", listOf(ToolboxPerson("U-2", "Christopher Harrington", "Groundworker", true)))
        val page = issuePage.copy(people = people.copy(groups = listOf(long), eligibleUserIds = listOf("U-2")))
        rule.showUnderEachCondition(content = { ToolboxIssueContent(form, pageFor(form, page), false, actions) }) { _ ->
            reach("toolboxIssue.group.Groundworker.title").assertUsable().assertTextNotCut()
            rule.textOf("toolboxIssue.group.Groundworker").assertTextNotCut()
            reach("toolboxIssue.people.Groundworker")
            rule.onNodeWithTag("toolboxIssue.person.U-2").assertUsable()
            for (words in listOf("name", "live")) rule.onNodeWithTag("toolboxIssue.person.U-2.$words", useUnmergedTree = true).assertUsable().assertTextNotCut()
        }
    }

    @Test fun theLibraryStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = { ToolboxLibraryContent(form, pageFor(form), actions, onClose = {}, onPick = {}) }) { _ ->
            reach("toolboxLibrary.search", "toolboxLibrary.page").assertUsable()
            reach("toolboxLibrary.talk.TBT-ELE-001", "toolboxLibrary.page").assertUsable()
            rule.assertTextsNotCut("toolboxLibrary.talk.TBT-ELE-001")
        }
    }

    @Test fun theScheduledPageStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = { ScheduledTalksContent(scheduled, onClose = {}, onOpen = {}) }) { _ ->
            reach("toolboxScheduled.talk.I2", "toolboxScheduled.page").assertUsable()
            rule.assertTextsNotCut("toolboxScheduled.talk.I2")
        }
    }
}
