package us.projectplanner.android.data

import java.io.File
import java.nio.file.Files
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.data.write.cannedWriteRules

/**
 * Email and export, and Download PDF ([TimesheetExporter], parity A66) with canned rulebook answers: what is written, what is
 * sent, what is left out and what is said. The rules answer with marked stand-ins, so each test sees what was passed on; the
 * real answers are tested on the emulator (`TimesheetExportRulesTest`). Nothing here reaches a real service.
 */
class TimesheetExporterTest {
    private val now = 1796061600123L
    private val luke = ExportSheet("timesheet_luke_1", "luke", "Luke", "2026-11-16", "2026-11-22")
    private val ann = ExportSheet("timesheet_ann_1", "ann", "Ann", "2026-11-16", "2026-11-22")
    private val session = Session("boss", "boss@example.test", "org1", "Acme", "Europe/London", "admin", json("""{"id":"boss","firstName":"Bo"}"""), JsonObject(emptyMap()))
    private val folder: File = Files.createTempDirectory("export-test").toFile()

    @After fun nothingIsLeftOnThePhone() {
        // Every PDF written for its backup copy is deleted again, whatever happened.
        assertEquals(emptyList<String>(), folder.listFiles().orEmpty().map { it.name })
        folder.delete()
    }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun list(text: String): JsonArray = Json.parseToJsonElement(text) as JsonArray
    private fun JsonElement?.str() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    // MARK: - Stand-ins

    private val words = TimesheetExportWords(
        rules = "RULES", readFailed = "READ", payUnknown = "PAY UNKNOWN", payUnread = { "no pay read for $it" },
        stampFailed = { n, why -> "$n not stamped: $why" }, unconfirmed = "IN DOUBT", exportedAlready = "EXPORTED",
        pdfFailed = "NO PDF", downloadFailed = { "$it not built" }, emailUnconfirmed = "UNCONFIRMED", emailStillSending = "STILL", emailNoConnection = "OFFLINE",
        emailNotSignedIn = "SIGN IN", emailNotConfigured = "NOT SET UP", personGone = "GONE",
    )

    /** What happens when an answer is lost ([LostReply]). */
    private var onceLost: () -> Unit = {}

    /** Every rule's inputs, in order. */
    private val asked = mutableMapOf<String, MutableList<JsonArray>>()
    private fun input(name: String, call: Int = 0) = asked.getValue(name)[call][0].jsonObject
    private fun summary() = asked.getValue("timesheetExportSummaryMessage").last()[0].jsonObject

    /** The milliseconds of a time this test's sink stored. */
    private fun storedMs(value: JsonElement?): Long? = value.str()?.let(Regex("""TIMESTAMP\((\d+)\)""")::matchEntire)?.groupValues?.get(1)?.toLong()

    /** The stored fields; the export time as `timesheetLoadedSheet` gives a stored time: ISO text, rounded down to the second. */
    private fun loaded(data: JsonObject): JsonObject {
        val seconds = storedMs(data["exportedAt"])?.div(1000)
        return JsonObject(data + ("exportedAtStored" to JsonPrimitive("exportedAt" in data)) + seconds?.let { mapOf("exportedAt" to JsonPrimitive(Instant.ofEpochSecond(it).toString())) }.orEmpty())
    }

