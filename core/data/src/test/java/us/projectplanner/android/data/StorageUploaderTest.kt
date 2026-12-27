package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import java.io.File

/**
 * The shared upload helper's plumbing ([StorageUploader]) against hand-canned rulebook answers: it asks
 * `photoPrepareRefusal`, `detectUploadContentType` and `uploadAllowed` before a byte leaves the phone, uploads with the
 * type `uploadAllowed` gives to the path the caller's export gives, refuses with the rulebook's words, never guesses
 * without an answer, cancels with its caller and deletes best effort. The real answers are tested on the emulator
 * (`PayeClaimRulesTest`), the real Storage rules by `PayeClaimRulesEmulatorTest`.
 */
class StorageUploaderTest {
    private class FakeStore : ObjectStore {
        val puts = mutableListOf<Triple<String, String, Long>>()
        val deletes = mutableListOf<String>()
        var hold: CompletableDeferred<Unit>? = null
        var failDeletes = setOf<String>()
        override suspend fun put(path: String, file: File, contentType: String) {
            hold?.await()
            puts += Triple(path, contentType, file.length())
        }
        override suspend fun delete(path: String) {
            if (path in failDeletes) throw IllegalStateException("refused")
            deletes += path
        }
    }

    private val tooLarge = "This file is too large. Use a photo (JPEG, PNG, HEIC or WebP) or a PDF, up to 10 MB."

