package us.projectplanner.android.ui.applock

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A box that opens by itself, on a save's answer, waits while the app lock covers the app ([LocalAppLockCovering]). Read from
 * the sources, so a new one with such a name is held to it too; `AppLockDeferralTest` shows it on the phone.
 */
class AnswersWaitForTheLockTest {
    private val box = Regex("""^(?:internal |private )?fun (\w+)\(""", RegexOption.MULTILINE)

    /** The names such boxes go by, then those named another way. */
    private val byName = Regex("""\w*(AlertDialog|OutcomeAlert|DoneAlert|NotSaved|NotSavedDialog)""")
    private val others = setOf(
        "JobTypeAlert", "EntryFormWaiting", "EntryFormGone", "BookingRemovalDialog", "TimesheetRebuildQuestion", "RowResetDialog",
        "ManageUsersDeleteNotice", "UploadResult", "ToolboxTalkPdfOutcome",
    )

    @Test fun everyBoxThatOpensOnAnAnswerWaits() {
        val found = File("src/main").walk().filter { it.extension == "kt" }.flatMap { file ->
            val source = file.readText()
            box.findAll(source).filter { byName.matches(it.groupValues[1]) || it.groupValues[1] in others }
                .map { it.groupValues[1] to source.substring(it.range.first).substringBefore("\n}\n") }
        }.toMap()
        assertTrue("${found.size} found", found.size >= 29)
        assertEquals("renamed or gone", emptySet<String>(), others - found.keys)
        assertEquals(emptyList<String>(), found.filterValues { "LocalAppLockCovering.current" !in it }.keys.sorted())
    }
}
