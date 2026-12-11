package us.projectplanner.android.ui.pay.claims

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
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
}
