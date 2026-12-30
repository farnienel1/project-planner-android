package us.projectplanner.android.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.DeadlinePerson
import us.projectplanner.android.data.ExcludablePerson
import us.projectplanner.android.data.SiteAuditBrowse
import us.projectplanner.android.data.SiteAuditJob
import us.projectplanner.android.data.SiteMapUnplacedJob
import us.projectplanner.android.data.SuperAdminChange
import us.projectplanner.android.data.SuperAdminSuccessor
import us.projectplanner.android.data.TaskDraft
import us.projectplanner.android.ui.deadlines.DeadlineFormContent
import us.projectplanner.android.ui.deadlines.DeadlineSample
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.orgsettings.ExcludedUsersPicker
import us.projectplanner.android.ui.people.Card
import us.projectplanner.android.ui.people.PeopleCardLook
import us.projectplanner.android.ui.people.SuperAdminChoosing
import us.projectplanner.android.ui.people.SuperAdminDialogs
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.settings.SettingsCard
import us.projectplanner.android.ui.settings.SettingsCardLook
import us.projectplanner.android.ui.site.SiteAuditJobsContent
import us.projectplanner.android.ui.site.SiteMapActions
import us.projectplanner.android.ui.site.UnplacedList
import us.projectplanner.android.ui.tasks.PersonChoice
import us.projectplanner.android.ui.tasks.TaskFormUi
import us.projectplanner.android.ui.tasks.TaskPeopleContent

/**
 * The lists to pick from with 150 rows (known issue #1738): only what is on the screen is drawn, a row far down is reached and
 * stays ticked, a row given twice does not stop the app, and the card is the one it was, to the pixel ([cardRows]).
 */
