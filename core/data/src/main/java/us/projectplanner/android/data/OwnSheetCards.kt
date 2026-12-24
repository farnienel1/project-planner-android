package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.OwnCorrectionInput
import us.projectplanner.android.rulebook.OwnTimesheetCorrection
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.bookingIdsForAccount
import us.projectplanner.android.rulebook.canCreateOwnTimesheetRevision
import us.projectplanner.android.rulebook.documentInstantsMs
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.hasActiveLineManager
import us.projectplanner.android.rulebook.leaveRecordsForAccount
import us.projectplanner.android.rulebook.leaveSlotClockRanges
import us.projectplanner.android.rulebook.lineManagerSummary
import us.projectplanner.android.rulebook.ownTimesheetCorrectionOption
import us.projectplanner.android.rulebook.parsePayrollTimePolicyState
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.signedTimesheetChangeDetails
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetBookingDocuments
import us.projectplanner.android.rulebook.timesheetEarlierVersionsEach
import us.projectplanner.android.rulebook.timesheetEntryFingerprintMap
import us.projectplanner.android.rulebook.timesheetLateExtraFingerprintMap
import us.projectplanner.android.rulebook.timesheetLatestVersionId
import us.projectplanner.android.rulebook.timesheetLeaveLines
import us.projectplanner.android.rulebook.timesheetLoadedSheet
import us.projectplanner.android.rulebook.timesheetNextStep
import us.projectplanner.android.rulebook.timesheetOwnerCanAddLateExtras
import us.projectplanner.android.rulebook.timesheetReviewerChangesForPerson
import us.projectplanner.android.rulebook.timesheetRevisionDue
import us.projectplanner.android.rulebook.timesheetRevisionLabel
import us.projectplanner.android.rulebook.timesheetSignedLiveLines
import us.projectplanner.android.rulebook.timesheetVersionsForPeriod

/** Whose turn it is on the person's own sheet (`timesheetNextStep`). [tone]: `action`, `waiting` or `done`. */
data class OwnSheetStatus(
    val text: String,
    val tone: String,
    /** `TIMESHEET_GENERATE_INVOICE_PROMPT`, the card's heading while the line asks them to generate their timesheet (not built on Android yet, #699); else null. */
    val generatePrompt: String? = null,
)

/** "Correct this timesheet" (`timesheetCorrectionOption`), inside the status card. */
data class OwnSheetCorrection(
    val option: OwnTimesheetCorrection,
    /** The exported version an update is made from (`timesheetLatestVersion`); null when none may be started. */
    val exportedDocumentId: String? = null,
)

/** An earlier version of the pay run (`timesheetEarlierVersions`, newest first). [exportedAtMs]: `documentInstantMs`. */
data class EarlierVersion(val documentId: String, val label: String, val exportedAtMs: Double?)

/** A day of approved leave in the pay run (`timesheetLeaveLines`): information only, never hours or pay. */
data class SheetLeaveLine(val id: String, val dayKey: String, val label: String)

/**
 * The cards of the person's own sheet (parity A65; iOS `MyTimesheetView`, `TimesheetTopCard` to `TimesheetLeaveInfoRows`).
 * They come after the sheet itself, which never waits for them.
 */
data class OwnSheetCards(
    /** Null: the pay run's versions could not be read, so whose turn it is is not known. */
    val status: OwnSheetStatus? = null,
    /** Null: nothing to offer. */
    val correction: OwnSheetCorrection? = null,
    /** "Changed since you signed" (`signedTimesheetChangeDetails`), while the person must sign again or an update is due. */
    val changes: SheetChanges? = null,
    val earlierTitle: String = "",
    val earlier: List<EarlierVersion> = emptyList(),
    /** "Changed by your line manager" (`timesheetReviewerChangesForPerson`). */
    val byManager: SheetChanges? = null,
    val leave: List<SheetLeaveLine> = emptyList(),
    /** The server has not answered for the person's leave (a failed or late read): [leave] may be short, and the page says so. */
    val leaveNotLoaded: Boolean = false,
    /** The rules gave no answer for one of the cards: the page says so in their place. */
    val rulesUnavailable: Boolean = false,
)

/** "Payment Runs and Payouts": the organisation's current run (`activePaymentRunSummary`) and its note to everyone. */
data class SheetPayRuns(val label: String, val note: String?)

/** What the cards are worked out from, as `PayData.sheet` read it for the page. */
data class OwnCardsInput(
    val data: JsonObject,
    val documentId: String,
    val startDayKey: String,
    val endDayKey: String,
    val revisionLabel: String,
    val selfSigned: Boolean,
    val ownerUserIds: List<String>,
    val inputs: OwnLabourInputs,
    val labour: SheetLabour.Ready,
    val currency: String,
    val nowMs: Long,
)

