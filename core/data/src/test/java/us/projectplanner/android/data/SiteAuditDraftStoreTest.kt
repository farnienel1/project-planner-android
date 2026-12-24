package us.projectplanner.android.data

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** New site audits kept on the phone ([SiteAuditDraftStore]): whole after a restart, each person's own, and gone when removed. */
class SiteAuditDraftStoreTest {
    private val folder = Files.createTempDirectory("site-audit-drafts").toFile()
    private val pat = SiteAuditDraftOwner("u1", "org1")

    @After fun clear() { folder.setWritable(true); folder.deleteRecursively() }

    private fun store() = SiteAuditDraftStore({ folder })
    private fun draft(id: String, at: Long = 1) = SiteAuditDraft(id, "General", "2026-12-24", "Pat Paye", updatedAtMs = at)

    @Test fun aDraftIsReadBackWholeByANewStore() = runTest {
        val picked = File.createTempFile("pick", ".jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val name = store().addPhoto(pat, "A1", "I1", picked)!!
        assertFalse("the picked copy moved into the draft", picked.exists())
        val item = SiteAuditDraftItem("I1", name, "wall.png", "image/png", 7, 0, "Crack", "Fill it", "Bo", "Hall", "North", "https://files.test/x", "organizations/org1/x")
        val full = draft("A1").copy(job = SiteAuditDraftJob("p1", "smallWorks", "S-1", "Kiosk"), customTitle = "Snags", items = listOf(item), nextPlace = 1, createdAtMs = 5, submittedAtMs = 6)
        assertTrue(store().save(pat, full))
        assertEquals(full, store().load(pat, "A1"))
        assertEquals(3, store().photo(pat, "A1", item.photo).length())
    }

    @Test fun photosOfAnAuditNeverKeptAreSweptNotTheDrafts() = runTest {
        val store = store()
        fun picked() = File.createTempFile("pick", ".jpg")
        store.save(pat, draft("A1"))
        val kept = store.addPhoto(pat, "A1", "I1", picked())!!
        val lost = store.addPhoto(pat, "A2", "I2", picked())!!
        store.sweep(pat, System.currentTimeMillis() - 60_000)
        assertTrue("picked just now", store.photo(pat, "A2", lost).exists())
        store.sweep(pat, System.currentTimeMillis() + 60_000)
        assertFalse(store.photo(pat, "A2", lost).exists())
        assertTrue(store.photo(pat, "A1", kept).exists())
    }

    @Test fun lastWorkedOnFirstAndOnlyThisPersonsInThisOrganisation() = runTest {
        val store = store()
        store.save(pat, draft("A1", 1))
        store.save(pat, draft("A2", 2))
        store.save(pat.copy(organizationId = "org2"), draft("A3"))
        // An id that would climb out of its folder stays inside its own.
        store.save(SiteAuditDraftOwner("../p-u1", "org1"), draft("A4"))
        assertEquals(listOf("A2", "A1"), store.drafts(pat).first().map { it.id })
        assertEquals(3, store.count("u1"))
        store.removeAll("u1")
        assertEquals(0, store.count("u1"))
        assertEquals(1, store.count("../p-u1"))
    }

    @Test fun aDraftDeletedMeanwhileIsNotBroughtBack() = runTest {
        val store = store()
        store.save(pat, draft("A1"))
        store.remove(pat, "A1")
        assertNull(store.update(pat, "A1") { it.copy(customTitle = "late") })
        assertEquals(emptyList<SiteAuditDraft>(), store.drafts(pat).first())
    }

    @Test fun aDamagedDraftNeverHidesTheOthers() = runTest {
        val store = store()
        store.save(pat, draft("A1"))
        store.save(pat, draft("A2"))
        folder.walkTopDown().first { it.name == "draft.json" && "d-A1" in it.path }.writeText("{ half")
        assertEquals(listOf("A2"), store.drafts(pat).first().map { it.id })
    }

    /** A phone with no room (here: a folder that is a file) answers no; nothing throws. */
    @Test fun aPhoneThatCannotKeepItSaysSo() = runTest {
        val full = File(folder, "full").apply { writeText("not a folder") }
        assertFalse(SiteAuditDraftStore({ full }).save(pat, draft("A1")))
        assertNull(SiteAuditDraftStore({ full }).load(pat, "A1"))
    }
}
