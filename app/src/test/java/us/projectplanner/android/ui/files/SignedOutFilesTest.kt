package us.projectplanner.android.ui.files

import java.io.File
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The pay reports and picked files in the temporary folder go with the account ([SignedOutFiles]). */
class SignedOutFilesTest {
    @get:Rule val temp = TemporaryFolder()
    private val cache get() = File(temp.root, "cache")

    private val theirs = listOf(
        "overtime/1f/Overtime.pdf", "viewer/price-work-Ada-2026-11-01-2026-11-30.pdf", "viewer/expenses-Ada-2026-11-01-2026-11-30.pdf",
        "attachments/a.jpg", "claims/b.jpg", "company-logo-picks/c.png", "compliance-picks/d.pdf", "health-safety/e.pdf", "personalAudits/f.jpg",
        "profile-photo/g.jpg", "qualification-certificates/h/card.pdf", "siteAudits/i.jpg", "subcontractor-documents/j.pdf",
    )

    /** Beside them: a file open in a viewer, and an audit in progress with its photo (`SiteAuditDraftStore`), which stay. */
    private val others = listOf("cache/viewer/view-1.pdf", "files/site-audit-drafts/ada/audit-1/photo.jpg")

    private fun write() {
        (theirs.map { File(cache, it) } + others.map { File(temp.root, it) }).forEach { it.parentFile!!.mkdirs(); it.writeText("x") }
    }

    private fun left() = temp.root.walk().filter { it.isFile }.map { it.relativeTo(temp.root).invariantSeparatorsPath }.toSet()

    private val all = theirs.map { "cache/$it" }.toSet() + others

    /** Each `emit` comes back only when what it says has been dealt with, so nothing here waits for a clock. */
    @Test fun theyGoWhenSomebodySignsOutAndNotAtAppStart() = runBlocking {
        write()
        val uid = flow {
            // Android closed the app behind the camera: nobody has been read yet, and the form still needs its files.
            emit(null)
            assertEquals("at app start", all, left())
            emit("ada")
            assertEquals("signed in", all, left())
            emit(null)
            assertEquals("signed out", others.toSet(), left())
        }
        SignedOutFiles.clearWithTheAccount(uid, cache)
    }

    @Test fun theyGoWhenSomebodyElseIsSignedInInstead() = runBlocking {
        write()
        val uid = flow {
            emit("ada")
            emit("ada")
            assertEquals("the same person", all, left())
            emit("bob")
            assertEquals(others.toSet(), left())
        }
        SignedOutFiles.clearWithTheAccount(uid, cache)
    }

    @Test fun nothingThereIsNoProblem() = runBlocking { SignedOutFiles.clearWithTheAccount(flow { emit("ada"); emit(null) }, cache) }

    /** A new folder in the temporary folder is either cleared with the account or known not to need it. */
    @Test fun everyTemporaryFolderIsAccountedFor() {
        val named = File("src/main").walk().filter { it.extension == "kt" }
            .flatMap { Regex("""cacheDir, "([\w-]+)"""").findAll(it.readText()).map { found -> found.groupValues[1] } }.toSet()
        assertTrue("no folder was read", named.size > 5)
        // viewer: each kind of file has its own clean-up; compliance-zip: emptied as each zip ends; catalogue: price lists.
        assertEquals(emptySet<String>(), named - SignedOutFiles.FOLDERS.toSet() - setOf("viewer", "compliance-zip", "catalogue"))
    }
}