/** The other reads behind the cards. [versions]: every stored sheet of the person's; null when that read failed. */
internal data class OwnCardsReads(
    val versions: List<StoredDocument>?, val leave: List<JsonObject>, val nonWorkingDayKeys: List<String>, val leaveNotLoaded: Boolean = false,
)

/** `{ heading, summary, rows, collapsedCount, showAllLabel }` of a changes card; null without a whole answer. */
internal fun sheetChangesOf(answer: JsonObject): SheetChanges? = SheetChanges(
    heading = answer.text("heading").orEmpty(),
    summary = answer.text("summary").orEmpty(),
    rows = (answer["rows"] as? JsonArray)?.map { raw ->
        val row = raw as? JsonObject ?: return null
        SheetChangeRow(
            dayLabel = row.text("dayLabel").orEmpty(), title = row.text("title").orEmpty(),
            beforeText = row.text("beforeText"), afterText = row.text("afterText"),
            chipLabel = row.text("chipLabel").orEmpty(), tone = row.text("tone").orEmpty(),
            accessibilityLabel = row.text("accessibilityLabel").orEmpty(),
        )
    } ?: return null,
    collapsedCount = (answer["collapsedCount"] as? JsonPrimitive)?.intOrNull ?: return null,
    showAllLabel = answer.text("showAllLabel"),
)

