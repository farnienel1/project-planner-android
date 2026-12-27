package us.projectplanner.android.data

import java.util.concurrent.TimeoutException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedUploadStalled
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import java.io.File
import java.time.Instant

/**
 * The qualifications saver's plumbing (parity A59) against hand-canned rulebook answers: one transaction on the person's
 * row that writes only what the answer has different, map keys one by one; an upload to a new path, then its link, with
 * the file deleted when it could not be linked. The real answers: `QualificationsRulesTest`; the real security rules:
 * `QualificationsRulesEmulatorTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class QualificationsEditorTest {
    private class FakeStore : ObjectStore {
        val puts = mutableListOf<String>()
        val deletes = mutableListOf<String>()
        /** True: a put never finishes (until cancelled). */
        var hang = false
        override suspend fun put(path: String, file: File, contentType: String) {
            puts += path
            if (hang) awaitCancellation()
        }
        override suspend fun delete(path: String) { deletes += path }
    }

    private class FakeReader(var answer: DocumentRead) : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead = answer
        override suspend fun serverOnly(path: String): DocumentRead = answer
    }

    private companion object {
        const val MB = 1024L * 1024
        val STARTER = List(120) { "S$it" }
    }

    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject
    private fun JsonElement?.string() = (this as? JsonPrimitive)?.contentOrNull

    private val session = Session("u1", "pat@example.test", "org1", "Acme", "Europe/London", "manager", json("""{"id":"u1"}"""), json("""{"role":"manager","operatives":true}"""))
    private val row = "organizations/org1/operatives/op1"
    private val newFile = "$row/qualifications/Q1/certificates/u1_1000.pdf"
    private val stored = json(
        """{"firstName":"Sam","qualifications":[
            {"id":"Q1","name":"CSCS","hasEndDate":false,"createdAt":{"seconds":100,"nanoseconds":0},"updatedAt":{"seconds":100,"nanoseconds":0}},
            {"id":"Q2","name":"IPAF","hasEndDate":true,"createdAt":{"seconds":200,"nanoseconds":0},"updatedAt":{"seconds":200,"nanoseconds":0}}],
           "qualificationExpiryDates":{"q1":{"seconds":1000,"nanoseconds":0},"Q2":{"seconds":2000,"nanoseconds":0}},
           "qualificationCertificateURLs":{"Q1":"https://files.test/old.pdf","Q2":"https://files.test/ipaf.pdf"}}""",
    )

    private fun ms(value: JsonElement?): JsonElement = (value as? JsonObject)?.get("seconds")?.jsonPrimitive?.longOrNull?.let { JsonPrimitive(it * 1000) } ?: JsonNull
    private fun iso(seconds: Long) = Instant.ofEpochSecond(seconds).toString()
    private fun array(value: JsonElement?) = (value as? JsonArray).orEmpty()
    private fun map(value: JsonElement?): Map<String, JsonElement> = (value as? JsonObject).orEmpty()

    /** The rules this saver asks, as web `operativeQualifications.ts` answers them for these cases. */
    /** `canChangePersonPay`'s answer, and the writer and person it was asked about. */
    private var mayChangePay = true
    private val payAsked = mutableListOf<JsonArray>()

    /** The viewer is a manager with Operatives whose own company is another one. */
    private var visiting = false

    private val rules: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + cannedUploadStalled + mapOf<String, (JsonArray) -> JsonElement>(
        "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "organizationDayStartMs" to { a -> JsonPrimitive(Instant.parse("${a[0].jsonPrimitive.content}T00:00:00Z").toEpochMilli()) },
        "parseOperativeDocument" to { a ->
            val data = a[1].jsonObject
            JsonObject(mapOf(
                "id" to a[0],
                "qualifications" to JsonArray(array(data["qualifications"]).map { q ->
                    val r = q.jsonObject
                    JsonObject(mapOf("id" to r["id"]!!, "name" to r["name"]!!, "hasEndDate" to r["hasEndDate"]!!, "endDateMs" to JsonNull, "createdAtMs" to ms(r["createdAt"]), "updatedAtMs" to ms(r["updatedAt"])))
                }),
                "qualificationExpiryDates" to JsonObject(map(data["qualificationExpiryDates"]).mapValues { ms(it.value) }),
                "qualificationCertificateURLs" to JsonObject(map(data["qualificationCertificateURLs"])),
            ))
        },
        "parseQualificationDocument" to { a -> JsonObject(a[1].jsonObject + mapOf("id" to a[0], "createdAtMs" to JsonPrimitive(300_000), "updatedAtMs" to JsonPrimitive(300_000), "endDateMs" to JsonNull)) },
        "withQualificationExpiry" to { a ->
            val id = a[1].jsonPrimitive.content
            JsonObject(map(a[0]).filterKeys { !it.equals(id, ignoreCase = true) } + if (a[2] is JsonNull) emptyMap() else mapOf(id to a[2]))
        },
        "mergeQualificationCertificateUrls" to { a ->
            val removed = array(a[2]).map { it.string()!!.lowercase() }
            JsonObject((map(a[0]) + map(a[1])).filterKeys { it.lowercase() !in removed })
        },
        "mergeOperativeQualificationWrite" to { a ->
            val (previous, next) = a[0].jsonObject["previous"]!!.jsonObject to a[0].jsonObject["next"]!!.jsonObject
            val rows = (array(previous["qualifications"]) + array(next["qualifications"])).associateBy { it.jsonObject["id"].string() }
            // `mergeExpiryDates`: the old date of an assignment in `next` goes, then `next`'s dates are laid over.
            val assigned = array(next["qualifications"]).map { it.jsonObject["id"].string()!!.lowercase() }
            val unlinked = array(next["removedCertificateIds"]).map { it.string()!!.lowercase() }
            JsonObject(mapOf(
                "qualifications" to JsonArray(rows.values.toList()),
                "qualificationExpiryDates" to JsonObject(map(previous["qualificationExpiryDates"]).filterKeys { it.lowercase() !in assigned } + map(next["qualificationExpiryDates"])),
                "qualificationCertificateURLs" to JsonObject((map(previous["qualificationCertificateURLs"]) + map(next["qualificationCertificateURLs"])).filterKeys { it.lowercase() !in unlinked }),
            ))
        },
        "removedQualificationCertificateIds" to { a ->
            fun has(urls: JsonElement, id: String) = map(urls).keys.any { it.equals(id, ignoreCase = true) }
            JsonArray(array(a[2]).filter { has(a[0], it.string()!!) && !has(a[1], it.string()!!) })
        },
        "photoPrepareRefusal" to { a -> if (a[0].jsonObject["sizeBytes"].string()!!.toLong() > 40 * MB) json("""{"message":"This photo is too large."}""") else JsonNull },
        "UPLOAD_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "uploadAllowed" to { a ->
            assertEquals("qualification_certificate", a[0].jsonObject["kind"].string())
            val size = a[0].jsonObject["sizeBytes"].string()!!.toLong()
            when {
                size == 0L -> json("""{"allowed":false,"reason":"empty","message":"This file is empty."}""")
                size > 10 * MB -> json("""{"allowed":false,"reason":"too_large","message":"This file is too large."}""")
                else -> json("""{"allowed":true,"contentType":"application/pdf"}""")
            }
        },
        "uploadFileExtension" to { _ -> JsonPrimitive("pdf") },
        "storedFileObjectName" to { a -> a[0].jsonObject.let { JsonPrimitive("${it["uid"].string()}_${it["unixMs"].string()}.${it["extension"].string()}") } },
        "qualificationCertificateStoragePath" to { a ->
            a[0].jsonObject.let { JsonPrimitive("organizations/${it["organizationId"].string()}/operatives/${it["operativeId"].string()}/qualifications/${it["qualificationId"].string()}/certificates/${it["fileName"].string()}") }
        },
        "taskViewerRole" to { _ -> json("""{"isManager":true}""") },
        "qualificationNameCheck" to { a ->
            val asked = a[0].jsonObject
            val taken = array(asked["library"]).map { it.jsonObject }.any { it["id"] != asked["renamingId"] && it["name"].string().equals(asked["name"].string()?.trim(), ignoreCase = true) }
            JsonObject(mapOf("canSave" to JsonPrimitive(true), "message" to if (taken) JsonPrimitive("A qualification with this name already exists.") else JsonNull))
        },
        "qualificationLibraryWrite" to { a ->
            val asked = a[0].jsonObject
            val old = map(asked["stored"])
            JsonObject(mapOf(
                "ok" to JsonPrimitive(true), "documentId" to asked["documentId"]!!, "timestampFields" to json("""{"f":["createdAt","updatedAt"]}""")["f"]!!,
                "serverTimeFields" to JsonArray(emptyList()), "withWriteMetadata" to JsonPrimitive(false),
                "set" to JsonObject(mapOf("name" to asked["name"]!!, "hasEndDate" to JsonPrimitive(false), "createdAt" to (old["createdAtMs"] ?: asked["nowMs"]!!), "updatedAt" to asked["nowMs"]!!) + old.filterKeys { it == "code" }),
            ))
        },
        "parseRemovedQualification" to { a ->
            val data = a[1].jsonObject
            if (data["removed"].string() == "true" && data["name"] == null) JsonObject(mapOf("id" to a[0], "name" to (data["removedName"] ?: JsonNull))) else JsonNull
        },
        // As the rulebook: an entry of the ready-made library (here [STARTER]) leaves a mark, any other is deleted.
        "qualificationLibraryDelete" to { a ->
            val asked = a[0].jsonObject
            val mark = mapOf("removed" to JsonPrimitive(true), "removedName" to asked["name"]!!, "removedAt" to asked["nowMs"]!!, "updatedAt" to asked["nowMs"]!!)
            JsonObject(mapOf(
                "documentId" to asked["documentId"]!!,
                "write" to if (asked["documentId"].string() !in STARTER) JsonNull else JsonObject(mapOf(
                    "set" to JsonObject(mark), "timestampFields" to JsonArray(listOf("removedAt", "updatedAt").map(::JsonPrimitive)),
                )),
            ))
        },
        "isPushTokenPlaceholderUserId" to { _ -> JsonPrimitive(false) },
        // As the rulebook, over a library of 120 rows.
        "starterQualificationWrites" to { a ->
            val asked = a[0].jsonObject
            val there = array(asked["existingDocumentIds"]).map { it.string() }.toSet()
            JsonArray(STARTER.filter { it !in there }.map { code ->
                JsonObject(mapOf(
                    "ok" to JsonPrimitive(true), "documentId" to JsonPrimitive(code), "timestampFields" to JsonArray(listOf(JsonPrimitive("createdAt"))),
                    "serverTimeFields" to JsonArray(emptyList()), "withWriteMetadata" to JsonPrimitive(false),
                    "set" to JsonObject(mapOf("name" to JsonPrimitive("Starter $code"), "createdAt" to asked["nowMs"]!!)),
                ))
            })
        },
        "fileDeletePermission" to { _ -> json("""{"allowed":true}""") },
        "OFFLINE_SYNC_RESULT_DETAIL_PERMISSION" to { _ -> JsonPrimitive("you no longer have permission") },
        "securitySwitchOn" to { a -> JsonPrimitive(a[0] is JsonObject && a[2].string() == "privatePay") },
        "resolveOrganizationCurrency" to { _ -> JsonPrimitive("GBP") },
        "permissionLevelOf" to { a -> a[0].jsonObject.getValue("role") },
        "canManageOperatives" to { a -> JsonPrimitive("operatives" in a[0].jsonObject) },
        "ownCompanyIsAnother" to { a -> a[0].jsonObject.let { JsonPrimitive((it["homeOrganizationId"].string() ?: "org1") != it["organizationId"].string()) } },
        "canChangePersonPay" to { a -> payAsked += a; JsonPrimitive(mayChangePay) },
        "visitingOperativesManagerAccess" to { a ->
            assertEquals("asked of the viewer alone", JsonNull, a[1])
            json("""{"visiting":$visiting,"editsName":false,"editsQualifications":false}""")
        },
        "qualificationRowCreateDocument" to { a ->
            val asked = a[0].jsonObject
            assertEquals(listOf("org1", "GBP", "1000"), listOf("organizationId", "currencyCode", "nowMs").map { asked[it].string() })
            val person = asked["person"]!!.jsonObject
            json(
                """{"ok":true,"documentId":"${person["id"].string()}","timestampFields":["createdAt","updatedAt"],"serverTimeFields":[],"withWriteMetadata":false,
                   "set":{"id":"${person["id"].string()}","firstName":"${person["firstName"].string()}","qualifications":[],"createdAt":500,"updatedAt":1000,
                   ${if (asked["privatePay"].string() == "true") "" else "\"dayRate\":180,"}"qualificationExpiryDates":{},"qualificationCertificateURLs":{}}}""",
            )
        },
    )

    private class Rig(val editor: QualificationsEditor, val sink: FakeSink, val store: FakeStore, val reader: FakeReader)

    private fun rig(online: Boolean = true, without: String? = null, document: JsonObject? = stored, signedIn: String = "u1", link: FileLinks = FileLinks { "https://files.test/new.pdf" }): Rig {
        val engine = CannedEngine(if (without == null) rules else rules - without)
        val sink = FakeSink()
        document?.let { sink.docs[row] = it }
        val store = FakeStore()
        val reader = FakeReader(DocumentRead.Missing)
        val editor = QualificationsEditor(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000, authUid = { signedIn }), reader, StorageUploader(engine, store, Dispatchers.Unconfined),
            link, OfflineGate(engine), MutableStateFlow(online),
            afterwards = CoroutineScope(Dispatchers.Unconfined), nowMs = { 1_000L }, newId = { "NEW" },
        )
        return Rig(editor, sink, store, reader)
    }

    /** The one update the save sent, less the write metadata, which is checked here. */
    private fun Rig.written(): Map<String, Any?> {
        val (path, fields) = sink.committedUpdates.single()
        assertEquals(row, path)
        assertEquals(listOf("u1", "android", "SERVER_TIME"), listOf(fields["updatedBy"], fields["updatedFrom"], fields["updatedAt"]))
        return fields - setOf("updatedBy", "updatedFrom", "updatedAt")
    }

    private fun moment(iso: String) = Instant.parse(iso).let { FakeSink().timestamp(it.epochSecond, it.nano) }

    private fun pdf(bytes: ByteArray = "%PDF-1.4".toByteArray()) =
        UploadSource(File.createTempFile("cert", ".pdf").apply { deleteOnExit(); writeBytes(bytes) }, "Card.pdf", "application/pdf", photo = false)

    @Test
    fun anExpiryDateAloneWritesOnlyThatKeyAndTakesItsOtherSpellingAway() = runTest {
        val r = rig()
        assertEquals(QualificationOutcome.Saved, r.editor.save(session, "op1", QualificationChanges(expiry = mapOf("Q1" to "2027-03-01"))))
        assertEquals(mapOf("qualificationExpiryDates.Q1" to moment("2027-03-01T00:00:00Z"), "qualificationExpiryDates.q1" to "DELETE"), r.written())
    }

    @Test
    fun aClearedDateAndARemovedCertificateGoFromTheirMapsAlone() = runTest {
        val r = rig()
        r.editor.save(session, "op1", QualificationChanges(expiry = mapOf("Q2" to null), removedCertificates = setOf("Q1")))
        assertEquals(mapOf("qualificationExpiryDates.Q2" to "DELETE", "qualificationCertificateURLs.Q1" to "DELETE"), r.written())
    }

    @Test
    fun addingKeepsTheOthersAndStoresTheTimesAsTimestamps() = runTest {
        val r = rig()
        val entry = StoredDocument("Q3", json("""{"name":"First aid","hasEndDate":false,"code":"FA"}"""))
        r.editor.save(session, "op1", QualificationChanges(added = listOf(entry)))
        val written = r.written()
        assertEquals(setOf("qualifications"), written.keys)
        val rows = (written["qualifications"] as List<*>).map { it as Map<*, *> }
        assertEquals(listOf("Q1", "Q2", "Q3"), rows.map { it["id"] })
        assertEquals(mapOf("id" to "Q3", "name" to "First aid", "hasEndDate" to false, "createdAt" to moment(iso(300)), "updatedAt" to moment(iso(300))), rows.last())
    }

    @Test
    fun takingOneOffTakesItsDateAndCertificateToo() = runTest {
        val r = rig()
        r.editor.save(session, "op1", QualificationChanges(removed = setOf("Q1")))
        val written = r.written()
        assertEquals(listOf("Q2"), (written["qualifications"] as List<*>).map { (it as Map<*, *>)["id"] })
        assertEquals(mapOf("qualificationExpiryDates.q1" to "DELETE", "qualificationCertificateURLs.Q1" to "DELETE"), written - "qualifications")
    }

    /** Another phone added IPAF's date and card after this form was opened: they are not this save's to change. */
    @Test
    fun whatAnotherPhoneSavedMeanwhileIsNotTouched() = runTest {
        val r = rig(document = JsonObject(stored + ("qualificationCertificateURLs" to json("""{"Q1":"https://files.test/old.pdf","Q2":"https://files.test/newer.pdf"}"""))))
        r.editor.save(session, "op1", QualificationChanges(removedCertificates = setOf("Q1")))
        assertEquals(setOf("qualificationCertificateURLs.Q1"), r.written().keys)
    }

    @Test
    fun anIdAFieldPathCannotHoldIsWrittenInTheWholeMap() = runTest {
        val r = rig(document = JsonObject(stored + ("qualifications" to JsonArray(array(stored["qualifications"]) + json("""{"id":"BS7671.18","name":"18th Edition","hasEndDate":false}""")))))
        r.editor.save(session, "op1", QualificationChanges(expiry = mapOf("BS7671.18" to "2027-03-01")))
        val map = r.written().getValue("qualificationExpiryDates") as Map<*, *>
        assertEquals(setOf("q1", "Q2", "BS7671.18"), map.keys)
    }

    @Test
    fun nothingDifferentWritesNothing() = runTest {
        val r = rig()
        assertEquals(QualificationOutcome.Saved, r.editor.save(session, "op1", QualificationChanges(removed = setOf("Q9"))))
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    /** Another phone took Q9 off after this form was opened: its date and certificate are not put back, nor called saved. */
    @Test
    fun whatIsNoLongerHeldIsNotWrittenNorCalledSaved() = runTest {
        val r = rig()
        val changes = QualificationChanges(expiry = mapOf("Q9" to "2027-03-01", "Q2" to null), removedCertificates = setOf("Q8"))
        assertEquals(QualificationOutcome.SavedExcept(setOf("Q9", "Q8")), r.editor.save(session, "op1", changes))
        assertEquals("the rest is saved", mapOf("qualificationExpiryDates.Q2" to "DELETE"), r.written())

        val file = rig()
        assertEquals(QualificationOutcome.SavedExcept(setOf("Q9")), file.editor.uploadCertificate(session, "op1", "Q9", pdf()))
        assertTrue(file.sink.committedUpdates.isEmpty())
        assertEquals("its file goes", file.store.puts, file.store.deletes)
    }

    /** What an older removal left behind does not come back with a qualification added again. */
    @Test
    fun oneAddedAgainStartsWithoutItsOldDateAndCertificate() = runTest {
        val left = JsonObject(stored + ("qualifications" to JsonArray(array(stored["qualifications"]).drop(1))))
        val entry = StoredDocument("Q1", json("""{"name":"CSCS","hasEndDate":false}"""))
        val r = rig(document = left)
        assertEquals(QualificationOutcome.Saved, r.editor.save(session, "op1", QualificationChanges(added = listOf(entry))))
        assertEquals(mapOf("qualificationExpiryDates.q1" to "DELETE", "qualificationCertificateURLs.Q1" to "DELETE"), r.written() - "qualifications")
        // One another phone added meanwhile keeps what it has.
        val held = rig()
        assertEquals(QualificationOutcome.Saved, held.editor.save(session, "op1", QualificationChanges(added = listOf(entry))))
        assertTrue(held.sink.committedUpdates.isEmpty())
    }

    /** A weak signal: after 20 seconds the page is told, and the one save still ends as what it came to. */
    @Test
    fun aSlowServerIsWaitedForOnceAndThenFollowed() = runTest {
        val r = rig()
        r.sink.holdTransactions = true
        val before = testScheduler.currentTime
        val outcome = r.editor.save(session, "op1", QualificationChanges(expiry = mapOf("Q2" to null)))
        assertEquals(20_000L, testScheduler.currentTime - before)
        assertTrue("got $outcome", outcome is QualificationOutcome.Waiting)
        r.sink.heldTransaction!!()
        assertEquals(QualificationOutcome.Saved, (outcome as QualificationOutcome.Waiting).answer.outcome())
        assertEquals(1, r.sink.committedUpdates.size)
    }

    @Test
    fun aSaveWhoseAnswerWasLostIsNotCalledFailed() = runTest {
        val changes = QualificationChanges(expiry = mapOf("Q2" to null))
        val row = mapOf(
            "qualifications" to listOf(mapOf("id" to "Q1", "name" to "CSCS", "hasEndDate" to false), mapOf("id" to "Q2", "name" to "IPAF", "hasEndDate" to true)),
            "qualificationExpiryDates" to emptyMap<String, Any>(),
        )
        val landed = rig().apply {
            sink.lostReplies.addLast(Refusal("unavailable"))
            reader.answer = DocumentRead.Found(row, fromCache = false)
        }
        assertEquals(QualificationOutcome.Saved, landed.editor.save(session, "op1", changes))
        val notThere = rig().apply {
            sink.transactionErrors.addLast(Refusal("unavailable"))
            reader.answer = DocumentRead.Found(row + ("qualificationExpiryDates" to mapOf("Q2" to mapOf("seconds" to 2000L))), fromCache = false)
        }
        assertTrue(notThere.editor.save(session, "op1", changes) is QualificationOutcome.Failed)
    }

    /** Review of 94ed1862: a photo is redrawn first, so only the 40 MB for photos may refuse it before it is copied (iOS). */
    @Test
    fun aPhotoOverTheCertificatesCapIsNotRefusedBeforeItIsRedrawn() = runTest {
        val editor = rig().editor
        assertEquals(null, editor.checkBeforeCopy("IMG_0001.jpg", "image/jpeg", 12 * MB))
        assertEquals(null, editor.checkBeforeCopy("IMG_0001", null, 12 * MB))
        assertEquals(UploadCheckResult.Refused("This photo is too large."), editor.checkBeforeCopy("IMG_0001.heic", "image/heic", 41 * MB))
        assertEquals(UploadCheckResult.Refused("This file is too large."), editor.checkBeforeCopy("Card.pdf", "application/pdf", 12 * MB))
    }

    @Test
    fun offlineNothingIsSentAndTheRulebooksWordsAreGiven() = runTest {
        val r = rig(online = false)
        val expected = QualificationOutcome.Offline("Connect to the internet to change this")
        assertEquals(expected, r.editor.save(session, "op1", QualificationChanges(removed = setOf("Q1"))))
        assertEquals(expected, r.editor.uploadCertificate(session, "op1", "Q1", pdf()))
        assertEquals(expected, r.editor.deleteLibraryEntry(session, "Q1"))
        assertEquals(0, r.sink.transactionRuns)
        assertTrue(r.store.puts.isEmpty())
    }

    /** Known issue #1549: on a dead signal it ends after a minute with nothing sent, and leaves no file behind. */
    @Test
    fun aCertificateThatStandsStillIsGivenUp() = runTest {
        val r = rig()
        r.store.hang = true
        val outcome = withTimeoutOrNull(10 * 60_000L) { r.editor.uploadCertificate(session, "op1", "Q1", pdf()) }
        assertEquals(QualificationOutcome.Failed("Card.pdf stopped uploading. Check your connection and retry."), outcome)
        assertEquals("a minute after it stood still", 60_000L, testScheduler.currentTime)
        assertEquals(listOf(newFile), r.store.deletes)
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    @Test
    fun withoutARulebookAnswerNothingIsWritten() = runTest {
        for (missing in listOf("mergeOperativeQualificationWrite", "removedQualificationCertificateIds", "mergeQualificationCertificateUrls", "parseOperativeDocument", "organizationDayStartMs", "offlineAvailability")) {
            val r = rig(without = missing)
            assertEquals(missing, QualificationOutcome.RulesUnavailable, r.editor.save(session, "op1", QualificationChanges(expiry = mapOf("Q1" to "2027-03-01"))))
            assertTrue(missing, r.sink.committedUpdates.isEmpty())
        }
    }

    @Test
    fun aRowDeletedElsewhereIsNeverMadeAgainAndTheFileGoes() = runTest {
        val r = rig(document = null)
        val gone = QualificationOutcome.Refused("This was deleted on another device.")
        assertEquals(gone, r.editor.save(session, "op1", QualificationChanges(removed = setOf("Q1"))))
        assertEquals(gone, r.editor.uploadCertificate(session, "op1", "Q1", pdf()))
        assertTrue(r.sink.docs.isEmpty())
        assertEquals(listOf(newFile), r.store.deletes)
    }

    @Test
    fun aCertificateIsANewFileAndOnlyItsLinkIsWritten() = runTest {
        val r = rig()
        assertEquals(QualificationOutcome.Saved, r.editor.uploadCertificate(session, "op1", "Q1", pdf()))
        assertEquals(listOf(newFile), r.store.puts)
        assertEquals(mapOf("qualificationCertificateURLs.Q1" to "https://files.test/new.pdf"), r.written())
        assertTrue(r.store.deletes.isEmpty())
    }

    @Test
    fun aRefusedFileIsNotUploaded() = runTest {
        val r = rig()
        assertEquals(QualificationOutcome.Refused("This file is empty."), r.editor.uploadCertificate(session, "op1", "Q1", pdf(ByteArray(0))))
        assertTrue(r.store.puts.isEmpty())
    }

    @Test
    fun aLinkThatFailedDeletesTheFileUnlessTheServerHasIt() = runTest {
        val refused = rig().apply { sink.transactionErrors.addLast(Refusal("permission-denied")) }
        assertTrue(refused.editor.uploadCertificate(session, "op1", "Q1", pdf()) is QualificationOutcome.Failed)
        assertEquals(listOf(newFile), refused.store.deletes)

        val landed = rig().apply {
            sink.transactionErrors.addLast(Refusal("unavailable"))
            reader.answer = DocumentRead.Found(
                mapOf("qualifications" to listOf(mapOf("id" to "Q1", "name" to "CSCS", "hasEndDate" to false)), "qualificationCertificateURLs" to mapOf("Q1" to "https://files.test/new.pdf")),
                fromCache = false,
            )
        }
        assertEquals(QualificationOutcome.Saved, landed.editor.uploadCertificate(session, "op1", "Q1", pdf()))
        assertTrue(landed.store.deletes.isEmpty())

        val unknown = rig().apply {
            sink.transactionErrors.addLast(Refusal("unavailable"))
            reader.answer = DocumentRead.Failed(IllegalStateException("offline"))
        }
        assertTrue(unknown.editor.uploadCertificate(session, "op1", "Q1", pdf()) is QualificationOutcome.Failed)
        assertTrue("an unread server copy keeps the file", unknown.store.deletes.isEmpty())
    }

    @Test
    fun aLibraryEntryIsDeletedAndNothingElse() = runTest {
        val r = rig()
        assertEquals(QualificationOutcome.Saved, r.editor.deleteLibraryEntry(session, "Q1"))
        assertEquals(listOf(listOf("organizations/org1/qualifications/Q1" to null)), r.sink.committed.map { it.toList() })
        assertEquals(stored, r.sink.docs[row])
    }

    /** 1.188.0 (point 131, known issue #932): the whole document becomes the mark, so the starter library does not make it again. */
    @Test
    fun aReadyMadeEntryLeavesAMarkAndDoesNotComeBack() = runTest {
        val r = rig()
        r.sink.docs[entry("S7")] = json("""{"name":"Our own name","code":"S7","section":"Cards"}""")
        assertEquals(QualificationOutcome.Saved, r.editor.deleteLibraryEntry(session, "S7"))
        val mark = mapOf("removed" to true, "removedName" to "Our own name", "removedAt" to "TIMESTAMP(1000)", "updatedAt" to "TIMESTAMP(1000)")
        assertEquals(listOf(listOf(entry("S7") to mark)), r.sink.committed.map { it.toList() })
        assertTrue("never merged over the entry", r.sink.committedMerges.isEmpty() && r.sink.committedUpdates.isEmpty())
        // The id stays in the library's list, so the fill leaves it out.
        r.sink.docs[entry("S7")] = json("""{"removed":true,"removedName":"Our own name"}""")
        r.editor.fillStarterLibrary(session, MutableStateFlow(setOf("S7")))
        assertEquals("the mark is as it was", json("""{"removed":true,"removedName":"Our own name"}"""), r.sink.docs[entry("S7")])
    }

    /** Deleted on another phone a moment before: its mark keeps the name it was given, and a rename does not bring it back. */
    @Test
    fun aMarkIsNeitherWrittenAgainNorRenamed() = runTest {
        val mark = json("""{"removed":true,"removedName":"Our own name"}""")
        val r = rig()
        r.sink.docs[entry("S7")] = mark
        assertEquals(QualificationOutcome.Saved, r.editor.deleteLibraryEntry(session, "S7"))
        assertTrue(r.editor.saveLibraryEntry(session, "S7", "New name", library) !is QualificationOutcome.Saved)
        assertEquals(mark, r.sink.docs[entry("S7")])
        assertTrue(r.sink.committed.flatten().isEmpty() && r.sink.committedMerges.isEmpty())
    }

    @Test
    fun withoutTheRuleNoEntryIsDeleted() = runTest {
        for (missing in listOf("qualificationLibraryDelete", "parseRemovedQualification")) {
            val r = rig(without = missing)
            r.sink.docs[entry("S7")] = json("""{"name":"Starter S7"}""")
            assertEquals(missing, QualificationOutcome.RulesUnavailable, r.editor.deleteLibraryEntry(session, "S7"))
            assertTrue(r.sink.committed.flatten().isEmpty())
        }
    }

    // MARK: - Somebody with no row yet

    private val pat = json("""{"id":"op1","email":"pat@example.test","firstName":"Pat","role":"operative"}""")
    private val firstAid = QualificationChanges(added = listOf(StoredDocument("Q3", json("""{"name":"First aid","hasEndDate":false}"""))), expiry = mapOf("Q3" to "2027-01-01"))

    @Test
    fun theFirstSaveMakesTheRowWithWhatWasAddedOnIt() = runTest {
        val r = rig(document = null)
        assertEquals(QualificationOutcome.Saved, r.editor.save(session, "op1", firstAid, newRowFor = pat))
        val (path, fields) = r.sink.committed.single().single()
        assertEquals(row, path)
        assertEquals(
            mapOf(
                "id" to "op1", "firstName" to "Pat", "dayRate" to 180L, "createdAt" to "TIMESTAMP(500)", "updatedAt" to "SERVER_TIME", "updatedBy" to "u1", "updatedFrom" to "android",
                "qualifications" to listOf(mapOf("id" to "Q3", "name" to "First aid", "hasEndDate" to false, "createdAt" to moment(iso(300)), "updatedAt" to moment(iso(300)))),
                "qualificationExpiryDates" to mapOf("Q3" to moment("2027-01-01T00:00:00Z")), "qualificationCertificateURLs" to emptyMap<String, Any?>(),
            ),
            fields,
        )
        assertTrue(r.sink.committedUpdates.isEmpty())
    }

    @Test
    fun aRowSomebodyElseMadeMeanwhileIsChangedNotReplaced() = runTest {
        val r = rig()
        assertEquals(QualificationOutcome.Saved, r.editor.save(session, "op1", firstAid, newRowFor = pat))
        assertTrue(r.sink.committed.flatten().isEmpty())
        assertEquals(setOf("qualifications", "qualificationExpiryDates.Q3"), r.written().keys)
    }

    /** The switch says so: no pay on the row. Not readable is not "off": nothing is written. */
    @Test
    fun payIsLeftOffTheRowWhileItIsPrivate() = runTest {
        val r = rig(document = null)
        r.reader.answer = DocumentRead.Found(emptyMap(), fromCache = false)
        assertEquals(QualificationOutcome.Saved, r.editor.save(session, "op1", firstAid, newRowFor = pat))
        assertTrue("dayRate" !in r.sink.committed.single().single().second!!)
        val unread = rig(document = null)
        unread.reader.answer = DocumentRead.Failed(Refusal("unavailable"))
        assertTrue(unread.editor.save(session, "op1", firstAid, newRowFor = pat) is QualificationOutcome.Failed)
        assertTrue(unread.sink.docs.isEmpty())
    }

    /** Known issue 864 (owner, 25 Dec 2026: as the iPhone): somebody who may not change this person's pay makes the row without it. */
    @Test
    fun payIsLeftOffTheRowByWhoeverMayNotChangeIt() = runTest {
        for (secret in listOf(false, true)) for (may in listOf(true, false)) {
            mayChangePay = may
            val r = rig(document = null)
            if (secret) r.reader.answer = DocumentRead.Found(emptyMap(), fromCache = false)
            assertEquals(QualificationOutcome.Saved, r.editor.save(session, "op1", firstAid, newRowFor = pat))
            val made = r.sink.committed.single().single().second!!
            assertEquals("private pay $secret, may change $may", may && !secret, "dayRate" in made)
            assertEquals("Pat", made["firstName"])
            assertEquals(1, (made["qualifications"] as List<*>).size)
        }
    }

    /** 1.201.1 (P968): so does a manager with Operatives whose own company is another one, whatever `canChangePersonPay` says of them. */
    @Test
    fun payIsLeftOffTheRowByAManagerOfAnotherCompany() = runTest {
        visiting = true
        val r = rig(document = null)
        assertEquals(QualificationOutcome.Saved, r.editor.save(session, "op1", firstAid, newRowFor = pat))
        val made = r.sink.committed.single().single().second!!
        assertEquals("Pat" to false, made["firstName"] to ("dayRate" in made))
    }

    @Test
    fun thePayQuestionIsAboutThisViewerAndThisPerson() = runTest {
        val ann = json("""{"id":"u1","email":"ann@example.test","firstName":"Ann","role":"manager"}""")
        rig(document = null).editor.save(session, "op1", firstAid, newRowFor = pat)
        rig(document = null).editor.save(session.copy(userDocument = json("""{"role":"manager"}""")), "u1", firstAid, newRowFor = ann)
        val expected = Json.parseToJsonElement(
            """[[{"userId":"u1","isAdmin":false,"isManager":true,"hasOperativesAccess":true,"isOperativeMode":false},{"userId":"op1","isOperative":true,"otherCompanyPerson":false}],
                [{"userId":"u1","isAdmin":false,"isManager":true,"hasOperativesAccess":false,"isOperativeMode":false},{"userId":"u1","isOperative":false,"otherCompanyPerson":false}]]""",
        )
        assertEquals(expected, JsonArray(payAsked))
    }

    /** A save web's rules refuse all the same reads plain words, never the server's own. */
    @Test
    fun aRefusedSaveSaysSoInPlainWords() = runTest {
        for ((without, words) in listOf(null to "You no longer have permission", "OFFLINE_SYNC_RESULT_DETAIL_PERMISSION" to null)) {
            val r = rig(without = without, document = null).apply { sink.transactionErrors.addLast(Refusal("permission-denied")) }
            assertEquals(QualificationOutcome.Failed(words), r.editor.save(session, "op1", firstAid, newRowFor = pat))
            assertTrue(r.sink.docs.isEmpty())
        }
        val offline = rig(document = null).apply { sink.transactionErrors.addLast(Refusal("unavailable")) }
        assertEquals(QualificationOutcome.Failed("Check your connection and try again."), offline.editor.save(session, "op1", firstAid, newRowFor = pat))
    }

    /** What was read before the save, or the certificate's link, did not come: why, or nothing for the page to say its own sentence. */
    @Test
    fun aReadOrALinkThatFailsSaysWhyInPlainWords() = runTest {
        for ((error, words) in listOf(TimeoutException("took longer than 8s") to "Check your connection and try again.", IllegalStateException("null cannot be cast") to null)) {
            val r = rig(document = null).apply { reader.answer = DocumentRead.Failed(error) }
            assertEquals(QualificationOutcome.Failed(words), r.editor.save(session, "op1", firstAid, newRowFor = pat))
        }
        assertEquals(QualificationOutcome.Failed("The server refused it."), rig(link = { throw storageRefused() }).editor.uploadCertificate(session, "op1", "Q1", pdf()))
    }

    @Test
    fun noRowIsMadeForNothingWithoutARuleOrUnderAnotherId() = runTest {
        val nothing = rig(document = null)
        nothing.editor.save(session, "op1", QualificationChanges(removed = setOf("Q1")), newRowFor = pat)
        val other = rig(document = null)
        assertTrue(other.editor.save(session, "op1", firstAid, newRowFor = JsonObject(pat + ("id" to JsonPrimitive("op2")))) is QualificationOutcome.Failed)
        val silent = listOf(
            "qualificationRowCreateDocument", "securitySwitchOn", "resolveOrganizationCurrency", "permissionLevelOf", "canManageOperatives", "ownCompanyIsAnother", "canChangePersonPay", "visitingOperativesManagerAccess",
        ).map { rig(without = it, document = null) }
        for (r in silent) assertEquals(QualificationOutcome.RulesUnavailable, r.editor.save(session, "op1", firstAid, newRowFor = pat))
        assertTrue((silent + nothing + other).all { it.sink.docs.isEmpty() && it.sink.committed.flatten().isEmpty() })
    }

    // MARK: - Adding and renaming a library entry

    private val library = listOf("Q1" to "CSCS", "Q2" to "IPAF").map { (id, name) -> QualificationRecord(id, json("""{"name":"$name"}""")) }
    private fun entry(id: String) = "organizations/org1/qualifications/$id"

    @Test
    fun aNewLibraryEntryIsMergedUnderANewIdWithItsTimesAsTimestamps() = runTest {
        val r = rig()
        assertEquals(QualificationOutcome.Saved, r.editor.saveLibraryEntry(session, null, "First aid", library))
        val fields = mapOf("name" to "First aid", "hasEndDate" to false, "createdAt" to "TIMESTAMP(1000)", "updatedAt" to "TIMESTAMP(1000)")
        assertEquals(listOf(entry("NEW") to fields), r.sink.committedMerges)
        assertTrue(r.sink.committed.flatten().isEmpty() && r.sink.committedUpdates.isEmpty())
    }

    @Test
    fun aRenameIsBuiltFromTheEntryOnTheServer() = runTest {
        val r = rig()
        r.sink.docs[entry("Q1")] = json("""{"name":"CSCS","code":"CARD"}""")
        assertEquals(QualificationOutcome.Saved, r.editor.saveLibraryEntry(session, "Q1", "CSCS card", library))
        val fields = mapOf("name" to "CSCS card", "hasEndDate" to false, "createdAt" to "TIMESTAMP(300000)", "updatedAt" to "TIMESTAMP(1000)", "code" to "CARD")
        assertEquals(listOf(entry("Q1") to fields), r.sink.committedMerges)
    }

    @Test
    fun anEntryDeletedMeanwhileIsNotMadeAgain() = runTest {
        val r = rig()
        assertTrue(r.editor.saveLibraryEntry(session, "Q1", "CSCS card", library) !is QualificationOutcome.Saved)
        assertTrue(r.sink.committedMerges.isEmpty())
    }

    @Test
    fun aTakenNameNoConnectionOrNoRuleWritesNothing() = runTest {
        val taken = rig()
        assertEquals(QualificationOutcome.Refused("A qualification with this name already exists."), taken.editor.saveLibraryEntry(session, null, " ipaf ", library))
        val offline = rig(online = false)
        assertEquals(QualificationOutcome.Offline("Connect to the internet to change this"), offline.editor.saveLibraryEntry(session, null, "First aid", library))
        val rigs = listOf("qualificationNameCheck", "qualificationLibraryWrite").map { rig(without = it) }
        for (r in rigs) assertEquals(QualificationOutcome.RulesUnavailable, r.editor.saveLibraryEntry(session, null, "First aid", library))
        assertTrue((rigs + taken + offline).all { it.sink.committedMerges.isEmpty() })
    }

    // MARK: - The ready-made library (P751)

    private fun Rig.library() = sink.docs.keys.filter { it.startsWith("organizations/org1/qualifications/") }.map { it.substringAfterLast('/') }.toSet()

    @Test
    fun theLibraryIsFilledWithWhatTheServerDoesNotHave() = runTest {
        val r = rig()
        r.sink.docs[entry("S1")] = json("""{"name":"Our own name"}""")
        assertTrue(r.editor.fillStarterLibrary(session, flowOf(setOf("S1", "NAMELESS"))))
        assertEquals(STARTER.toSet(), r.library())
        assertEquals("a renamed entry stays renamed", "Our own name", r.sink.docs.getValue(entry("S1"))["name"].string())
        assertEquals("nothing else is written", STARTER.size - 1, r.sink.committed.flatten().size)
        assertEquals("in groups", 3, r.sink.committed.size)
        assertTrue(r.sink.committedMerges.isEmpty() && r.sink.committedUpdates.isEmpty())
        assertTrue("and nothing the next time", r.editor.fillStarterLibrary(session, flowOf(r.library())))
        assertEquals(3, r.sink.committed.size)
    }

    /** The phone's own copy, or a read that failed, is no word on what is missing. */
    @Test
    fun itWaitsForTheServersOwnList() = runTest {
        val r = rig()
        val ids = MutableStateFlow<Set<String>?>(null)
        val filling = async { r.editor.fillStarterLibrary(session, ids) }
        runCurrent()
        assertTrue(r.library().isEmpty() && filling.isActive)
        ids.value = STARTER.drop(1).toSet()
        assertTrue(filling.await())
        assertEquals(setOf("S0"), r.library())
    }

    @Test
    fun offlineNoAnswerOrAnotherAccountFillsNothing() = runTest {
        val rigs = listOf(rig(online = false), rig(without = "offlineAvailability"), rig(without = "starterQualificationWrites"), rig(without = "isPushTokenPlaceholderUserId"), rig(signedIn = "u2"))
        for (r in rigs) assertFalse(r.editor.fillStarterLibrary(session, flowOf(emptySet())))
        assertTrue(rigs.all { it.library().isEmpty() && it.sink.committed.flatten().isEmpty() })
    }

    /** The server takes it from managers and admins only. What went before a refusal stays, and the next opening goes on. */
    @Test
    fun aRefusalEndsItAndTheNextOpeningGoesOn() = runTest {
        val r = rig()
        r.sink.transactionErrors.addAll(listOf(null, Refusal("permission-denied")))
        assertFalse(r.editor.fillStarterLibrary(session, flowOf(emptySet())))
        val first = r.library()
        assertTrue(first.isNotEmpty() && first.size < STARTER.size)
        assertTrue(r.editor.fillStarterLibrary(session, flowOf(first)))
        assertEquals(STARTER.toSet(), r.library())
    }

    @Test
    fun theServersIdsAreEveryDocumentsAndNeverThePhonesCopy() = runTest {
        val readers = rules + mapOf<String, (JsonArray) -> JsonElement>(
            "parseQualificationDocument" to { a -> if ("name" in a[1].jsonObject) JsonObject(a[1].jsonObject + ("id" to a[0])) else JsonNull },
            "qualificationSearchRecordFromItem" to { a -> a[0] },
            "qualificationLibraryFilterChips" to { _ -> JsonArray(emptyList()) },
            "QUALIFICATION_FILTER_ALL" to { _ -> JsonPrimitive("All") },
        )
        val documents = listOf(StoredDocument("Q1", json("""{"name":"CSCS"}""")), StoredDocument("NAMELESS", json("""{"code":"X"}""")))
        suspend fun ids(rows: PlannedRows): Set<String>? {
            val listener = object : PlannedListener {
                override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?) = flowOf(rows)
                override fun listenUsers(organizationId: String) = flowOf(rows)
                override fun listenOrganization(organizationId: String) = flowOf(rows)
                override fun listenDocument(path: String) = flowOf(rows)
            }
            return QualificationLibraryData(CannedEngine(readers), listener, session, backgroundScope).serverIds.first()
        }
        assertEquals(setOf("Q1", "NAMELESS"), ids(PlannedRows(documents, fromCache = false, failedSources = 0)))
        assertNull(ids(PlannedRows(documents, fromCache = true, failedSources = 0)))
        assertNull(ids(PlannedRows(emptyList(), fromCache = false, failedSources = 1)))
    }

    /** Two certificates that start in one millisecond are two files. */
    @Test
    fun twoCertificatesOfOneMillisecondAreTwoFiles() = runTest {
        val r = rig()
        repeat(2) { r.editor.uploadCertificate(session, "op1", "Q1", pdf()) }
        assertEquals(listOf(newFile, newFile.replace("_1000", "_1001")), r.store.puts)
    }
}