    private fun signedCopyOf(sheet: JsonObject) = json("""{"lines":[{"id":"l1","from":"${sheet["mark"].str()}"}],"approvedAt":"iso"}""")

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        *otherCompanyAnswers,
        "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "timesheetExportRecipientCheck" to { a -> JsonObject(mapOf("allowed" to JsonPrimitive(true), "recipient" to a[0].jsonObject.getValue("callerEmail"))) },
        "timesheetExportPayWait" to { a ->
            if (a[0].jsonArray.any { it.str() == "loading" }) json("""{"wait":true,"message":"PAY LOADING"}""") else json("""{"wait":false,"message":null}""")
        },
        "TIMESHEET_LINES_FAILED_MESSAGE" to { _ -> JsonPrimitive("LINES FAILED") },
        "TIMESHEET_EXPORT_TOO_LARGE_REASON" to { _ -> JsonPrimitive("TOO LARGE") },
        "TIMESHEET_EXPORT_REBUILT_CONFIRM" to { _ -> JsonPrimitive("REBUILD?") },
        "TIMESHEET_DOCUMENT_PAYMENT_RUN_LABEL" to { _ -> JsonPrimitive("Payment run") },
        "parsePayrollTimePolicyState" to { _ -> json("""{"current":{"standardPaidHours":8}}""") },
        "personSignatureName" to { a -> a[0].jsonObject["firstName"] ?: JsonPrimitive("") },
        "timesheetSnapshotReady" to { a ->
            val i = a[0].jsonObject
            if (i.values.any { it == JsonPrimitive(false) } && i["bookingsLoaded"] == JsonPrimitive(false)) json("""{"ready":false,"failed":true,"message":"BOOKINGS NOT LOADED"}""")
            else if (i["rateHistoryLoaded"] == JsonPrimitive(false)) json("""{"ready":false,"failed":false,"message":"RATES NOT LOADED"}""")
            else json("""{"ready":true,"failed":false,"message":null}""")
        },
        "timesheetPayrollLines" to { a -> json("""{"lines":[{"id":"live-${a[0].jsonObject["person"]!!.jsonObject["id"].str()}"}],"calculationFailed":false}""") },
        "timesheetSelfSigned" to { _ -> JsonPrimitive(false) },
        "canViewSensitiveProfile" to { _ -> JsonPrimitive(true) },
        "exportIncludesSensitiveFields" to { a -> JsonPrimitive(a[0].jsonObject["requested"] == JsonPrimitive(true) && a[0].jsonObject["canView"] == JsonPrimitive(true)) },
        "sensitiveProfileDocPath" to { a -> JsonPrimitive("users/${a[0].str()}/private/tax") },
        "resolveSensitiveProfile" to { a -> JsonObject(mapOf("utrNumber" to (a[0].jsonObject["privateDoc"] as? JsonObject)!!.getValue("utr"), "vatNumber" to JsonPrimitive(""), "source" to JsonPrimitive("private"))) },
        "parseTimesheetRevisionDocId" to { a ->
            val id = a[0].str()!!
            val rev = id.substringAfter("_rev", "0").toInt()
            JsonObject(mapOf("documentId" to a[0], "baseDocumentId" to JsonPrimitive(id.substringBefore("_rev")), "revision" to JsonPrimitive(rev)))
        },
        "timesheetRevisionDocId" to { a -> JsonPrimitive(a[0].str()!! + (a[1].jsonPrimitive.int.takeIf { it > 0 }?.let { "_rev$it" } ?: "")) },
        "timesheetLoadedSheet" to { a -> loaded(a[0].jsonObject) },
        "documentInstantMs" to { a -> storedMs(a[0])?.let(::JsonPrimitive) ?: JsonNull },
        "timesheetPersonSigned" to { a -> JsonPrimitive("operativeSignedAt" in a[0].jsonObject) },
        "signedTimesheetChangeForPeriod" to { a -> if (a[0].jsonObject["sheet"]!!.jsonObject["mark"].str() == "bookings moved") json("""{"reopened":true}""") else JsonNull },
        "signedTimesheetActions" to { a ->
            val open = a[0] is JsonObject
            json("""{"personMaySignAgain":$open,"lineManagerMayCounterSign":${!open},"mayExport":${!open},"mayGenerateInvoice":${!open},"rebuildSnapshot":$open}""")
        },
        "timesheetExportSkipReason" to { _ -> JsonPrimitive("bookingsChanged") },
        "timesheetExportSkipLines" to { a -> JsonArray(a[0].jsonArray.map { JsonPrimitive("${it.jsonObject["reason"].str()}: ${it.jsonObject["name"].str()}") }) },
        "timesheetSnapshotStep" to { _ -> json("""{"collectLines":true,"rebuildSnapshot":false,"refreshSignedMoney":false}""") },
        "timesheetSignedSnapshot" to { a ->
            val sheet = a[0].jsonObject["sheet"]!!.jsonObject
            JsonObject(mapOf(
                "override" to JsonObject(signedCopyOf(sheet) + ("approvedAt" to JsonPrimitive(1795996800000))),
                "timestampFields" to list("""["approvedAt"]"""), "unchanged" to JsonPrimitive(false), "signedCopy" to signedCopyOf(sheet),
            ))
        },
        "timesheetExportStampDecision" to { a -> if (a[0].jsonObject["nextVersionExists"] == JsonPrimitive(true)) JsonPrimitive("superseded") else JsonPrimitive("stamped") },
        // The contract's own answer.
        "timesheetExportWriteFields" to { a ->
            JsonObject(mapOf("exportedAtMs" to a[0], "set" to JsonObject(mapOf("exportedAt" to a[0])), "timestampFields" to list("""["exportedAt"]"""), "serverTimestampFields" to list("""["updatedAt"]""")))
        },
        "timesheetExportRunGroups" to { a ->
            JsonArray(a[0].jsonArray.withIndex().groupBy { it.value.jsonObject.getValue("startDayKey").str()!! }.toSortedMap().map { (start, rows) ->
                JsonObject(mapOf(
                    "startDayKey" to JsonPrimitive(start), "endDayKey" to rows[0].value.jsonObject.getValue("endDayKey"), "periodText" to JsonPrimitive("run $start"),
                    "indexes" to JsonArray(rows.map { JsonPrimitive(it.index) }), "paymentRunStamp" to JsonPrimitive("stamp-$start"),
                ))
            })
        },
        "timesheetExportFileName" to { a -> JsonPrimitive("${a[0].str()} ${a[1].str()}.pdf") },
        "timesheetExportStoragePath" to { a -> JsonPrimitive("organizations/${a[0].str()}/timesheetExports/${a[3].str()}_${a[2].jsonPrimitive.content}_${a[1].str()}") },
        "timesheetEntryFingerprintMap" to { _ -> JsonObject(emptyMap()) },
        "overlayPayProfile" to { a -> JsonObject(a[0].jsonObject + a[1].jsonObject["fields"]!!.jsonObject) },
        "timesheetDaysForPerson" to { _ -> list("""["2026-11-16"]""") },
        "timesheetDocumentLines" to { a -> JsonArray(listOf(JsonObject(mapOf("signed" to (a[0].jsonObject["sheet"]!!.jsonObject["weeklyReportOverride"] ?: JsonNull), "live" to a[0].jsonObject.getValue("lines"))))) },
        "timesheetDocumentTotal" to { _ -> JsonPrimitive(255.5) },
        "timesheetVersionsForPeriod" to { a -> JsonArray(listOf(a[0])) },
        "timesheetRevisionCopy" to { _ -> json("""{"label":"","invoiceNumber":null,"differenceText":null,"note":null}""") },
        "timesheetSignatureNotes" to { _ -> list("""["Signed by both"]""") },
        "timesheetExportRebuiltNote" to { a -> JsonPrimitive("Rebuilt on ${a[0].str()}") },
        "timesheetDocument" to { a -> JsonObject(a[0].jsonObject + ("metaRows" to list("""[[null,null],[{"label":"Generated","value":"24 Dec 2026, 10:00"},null]]"""))) },
        "timesheetExportIsRebuilt" to { a -> JsonPrimitive("weeklyReportOverride" !in a[0].jsonObject) },
        "timesheetExportPayRefusal" to { a -> if (a[0].str() == "ready") JsonNull else JsonPrimitive("no pay for ${a[1].str()}") },
        "timesheetExportEmailData" to { a -> emailData(a[0].jsonObject, "attach") },
        // As the rule: a server fault or no answer at once, "too many requests" after the time it gives, a refusal never; twice at most.
        "timesheetExportEmailRetry" to { a ->
            val i = a[0].jsonObject
            val status = (i["status"] as? JsonPrimitive)?.intOrNull
            val again = i["sends"] == JsonPrimitive(1) && (status == null || status == 429 || status >= 500)
            json("""{"askAgain":$again,"waitMs":${if (again && status == 429) i["retryAfter"].str()?.toLong()?.times(1000) ?: 5000 else 0}}""")
        },
        "timesheetExportTaxNumbersUnreadText" to { a -> JsonPrimitive("no tax numbers: ${a[0].jsonArray.joinToString { it.str()!! }}") },
        "timesheetExportSummaryMessage" to { a -> JsonPrimitive("exported ${a[0].jsonObject["stamped"]!!.jsonArray.size}") },
        "UPLOAD_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "detectUploadContentType" to { _ -> JsonPrimitive("application/pdf") },
        "uploadFileExtension" to { _ -> JsonPrimitive("pdf") },
        "uploadRefusalMessage" to { _ -> JsonPrimitive("refused") },
        "uploadAllowed" to { _ -> json("""{"allowed":true,"reason":null,"message":null,"contentType":"application/pdf"}""") },
    )

    private fun emailData(input: JsonObject, delivery: String): JsonElement {
        val files = input.getValue("files").jsonArray
        val built = files.withIndex().filter { it.value is JsonObject }
        if (built.isEmpty()) return JsonNull
        return JsonObject(mapOf(
            "weekTitle" to input["run"]!!.jsonObject.getValue("periodText"), "paymentRunStamp" to input["run"]!!.jsonObject.getValue("paymentRunStamp"),
            "timesheetCount" to JsonPrimitive(built.size), "attachmentNames" to JsonArray(built.map { it.value.jsonObject.getValue("fileName") }),
            "downloadLinks" to JsonArray(built.filter { "downloadUrl" in it.value.jsonObject }.map { JsonObject(mapOf("fileName" to it.value.jsonObject.getValue("fileName"), "url" to it.value.jsonObject.getValue("downloadUrl"))) }),
            "fileIndexes" to JsonArray(built.map { JsonPrimitive(it.index) }), "delivery" to JsonPrimitive(delivery),
        ))
    }

    private fun with(vararg changes: Pair<String, (JsonArray) -> JsonElement>) = rules + mapOf(*changes)

    private fun inputsOf(id: String, name: String) = OwnLabourInputs(
        person = json("""{"id":"$id","firstName":"$name"}"""), payProfile = null, aliasUserIds = null, roster = listOf(json("""{"id":"$id"}""")),
        bookings = emptyList(), managerSiteBookings = emptyList(), operatives = emptyList(), jobs = emptyList(), payRateHistory = emptyList(),
        organization = JsonObject(emptyMap()), bookingsLoaded = true, bookingsFailed = false, bookingsFromServer = true, payProfileLoaded = true, rateHistoryLoaded = true,
    )

    private fun person(id: String, name: String, pay: String = ExportPayStatus.READY, change: (OwnLabourInputs) -> OwnLabourInputs = { it }) =
        ExportPerson(id, name, listOf(id), change(inputsOf(id, name)), pay)

    private fun ready(vararg people: ExportPerson) =
        ExportInputs.Ready(JsonObject(emptyMap()), "GBP", json("""{"role":"admin"}"""), people.associateBy { it.id })

    private val both = ready(person("luke", "Luke"), person("ann", "Ann"))

    private class Reader(val docs: MutableMap<String, DocumentRead>) : DocumentReader {
        /** Once set, the sheets are read as the server has them now, what an export wrote included. */
        var server: FakeSink? = null
        var refuses = false

        /** The one path that gives no answer. */
        var refused: String? = null
        override suspend fun serverThenCache(path: String): DocumentRead = when {
            refuses || path == refused -> DocumentRead.Failed(IllegalStateException("no answer"))
            server != null && "/settings/" in path -> server!!.docs[path]?.let { doc -> DocumentRead.Found(doc.mapValues { (it.value as JsonPrimitive).content }, false) } ?: DocumentRead.Missing
            else -> docs[path] ?: DocumentRead.Missing
        }
        override suspend fun serverOnly(path: String) = serverThenCache(path)
    }

    private class Store : ObjectStore {
        val puts = mutableListOf<String>()
        var fails = false
        var hold: CompletableDeferred<Unit>? = null
        override suspend fun put(path: String, file: File, contentType: String) {
            hold?.await()
            if (fails) throw IllegalStateException("Storage refused")
            check(file.readBytes().isNotEmpty()) { "an empty PDF" }
            puts += path
        }
        override suspend fun delete(path: String) = Unit
    }

    /** What the phone remembers of a run that has not ended, and what it was asked in order. */
    private class Unfinished : UnfinishedExports {
        val held = mutableMapOf<String, List<String>>()
        val started = mutableListOf<List<String>>()
        override fun start(owner: String, names: List<String>) { held[owner] = names; started += names }
        override fun end(owner: String) { held.remove(owner) }
        override fun names(owner: String) = held[owner]
        override fun clear() = held.clear()
    }

    /** The server saves the first commit and its answer is lost; then the transaction [runsAgain], as Firestore does, or gives up. */
    private class LostReply(private val sink: FakeSink, private val runsAgain: Boolean) : WriteSink by sink {
        var losing = true
        /** Another device's change between the two runs. */
        var between: () -> Unit = {}
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = sink.runTransaction(body) { first ->
            if (first != null || !losing) onComplete(first)
            else {
                losing = false
                between()
                if (runsAgain) sink.runTransaction(body, onComplete) else onComplete(Refusal("unavailable"))
            }
        }
    }

    private inner class Rig(
        rules: Map<String, (JsonArray) -> JsonElement> = this@TimesheetExporterTest.rules, scope: TestScope, online: Boolean = true, through: (FakeSink) -> WriteSink = { it },
    ) {
        /** Moves on with every press. */
        var clock = now
        val engine = CannedEngine((cannedWriteRules + rules).mapValues { (name, answer) -> { a: JsonArray -> asked.getOrPut(name) { mutableListOf() } += a; answer(a) } })
        val sink = FakeSink()
        val reader = Reader(mutableMapOf())
        val store = Store()
        val sent = mutableListOf<TimesheetExportEmail>()
        val answers = ArrayDeque<MaterialEmailAnswer>()
        val drawn = mutableListOf<JsonObject>()
        val unfinished = Unfinished()
        var cannotDraw: (JsonObject) -> Boolean = { false }
        var linkFails = false
        val exporter = TimesheetExporter(
            engine, FirestoreWriter(engine, through(sink), PendingWrites(), waitMillis = 1_000), OfflineGate(engine), MutableStateFlow(online), reader,
            StorageUploader(engine, store, StandardTestDispatcher(scope.testScheduler)), { path -> if (linkFails) throw IllegalStateException("no link") else "https://firebasestorage.googleapis.com/$path" },
            email = { message -> sent += message; answers.removeFirstOrNull() ?: MaterialEmailAnswer.Sent(1, emptyList(), deduped = false) },
            pdf = { document -> if (cannotDraw(document)) null else { drawn += document; "PDF ${document["personName"].str()}".toByteArray() } },
            folder = { folder }, unfinished = unfinished, nowMs = { clock }, newRequestId = { "request-${sent.size}" }, io = StandardTestDispatcher(scope.testScheduler),
        )

        fun store(id: String, mark: String = "signed", vararg more: Pair<String, Any?>, cached: Boolean = false) {
            val data = mapOf<String, Any?>("mark" to mark, "operativeSignedAt" to "iso") + more
            reader.docs["organizations/org1/settings/$id"] = DocumentRead.Found(data, cached)
            sink.docs["organizations/org1/settings/$id"] = FirestoreJson.of(data) as JsonObject
        }

        init { store(luke.documentId); store(ann.documentId) }

        suspend fun export(inputs: ExportInputs = both, sheets: List<ExportSheet> = listOf(luke, ann), taxIds: Boolean = false) =
            exporter.export(session, sheets, taxIds, { _, _ -> inputs }, words)

        /** Nothing was stamped, stored or emailed. */
        fun nothingHappened() {
            assertEquals(emptyList<Any>(), sink.committedUpdates.toList())
            assertTrue(sink.committed.all { it.isEmpty() })
            assertEquals(emptyList<Any>(), sent.toList())
            assertEquals(emptyList<Any>(), store.puts.toList())
        }
    }

    private fun stampOf(mark: String) = mapOf(
        "exportedAt" to "TIMESTAMP($now)", "updatedAt" to "SERVER_TIME", "updatedBy" to "boss", "updatedFrom" to "android",
        "weeklyReportOverride" to mapOf("lines" to listOf(mapOf("id" to "l1", "from" to mark)), "approvedAt" to "TIMESTAMP(1795996800000)"),
    )

    // MARK: - Somebody whose own company is another one

    /**
     * RULEBOOK §8 (1.189.0): Luke is of another company, Ann of this one. His signed copy and the PDF from it are made of the
     * lines as he signed them (`timesheetLinesAsSigned` of today's lines and the sheet), hers of today's; what changed is asked of
     * today's for both. Failed before: his were made of today's too.
     */
    @Test fun aPersonOfAnotherCompanyIsExportedAtWhatTheySigned() = runTest {
        val r = Rig(with("timesheetLinesAsSigned" to { _ -> list("""[{"id":"as signed"}]""") }), scope = this)
        val people = ready(person("luke", "Luke", change = { it.copy(otherCompanyPerson = true) }), person("ann", "Ann"))
        r.export(people)
        fun ids(rows: JsonElement?) = (rows as JsonArray).map { it.jsonObject["id"].str() }
        val given = asked.getValue("timesheetSignedSnapshot").map { ids(it[0].jsonObject["lines"]) }
        assertEquals(setOf(listOf("as signed"), listOf("live-ann")), given.toSet())
        assertEquals(setOf(listOf("live-luke")), asked.getValue("timesheetLinesAsSigned").map { ids(it[0].jsonObject["lines"]) }.toSet())
        assertEquals(listOf(listOf("as signed"), listOf("live-ann")), r.drawn.map { ids(it["lines"]!!.jsonArray[0].jsonObject["live"]) })
        assertEquals(listOf(JsonPrimitive(true), null), asked.getValue("signedTimesheetChangeForPeriod").map { it[0].jsonObject["otherCompanyPerson"] }.distinct())
    }

    // MARK: - The whole way

    @Test fun everySignedSheetIsStampedBackedUpAndEmailedOnce() = runTest {
        val r = Rig(scope = this)
        assertEquals(ExportOutcome.Done("exported 2", emptyList(), 2, allSent = true), r.export())

        // The stamp: the signed copy and the export fields, nothing else.
        assertEquals(
            listOf("organizations/org1/settings/timesheet_luke_1" to stampOf("signed"), "organizations/org1/settings/timesheet_ann_1" to stampOf("signed")),
            r.sink.committedUpdates.toList(),
        )
        // The page is drawn from the signed copy that was stamped, with the signatures only.
        assertEquals(listOf("Luke", "Ann"), r.drawn.map { it["personName"].str() })
        assertEquals(signedCopyOf(json("""{"mark":"signed"}""")), r.drawn[0]["lines"]!!.jsonArray[0].jsonObject["signed"])
        assertEquals(list("""["Signed by both"]"""), r.drawn[0]["notes"])
        assertEquals("", r.drawn[0]["utrNumber"].str())
        // Two people, two seconds: one backup copy never takes the other's place.
        assertEquals(
            listOf("organizations/org1/timesheetExports/boss_1796061600_Luke stamp-2026-11-16.pdf", "organizations/org1/timesheetExports/boss_1796061601_Ann stamp-2026-11-16.pdf"),
            r.store.puts.toList(),
        )
        // One email for the pay run, to the exporter's own sign-in address.
        val mail = r.sent.single()
        assertEquals("boss@example.test", mail.to)
        assertEquals("boss", mail.senderUid)
        assertEquals(listOf("Luke stamp-2026-11-16.pdf", "Ann stamp-2026-11-16.pdf"), mail.files.map { it.fileName })
        assertArrayEquals("PDF Ann".toByteArray(), mail.files[1].bytes)
        assertEquals(setOf("weekTitle", "paymentRunStamp", "timesheetCount", "downloadLinks"), mail.data.keys)
        assertEquals(list("""[{"run":"run 2026-11-16","sent":true,"count":2,"reason":null}]"""), summary()["emailRuns"])
    }

    @Test fun eachPayRunHasItsOwnEmailAndOneThatWasRefusedIsSaidToBe() = runTest {
        val r = Rig(scope = this)
        r.answers += MaterialEmailAnswer.Refused(403, "Not allowed to send")
        val later = ann.copy(startDayKey = "2026-11-23", endDayKey = "2026-11-29")
        val done = r.export(sheets = listOf(later, luke)) as ExportOutcome.Done
        assertFalse(done.allSent)
        assertEquals(
            list("""[{"run":"run 2026-11-16","sent":false,"count":1,"reason":"Not allowed to send"},{"run":"run 2026-11-23","sent":true,"count":1,"reason":null}]"""),
            summary()["emailRuns"],
        )
        // A refusal is not tried again.
        assertEquals(2, r.sent.size)
    }

    @Test fun aSignedCopyThatIsAlreadyRightIsLeftAsItIs() = runTest {
        val r = Rig(with("timesheetSignedSnapshot" to { a -> JsonObject(rules.getValue("timesheetSignedSnapshot")(a).jsonObject + ("unchanged" to JsonPrimitive(true))) }), this)
        r.export(sheets = listOf(luke))
        assertEquals(setOf("exportedAt", "updatedAt", "updatedBy", "updatedFrom"), r.sink.committedUpdates.single().second.keys)
    }

    // MARK: - Nothing is exported on a missing input

    @Test fun onePersonWithoutTheirPayIsNamedAndTheOthersGo() = runTest {
        val r = Rig(scope = this)
        val done = r.export(ready(person("luke", "Luke", pay = ExportPayStatus.FAILED), person("ann", "Ann"))) as ExportOutcome.Done
        assertEquals(listOf("PAY UNKNOWN (Luke)"), done.left)
        assertEquals(listOf("organizations/org1/settings/timesheet_ann_1"), r.sink.committedUpdates.map { it.first })
        assertEquals(list("""["Ann"]"""), summary()["stamped"])
    }

    @Test fun someoneTheOrganisationNoLongerListsIsNamedNotGuessed() = runTest {
        val r = Rig(scope = this)
        assertEquals(listOf("PAY UNKNOWN (Luke)"), (r.export(ready(person("ann", "Ann"))) as ExportOutcome.Done).left)
    }

    @Test fun payStillLoadingHoldsTheWholeExport() = runTest {
        val r = Rig(scope = this)
        assertEquals(ExportOutcome.Stopped("PAY LOADING"), r.export(ready(person("luke", "Luke", pay = ExportPayStatus.LOADING), person("ann", "Ann"))))
        r.nothingHappened()
    }

    @Test fun bookingsOrRatesNotFromTheServerLeaveThatPersonOut() = runTest {
        val r = Rig(scope = this)
        val done = r.export(ready(
            person("luke", "Luke") { it.copy(bookingsFromServer = false) },
            person("ann", "Ann") { it.copy(rateHistoryLoaded = false) },
        )) as ExportOutcome.Done
        assertEquals(listOf("BOOKINGS NOT LOADED (Luke)", "RATES NOT LOADED (Ann)"), done.left)
        assertEquals(0, done.stamped)
        r.nothingHappened()
    }

    @Test fun nothingLoadedExportsNothing() = runTest {
        val r = Rig(scope = this)
        assertEquals(ExportOutcome.Stopped("BOOKINGS NOT LOADED"), r.export(ExportInputs.NotLoaded))
        assertEquals(ExportOutcome.RulesUnavailable, r.export(ExportInputs.RulesUnavailable))
        r.nothingHappened()
    }

    @Test fun aSheetTheServerDidNotAnswerForStopsTheExport() = runTest {
        val r = Rig(scope = this)
        r.store(ann.documentId, cached = true)
        assertEquals(ExportOutcome.Stopped("READ"), r.export())
        r.reader.docs["organizations/org1/settings/timesheet_ann_1"] = DocumentRead.Failed(IllegalStateException("offline"))
        assertEquals(ExportOutcome.Stopped("READ"), r.export())
        r.nothingHappened()
    }

    @Test fun offlineOrWithoutAnAddressNothingStarts() = runTest {
        val offline = Rig(scope = this, online = false)
        assertEquals(ExportOutcome.Stopped("Connect to the internet to change this"), offline.export())
        offline.nothingHappened()
        val noAddress = Rig(with("timesheetExportRecipientCheck" to { _ -> json("""{"allowed":false,"reason":"noEmail","message":"NO ADDRESS"}""") }), this)
        assertEquals(ExportOutcome.Stopped("NO ADDRESS"), noAddress.export())
        noAddress.nothingHappened()
    }

    @Test fun linesThatCouldNotBeWorkedOutLeaveThatPersonOut() = runTest {
        val r = Rig(with("timesheetPayrollLines" to { a ->
            if (a[0].jsonObject["person"]!!.jsonObject["id"].str() == "luke") json("""{"lines":[],"calculationFailed":true}""") else rules.getValue("timesheetPayrollLines")(a)
        }), this)
        val done = r.export() as ExportOutcome.Done
        assertEquals(listOf("LINES FAILED (Luke)"), done.left)
        assertEquals(1, done.stamped)
    }

    /** `timesheetLoadedSheet`'s `datesUnread` (1.190.0): a sheet with a day no calendar has holds no figures to export, or to put on a PDF. */
    @Test fun aSheetWithADayNoCalendarHasIsNotExportedNorDrawn() = runTest {
        val r = Rig(with("timesheetLoadedSheet" to { a ->
            val sheet = loaded(a[0].jsonObject)
            if (sheet["mark"].str() == "odd") JsonObject(sheet + ("datesUnread" to JsonPrimitive(true))) else sheet
        }), this)
        r.store(luke.documentId, "odd")
        val done = r.export() as ExportOutcome.Done
        assertEquals(listOf("PAY UNKNOWN (Luke)"), done.left)
        assertEquals(listOf("organizations/org1/settings/timesheet_ann_1"), r.sink.committedUpdates.map { it.first })
        r.store(luke.documentId, "odd", "exportedAt" to "iso", "weeklyReportOverride" to mapOf("kept" to true))
        val drawn = r.drawn.size
        assertEquals(ExportDownload.Stopped("no pay read for Luke"), r.download())
        assertEquals(drawn, r.drawn.size)
    }

    /** Whichever rule has no answer, nothing is stamped, stored or sent. */
    @Test fun aRuleWithoutAnAnswerExportsNothing() = runTest {
        val beforeTheStamp = listOf(
            "offlineAvailability", "timesheetExportRecipientCheck", "timesheetExportPayWait", "timesheetExportRunGroups", "parsePayrollTimePolicyState",
            "timesheetSnapshotReady", "timesheetPayrollLines", "timesheetSelfSigned", "canViewSensitiveProfile", "exportIncludesSensitiveFields",
            "parseTimesheetRevisionDocId", "timesheetRevisionDocId", "timesheetLoadedSheet", "timesheetPersonSigned", "signedTimesheetChangeForPeriod",
            "signedTimesheetActions", "timesheetSnapshotStep", "timesheetSignedSnapshot", "timesheetExportStampDecision", "timesheetExportWriteFields",
        )
        for (name in beforeTheStamp) {
            val r = Rig(rules - name, this)
            val out = r.export()
            r.nothingHappened()
            // Before the stamp the export stops on the rules; in the transaction the stamp's error says so.
            if (out is ExportOutcome.Done) assertEquals(name, JsonPrimitive("Luke not stamped: RULES"), summary()["stampError"])
            else assertEquals(name, ExportOutcome.RulesUnavailable, out)
        }
    }

    // MARK: - A sheet that changed meanwhile

    @Test fun aSheetReopenedMeanwhileIsLeftOutInTheRulebooksWords() = runTest {
        val r = Rig(scope = this)
        r.sink.beforeTransaction = { n -> if (n == 1) r.sink.docs["organizations/org1/settings/timesheet_luke_1"] = json("""{"mark":"bookings moved","operativeSignedAt":"iso"}""") }
        val done = r.export() as ExportOutcome.Done
        assertEquals(listOf("bookingsChanged: Luke"), done.left)
        assertEquals(listOf("organizations/org1/settings/timesheet_ann_1"), r.sink.committedUpdates.map { it.first })
        assertEquals(listOf("Ann"), r.drawn.map { it["personName"].str() })
    }

    @Test fun aSheetChangedMeanwhileIsStampedAsItStandsNowNeverWithTheOlderFigures() = runTest {
        val r = Rig(scope = this)
        r.sink.beforeTransaction = { _ -> r.sink.docs["organizations/org1/settings/timesheet_luke_1"] = json("""{"mark":"newer","operativeSignedAt":"iso"}""") }
        r.export(sheets = listOf(luke))
        assertEquals(stampOf("newer"), r.sink.committedUpdates.single().second)
        assertEquals(signedCopyOf(json("""{"mark":"newer"}""")), r.drawn.single()["lines"]!!.jsonArray[0].jsonObject["signed"])
    }

    @Test fun aSheetExportedUnsignedOrReplacedMeanwhileIsNotExportedAgain() = runTest {
        val r = Rig(scope = this)
        r.sink.beforeTransaction = { n ->
            if (n == 1) r.sink.docs["organizations/org1/settings/timesheet_luke_1"] = json("""{"mark":"signed","operativeSignedAt":"iso","exportedAt":"iso"}""")
            if (n == 2) r.sink.docs["organizations/org1/settings/timesheet_ann_1_rev1"] = json("""{"mark":"draft"}""")
        }
        val done = r.export() as ExportOutcome.Done
        assertEquals(0, done.stamped)
        assertEquals(list("""["Luke","Ann"]"""), summary()["skipped"])
        r.nothingHappened()

        val gone = Rig(scope = this)
        gone.sink.beforeTransaction = { n -> if (n == 1) gone.sink.docs.remove("organizations/org1/settings/timesheet_luke_1") }
        assertEquals("in the rulebook's words for a sheet that is not there", listOf("missing: Luke"), (gone.export(sheets = listOf(luke)) as ExportOutcome.Done).left)
        gone.nothingHappened()
    }

    @Test fun aFailedStampStopsTheRestButWhatWasStampedIsSent() = runTest {
        val r = Rig(scope = this)
        r.sink.transactionErrors += listOf(null, Refusal("permission-denied"))
        val done = r.export() as ExportOutcome.Done
        assertEquals(1, done.stamped)
        assertFalse(done.allSent)
        assertTrue(done.stampFailed)
        assertTrue(summary()["stampError"].str()!!.startsWith("Ann not stamped: "))
        assertEquals(listOf("Luke stamp-2026-11-16.pdf"), r.sent.single().files.map { it.fileName })
    }

    // MARK: - The server's answer is lost

    /** The stamp was saved, its answer was lost and Firestore ran the transaction again: it is this export's own, and is sent once. */
    @Test fun aStampWhoseReplyWasLostIsExportedAndSentOnce() = runTest {
        val r = Rig(scope = this, through = { LostReply(it, runsAgain = true) })
        assertEquals(ExportOutcome.Done("exported 2", emptyList(), 2, allSent = true), r.export())
        assertEquals("Luke's twice, Ann's once", 3, r.sink.transactionRuns)
        assertEquals("each stamped once", listOf("timesheet_luke_1", "timesheet_ann_1"), r.sink.committedUpdates.map { it.first.substringAfterLast('/') })
        assertEquals(2, r.store.puts.size)
        assertEquals(listOf("Luke stamp-2026-11-16.pdf", "Ann stamp-2026-11-16.pdf"), r.sent.single().files.map { it.fileName })
        // Drawn from the copy the server has.
        assertTrue(r.drawn[0]["lines"]!!.jsonArray[0].jsonObject["signed"].toString().contains("signed"))
        assertEquals(JsonNull, summary()["stampError"])
        assertEquals(list("[]"), summary()["skipped"])
    }

    /** Firestore gives up instead, but the server can be asked: it has the stamp. */
    @Test fun aStampFoundOnTheServerAfterTheAnswerWasLostIsExported() = runTest {
        val r = Rig(scope = this, through = { LostReply(it, runsAgain = false) })
        r.reader.server = r.sink
        assertEquals(ExportOutcome.Done("exported 2", emptyList(), 2, allSent = true), r.export())
        assertEquals(1, r.sent.size)
        assertEquals(2, r.sink.committedUpdates.size)
    }

    /** Nobody can say: it is never called "not exported", the others go, and the next press finds the stamp and sends what is still owed, once. */
    @Test fun aStampNobodyCouldConfirmIsFinishedByTheNextPress() = runTest {
        for (listedAgain in listOf(true, false)) {
            val r = Rig(scope = this, through = { LostReply(it, runsAgain = false).apply { between = { onceLost() } } })
            r.reader.server = r.sink
            // The sheets are read well; the look after the lost answer is not.
            onceLost = { r.reader.refuses = true }
            assertEquals(ExportOutcome.Done("exported 1", listOf("IN DOUBT (Luke)"), 1, allSent = false, stampFailed = true), r.export())
            assertEquals(listOf("timesheet_luke_1", "timesheet_ann_1"), r.sink.committedUpdates.map { it.first.substringAfterLast('/') })
            assertEquals(listOf("Ann stamp-2026-11-16.pdf"), r.sent.single().files.map { it.fileName })

            // The next press: Luke's sheet has left Signed off by then, or the page has not noticed yet.
            r.reader.refuses = false
            r.clock += 60_000
            val zoe = ExportSheet("timesheet_zoe_1", "zoe", "Zoe", luke.startDayKey, luke.endDayKey)
            r.store(zoe.documentId)
            // His pay cannot be read this time: his signed copy needs none.
            val people = ready(person("luke", "Luke", pay = ExportPayStatus.FAILED), person("zoe", "Zoe"))
            val second = r.export(people, sheets = if (listedAgain) listOf(luke, zoe) else listOf(zoe)) as ExportOutcome.Done
            assertEquals(ExportOutcome.Done("exported 2", emptyList(), 2, allSent = true), second)
            assertEquals("Luke is not stamped again", 3, r.sink.committedUpdates.size)
            assertEquals(listOf("Luke stamp-2026-11-16.pdf", "Zoe stamp-2026-11-16.pdf"), r.sent.last().files.map { it.fileName })

            // And once only: a third press finds him exported.
            r.clock += 60_000
            assertEquals(0, (r.export() as ExportOutcome.Done).stamped)
            assertEquals(list("""["Luke","Ann"]"""), summary()["skipped"])
            assertEquals(2, r.sent.size)
        }
    }

    /** A sheet in doubt that cannot be read now (its person is no longer the exporter's to see) never holds the others; it is finished when it can. */
    @Test fun aSheetInDoubtThatCannotBeReadHoldsNobodyElse() = runTest {
        val r = Rig(scope = this, through = { LostReply(it, runsAgain = false).apply { between = { onceLost() } } })
        r.reader.server = r.sink
        onceLost = { r.reader.refuses = true }
        r.export()
        r.reader.refuses = false
        r.reader.refused = "organizations/org1/settings/${luke.documentId}"
        r.clock += 60_000
        val zoe = ExportSheet("timesheet_zoe_1", "zoe", "Zoe", luke.startDayKey, luke.endDayKey)
        r.store(zoe.documentId)
        val people = ready(person("luke", "Luke"), person("zoe", "Zoe"))
        assertEquals(1, (r.export(people, sheets = listOf(zoe)) as ExportOutcome.Done).stamped)
        assertEquals(listOf("Zoe stamp-2026-11-16.pdf"), r.sent.last().files.map { it.fileName })
        r.reader.refused = null
        r.clock += 60_000
        val yan = ExportSheet("timesheet_yan_1", "yan", "Yan", luke.startDayKey, luke.endDayKey)
        r.store(yan.documentId)
        r.export(ready(person("luke", "Luke"), person("yan", "Yan")), sheets = listOf(yan))
        assertEquals(listOf("Luke stamp-2026-11-16.pdf", "Yan stamp-2026-11-16.pdf"), r.sent.last().files.map { it.fileName })
    }

    /** Sent, never saved, and the server cannot be asked: still not "not exported", whichever way it failed. */
    @Test fun aStampSentWithoutAnAnswerIsInDoubt() = runTest {
        for (code in listOf("unavailable", "deadline-exceeded", "unknown")) {
            val r = Rig(scope = this)
            r.sink.transactionErrors += listOf(null, Refusal(code))
            assertEquals(code, ExportOutcome.Done("exported 1", listOf("IN DOUBT (Ann)"), 1, allSent = false, stampFailed = true), r.export())
            assertEquals(JsonNull, summary()["stampError"])
            // The next press stamps it as usual.
            r.clock += 60_000
            assertEquals(1, (r.export(sheets = listOf(ann)) as ExportOutcome.Done).stamped)
            assertEquals("TIMESTAMP(${r.clock})", r.sink.committedUpdates.last().second["exportedAt"])
        }
    }

    /** With nothing else exported the summary would say "Nothing was exported": it is not asked, and what it would add is still said. */
    @Test fun aDoubtAloneIsTheMessage() = runTest {
        // Turned down after a run whose answer was lost: the first may be saved. Ann's is then turned down at once.
        val r = Rig(scope = this, through = { sink ->
            object : WriteSink by sink {
                override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) {
                    if (sink.transactionRuns > 0) { sink.transactionErrors += Refusal("permission-denied"); return sink.runTransaction(body, onComplete) }
                    sink.transactionErrors += listOf(Refusal("unavailable"), Refusal("permission-denied"))
                    sink.runTransaction(body) { sink.runTransaction(body, onComplete) }
                }
            }
        })
        val done = r.export() as ExportOutcome.Done
        assertEquals("IN DOUBT (Luke)", done.message)
        assertTrue(done.left.single().startsWith("Ann not stamped: "))
        assertEquals(0, done.stamped)
        assertFalse("timesheetExportSummaryMessage" in r.engine.calls)
    }

    @Test fun aStampThatWasTurnedDownOrNeverSentIsSaidNotToBeExported() = runTest {
        val refused = Rig(scope = this)
        refused.sink.transactionErrors += Refusal("permission-denied")
        refused.export()
        assertTrue(summary()["stampError"].str()!!.startsWith("Luke not stamped: "))
        val neverSent = Rig(scope = this, through = { sink ->
            object : WriteSink by sink {
                override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = onComplete(Refusal("unavailable"))
            }
        })
        neverSent.export()
        assertTrue(summary()["stampError"].str()!!.startsWith("Luke not stamped: "))
        neverSent.nothingHappened()
    }

    /** Another person's export of the same sheet in between is theirs, even in the same millisecond: named, and not sent again from here. */
    @Test fun someoneElsesStampIsNeverTakenForOurs() = runTest {
        for ((at, by) in listOf(now + 1 to "boss", now to "other")) {
            val r = Rig(scope = this)
            r.sink.beforeTransaction = { n ->
                if (n == 1) r.sink.docs["organizations/org1/settings/timesheet_luke_1"] =
                    json("""{"mark":"signed","operativeSignedAt":"iso","exportedAt":"TIMESTAMP($at)","updatedBy":"$by"}""")
            }
            assertEquals(1, (r.export() as ExportOutcome.Done).stamped)
            assertEquals(list("""["Luke"]"""), summary()["skipped"])
            assertEquals(listOf("Ann stamp-2026-11-16.pdf"), r.sent.single().files.map { it.fileName })
        }
    }

    // MARK: - The app closed on the way

    /** The phone knows of the run from before the first stamp until it has said what it came to, by names alone. */
    @Test fun aRunIsRememberedUntilItHasEnded() = runTest {
        val r = Rig(scope = this)
        val owner = UnfinishedExports.owner(session)
        val seen = mutableListOf<List<String>?>()
        r.sink.beforeTransaction = { _ -> seen += r.unfinished.names(owner) }
        r.cannotDraw = { seen += r.unfinished.names(owner); false }
        r.export()
        assertEquals("before each stamp, and while the PDFs are made", List(4) { listOf("Luke", "Ann") }, seen)
        assertEquals("said, so nothing is left", null, r.unfinished.names(owner))
        // Nothing to stamp: nothing to remember.
        r.export(ready())
        assertEquals(1, r.unfinished.started.size)
    }

    // MARK: - The email

    @Test fun anEmailNotConfirmedIsTriedOnceMoreWithTheSameRequestAndNeverCalledSent() = runTest {
        val r = Rig(scope = this)
        r.answers += listOf(MaterialEmailAnswer.Unconfirmed, MaterialEmailAnswer.Unconfirmed)
        val done = r.export() as ExportOutcome.Done
        assertFalse(done.allSent)
        assertEquals(2, r.sent.size)
        assertSame(r.sent[0], r.sent[1])
        assertEquals(list("""[{"run":"run 2026-11-16","sent":false,"count":2,"reason":"UNCONFIRMED"}]"""), summary()["emailRuns"])
        // Stamped all the same: the message says so, and Exported has the PDFs.
        assertEquals(2, done.stamped)
        assertFalse("only the email failed", done.stampFailed)
    }

    @Test fun theSecondTrySettlesItEitherWay() = runTest {
        suspend fun reason(vararg answers: MaterialEmailAnswer): Pair<String?, Int> {
            val r = Rig(scope = this)
            r.answers += answers
            r.export()
            return summary()["emailRuns"]!!.jsonArray[0].jsonObject["reason"].str() to r.sent.size
        }
        val sent = MaterialEmailAnswer.Sent(1, emptyList(), deduped = true)
        assertEquals(null to 2, reason(MaterialEmailAnswer.Unconfirmed, sent))
        assertEquals("UNCONFIRMED" to 2, reason(MaterialEmailAnswer.Unconfirmed, MaterialEmailAnswer.NoConnection))
        assertEquals("OFFLINE" to 2, reason(MaterialEmailAnswer.NoConnection, MaterialEmailAnswer.NoConnection))
        // An answer the rule stops at (1.190.0, point 13): it is on its way already.
        assertEquals("STILL" to 1, reason(MaterialEmailAnswer.StillSending))
        assertEquals("Broken" to 2, reason(MaterialEmailAnswer.Refused(500, "x"), MaterialEmailAnswer.Refused(502, "Broken")))
        assertEquals("Not allowed" to 1, reason(MaterialEmailAnswer.Refused(403, "Not allowed")))
        assertEquals("Too many" to 2, reason(MaterialEmailAnswer.Refused(429, "Too many"), MaterialEmailAnswer.Refused(429, "Too many")))
        // Accepted, but not for the one address it was meant for.
        assertEquals("UNCONFIRMED" to 1, reason(MaterialEmailAnswer.Sent(0, listOf("boss@example.test"), deduped = false)))
    }

    /** Rulebook 1.190.0 (point 13): "too many requests" is asked again once the time it named has passed, with the same request id. */
    @Test fun anEmailRefusedForTooManyRequestsGoesAfterTheWaitItNames() = runTest {
        val r = Rig(scope = this)
        r.answers += MaterialEmailAnswer.Refused(429, "Too many", retryAfter = "7")
        val export = async { r.export() }
        advanceTimeBy(6_999)
        assertEquals(1, r.sent.size)
        assertEquals(json("""{"status":429,"retryAfter":"7","sends":1,"nowMs":$now}"""), input("timesheetExportEmailRetry"))
        assertTrue((export.await() as ExportOutcome.Done).allSent)
        assertEquals(2, r.sent.size)
        assertSame(r.sent[0], r.sent[1])
        // No answer from the rule: nothing is tried again.
        val none = Rig(rules - "timesheetExportEmailRetry", this)
        none.answers += MaterialEmailAnswer.Unconfirmed
        assertFalse((none.export() as ExportOutcome.Done).allSent)
        assertEquals(1, none.sent.size)
    }

    @Test fun aPdfThatCannotBeDrawnIsNamedAndABackupThatFailsStopsNothing() = runTest {
        val r = Rig(scope = this)
        r.cannotDraw = { it["personName"].str() == "Luke" }
        r.store.fails = true
        val done = r.export() as ExportOutcome.Done
        assertFalse(done.allSent)
        assertEquals(list("""["Luke (NO PDF)"]"""), summary()["notSent"])
        assertEquals(list("""["Ann"]"""), summary()["backupSkipped"])
        assertEquals(listOf("Ann stamp-2026-11-16.pdf"), r.sent.single().files.map { it.fileName })
        assertNull(r.sent.single().data["downloadLinks"])
    }

    /** Storage never answers: every backup is said to be skipped after one wait, not one for each PDF, and the email goes on without its link. */
    @Test fun aBackupThatHangsNeverHoldsTheEmail() = runTest {
        val r = Rig(scope = this)
        val hold = CompletableDeferred<Unit>().also { r.store.hold = it }
        val export = async { r.export() }
        advanceTimeBy(45_000)
        val inTime = export.isCompleted
        hold.complete(Unit)
        assertTrue("ended although Storage had not answered", inTime)
        assertEquals(ExportOutcome.Done("exported 2", emptyList(), 2, allSent = true), export.await())
        assertEquals(list("""["Luke","Ann"]"""), summary()["backupSkipped"])
        assertEquals(2, r.sent.single().files.size)
        assertNull(r.sent.single().data["downloadLinks"])
        assertEquals("no PDF stays behind", emptyList<File>(), folder.listFiles().orEmpty().toList())
    }

    /** Several pay runs in one export: the run stands after the name where web puts it, never in the file's name. */
    @Test fun withSeveralPayRunsEachNameSaysWhich() = runTest {
        val r = Rig(scope = this)
        val later = luke.copy(documentId = "timesheet_luke_2", startDayKey = "2026-11-23", endDayKey = "2026-11-29")
        r.store(later.documentId)
        r.store(ann.documentId, "signed", "exportedAt" to "iso")
        r.cannotDraw = { it["startDayKey"].str() == "2026-11-23" }
        r.store.fails = true
        r.export(sheets = listOf(luke, later, ann))
        assertEquals(list("""["Ann (run 2026-11-16)"]"""), summary()["skipped"])
        assertEquals(list("""["Luke (run 2026-11-23) (NO PDF)"]"""), summary()["notSent"])
        assertEquals(list("""["Luke (run 2026-11-16)"]"""), summary()["backupSkipped"])
        assertEquals(listOf("Luke stamp-2026-11-16.pdf"), r.sent.single().files.map { it.fileName })
    }

    @Test fun tooManyFilesToAttachGoAsLinksAndTooLargeIsSaid() = runTest {
        val links = Rig(with("timesheetExportEmailData" to { a -> emailData(a[0].jsonObject, "linksOnly") }), this)
        assertTrue((links.export() as ExportOutcome.Done).allSent)
        assertEquals(emptyList<Any>(), links.sent.single().files)
        assertEquals(2, links.sent.single().data["downloadLinks"]!!.jsonArray.size)

        val large = Rig(with("timesheetExportEmailData" to { a -> emailData(a[0].jsonObject, "tooLarge") }), this)
        assertFalse((large.export() as ExportOutcome.Done).allSent)
        assertEquals(emptyList<Any>(), large.sent.toList())
        assertEquals("TOO LARGE", summary()["emailRuns"]!!.jsonArray[0].jsonObject["reason"].str())
    }

    @Test fun afterTheStampAMissingRuleIsSaidNeverHidden() = runTest {
        // The pay runs are asked for before the stamp too: here the second answer is the one that does not come.
        val groupsOnce = with("timesheetExportRunGroups" to { a ->
            if (asked.getValue("timesheetExportRunGroups").size > 1) JsonPrimitive("no list") else rules.getValue("timesheetExportRunGroups")(a)
        })
        for ((name, broken) in listOf("timesheetExportRunGroups" to groupsOnce) + listOf("timesheetDocumentLines", "timesheetExportEmailData").map { it to rules - it }) {
            asked.clear()
            val r = Rig(broken, this)
            val done = r.export() as ExportOutcome.Done
            assertEquals(name, 2, done.stamped)
            assertFalse(name, done.allSent)
            assertEquals(name, emptyList<Any>(), r.sent.toList())
            assertTrue(name, summary().toString().contains("RULES"))
        }
        val r = Rig(rules - "timesheetExportSummaryMessage", this)
        assertEquals(ExportOutcome.Done(null, emptyList(), 2, allSent = true), r.export())
    }

    // MARK: - Tax ids

    @Test fun taxIdsGoOnlyWhenAskedForAndAllowed() = runTest {
        fun Rig.tax() { listOf("luke", "ann").forEach { reader.docs["users/$it/private/tax"] = DocumentRead.Found(mapOf("utr" to "UTR-$it"), false) } }
        val asked = Rig(scope = this).apply { tax() }
        asked.export(taxIds = true)
        assertEquals(listOf("UTR-luke", "UTR-ann"), asked.drawn.map { it["utrNumber"].str() })
        val notAsked = Rig(scope = this).apply { tax() }
        notAsked.export(taxIds = false)
        assertEquals(listOf("", ""), notAsked.drawn.map { it["utrNumber"].str() })
        val notAllowed = Rig(with("canViewSensitiveProfile" to { _ -> JsonPrimitive(false) }), this).apply { tax() }
        notAllowed.export(taxIds = true)
        assertEquals(listOf("", ""), notAllowed.drawn.map { it["utrNumber"].str() })
    }

    /** As web: the PDF goes without them, and the summary is told whose (rulebook 1.190.0, point 11). */
    @Test fun taxIdsThatCannotBeReadAreLeftOffThePdf() = runTest {
        val r = Rig(scope = this)
        r.reader.docs["users/luke/private/tax"] = DocumentRead.Failed(IllegalStateException("x"))
        r.reader.docs["users/ann/private/tax"] = DocumentRead.Found(mapOf("utr" to "1"), fromCache = false)
        assertEquals(ExportOutcome.Done("exported 2", emptyList(), 2, allSent = true), r.export(taxIds = true))
        assertEquals(listOf("", "1"), r.drawn.map { it["utrNumber"].str() })
        assertEquals(list("""["Luke"]"""), summary()["taxNumbersUnread"])
    }

    // MARK: - One at a time

    @Test fun aSecondPressWhileOneRunsDoesNothing() = runTest {
        val r = Rig(scope = this)
        r.sink.holdTransactions = true
        val first = async { r.export(sheets = listOf(luke)) }
        runCurrent()
        assertEquals(ExportOutcome.AlreadyRunning, r.export(sheets = listOf(luke)))
        r.sink.holdTransactions = false
        r.sink.heldTransaction!!.invoke()
        assertEquals(1, (first.await() as ExportOutcome.Done).stamped)
        assertEquals(1, r.sent.size)
    }

    // MARK: - Download PDF

    /** Whether each read asked for the person's bookings and rates. */
    private val labourAsked = mutableListOf<Boolean>()
    private suspend fun Rig.download(confirmed: Boolean = false, inputs: ExportInputs = both) =
        exporter.download(session, luke, false, confirmed, { _, labour -> labourAsked += labour; inputs }, words)

    @Test fun anExportedSheetIsDrawnFromItsStoredSignedCopy() = runTest {
        val r = Rig(scope = this)
        r.store(luke.documentId, "signed", "exportedAt" to "iso", "weeklyReportOverride" to mapOf("kept" to true))
        val file = r.download() as ExportDownload.Ready
        assertEquals("Luke stamp-2026-11-16.pdf", file.fileName)
        assertArrayEquals("PDF Luke".toByteArray(), file.bytes)
        assertEquals(json("""{"signed":{"kept":true},"live":[]}"""), r.drawn.single()["lines"]!!.jsonArray[0])
        assertEquals("a signed copy needs no bookings", listOf(false), labourAsked)
        // Never priced, stamped or sent again.
        assertFalse("timesheetPayrollLines" in r.engine.calls)
        r.nothingHappened()
    }

    /** A Download without the tax numbers that were asked for says so (point 11). */
    @Test fun aDownloadWithoutItsTaxNumbersSaysSo() = runTest {
        val r = Rig(scope = this)
        r.store(luke.documentId, "signed", "exportedAt" to "iso", "weeklyReportOverride" to mapOf("kept" to true))
        suspend fun note(taxIds: Boolean) = (r.exporter.download(session, luke, taxIds, false, { _, _ -> both }, words) as ExportDownload.Ready).note
        r.reader.docs["users/luke/private/tax"] = DocumentRead.Failed(IllegalStateException("x"))
        assertEquals("no tax numbers: Luke", note(taxIds = true))
        assertNull("not asked for", note(taxIds = false))
        r.reader.docs["users/luke/private/tax"] = DocumentRead.Found(mapOf("utr" to "1"), fromCache = false)
        assertNull("read", note(taxIds = true))
    }

    @Test fun anOldExportAsksFirstThenSaysItWasRebuilt() = runTest {
        val r = Rig(scope = this)
        r.store(luke.documentId, "signed", "exportedAt" to "iso")
        assertEquals(ExportDownload.ConfirmRebuild("REBUILD?"), r.download())
        assertEquals(emptyList<Any>(), r.drawn.toList())
        // The days that count come from their private pay type, not the bare users row.
        val paye = ready(person("luke", "Luke") { it.copy(payProfile = json("""{"subjectId":"luke","fields":{"employmentType":"paye"}}""")) })
        assertTrue(r.download(confirmed = true, inputs = paye) is ExportDownload.Ready)
        assertEquals(JsonPrimitive("paye"), asked.getValue("timesheetDaysForPerson").last()[0].jsonObject["employmentType"])
        assertEquals(listOf(true, true), labourAsked)
        assertEquals(list("""["Signed by both","Rebuilt on 24 Dec 2026, 10:00"]"""), r.drawn.single()["notes"])
        assertEquals(list("""[{"id":"live-luke"}]"""), r.drawn.single()["lines"]!!.jsonArray[0].jsonObject["live"])
        // Its person has left: there is nothing to rebuild it from.
        assertEquals(ExportDownload.Stopped("GONE"), r.download(inputs = ready()))
        r.nothingHappened()
    }

    @Test fun aDownloadWithoutItsInputsSaysWhy() = runTest {
        val r = Rig(scope = this)
        r.store(luke.documentId, "signed", "exportedAt" to "iso", "weeklyReportOverride" to mapOf("kept" to true))
        assertEquals(ExportDownload.Stopped("no pay read for Luke"), r.download(inputs = ready(person("luke", "Luke", pay = ExportPayStatus.FAILED))))
        assertEquals(ExportDownload.Stopped("no pay for Luke"), r.download(inputs = ready(person("luke", "Luke", pay = ExportPayStatus.LOADING))))
        assertEquals(ExportDownload.RulesUnavailable, r.download(inputs = ExportInputs.RulesUnavailable))
        r.cannotDraw = { true }
        assertEquals(ExportDownload.Stopped("Luke not built"), r.download())
        r.reader.docs.clear()
        assertEquals(ExportDownload.Stopped("READ"), r.download())
        assertEquals(emptyList<Any>(), r.drawn.toList())
    }

    @Test fun aRevisionIsReadWithItsOriginalAndTheVersionBeforeIt() = runTest {
        val r = Rig(scope = this)
        val id = "timesheet_luke_1_rev2"
        r.store(id, "signed", "exportedAt" to "iso", "weeklyReportOverride" to mapOf("kept" to true))
        r.store("timesheet_luke_1_rev1")
        assertTrue(r.exporter.download(session, luke.copy(documentId = id), false, false, { _, _ -> both }, words) is ExportDownload.Ready)
        assertEquals(listOf("timesheet_luke_1", "timesheet_luke_1_rev1", id), asked.getValue("timesheetVersionsForPeriod").last()[0].jsonArray.map { it.jsonObject["documentId"].str() })
        r.reader.docs.remove("organizations/org1/settings/timesheet_luke_1_rev1")
        assertEquals(ExportDownload.Stopped("READ"), r.exporter.download(session, luke.copy(documentId = id), false, false, { _, _ -> both }, words))
    }

    // MARK: - The call

    @Test fun theCallIsWhatTheFunctionReads() {
        val body = TimesheetExportEmailPayload.body(TimesheetExportEmail(
            "org1", "boss", "boss@example.test", json("""{"weekTitle":"w","paymentRunStamp":"p","timesheetCount":1}"""),
            listOf(TimesheetEmailFile("Luke.pdf", ByteArray(60) { it.toByte() })), "request-1",
        ))
        assertEquals("timesheet_export", body["template"].str())
        assertEquals("org1", body["orgId"].str())
        assertEquals(list("""["boss@example.test"]"""), body["to"])
        assertEquals("request-1", body["requestId"].str())
        val file = body["attachments"]!!.jsonArray.single().jsonObject
        assertEquals("Luke.pdf", file["filename"].str())
        // Strict base64: no line breaks in 60 bytes.
        assertTrue(file["content"].str()!!.matches(Regex("[A-Za-z0-9+/]{80}")))
        assertNull(TimesheetExportEmailPayload.data(json("""{"weekTitle":"w"}""")))
    }
}