@RunWith(AndroidJUnit4::class)
class LongListsContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    /** "001" to "150": in this order also where the page sorts by name. */
    private val numbers = (1..150).map { it.toString().padStart(3, '0') }

    private fun rowsDrawn(tag: Regex): Int =
        rule.onAllNodes(SemanticsMatcher("a row like $tag") { node -> node.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.let(tag::matches) == true })
            .fetchSemanticsNodes().size

    /** Some of them are drawn, and never all 150. */
    private fun assertOnlySomeAreDrawn(tag: Regex) {
        val drawn = rowsDrawn(tag)
        assertTrue("$drawn rows are drawn", drawn in 1..60)
    }

    private fun scrollTo(page: String, tag: String) = rule.onNodeWithTag(page).performScrollToNode(hasTestTag(tag))

    @Test fun aLongListOfJobsToAudit() {
        val jobs = numbers.map { SiteAuditJob("p$it", "projects", "P$it", "Site $it", "$it High Street") }
        val opened = mutableListOf<String>()
        rule.setContent { SiteAuditJobsContent(PageState.Ready(SiteAuditBrowse(jobs + jobs.first(), mapOf("all" to 151))), "projects", onBack = {}, onOpen = { opened += it }) }
        assertOnlySomeAreDrawn(Regex("siteAuditJobs\\.row\\..*"))
        scrollTo("siteAuditJobs.page", "siteAuditJobs.row.p150")
        rule.onNodeWithTag("siteAuditJobs.row.p150").assertIsDisplayed().performClick()
        assertEquals(listOf("p150"), opened)
        assertOnlySomeAreDrawn(Regex("siteAuditJobs\\.row\\..*"))
    }

    @Test fun aLongListOfPeopleForATask() {
        val people = numbers.map { PersonChoice("op$it", "Person $it", "p$it@example.test", "Plumber") }
        var ui by mutableStateOf(TaskFormUi(
            editingId = null, draft = TaskDraft(title = "Fit lights"), opened = TaskDraft(), jobLine = "", managers = listOf(PersonChoice("m1", "Max Field")), operatives = people + people.last(),
            priorities = emptyList(), statuses = emptyList(), limits = emptyMap(), copy = emptyMap(),
        ))
        rule.setContentWithoutKeyboard {
            TaskPeopleContent(ui, onTogglePerson = { _, id -> ui = ui.copy(draft = ui.draft.copy(operativeIds = if (id in ui.draft.operativeIds) ui.draft.operativeIds - id else ui.draft.operativeIds + id)) }, onDone = {})
        }
        val rows = Regex("taskForm\\.operative\\.[0-9]+")
        rule.onNodeWithTag("taskForm.people.search").performTextInput("person")
        scrollTo("taskPeople.page", "taskForm.operative.148")
        rule.onNodeWithTag("taskForm.operative.148").assertTextEquals("Person 149", "Plumber · p149@example.test").assertIsOff().performClick()
        rule.onNodeWithTag("taskForm.operative.148").assertIsOn()
        assertOnlySomeAreDrawn(rows)
        // Up to the search box: its words and the keyboard are still there. Down again: still ticked, the next one still not.
        scrollTo("taskPeople.page", "taskForm.people.search")
        rule.onNodeWithTag("taskForm.people.search").assertTextContains("person").assertIsFocused()
        rule.onNodeWithTag("taskForm.operative.148").assertDoesNotExist()
        scrollTo("taskPeople.page", "taskForm.operative.147")
        rule.onNodeWithTag("taskForm.operative.147").assertIsOff()
        scrollTo("taskPeople.page", "taskForm.operative.148")
        rule.onNodeWithTag("taskForm.operative.148").assertIsOn()
        assertEquals(listOf("op149"), ui.draft.operativeIds)
        // The one given twice is drawn twice, as before.
        scrollTo("taskPeople.page", "taskForm.operative.150")
        rule.onNodeWithTag("taskForm.operative.150").assertIsDisplayed()
    }

    @Test fun aLongListOfPeopleLeftOutOfAWarning() {
        val people = numbers.map { ExcludablePerson("u$it", "Person $it", "p$it@example.test", setOf("u$it")) }
        var excluded by mutableStateOf(numbers.map { "gone$it" } + "gone001")
        rule.setContentWithoutKeyboard { ExcludedUsersPicker(excluded, AccountLoad.Ready(people + people.first()), enabled = true, onChange = { excluded = it }, onBack = {}) }
        val page = "warningExcludedUsersPicker"
        assertOnlySomeAreDrawn(Regex("$page\\.removed\\.gone.*"))
        rule.onNodeWithTag("$page.search").performTextInput("person")
        scrollTo("$page.page", "$page.removed.gone150")
        rule.onNodeWithTag("$page.removed.gone150").assertIsOn().performClick()
        rule.onNodeWithTag("$page.removed.gone150").assertDoesNotExist()
        scrollTo("$page.page", "$page.row.u150")
        rule.onNodeWithTag("$page.row.u150").assertIsOff().performClick()
        rule.onNodeWithTag("$page.row.u150").assertIsOn()
        assertOnlySomeAreDrawn(Regex("$page\\.(row|removed)\\..*"))
        scrollTo("$page.page", "$page.search")
        rule.onNodeWithTag("$page.search").assertTextContains("person").assertIsFocused()
        scrollTo("$page.page", "$page.row.u150")
        rule.onNodeWithTag("$page.row.u150").assertIsOn()
        assertEquals("u150", excluded.last())
    }

    @Test fun aLongListOfPeopleForADeadline() {
        val live = numbers.map { DeadlinePerson("live$it", "Live $it", "On this job", isLive = true) }
        val extra = numbers.map { DeadlinePerson("x$it", "Person $it", "Bricklayer") }
        var ui by mutableStateOf(DeadlineSample.form().let { it.copy(people = live + live.first() + extra + extra.first(), fields = it.fields.copy(people = emptyList())) })
        rule.setContentWithoutKeyboard { DeadlineFormContent(ui, onClose = {}, onChange = { ui = ui.copy(fields = it) }, onStart = {}, onRefresh = {}, onSave = {}) }
        val rows = Regex("deadlineForm\\.person\\..*")
        scrollTo("deadlineForm.page", "deadlineForm.person.live150")
        rule.onNodeWithTag("deadlineForm.person.live150").performClick()
        scrollTo("deadlineForm.page", "deadlineForm.searchPeople")
        rule.onNodeWithTag("deadlineForm.searchPeople").performTextInput("person")
        assertOnlySomeAreDrawn(rows)
        scrollTo("deadlineForm.page", "deadlineForm.person.x150")
        rule.onNodeWithTag("deadlineForm.person.x150").assertIsOff().performClick()
        rule.onNodeWithTag("deadlineForm.person.x150").assertIsOn()
        assertOnlySomeAreDrawn(rows)
        // Everything above it on the form is as it was left, and the search box still has the keyboard.
        scrollTo("deadlineForm.page", "deadlineForm.name")
        rule.onNodeWithTag("deadlineForm.name").assertTextContains("1st fix")
        scrollTo("deadlineForm.page", "deadlineForm.searchPeople")
        rule.onNodeWithTag("deadlineForm.searchPeople").assertTextContains("person").assertIsFocused()
        // Somebody new on the job while the search is typed in: the box is still the same one.
        rule.runOnIdle { ui = ui.copy(people = listOf(DeadlinePerson("live000", "Live 000", "On this job", isLive = true)) + ui.people) }
        rule.onNodeWithTag("deadlineForm.searchPeople").assertTextContains("person").assertIsFocused()
        for (id in listOf("live150", "x150")) {
            scrollTo("deadlineForm.page", "deadlineForm.person.$id")
            rule.onNodeWithTag("deadlineForm.person.$id").assertIsOn()
        }
        assertEquals(listOf("live150", "x150"), ui.fields.people)
        scrollTo("deadlineForm.page", "deadlineForm.reminder")
        rule.onNodeWithTag("deadlineForm.reminder").assertIsOn()
    }

    @Test fun aLongListOfJobsWithNoPin() {
        val jobs = numbers.map { SiteMapUnplacedJob("j$it", "projects", "P$it", "Site $it", "", "No address", lookupFailed = false, canSetPin = true) }
        val asked = mutableListOf<String>()
        rule.setContent { UnplacedList(jobs + jobs.first(), SiteMapActions(onAskPin = { asked += it.id }), onClose = {}) }
        val rows = Regex("siteMap\\.unplaced\\.j[0-9]+")
        assertOnlySomeAreDrawn(rows)
        scrollTo("siteMap.unplaced", "siteMap.unplaced.j150.setPin")
        rule.onNodeWithTag("siteMap.unplaced.j150.setPin").performClick()
        assertEquals(listOf("j150"), asked)
        assertOnlySomeAreDrawn(rows)
    }

    @Test fun aLongListOfNextSuperAdmins() {
        val people = numbers.map { SuperAdminSuccessor("a$it", "Admin $it", "a$it@example.test") }
        val members = numbers.map { SuperAdminSuccessor("m$it", "Member $it", "m$it@example.test", makeAdmin = true) }
        val picked = mutableListOf<String>()
        val actions = object : SuperAdminChoosing {
            override fun pickSuperAdmin(successor: SuperAdminSuccessor) { picked += successor.id }
        }
        rule.setContent { SuperAdminDialogs(SuperAdminChange(people + people.first(), "", "", members + members.first()), picking = true, next = null, enabled = true, actions = actions, tag = "x") }
        val rows = Regex("x\\.superAdminPicker\\.person\\..*")
        assertOnlySomeAreDrawn(rows)
        for (id in listOf("a150", "m150")) {
            scrollTo("x.superAdminPicker.page", "x.superAdminPicker.person.$id")
            rule.onNodeWithTag("x.superAdminPicker.person.$id").performClick()
        }
        assertEquals(listOf("a150", "m150"), picked)
        assertOnlySomeAreDrawn(rows)
    }

    /** The card drawn row by row beside the card drawn whole, for each of the three cards and for one row alone. */
    @Test fun aCardDrawnRowByRowIsTheSameCard() {
        val rowInk = Color(0xFF3366CC)
        @Composable fun ColumnScope.Row(index: Int) = Box(Modifier.fillMaxWidth().height((48 + index * 3).dp)) {
            // Up to the card's own edge on the left, so that the corners cut it.
            Box(Modifier.width(60.dp).height(48.dp).background(rowInk))
        }
        val looks = listOf<Pair<CardLook, @Composable (@Composable ColumnScope.() -> Unit) -> Unit>>(
            CardLook() to { rows -> PPCard(content = rows) },
            CardLook(radius = 16.dp) to { rows -> PPCard(radius = 16.dp, content = rows) },
            SettingsCardLook to { rows -> SettingsCard(content = rows) },
            PeopleCardLook to { rows -> Card(content = rows) },
        )
        var shown by mutableStateOf(looks.first() to 1)
        rule.setContent {
            val (look, whole) = shown.first
            val count = shown.second
            Column(Modifier.background(PPInk.Page)) {
                Box(Modifier.testTag("whole")) {
                    whole {
                        repeat(count) { index ->
                            if (index > 0) RowDivider(14.dp)
                            Row(index)
                        }
                    }
                }
                LazyColumn(Modifier.testTag("rows")) { cardRows((0 until count).toList(), "row", { "$it" }, look, divider = { RowDivider(14.dp) }) { index, _ -> Row(index) } }
            }
        }
        for (look in looks) for (count in 1..3) {
            rule.runOnIdle { shown = look to count }
            val whole = rule.onNodeWithTag("whole").captureToImage().toPixelMap()
            val rows = rule.onNodeWithTag("rows").captureToImage().toPixelMap()
            assertSamePicture("${look.first} with $count", whole, rows)
        }
    }

    private fun assertSamePicture(what: String, whole: PixelMap, rows: PixelMap) {
        assertEquals("$what: the size", whole.width to whole.height, rows.width to rows.height)
        fun far(a: Color, b: Color) = maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue)) > 4f / 255f
        val other = (0 until whole.height).flatMap { y -> (0 until whole.width).filter { x -> far(whole[x, y], rows[x, y]) }.map { x -> x to y } }
        assertTrue("$what: ${other.size} pixels differ, as ${other.take(5)}", other.isEmpty())
    }

    @Test fun aRepeatedKeyIsNeverUsedTwice() {
        assertEquals(listOf("a", "a.1", "a.1.1", "b", "a.2"), ownKeys(listOf("a", "a", "a.1", "b", "a")))
    }
}
