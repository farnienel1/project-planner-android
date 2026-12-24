package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriteSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.parseUsers
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.timesheetDocumentId
import java.io.File
import java.time.Instant

/**
 * Email and export, whole, against **web's real security rules** on the Firebase emulator (owner answer Q7: web's
 * `firestore.rules` read in place, never copied): the app's own [TimesheetExporter] and [OwnTimesheetSaver] and the real
 * rulebook. The stamp is the only document an export writes: it makes no revision, sends no notice and its email is a call,
 * not a document. The email, the PDF drawing and Storage are fakes: nothing reaches a real service.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.TimesheetExportRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class TimesheetExportRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var sam: WriterRulesRig.Person

        /** Sam's line manager. */
        private lateinit var pat: WriterRulesRig.Person

        /** Another manager, not Sam's. */
        private lateinit var lee: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("export")
                r.organisation()
                pat = r.person("pat", "manager")
                lee = r.person("lee", "manager")
                sam = r.person("sam", "operative")
                rig = r
            }
        }
    }

    private val engine get() = TestEngine.engine

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    /** What a run handed to the fakes. */
    private class Sent {
        val emails = mutableListOf<TimesheetExportEmail>()
        val pages = mutableListOf<JsonObject>()
        val backups = mutableListOf<String>()
    }

    private val words = TimesheetExportWords(
        rules = "RULES", readFailed = "READ", notSignedOff = "NOT SIGNED", payUnknown = "PAY", payUnread = { it }, unconfirmed = "IN DOUBT", exportedAlready = "EXPORTED", stampFailed = { n, why -> "$n not stamped: $why" }, pdfFailed = "NO PDF",
        downloadFailed = { it }, emailUnconfirmed = "UNCONFIRMED", emailStillSending = "STILL", emailNoConnection = "OFFLINE", emailNotSignedIn = "SIGN IN",
        emailNotConfigured = "NOT SET UP", personGone = "GONE",
    )

    private suspend fun samUser(): JsonObject {
        val document = JsonObject(sam.document + mapOf(
            "employmentType" to JsonPrimitive("self_employed"), "payBasis" to JsonPrimitive("day"), "dayRate" to JsonPrimitive(255),
            "assignedManagerUserId" to JsonPrimitive(pat.uid), "assignedManagerUserIds" to JsonArray(listOf(JsonPrimitive(pat.uid))),
        ))
        rig().seed("users", sam.uid, document)
        return engine.parseUserDocument(sam.uid, document, null, WriterRulesRig.ZONE)!!
    }

    private suspend fun inputs(person: JsonObject, day: String) = OwnLabourInputs(
        person = person, payProfile = null, aliasUserIds = listOf(sam.uid),
        roster = engine.parseUsers(rig().people.map { StoredDocument(it.uid, it.document) }, null, WriterRulesRig.ZONE)!!,
        bookings = listOf(rigObj(
            "id" to "b-$day", "operativeId" to sam.uid, "projectId" to "p1", "dateMs" to Instant.parse("${day}T00:00:00Z").toEpochMilli(),
            "timeSlot" to "FULL DAY", "workStartTime" to null, "workEndTime" to null, "status" to "Confirmed",
        )),
        managerSiteBookings = emptyList(), operatives = emptyList(), jobs = listOf(rigObj("id" to "p1", "jobNumber" to "J-1", "siteName" to "Station Rd")),
        payRateHistory = emptyList(), organization = JsonObject(emptyMap()), bookingsLoaded = true, bookingsFailed = false, bookingsFromServer = true,
        payProfileLoaded = true, rateHistoryLoaded = true,
    )

    private object NoNotices : TimesheetSubmittedNotices {
        override fun submitted(session: Session, sheet: SubmittedTimesheet) = Unit
    }

    private fun path(id: String) = "organizations/${rig().org}/settings/$id"
    private suspend fun fields(who: WriterRulesRig.Person, id: String): Map<String, Any?> = who.db.document(path(id)).get().await().data!!

    /**
     * Sam signs their own sheet as the app does; Pat's counter-signature is seeded (the app's own is not built yet), with the
     * signed copy it leaves. Answers the row to export and the inputs it was signed with.
     */
    private suspend fun signedOff(start: String, end: String, day: String): Pair<ExportSheet, OwnLabourInputs> {
        val person = samUser()
        val inputs = inputs(person, day)
        val id = engine.timesheetDocumentId(sam.uid, start, WriterRulesRig.ZONE)!!
        val saver = OwnTimesheetSaver(engine, rig().writer(sam.db), OfflineGate(engine), MutableStateFlow(true), CoroutineScope(Dispatchers.Default), NoNotices)
        val request = OwnSignRequest(id, sam.uid, listOf(sam.uid), start, end, inputs)
        assertEquals(SignOutcome.Signed, saver.sign(rig().session(sam), request, engine.shownNow(sam.db, path(id), request), "bmV3"))
        val at = JsonObject(mapOf("__seconds" to JsonPrimitive(System.currentTimeMillis() / 1000)))
        val copy = JsonObject(mapOf(
            "approvedAt" to at, "approvedByName" to JsonPrimitive("Pat Tester"),
            "lines" to JsonArray(listOf(rigObj("id" to "op-b-$day-normal", "amount" to 255))),
        ))
        rig().seed("organizations/${rig().org}/settings", id, JsonObject(asSeed(rig().stored(sam.db, path(id))!!) + mapOf(
            "managerSignedAt" to at, "approvedAt" to at, "managerSignedByName" to JsonPrimitive("Pat Tester"), "managerSignedByUserId" to JsonPrimitive(pat.uid),
            "managerSignatureImageBase64" to JsonPrimitive("cGF0"), "weeklyReportOverride" to copy,
        )))
        return ExportSheet(id, sam.uid, "Sam Tester", start, end) to inputs
    }

    /** The first commit is saved and its answer is lost: Firestore runs the transaction again ([runsAgain]), or gives up. */
    private class LostReply(private val sink: WriteSink, private val runsAgain: Boolean, private val lost: () -> Unit) : WriteSink by sink {
        private var losing = true
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = sink.runTransaction(body) { first ->
            when {
                first != null || !losing -> onComplete(first)
                else -> {
                    losing = false
                    lost()
                    if (runsAgain) sink.runTransaction(body, onComplete)
                    else onComplete(FirebaseFirestoreException("the answer was lost", FirebaseFirestoreException.Code.UNAVAILABLE))
                }
            }
        }
    }

    /** The server's documents, unless [refuses]. */
    private class Reader(private val real: DocumentReader) : DocumentReader {
        @Volatile var refuses = false
        override suspend fun serverThenCache(path: String) = if (refuses) DocumentRead.Failed(IllegalStateException("no answer")) else real.serverThenCache(path)
        override suspend fun serverOnly(path: String) = if (refuses) DocumentRead.Failed(IllegalStateException("no answer")) else real.serverOnly(path)
    }

    private fun exporter(who: WriterRulesRig.Person, sent: Sent, reader: DocumentReader = FirestoreDocumentReader(who.db), through: (WriteSink) -> WriteSink = { it }): TimesheetExporter {
        val store = object : ObjectStore {
            override suspend fun put(path: String, file: File, contentType: String) { sent.backups += path }
            override suspend fun delete(path: String) = Unit
        }
        return TimesheetExporter(
            engine, FirestoreWriter(engine, through(FirestoreWriteSink(who.db)), PendingWrites()), OfflineGate(engine), MutableStateFlow(true), reader, StorageUploader(engine, store),
            links = { "https://firebasestorage.googleapis.com/v0/b/demo/o/x" },
            email = { sent.emails += it; MaterialEmailAnswer.Sent(1, emptyList(), deduped = false) },
            pdf = { sent.pages += it; "%PDF-1.4\n%fake\n".toByteArray() },
            folder = { File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "export-rules-test") },
            unfinished = object : UnfinishedExports {
                override fun start(owner: String, names: List<String>) = Unit
                override fun end(owner: String) = Unit
                override fun names(owner: String): List<String>? = null
                override fun clear() = Unit
            },
        )
    }

    private suspend fun export(who: WriterRulesRig.Person, sheet: ExportSheet, inputs: OwnLabourInputs, sent: Sent, exporter: TimesheetExporter = exporter(who, sent)): ExportOutcome {
        val people = mapOf(sam.uid to ExportPerson(sam.uid, "Sam Tester", listOf(sam.uid), inputs, ExportPayStatus.READY))
        val role = engine.taskViewerRole(who.document)!!
        return exporter.export(rig().session(who), listOf(sheet), false, { _, _ -> ExportInputs.Ready(JsonObject(emptyMap()), "GBP", role, people) }, words)
    }

    @Test fun theLineManagersExportIsAcceptedOnceAndTouchesNothingElse() = runBlocking<Unit> {
        rig()
        val (sheet, inputs) = signedOff("2026-11-16", "2026-11-30", "2026-11-17")
        val before = fields(pat, sheet.documentId)
        val sent = Sent()
        val done = export(pat, sheet, inputs, sent) as ExportOutcome.Done
        assertEquals("${done.message} ${done.left}", 1, done.stamped)
        assertTrue(done.allSent)

        val after = fields(pat, sheet.documentId)
        assertTrue("a time, not a number", after["exportedAt"] is Timestamp && after["updatedAt"] is Timestamp)
        assertEquals(listOf(pat.uid, "android"), listOf(after["updatedBy"], after["updatedFrom"]))
        val copy = after["weeklyReportOverride"] as Map<*, *>
        assertTrue("the signed copy's own time stays a time", copy["approvedAt"] is Timestamp)
        assertEquals(255.0, ((copy["lines"] as List<*>).single() as Map<*, *>)["amount"].let { (it as Number).toDouble() }, 0.0)
        val changed = (before.keys + after.keys).filter { before[it] != after[it] }.toSet()
        assertTrue("$changed", (changed - setOf("exportedAt", "updatedAt", "updatedBy", "updatedFrom", "weeklyReportOverride")).isEmpty())

        // The email goes to the exporter's own address with the drawn PDF; the backup copy is named with their id.
        assertEquals(pat.email, sent.emails.single().to)
        assertEquals(1, sent.emails.single().files.size)
        assertTrue(sent.backups.single(), sent.backups.single().startsWith("organizations/${rig().org}/timesheetExports/${pat.uid}_"))
        assertEquals("£255.00", sent.pages.single().text("totalText"))

        // Exported once: the same press again writes nothing and emails nothing.
        val again = Sent()
        assertEquals(0, (export(pat, sheet, inputs, again) as ExportOutcome.Done).stamped)
        assertEquals(after, fields(pat, sheet.documentId))
        assertTrue(again.emails.isEmpty() && again.backups.isEmpty())
    }

    /**
     * The server keeps the stamp but its answer is lost. Whether Firestore runs the transaction again, the server is asked, or
     * only the next press gets an answer: the stored time is known for this export's own, to the millisecond, and the sheet is
     * sent once.
     */
    @Test fun aStampWhoseAnswerWasLostIsStillSentOnce() = runBlocking<Unit> {
        rig()
        val runs = listOf(Triple("2026-11-01", "2026-11-15", "2026-11-03"), Triple("2026-10-01", "2026-10-15", "2026-10-02"), Triple("2026-09-16", "2026-09-30", "2026-09-17"))
        for ((way, run) in listOf("run again", "server asked", "next press").zip(runs)) {
            val (sheet, inputs) = signedOff(run.first, run.second, run.third)
            val sent = Sent()
            val reader = Reader(FirestoreDocumentReader(pat.db))
            val exporter = exporter(pat, sent, reader) { sink -> LostReply(sink, runsAgain = way == "run again") { reader.refuses = way == "next press" } }
            var done = export(pat, sheet, inputs, sent, exporter) as ExportOutcome.Done
            val stamped = fields(pat, sheet.documentId)
            assertTrue(way, stamped["exportedAt"] is Timestamp)
            if (way == "next press") {
                assertEquals("$way: ${done.left}", "IN DOUBT (Sam Tester)", done.message)
                assertTrue(way, sent.emails.isEmpty())
                reader.refuses = false
                done = export(pat, sheet, inputs, sent, exporter) as ExportOutcome.Done
            }
            assertEquals("$way: ${done.message} ${done.left}", 1, done.stamped)
            assertTrue(way, done.allSent)
            assertEquals(way, 1, sent.emails.single().files.size)
            assertEquals("$way: stamped once", stamped, fields(pat, sheet.documentId))
            // And never again.
            assertEquals(way, 0, (export(pat, sheet, inputs, sent, exporter) as ExportOutcome.Done).stamped)
            assertEquals(way, 1, sent.emails.size)
        }
    }

    /** The rules let only the person's own line manager or an admin stamp the sheet: refused, said, and nothing goes out. */
    @Test fun someoneElsesManagerIsRefusedAndNothingIsSent() = runBlocking<Unit> {
        rig()
        val (sheet, inputs) = signedOff("2026-12-01", "2026-12-15", "2026-12-02")
        val before = fields(lee, sheet.documentId)
        val sent = Sent()
        val done = export(lee, sheet, inputs, sent) as ExportOutcome.Done
        assertEquals(0, done.stamped)
        assertFalse(done.allSent)
        assertTrue(done.message, done.message!!.contains("Sam Tester not stamped"))
        assertEquals(before, fields(lee, sheet.documentId))
        assertNull(fields(lee, sheet.documentId)["exportedAt"])
        assertTrue(sent.emails.isEmpty() && sent.backups.isEmpty() && sent.pages.isEmpty())
    }

    /** The bookings moved after both had signed: the rulebook holds the sheet back, in its own words. */
    @Test fun aSheetWhoseBookingsMovedIsHeldBack() = runBlocking<Unit> {
        rig()
        val (sheet, inputs) = signedOff("2026-10-16", "2026-10-31", "2026-10-20")
        val moved = JsonObject(inputs.bookings.single() + mapOf(
            "timeSlot" to JsonPrimitive("CUSTOM_HOURS"), "workStartTime" to JsonPrimitive("07:30"), "workEndTime" to JsonPrimitive("19:00"),
        ))
        val sent = Sent()
        val done = export(pat, sheet, inputs.copy(bookings = listOf(moved)), sent) as ExportOutcome.Done
        assertEquals(0, done.stamped)
        assertTrue("${done.left}", done.left.single().contains("(Sam Tester)"))
        assertNull(fields(pat, sheet.documentId)["exportedAt"])
        assertTrue(sent.emails.isEmpty())
    }

    /** [document] as the seed takes it: its stored times (`{ seconds, nanoseconds }`) as times again. */
    private fun asSeed(document: JsonObject): Map<String, JsonElement> = document.mapValues { (_, value) ->
        (value as? JsonObject)?.takeIf { it.keys == setOf("seconds", "nanoseconds") }?.let { JsonObject(mapOf("__seconds" to it.getValue("seconds"))) } ?: value
    }
}
