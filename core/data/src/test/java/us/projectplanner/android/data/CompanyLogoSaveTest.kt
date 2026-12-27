package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.cannedOfflineRules
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.cannedUploadStalled
import us.projectplanner.android.rulebook.CompanyLogoCopy
import java.io.File

/**
 * Company details' logo ([OrganisationSettingsEditor.saveCompanyLogo], parity A71, P111 b) against hand-canned rulebook
 * answers copied from web `lib/canonical/companyLogo.ts` and `uploadPolicy.ts` for the inputs used here: an admin,
 * online only; the file goes through `uploadAllowed('company_logo')` to `companyLogoStoragePath`, a new object named by
 * the uploader and the time; then its download link is written on `organizations/{orgId}` as `companyLogoWriteFields`
 * says (partial update, server time, write metadata), in iOS's order. Remove writes the removal and deletes nothing.
 * The real answers: core/rulebook `CompanyLogoRulesTest`.
 */
class CompanyLogoSaveTest {
    private class FakeStore : ObjectStore {
        val puts = mutableListOf<Pair<String, String>>()
        val deletes = mutableListOf<String>()
        var fail: Exception? = null
        /** Holds a put after its bytes have landed, as an upload whose success answer has not come back yet. */
        var hold: CompletableDeferred<Unit>? = null
        override suspend fun put(path: String, file: File, contentType: String) {
            fail?.let { throw it }
            puts += path to contentType
            hold?.await()
        }
        override suspend fun delete(path: String) { deletes += path }
    }

    private val url = "https://firebasestorage.googleapis.com/v0/b/x/o/logo?alt=media&token=t"
    private val tooLarge = "This file is too large. Use a photo (JPEG, PNG, HEIC or WebP) or a PDF, up to 5 MB."
    private val pathsAsked = mutableListOf<JsonObject>()

