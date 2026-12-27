package us.projectplanner.android.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Known issues #1552 and #1554: that a form can say it is unsaved ([ReportUnsaved], `UnsavedLeaveGuard`'s `stillUnsaved`) is of no
 * use until its page passes it on, which only shows in the page's own code.
 */
class DraftsReportedTest {
    private val ui = "src/main/java/us/projectplanner/android/ui"

    /** [file]'s composable [name], up to the next function. */
    private fun page(file: String, name: String): String {
        val text = File("$ui/$file").readLines().filterNot { it.trimStart().startsWith("//") }.joinToString("\n")
        val start = text.indexOf("fun $name(")
        assertTrue("$name was found", start >= 0)
        return text.substring(start).split(Regex("""\n(?:@Composable|(?:private |internal )?fun |/\*\*)"""), limit = 2).first()
    }

    @Test fun everyPageWithAFormThatAsksOnCancelReportsIt() {
        val pages = listOf(
            Triple("tasks/TasksScreens.kt", "TasksHubScreen", "ReportTaskForm(c, filled)"),
            Triple("tasks/TasksScreens.kt", "JobTasksScreen", "ReportTaskForm(c, filled)"),
            Triple("tasks/TasksScreens.kt", "TaskPageHost", "ReportTaskForm(c, filled)"),
            Triple("qualifications/QualificationsEditorScreen.kt", "MyQualificationsScreen", "KeepPresses(viewModel)"),
            Triple("qualifications/QualificationsEditorScreen.kt", "QualificationsHubScreen", "KeepPresses(mine)"),
            Triple("qualifications/QualificationsEditorScreen.kt", "PersonQualificationsScreen", "KeepPresses(viewModel, personId)"),
        )
        assertEquals(emptyList<String>(), pages.filter { (file, name, call) -> call !in page(file, name) }.map { it.second })
    }

    /** The rest of a page is its content, drawn in the screen tests, where `stillUnsaved` has a default. */
    @Test fun everyPageWithASaveButtonSaysWhetherItIsStillUnsaved() {
        val pages = listOf(
            Triple("profile/MyProfileScreen.kt", "MyProfileScreen", "stillUnsaved = { viewModel.hasDraft }"),
            Triple("notifications/MyNotificationsScreen.kt", "MyNotificationsScreen", "stillUnsaved = { viewModel.unsaved }"),
            Triple("settings/ChangePasswordScreen.kt", "ChangePasswordScreen", "stillUnsaved = { viewModel.form.value.dirty }"),
            Triple("orgsettings/OrgSettingsScreens.kt", "OrgSettingsPageScreen", "OrgSettingsPage(section, session, viewModel.editor,"),
            Triple("orgsettings/OrgSettingsScreens.kt", "OrgSettingsPage", "stillUnsaved = { e.unsaved(section.save) }"),
        )
        assertEquals(emptyList<String>(), pages.filter { (file, name, call) -> call !in page(file, name) }.map { it.second })
    }
}