/** Works the cards out with the rulebook. Kotlin passes inputs and shapes answers; null means the engine had no answer. */
internal class OwnSheetCardBuilder(
    private val engine: RulebookEngine,
    private val timeZone: String,
    /** The signed-in person as `leaveRecordsForAccount` and `bookingIdsForAccount` take an account. */
    private val account: JsonObject,
    private val roster: List<JsonObject>,
    private val operatives: List<JsonObject>,
) {
    suspend fun build(input: OwnCardsInput, reads: OwnCardsReads): OwnSheetCards? {
        val leave = leave(input, reads) ?: return null
        val sheet = engine.timesheetLoadedSheet(input.data, input.documentId, timeZone, input.ownerUserIds, input.nowMs) ?: return null
        val bookings = engine.timesheetBookingDocuments(
            JsonArray(input.inputs.bookings.map(OwnTimesheetLabour::withInstants)),
            JsonArray(input.inputs.managerSiteBookings.map(OwnTimesheetLabour::withInstants)),
            timeZone,
        ) ?: return null
        // The rule names a job by `name`; the readers call it `siteName`.
        val jobs = input.inputs.jobs.map { JsonObject(mapOf("id" to (it["id"] ?: JsonNull), "jobNumber" to (it["jobNumber"] ?: JsonNull), "name" to (it["siteName"] ?: JsonNull))) }
        val byManager = engine.timesheetReviewerChangesForPerson(
            sheet = sheet, liveBookings = bookings, jobs = jobs,
            roster = roster.map { JsonObject(mapOf("id" to (it["id"] ?: JsonNull), "firstName" to (it["firstName"] ?: JsonNull), "surname" to (it["surname"] ?: JsonNull))) },
            timeZone = timeZone,
        )?.let(::sheetChangesOf) ?: return null
        val cards = OwnSheetCards(byManager = byManager.takeIf { it.rows.isNotEmpty() }, leave = leave, leaveNotLoaded = reads.leaveNotLoaded)
        // Without the pay run's versions nobody can say whether an update to an exported sheet is due.
        val versions = reads.versions ?: return cards

        val chain = engine.timesheetVersionsForPeriod(versions.map { it.id to it.data })
            ?.let { chains -> chains.firstOrNull { chain -> chain.any { (it as? JsonObject)?.text("documentId") == input.documentId } } ?: JsonArray(emptyList()) }
            ?: return null
        val change: JsonElement = input.labour.change ?: JsonNull
        val due = engine.timesheetRevisionDue(chain, change) ?: return null
        val details = details(input, sheet, bookings, jobs) ?: return null
        val changes = sheetChangesOf(details) ?: return null
        val names = names(input) ?: return null
        val step = nextStep(input, sheet, change, due, details, names) ?: return null
        val revisionDue = due.flag("due") == true
        return cards.copy(
            status = OwnSheetStatus(
                text = step.text("text") ?: return null,
                tone = step.text("tone") ?: return null,
                generatePrompt = if (step.flag("generateInvoice") == true) engine.textConstant("TIMESHEET_GENERATE_INVOICE_PROMPT") ?: return null else null,
            ),
            correction = (correction(input, sheet, chain, due, names) ?: return null).value,
            changes = changes.takeIf { it.rows.isNotEmpty() && (input.labour.mustSignAgain || revisionDue) },
            earlierTitle = engine.textConstant("TIMESHEET_EARLIER_VERSIONS_LABEL") ?: return null,
            earlier = earlier(chain) ?: return null,
        )
    }

    /** iOS `TimesheetPayrollCollector.leaveLines`: the person's approved leave in the pay run, a bank holiday left out. */
    private suspend fun leave(input: OwnCardsInput, reads: OwnCardsReads): List<SheetLeaveLine>? {
        val mine = engine.leaveRecordsForAccount(reads.leave, account, operatives) ?: return null
        if (mine.isEmpty()) return emptyList()
        val lines = engine.timesheetLeaveLines(mine, input.startDayKey, input.endDayKey, timeZone, reads.nonWorkingDayKeys) ?: return null
        val state = engine.parsePayrollTimePolicyState(input.inputs.organization, timeZone) ?: return null
        val days = lines.map { (it.text("dayKey") ?: return null) to it.text("timeSlot").orEmpty() }
        val clocks = engine.leaveSlotClockRanges(days, state, timeZone) ?: return null
        // iOS `CanonicalTimesheetLeaveLine.displayLabel`.
        return lines.mapIndexed { i, line -> SheetLeaveLine(line.text("id") ?: return null, days[i].first, "${line.text("label") ?: return null} · ${clocks[i]}") }
    }

    private suspend fun details(input: OwnCardsInput, sheet: JsonObject, bookings: JsonArray, jobs: List<JsonObject>): JsonObject? {
        fun rows(field: String) = (sheet[field] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val entries = engine.timesheetEntryFingerprintMap(rows("priceWorkEntries") + rows("expenseEntries")) ?: return null
        val late = engine.timesheetLateExtraFingerprintMap(rows("lateExtras")) ?: return null
        return engine.signedTimesheetChangeDetails(JsonObject(mapOf(
            "sheet" to sheet,
            "liveLines" to (engine.timesheetSignedLiveLines(JsonArray(input.labour.payrollLines)) ?: return null),
            "liveBookings" to bookings,
            "personIds" to JsonArray((engine.bookingIdsForAccount(account, JsonArray(operatives)) ?: return null).map(::JsonPrimitive)),
            "liveLoaded" to JsonPrimitive(input.inputs.bookingsFromServer),
            "selfSigned" to JsonPrimitive(input.selfSigned),
            "jobs" to JsonArray(jobs),
            "timeZone" to JsonPrimitive(timeZone),
            "entryOptions" to JsonObject(mapOf("entryFingerprints" to JsonObject(entries + late), "exportedAtStored" to (sheet["exportedAtStored"] ?: JsonNull))),
            "currency" to JsonPrimitive(input.currency),
            "viewerIsReviewer" to JsonPrimitive(false),
            "payLoaded" to JsonPrimitive(true),
        )))
    }

    /** Who signs after the person: [lineManager]'s name when it is known, and whether they have one at all. */
    private data class Names(val lineManager: String?, val hasLineManager: Boolean)

    private suspend fun names(input: OwnCardsInput): Names? {
        val person = input.inputs.person
        // iOS `TimesheetClarityNames.lineManagerName`: named only when there is exactly one, and somebody goes by that id.
        val managers = (engine.lineManagerSummary(person, roster) ?: return null)["ids"] as? JsonArray ?: return null
        val manager = (managers.singleOrNull() as? JsonObject)?.takeIf { it.flag("resolved") == true }?.text("name")?.trim()?.takeIf(String::isNotEmpty)
        return Names(manager, engine.hasActiveLineManager(person, roster) ?: return null)
    }

    /** iOS `MyTimesheetView.clarityCorrection`: the one entry, from the update the person may start and the late extras they may add. */
    private suspend fun correction(input: OwnCardsInput, sheet: JsonObject, chain: JsonArray, due: JsonObject, names: Names): Answered<OwnSheetCorrection>? {
        val check = engine.canCreateOwnTimesheetRevision(chain, account.text("id") ?: return null) ?: return null
        val next = check.nextRevision
        val late = engine.timesheetOwnerCanAddLateExtras(sheet, input.selfSigned) ?: return null
        val option = engine.ownTimesheetCorrectionOption(sheet, OwnCorrectionInput(
            selfSigned = input.selfSigned,
            reopened = input.labour.change?.flag("reopened") == true,
            revisionAllowed = check.allowed,
            nextRevisionLabel = if (next != null) engine.timesheetRevisionLabel(next) ?: return null else due.text("label"),
            revisionDue = due.flag("due") == true,
            lateExtrasAllowed = late.allowed,
            lineManagerName = names.lineManager,
            hasLineManager = names.hasLineManager,
        )) ?: return null
        if (option.action == null) return Answered(null)
        val from = if (option.action == OwnTimesheetCorrection.REVIEW_AND_SIGN_AGAIN) (engine.timesheetLatestVersionId(chain) ?: return null).value ?: return null else null
        return Answered(OwnSheetCorrection(option, from))
    }

    private suspend fun nextStep(input: OwnCardsInput, sheet: JsonObject, change: JsonElement, due: JsonObject, details: JsonObject, names: Names): JsonObject? {
        val person = input.inputs.person
        val days = OwnTimesheetLabour(engine, timeZone).days(input.inputs, input.startDayKey, input.endDayKey) ?: return null
        return engine.timesheetNextStep(JsonObject(mapOf(
            "sheet" to sheet,
            "viewerRole" to JsonPrimitive("person"),
            "selfSigned" to JsonPrimitive(input.selfSigned),
            "change" to change,
            "revision" to JsonObject(mapOf("due" to (due["due"] ?: JsonNull), "label" to (due["label"] ?: JsonNull))),
            "revisionLabel" to JsonPrimitive(input.revisionLabel),
            "personName" to JsonPrimitive(engine.personSignatureName(person) ?: return null),
            "lineManagerName" to (names.lineManager?.let(::JsonPrimitive) ?: JsonNull),
            "changedDayLabel" to (details["firstDayLabel"] ?: JsonNull),
            "changedBookingCount" to (details["bookingRows"] ?: JsonNull),
            "hasInvoiceDays" to JsonPrimitive(days.isNotEmpty()),
            "hasLineManager" to JsonPrimitive(names.hasLineManager),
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

/** The cards beside [page], read after it: the person's other versions, their leave and the region's bank holidays. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class OwnSheetCardReads(
    private val engine: RulebookEngine,
    /** The leave the signed-in person may read ([OrganizationData.leave]; null: nothing yet). */
    private val leave: Flow<Live?>,
    /** Every stored sheet of the person's, as My Timesheets reads them. */
    private val versions: Flow<PlannedRows>,
    private val session: Session,
    /** The region's bank holidays; null (no source given) counts none, as iOS does until they have loaded. */
    private val bankHolidays: BankHolidays?,
    private val offlineWaitMs: Long,
) {
    fun with(
        page: Flow<PayLoad<SheetDetail>>, ids: List<String>, organization: JsonObject, users: List<JsonObject>, operatives: List<JsonObject>,
    ): Flow<PayLoad<SheetDetail>> {
        val builder = OwnSheetCardBuilder(
            engine, session.timeZone,
            JsonObject(mapOf(
                "id" to JsonPrimitive(session.uid),
                "email" to (session.user["email"] ?: JsonNull),
                "formerIds" to (session.user["formerUserIds"] ?: JsonArray(emptyList())),
                "aliasIds" to JsonArray(ids.map(::JsonPrimitive)),
            )),
            users, operatives,
        )
        val years = MutableStateFlow<Set<Int>>(emptySet())
        val sheet = page.onEach { load -> (load as? PayLoad.Ready)?.value?.cardsInput?.let { years.value = yearsOf(it) } }
        val holidays: Flow<List<String>> = bankHolidays?.watch(flowOf(organization), years)?.mapLatest { it.dayKeys } ?: flowOf(emptyList())
        val waited = flow { emit(false); delay(offlineWaitMs); emit(true) }
        val reads: Flow<Reads?> = combine(
            versions, leave, holidays, waited,
        ) { versions, leave, days, late ->
            when {
                leave is Live.RulesUnavailable -> Reads.RulesUnavailable
                (leave !is Live.Rows || !leave.serverAnswered || versions.fromCache && versions.failedSources == 0) && !late -> null
                else -> Reads.Ready(OwnCardsReads(
                    versions = versions.documents.takeIf { versions.failedSources == 0 }?.map { StoredDocument(it.id, it.data) },
                    leave = (leave as? Live.Rows)?.items.orEmpty(),
                    nonWorkingDayKeys = days,
                    // The person's own request still waiting to send is not a missing answer ([Live.Rows.serverAnswered]).
                    leaveNotLoaded = leave !is Live.Rows || !leave.serverAnswered || leave.failedSources > 0,
                ))
            }
        }
        return combine(sheet, reads.distinctUntilChanged().onStart { emit(null) }) { shown, read -> shown to read }.mapLatest { (shown, read) ->
            val input = (shown as? PayLoad.Ready)?.value?.cardsInput
            if (shown !is PayLoad.Ready || input == null || read == null) return@mapLatest shown
            val cards = (read as? Reads.Ready)?.let { builder.build(input, it.reads) } ?: OwnSheetCards(rulesUnavailable = true)
            shown.copy(value = shown.value.copy(cards = cards))
        }
    }

    private fun yearsOf(input: OwnCardsInput): Set<Int> = listOf(input.startDayKey, input.endDayKey).mapNotNull { it.take(4).toIntOrNull() }.toSet()

    private sealed interface Reads {
        data object RulesUnavailable : Reads
        data class Ready(val reads: OwnCardsReads) : Reads
    }
}
