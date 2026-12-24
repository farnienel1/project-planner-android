package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.bookingIdsForAccount
import us.projectplanner.android.rulebook.documentInstantsMs
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.hasActiveLineManager
import us.projectplanner.android.rulebook.lineManagerSummary
import us.projectplanner.android.rulebook.signedTimesheetChangeDetails
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetBookingDocuments
import us.projectplanner.android.rulebook.timesheetEarlierVersionsEach
import us.projectplanner.android.rulebook.timesheetEntryFingerprintMap
import us.projectplanner.android.rulebook.timesheetLateExtraFingerprintMap
import us.projectplanner.android.rulebook.timesheetNextStep
import us.projectplanner.android.rulebook.timesheetRevisionLabel
import us.projectplanner.android.rulebook.timesheetSignedLiveLines

/** The cards at the top of Review Timesheet (iOS `reviewClaritySection`), as [OwnSheetCards] are the person's. */
data class ManagerCards(
    /** `timesheetNextStep` for the reviewer. */
    val status: OwnSheetStatus,
    /** `signedTimesheetChangeDetails` in the reviewer's words, while the sheet waits for them or a revision is due. */
    val changes: SheetChanges?,
    val earlierTitle: String,
    val earlier: List<EarlierVersion>,
)

/** The person whose sheet is reviewed, as `bookingIdsForAccount` and `leaveRecordsForAccount` take an account. */
internal fun reviewedAccount(request: ManagerSheetRequest): JsonObject = JsonObject(mapOf(
    "id" to JsonPrimitive(request.personId), "email" to (request.inputs.person["email"] ?: JsonNull),
    "formerIds" to (request.inputs.person["formerUserIds"] as? JsonArray ?: JsonArray(emptyList())), "aliasIds" to JsonArray(request.ownerUserIds.map(::JsonPrimitive)),
))

/** Works [ManagerCards] out with the rulebook. Null: no rulebook answer. */
internal class ManagerSheetCards(private val engine: RulebookEngine, private val timeZone: String, private val currency: String) {

    suspend fun build(
        request: ManagerSheetRequest, stored: JsonObject, loaded: JsonObject, payroll: List<JsonObject>, change: JsonElement,
        versions: ManagerSheetBuilder.Versions, context: SheetReviewContext, personName: String,
    ): ManagerCards? {
        val details = details(request, loaded, payroll) ?: return null
        val changes = sheetChangesOf(details) ?: return null
        val step = nextStep(request, stored, change, versions.due, details, context, personName) ?: return null
        val waiting = versions.due.flag("due") == true || (change as? JsonObject)?.text("waitingFor") == "lineManager"
        return ManagerCards(
            status = OwnSheetStatus(step.text("text") ?: return null, step.text("tone") ?: return null),
            changes = changes.takeIf { waiting && it.rows.isNotEmpty() },
            earlierTitle = engine.textConstant("TIMESHEET_EARLIER_VERSIONS_LABEL") ?: return null,
            earlier = earlier(versions.upTo(request.documentId)) ?: return null,
        )
    }

