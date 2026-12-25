package us.projectplanner.android.ui.site

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.R
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SiteAuditDraft
import us.projectplanner.android.data.SiteAuditDraftItem
import us.projectplanner.android.data.SiteAuditDraftJob
import us.projectplanner.android.data.SiteAuditDraftOwner
import us.projectplanner.android.data.SiteAuditDraftStore
import us.projectplanner.android.data.SiteAuditOpened
import us.projectplanner.android.data.SiteAuditSendState
import us.projectplanner.android.data.SiteAuditSending
import us.projectplanner.android.data.SiteAuditSubmit
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SiteAuditPhotoSpec

/**
 * A new site audit's form (parity A53) against hand-canned rulebook answers and the real store on a temporary folder: the
 * steps, the item editor, Multi-add, what is kept on the phone and when, and Submit. The real answers:
 * `SiteAuditRulesTest` (emulator); the send: `SiteAuditSenderTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SiteAuditCreateControllerTest {
    private class Engine(var silent: Boolean = false, var mayHide: Boolean = true, var photoSpec: Boolean = true, var photoStamp: Boolean = true) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            if (silent) return RuleAnswer.NoAnswer("silent")
            fun text(at: Int) = args[at].jsonPrimitive.content
            val answer: JsonElement = when (function) {
                "SITE_AUDIT_TYPES" -> JsonArray(listOf("Pre-Start", "General", "Variations", "Snags").map(::JsonPrimitive))
                "canSetSiteAuditVisibility" -> JsonPrimitive(mayHide)
                "siteAuditTypeChip" -> JsonPrimitive(text(0).ifEmpty { "General" })
                "SITE_AUDIT_FIELD_LABELS" -> JsonObject(mapOf("customTitle" to JsonPrimitive("Title (optional)"), "title" to JsonPrimitive("Title")))
                "dayKeyInOrganizationZone" -> JsonPrimitive("2026-12-24")
                "personSignatureName" -> JsonPrimitive("Pat Paye")
                "SITE_AUDIT_PHOTO_SPEC" -> if (photoSpec) JsonObject(mapOf("maxLongEdge" to JsonPrimitive(1280), "quality" to JsonPrimitive(0.72))) else return RuleAnswer.NoAnswer("no spec")
                "siteAuditPhotoStampText" -> if (photoStamp) JsonPrimitive("${text(0)} in ${text(1)}") else return RuleAnswer.NoAnswer("no stamp")
                "taskDateText" -> JsonPrimitive("text ${text(0)}")
                "siteAuditFieldCounter" -> text(1).length.let { n -> JsonObject(mapOf("label" to JsonPrimitive("$n / 10"), "over" to JsonPrimitive(n > 10), "blocksSave" to JsonPrimitive(n > 10 && args.getOrNull(2)?.jsonObject?.get("stored") != args[1]))) }
                else -> return RuleAnswer.NoAnswer("not canned: $function")
            }
            return RuleAnswer.Value(answer)
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private class Sending : SiteAuditSending {
        override val states: StateFlow<Map<String, SiteAuditSendState>> = MutableStateFlow(emptyMap())
        override val online: StateFlow<Boolean> = MutableStateFlow(true)
        val submitted = mutableListOf<SiteAuditDraft>()
        var answer: SiteAuditSubmit = SiteAuditSubmit.Kept
        var photo: UploadCheckResult = UploadCheckResult.Allowed("image/jpeg")
        override fun drafts(session: Session): Flow<List<SiteAuditDraft>> = MutableStateFlow(emptyList())
        /** As the rulebook: every photo needs a title. */
        override suspend fun problem(draft: SiteAuditDraft, changed: SiteAuditDraft?): Answered<String>? =
            Answered("Each photo needs a title before the audit can be saved.".takeIf { draft.items.any { it.title.isBlank() } })
        override suspend fun checkPhoto(source: UploadSource): UploadCheckResult = photo
        override suspend fun checkPhotoBeforeCopy(fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult? = null
        override suspend fun submit(session: Session, draft: SiteAuditDraft): SiteAuditSubmit = answer.also { submitted += draft }
        override fun retry(session: Session, id: String) = Unit
        override suspend fun discard(session: Session, id: String) = Unit
        /** What [openSaved] gives, and each change saved: the audit as it was opened, and as it is now. */
        var saved: SiteAuditOpened = SiteAuditOpened.Gone
        val changes = mutableListOf<Pair<SiteAuditDraft, SiteAuditDraft>>()
        var saving: CompletableDeferred<Unit>? = null
        override suspend fun openSaved(session: Session, id: String, kind: String): SiteAuditOpened = saved
        override suspend fun change(session: Session, opened: SiteAuditDraft, draft: SiteAuditDraft): SiteAuditSubmit {
            saving?.await()
            return answer.also { changes += opened to draft }
        }
    }

    private val folder = Files.createTempDirectory("site-audit-form").toFile()

    @After fun clear() { folder.deleteRecursively() }

    private val session = Session("u1", null, "org1", "Acme", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
    private val owner = SiteAuditDraftOwner(session)
    private val job = SiteAuditDraftJob("p1", "projects", "J-1", "High Street")

    private var made = 0

    /** [drawable] false: a photo the phone cannot draw. */
    private inner class Rig(test: TestScope, drawable: Boolean = true, kept: SiteAuditDraftStore? = null) {
        val engine = Engine()
        val sending = Sending()
        val store = kept ?: SiteAuditDraftStore({ folder }, StandardTestDispatcher(test.testScheduler))
        var now = 1_000L
        val drawnAt = mutableListOf<SiteAuditPhotoSpec>()
        val stamps = mutableListOf<String>()

        /** Set: a photo is not drawn again before this is done. */
        var drawing: CompletableDeferred<Unit>? = null
        /** What the app says once the page has closed. */
        var failed: LateReason? = null
        val form = SiteAuditCreateController(
            engine, sending, store, session, scope = test, persistIn = test,
            redraw = { file, spec, stamp -> drawing?.await(); drawnAt += spec; stamps += stamp; if (drawable) file.writeText("drawn again"); drawable },
            unreadable = "could not be read", photoNotKept = "photo not kept", photoTitle = "Photo item", nowMs = { now }, newId = { "id${++made}" },
            savedPhoto = { link -> File(link.substringAfter("//")).takeIf { "gone" !in link } },
            failed = { failed = it },
        )
        val ui get() = form.ui.value
        suspend fun kept() = store.drafts(owner).first()

        /** The open item's camera or library gives [source]. */
        fun photo(source: UploadSource) = form.itemPhoto(ui.item?.id) { source }
    }

    private fun picked(name: String = "camera.jpg"): UploadSource =
        UploadSource(File.createTempFile("pick", ".jpg").apply { deleteOnExit(); writeBytes(byteArrayOf(-1, -40)) }, name, null, photo = true)

    private fun TestScope.opened(drawable: Boolean = true, on: SiteAuditDraftJob? = job): Rig {
        val r = Rig(this, drawable)
        r.form.open(on)
        advanceUntilIdle()
        return r
    }

    private fun TestScope.withItem(title: String = "Door"): Rig {
        val r = opened()
        r.form.next()
        r.form.newItem()
        r.photo(picked())
        advanceUntilIdle()
        r.form.editItem { it.copy(title = title) }
        advanceUntilIdle()
        r.form.saveItem()
        advanceUntilIdle()
        return r
    }

    @Test fun aNewAuditStartsOnTheOrganisationsTodayWithTheirName() = runTest {
        val r = opened()
        val draft = r.ui.draft!!
        assertEquals(listOf("General", "2026-12-24", "Pat Paye"), listOf(draft.type, draft.date, draft.authorName))
        assertEquals("text 2026-12-24", r.ui.dateText)
        assertEquals(4, r.ui.types.size)
        assertTrue(r.ui.jobLocked)
        assertEquals("0 / 10", r.ui.counters["customTitle"]!!.label)
        // Nothing is kept before the first item (iOS `draftSnapshot`).
        r.form.edit { it.copy(customTitle = "Plant room") }
        advanceUntilIdle()
        assertTrue(r.kept().isEmpty())
    }

    @Test fun nextNeedsAJobAndPreviewAnItem() = runTest {
        val r = opened(on = null)
        assertFalse(r.ui.jobLocked)
        r.form.next()
        assertEquals(SiteAuditStep.Details, r.ui.step)
        r.form.edit { it.copy(job = job) }
        r.form.next()
        assertEquals(SiteAuditStep.Items, r.ui.step)
        r.form.next()
        assertEquals(SiteAuditStep.Items, r.ui.step)
        assertTrue(r.form.back())
        assertEquals(SiteAuditStep.Details, r.ui.step)
        assertFalse(r.form.back())
    }

    @Test fun anItemNeedsAPhotoAndATitleAndIsThenKeptOnThePhone() = runTest {
        val r = opened()
        r.form.next()
        r.now = 7_000L
        r.form.newItem()
        advanceUntilIdle()
        assertEquals("Pat Paye", r.ui.item!!.assignee)
        r.form.editItem { it.copy(title = "Door") }
        advanceUntilIdle()
        assertFalse("no photo yet", r.ui.canSaveItem)
        r.photo(picked())
        advanceUntilIdle()
        assertTrue(r.ui.canSaveItem)
        r.form.saveItem()
        advanceUntilIdle()
        assertNull(r.ui.item)
        val kept = r.kept().single()
        assertEquals("Door", kept.items.single().title)
        assertEquals(7_000L, kept.items.single().takenAtMs)
        assertTrue(r.form.photo(kept.items.single())!!.exists())
        assertTrue(r.ui.canSubmit)
    }

    @Test fun cancelDropsTheItemAndItsPhoto() = runTest {
        val r = opened()
        r.form.newItem()
        r.photo(picked())
        advanceUntilIdle()
        val photo = r.form.photo(r.ui.item!!)!!
        assertTrue(photo.exists())
        assertTrue("Back closes the editor first", r.form.back())
        advanceUntilIdle()
        assertNull(r.ui.item)
        assertFalse(photo.exists())
        assertTrue(r.kept().isEmpty())
    }

    @Test fun aRetakenPhotoReplacesTheOldOneOnlyOnSave() = runTest {
        val r = withItem()
        val before = r.ui.draft!!.items.single()
        r.form.openItem(before.id)
        r.photo(picked())
        advanceUntilIdle()
        assertTrue(r.form.photo(before)!!.exists())
        r.form.saveItem()
        advanceUntilIdle()
        val after = r.ui.draft!!.items.single()
        assertFalse(after.photo == before.photo)
        assertEquals("its place in the audit stays", before.place, after.place)
        assertFalse(r.form.photo(before)!!.exists())
        assertTrue(r.form.photo(after)!!.exists())
    }

    /** iOS `canGoNext`: the author can be typed over (somebody else walked the site), never left empty; new items are theirs. */
    @Test fun theAuthorIsTypedOver() = runTest {
        val r = opened()
        assertTrue(r.ui.canGoToItems)
        r.form.edit { it.copy(authorName = "  ") }
        advanceUntilIdle()
        assertFalse(r.ui.canGoToItems)
        r.form.next()
        assertEquals(SiteAuditStep.Details, r.ui.step)
        r.form.edit { it.copy(authorName = "Sam Site") }
        r.form.next()
        r.form.multiAdd(listOf({ picked("one.jpg") }))
        advanceUntilIdle()
        assertEquals("Sam Site", r.ui.draft!!.items.single().assignee)
        assertEquals("Sam Site", r.kept().single().authorName)
        r.form.next()
        advanceUntilIdle()
        r.form.submit()
        advanceUntilIdle()
        assertEquals("Sam Site", r.sending.submitted.single().authorName)
    }

    @Test fun multiAddKeepsTheOrderAndNamesEachPhoto() = runTest {
        val r = opened()
        r.form.next()
        r.form.multiAdd(listOf({ picked("one.jpg") }, { null }, { picked("two.jpg") }))
        assertEquals(3, r.ui.adding)
        assertFalse(r.ui.canPreview)
        advanceUntilIdle()
        assertEquals(0, r.ui.adding)
        assertEquals(listOf("one.jpg", "two.jpg"), r.ui.draft!!.items.map { it.fileName })
        assertEquals(listOf(0, 1), r.ui.draft!!.items.map { it.place })
        assertEquals("as the iPhone's", listOf("Photo item", "Photo item"), r.ui.draft!!.items.map { it.title })
        assertNull(r.ui.problem)
        assertTrue(r.ui.canSubmit)
        assertEquals(2, r.kept().single().items.size)
        r.form.openItem(r.ui.draft!!.items.first().id)
        r.form.editItem { it.copy(title = "") }
        advanceUntilIdle()
        assertFalse("a title is still needed", r.ui.canSaveItem)
        r.form.closeItem()
        // A removed item's place is never given to another photo.
        r.form.removeItem(r.ui.draft!!.items.last().id)
        r.form.multiAdd(listOf({ picked("three.jpg") }))
        advanceUntilIdle()
        assertEquals(listOf(0, 2), r.ui.draft!!.items.map { it.place })
    }

    @Test fun aRefusedPhotoIsDeletedAndSaysWhy() = runTest {
        val r = opened(drawable = false)
        r.form.newItem()
        val pick = picked()
        r.photo(pick)
        advanceUntilIdle()
        assertEquals("could not be read", r.ui.photoError)
        assertFalse(pick.file.exists())
        r.sending.photo = UploadCheckResult.Refused("This file is too large.")
        r.photo(picked())
        advanceUntilIdle()
        assertEquals("This file is too large.", r.ui.photoError)
        assertTrue(r.ui.item!!.photo.isEmpty())
    }

    /** P131 (b): what is kept is the photo drawn again at the rulebook's size, so the draft, the PDF and the upload have the same one. */
    @Test fun aPhotoIsKeptDrawnAgainAsAJpeg() = runTest {
        val r = opened()
        r.form.next()
        r.form.newItem()
        r.photo(picked("door.heic").copy(declaredType = "image/heic"))
        r.form.multiAdd(listOf({ picked("wall.png").copy(declaredType = "image/png") }))
        advanceUntilIdle()
        val added = r.ui.draft!!.items.single()
        for ((item, name) in listOf(r.ui.item!! to "door.jpg", added to "wall.jpg")) {
            assertEquals(name to "image/jpeg", item.fileName to item.declaredType)
            assertEquals("drawn again", r.form.photo(item)!!.readText())
        }
        assertEquals(List(2) { SiteAuditPhotoSpec(1280, 0.72) }, r.drawnAt)
    }

    /** P700: the date drawn on each photo is the rulebook's, for the moment its item stores, in the company's zone. */
    @Test fun eachPhotoHasItsOwnDateOnItInTheCompanysZone() = runTest {
        val r = opened()
        r.form.next()
        r.form.newItem()
        r.now = 5_000L
        r.photo(picked("door.jpg"))
        advanceUntilIdle()
        r.now = 9_000L
        r.form.multiAdd(listOf({ picked("wall.jpg") }))
        // Its copy comes later: it is dated when it was picked.
        r.now = 9_500L
        advanceUntilIdle()
        assertEquals(listOf("5000 in Europe/London", "9000 in Europe/London"), r.stamps)
        assertEquals(listOf(5_000L, 9_000L), listOf(r.ui.item!!.takenAtMs, r.ui.draft!!.items.single().takenAtMs))
    }

    /** A photo taken again is on its way while the one it replaces is still shown: Save would have kept the old one. */
    @Test fun saveWaitsForAPhotoTakenAgain() = runTest {
        val r = withItem()
        r.form.openItem(r.ui.draft!!.items.single().id)
        advanceUntilIdle()
        assertTrue(r.ui.canSaveItem)
        val drawn = CompletableDeferred<Unit>().also { r.drawing = it }
        r.photo(picked("again.jpg"))
        advanceUntilIdle()
        assertTrue(r.ui.photoComing)
        r.form.saveItem()
        assertEquals("still open", "camera.jpg", r.ui.item!!.fileName)
        drawn.complete(Unit)
        advanceUntilIdle()
        assertFalse(r.ui.photoComing)
        r.form.saveItem()
        advanceUntilIdle()
        assertEquals("again.jpg", r.ui.draft!!.items.single().fileName)
        assertEquals("again.jpg", r.kept().single().items.single().fileName)
    }

    /** The camera's photo is on its way from the first moment, while it is still being moved; one that is not there says so. */
    @Test fun saveWaitsWhileTheCamerasPhotoIsMoved() = runTest {
        val r = withItem()
        val id = r.ui.draft!!.items.single().id
        r.form.openItem(id)
        advanceUntilIdle()
        val moved = CompletableDeferred<File?>()
        r.form.cameraPhoto(id) { moved.await() }
        assertTrue("at once", r.ui.photoComing)
        advanceUntilIdle()
        assertFalse(r.ui.canSaveItem)
        val shot = picked().file
        moved.complete(shot)
        advanceUntilIdle()
        assertTrue(r.ui.canSaveItem)
        assertEquals("${shot.nameWithoutExtension}.jpg", r.ui.item!!.fileName)

        r.form.cameraPhoto(id) { null }
        advanceUntilIdle()
        assertEquals("could not be read", r.ui.photoError)
        assertEquals("the one before stays", "${shot.nameWithoutExtension}.jpg", r.ui.item!!.fileName)
        assertTrue(r.ui.canSaveItem)
    }

    /** A photo that never comes (not copied, or refused) holds nothing up, and one of a closed item never holds another. */
    @Test fun saveWaitsNoLongerThanThePhoto() = runTest {
        val r = withItem()
        val id = r.ui.draft!!.items.single().id
        r.form.openItem(id)
        r.form.itemPhoto(id) { r.form.photoRefused(id); null }
        advanceUntilIdle()
        assertEquals("could not be read", r.ui.photoError)
        assertTrue(r.ui.canSaveItem)
        val drawn = CompletableDeferred<Unit>().also { r.drawing = it }
        r.form.newItem()
        r.photo(picked("other.jpg"))
        r.form.closeItem()
        r.form.openItem(id)
        advanceUntilIdle()
        assertTrue(r.ui.canSaveItem)
        drawn.complete(Unit)
        advanceUntilIdle()
        assertEquals(emptyList<String>(), r.ui.photosComing)
        assertEquals("camera.jpg", r.ui.item!!.fileName)
    }

    @Test fun withoutItsSizeAPhotoIsNotTaken() = runTest {
        val r = opened()
        r.form.newItem()
        r.engine.photoSpec = false
        val pick = picked()
        r.photo(pick)
        advanceUntilIdle()
        assertTrue(r.ui.item!!.photo.isEmpty())
        assertTrue(r.drawnAt.isEmpty())
        assertFalse(pick.file.exists())
        r.engine.photoSpec = true
        r.ui.retry!!()
        r.photo(picked())
        advanceUntilIdle()
        assertNull(r.ui.retry)
        assertTrue(r.ui.item!!.photo.isNotEmpty())
    }

    /** The same without the words of its date: no photo goes up undated. */
    @Test fun withoutItsDateAPhotoIsNotTaken() = runTest {
        val r = opened()
        r.form.newItem()
        r.engine.photoStamp = false
        val pick = picked()
        r.photo(pick)
        advanceUntilIdle()
        assertTrue(r.ui.item!!.photo.isEmpty())
        assertTrue(r.drawnAt.isEmpty())
        assertFalse(pick.file.exists())
        r.engine.photoStamp = true
        r.ui.retry!!()
        r.photo(picked())
        advanceUntilIdle()
        assertNull(r.ui.retry)
        assertTrue(r.ui.item!!.photo.isNotEmpty())
    }

    /** "Add item" stays on while Multi-add runs: the place is given on Save, so no two photos share one Storage name. */
    @Test fun anItemSavedAfterMultiAddGetsAPlaceOfItsOwn() = runTest {
        val r = opened()
        r.form.next()
        r.form.newItem()
        r.photo(picked("editor.jpg"))
        r.form.multiAdd(listOf({ picked("one.jpg") }, { picked("two.jpg") }))
        advanceUntilIdle()
        r.form.editItem { it.copy(title = "Door") }
        advanceUntilIdle()
        r.form.saveItem()
        r.form.multiAdd(listOf({ picked("three.jpg") }))
        advanceUntilIdle()
        val items = r.ui.draft!!.items
        assertEquals(listOf("one.jpg", "two.jpg", "editor.jpg", "three.jpg"), items.map { it.fileName })
        assertEquals(listOf(0, 1, 2, 3), items.map { it.place })
    }

    /** A photo Multi-add left out is said until the next pick, whatever is added or saved after it. */
    @Test fun aLaterGoodPhotoNeverHidesOneThatWasLeftOut() = runTest {
        val r = opened()
        r.form.next()
        val large = "This file is too large."
        r.form.multiAdd(listOf({ r.sending.photo = UploadCheckResult.Refused(large); picked("large.jpg") }, { r.sending.photo = UploadCheckResult.Allowed("image/jpeg"); picked("good.jpg") }))
        advanceUntilIdle()
        assertEquals(listOf("good.jpg"), r.ui.draft!!.items.map { it.fileName })
        assertEquals(large, r.ui.addError)
        r.form.openItem(r.ui.draft!!.items.single().id)
        assertNull("not this item's photo", r.ui.photoError)
        r.photo(picked("again.jpg"))
        r.form.editItem { it.copy(title = "Door") }
        advanceUntilIdle()
        r.form.saveItem()
        advanceUntilIdle()
        assertEquals(large, r.ui.addError)
        r.form.multiAdd(listOf({ picked("smaller.jpg") }))
        assertNull(r.ui.addError)
        advanceUntilIdle()
        assertNull(r.ui.addError)
    }

    /** A phone whose picker has no limit (Android 10): the first twenty are added, and the page says how many were not. */
    @Test fun multiAddTakesTwentyAndSaysHowManyWereLeft() = runTest {
        val r = opened()
        r.form.next()
        val copied = mutableListOf<Int>()
        r.form.multiAdd(List(23) { n -> suspend { copied += n; picked("$n.jpg") } }) { "$it files were not added." }
        assertEquals(20, r.ui.adding)
        advanceUntilIdle()
        assertEquals(List(20) { "$it.jpg" }, r.ui.draft!!.items.map { it.fileName })
        assertEquals("the others were never copied", List(20) { it }, copied)
        assertEquals("3 files were not added.", r.ui.addError)
        r.form.multiAdd(List(20) { n -> suspend { picked("more-$n.jpg") } }) { "$it files were not added." }
        assertNull("twenty is not too many", r.ui.addError)
        advanceUntilIdle()
        assertNull(r.ui.addError)
        assertEquals(40, r.ui.draft!!.items.size)
    }

    /** No room for one photo of a Multi-add: the next one kept does not hide it. */
    @Test fun aPhotoThePhoneCouldNotKeepIsSaidAfterTheNextOneIs() = runTest {
        val r = opened()
        r.form.next()
        val place = r.store.photo(owner, r.ui.draft!!.id, "x").parentFile!!
        r.form.multiAdd(listOf({ place.parentFile!!.mkdirs(); place.writeText("in the way"); picked("lost.jpg") }, { place.delete(); picked("good.jpg") }))
        advanceUntilIdle()
        assertEquals(listOf("good.jpg"), r.kept().single().items.map { it.fileName })
        assertEquals("photo not kept", r.ui.addError)
        assertNull(r.ui.notice)
    }

    /** A photo that is only in the cloud: its copy stops answering, and like a blocked read nothing ends it before [answer]. */
    private class StuckCopy(val source: UploadSource) {
        val answer = CompletableDeferred<Unit>()
        suspend fun copy(): UploadSource {
            withContext(NonCancellable) { answer.await() }
            return source
        }
    }

    /** As iOS: each photo picked is in the list at once, a stuck one does not hold the others, and deleting it lets the person carry on. */
    @Test fun aStuckPhotoIsDeletedAndTheRestGoOn() = runTest {
        val r = opened()
        r.form.next()
        val stuck = StuckCopy(picked("stuck.jpg"))
        r.form.multiAdd(listOf({ picked("one.jpg") }, stuck::copy, { picked("three.jpg") }))
        assertEquals("listed at once", listOf(null, null, null), r.ui.rows.map { it.item })
        advanceUntilIdle()
        assertEquals(listOf("one.jpg", null, "three.jpg"), r.ui.rows.map { it.item?.fileName })
        assertEquals("not in the kept draft", listOf("one.jpg", "three.jpg"), r.kept().single().items.map { it.fileName })
        assertEquals(1, r.ui.adding)
        assertFalse(r.ui.canPreview)

        r.form.removeItem(r.ui.rows[1].id)
        assertEquals("at once", 0, r.ui.adding)
        assertTrue(r.ui.canPreview)
        r.form.next()
        advanceUntilIdle()
        assertEquals(SiteAuditStep.Preview, r.ui.step)

        stuck.answer.complete(Unit)
        advanceUntilIdle()
        assertFalse("a photo nobody waits for is deleted", stuck.source.file.exists())
        assertEquals(listOf("one.jpg", "three.jpg"), r.ui.draft!!.items.map { it.fileName })
        assertNull(r.ui.addError)
    }

    /** A slow photo comes after the next ones, and an item is saved meanwhile: it still goes where it was picked. */
    @Test fun aSlowPhotoKeepsItsPlaceInTheList() = runTest {
        val r = opened()
        r.form.next()
        val slow = StuckCopy(picked("slow.jpg"))
        r.now = 2_000L
        r.form.multiAdd(listOf(slow::copy, { picked("two.jpg") }))
        r.now = 9_000L
        r.form.newItem()
        r.photo(picked("editor.jpg"))
        advanceUntilIdle()
        r.form.editItem { it.copy(title = "Door") }
        advanceUntilIdle()
        r.form.saveItem()
        r.form.multiAdd(listOf({ picked("next.jpg") }))
        advanceUntilIdle()
        assertEquals("the next Multi-add does not wait for it", listOf(null, "two.jpg", "editor.jpg", "next.jpg"), r.ui.rows.map { it.item?.fileName })
        slow.answer.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("slow.jpg", "two.jpg", "editor.jpg", "next.jpg"), r.ui.draft!!.items.map { it.fileName })
        assertEquals("the moment it was picked, as iOS", 2_000L, r.ui.draft!!.items.first().takenAtMs)
        assertEquals("no two photos share a name when sent", listOf(0, 1, 2, 3), r.ui.draft!!.items.map { it.place }.sorted())
        assertEquals(r.ui.draft!!.items, r.kept().single().items)
        assertTrue(r.ui.canPreview)
    }

    /** Three at a time, as iOS: with three stuck the fourth waits, until one of them is deleted. */
    @Test fun threeStuckPhotosHoldTheFourthUntilOneIsDeleted() = runTest {
        val r = opened()
        r.form.next()
        val stuck = List(3) { StuckCopy(picked("stuck-$it.jpg")) }
        r.form.multiAdd(stuck.map { it::copy } + suspend { picked("good.jpg") })
        advanceUntilIdle()
        assertTrue(r.ui.draft!!.items.isEmpty())
        r.form.removeItem(r.ui.rows.first().id)
        advanceUntilIdle()
        assertEquals(listOf(null, null, "good.jpg"), r.ui.rows.map { it.item?.fileName })
        stuck.forEach { it.answer.complete(Unit) }
        advanceUntilIdle()
        assertEquals(listOf("stuck-1.jpg", "stuck-2.jpg", "good.jpg"), r.ui.draft!!.items.map { it.fileName })
    }

    /** One item's photo that never comes: "Stop waiting" gives Save, Take and Library back, with the photo it had and every word typed. */
    @Test fun anItemsStuckPhotoIsNotWaitedForForEver() = runTest {
        val r = withItem()
        val id = r.ui.draft!!.items.single().id
        r.form.openItem(id)
        val stuck = StuckCopy(picked("stuck.jpg"))
        r.form.itemPhoto(id, stuck::copy)
        r.form.editItem { it.copy(title = "Door, second floor") }
        advanceUntilIdle()
        assertTrue(r.ui.photoComing)
        assertFalse(r.ui.canSaveItem)

        r.form.stopPhoto()
        assertFalse("at once", r.ui.photoComing)
        assertTrue(r.ui.canSaveItem)
        assertEquals("Door, second floor" to "camera.jpg", r.ui.item!!.title to r.ui.item!!.fileName)

        // Another is picked: the late one never takes its place.
        r.photo(picked("again.jpg"))
        advanceUntilIdle()
        stuck.answer.complete(Unit)
        advanceUntilIdle()
        assertFalse(stuck.source.file.exists())
        assertNull(r.ui.photoError)
        r.form.saveItem()
        advanceUntilIdle()
        assertEquals("Door, second floor" to "again.jpg", r.kept().single().items.single().let { it.title to it.fileName })
    }

    /** Stopped while the photo is already being drawn again: it is not put on the item, and no file of it is left. */
    @Test fun aPhotoStoppedWhileItIsDrawnIsDropped() = runTest {
        val r = withItem()
        val kept = r.kept().single().items.single().photo
        r.form.openItem(r.ui.draft!!.items.single().id)
        val drawn = CompletableDeferred<Unit>().also { r.drawing = it }
        r.photo(picked("again.jpg"))
        advanceUntilIdle()
        r.form.stopPhoto()
        assertTrue(r.ui.itemReady && !r.ui.photoComing)
        drawn.complete(Unit)
        advanceUntilIdle()
        assertEquals("camera.jpg", r.ui.item!!.fileName)
        assertEquals(listOf(kept), folder.walk().filter { it.isFile && it.name != "draft.json" }.map { it.name }.toList())
    }

    /** The page was left with a photo that never comes: the draft opens without it when they say so, and it stays out. */
    @Test fun aDraftOpensWithoutAPhotoThatNeverComes() = runTest {
        val first = opened()
        first.form.next()
        val stuck = StuckCopy(picked("stuck.jpg"))
        first.form.multiAdd(listOf({ picked("one.jpg") }, stuck::copy))
        advanceUntilIdle()
        val again = Rig(this, kept = first.store)
        again.form.open(draftId = first.kept().single().id)
        advanceUntilIdle()
        assertTrue(again.ui.opensAfterPhotos)
        assertNull(again.ui.draft)
        again.form.openWithoutPhotos()
        advanceUntilIdle()
        assertFalse(again.ui.opensAfterPhotos)
        assertEquals(listOf("one.jpg"), again.ui.draft!!.items.map { it.fileName })
        stuck.answer.complete(Unit)
        advanceUntilIdle()
        assertFalse(stuck.source.file.exists())
        assertEquals(listOf("one.jpg"), again.kept().single().items.map { it.fileName })
    }

    /** The draft is deleted on the hub while the page it was left from still adds photos to it. */
    @Test fun multiAddNeverBringsADeletedDraftBack() = runTest {
        val r = opened()
        r.form.next()
        val slow = CompletableDeferred<Unit>()
        r.form.multiAdd(listOf({ picked("one.jpg") }, { slow.await(); picked("two.jpg") }))
        advanceUntilIdle()
        r.store.remove(owner, r.kept().single().id)
        slow.complete(Unit)
        advanceUntilIdle()
        assertTrue(r.kept().isEmpty())
        assertTrue(folder.walk().none { it.name.endsWith(".photo") })
    }

    /** The job list answers late that the job is not theirs: a submitted audit is not opened again for it. */
    @Test fun aJobGoneAfterSubmitChangesNothing() = runTest {
        val r = withItem()
        r.form.next()
        r.form.submit()
        r.form.jobGone()
        advanceUntilIdle()
        assertEquals(SiteAuditStep.Submitted, r.ui.step)
        assertEquals(job, r.sending.submitted.single().job)
        r.form.jobGone()
        advanceUntilIdle()
        assertEquals(SiteAuditStep.Submitted, r.ui.step)
        assertEquals(job, r.ui.draft!!.job)
    }

    /** The editor's own message goes when another photo is picked for it. */
    @Test fun anotherPickClearsTheEditorsMessage() = runTest {
        val r = opened()
        r.form.newItem()
        r.form.photoRefused(r.ui.item!!.id)
        assertEquals("could not be read", r.ui.photoError)
        r.photo(picked())
        assertNull(r.ui.photoError)
        advanceUntilIdle()
        assertNull(r.ui.photoError)
    }

    /** A photo still being checked when its item closed is dropped, and so is its message. */
    @Test fun aLatePhotoNeverLandsOnAnotherItem() = runTest {
        val r = opened()
        r.form.newItem()
        val first = r.ui.item!!.id
        r.photo(picked("late.jpg"))
        r.form.closeItem()
        r.form.newItem()
        advanceUntilIdle()
        assertFalse(r.ui.item!!.id == first)
        assertEquals("", r.ui.item!!.photo)
        assertTrue("its file is gone", folder.walk().none { it.name.endsWith(".photo") })
        r.form.photoRefused(first)
        assertNull(r.ui.photoError)
    }

    /** Cancel lets the item's photo on its way go: it does not land on the same item opened again. */
    @Test fun aPhotoCancelledWithItsItemStaysOut() = runTest {
        val r = withItem()
        val id = r.ui.draft!!.items.single().id
        r.form.openItem(id)
        val late = StuckCopy(picked("late.jpg"))
        r.form.itemPhoto(id, late::copy)
        advanceUntilIdle()
        r.form.closeItem()
        r.form.openItem(id)
        advanceUntilIdle()
        assertFalse(r.ui.photoComing)
        assertTrue(r.ui.canSaveItem)
        late.answer.complete(Unit)
        advanceUntilIdle()
        assertEquals("camera.jpg", r.ui.item!!.fileName)
        assertFalse(late.source.file.exists())
    }

    /** "Open without them" as a photo has just come, its save behind others: the draft opens once that has ended, with the photo in it. */
    @Test fun aPhotoBeingSavedIsInTheDraftThatOpensWithoutTheOthers() = runTest {
        val first = opened()
        first.form.next()
        val coming = CompletableDeferred<Unit>()
        first.form.multiAdd(listOf({ picked("one.jpg") }, { coming.await(); picked("two.jpg") }))
        advanceUntilIdle()
        val drawn = CompletableDeferred<Unit>().also { first.drawing = it }
        val again = Rig(this, kept = first.store)
        again.form.open(draftId = first.kept().single().id)
        coming.complete(Unit)
        launch {
            first.form.ui.first { it.draft!!.items.size == 2 }
            again.form.openWithoutPhotos()
        }
        advanceUntilIdle()
        assertTrue(again.ui.opensAfterPhotos)
        // Each keeps the draft, one after another.
        repeat(20) { first.form.next() }
        drawn.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("one.jpg", "two.jpg"), again.ui.draft!!.items.map { it.fileName })
    }

    /** The page left while Multi-add runs, and the draft opened again: it opens with every photo, and one form writes it. */
    @Test fun aDraftOpensAgainOnlyOnceItsPhotosAreIn() = runTest {
        val first = opened()
        first.form.next()
        val slow = CompletableDeferred<Unit>()
        first.form.multiAdd(listOf({ picked("one.jpg") }, { slow.await(); picked("two.jpg") }))
        advanceUntilIdle()
        val id = first.kept().single().id
        val again = Rig(this, kept = first.store)
        again.form.open(draftId = id)
        advanceUntilIdle()
        assertNull("still adding", again.ui.draft)
        slow.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("one.jpg", "two.jpg"), again.ui.draft!!.items.map { it.fileName })
    }

    @Test fun submitHandsTheDraftOverAndShowsWhereItIs() = runTest {
        val r = withItem()
        r.form.next()
        assertEquals(SiteAuditStep.Preview, r.ui.step)
        r.form.submit()
        advanceUntilIdle()
        assertEquals(SiteAuditStep.Submitted, r.ui.step)
        assertEquals(listOf("Door"), r.sending.submitted.single().items.map { it.title })
        assertFalse("Back closes the page", r.form.back())
    }

    @Test fun aTapAfterItWasSubmittedSubmitsNothingMore() = runTest {
        val r = withItem()
        r.form.next()
        r.form.submit()
        r.form.submit()
        advanceUntilIdle()
        assertEquals(SiteAuditStep.Submitted, r.ui.step)
        r.form.submit()
        advanceUntilIdle()
        assertEquals(1, r.sending.submitted.size)
    }

    @Test fun aRefusedSubmitStaysOnThePreview() = runTest {
        val r = withItem()
        r.form.next()
        r.sending.answer = SiteAuditSubmit.NotKept
        r.form.submit()
        advanceUntilIdle()
        assertEquals(SiteAuditStep.Preview, r.ui.step)
        assertEquals(SiteAuditNotice.NotKept, r.ui.notice)
        r.sending.answer = SiteAuditSubmit.Refused("Enter a valid audit date.")
        r.form.submit()
        advanceUntilIdle()
        assertEquals(SiteAuditNotice.Text("Enter a valid audit date."), r.ui.notice)
        assertFalse(r.ui.submitting)
    }

    @Test fun aKeptDraftOpensWhereItWasAndMayChangeItsJob() = runTest {
        val id = withItem().ui.draft!!.id
        val again = Rig(this)
        again.form.open(draftId = id)
        advanceUntilIdle()
        assertEquals(SiteAuditStep.Items, again.ui.step)
        assertFalse(again.ui.jobLocked)
        assertEquals("Door", again.ui.draft!!.items.single().title)
        // Its job is not one of theirs any more.
        again.form.jobGone()
        advanceUntilIdle()
        assertEquals(SiteAuditStep.Details, again.ui.step)
        assertFalse(again.ui.canGoToItems)
        assertNull(again.kept().single().job)
    }

    @Test fun withoutTheRulebookNothingIsGuessed() = runTest {
        val r = Rig(this)
        r.engine.silent = true
        r.form.open(job)
        advanceUntilIdle()
        assertNull(r.ui.draft)
        assertNotNull(r.ui.retry)
        r.engine.silent = false
        r.ui.retry!!()
        advanceUntilIdle()
        assertEquals("p1", r.ui.draft!!.job!!.id)
    }

    /** Android closed the app behind the camera, before the first item was saved: nothing of the audit is in the store yet. */
    @Test fun thePageComesBackAsItWasLeftWhenAndroidClosedTheApp() = runTest {
        assertNull("not open: nothing to keep", Rig(this).form.filled())
        val first = opened()
        first.form.edit { it.copy(customTitle = "Plant") }
        first.form.next()
        first.form.newItem()
        first.form.editItem { it.copy(title = "Door") }
        advanceUntilIdle()
        val itemId = first.ui.item!!.id

        val again = Rig(this)
        // The camera's photo is here before the form is open again.
        again.form.itemPhoto(itemId) { picked() }
        again.form.open(job, filled = first.form.filled())
        advanceUntilIdle()
        assertEquals("Plant", again.ui.draft!!.customTitle)
        assertEquals(SiteAuditStep.Items, again.ui.step)
        assertTrue(again.ui.jobLocked)
        assertEquals("Door", again.ui.item!!.title)
        assertTrue("with its photo", again.ui.canSaveItem)

        // Closed again before the item was saved: its photo is kept too, unless it is gone from the phone.
        val filled = again.form.filled()
        val photo = again.form.photo(again.ui.item!!)!!
        // The app's start clears photos a day old that belong to no kept draft: not this one, two days later (kept three days, known issue #810).
        // Two days later the start asks for what is older than a day by then: a day from now. (Two days from now is the very edge.)
        again.store.sweep(owner, System.currentTimeMillis() + 24 * 60 * 60 * 1000L)
        val third = Rig(this)
        third.form.open(job, filled = filled)
        advanceUntilIdle()
        assertEquals(photo, third.form.photo(third.ui.item!!))
        photo.delete()
        val fourth = Rig(this)
        fourth.form.open(job, filled = filled)
        advanceUntilIdle()
        assertEquals("Door", fourth.ui.item!!.title)
        assertFalse(fourth.ui.canSaveItem)
        assertEquals("the editor says why its photo is not there", "could not be read", fourth.ui.photoError)
        fourth.photo(picked())
        advanceUntilIdle()
        assertNull("taken again", fourth.ui.photoError)
        // The camera's new photo can be here before the form is: nothing is missing then.
        val fifth = Rig(this)
        fifth.form.open(job, filled = filled)
        fifth.form.itemPhoto(fourth.ui.item!!.id) { picked() }
        advanceUntilIdle()
        assertNull(fifth.ui.photoError)
        assertTrue(fifth.ui.item!!.photo.isNotEmpty())
    }

    /** Once the phone has the draft the page keeps only which one it is (Android keeps little with a page). */
    @Test fun anAuditOnThePhoneComesBackFromThere() = runTest {
        val first = withItem()
        val filled = first.form.filled()!!
        assertFalse(filled, "Door" in filled)
        val again = Rig(this)
        again.form.open(filled = filled)
        advanceUntilIdle()
        assertEquals(listOf("Door"), again.ui.draft!!.items.map { it.title })
        assertEquals(SiteAuditStep.Items, again.ui.step)
        assertTrue(again.ui.jobLocked)
    }

    /** Android closed the app on the success page: that page comes back, whether the audit is still to be sent or is saved. */
    @Test fun aSubmittedAuditComesBackOnItsOwnPage() = runTest {
        val first = withItem()
        first.form.next()
        first.form.submit()
        advanceUntilIdle()
        val filled = first.form.filled()!!
        val draft = first.sending.submitted.single()

        // Not sent yet: the phone still has it, and the sender says where it is.
        first.store.save(owner, draft.copy(submittedAtMs = 5_000L))
        val waiting = Rig(this)
        waiting.form.open(filled = filled)
        advanceUntilIdle()
        assertEquals(SiteAuditStep.Submitted, waiting.ui.step)
        assertNull(waiting.ui.sending(emptyMap()))
        assertEquals(SiteAuditSendState.Waiting, waiting.ui.sending(mapOf(draft.id to SiteAuditSendState.Waiting)))

        // Sent since: it is gone from the phone. The page says it is saved and can still open it on its job.
        first.store.remove(owner, draft.id)
        val sent = Rig(this)
        sent.form.open(filled = filled)
        advanceUntilIdle()
        assertEquals(SiteAuditStep.Submitted, sent.ui.step)
        assertEquals(draft.id to job, sent.ui.draft!!.let { it.id to it.job })
        assertEquals(SiteAuditSendState.Saved, sent.ui.sending(emptyMap()))
        assertFalse("Back closes the page", sent.form.back())
        // Nothing makes a draft of it again.
        sent.form.jobGone()
        advanceUntilIdle()
        assertEquals(SiteAuditStep.Submitted, sent.ui.step)
        assertTrue(sent.kept().isEmpty())
    }

    /** A restored audit without a job can be given one: only one that has its job is held to it. */
    @Test fun aRestoredAuditIsNeverHeldToAJobItHasNot() = runTest {
        val first = withItem()
        val filled = first.form.filled()
        first.store.remove(owner, first.ui.draft!!.id)
        val gone = Rig(this)
        gone.form.open(filled = filled)
        advanceUntilIdle()
        assertNull(gone.ui.draft!!.job)
        assertFalse(gone.ui.jobLocked)
        assertEquals(SiteAuditStep.Details, gone.ui.step)
    }

    @Test fun aRestoredAuditWhoseJobIsGoneCanBeGivenAnother() = runTest {
        val first = opened()
        val again = Rig(this)
        again.form.open(filled = first.form.filled())
        advanceUntilIdle()
        assertTrue(again.ui.jobLocked)
        again.form.jobGone()
        advanceUntilIdle()
        assertNull(again.ui.draft!!.job)
        assertFalse(again.ui.jobLocked)
        again.form.edit { it.copy(job = job) }
        assertTrue(again.ui.canGoToItems)
    }

    // MARK: Hidden from operatives, and a saved audit changed (P701, P702)

    @Test fun whoMayHideAnAuditIsTheRulebooks() = runTest {
        for (mayHide in listOf(true, false)) {
            val r = Rig(this)
            r.engine.mayHide = mayHide
            r.form.open(job)
            advanceUntilIdle()
            assertEquals(mayHide, r.ui.mayHide)
            assertTrue("visible until it is turned off", r.ui.draft!!.visibleToOperatives)
        }
    }

    private val saved = SiteAuditDraft(
        "A1", "Old type", "2026-12-20", "", job, "Plant room, north side",
        listOf(
            SiteAuditDraftItem("i1", "", "", takenAtMs = 0, place = 0, title = "Door", imageUrl = "https://one"),
            SiteAuditDraftItem("i2", "", "", takenAtMs = 0, place = 1, title = "Window", imageUrl = "https://gone"),
        ),
        nextPlace = 2, visibleToOperatives = false,
    )

    private fun TestScope.changing(answer: SiteAuditSubmit = SiteAuditSubmit.Saved): Rig = Rig(this).also { r ->
        r.sending.saved = SiteAuditOpened.Ready(saved, JsonObject(emptyMap()))
        r.sending.answer = answer
        r.form.openSaved("A1", "projects")
        advanceUntilIdle()
    }

    @Test fun aSavedAuditOpensAsItIsStored() = runTest {
        val r = changing()
        assertEquals(SiteAuditStep.Details, r.ui.step)
        assertTrue(r.ui.changing && r.ui.jobLocked)
        assertEquals(saved, r.ui.draft!!.copy(id = "A1"))
        assertFalse("the form has a folder of its own", r.ui.draft!!.id == "A1")
        assertEquals("a type of an old app stays a choice", listOf("Old type", "Pre-Start", "General", "Variations", "Snags"), r.ui.types)
        // A stored text longer than the limit may stay as it is.
        assertFalse(r.ui.counters["customTitle"]!!.blocksSave)
        val (first, second) = r.ui.draft!!.items
        assertEquals(File("one"), r.form.photo(first))
        assertTrue(r.ui.photoUnread(second) && !r.ui.photoUnread(first) && !r.ui.photoOnItsWay(second))
        // No author stored: the form does not ask for one it cannot save.
        r.form.next()
        assertEquals(SiteAuditStep.Items, r.ui.step)
        assertTrue(r.ui.canSubmit)
    }

    @Test fun aChangeIsSavedFromTheItemsPageAndNeverKeptAsADraft() = runTest {
        val r = changing()
        r.form.edit { it.copy(customTitle = "Roof", visibleToOperatives = true) }
        r.form.next()
        r.form.openItem("i1")
        advanceUntilIdle()
        assertTrue("its stored photo counts", r.ui.canSaveItem)
        r.form.editItem { it.copy(title = "Fire door") }
        advanceUntilIdle()
        r.form.saveItem()
        r.form.openItem("i2")
        r.photo(picked())
        advanceUntilIdle()
        r.form.saveItem()
        r.form.multiAdd(listOf({ picked("three.jpg") }))
        advanceUntilIdle()
        assertTrue(r.kept().isEmpty())
        r.form.submit()
        advanceUntilIdle()
        val (opened, next) = r.sending.changes.single()
        assertEquals(saved, opened)
        assertEquals(listOf("Roof", true), listOf(next.customTitle, next.visibleToOperatives))
        assertEquals(listOf("Fire door", "Window", "Photo item"), next.items.map { it.title })
        assertEquals("only a photo taken again loses its link", listOf("https://one", null, null), next.items.map { it.imageUrl })
        assertEquals(listOf(false, true, true), next.items.map { it.photo.isNotEmpty() })
        assertEquals(listOf(0, 1, 2), next.items.map { it.place })
        assertEquals(SiteAuditStep.Submitted, r.ui.step)
        assertEquals(SiteAuditSendState.Saved, r.ui.sending(emptyMap()))
        assertTrue(r.sending.submitted.isEmpty())
        // Android closes the app on that page: it comes back there.
        val again = Rig(this, kept = r.store)
        again.form.openSaved("A1", "projects", r.form.filled())
        advanceUntilIdle()
        assertEquals(SiteAuditStep.Submitted to "A1", again.ui.step to again.ui.opened!!.id)
    }

    /** Somebody else took off an item this person changed: it is saved, and the page says what was not, also after Android closed the app. */
    @Test fun aSavedChangeSaysWhatWasNotSaved() = runTest {
        val words = "Somebody else took off an item you changed, so your change to it was not saved. The rest was saved."
        val r = changing(SiteAuditSubmit.SavedExcept(words))
        r.form.next()
        advanceUntilIdle()
        r.form.submit()
        advanceUntilIdle()
        assertEquals(SiteAuditStep.Submitted to words, r.ui.step to r.ui.dropped)
        assertEquals(SiteAuditSendState.Saved, r.ui.sending(emptyMap()))
        val again = Rig(this, kept = r.store)
        again.form.openSaved("A1", "projects", r.form.filled())
        advanceUntilIdle()
        assertEquals(SiteAuditStep.Submitted to words, again.ui.step to again.ui.dropped)
    }

    @Test fun nothingMovesWhileAChangeIsSaved() = runTest {
        val r = changing()
        r.form.next()
        r.sending.saving = CompletableDeferred()
        r.form.submit()
        advanceUntilIdle()
        assertTrue(r.ui.submitting)
        assertTrue("Back waits", r.form.back())
        r.form.removeItem("i1")
        r.form.openItem("i1")
        r.form.newItem()
        r.form.multiAdd(listOf({ picked() }))
        advanceUntilIdle()
        assertEquals(SiteAuditStep.Items, r.ui.step)
        assertEquals(2 to 0, r.ui.draft!!.items.size to r.ui.adding)
        assertNull(r.ui.item)
        r.sending.saving!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, r.sending.changes.size)
    }

    /** The change was gone without a word: a new audit is on the phone by then, a changed one is kept by its page only. */
    @Test fun aChangeBeingSavedComesBackWhenAndroidClosedTheApp() = runTest {
        val r = changing()
        r.form.edit { it.copy(customTitle = "Roof") }
        r.form.next()
        r.form.multiAdd(listOf({ picked() }))
        advanceUntilIdle()
        r.sending.saving = CompletableDeferred()
        r.form.submit()
        advanceUntilIdle()
        assertTrue(r.ui.submitting)
        val filled = r.form.filled()
        val again = Rig(this, kept = r.store)
        again.form.openSaved("A1", "projects", filled)
        advanceUntilIdle()
        assertEquals(r.ui.draft, again.ui.draft)
        assertEquals(saved to SiteAuditStep.Items, again.ui.opened to again.ui.step)
        assertTrue("it can be saved again", again.ui.canSubmit)
        // The server had it after all: its photo has gone from the phone, and the audit is read again as it now is.
        assertTrue(again.form.photo(again.ui.draft!!.items.last())!!.delete())
        val landed = Rig(this, kept = r.store)
        landed.sending.saved = SiteAuditOpened.Ready(saved.copy(customTitle = "Roof"), JsonObject(emptyMap()))
        landed.form.openSaved("A1", "projects", filled)
        advanceUntilIdle()
        assertEquals(listOf("Roof", 2), landed.ui.draft!!.let { listOf(it.customTitle, it.items.size) })
        assertEquals(SiteAuditStep.Details, landed.ui.step)
        r.sending.saving!!.complete(Unit)
        advanceUntilIdle()
    }

    @Test fun aChangeThatIsNotSavedStaysInTheForm() = runTest {
        val answers = listOf(
            SiteAuditSubmit.Refused("Connect to the internet to change this") to SiteAuditNotice.Text("Connect to the internet to change this"),
            SiteAuditSubmit.NotSaved("server words") to SiteAuditNotice.NotSaved("server words"),
            SiteAuditSubmit.NotAllowed to SiteAuditNotice.NotAllowed,
            SiteAuditSubmit.RulesUnavailable to null,
        )
        for ((answer, notice) in answers) {
            val r = changing(answer)
            r.form.next()
            r.form.removeItem("i2")
            advanceUntilIdle()
            r.form.submit()
            advanceUntilIdle()
            assertEquals(SiteAuditStep.Items, r.ui.step)
            assertEquals(notice, r.ui.notice)
            val about = r.ui.draft!!.customTitle
            val late = when (answer) {
                is SiteAuditSubmit.Refused -> LateReason.Words(answer.message, about)
                is SiteAuditSubmit.NotSaved -> LateReason.Own(R.string.site_audit_last_error, about, "server words")
                SiteAuditSubmit.NotAllowed -> LateReason.Own(R.string.personal_audit_cannot_save, about)
                else -> LateReason.NoRules(about)
            }
            assertEquals("said over the app when the page has closed", late, r.failed)
            assertEquals(answer == SiteAuditSubmit.RulesUnavailable, r.ui.retry != null)
            assertEquals(1, r.ui.draft!!.items.size)
            r.form.removeItem("i1")
            advanceUntilIdle()
            assertFalse("an audit keeps at least one item, as on the iPhone", r.ui.canSubmit)
        }
    }

    @Test fun aHalfChangedAuditComesBackWhenAndroidClosedTheApp() = runTest {
        val r = changing()
        r.form.edit { it.copy(customTitle = "Roof") }
        r.form.next()
        r.form.multiAdd(listOf({ picked() }))
        advanceUntilIdle()
        val again = Rig(this, kept = r.store)
        again.form.openSaved("A1", "projects", r.form.filled())
        advanceUntilIdle()
        assertEquals(r.ui.draft, again.ui.draft)
        assertEquals(saved to SiteAuditStep.Items, again.ui.opened to again.ui.step)
        assertTrue(again.form.photo(again.ui.draft!!.items.last())!!.exists())
    }

    @Test fun anAuditThatCannotBeOpenedSaysWhy() = runTest {
        val cases = listOf(
            SiteAuditOpened.Gone to SiteAuditNotice.NotOpened(gone = true), SiteAuditOpened.NotRead to SiteAuditNotice.NotOpened(gone = false),
            SiteAuditOpened.NotAllowed to SiteAuditNotice.NotAllowed, SiteAuditOpened.RulesUnavailable to null,
        )
        for ((read, notice) in cases) {
            val r = Rig(this)
            r.sending.saved = read
            r.form.openSaved("A1", "projects")
            advanceUntilIdle()
            assertNull(r.ui.draft)
            assertTrue(r.ui.changing)
            assertEquals(notice, r.ui.notice)
            assertEquals(notice == null, r.ui.retry != null)
        }
    }
}
