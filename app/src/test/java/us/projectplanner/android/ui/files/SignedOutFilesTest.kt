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
        "overtime/1f/Overtime.pdf", "catalogue/Catalogue.csv", "viewer/price-work-Ada-2026-11-01-2026-11-30.pdf", "viewer/expenses-Ada-2026-11-01-2026-11-30.pdf",
        "attachments/a.jpg", "claims/b.jpg", "company-logo-picks/c.png", "compliance-picks/d.pdf", "health-safety/e.pdf", "personalAudits/f.jpg",
        "profile-photo/g.jpg", "qualification-certificates/h/card.pdf", "siteAudits/i.jpg", "subcontractor-documents/j.pdf",
        "viewer/site-audit-1f/Site audit.pdf", "viewer/site-audit-a1-123.pdf", "viewer/variations-1f/Variations.xlsx", "viewer/schedule-1f/week.ics",
        "viewer/view-1f.pdf", "compliance-zip/compliance-zip-1f/part-0",
        "viewer/photo-1f.jpg", "viewer/claim-photo-1f.jpg", "viewer/audit-photo-1f.jpg", "viewer/profile-photo-1f.jpg", "viewer/profile-upload-1f.jpg",
    )

    /**
     * Beside them: files being shared, a compliance zip among them, a Weekly report (its own clean-up), and an audit in progress with
     * its photo (`SiteAuditDraftStore`), which stay.
     */
    private val others = listOf(
        "cache/viewer/share-1f/Plan.pdf", "cache/viewer/compliance-1f/Compliance.zip", "cache/viewer/weekly-report-1f/Report.pdf",
        "files/site-audit-drafts/ada/audit-1/photo.jpg",
    )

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
        val constant = Regex("""const val (\w+) = "([\w-]+)"""")
        val sources = listOf("src/main", "../core/data/src/main").flatMap { File(it).walk() }.filter { it.extension == "kt" }.map { it.readText() }
        val anywhere = sources.flatMap { constant.findAll(it) }.associate { it.groupValues[1] to it.groupValues[2] }
        // Named in place, or by a constant: this file's own first, else another's (`StoredFileFetcher.VIEWER_FOLDER`).
        val named = sources.flatMap { source ->
            val here = constant.findAll(source).associate { it.groupValues[1] to it.groupValues[2] }
            Regex("""cacheDir, (?:"([\w-]+)"|(?:\w+\.)*([A-Z][A-Z_]+)\b)""").findAll(source).map { found ->
                val (folder, name) = found.destructured
                folder.ifEmpty { here[name] ?: anywhere[name] ?: "$name, which this test cannot read" }
            }
        }.toSet()
        assertTrue("no folder was read", named.size > 5)
        assertTrue("a folder named by a constant is read too: $named", "profile-photo" in named && "viewer" in named)
        // viewer: cleared by name (`VIEWER_FILES`, the Weekly report, the toolbox talks), the files made to be shared once an
        // hour old: this test does not see a new kind of file there.
        assertEquals(emptySet<String>(), named - SignedOutFiles.FOLDERS.toSet() - "viewer")
    }

    /** What goes from the viewers' folder is known by its name: a page that names its file another way must say so here too. */
    @Test fun theViewersFilesStillHaveTheseNames() {
        val sources = listOf("src/main", "../core/data/src/main").flatMap { File(it).walk() }
            .filter { it.extension == "kt" && it.name != "SignedOutFiles.kt" }.map { it.readText() }
        assertEquals(emptyList<String>(), SignedOutFiles.VIEWER_FILES.filter { name ->
            // An audit copy is named by its audit, every other file by a new id: "photo-" is also a key in a list.
            sources.none { "\"$name\${UUID" in it }
        })
    }
}
