package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.rulebook.parseTimesheetEntries
import us.projectplanner.android.rulebook.payeClaimEvidencePath
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetDocumentId
import us.projectplanner.android.rulebook.timesheetEntryReviewWriteFields

/**
 * Price work, expenses and late extras on your own timesheet, against **web's real security rules** on the Firebase emulator:
 * the app's own [OwnTimesheetEntriesSaver] and the real rulebook. Evidence is a stored row here, so Storage is not needed.
 *
 * Skipped (not failed) when the emulators are not running; run it as [OwnTimesheetSignRulesEmulatorTest] says.
 */
@RunWith(AndroidJUnit4::class)
class OwnTimesheetEntriesRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        /** An operative, who signs for a line manager to counter-sign. */
        private lateinit var sam: WriterRulesRig.Person
        /** An admin who signs for themselves (`timesheetSelfSign`: without it the rules refuse to take their signed copy off). */
        private lateinit var ada: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("ownentries")
                r.organisation()
                // As an operative meets it once the owner has switched everything on (web `firestore.rules` `enforcedReadsOn`,
                // `privatePayOn`, `operativeOwnLeaveOn`), for this class's organisation only.
                r.seed("platformConfig", "app", rigObj(
                    "enforcedReadsOrganizationIds" to listOf(r.org), "privatePayOrganizationIds" to listOf(r.org), "operativeOwnLeaveOrganizationIds" to listOf(r.org),
                ))
                sam = r.person("sam", "operative")
                ada = r.person("ada", "admin", extra = rigObj("timesheetSelfSign" to true))
                rig = r
            }
        }
    }

    private val engine get() = TestEngine.engine

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private class Files : ObjectStore {
        val deletes = mutableListOf<String>()
        override suspend fun put(path: String, file: File, contentType: String) = error("no upload here")
        override suspend fun delete(path: String) { deletes += path }
    }

    private val files = Files()
    private val at = rigObj("__seconds" to System.currentTimeMillis() / 1000)
    private val priceWork = OwnEntryRef("priceWork", "11111111-1111-4111-8111-111111111111")
    private val expense = OwnEntryRef("expense", "22222222-2222-4222-8222-222222222222")
    private val late = OwnEntryRef("expense", "33333333-3333-4333-8333-333333333333", late = true)

    private fun path(id: String) = "organizations/${rig().org}/settings/$id"
    private suspend fun fields(who: WriterRulesRig.Person, id: String): Map<String, Any?> = who.db.document(path(id)).get().await().data!!
    private suspend fun seed(id: String, fields: Map<String, JsonElement>) = rig().seed("organizations/${rig().org}/settings", id, JsonObject(fields))
    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.rows(field: String) = (this[field] as? List<Map<String, Any?>>).orEmpty()

    private suspend fun request(who: WriterRulesRig.Person, start: String, end: String, selfSigned: Boolean = false, warned: Boolean = false) =
        OwnEntriesRequest(engine.timesheetDocumentId(who.uid, start, WriterRulesRig.ZONE)!!, who.uid, listOf(who.uid), start, end, selfSigned, warned)

    private suspend fun evidence(who: WriterRulesRig.Person) = rigObj(
        "path" to engine.payeClaimEvidencePath(rig().org, who.uid, System.currentTimeMillis(), "jpg")!!.value!!, "name" to "Receipt", "kind" to "photo", "contentType" to "image/jpeg",
    )

    private suspend fun <T> saver(who: WriterRulesRig.Person, use: suspend (OwnTimesheetEntriesSaver) -> T): T {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val saver = OwnTimesheetEntriesSaver(engine, rig().writer(who.db), StorageUploader(engine, files), OfflineGate(engine), MutableStateFlow(true), scope)
        return use(saver).also { scope.coroutineContext.job.children.toList().joinAll() }
    }

    private suspend fun save(
        who: WriterRulesRig.Person, request: OwnEntriesRequest, entry: OwnEntryRef, input: OwnEntryInput, isNew: Boolean = true, evidence: List<JsonObject> = emptyList(),
    ) = saver(who) { it.save(rig().session(who), request, entry, isNew, input, evidence, emptyList()) }

    private suspend fun delete(who: WriterRulesRig.Person, request: OwnEntriesRequest, entry: OwnEntryRef) = saver(who) { it.delete(rig().session(who), request, entry) }

    private val skirting = OwnEntryInput("Skirting", "Plot 4", "J-1", "120.50", "2026-12-02", endDateKey = "2026-12-03", agreedManagerName = "Pat Tester")
    private val parking = OwnEntryInput("Parking", "", "", "12", "2026-12-04")

    @Test fun priceWorkAndAnExpenseAreAddedChangedAndDeleted() = runBlocking<Unit> {
        rig()
        val sheet = request(sam, "2026-12-01", "2026-12-15")
        // Nothing is stored for the pay run yet: the first entry makes the sheet.
        assertEquals(OwnEntryOutcome.Saved(), save(sam, sheet, priceWork, skirting))
        val first = fields(sam, sheet.documentId)
        assertEquals(listOf(sam.uid, "2026-12-01", "2026-12-15", sam.uid, "android"), listOf("userId", "weekStartKey", "weekEndKey", "updatedBy", "updatedFrom").map(first::get))
        val row = first.rows("priceWorkEntries").single()
        assertEquals(listOf("Skirting", "J-1", "Pat Tester", 120.5), listOf(row["title"], row["jobNumber"], row["agreedManagerName"], (row["amount"] as Number).toDouble()))
        assertTrue("times, not numbers", row["startDate"] is Timestamp && row["endDate"] is Timestamp)

        val receipt = evidence(sam)
        assertEquals(OwnEntryOutcome.Saved(), save(sam, sheet, expense, parking, evidence = listOf(receipt)))
        assertEquals(OwnEntryOutcome.Saved(), save(sam, sheet, priceWork, skirting.copy(amount = "130", endDateKey = null), isNew = false))
        val changed = fields(sam, sheet.documentId)
        assertEquals(130.0, (changed.rows("priceWorkEntries").single()["amount"] as Number).toDouble(), 0.0)
        assertEquals("Parking", changed.rows("expenseEntries").single()["title"])

        assertEquals(OwnEntryOutcome.Saved(), delete(sam, sheet, expense))
        assertTrue(fields(sam, sheet.documentId).rows("expenseEntries").isEmpty())
        assertEquals(1, fields(sam, sheet.documentId).rows("priceWorkEntries").size)
    }

    /** Signed, and not by the line manager yet: the signature goes with the change, and a page that had not asked says so. */
    @Test fun aChangeAfterSigningTakesTheSignatureOff() = runBlocking<Unit> {
        rig()
        val sheet = request(sam, "2026-11-16", "2026-11-30")
        seed(sheet.documentId, rigObj(
            "userId" to sam.uid, "weekStartKey" to "2026-11-16", "weekEndKey" to "2026-11-30", "operativeSignedAt" to at, "operativeSignedByName" to "Sam Tester",
            "operativeSignatureImageBase64" to "bmV3", "expenseEntries" to emptyList<Any>(), "priceWorkEntries" to emptyList<Any>(),
        ))
        val outcome = save(sam, sheet, priceWork, skirting.copy(dateKey = "2026-11-17", endDateKey = null))
        assertTrue("$outcome", (outcome as OwnEntryOutcome.Saved).message != null)
        val saved = fields(sam, sheet.documentId)
        assertNull(saved["operativeSignedAt"])
        assertEquals(1, saved.rows("priceWorkEntries").size)
    }

    /**
     * 1.167.0 (T10): the line manager declined it, the person changed it, and it stays at £0 until it is reviewed again: that
     * is what is stored, whether the sheet keeps its reviews in a list or, as older ones, inside the entry.
     */
    @Test fun aDeclinedExpenseChangedByItsOwnerStaysAtNothing() = runBlocking<Unit> {
        rig()
        for ((start, end, listed) in listOf(Triple("2026-08-01", "2026-08-15", false), Triple("2026-08-16", "2026-08-31", true))) {
            val sheet = request(sam, start, end)
            val input = parking.copy(dateKey = start)
            assertEquals(OwnEntryOutcome.Saved(), save(sam, sheet, expense, input, evidence = listOf(evidence(sam))))
            val added = rig().stored(sam.db, path(sheet.documentId))!!
            suspend fun read() = (engine.parseTimesheetEntries(sheet.documentId, rig().stored(sam.db, path(sheet.documentId))!!, WriterRulesRig.ZONE, rig().org)!!["expenseEntries"] as JsonArray).single().jsonObject
            suspend fun decided() = read().let { it.text("managerDecision") to (it["managerRevisedAmount"] as? JsonPrimitive)?.doubleOrNull }
            val declined = rigObj("managerDecision" to "declined", "managerRevisedAmount" to null)
            val reviews = engine.timesheetEntryReviewWriteFields(
                added, JsonObject(emptyMap()), listOf(JsonObject(read() + declined)), "pat", System.currentTimeMillis(), exported = false, sheetDocId = sheet.documentId,
            )!!
            val row = JsonObject((added["expenseEntries"] as JsonArray).single().jsonObject + declined)
            val list = rigObj("extraEntryReviews" to reviews.mapKeys { it.key.removePrefix("extraEntryReviews.") })
            seed(sheet.documentId, added + ("expenseEntries" to JsonArray(listOf(row))) + if (listed) list else emptyMap())
            assertEquals("declined", decided().first)

            assertEquals(OwnEntryOutcome.Saved(), save(sam, sheet, expense, input.copy(title = "Parking, two days", amount = "24"), isNew = false, evidence = listOf(evidence(sam))))
            val shown = fields(sam, sheet.documentId).rows("expenseEntries").single()
            assertEquals("listed $listed", listOf("Parking, two days", "pending", 0.0), listOf(shown["title"], shown["managerDecision"], (shown["managerRevisedAmount"] as Number).toDouble()))
            assertEquals("listed $listed", "pending" to 0.0, decided())
        }
    }

    private suspend fun note(who: WriterRulesRig.Person, request: OwnEntriesRequest, text: String, vararg known: String) =
        saver(who) { it.saveNote(rig().session(who), request, text, known.toSet()) }

    /** #642: the note alone changes, before and after signing, and the signature stays; none is taken once the sheet is exported. */
    @Test fun theNoteToTheLineManagerIsSavedAndLeavesTheSignatureAlone() = runBlocking<Unit> {
        rig()
        val sheet = request(sam, "2026-07-01", "2026-07-15")
        assertEquals("the first thing stored for the pay run", OwnNoteOutcome.Saved, note(sam, sheet, "Late on Monday", ""))
        assertEquals("Late on Monday" to sam.uid, fields(sam, sheet.documentId).let { it["managerNote"] to it["userId"] })
        val signed = rigObj(
            "userId" to sam.uid, "weekStartKey" to "2026-07-01", "weekEndKey" to "2026-07-15", "operativeSignedAt" to at, "operativeSignedByName" to "Sam Tester",
            "operativeSignatureImageBase64" to "bmV3", "expenseEntries" to emptyList<Any>(), "priceWorkEntries" to emptyList<Any>(), "managerNote" to "Late on Monday",
        )
        seed(sheet.documentId, signed)
        val before = fields(sam, sheet.documentId)
        assertEquals(OwnNoteOutcome.Saved, note(sam, sheet, "Late on Monday and Tuesday", "Late on Monday"))
        val saved = fields(sam, sheet.documentId)
        assertEquals("Late on Monday and Tuesday", saved["managerNote"])
        for (field in signed.keys - "managerNote") assertEquals(field, before[field], saved[field])
        assertEquals("another device's note", OwnNoteOutcome.ChangedElsewhere("Late on Monday and Tuesday"), note(sam, sheet, "Mine", "Late on Monday"))

        seed(sheet.documentId, JsonObject(signed + ("exportedAt" to at)))
        assertEquals(OwnNoteOutcome.NotSaved(OwnEntryOutcome.Refused(engine.textConstant("TIMESHEET_EXPORTED_EXTRAS_MESSAGE"))), note(sam, sheet, "Mine", "Late on Monday"))
    }

    /** The same on a sheet kept under a second login of theirs on the same email. */
    @Test fun theNoteIsSavedOnAnOlderLoginsSheet() = runBlocking<Unit> {
        rig()
        val old = "oldnote-${sam.uid}"
        rig().seed("users", old, sam.document)
        rig().seed("users", sam.uid, JsonObject(sam.document + rigObj("sameEmailUserIds" to listOf(old))))
        val sheet = olderSheet(old)
        assertEquals(OwnNoteOutcome.Saved, note(sam, sheet, "Late on Monday", ""))
        assertEquals(listOf("Late on Monday", old, sam.uid), fields(sam, sheet.documentId).let { listOf(it["managerNote"], it["userId"], it["updatedBy"]) })
    }

    /** A sheet for 1 to 15 September kept under [old], a login [sam] had before. */
    private suspend fun olderSheet(old: String): OwnEntriesRequest {
        val id = engine.timesheetDocumentId(old, "2026-09-01", WriterRulesRig.ZONE)!!
        seed(id, rigObj("userId" to old, "weekStartKey" to "2026-09-01", "weekEndKey" to "2026-09-15"))
        return request(sam, "2026-09-01", "2026-09-15").copy(documentId = id, ownerUserIds = listOf(sam.uid, old))
    }

    /** Known issue #575: a sheet kept under the person's second login on the same email is theirs, and stays that login's sheet. */
    @Test fun aSheetUnderAnOlderLoginTakesEntriesToo() = runBlocking<Unit> {
        rig()
        val old = "old-${sam.uid}"
        rig().seed("users", old, sam.document)
        rig().seed("users", sam.uid, JsonObject(sam.document + rigObj("sameEmailUserIds" to listOf(old))))
        val sheet = olderSheet(old)
        assertEquals(OwnEntryOutcome.Saved(), save(sam, sheet, priceWork, skirting.copy(dateKey = "2026-09-02", endDateKey = null)))
        val saved = fields(sam, sheet.documentId)
        assertEquals(listOf(old, sam.uid), listOf(saved["userId"], saved["updatedBy"]))
        assertEquals("Skirting", saved.rows("priceWorkEntries").single()["title"])
    }

    /**
     * Known issue #760 (P750): with private pay on, the rules let nobody but an admin read a sheet whose login no longer has
     * a `users` document. The save says it failed, never that it was saved. When web lets the person read it, this
     * test fails: change it then to expect [OwnEntryOutcome.Saved].
     */
    @Test fun aSheetUnderALoginThatIsGoneIsNotSaidToBeSaved() = runBlocking<Unit> {
        rig()
        val gone = "gone-${sam.uid}"
        rig().seed("users", sam.uid, JsonObject(sam.document + rigObj("formerUserIds" to listOf(gone))))
        val sheet = olderSheet(gone)
        val outcome = save(sam, sheet, priceWork, skirting.copy(dateKey = "2026-09-02", endDateKey = null))
        assertTrue("$outcome", outcome is OwnEntryOutcome.Failed)
        assertNull(rig().stored(ada.db, path(sheet.documentId))!!["priceWorkEntries"])
    }

    /** The line manager signed: the signed entries are closed, a late extra is written on its own, and none after the export. */
    @Test fun afterTheLineManagerSignedOnlyLateExtrasAreWritten() = runBlocking<Unit> {
        rig()
        val sheet = request(sam, "2026-10-16", "2026-10-31")
        val signed = rigObj(
            "userId" to sam.uid, "weekStartKey" to "2026-10-16", "weekEndKey" to "2026-10-31", "operativeSignedAt" to at, "operativeSignedByName" to "Sam Tester",
            "managerSignedAt" to at, "managerSignedByName" to "Pat Tester", "managerSignedByUserId" to "pat", "approvedAt" to at,
            "expenseEntries" to emptyList<Any>(), "priceWorkEntries" to emptyList<Any>(), "weeklyReportOverride" to rigObj("approvedAt" to at, "lines" to emptyList<Any>()),
        )
        seed(sheet.documentId, signed)
        val before = fields(sam, sheet.documentId)
        assertTrue(save(sam, sheet, priceWork, skirting.copy(dateKey = "2026-10-19", endDateKey = null)) is OwnEntryOutcome.Refused)

        val fares = parking.copy(title = "Fares", dateKey = "2026-10-20")
        assertEquals(OwnEntryOutcome.Saved(), save(sam, sheet, late, fares, evidence = listOf(evidence(sam))))
        val saved = fields(sam, sheet.documentId)
        assertEquals(listOf("Fares", "expense"), saved.rows("lateExtras").single().let { listOf(it["title"], it["kind"]) })
        for (field in signed.keys) assertEquals(field, before[field], saved[field])
        assertEquals(OwnEntryOutcome.Saved(), save(sam, sheet, late, fares.copy(amount = "14"), isNew = false, evidence = listOf(evidence(sam))))
        assertEquals(14.0, (fields(sam, sheet.documentId).rows("lateExtras").single()["amount"] as Number).toDouble(), 0.0)
        assertEquals(OwnEntryOutcome.Saved(), delete(sam, sheet, late))
        assertTrue(fields(sam, sheet.documentId).rows("lateExtras").isEmpty())

        seed(sheet.documentId, JsonObject(signed + ("exportedAt" to at)))
        assertTrue(save(sam, sheet, late, fares, evidence = listOf(evidence(sam))) is OwnEntryOutcome.Refused)
    }

    /** Someone who signs for themselves adds to their signed sheet: signature and signed copy go, and they sign again. */
    @Test fun aSelfSignedSheetIsOpenAgainAfterAChange() = runBlocking<Unit> {
        rig()
        val sheet = request(ada, "2026-12-01", "2026-12-15", selfSigned = true, warned = true)
        seed(sheet.documentId, rigObj(
            "userId" to ada.uid, "weekStartKey" to "2026-12-01", "weekEndKey" to "2026-12-15", "operativeSignedAt" to at, "operativeSignedByName" to "Ada Tester",
            "operativeSignatureImageBase64" to "bmV3", "expenseEntries" to emptyList<Any>(), "priceWorkEntries" to emptyList<Any>(),
            "weeklyReportOverride" to rigObj("approvedAt" to at, "approvedByName" to "Ada Tester", "selfSigned" to true, "lines" to emptyList<Any>()),
        ))
        assertEquals(OwnEntryOutcome.Saved(), save(ada, sheet, priceWork, skirting))
        val saved = fields(ada, sheet.documentId)
        assertNull(saved["operativeSignedAt"])
        assertNull(saved["weeklyReportOverride"])
        assertEquals("Skirting", saved.rows("priceWorkEntries").single()["title"])
    }
}