    private fun answers(extra: Map<String, (JsonArray) -> JsonElement> = emptyMap()): Map<String, (JsonArray) -> JsonElement> = mapOf<String, (JsonArray) -> JsonElement>(
        "UPLOAD_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "UPLOAD_DIMENSION_HEAD_BYTES" to { _ -> JsonPrimitive(8) },
        "imageDimensionsFromHeader" to { a -> if ((a[0] as JsonArray).size >= 4) JsonObject(mapOf("width" to JsonPrimitive(4000), "height" to JsonPrimitive(3000))) else JsonNull },
        "photoPrepareRefusal" to { a ->
            val w = a[0].jsonObject["width"]?.jsonPrimitive?.int ?: 0
            if (w > 9000) JsonObject(mapOf("reason" to JsonPrimitive("pixels"), "message" to JsonPrimitive("This photo is too large to use."))) else JsonNull
        },
        "detectUploadContentType" to { a -> if ((a[0] as JsonArray).firstOrNull()?.jsonPrimitive?.int == 0xFF) JsonPrimitive("image/jpeg") else JsonNull },
        "uploadAllowed" to { a ->
            val input = a[0].jsonObject
            if (input["sizeBytes"]!!.jsonPrimitive.long > 10) {
                JsonObject(mapOf("allowed" to JsonPrimitive(false), "reason" to JsonPrimitive("too_large"), "message" to JsonPrimitive(tooLarge)))
            } else if (input["contentType"]!!.jsonPrimitive.content.isEmpty()) {
                JsonObject(mapOf("allowed" to JsonPrimitive(false), "reason" to JsonPrimitive("type"), "message" to JsonNull))
            } else {
                JsonObject(mapOf("allowed" to JsonPrimitive(true), "reason" to JsonNull, "message" to JsonNull, "contentType" to input["contentType"]!!))
            }
        },
        "uploadRefusalMessage" to { a -> JsonPrimitive("Refused: ${a[1].jsonPrimitive.content}") },
        "uploadFileExtension" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.substringAfterLast('.', "").lowercase()) },
    ) + extra

    private fun file(vararg bytes: Int): File = File.createTempFile("upload", ".bin").apply {
        deleteOnExit()
        writeBytes(ByteArray(bytes.size) { bytes[it].toByte() })
    }

    private val jpeg = intArrayOf(0xFF, 0xD8, 0xFF, 0xE0, 1, 2)

    @Test
    fun aCameraPhotoIsCheckedThenUploadedWithTheDetectedTypeToTheExportsPath() = runTest {
        val engine = CannedEngine(answers())
        val store = FakeStore()
        val asked = mutableListOf<String>()
        val outcome = StorageUploader(engine, store).upload("paye_claim_evidence", UploadSource(file(*jpeg), "camera.jpg", null, photo = true)) { ext ->
            asked += ext
            "organizations/o/payeClaims/u/u_1.$ext"
        }
        assertEquals(UploadOutcome.Uploaded("organizations/o/payeClaims/u/u_1.jpg", "image/jpeg"), outcome)
        assertEquals(listOf("jpg"), asked)
        assertEquals(listOf(Triple("organizations/o/payeClaims/u/u_1.jpg", "image/jpeg", 6L)), store.puts)
        // The photo was judged on its size and header dimensions before the kind's own check.
        assertTrue(engine.calls.indexOf("photoPrepareRefusal") < engine.calls.indexOf("uploadAllowed"))
    }

    @Test
    fun aPhotoOverThePixelLimitIsRefusedWithTheRulebooksWordsAndNothingIsUploaded() = runTest {
        val engine = CannedEngine(answers(mapOf("imageDimensionsFromHeader" to { _ -> JsonObject(mapOf("width" to JsonPrimitive(10000), "height" to JsonPrimitive(6000))) })))
        val store = FakeStore()
        val outcome = StorageUploader(engine, store).upload("paye_claim_evidence", UploadSource(file(*jpeg), "a.jpg", "image/jpeg", true)) { "p" }
        assertEquals(UploadOutcome.Refused("This photo is too large to use."), outcome)
        assertTrue(store.puts.isEmpty())
    }

    @Test
    fun aFileOverTheKindsCapIsRefusedByUploadAllowed() = runTest {
        val store = FakeStore()
        val big = file(*IntArray(11) { 0x25 })
        val outcome = StorageUploader(CannedEngine(answers()), store).upload("paye_claim_evidence", UploadSource(big, "a.pdf", "application/pdf", false)) { "p" }
        assertEquals(UploadOutcome.Refused(tooLarge), outcome)
        assertTrue(store.puts.isEmpty())
    }

    @Test
    fun aRefusalWithoutWordsTakesUploadRefusalMessage() = runTest {
        val outcome = StorageUploader(CannedEngine(answers()), FakeStore()).check("paye_claim_evidence", UploadSource(file(0x41, 0x42), "a.txt", null, false))
        assertEquals(UploadCheckResult.Refused("Refused: type"), outcome)
    }

    @Test
    fun noRulebookAnswerIsRulesUnavailableAndNothingIsUploaded() = runTest {
        val store = FakeStore()
        val engine = CannedEngine(answers() - "uploadAllowed")
        val outcome = StorageUploader(engine, store).upload("paye_claim_evidence", UploadSource(file(*jpeg), "a.jpg", "image/jpeg", false)) { "p" }
        assertEquals(UploadOutcome.RulesUnavailable, outcome)
        val noPath = StorageUploader(CannedEngine(answers()), store).upload("paye_claim_evidence", UploadSource(file(*jpeg), "a.jpg", "image/jpeg", false)) { null }
        assertEquals(UploadOutcome.RulesUnavailable, noPath)
        assertTrue(store.puts.isEmpty())
    }

    @Test
    fun cancellingTheCallerCancelsTheUpload() = runTest {
        val store = FakeStore().apply { hold = CompletableDeferred() }
        val job = async { StorageUploader(CannedEngine(answers()), store).upload("paye_claim_evidence", UploadSource(file(*jpeg), "a.jpg", "image/jpeg", false)) { "p.jpg" } }
        runCurrent()
        job.cancel()
        runCurrent()
        assertTrue(job.isCancelled)
        assertTrue(store.puts.isEmpty())
    }

    @Test
    fun thePathIsHeardBeforeTheBytesAreSentAndNotForARefusal() = runTest {
        val store = FakeStore().apply { hold = CompletableDeferred() }
        val heard = mutableListOf<String>()
        // The head bytes are read in place, so the test scheduler runs the whole check before the put.
        val uploader = StorageUploader(CannedEngine(answers()), store, kotlinx.coroutines.Dispatchers.Unconfined)
        val job = async { uploader.upload("paye_claim_evidence", UploadSource(file(*jpeg), "a.jpg", "image/jpeg", false), onStarting = { heard += it }) { "p.jpg" } }
        runCurrent()
        // Still uploading: the caller already knows the path, so a Cancel now can clean it up.
        assertEquals(listOf("p.jpg"), heard)
        assertTrue(store.puts.isEmpty())
        job.cancel()
        runCurrent()
        val refused = uploader.upload("paye_claim_evidence", UploadSource(file(*IntArray(11) { 0xFF }), "a.jpg", "image/jpeg", false), onStarting = { heard += it }) { "q.jpg" }
        assertEquals(UploadOutcome.Refused(tooLarge), refused)
        assertEquals(listOf("p.jpg"), heard)
    }

    @Test
    fun deletesAreBestEffort() = runTest {
        val store = FakeStore().apply { failDeletes = setOf("b") }
        val deleted = StorageUploader(CannedEngine(answers()), store).deleteEach(listOf("a", "b", "c"))
        assertEquals(listOf("a", "c"), deleted)
    }

    @Test
    fun aFileThatIsGoneIsRefusedWithTheRulebooksEmptyWordsNotThrown() = runTest {
        val empty = "This file is empty. Use a photo (JPEG, PNG, HEIC or WebP) or a PDF, up to 10 MB."
        val engine = CannedEngine(
            answers(
                mapOf(
                    "uploadAllowed" to { a ->
                        val input = a[0].jsonObject
                        assertEquals(0L, input["sizeBytes"]!!.jsonPrimitive.long)
                        JsonObject(mapOf("allowed" to JsonPrimitive(false), "reason" to JsonPrimitive("empty"), "message" to JsonPrimitive(empty)))
                    },
                ),
            ),
        )
        val gone = File(file(*jpeg).path + ".gone")
        val result = StorageUploader(engine, FakeStore()).check("paye_claim_evidence", UploadSource(gone, "photo.jpg", null, photo = true))
        assertEquals(UploadCheckResult.Refused(empty), result)
    }

    @Test
    fun beforeCopyingTheSizeAloneIsCheckedWithUploadAllowed() = runTest {
        val engine = CannedEngine(answers())
        val uploader = StorageUploader(engine, FakeStore())
        assertEquals(UploadCheckResult.Refused(tooLarge), uploader.checkBeforeCopy("paye_claim_evidence", "big.pdf", "application/pdf", 11))
        assertEquals(null, uploader.checkBeforeCopy("paye_claim_evidence", "small.pdf", "application/pdf", 5))
        assertTrue("detectUploadContentType" !in engine.calls)
    }

    // MARK: - Photos that are redrawn before they are uploaded (claim evidence, #71)

    /** A photo over the kind's cap may be picked: it is judged on `photoPrepareRefusal`, and on the cap once redrawn. */
    @Test fun aPhotoToRedrawIsNotJudgedOnTheCap() = runTest {
        val sizes = mutableListOf<Long>()
        val engine = CannedEngine(answers(mapOf("photoPrepareRefusal" to { a ->
            val size = a[0].jsonObject["sizeBytes"]!!.jsonPrimitive.long
            sizes += size
            if (size > 100) JsonObject(mapOf("reason" to JsonPrimitive("bytes"), "message" to JsonPrimitive("Over 40 MB."))) else JsonNull
        })))
        val uploader = StorageUploader(engine, FakeStore())
        val big = file(*jpeg, *IntArray(20))
        val photo = UploadSource(big, "site.jpg", null, photo = false)
        assertEquals(UploadCheckResult.Refused(tooLarge), uploader.check("paye_claim_evidence", photo))
        assertEquals(UploadCheckResult.Allowed("image/jpeg"), uploader.checkPick("paye_claim_evidence", photo))
        assertEquals(UploadCheckResult.Refused("Over 40 MB."), uploader.checkPick("paye_claim_evidence", photo.copy(file = file(*jpeg, *IntArray(200)))))
        // Before it is copied too.
        assertEquals(null, uploader.checkPickBeforeCopy("paye_claim_evidence", "site.jpg", "image/jpeg", 26))
        assertEquals(UploadCheckResult.Refused("Over 40 MB."), uploader.checkPickBeforeCopy("paye_claim_evidence", "site.jpg", "image/jpeg", 206))
        assertEquals(listOf(26L, 206L, 26L, 206L), sizes)
    }

    @Test fun aPdfPickIsStillJudgedOnTheCap() = runTest {
        val uploader = StorageUploader(CannedEngine(answers()), FakeStore())
        val pdf = UploadSource(file(*IntArray(20)), "bill.pdf", "application/pdf", photo = false)
        assertEquals(UploadCheckResult.Refused(tooLarge), uploader.checkPick("paye_claim_evidence", pdf))
        assertEquals(UploadCheckResult.Refused(tooLarge), uploader.checkPickBeforeCopy("paye_claim_evidence", "bill.pdf", "application/pdf", 20))
        assertEquals(null, uploader.checkPickBeforeCopy("paye_claim_evidence", "bill.pdf", "application/pdf", 9))
    }

    /** What `preparePick` is told of each kind of file: a photo is redrawn (its cap is for the redraw), a PDF goes as it is. */
    @Test fun aPickedPhotoIsToldApartFromAPdf() = runTest {
        val types = "UPLOAD_ALLOWED_TYPES" to { _: JsonArray -> JsonObject(mapOf("health_safety" to JsonObject(mapOf("maxBytes" to JsonPrimitive(10))))) }
        fun picks(vararg extra: Pair<String, (JsonArray) -> JsonElement>) = StorageUploader(CannedEngine(answers(mapOf(types, *extra))), FakeStore()).picks("health_safety")
        val heic = UploadSource(file(*IntArray(26)), "site.heic", "image/heic", photo = false)
        val pdf = UploadSource(file(0x25, 0x50), "plan.pdf", "application/pdf", photo = false)
        assertEquals(LogoPhotoCheck.Ready("image/heic", 10), picks().photo(heic))
        assertEquals(null, picks().photo(pdf))
        assertEquals(LogoPhotoCheck.Refused(tooLarge), picks().photo(pdf.copy(file = file(*IntArray(11)))))
        assertEquals(LogoPhotoCheck.Refused("This photo is too large to use."), picks("imageDimensionsFromHeader" to { _ -> JsonObject(mapOf("width" to JsonPrimitive(10000), "height" to JsonPrimitive(6000))) }).photo(heic))
        // The photo as it goes up is judged on the cap.
        assertEquals(UploadCheckResult.Refused(tooLarge), picks().asUploaded(heic))
        assertEquals("Refused: too_large", picks().tooLarge())
        // No answer is never "not a photo".
        for (silent in listOf("uploadAllowed", "UPLOAD_ALLOWED_TYPES", "photoPrepareRefusal")) {
            val engine = CannedEngine(answers(mapOf(types)) - silent)
            assertEquals(silent, LogoPhotoCheck.RulesUnavailable, StorageUploader(engine, FakeStore()).picks("health_safety").photo(heic))
        }
    }

    // MARK: - The moment a file is named with

    /** Two files that start in one millisecond would else have one name, and the second would take the first's place. */
    @Test fun noTwoFilesAreNamedWithOneMoment() {
        val uploader = StorageUploader(CannedEngine(answers()), FakeStore())
        assertEquals(listOf(1000L, 1001L, 1002L, 5000L), listOf(1000L, 1000L, 1001L, 5000L).map(uploader::momentFor))
        assertEquals("the phone's clock was put back: the time it is now, not an hour ahead", 900L, uploader.momentFor(900L))
        val given = java.util.concurrent.ConcurrentLinkedQueue<Long>()
        List(8) { Thread { repeat(200) { given += uploader.momentFor(7000L) } } }.onEach { it.start() }.forEach { it.join() }
        assertEquals(1600, given.toSet().size)
    }

    /** Price work and expenses go up from two places, both into the person's one folder: a claim's page and their own timesheet. */
    @Test fun aClaimsPhotoAndATimesheetsNeverShareAName() = runTest {
        val engine = CannedEngine(answers(mapOf(
            "payeClaimEvidencePath" to { a -> a[0].jsonObject.let { JsonPrimitive("claims/${it["userId"]!!.jsonPrimitive.content}_${it["unixMs"]!!.jsonPrimitive.long}") } },
            "payeClaimEvidenceWriteFields" to { a -> a[0] },
        )))
        val store = FakeStore()
        val app = StorageUploader(engine, store)
        val session = Session(
            uid = "u1", email = null, organizationId = "org1", organizationName = "Acme", timeZone = "Europe/London", permissionLevel = "operative",
            user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
        )
        val kept = mutableListOf<String>()
        for (files in List(2) { ClaimEvidenceFiles(engine, app, nowMs = { 1000L }, signedInUid = null) }) {
            files.upload(session, PendingClaimEvidence(UploadSource(file(*jpeg), "a.jpg", "image/jpeg", photo = false), "Photo", "photo"), kept)
        }
        assertEquals(listOf("claims/u1_1000", "claims/u1_1001"), store.puts.map { it.first })
        assertEquals("each save's clean-up knows its own file", store.puts.map { it.first }, kept)
    }
}