    private suspend fun details(request: ManagerSheetRequest, loaded: JsonObject, payroll: List<JsonObject>): JsonObject? {
        val inputs = request.inputs
        fun rows(field: String) = (loaded[field] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val entries = engine.timesheetEntryFingerprintMap(rows("priceWorkEntries") + rows("expenseEntries")) ?: return null
        val late = engine.timesheetLateExtraFingerprintMap(rows("lateExtras")) ?: return null
        val account = reviewedAccount(request)
        return engine.signedTimesheetChangeDetails(JsonObject(mapOf(
            "sheet" to loaded,
            "liveLines" to (engine.timesheetSignedLiveLines(JsonArray(payroll)) ?: return null),
            "liveBookings" to (engine.timesheetBookingDocuments(
                JsonArray(inputs.bookings.map(OwnTimesheetLabour::withInstants)), JsonArray(inputs.managerSiteBookings.map(OwnTimesheetLabour::withInstants)), timeZone,
            ) ?: return null),
            "personIds" to JsonArray((engine.bookingIdsForAccount(account, JsonArray(inputs.operatives)) ?: return null).map(::JsonPrimitive)),
            "liveLoaded" to JsonPrimitive(inputs.bookingsFromServer),
            "selfSigned" to JsonPrimitive(request.who.subjectSelfSigned),
            // The rule names a job by `name`; the readers call it `siteName`.
            "jobs" to JsonArray(inputs.jobs.map { JsonObject(mapOf("id" to (it["id"] ?: JsonNull), "jobNumber" to (it["jobNumber"] ?: JsonNull), "name" to (it["siteName"] ?: JsonNull))) }),
            "timeZone" to JsonPrimitive(timeZone),
            "entryOptions" to JsonObject(mapOf("entryFingerprints" to JsonObject(entries + late), "exportedAtStored" to (loaded["exportedAtStored"] ?: JsonNull))),
            "currency" to JsonPrimitive(currency),
            "viewerIsReviewer" to JsonPrimitive(true),
            "payLoaded" to JsonPrimitive(true),
        )))
    }

    private suspend fun nextStep(
        request: ManagerSheetRequest, stored: JsonObject, change: JsonElement, due: JsonObject, details: JsonObject, context: SheetReviewContext, personName: String,
    ): JsonObject? {
        val person = request.inputs.person
        // iOS `TimesheetClarityNames.lineManagerName`: named only when there is exactly one, and somebody goes by that id.
        val managers = (engine.lineManagerSummary(person, context.roster) ?: return null)["ids"] as? JsonArray ?: return null
        val manager = (managers.singleOrNull() as? JsonObject)?.takeIf { it.flag("resolved") == true }?.text("name")?.trim()?.takeIf(String::isNotEmpty)
        val days = OwnTimesheetLabour(engine, timeZone).days(request.inputs, request.startDayKey, request.endDayKey) ?: return null
        return engine.timesheetNextStep(JsonObject(mapOf(
            "sheet" to stored,
            "viewerRole" to JsonPrimitive(if (context.viewerIsAdmin) "admin" else "reviewer"),
            "selfSigned" to JsonPrimitive(request.who.subjectSelfSigned),
            "change" to change,
            "revision" to JsonObject(mapOf("due" to (due["due"] ?: JsonNull), "label" to (due["label"] ?: JsonNull))),
            "revisionLabel" to JsonPrimitive(context.revisionLabel),
            "personName" to JsonPrimitive(personName),
            "lineManagerName" to (manager?.let(::JsonPrimitive) ?: JsonNull),
            "changedDayLabel" to (details["firstDayLabel"] ?: JsonNull),
            "changedBookingCount" to (details["bookingRows"] ?: JsonNull),
            "hasInvoiceDays" to JsonPrimitive(days.isNotEmpty()),
            "hasLineManager" to JsonPrimitive(engine.hasActiveLineManager(person, context.roster) ?: return null),
        )))
    }

    private suspend fun earlier(chain: JsonArray): List<EarlierVersion>? {
        val rows = engine.timesheetEarlierVersionsEach(listOf(chain))?.single() ?: return null
        val exported = engine.documentInstantsMs(rows.map { (it["data"] as? JsonObject)?.get("exportedAt") }) ?: return null
        val original = engine.textConstant("TIMESHEET_ORIGINAL_VERSION_LABEL") ?: return null
        return rows.mapIndexed { i, version ->
            val revision = (version["revision"] as? JsonPrimitive)?.intOrNull ?: return null
            EarlierVersion(
                documentId = version.text("documentId") ?: return null,
                label = if (revision == 0) original else engine.timesheetRevisionLabel(revision) ?: return null,
                exportedAtMs = if ((version["exported"] as? JsonPrimitive)?.booleanOrNull == true) exported[i].value?.toDouble() else null,
            )
        }
    }
}
