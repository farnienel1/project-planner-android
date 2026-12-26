package us.projectplanner.android.data

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/**
 * The upload of a file put on a deadline or a task ([AttachmentUploader]) and the site audits to choose from
 * ([attachableAudits]), against hand-canned rulebook answers. The real paths and titles are checked on the emulator
 * (`AttachmentRulesTest`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AttachmentUploaderTest {
    private class FakeStore : ObjectStore {
        val puts = mutableListOf<String>()
        val deletes = mutableListOf<String>()
        var sending: suspend ((Long) -> Unit) -> Unit = { it(6) }
        override suspend fun put(path: String, file: File, contentType: String) = error("asks how much has gone up")
        override suspend fun put(path: String, file: File, contentType: String, onSent: (Long) -> Unit) { puts += path; sending(onSent) }
        override suspend fun delete(path: String) { deletes += path }
    }

    private fun text(args: JsonArray, key: String) = args[0].jsonObject[key]?.jsonPrimitive?.content.orEmpty()
    /** `jobIdQueryValues`: the id as given and in capitals. */
    private val spellings: (JsonArray) -> JsonElement = { a -> JsonArray(a[0].jsonArray.flatMap { listOf(it, JsonPrimitive(it.jsonPrimitive.content.uppercase())) }) }
    private var refuse: JsonElement = JsonNull
    private val answers: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "UPLOAD_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "detectUploadContentType" to { _ -> JsonPrimitive("application/pdf") },
        "uploadAllowed" to { a ->
            if (refuse is JsonNull) JsonObject(mapOf("allowed" to JsonPrimitive(true), "reason" to JsonNull, "message" to JsonNull, "contentType" to a[0].jsonObject.getValue("contentType")))
            else JsonObject(mapOf("allowed" to JsonPrimitive(false), "reason" to JsonPrimitive("type"), "message" to refuse))
        },
        "uploadFileExtension" to { _ -> JsonPrimitive("pdf") },
        "healthSafetyFileStoragePath" to { a -> JsonPrimitive("${text(a, "organizationId")}/${text(a, "jobId")}/${text(a, "category")}/${text(a, "uid")}_${text(a, "nowMs")}") },
        "taskFileStoragePath" to { a -> JsonPrimitive("${text(a, "organizationId")}/${text(a, "taskId")}/${text(a, "kind")}/${text(a, "uid")}_${text(a, "nowMs")}") },
        "taskViewerRole" to { _ -> JsonObject(emptyMap()) },
        "fileDeletePermission" to { a -> JsonObject(mapOf("allowed" to JsonPrimitive(text(a, "storagePath") !in kept))) },
    )
    private val kept = mutableSetOf<String>()
    private val store = FakeStore()
    private var signedIn: String? = "u-mia"
    private var link: suspend (String) -> String = { "https://files.test/$it" }
    private val session = Session(
        uid = "u-mia", email = null, organizationId = "org1", organizationName = "Test", timeZone = "Europe/London", permissionLevel = "manager",
        user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )
    private fun TestScope.uploader(engine: CannedEngine = CannedEngine(answers)) =
        AttachmentUploader(engine, StorageUploader(engine, store), { link(it) }, backgroundScope, { signedIn }, nowMs = { 1000 })
    private val source = UploadSource(File.createTempFile("attach", ".pdf").apply { deleteOnExit(); writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6)) }, "plan.pdf", "application/pdf", photo = false)
    private val deadline = AttachmentPlace.Deadline("job-1")

    @Test fun aFileGoesToTheRulebooksPathAndItsLinkIsGiven() = runTest {
        val sent = mutableListOf<Long>()
        assertEquals(
            AttachmentOutcome.Stored(StoredUpload("org1/job-1/deadlines/u-mia_1000", "https://files.test/org1/job-1/deadlines/u-mia_1000")),
            uploader().upload(session, deadline, source) { sent += it },
        )
        assertEquals(listOf(6L), sent)
        runCurrent()
        assertTrue(store.deletes.isEmpty())
    }

    @Test fun filesPickedTogetherNeverShareAName() = runTest {
        val up = uploader()
        up.upload(session, AttachmentPlace.Task("t-1", image = true), source)
        up.upload(session, AttachmentPlace.Task("t-1", image = false), source)
        up.upload(session, AttachmentPlace.Task("t-1", image = true), source)
        assertEquals(listOf("org1/t-1/image/u-mia_1000", "org1/t-1/file/u-mia_1001", "org1/t-1/image/u-mia_1002"), store.puts)
    }

    @Test fun evidenceGoesWithTheJobsVariations() = runTest {
        uploader().upload(session, AttachmentPlace.Variation("job-1"), source)
        assertEquals(listOf("org1/job-1/variations/u-mia_1000"), store.puts)
        assertEquals("variation_evidence", AttachmentPlace.Variation("job-1").kind)
    }

    /** A file taken off a list: false says it is still there. */
    @Test fun aRemovedFileIsDeletedOnlyWhereTheRulebookAllows() = runTest {
        kept += "theirs"
        assertEquals(listOf(true, false), listOf("mine", "theirs").map { uploader().remove(session, it, 900) })
        assertEquals(false, uploader(CannedEngine(answers - "fileDeletePermission")).remove(session, "mine", 900))
        signedIn = "u-other"
        assertEquals(false, uploader().remove(session, "mine", 900))
        assertEquals(listOf("mine"), store.deletes)
    }

    /** iOS asks for the link three times and then takes the file back: a path is never kept as a link. */
    @Test fun aFileWithoutALinkIsTakenBack() = runTest {
        var asked = 0
        link = { if (++asked < 3) throw IllegalStateException("offline") else "https://files.test/late" }
        assertEquals("https://files.test/late", (uploader().upload(session, deadline, source) as AttachmentOutcome.Stored).file.url)
        asked = 0
        link = { asked++; "" }
        assertEquals(AttachmentOutcome.Failed(), uploader().upload(session, deadline, source))
        assertEquals(3, asked)
        runCurrent()
        assertEquals(listOf(store.puts.last()), store.deletes)
    }

    @Test fun aRefusedFileSaysTheRulebooksWordsAndSendsNothing() = runTest {
        refuse = JsonPrimitive("Use a photo or a PDF.")
        assertEquals(AttachmentOutcome.Refused("Use a photo or a PDF."), uploader().upload(session, deadline, source))
        refuse = JsonNull
        assertEquals(AttachmentOutcome.RulesUnavailable, uploader(CannedEngine(answers - "healthSafetyFileStoragePath")).upload(session, deadline, source))
        assertTrue(store.puts.isEmpty())
    }

    /** Given up only when nothing is sent for the time allowed, never for taking long. */
    @Test fun aStalledUploadIsGivenUp() = runTest {
        store.sending = { sent -> repeat(5) { delay(900); sent(1L) } }
        assertTrue(uploader().upload(session, deadline, source, stallMs = 1000) is AttachmentOutcome.Stored)
        store.sending = { sent -> sent(1); awaitCancellation() }
        val from = currentTime
        assertEquals(AttachmentOutcome.Failed(stalled = true), uploader().upload(session, deadline, source, stallMs = 1000))
        assertEquals(1000L, currentTime - from)
        runCurrent()
        assertEquals(listOf(store.puts.last()), store.deletes)
    }

    /**
     * Known issue #1549: as Firebase Storage sends, in chunks that double from 256 KB, each counted only once all of it is up.
     * 10 MB at 12 KB a second shows nothing for nearly six minutes while its 4 MB chunk goes, and is not stalled.
     */
    @Test fun aBigFileOnAWeakSignalIsNotTakenForAStalledOne() = runTest {
        val size = 10L * 1024 * 1024
        val big = UploadSource(File.createTempFile("attach", ".pdf").apply { deleteOnExit(); java.io.RandomAccessFile(this, "rw").use { it.setLength(size) } }, "plan.pdf", "application/pdf", photo = false)
        store.sending = { sent ->
            var up = 0L
            var chunk = 256L * 1024
            while (up < size) {
                val next = minOf(chunk, size - up)
                delay(next * 1000 / (12 * 1024))
                up += next
                sent(up)
                chunk *= 2
            }
        }
        assertTrue(uploader().upload(session, deadline, big, stallMs = 60_000) is AttachmentOutcome.Stored)
        // Standing still: given up once its next chunk (4 MB) would have come at 10 KB a second; with little left, after the minute.
        for ((up, waited) in listOf(3_932_160L to 409_600L, size - 1000 to 60_000L)) {
            store.sending = { sent -> sent(up); awaitCancellation() }
            val from = currentTime
            assertEquals(AttachmentOutcome.Failed(stalled = true), uploader().upload(session, deadline, big, stallMs = 60_000))
            assertEquals(waited, currentTime - from)
        }
    }

    @Test fun anUploadThatFailsOrIsStoppedLeavesNothingBehind() = runTest {
        store.sending = { throw IllegalStateException("refused") }
        assertEquals(AttachmentOutcome.Failed(), uploader().upload(session, deadline, source))
        runCurrent()
        val hold = CompletableDeferred<Unit>()
        store.sending = { hold.await() }
        val going = async { uploader().upload(session, deadline, source, stallMs = 60_000) }
        runCurrent()
        going.cancel()
        runCurrent()
        assertEquals(store.puts, store.deletes)
    }

    /** Only while the same person is signed in, and only what `fileDeletePermission` allows. */
    @Test fun takingAFileBackAsksTheRulebook() = runTest {
        kept += "b"
        uploader().takeBack(session, listOf(StoredUpload("a", "x"), StoredUpload("b", "y")))
        runCurrent()
        assertEquals(listOf("a"), store.deletes)
        signedIn = "u-other"
        uploader().takeBack(session, listOf(StoredUpload("c", "z")))
        runCurrent()
        assertEquals(listOf("a"), store.deletes)
    }

    // MARK: - The site audits to choose from

    private class Rows(private val rows: List<PlannedRows>) : PlannedListener {
        val asked = mutableListOf<List<PlannedQuery>>()
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> { asked += queries; return flowOf(*rows.toTypedArray()) }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    /** The signed-in person as the read plans take them. */
    private fun viewer(operative: Boolean?, vararg ids: String): Flow<ViewerState> = flowOf(ViewerState.Ready(ReadViewer(
        JsonObject(mapOf("role" to JsonObject(listOfNotNull(operative?.let { "isOperativeMode" to JsonPrimitive(it) }).toMap()), "ids" to JsonArray(ids.map(::JsonPrimitive)))),
        ownBookingIds = emptyList(), email = null, enforcedReads = false, operativeOwnLeave = false,
    )))
    private val mia = viewer(false, "u-mia")

    /** Who sees which audit is `siteAuditsVisibleToViewer`'s answer (RULEBOOK §29), asked with the person's mode and every id. */
    @Test fun anOperativeIsOfferedTheAuditsTheRulebookShowsThem() = runTest {
        val documents = listOf("A-1", "A-2").map { StoredDocument(it, JsonObject(mapOf("id" to JsonPrimitive(it), "createdAtMs" to JsonPrimitive(1), "dayKey" to JsonPrimitive("2026-12-11")))) }
        val listener = Rows(listOf(PlannedRows(documents, fromCache = false, failedSources = 0)))
        val asked = mutableListOf<JsonArray>()
        val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
            "parseSiteAuditDocument" to { a -> a[1] },
            "siteAuditsVisibleToViewer" to { a -> asked += a; JsonArray(listOf((a[0] as JsonArray)[1])) },
            "siteAuditListOrder" to { a -> a[0] },
            "jobIdQueryValues" to spellings,
            "deadlineSiteAuditTitle" to { a -> a[0].jsonObject.getValue("id") },
            "taskDateText" to { _ -> JsonPrimitive("11 Dec 2026") },
        )
        val shown = attachableAudits(CannedEngine(rules), listener, session, viewer(true, "u-op", "u-old"), "job-1").toList().last()
        assertEquals(listOf("A-2"), (shown as AttachableAudits.Ready).audits.map { it.id })
        assertEquals(JsonArray(documents.map { it.data }), asked.single()[0])
        assertEquals(JsonObject(mapOf("operativeMode" to JsonPrimitive(true), "viewerIds" to JsonArray(listOf("u-op", "u-old").map(::JsonPrimitive)))), asked.single()[1])
        // No answer, or a person whose mode is not known: never every audit.
        for ((engine, who) in listOf(CannedEngine(rules - "siteAuditsVisibleToViewer") to viewer(true, "u-op"), CannedEngine(rules) to viewer(null, "u-op"), CannedEngine(rules) to flowOf(ViewerState.RulesUnavailable))) {
            assertEquals(AttachableAudits.RulesUnavailable, attachableAudits(engine, listener, session, who, "job-1").toList().last())
        }
        assertEquals(AttachableAudits.Loading, attachableAudits(CannedEngine(rules), listener, session, flowOf(ViewerState.Loading), "job-1").toList().last())
    }

    /** Known issue #792: audits the rules gave no answer for are asked for again on a Try again. */
    @Test fun tryAgainAsksForTheAuditsAgain() = runTest {
        val retries = ReadRetries()
        var answering = false
        val listener = object : PlannedListener by Rows(listOf(PlannedRows(emptyList(), fromCache = false, failedSources = 0))) {
            override val retryAsks: Flow<Unit> = retries.asked
        }
        val rules: Map<String, (JsonArray) -> JsonElement> = mapOf("jobIdQueryValues" to spellings, "siteAuditsVisibleToViewer" to { a -> if (answering) a[0] else JsonNull }, "siteAuditListOrder" to { a -> a[0] })
        var last: AttachableAudits? = null
        backgroundScope.launch { attachableAudits(CannedEngine(rules), listener, session, mia, "job-1").collect { last = it } }
        runCurrent()
        assertEquals(AttachableAudits.RulesUnavailable, last)
        answering = true
        retries.askAndWait()
        runCurrent()
        assertEquals(AttachableAudits.Ready(emptyList()), last)
    }

    /** In `siteAuditListOrder`'s order (1.198.0), as the job's Site audits page: here A-1, made first but for a later day. */
    @Test fun theJobsAuditsAreOfferedInTheRulebooksOrderUnderItsTitles() = runTest {
        fun audit(id: String, at: Long, title: String) = JsonObject(mapOf(
            "id" to JsonPrimitive(id), "createdAtMs" to JsonPrimitive(at), "customTitle" to JsonPrimitive(title), "type" to JsonPrimitive("Snagging"), "dayKey" to JsonPrimitive("2026-12-11"),
            "projectJobNumber" to JsonPrimitive("P104"), "projectName" to JsonPrimitive("High Street"), "authorName" to JsonPrimitive("Mia Manager"), "items" to JsonArray(listOf(JsonObject(emptyMap()), JsonObject(emptyMap()))),
        ))
        val documents = listOf(StoredDocument("A-1", audit("A-1", 1, "")), StoredDocument("A-2", audit("A-2", 2, "Riser cupboard")))
        val listener = Rows(listOf(PlannedRows(emptyList(), fromCache = true, failedSources = 0), PlannedRows(documents, fromCache = false, failedSources = 0)))
        val engine = CannedEngine(mapOf(
            "jobIdQueryValues" to spellings,
            "parseSiteAuditDocument" to { a -> a[1] },
            "siteAuditsVisibleToViewer" to { a -> a[0] },
            "siteAuditListOrder" to { a -> if (a[1] == JsonPrimitive(session.timeZone)) a[0] else JsonNull },
            "deadlineSiteAuditTitle" to { a -> JsonPrimitive("title of " + a[0].jsonObject.getValue("id").jsonPrimitive.content) },
            "taskDateText" to { _ -> JsonPrimitive("11 Dec 2026") },
        ))
        assertEquals(
            listOf(AttachableAudits.Loading, AttachableAudits.Ready(listOf("A-1", "A-2").map { AttachableAudit(it, "title of $it", "Snagging", "P104 High Street", "Mia Manager", 2, "11 Dec 2026") })),
            attachableAudits(engine, listener, session, mia, "job-1").toList(),
        )
        assertEquals("every spelling of the job's id, as its own page asks", listOf<PlannedQuery>(PlannedQuery.Where("siteAudits", "projectId", "in", listOf("job-1", "JOB-1"))), listener.asked.single())
        assertEquals(AttachableAudits.RulesUnavailable, attachableAudits(CannedEngine(mapOf("jobIdQueryValues" to spellings)), listener, session, mia, "job-1").toList().last())
        // Without the ids to ask for, the rules are what is missing; nothing is listened to.
        listener.asked.clear()
        assertEquals(AttachableAudits.RulesUnavailable, attachableAudits(CannedEngine(emptyMap()), listener, session, mia, "job-1").first())
        assertEquals(emptyList<List<PlannedQuery>>(), listener.asked)
    }

    /** Offline with none kept on the phone the listener never says more: it says so after the wait, never "none" and never for ever loading. */
    @Test fun withNoServerAnswerTheAuditsAreNotLoadedYet() = runTest {
        val nothing = PlannedRows(emptyList(), fromCache = true, failedSources = 0)
        val server = MutableStateFlow(nothing)
        val listener = object : PlannedListener by Rows(emptyList()) {
            override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = server
        }
        val seen = mutableListOf<AttachableAudits>()
        val rules: Map<String, (JsonArray) -> JsonElement> = mapOf("jobIdQueryValues" to spellings, "siteAuditsVisibleToViewer" to { a -> a[0] }, "siteAuditListOrder" to { a -> a[0] })
        backgroundScope.launch { attachableAudits(CannedEngine(rules), listener, session, mia, "job-1", offlineWaitMs = 1_000).collect { seen += it } }
        advanceTimeBy(999)
        assertEquals(listOf<AttachableAudits>(AttachableAudits.Loading), seen)
        advanceTimeBy(2)
        assertEquals(listOf(AttachableAudits.Loading, AttachableAudits.NotLoaded), seen)
        // Back online, the server says there are none.
        server.value = PlannedRows(emptyList(), fromCache = false, failedSources = 0)
        runCurrent()
        assertEquals(AttachableAudits.Ready(emptyList()), seen.last())
        // A listener that fails is not "none" either, and is not waited for.
        server.value = PlannedRows(emptyList(), fromCache = false, failedSources = 1)
        runCurrent()
        assertEquals(AttachableAudits.NotLoaded, seen.last())
    }
}
