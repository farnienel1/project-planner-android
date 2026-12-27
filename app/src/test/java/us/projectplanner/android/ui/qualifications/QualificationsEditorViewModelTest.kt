package us.projectplanner.android.ui.qualifications

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import us.projectplanner.android.R
import us.projectplanner.android.data.DocumentRead
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.MyQualification
import us.projectplanner.android.data.MyQualifications
import us.projectplanner.android.data.ObjectStore
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.PlannedRows
import us.projectplanner.android.data.QualificationsEditor
import us.projectplanner.android.data.ReadState
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.StorageUploader
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.pictures.ShadowNoFirebase
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.endAll
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A certificate that is slow to come out of the picker (a cloud drive) and the form ([QualificationsEditorViewModel]): Save
 * waits for it, and Cancel, taking the qualification off or another file lets go of it. On Robolectric, for the picker's file; the rulebook's answers are stand-ins.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, shadows = [ShadowNoFirebase::class])
class QualificationsEditorViewModelTest {
    private object Engine : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = when (function) {
            "offlineAvailability" -> RuleAnswer.Value(JsonPrimitive("onlineOnly"))
            "UPLOAD_HEAD_BYTES" -> RuleAnswer.Value(JsonPrimitive(4))
            // Not a photo, so nothing is drawn again.
            "detectUploadContentType" -> RuleAnswer.Value(JsonPrimitive("application/pdf"))
            "uploadAllowed" -> RuleAnswer.Value(JsonObject(mapOf("allowed" to JsonPrimitive(true), "contentType" to JsonPrimitive("application/pdf"))))
            else -> RuleAnswer.NoAnswer("not canned: $function")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private object Listener : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private object Sink : WriteSink {
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = "TIMESTAMP($epochMs)"
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = error("not here")
        override fun errorCode(error: Throwable): String? = null
    }

    private object Store : ObjectStore {
        override suspend fun put(path: String, file: File, contentType: String) = error("not here")
        override suspend fun delete(path: String) = error("not here")
    }

    private object Reader : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead = DocumentRead.Missing
        override suspend fun serverOnly(path: String): DocumentRead = DocumentRead.Missing
    }

    /** The cloud drive the picked files are in. */
    class Drive : ContentProvider() {
        override fun onCreate(): Boolean = true
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor? = null
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?, signal: CancellationSignal?): Cursor? {
            files[uri]?.takeIf { it.slowToSay }?.wait(signal)
            return null
        }
        override fun openTypedAssetFile(uri: Uri, mimeTypeFilter: String, opts: Bundle?, signal: CancellationSignal?): AssetFileDescriptor {
            (files[uri] ?: throw FileNotFoundException("gone")).wait(signal)
            val bytes = File.createTempFile("picked", ".pdf").apply { deleteOnExit(); writeText("%PDF-1.4") }
            return AssetFileDescriptor(ParcelFileDescriptor.open(bytes, ParcelFileDescriptor.MODE_READ_ONLY), 0, AssetFileDescriptor.UNKNOWN_LENGTH)
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?): Int = 0

