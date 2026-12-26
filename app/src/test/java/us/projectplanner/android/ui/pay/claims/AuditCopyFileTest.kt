package us.projectplanner.android.ui.pay.claims

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.ui.files.SignedOutFiles
import java.nio.file.Files

/**
 * Each site audit copy gets its own file ([auditCopyFile]): the same audit picked twice, or in two forms, never shares
 * one, so removing one piece of evidence deletes only its own copy.
 */
class AuditCopyFileTest {
    @Test
    fun theSameAuditPickedTwiceGetsTwoFilesAndDeletingOneKeepsTheOther() {
        val dir = Files.createTempDirectory("claims").toFile().apply { deleteOnExit() }
        val first = auditCopyFile(dir, "audit1").apply { writeText("one") }
        val second = auditCopyFile(dir, "audit1").apply { writeText("two") }
        assertNotEquals(first, second)
        assertTrue(first.name.startsWith("site-audit-audit1-") && first.name.endsWith(".pdf"))
        first.delete()
        assertTrue(second.exists())
        assertEquals("two", second.readText())
        second.delete()
    }

    @Test
    fun aMissingOrOddIdStillGivesAFileInsideTheFolder() {
        val dir = Files.createTempDirectory("claims").toFile().apply { deleteOnExit() }
        val nested = java.io.File(dir, "claims")
        val none = auditCopyFile(nested, null)
        val odd = auditCopyFile(nested, "../x")
        assertEquals(nested, none.parentFile)
        assertEquals(nested, odd.parentFile)
        assertTrue(none.name.startsWith("site-audit-copy-"))
        none.delete()
        odd.delete()
    }

    /** Known issue #78 (6): a shared audit has the iPhone's and the website's file name, each in a folder of its own. */
    @Test
    fun aSharedAuditIsNamedByItsDay() {
        val dir = Files.createTempDirectory("viewer").toFile()
        fun named(date: String?) = personalAuditPdfFile(dir, JsonObject(mapOf("id" to JsonPrimitive("a1"), "date" to JsonPrimitive(date))))
        val first = named("2026-12-08").apply { writeText("one") }
        val second = named("2026-12-08").apply { writeText("two") }
        assertEquals("personal-site-audit-2026-12-08.pdf", first.name)
        assertEquals(first.name, second.name)
        assertEquals("one", first.readText())
        assertEquals("no date", "personal-site-audit-audit.pdf", named("").name)
        assertEquals("personal-site-audit-audit.pdf", named(null).name)
        assertEquals("never outside its folder", "personal-site-audit-x.pdf", named("../x").name)
        assertTrue("goes when its person signs out", first.parentFile!!.name.let { folder -> SignedOutFiles.VIEWER_FILES.any(folder::startsWith) })
        dir.deleteRecursively()
    }
}
