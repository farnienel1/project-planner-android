package us.projectplanner.android.data

import java.io.File
import java.io.SyncFailedException
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

    /** What waits for the person's other companies, each with whose it is, whatever its id is made of (known issue #1391). */
    @Test fun whatWaitsForAnotherOrganisationSaysWhichOne() = runTest {
        val store = store()
        val other = pat.copy(organizationId = "Ünit/4 & Co+%")
        store.save(pat, draft("A1").copy(submittedAtMs = 1))
        store.save(pat.copy(organizationId = "org2"), draft("A2").copy(submittedAtMs = 9))
        store.save(other, draft("A3").copy(submittedAtMs = 3))
        store.save(other, draft("A4"))
        store.save(SiteAuditDraftOwner("u2", "org3"), draft("A5").copy(submittedAtMs = 1))
        val found = store.submittedElsewhere(pat)
        assertEquals("first submitted first, no draft and nobody else's", listOf(other to "A3", pat.copy(organizationId = "org2") to "A2"), found)
        assertEquals("A3", store.load(found.first().first, "A3")?.id)
        assertEquals(listOf("A3", "A1"), store.submittedElsewhere(pat.copy(organizationId = "org2")).map { it.second }.sortedDescending())
    }

    @Test fun aDraftDeletedMeanwhileIsNotBroughtBack() = runTest {
        val store = store()
        store.save(pat, draft("A1"))
        store.remove(pat, "A1")
        assertNull(store.update(pat, "A1") { it.copy(customTitle = "late") })
        assertEquals(emptyList<SiteAuditDraft>(), store.drafts(pat).first())
    }

    /** A save or a Multi-add photo still on its way when the draft is deleted, or its person signs out. */
    @Test fun aRemovedDraftIsNeverBroughtBack() = runTest {
        val store = store()
        fun picked() = File.createTempFile("pick", ".jpg").apply { deleteOnExit() }
        val removals = listOf<suspend (String) -> Unit>({ store.remove(pat, it) }, { store.removeAll("u1") })
        for ((n, removal) in removals.withIndex()) {
            val id = "A$n"
            store.save(pat, draft(id))
            val multiAdd = Job()
            store.adding(id, multiAdd)
            removal(id)
            assertTrue("Multi-add stops", multiAdd.isCancelled)
            assertFalse(store.save(pat, draft(id)))
            assertNull(store.addPhoto(pat, id, "I1", picked()))
            assertEquals(emptyList<SiteAuditDraft>(), store.drafts(pat).first())
            assertTrue("no folder left behind", folder.walk().none { it.name == "d-$id" })
        }
        assertTrue("another draft is kept as before", store.save(pat, draft("B1")))
    }

    /** The last good copy is never deleted to make room for the new one (here an empty folder stands in for it: a rename onto it fails). */
    @Test fun aSaveThatCannotFinishLeavesTheLastCopy() = runTest {
        val store = store()
        store.save(pat, draft("A1"))
        val last = folder.walk().first { it.name == "draft.json" }
        last.delete()
        last.mkdir()
        assertFalse(store.save(pat, draft("A1")))
        assertTrue(last.exists())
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

    /** Known issue #1730: a kept copy is on the disk before it takes the old one's place; one that does not reach it leaves the old one. */
    @Test fun aCopyIsOnTheDiskBeforeItTakesTheOldOnesPlace() = runTest {
        store().save(pat, draft("A1"))
        val place = folder.walkTopDown().first { it.name == "draft.json" }
        var full = false
        val seen = mutableListOf<Pair<Boolean, Boolean>>()
        val store = SiteAuditDraftStore({ folder }, Dispatchers.Unconfined) {
            if (full) throw SyncFailedException("No space left on device")
            seen += ("\"updatedAtMs\":2" in place.readText()) to ("\"updatedAtMs\":2" in File(place.path + ".tmp").readText())
        }
        assertTrue(store.save(pat, draft("A1", at = 2)))
        assertEquals("the old one still there, the new one whole", listOf(false to true), seen)
        full = true
        assertFalse(store.save(pat, draft("A1", at = 3)))
        assertEquals(2L, store.load(pat, "A1")!!.updatedAtMs)
    }
}