        internal companion object {
            val files = ConcurrentHashMap<Uri, PickedFile>()
        }
    }

    /** A picked file that comes only once [arrive] is called, also when the drive was told to stop: not every one listens. [slowToSay]: nor its name. */
    internal class PickedFile(name: String, val slowToSay: Boolean = false) {
        val uri: Uri = Uri.parse("content://drive.test/$name")
        private val here = CountDownLatch(1)
        private val asked = CountDownLatch(1)
        private val told = CountDownLatch(1)

        init {
            Drive.files[uri] = this
        }

        fun wait(signal: CancellationSignal?) {
            signal?.setOnCancelListener { told.countDown() }
            asked.countDown()
            check(here.await(30, TimeUnit.SECONDS)) { "never let through" }
        }

        fun arrive(): PickedFile = apply { here.countDown() }

        /** Once the drive has been asked for it. */
        suspend fun asked() = withContext(Dispatchers.IO) { check(asked.await(30, TimeUnit.SECONDS)) { "never asked for" } }

        suspend fun toldToStop(): Boolean = withContext(Dispatchers.IO) { told.await(10, TimeUnit.SECONDS) }
    }

    private companion object {
        val app: Application get() = RuntimeEnvironment.getApplication()
    }

    private val session = Session("u1", "pat@example.test", "org1", "Acme", "Europe/London", "operative", JsonObject(emptyMap()), JsonObject(emptyMap()))
    private val held = MyQualifications.Listed(
        listOf("Q1" to "CSCS", "Q2" to "IPAF").map { (id, name) -> MyQualification(JsonObject(mapOf("id" to JsonPrimitive(id), "name" to JsonPrimitive(name))), null) },
        operativeId = "op1",
    )
    private val models = mutableListOf<QualificationsEditorViewModel>()

    /** On the real clock: a test's own clock runs on while it waits, and a busy machine then had the file given up as gone quiet. */
    @Before fun main() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        Robolectric.buildContentProvider(Drive::class.java).create("drive.test")
    }

    @After fun reset() {
        endAll(models)
        Dispatchers.resetMain()
    }

    /** The page, open and drawn. */
    private fun TestScope.model(): QualificationsEditorViewModel {
        val editor = QualificationsEditor(Engine, FirestoreWriter(Engine, Sink, PendingWrites()), Reader, StorageUploader(Engine, Store), { error("not here") }, OfflineGate(Engine), MutableStateFlow(true))
        return QualificationsEditorViewModel(editor, app).also { model ->
            models += model
            model.open(session, Engine, Listener, personId = null) { flowOf(ReadState.Ready(held)) }
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.ui.collect {} }
        }
    }

    /** The form once it is as [wanted]. */
    private suspend fun QualificationsEditorViewModel.form(wanted: (QualificationsForm) -> Boolean): QualificationsForm {
        fun PageState<QualificationsFormUi>.form() = ((this as? PageState.Ready)?.value as? QualificationsFormUi.Listed)?.form
        return ui.first { page -> page.form()?.let(wanted) == true }.form()!!
    }

    /** Picks [file], which has not come yet, for [id]; the answer ends once it has come to something. */
    private fun QualificationsEditorViewModel.pick(id: String, file: PickedFile): Job {
        val before = viewModelScope.coroutineContext.job.children.toSet()
        attach(id, file.uri)
        return (viewModelScope.coroutineContext.job.children.toSet() - before).single()
    }

    /** A picked file that cannot be read any more. */
    private fun gone(name: String): Uri = Uri.parse("content://drive.test/$name").also { Drive.files -= it }

    /** Save went ahead with the first certificate and left the second behind, without a word. */
    @Test fun saveWaitsForACertificateStillBeingCopied() = runTest {
        val model = model()
        model.attach("Q1", PickedFile("card.pdf").arrive().uri)
        assertTrue(model.form { it.hasChanges && it.preparing.isEmpty() }.canSave)

        val slow = PickedFile("ipaf.pdf")
        val copying = model.pick("Q2", slow)
        assertFalse(model.form { it.preparing == setOf("Q2") }.canSave)
        model.save()
        assertNotNull("not being saved: what was picked is still the form's", model.filled())
        assertFalse(model.form { it.preparing == setOf("Q2") }.saving)

        slow.arrive()
        copying.join()
        val ready = model.form { it.preparing.isEmpty() }
        assertTrue(ready.canSave)
        assertEquals(listOf("Q1", "Q2"), ready.rows.filter { it.pending != null }.map { it.id })
    }

    /** Gone from the drive, or its connection: said as that, and not as what the rulebook says of an empty file. */
    @Test fun aCertificateThatCannotBeReadIsSaidToBeSo() = runTest {
        val model = model()
        model.attach("Q1", gone("gone.pdf"))
        val form = model.form { it.problem != null && it.preparing.isEmpty() }
        assertEquals(app.getString(R.string.qualifications_edit_file_unreadable), form.problem)
        assertTrue(form.rows.none { it.pending != null })
    }

    /** What was said of the last file goes when another is picked, and refused in the same words that one counts as another refusal. */
    @Test fun aFileRefusedInTheSameWordsIsAnotherRefusal() = runTest {
        val model = model()
        model.attach("Q1", gone("one.pdf"))
        val first = model.form { it.problem != null && it.preparing.isEmpty() }
        val slow = PickedFile("ipaf.pdf")
        val copying = model.pick("Q2", slow)
        assertNull(model.form { it.preparing == setOf("Q2") }.problem)
        slow.arrive()
        copying.join()

        model.attach("Q1", gone("two.pdf"))
        val second = model.form { it.problem != null && it.preparing.isEmpty() }
        assertEquals(first.problem to first.refusals + 1, second.problem to second.refusals)
    }

    /** Two picked, and the second refused while the first was still copied. Failed before: the first came, and the refusal was gone unread. */
    @Test fun aRefusalStaysWhenAnotherFileComes() = runTest {
        val model = model()
        val slow = PickedFile("ipaf.pdf")
        val copying = model.pick("Q2", slow)
        model.attach("Q1", gone("card.pdf"))
        val refused = model.form { it.problem != null && it.preparing == setOf("Q2") }

        slow.arrive()
        copying.join()
        val after = model.form { it.preparing.isEmpty() }
        assertEquals(listOf("Q2"), after.rows.filter { it.pending != null }.map { it.id })
        assertEquals(refused.problem to refused.refusals, after.problem to after.refusals)
        // The next press takes it away, as before.
        model.setExpiryDay("Q1", "2027-01-01")
        assertNull(model.form { form -> form.rows.any { it.id == "Q1" && it.expiryDayKey != null } }.problem)
    }

    /** Cancelled while it was copied: the form is as saved, and stays so when the file does come. */
    @Test fun cancelLetsGoOfACertificateStillBeingCopied() = runTest {
        val model = model()
        val slow = PickedFile("late.pdf")
        val copying = model.pick("Q1", slow)
        model.form { it.preparing == setOf("Q1") }
        model.cancel()
        assertFalse(model.form { it.preparing.isEmpty() }.hasChanges)

        slow.arrive()
        copying.join()
        assertNull("nothing to save", model.filled())
        assertEquals("nor is its copy kept", emptyList<String>(), File(app.cacheDir, "qualification-certificates").list().orEmpty().toList())

        // The next one is this form's own.
        model.attach("Q1", PickedFile("next.pdf").arrive().uri)
        assertTrue(model.form { it.hasChanges && it.preparing.isEmpty() }.canSave)
    }

    /** Known issue #1552: presses not saved are what a tapped notice leaves the page open for; thrown away, there are none. */
    @Test fun pressesNotSavedAreUnsavedUntilCancel() = runTest {
        val model = model()
        assertFalse(model.unsaved)
        model.remove("Q1")
        assertTrue(model.unsaved)
        model.cancel()
        assertFalse(model.unsaved)
    }

    /** Its row gone, and Save grey with nothing on the page to say why. */
    @Test fun aQualificationTakenOffIsWaitedForNoLonger() = runTest {
        val model = model()
        val slow = PickedFile("late.pdf")
        val copying = model.pick("Q1", slow)
        model.form { it.preparing == setOf("Q1") }
        model.remove("Q1")
        val left = model.form { it.preparing.isEmpty() }
        assertEquals(listOf("Q2"), left.rows.map { it.id })
        assertTrue(left.canSave)

        slow.arrive()
        copying.join()
        val after = model.form { it.hasChanges }
        assertTrue(after.canSave)
        assertNull("nothing is said of it", after.problem)
        assertEquals("nor is its copy kept", emptyList<String>(), File(app.cacheDir, "qualification-certificates").list().orEmpty().toList())
    }

    /**
     * Known issue #1131: another file picked in the place of one the drive is still asked for, its name or the file itself. Failed
     * before: the first went on until it came, on the same slow line, and one that never did kept its thread.
     */
    @Test fun aCertificateReplacedByAnotherIsNoLongerAskedFor() = runTest {
        for (slowToSay in listOf(true, false)) {
            val model = model()
            val stuck = PickedFile("stuck-$slowToSay.pdf", slowToSay)
            val copying = model.pick("Q1", stuck)
            stuck.asked()
            model.attach("Q1", PickedFile("next.pdf").arrive().uri)
            copying.join()
            assertTrue("name $slowToSay: the drive is told to stop", stuck.toldToStop())
            val form = model.form { it.preparing.isEmpty() && it.rows.first().pending != null }
            assertTrue(form.canSave)
            assertNull("nothing is said of the first", form.problem)
            stuck.arrive()
        }
    }

    /** One that never comes: "Remove Certificate" lets go of it and another takes its place, the rest of the form kept. */
    @Test fun aCertificateThatNeverComesIsLetGoWithoutLosingTheRest() = runTest {
        val model = model()
        model.setExpiryDay("Q2", "2027-01-01")
        val stuck = PickedFile("stuck.pdf")
        val copying = model.pick("Q1", stuck)
        assertFalse(model.form { it.preparing == setOf("Q1") }.canSave)
        model.removeCertificate("Q1")
        val left = model.form { it.preparing.isEmpty() }
        assertTrue(left.canSave)
        assertEquals("2027-01-01", left.rows.first { it.id == "Q2" }.expiryDayKey)

        // Picked again while a second one is stuck too: the one picked last is the one.
        val second = PickedFile("second.pdf")
        val secondCopying = model.pick("Q1", second)
        model.attach("Q1", PickedFile("third.pdf").arrive().uri)
        assertTrue(model.form { it.preparing.isEmpty() && it.rows.first().pending != null }.canSave)
        stuck.arrive()
        second.arrive()
        copying.join()
        secondCopying.join()
        assertEquals("only the last one's copy is kept", 1, File(app.cacheDir, "qualification-certificates").list().orEmpty().size)
        assertTrue(model.form { it.hasChanges }.canSave)
    }
}
