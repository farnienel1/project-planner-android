package us.projectplanner.android.ui.applock

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A box that opens by itself, on a save's answer, waits while the app lock covers the app ([LocalAppLockCovering]), and so does
 * the phone's share sheet for a file just made, or its browser for a link just fetched ([ShareOnceUnlocked]). Read from the
 * sources, so a new one is held to it too (a box: one with such a name); `AppLockDeferralTest` shows it on the phone.
 */
class AnswersWaitForTheLockTest {
    private val box = Regex("""^(?:internal |private )?fun (\w+)\(""", RegexOption.MULTILINE)

    /** The names such boxes go by, then those named another way. */
    private val byName = Regex("""\w*(AlertDialog|OutcomeAlert|DoneAlert|NotSaved|NotSavedDialog)""")
    private val others = setOf(
        "JobTypeAlert", "EntryFormWaiting", "EntryFormGone", "BookingRemovalDialog", "TimesheetRebuildQuestion", "RowResetDialog",
        "ManageUsersDeleteNotice", "UploadResult", "ProgressOverlay", "ToolboxTalkPdfOutcome",
        "OwnDocumentDialogs", "MissingPhotosQuestion",
    )

    /** What holds such a box among other things, and checks the lock for that box alone. */
    private val holdOne = setOf(
        "AddUserContent", "AnnualLeaveContent", "MaterialSendListContent", "MyScheduleContent", "OwnLeaveChangeOverlays", "PayQuestionDialog",
        "RowDeleteDialogs", "SiteMapContent",
    )

    @Test fun everyBoxThatOpensOnAnAnswerWaits() {
        // `components/AlertDialog.kt` is the frame of every box, not a box that opens by itself.
        val found = File("src/main").walk().filter { it.extension == "kt" && it.name != "AlertDialog.kt" }.flatMap { file ->
            val source = file.readText()
            // Each function alone: to its last line, or to the next function where it is one expression and has no such line.
            box.findAll(source).toList().let { all -> all.zip(all.drop(1).map { it.range.first } + source.length) }
                .map { (its, next) -> its.groupValues[1] to source.substring(its.range.first, next).substringBefore("\n}\n") }
        }.filter { (name, _) -> byName.matches(name) || name in others || name in holdOne }.toList()
        assertTrue("${found.size} found", found.size >= 40)
        assertEquals("renamed or gone", emptySet<String>(), others + holdOne - found.map { it.first }.toSet())
        assertEquals(emptyList<String>(), found.filter { (_, body) -> "LocalAppLockCovering.current" !in body }.map { it.first }.sorted())
    }

    /** What an effect calls to open the share sheet: `shareViewerFile(context, …)`, `OvertimeReportPdf.share(context, …)`; the browser; or another app. */
    private val opensSheet = Regex("""(share\w*|openSafeLink)\(context|\bonOpen\(""", RegexOption.IGNORE_CASE)

    /** The first `{ … }` from [from] on. */
    private fun block(source: String, from: Int): String {
        val open = source.indexOf('{', from)
        var depth = 0
        for (i in open until source.length) {
            if (source[i] == '{') depth++
            if (source[i] == '}' && --depth == 0) return source.substring(open, i + 1)
        }
        return source.substring(open)
    }

    /** No page opens the share sheet or the browser from an effect of its own; the catalogue's, one file after another, checks the lock itself. */
    @Test fun everyFileMadeWaitsToBeShared() {
        val sources = File("src/main").walk().filter { it.extension == "kt" }.associate { it.path to it.readText() }
        fun bodies(call: String) = sources.flatMap { (path, source) ->
            Regex("""(?<!fun )\b$call\(""").findAll(source).map { File(path).name to block(source, it.range.last) }.toList()
        }.filter { (_, body) -> opensSheet.containsMatchIn(body) }
        assertEquals(listOf("CatalogueCsvScreens.kt"), bodies("LaunchedEffect").map { it.first })
        assertTrue("if (!covering)" in bodies("LaunchedEffect").single().second)
        val waiting = bodies("ShareOnceUnlocked")
        assertTrue("${waiting.size} found", waiting.size >= 14)
    }
}