    private val answers: Map<String, (JsonArray) -> JsonElement> = cannedOfflineRules + cannedUploadStalled + mapOf<String, (JsonArray) -> JsonElement>(
        "permissionLevelOf" to { a -> JsonPrimitive(if (a[0].jsonObject["adminAccess"] == JsonPrimitive(true)) "admin" else "manager") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "UPLOAD_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "UPLOAD_DIMENSION_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "imageDimensionsFromHeader" to { _ -> JsonObject(mapOf("width" to JsonPrimitive(800), "height" to JsonPrimitive(400))) },
        "photoPrepareRefusal" to { a ->
            if (a[0].jsonObject["sizeBytes"]!!.jsonPrimitive.long > 40) {
                JsonObject(mapOf("reason" to JsonPrimitive("bytes"), "message" to JsonPrimitive("This photo is too large to prepare.")))
            } else JsonNull
        },
        // As `detectUploadContentType` reads these test files' first byte (JPEG 0xFF, HEIC 0x00, else unknown).
        "detectUploadContentType" to { a ->
            when (a[0].jsonArray.firstOrNull()?.jsonPrimitive?.int) {
                0xFF -> JsonPrimitive("image/jpeg")
                0 -> JsonPrimitive("image/heic")
                else -> JsonNull
            }
        },
        "UPLOAD_ALLOWED_TYPES" to { _ -> JsonObject(mapOf("company_logo" to JsonObject(mapOf("maxBytes" to JsonPrimitive(5L * 1024 * 1024))))) },
        "uploadRefusalMessage" to { a -> JsonPrimitive(if (a[1].jsonPrimitive.content == "too_large") tooLarge else "refused") },
        "uploadAllowed" to { a ->
            val input = a[0].jsonObject
            when {
                input["kind"]!!.jsonPrimitive.content != "company_logo" -> error("wrong kind")
                input["sizeBytes"]!!.jsonPrimitive.long > 20 ->
                    JsonObject(mapOf("allowed" to JsonPrimitive(false), "reason" to JsonPrimitive("too_large"), "message" to JsonPrimitive(tooLarge)))
                else -> JsonObject(mapOf("allowed" to JsonPrimitive(true), "contentType" to JsonPrimitive(input["contentType"]!!.jsonPrimitive.content)))
            }
        },
        "uploadFileExtension" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.substringAfterLast('.', "").lowercase()) },
        "companyLogoStoragePath" to { a ->
            val input = a[0].jsonObject
            pathsAsked += input
            val org = input["organizationId"]!!.jsonPrimitive.content
            val ext = input["fileName"]!!.jsonPrimitive.content.substringAfterLast('.').lowercase()
            JsonPrimitive(if (org.isBlank()) "" else "organizations/$org/branding/company_logo/${input["uid"]!!.jsonPrimitive.content}_${input["nowMs"]!!.jsonPrimitive.long}.$ext")
        },
        "companyLogoWriteFields" to { a ->
            val value = a[0].jsonPrimitive.content.trim()
            JsonObject(mapOf(
                "set" to JsonObject(if (value.isEmpty()) emptyMap() else mapOf("companyLogoURL" to JsonPrimitive(value))),
                "remove" to JsonArray(if (value.isEmpty()) listOf(JsonPrimitive("companyLogoURL")) else emptyList()),
                "serverTimeFields" to JsonArray(listOf(JsonPrimitive("updatedAt"))),
                "withWriteMetadata" to JsonPrimitive(true),
            ))
        },
        "COMPANY_LOGO_COPY" to { _ ->
            JsonObject(listOf("title", "upload", "clearSelection", "remove", "footer", "unreadable", "previewFailed", "saveFailed").associateWith { JsonPrimitive(it.uppercase()) })
        },
    )

    private val sink = FakeSink()
    private val store = FakeStore()
    private val online = MutableStateFlow(true)
    private val linksAsked = mutableListOf<String>()
    private var linkFails = false
    private var linkHold: CompletableDeferred<Unit>? = null

    private fun editor(engine: CannedEngine = CannedEngine(answers)) = OrganisationSettingsEditor(
        engine,
        FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000),
        OfflineGate(engine),
        online,
        nowMs = { 1_700_000_000_000 },
        uploader = StorageUploader(engine, store, Dispatchers.Unconfined),
        links = FileLinks { p ->
            linksAsked += p
            linkHold?.await()
            if (linkFails) throw IllegalStateException("Object does not exist") else url
        },
    )

    private fun session(admin: Boolean = true) = Session(
        uid = "u1", email = null, organizationId = "o1", organizationName = "Acme", timeZone = "Europe/London",
        permissionLevel = if (admin) "admin" else "manager", user = JsonObject(emptyMap()),
        userDocument = JsonObject(if (admin) mapOf("adminAccess" to JsonPrimitive(true)) else emptyMap()),
    )

    private fun png(size: Int = 10): UploadSource = UploadSource(
        File.createTempFile("logo", ".png").apply {
            deleteOnExit()
            writeBytes(ByteArray(size) { 1 })
        },
        "Logo.PNG", "image/png", photo = true,
    )

    private fun upload(source: UploadSource = png()) = CompanyLogoChange.Upload(source, "image/png")

    /** Known issue #1549: on a dead signal it ends after a minute with nothing sent, and leaves no file behind. */
    @Test
    fun aLogoThatStandsStillIsGivenUp() = runTest {
        store.hold = CompletableDeferred()
        val outcome = withTimeoutOrNull(10 * 60_000L) { editor().saveCompanyLogo(session(), upload()) }
        assertEquals(SettingsSave.Failed("Logo.PNG stopped uploading. Check your connection and retry.", LOGO_UPLOAD_FAILED_CODE), outcome)
        assertEquals("a minute after it stood still", 60_000L, testScheduler.currentTime)
        assertEquals(1, store.puts.size)
        assertEquals(store.puts.map { it.first }, store.deletes)
        assertTrue(sink.written.isEmpty() && linksAsked.isEmpty())
    }

    @Test fun theLogoIsANewObjectThenItsLinkIsWrittenAsTheRulebookSays() = runTest {
        assertEquals(SettingsSave.Saved, editor().saveCompanyLogo(session(), upload()))
        val path = "organizations/o1/branding/company_logo/u1_1700000000000.png"
        assertEquals(listOf(path to "image/png"), store.puts)
        assertEquals("the picked name goes to the rulebook, which uses its extension", "Logo.PNG", pathsAsked.single()["fileName"]!!.jsonPrimitive.content)
        assertEquals(listOf(path), linksAsked)
        val (doc, fields) = sink.written.single()
        assertEquals("organizations/o1", doc)
        assertEquals(mapOf("companyLogoURL" to url, "updatedAt" to "SERVER_TIME", "updatedBy" to "u1", "updatedFrom" to "android"), fields)
        assertTrue("never a merge", sink.sets.isEmpty())
    }

    @Test fun removeWritesTheRemovalAndDeletesNoFile() = runTest {
        assertEquals(SettingsSave.Saved, editor().saveCompanyLogo(session(), CompanyLogoChange.Remove))
        assertTrue(store.puts.isEmpty())
        assertTrue("the old logo stays in Storage, as iOS", store.deletes.isEmpty())
        val (_, fields) = sink.written.single()
        assertEquals("DELETE", fields["companyLogoURL"])
        assertEquals("SERVER_TIME", fields["updatedAt"])
    }

    @Test fun aManagerOrOfflineChangesNothing() = runTest {
        assertEquals(SettingsSave.NotAllowed, editor().saveCompanyLogo(session(admin = false), upload()))
        online.value = false
        assertEquals(SettingsSave.Offline("Connect to the internet to change this"), editor().saveCompanyLogo(session(), CompanyLogoChange.Remove))
        assertTrue(store.puts.isEmpty())
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aRefusedFileIsNotUploadedOrWritten() = runTest {
        assertEquals(SettingsSave.Invalid(tooLarge), editor().saveCompanyLogo(session(), upload(png(size = 30))))
        assertTrue(store.puts.isEmpty())
        assertTrue(sink.written.isEmpty())
    }

    @Test fun thePickTimeCheckIsUploadAllowed() = runTest {
        assertEquals(UploadCheckResult.Allowed("image/png"), editor().checkLogo(png()))
        assertEquals(UploadCheckResult.Refused(tooLarge), editor().checkLogo(png(size = 30)))
        assertEquals(
            CompanyLogoCopy("TITLE", "UPLOAD", "CLEARSELECTION", "REMOVE", "FOOTER", "UNREADABLE", "PREVIEWFAILED", "SAVEFAILED"),
            editor().logoCopy(),
        )
    }

    @Test fun aFailedUploadOrLinkWritesNothing() = runTest {
        store.fail = IllegalStateException("User does not have permission to access this object.")
        assertEquals(
            "worded as the logo's failure (LOGO_UPLOAD_FAILED_CODE)",
            SettingsSave.Failed("User does not have permission to access this object.", LOGO_UPLOAD_FAILED_CODE),
            editor().saveCompanyLogo(session(), upload()),
        )
        assertTrue(linksAsked.isEmpty())
        // Known issue #1749: it may have landed all the same, its answer lost.
        val path = "organizations/o1/branding/company_logo/u1_1700000000000.png"
        assertEquals(listOf(path), store.deletes)
        store.fail = null
        linkFails = true
        assertEquals(SettingsSave.Failed("Object does not exist", LOGO_UPLOAD_FAILED_CODE), editor().saveCompanyLogo(session(), upload()))
        assertEquals(1, store.puts.size)
        assertEquals("a link that failed keeps its file, as on the iPhone", listOf(path), store.deletes)
        assertTrue(sink.written.isEmpty())
    }

    /** Known issue #1748: the signal drops once the file is up; Storage itself would go on trying for minutes. */
    @Test fun aLinkThatNeverComesIsGivenUp() = runTest {
        linkHold = CompletableDeferred()
        val outcome = withTimeoutOrNull(10 * 60_000L) { editor().saveCompanyLogo(session(), upload()) }
        assertEquals(SettingsSave.Failed("Logo.PNG stopped uploading. Check your connection and retry.", LOGO_UPLOAD_FAILED_CODE), outcome)
        assertEquals(15_000L, testScheduler.currentTime)
        assertTrue(sink.written.isEmpty() && store.deletes.isEmpty())
    }

    @Test fun noPathOrNoBuilderAnswerWritesNothing() = runTest {
        val noPath = CannedEngine(answers - "companyLogoStoragePath")
        assertEquals(SettingsSave.RulesUnavailable, editor(noPath).saveCompanyLogo(session(), upload()))
        assertTrue(store.puts.isEmpty())
        val noBuilder = CannedEngine(answers - "companyLogoWriteFields")
        assertEquals(SettingsSave.RulesUnavailable, editor(noBuilder).saveCompanyLogo(session(), CompanyLogoChange.Remove))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun withoutTheUploaderTheLogoCannotChange() = runTest {
        val e = CannedEngine(answers)
        val bare = OrganisationSettingsEditor(e, FirestoreWriter(e, sink, PendingWrites(), waitMillis = 1_000), OfflineGate(e), online)
        assertEquals(SettingsSave.RulesUnavailable, bare.saveCompanyLogo(session(), upload()))
        assertEquals(UploadCheckResult.RulesUnavailable, bare.checkLogo(png()))
    }

    /** Review of #353 (3): Discard while the logo is on its way writes nothing, and the new object is deleted again. */
    @Test fun cancelledAfterTheUploadWritesNothingAndDeletesTheNewObject() = runTest(UnconfinedTestDispatcher()) {
        linkHold = CompletableDeferred()
        var answer: SettingsSave? = null
        val job = launch { answer = editor().saveCompanyLogo(session(), upload()) }
        assertEquals(1, store.puts.size)
        job.cancel()
        linkHold!!.complete(Unit)
        assertNull(answer)
        assertTrue("a late finish never writes", sink.written.isEmpty())
        assertEquals(listOf("organizations/o1/branding/company_logo/u1_1700000000000.png"), store.deletes)
    }

    /** Second review of #353: a Discard landing as the upload finishes (its answer lost) still deletes the new object. */
    @Test fun cancelledAsTheUploadFinishesDeletesTheNewObject() = runTest(UnconfinedTestDispatcher()) {
        store.hold = CompletableDeferred()
        var answer: SettingsSave? = null
        val job = launch { answer = editor().saveCompanyLogo(session(), upload()) }
        assertEquals("the bytes are in Storage", 1, store.puts.size)
        job.cancel()
        assertNull(answer)
        assertTrue(sink.written.isEmpty())
        assertEquals(listOf("organizations/o1/branding/company_logo/u1_1700000000000.png"), store.deletes)
    }

    /** Review of #353 (1): a picked photo is checked before its redraw, and its type read from its bytes. */
    @Test fun aPhotoIsCheckedAndItsTypeReadBeforeTheRedraw() = runTest {
        val jpeg = File.createTempFile("logo", ".jpg").apply { deleteOnExit(); writeBytes(ByteArray(10) { if (it == 0) 0xFF.toByte() else 1 }) }
        val heic = File.createTempFile("logo", ".heic").apply { deleteOnExit(); writeBytes(ByteArray(10) { if (it == 0) 0 else 1 }) }
        val big = File.createTempFile("logo", ".png").apply { deleteOnExit(); writeBytes(ByteArray(50) { 1 }) }
        assertEquals(LogoPhotoCheck.Ready("image/jpeg", 5L * 1024 * 1024), editor().logoPhotoCheck(jpeg))
        assertEquals(LogoPhotoCheck.Ready("image/heic", 5L * 1024 * 1024), editor().logoPhotoCheck(heic))
        assertEquals(LogoPhotoCheck.Refused("This photo is too large to prepare."), editor().logoPhotoCheck(big))
        assertEquals(tooLarge, editor().logoTooLarge())
        assertEquals(LogoPhotoCheck.RulesUnavailable, editor(CannedEngine(answers - "detectUploadContentType")).logoPhotoCheck(jpeg))
    }

    /** Two logos that start in one millisecond are two files: the one's clean-up never deletes the other. */
    @Test fun twoLogosOfOneMillisecondAreTwoFiles() = runTest {
        val editor = editor()
        repeat(2) { editor.saveCompanyLogo(session(), upload()) }
        assertEquals(listOf("u1_1700000000000.png", "u1_1700000000001.png"), store.puts.map { it.first.substringAfterLast('/') })
    }
}
