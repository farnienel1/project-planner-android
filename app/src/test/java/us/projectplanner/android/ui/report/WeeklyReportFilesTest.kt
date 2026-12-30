package us.projectplanner.android.ui.report

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import us.projectplanner.android.data.WeeklyReport
import us.projectplanner.android.rulebook.WeeklyReportWords
import us.projectplanner.android.rulebook.WeeklyReportWorkbookSheet
import java.io.File

/** A Weekly report's files hold everyone's pay: none stays on the phone longer than an hour, or past a sign-out. */
class WeeklyReportFilesTest {
    @get:Rule val temp = TemporaryFolder()
    private val folder get() = temp.root
    private val hour = 60 * 60 * 1000L

    private fun file(name: String, modified: Long) = File(folder, name).apply {
        if ("weekly" in name) { mkdirs(); File(this, "WeeklyReport.pdf").writeText("pay") } else writeText("other")
        setLastModified(modified)
    }

    @Test fun makingAReportRemovesWhatIsOlderThanAnHour() = runBlocking {
        val now = 1_800_000_000_000L
        file("weekly-report-old", now - hour - 1_000)
        file("weekly-report-fresh", now - hour + 60_000)
        val report = WeeklyReport(
            "2026-11-16", "2026-11-22", "Raccord", "", "", "", emptyList(), listOf(WeeklyReportWorkbookSheet("Weekly Report", listOf(20.0), emptyList())), "0.00",
            WeeklyReportWords.entries.associateWith { it.name }, "WeeklyReport-20261116.pdf", "WeeklyReport-20261116.xlsx",
        )
        val excel = CacheWeeklyReportFiles({ now }) { folder }.make(report).excel as ReportFile.Made
        assertTrue(excel.file.exists())
        assertEquals(setOf("weekly-report-fresh", excel.file.parentFile!!.name), folder.list()!!.toSet())
    }

    @Test fun signingOutRemovesEveryReportAndNothingElse() = runBlocking {
        val uid = MutableStateFlow<String?>("ada")
        file("weekly-report-1", System.currentTimeMillis())
        file("view-2", System.currentTimeMillis())
        val watching = launch { CacheWeeklyReportFiles.clearWhenSignedOut(uid) { folder } }
        uid.subscriptionCount.first { it > 0 }
        yield()
        assertEquals("while signed in they stay", setOf("weekly-report-1", "view-2"), folder.list()!!.toSet())
        uid.value = null
        withTimeout(5_000) { while (File(folder, "weekly-report-1").exists()) yield() }
        assertEquals(listOf("view-2"), folder.list()!!.toList())
        watching.cancel()
    }

    /** Known issue #1172: Open hands over the made file and its type; one the phone has cleared goes to no app. */
    @Test fun openHandsTheFileToThePhonesOwnApp() {
        val made = ReportFile.Made(file("Report.pdf", 1_800_000_000_000L), "application/pdf", failed = "gone")
        val asked = mutableListOf<Pair<String, String>>()
        assertEquals(ReportOpened.Yes, made.openWith { file, type -> asked += file.name to type; true })
        assertEquals("no app for it", ReportOpened.NoApp, made.openWith { file, type -> asked += file.name to type; false })
        assertEquals(List(2) { "Report.pdf" to "application/pdf" }, asked)
        made.file.delete()
        assertEquals(ReportOpened.Gone, made.openWith { _, _ -> error("no app is asked") })
    }
}
