package us.projectplanner.android.data

import java.text.Collator
import java.time.Instant
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.PackVerifier
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.activePaymentRunSummary
import us.projectplanner.android.rulebook.bookingPersonIdHint
import us.projectplanner.android.rulebook.bookingQueryPlan
import us.projectplanner.android.rulebook.canOpenUserTimesheets
import us.projectplanner.android.rulebook.canEditPayeClaims
import us.projectplanner.android.rulebook.canReviewPayeClaims
import us.projectplanner.android.rulebook.canViewPayeClaims
import us.projectplanner.android.rulebook.canWritePayeClaim
import us.projectplanner.android.rulebook.capitalizeTimesheetWeekday
import us.projectplanner.android.rulebook.claimEvidenceCountText
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.exportedTimesheetHistorySubjects
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.currencySymbol
import us.projectplanner.android.rulebook.dayKeysInOrganizationZone
import us.projectplanner.android.rulebook.documentInstantsMs
import us.projectplanner.android.rulebook.formatMoney
import us.projectplanner.android.rulebook.formatOverviewHours
import us.projectplanner.android.rulebook.PayePagesCopy
import us.projectplanner.android.rulebook.arePayeAccounts
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.overlayPayProfiles
import us.projectplanner.android.rulebook.overtimeReportsNewestFirst
import us.projectplanner.android.rulebook.overtimeRequestTitle
import us.projectplanner.android.rulebook.ownCompanyIsAnother
import us.projectplanner.android.rulebook.personPayProfiles
import us.projectplanner.android.rulebook.payePagesCopy
import us.projectplanner.android.rulebook.payePayrunPaidText
import us.projectplanner.android.rulebook.payeRangeText
import us.projectplanner.android.rulebook.formerPersonForId
import us.projectplanner.android.rulebook.formerPersonLabel
import us.projectplanner.android.rulebook.isPayeAccount
import us.projectplanner.android.rulebook.isTimesheetManagerSigned
import us.projectplanner.android.rulebook.isTimesheetOperativeSigned
import us.projectplanner.android.rulebook.jobQueryPlan
import us.projectplanner.android.rulebook.latestTimesheetVersions
import us.projectplanner.android.rulebook.lineManagerLabels
import us.projectplanner.android.rulebook.overtimeHubAccess
import us.projectplanner.android.rulebook.overtimeLinesTotal
import us.projectplanner.android.rulebook.overtimePendingRequests
import us.projectplanner.android.rulebook.overtimePersonIds
import us.projectplanner.android.rulebook.overtimeUserSubjects
import us.projectplanner.android.rulebook.ownTimesheetPerPeriod
import us.projectplanner.android.rulebook.overlayPayProfile
import us.projectplanner.android.rulebook.personPayProfile
import us.projectplanner.android.rulebook.parseInvoicing
import us.projectplanner.android.rulebook.parseManagerSiteBookings
import us.projectplanner.android.rulebook.parseBookings
import us.projectplanner.android.rulebook.OvertimeReadState
import us.projectplanner.android.rulebook.OvertimeReportCheck
import us.projectplanner.android.rulebook.OvertimeReportReads
import us.projectplanner.android.rulebook.parseOvertimeReports
import us.projectplanner.android.rulebook.parseOvertimeRequests
import us.projectplanner.android.rulebook.parseOvertimeReviews
import us.projectplanner.android.rulebook.parsePayeClaimReports
import us.projectplanner.android.rulebook.parsePayeClaimReviews
import us.projectplanner.android.rulebook.parsePayeClaims
import us.projectplanner.android.rulebook.parseTimesheetEntries
import us.projectplanner.android.rulebook.personIdSet
import us.projectplanner.android.rulebook.pickTimesheetRowForPeriod
import us.projectplanner.android.rulebook.lineManagerIds
import us.projectplanner.android.rulebook.parseFormerPeople
import us.projectplanner.android.rulebook.parseJobs
import us.projectplanner.android.rulebook.selectableTimesheetPaymentRunPeriods
import us.projectplanner.android.rulebook.paymentRunHoldingDay
import us.projectplanner.android.rulebook.paymentRunLabel
import us.projectplanner.android.rulebook.paymentRunPeriodTexts
import us.projectplanner.android.rulebook.timesheetDecisionsApply
import us.projectplanner.android.rulebook.timesheetDocumentIds
import us.projectplanner.android.rulebook.timesheetPersonMaySign
import us.projectplanner.android.rulebook.timesheetSignaturesFrozen
import us.projectplanner.android.rulebook.timesheetVersionsForPeriod
import us.projectplanner.android.rulebook.timesheetWriterIsReviewer
import us.projectplanner.android.rulebook.TimesheetEntryListTitles
import us.projectplanner.android.rulebook.TimesheetLineAmount
import us.projectplanner.android.rulebook.TimesheetPeriodRow
import us.projectplanner.android.rulebook.timesheetEntriesDeclinedWaiting
import us.projectplanner.android.rulebook.timesheetEntryEffectiveAmount
import us.projectplanner.android.rulebook.timesheetEntryListTitles
import us.projectplanner.android.rulebook.timesheetIsEmpty
import us.projectplanner.android.rulebook.timesheetLineAmountsShown
import us.projectplanner.android.rulebook.priceWorkJobNumberText
import us.projectplanner.android.rulebook.recordDatesOffCalendar
import us.projectplanner.android.rulebook.parseTimesheetRevisionDocId
import us.projectplanner.android.rulebook.parseTimesheetStatusFields
import us.projectplanner.android.rulebook.parseTimesheetStatusFieldsEach
import us.projectplanner.android.rulebook.payeClaimListRows
import us.projectplanner.android.rulebook.payeClaimReportReady
import us.projectplanner.android.rulebook.payeClaimReportRows
import us.projectplanner.android.rulebook.payeClaimReportsOfKind
import us.projectplanner.android.rulebook.payeClaimReviewLabels
import us.projectplanner.android.rulebook.payeClaimsInRange
import us.projectplanner.android.rulebook.payeClaimsLaterText
import us.projectplanner.android.rulebook.payeClaimsTotal
import us.projectplanner.android.rulebook.payeOvertimeLines
import us.projectplanner.android.rulebook.payePastPayruns
import us.projectplanner.android.rulebook.payePaydayBanner
import us.projectplanner.android.rulebook.payePayrunLabel
import us.projectplanner.android.rulebook.payePayrunPeriod
import us.projectplanner.android.rulebook.personIdSets
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.resolveOrganizationCurrency
import us.projectplanner.android.rulebook.roundPennies
import us.projectplanner.android.rulebook.resolveTimesheetPeriod
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.seesEveryUserTimesheet
import us.projectplanner.android.rulebook.showsMyTimesheets
import us.projectplanner.android.rulebook.showsMyTimesheetsEach
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.taskViewerRoles
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetDocumentId
import us.projectplanner.android.rulebook.timesheetDocumentPrefix
import us.projectplanner.android.rulebook.timesheetDocumentSubjectId
import us.projectplanner.android.rulebook.timesheetListBucket
import us.projectplanner.android.rulebook.timesheetLoadedSheet
import us.projectplanner.android.rulebook.timesheetRevisionDocId
import us.projectplanner.android.rulebook.timesheetRevisionLabel
import us.projectplanner.android.rulebook.timesheetRevisionsDue
import us.projectplanner.android.rulebook.timesheetSelfApproved
import us.projectplanner.android.rulebook.timesheetSelfSignedAll
import us.projectplanner.android.rulebook.timesheetSheetsHaveActivity
import us.projectplanner.android.rulebook.timesheetSnapshotReady
import us.projectplanner.android.rulebook.timesheetSnapshotTotals
import us.projectplanner.android.rulebook.timesheetStoredDayKeys
import us.projectplanner.android.rulebook.userTimesheetQueue
import us.projectplanner.android.rulebook.parsePayRateHistoryDocuments
import us.projectplanner.android.rulebook.rateHistoryQueryPlan

/** A pay page's data: waiting, no rules ("Couldn't load the rules — try again"), or ready. */
sealed interface PayLoad<out T> {
    data object Loading : PayLoad<Nothing>
    data object RulesUnavailable : PayLoad<Nothing>
    /** [unread]: the page's own list has nothing in it and was not read ([NotRead]); only on the pages that say so. */
    data class Ready<T>(val value: T, val offline: Boolean, val unread: NotRead? = null) : PayLoad<T>
}

/** The pay run that holds the organisation's today (`paymentRunHoldingDay` over `parseInvoicing`), named as `activePaymentRunSummary` does. */
data class PayRun(val startDayKey: String, val endDayKey: String, val label: String)

/**
 * The viewer's own pay details are not known yet, so nothing is decided from their pay type (iOS `ownPayWaitingCard`):
 * being read ([loadingText], the rulebook's `TIMESHEET_EXPORT_PAY_LOADING_MESSAGE`), or [failed]. [offline]: failed
 * because the phone is offline and holds no copy, which the iPhone words differently (`ownOfflineMessage`).
 */
data class OwnPayWait(val failed: Boolean, val loadingText: String, val offline: Boolean = false)

/** What a timesheet still waits for once there is no signal: the pay run's bookings (and their jobs), the pay history, or the person's pay details. */
enum class SheetNoSignal { BOOKINGS, PAY_HISTORY, PAY_DETAILS }

/** Whose pay type a page needed and could not read: the page says so instead of deciding (web `PayStatusNotice`). */
enum class PayFailed { OWN, THEIRS }

/** When the organisation pays, as its settings say it: every [weekday] ("Friday"), or on the [days] of the month. */
data class PayDay(val weekday: String? = null, val days: List<String> = emptyList())

/** The Timesheets landing (iOS `InvoicingView` landing). */
data class TimesheetsLanding(
    val run: PayRun,
    /** `invoicing.noteToUsers`, as `parseInvoicing` reads it. */
    val note: String?,
    /** `showsMyTimesheets` for the current run: self-employed on a day of it. */
    val showsMine: Boolean,
    /** `canOpenUserTimesheets`. */
    val showsUsers: Boolean,
    /** `seesEveryUserTimesheet`: "User Timesheets" (admins) or "Operative Timesheets". */
    val seesEvery: Boolean,
    /** `overtimeHubAccess`. */
    val overtimeButton: Boolean,
    val overtimeMine: Boolean,
    val overtimeUsers: Boolean,
    val overtimeLabel: String,
    /** The queue counts, null until the sheets have loaded ("–"). */
    val awaiting: Int?,
    val signed: Int?,
    val exported: Int?,
    /** The viewer's own pay type is not known: [showsMine] is not decided yet. Null: known. */
    val ownPay: OwnPayWait? = null,
    /** The pay day under the run (iOS `paymentDateLine`), as `parseInvoicing` reads it. */
    val payDay: PayDay? = null,
    /** The yellow triangle on the My Timesheets button ([MyTimesheets.newestChange]); null: none, or not known yet. */
    val mineChange: OwnSheetChange? = null,
)

/** One sheet on a list: a person and a pay run. */
data class SheetRow(
    val key: String,
    val documentId: String,
    val personId: String,
    val name: String,
    val startDayKey: String,
    val endDayKey: String,
    /** `timesheetListBucket` / `userTimesheetQueue`: `unsigned`, `awaiting`, `signed`, `exported`. */
    val bucket: String,
    /** `timesheetRevisionLabel` ("REV 1"), '' for the original. */
    val revisionLabel: String,
    /** `lineManagerSummary` label (admins only), else null. */
    val lineManager: String? = null,
    /** `parseTimesheetStatusFields.exportedAtMs` on the Exported list. */
    val exportedAtMs: Double? = null,
    /** The Exported list: every version of this pay run up to this one, oldest first ([ExportedTimesheets]); empty when there is only one. */
    val versions: List<ExportedVersion> = emptyList(),
    /** Set when nobody in the organisation is this person any more: the row opens no page (iOS `opensReview` false). */
    val left: LeftPerson? = null,
    /** What the Exported list is searched and sorted by ([exportedRowsShown]). */
    val firstName: String = "",
    val surname: String = "",
    val email: String = "",
    /** The Exported list: its payment run with the month in full ("16 – 30 November 2026", `paymentRunPeriodText`), for the search only. */
    val periodText: String = "",
    /** Awaiting and Signed off: "Hrs 80 · OT 2 · PW £0.00 · Exp £0.00" (`timesheetRowFigures`); null while it is not known ([TeamTimesheetFacts]). */
    val figures: String? = null,
    /** Exported: `TIMESHEET_REVISION_DUE_STATUS` when a booking changed since and an update is due (`timesheetRevisionDue`), else null. */
    val updateDue: String? = null,
    /** My Timesheets: the bookings of this signed sheet changed and the person must sign again, or sign its update ([OwnSheetChanges]); else null. */
    val change: OwnSheetChange? = null,
)

/** Someone whose exported sheet stays listed after they have left. [chip]: "Former person" when their record names them, else null. */
data class LeftPerson(val chip: String?)

/** User / Operative Timesheets (iOS `OperativeTimesheetsView`). */
data class UserTimesheets(
    /** The organisation's today, for the Exported stamps' year. */
    val todayKey: String,
    val seesEvery: Boolean,
    val awaiting: List<SheetRow>,
    val signed: List<SheetRow>,
    val exported: List<SheetRow>,
    /** The payment runs the Exported list may be narrowed to. */
    val exportedRuns: List<RunChoice> = emptyList(),
    /** The pay run containing today, above the counts (iOS "Pay period"). */
    val run: PayRun? = null,
)

/**
 * Whether [personId] is one of [myIds] (`personIdSet`), compared as the rulebook compares ids: trimmed and in any
 * letter case (RULEBOOK §8 "ids in another letter case"). The rulebook exports no id-match function for it (known
 * issue #404).
 */
internal fun ownsSheet(myIds: List<String>, personId: String): Boolean =
    personId.isNotBlank() && myIds.any { it.trim().equals(personId.trim(), ignoreCase = true) }

/** The collections of labour and manager site bookings, as the rulebook's `bookingQueryPlan` names them. */
private const val LABOUR_BOOKINGS = "bookings"
private const val SITE_BOOKINGS = "managerSiteBookings"

/** The drawings on a stored sheet, which say nothing about its bookings ([PayData.otherSheets]). */
private val DRAWN_SIGNATURES = setOf("operativeSignatureImageBase64", "managerSignatureImageBase64")

/** The longest the current run waits for the person's stored sheets ([MyTimesheets.runUnsure]), as on the iPhone (`longestWaitForSheets`). */
internal const val RUN_WAIT_MS = 10_000L

/** My Timesheets (iOS `MyTimesheetsHubView`): the current run's sheet id, and the person's pay runs. */
data class MyTimesheets(
    val run: PayRun,
    /** What this pay run's card opens: the sheet under the login they use now (its latest version), else the only one under an older login, else `timesheetDocumentId(uid, run start)`. */
    val currentDocumentId: String,
    /** The sheets that wait for the line manager (`awaiting`) or, after a booking changed, for the person ([SheetRow.change]); this run's too. */
    val pending: List<SheetRow>,
    /** Every pay run before this one, newest first, with a sheet or without; a [pending] one is here too, as on iOS. */
    val past: List<SheetRow>,
    /** This pay run's stored sheet, the one listed for it, opening [currentDocumentId]; null while nothing is stored. */
    val current: SheetRow? = null,
    /** The newest [SheetRow.change] of the last six pay runs, which the landing's button says (iOS `ownSheetTriangleMessage`); null: none. */
    val newestChange: OwnSheetChange? = null,
    /** The viewer's own pay type is not known, so which runs were theirs to sign is not either: no list. Null: known. */
    val ownPay: OwnPayWait? = null,
    /** Nothing to sign in this pay run (`showsMyTimesheets`: on PAYE all of it) and no sheet of it: opened from an old notification. */
    val noneThisRun: Boolean = false,
    /**
     * Which run is theirs today is not known yet: the payment runs were ever changed, and the server has not given all their
     * stored sheets, one of which may hold some of [run]'s days, however many this phone keeps (RULEBOOK §4.5, 1.204.0; web
     * `currentUnsure`, iOS `currentRunAwaitsSheets`). The card names no run and opens none, for [RUN_WAIT_MS] at most.
     */
    val runUnsure: Boolean = false,
)

/**
 * A price work or expense entry on a sheet (`parseTimesheetEntries`). [decision] is the rulebook's
 * (`timesheetEntryDecision`: the stored review, else the inline one when it pays less). [decidedAmount] is what it pays
 * under that decision (`timesheetEntryEffectiveAmount`), formatted; null when pay is hidden.
 */
data class SheetEntry(
    val id: String,
    val title: String,
    val details: String,
    val dayKey: String?,
    val amount: String?,
    val decision: String,
    /** `priceWork` or `expense` ([TimesheetEntryKinds]). */
    val kind: String = "",
    /** Price work: `priceWorkJobNumberText` ("—" for an older entry without one); an expense: its job number as stored. */
    val jobNumber: String = "",
    /** Price work: who agreed it (`agreedManagerName`, "Manager" when blank, as the reader gives it). */
    val agreedManagerName: String = "",
    /** `claimEvidenceCountText(count)`: "2 pieces of evidence", '' for none. */
    val evidenceCount: String = "",
    val decidedAmount: String? = null,
    /**
     * The amount the reviewer's ⚙ box opens with (iOS / web: the revised amount, else the entry's own), in the rulebook's
     * whole pence (`roundPennies`); null when pay is hidden. [editAmountText] is it formatted (`formatMoney`), the box's
     * "Original:" line.
     */
    val editAmount: Double? = null,
    val editAmountText: String? = null,
    /**
     * The person's own sheet only (`timesheetLineAmountShown`): what the row shows, and the amount as entered struck
     * through above it when the line manager edited or declined it. Null on a reviewer's page and when pay is hidden.
     */
    val shownAmount: String? = null,
    val shownAmountWas: String? = null,
    /**
     * `TIMESHEET_ENTRY_DECLINED_WAITING_LABEL` on an entry the person changed after their line manager declined it
     * (`timesheetEntryDeclinedWaiting`, 1.167.0): it pays nothing until it is reviewed again. Null on every other entry.
     */
    val declinedWaiting: String? = null,
    /** A reviewer's page: each file of the entry (`name`, `path`, `kind`), to open before deciding. */
    val evidence: List<JsonObject> = emptyList(),
    /** `CLAIM_EVIDENCE_LEGACY_RECEIPT_NOTE` on an older expense that kept only a receipt's name. */
    val legacyReceipt: String? = null,
)

/** The files of a timesheet entry's row and, on an older expense with only a receipt's name, the words for it. Null: no rulebook answer. */
internal suspend fun entryEvidence(engine: RulebookEngine, row: JsonObject): Pair<List<JsonObject>, String?>? {
    val files = (row["evidence"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
    if (files.isNotEmpty() || row.text("receiptName").isNullOrEmpty()) return files to null
    return files to (engine.textConstant("CLAIM_EVIDENCE_LEGACY_RECEIPT_NOTE") ?: return null)
}

/**
 * The reviewer's part of Review Timesheet (parity A67): present only when the viewer reviews this sheet
 * (`timesheetWriterIsReviewer`). [canDecide] is [timesheetEntriesDecidable]: ✓ / ✕ on its price work and expenses now.
 */
data class SheetReview(
    val who: SheetReviewer,
    val canDecide: Boolean,
    /**
     * The sheet is otherwise open to ✓ / ✕ but carries the person's signed-bookings record, which Android cannot check
     * yet (P232, known issue #152): the decisions are held back and the page says why.
     */
    val heldForBookingCheck: Boolean = false,
    /** ✓ ✕ ⚙ on an entry its person changed after it was declined ([SheetEntry.declinedWaiting]), on a self-signed sheet. */
    val declinedOpen: Boolean = false,
    /** What ✓ ✕ ⚙ save on a page without the labour ([SheetDetail.manager] null); null: nothing can be decided there. */
    val request: EntryReviewRequest? = null,
)

/** The sheet as this page shows it to its reviewer, which their saves are made on ([ManagerSheetRequest.shown]); null: they save nothing here. */
val SheetDetail.shownToReviewer: JsonObject? get() = manager?.request?.shown ?: review?.request?.shown

/** When [shownToReviewer] was read ([ManagerSheetRequest.readAtMs]). */
val SheetDetail.shownReadAtMs: Long? get() = manager?.request?.readAtMs ?: review?.request?.readAtMs

/**
 * What tells one sheet from another ([sheet] as `timesheetLoadedSheet` read it at [readAtMs]) where the sheet itself is too big
 * to keep. What the rulebook reads a date that is not stored as, the moment of reading, is left out: it is another one each time.
 */
fun sheetMark(sheet: JsonObject?, readAtMs: Long?): String {
    val filledIn = readAtMs?.let { JsonPrimitive(ISO_MILLIS.format(Instant.ofEpochMilli(it))) }
    // The fields in one order: Firestore gives them in any.
    fun plain(value: JsonElement): JsonElement = when (value) {
        is JsonObject -> JsonObject(value.toSortedMap().mapValues { plain(it.value) })
        is JsonArray -> JsonArray(value.map { plain(it) })
        is JsonPrimitive -> if (value == filledIn) JsonNull else value
    }
    return PackVerifier.sha256Hex(plain(sheet ?: JsonNull).toString().toByteArray())
}

/** A moment as the rulebook writes it (`toISOString`): always with three digits of milliseconds. */
private val ISO_MILLIS = DateTimeFormatterBuilder().appendInstant(3).toFormatter()

/** This page with the reviewer's saves made on [shown], the sheet as it was when they opened what they press Save in. */
fun SheetDetail.savingOn(shown: JsonObject?): SheetDetail = if (shown == null) this else copy(
    manager = manager?.let { it.copy(request = it.request.copy(shown = shown)) },
    review = review?.let { it.copy(request = it.request?.copy(shown = shown)) },
)

/** What a reviewer may press on one price work or expense entry. */
enum class EntryButtons {
    NONE,

    /** ✕ and ⚙ on a signed-off entry, while making changes. */
    CHANGE,

    /** ✓ ✕ ⚙. */
    DECIDE,
}

/** One timesheet, read only (iOS own sheet and Review Timesheet, without the actions). */
data class SheetDetail(
    val documentId: String,
    val personName: String,
    val startDayKey: String?,
    val endDayKey: String?,
    val revisionLabel: String,
    val exists: Boolean,
    /**
     * Nobody could say whether this sheet is stored: its read failed, or a phone with no signal holds no copy. Never shown
     * as a new, empty sheet (iOS `periodLoadFailed`). False once the server has told this page that none is stored: a new
     * sheet stays when the signal goes, as on the iPhone.
     */
    val unread: Boolean = false,
    val bucket: String,
    val operativeSigned: Boolean,
    val operativeSignedBy: String,
    val operativeSignedDayKey: String?,
    val managerSigned: Boolean,
    val managerSignedBy: String,
    val managerSignedDayKey: String?,
    /** On the person's own page: the line manager's decisions show and count on its rows (`timesheetDecisionsApply(...).onLines`). */
    val decisionsApply: Boolean = false,
    /** `canViewPersonPay(…, timesheetReview)`: whether money is shown at all. */
    val payVisible: Boolean,
    val priceWork: List<SheetEntry>,
    val expenses: List<SheetEntry>,
    /** From the signed snapshot only (`timesheetTotals` source `override`), formatted; null otherwise. */
    val labourTotal: String?,
    val extrasTotal: String?,
    val total: String?,
    val managerNote: String?,
    /** Null unless the viewer reviews this sheet (Review Timesheet). */
    val review: SheetReview? = null,
    /** The stored signature images (`parseTimesheetStatusFields`: base64 PNG), '' when none. */
    val operativeSignatureBase64: String = "",
    val managerSignatureBase64: String = "",
    /**
     * The person's own sheet: its labour lines, totals and notes ([OwnTimesheetLabour], rulebook 1.136.0). Null on a
     * reviewer's page and where the labour is not read.
     */
    val labour: SheetLabour? = null,
    /** The organisation's currency sign (`currencySymbol`) beside the ⚙ amount box; '' unless the reviewer may decide. */
    val currencySymbol: String = "",
    /**
     * Signing the person's own sheet ([OwnSheetSigning]): only the signed-in person's own `users/{uid}` sheet. Null on a
     * reviewer's page, and on a sheet opened as an older login id of theirs ([signElsewhere]).
     */
    val signing: SheetSigning? = null,
    /** The "Note to manager" of the person's own sheet; null on anyone else's and on a self-signed one. */
    val note: OwnNote? = null,
    /** The person's own sheet under an older login id, opened as that id (User timesheets): signed from My Timesheets instead (known issue #575). */
    val signElsewhere: Boolean = false,
    /** When each signature was made (`parseTimesheetStatusFields`), shown in the organisation's zone. */
    val operativeSignedAtMs: Double? = null,
    val managerSignedAtMs: Double? = null,
    /** The organisation's zone, for [operativeSignedAtMs] and [managerSignedAtMs]. */
    val timeZone: String = "",
    /**
     * The reviewer's page once the pay run's bookings and pay are read for them ([ManagerSheetBuilder]): labour lines, totals,
     * late extras and the sign-off. Null on the person's own page, and where the labour is not read.
     */
    val manager: ManagerSheet? = null,
    /** The person's approved leave on their reviewer's page; null until it is read, or on their own ([OwnSheetCards.leave]). */
    val reviewLeave: ReviewLeave? = null,
    /** The person's own sheet: the headings over its price work and expenses (`timesheetEntryListTitles`). Else null. */
    val entryTitles: TimesheetEntryListTitles? = null,
    /** The same headings on a page that is not the person's own and has nothing to review. Else null. */
    val listTitles: TimesheetEntryListTitles? = null,
    /** What [extrasTotal] is called (`TIMESHEET_APPROVED_EXTRAS_TOTAL_LABEL`); null when there is no such figure. */
    val extrasLabel: String? = null,
    /** Adding, changing and deleting price work, expenses and late extras ([OwnSheetEntriesBuilder]); null where [signing] is. */
    val ownEntries: OwnSheetEntries? = null,
    /** What the cards of the person's own sheet are worked out from; null on anyone else's. */
    val cardsInput: OwnCardsInput? = null,
    /** The status, changes, versions and leave cards; null until they are read, or on anyone else's sheet. */
    val cards: OwnSheetCards? = null,
    /** "Payment Runs and Payouts" on the person's own sheet. */
    val payRuns: SheetPayRuns? = null,
    /**
     * `SIGNED_TIMESHEET_CHANGED_STATUS` ("Bookings changed — sign again") while a signed sheet is back with the person since
     * its bookings or pay changed (`signedTimesheetActions(…).personMaySignAgain`), shown in place of [bucket]'s "Pending" as
     * iOS `statusPillCore` does; null otherwise, and while the bookings are not in.
     */
    val signAgain: String? = null,
    /** No signal: the server's answer did not come in time, so the page says so with Retry, never "Loading…" for ever (#793). */
    val noSignal: SheetNoSignal? = null,
    /** "Generate Timesheet" on the person's own sheet ([OwnDocumentOffers]); null where [signing] is. */
    val ownDocument: OwnDocumentOffer? = null,
) {
    /** What the reviewer may press on [entry]: every part of the answer is the rulebook's ([ReviewStanding]). */
    fun buttons(entry: SheetEntry): EntryButtons = when {
        review?.canDecide == true || review?.declinedOpen == true && entry.declinedWaiting != null -> EntryButtons.DECIDE
        review != null && manager?.making == true -> EntryButtons.CHANGE
        else -> EntryButtons.NONE
    }
}

/** The Overtime hub (iOS `OvertimeHubView`). */
data class OvertimeHub(
    val mine: Boolean,
    val users: Boolean,
    val banner: String?,
    val hubLabel: String,
    val mineLabel: String,
    val usersLabel: String,
)

/**
 * Somebody whose overtime the viewer may open. [paye]: `isPayeAccount` of their pay type; null while it is not known (web says
 * neither then), and when nobody chose one here: [typeNotSet] is then `EMPLOYMENT_TYPE_NOT_SET_LABEL`, only of somebody whose own
 * company is another one, and they are under Everyone alone. [payUnread]: it cannot be known, as their change of employment type
 * has no day any calendar has ([payTypeUnread]), or the read of their pay was refused or failed; they are under Everyone alone too,
 * and the row says so. [payLoading]: their pay is still being read, and the row says "Loading…" (web `UsersList`, iOS
 * `AppUser.employmentTypeTitle`).
 */
data class PersonRow(
    val id: String, val name: String, val paye: Boolean? = null, val typeNotSet: String? = null, val payUnread: Boolean = false, val payLoading: Boolean = false,
)

/** A pending overtime request on the ranges page: `overtimeRequestTitle`, how many [lines] it has, and its own days. */
data class OvertimeWaiting(val id: String, val title: String, val lines: Int, val start: String, val end: String)

/**
 * A PAYE payrun. [title] is "25 Nov – 24 Dec" (`payeRangeText`, iOS `OvertimeScreenSupport.rangeTitle`); [label] is
 * `payePayrunLabel` for the current payrun; [paidText] is `payePayrunPaidText(payDate)`, "Paid 24 Dec", for a past one.
 */
data class PayRange(val start: String, val end: String, val title: String, val label: String = "", val paidText: String = "")

/** Overtime / Expenses / Price work ranges of one person (iOS `OvertimeRangesView`, `PayeClaimsSectionView`). */
data class PayRanges(
    val personName: String,
    /** The viewer may see this person here (iOS `OvertimeRangesView.visible`); nothing else is filled when false. */
    val visible: Boolean,
    /** `isPayeAccount`: self-employed people get a note instead. */
    val paye: Boolean,
    /** `payePayrunPeriod` of today with its `payePayrunLabel`; null when no PAYE payday is set. */
    val current: PayRange?,
    /** `payePastPayruns`. */
    val past: List<PayRange>,
    val notSetMessage: String,
    /** `PAYE_PAGES_COPY`: the words of these pages. */
    val words: PayePagesCopy,
    /** Today in the organisation's zone (`dayKeyInOrganizationZone`): where Custom date range's two days start (iOS `Date()`). */
    val todayKey: String = "",
    /** The person's pay type could not be read: nothing else is filled, and [paye] says nothing. */
    val payFailed: PayFailed? = null,
    /** The signed-in person's own pages. */
    val mine: Boolean = false,
    /** What "Add" says for each kind of claim (`PRICE_WORK_ADD_LABEL`, `EXPENSE_ADD_LABEL`), by [PayeClaimKinds]. */
    val addLabels: Map<String, String> = emptyMap(),
    /** Nobody chose their employment type here (`employmentTypeNotChosen`), so they are not called self-employed; [paye] is false. */
    val typeNotSet: Boolean = false,
)

data class OvertimeLineRow(val id: String, val title: String, val dayLabel: String, val clock: String, val state: String, val stateLabel: String, val figures: String)

/** Overtime lines of one person in a range (iOS `OvertimeLinesView`, read only). */
data class OvertimeLines(
    val personName: String,
    /** iOS `OvertimeRangesView.visible`: false shows "not one you can see"; nothing is read then. */
    val visible: Boolean,
    /** `payeRangeText`. */
    val rangeTitle: String,
    /** [totalText]: `overtimeLinesTotal` as `formatOverviewHours` writes it, "2.25h". */
    val lines: List<OvertimeLineRow>, val totalText: String, val totalLabel: String, val emptyMessage: String)

data class ClaimRow(
    val id: String,
    val title: String,
    val figure: String,
    val subtitle: String,
    val reviewState: String,
    val reviewLabel: String,
    /** `claimEvidenceCountText(evidence.length)` ("" for none). */
    val evidenceText: String = "",
    /** `canEditPayeClaim(uid, item)`: Edit and Delete show on its detail. */
    val editable: Boolean = false,
)

/** Price work or expenses of one person in a range (iOS `PayeClaimsRangeView`). */
data class PayeClaims(
    val personName: String,
    val visible: Boolean,
    val paye: Boolean,
    val rows: List<ClaimRow>,
    val total: String?,
    /** `payeRangeText`. */
    val rangeTitle: String = "",
    /** The parsed items of [rows], in the same order: what the form, the review plan and the report are given. */
    val items: List<JsonObject> = emptyList(),
    /** The parsed reviews under the person's ids (`parsePayeClaimReviewDocument`). */
    val reviews: List<JsonObject> = emptyList(),
    /** `overtimePersonIds`: every id the person's items are filed under, users id first. */
    val personIds: List<String> = emptyList(),
    /** The person as `parseUserDocument` reads them, with `organizationId` (iOS `PayeClaimPeople.approverRow`). */
    val subject: JsonObject = JsonObject(emptyMap()),
    /** The roster rows for the approver list and the price work checks, each with `organizationId` (iOS `approverRoster`). */
    val approverRoster: List<JsonObject> = emptyList(),
    /** The viewer's own claims and `canWritePayeClaim`: Add, Generate report, Edit, Delete (iOS `writable`, scope mine). */
    val writable: Boolean = false,
    /** Someone else's claims and `canReviewPayeClaims`: ✓ / ✕ and Approve (iOS `reviewer`). */
    val reviewer: Boolean = false,
    /** `payeClaimReportReady(items)`. */
    val reportReady: Boolean = false,
    /**
     * Not every read of the person's items has answered (one the rules refuse has): [rows] may miss some, so [total] is not
     * everything, and nothing is approved or reported from them.
     */
    val missing: NotRead? = null,
    /** The organisation's currency (`resolveOrganizationCurrency`). */
    val currency: String? = null,
    /**
     * The form's first day: today in the organisation's zone when the range holds it, else the range's first day (iOS
     * `AddPayeClaimSheet.onAppear`, a Swift default; day keys compare as text).
     */
    val defaultDay: String = "",
    /** The person's pay type could not be read: nothing else is filled, and [paye] says nothing. */
    val payFailed: PayFailed? = null,
    /** A self-employed person's entries on their timesheets, read only; null for a PAYE person. */
    val timesheets: TimesheetClaims? = null,
    /** `payeClaimsLaterText` over every item of theirs: price work that ends after the range and counts in a later payrun; null: none. */
    val laterText: String? = null,
)

/**
 * One saved claim report (iOS `PayeClaimsPastPayrunsView` "SAVED REPORTS"): words from `payeClaimReportRows`. [generated] is
 * `PAYE_PAGES_COPY.savedReportSaving` until the server's time is back.
 */
data class ClaimReportRow(val id: String, val title: String, val itemCount: Int, val generated: String, val report: JsonObject, val generatedByName: String?)

/**
 * One saved overtime report on Past PAYE payruns (iOS `OvertimePastPayrunsView` "SAVED OVERTIME REPORTS"): its range
 * ("26 Oct – 25 Nov", `payeRangeText`), `overtimeReportRows` (the tile's hours and its PDF), when it was [generated] and whether it
 * still matches the bookings ([check], `overtimeReportCheck`; its pill says [outOfDateLabel]).
 */
data class OvertimeReportItem(
    val id: String, val rangeTitle: String, val rows: JsonObject, val generated: String = "", val start: String = "", val end: String = "",
    val check: OvertimeReportCheck = OvertimeReportCheck.Checking, val outOfDateLabel: String = "",
)

/**
 * A person's saved reports on Past PAYE payruns. [failed]: they could not be read from the server (a failed listener,
 * or nothing cached while offline), so the page says "Saved reports could not be loaded." as iOS does when its read
 * throws; [items] are what was read.
 */
data class SavedReports<T>(val items: List<T>, val failed: Boolean = false)

/**
 * Pay, read only (RULEBOOK §4.5, §8, §26): the Timesheets landing, My Timesheets, User Timesheets, one timesheet,
 * Overtime and PAYE price work / expenses. Every decision is the rulebook's; this class only reads what the rulebook
 * names and passes it in. iOS: `InvoicingView`, `UserTimesheetQueueRulebook`, `OvertimeViews`, `PayeClaimsViews`.
 *
 * Not here (writes, later waves): signing, counter-signing, line decisions, exports, PDFs, overtime requests and
 * reports, adding or reviewing claims. Not here (Swift-only on iOS, proposal P22): the 24-period look-back, case
 * variants of UUID ids, and, on a reviewer's page, the labour lines (the person's own sheet has them: [OwnTimesheetLabour],
 * rulebook 1.136.0).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PayData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val listener: PlannedListener,
    private val session: Session,
    scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** How long a cache-only empty snapshot waits for the server before the page shows offline (as `ComplianceData`). */
    private val offlineWaitMs: Long = ComplianceData.OFFLINE_WAIT_MS,
    /**
     * `platformConfig/app` with where it came from, for the `privatePay` switch: the person's own labour lines
     * ([OwnTimesheetLabour]) and every pay type ([withPayProfile]). Null: the own sheet's labour is not read, and a page
     * that decides on a pay type says the pay details could not be loaded.
     */
    private val platformConfig: Flow<PlatformConfigSnapshot>? = null,
    /** The region's bank holidays, for the leave lines on the person's own sheet ([OwnSheetCards]). */
    private val bankHolidays: BankHolidays? = null,
    /** Asks the booking download to hold these organisation days (`SessionDataViewModel.need`), for the lists of User timesheets. */
    private val needDays: (List<String>) -> Unit = {},
) {
    private val zone = session.timeZone
    /** Somebody pressed Try again, or pulled to refresh ([PlannedListener.retryAsks]): a page with no rulebook answer reads itself again. */
    val asked: Flow<Unit>? = listener.retryAsks

    private val orgId = session.organizationId
    private val sharing = SharingStarted.WhileSubscribed(5_000)

    private val organizationDocument: Flow<Live> = listener.listenOrganization(orgId)
        .distinctUntilChanged()
        .map { rows -> Live.Rows(rows.documents.map { it.data }, rows.fromCache, rows.failedSources, serverAnswered = rows.serverAnswered) }
        .shareIn(scope, sharing, 1)

    private val midnight: Flow<Long> = organizationMidnights(engine, zone, nowMs).shareIn(scope, sharing, 1)

    /** What every pay page reads: the organisation, today, the viewer and the roster as the access rules take them. */
    internal data class Base(
        val nowIso: String,
        val today: String,
        /** The organisation document, or `{}` when it was not read ([organizationLoaded] false). */
        val organization: JsonObject,
        /**
         * The organisation document was read: it arrived, or the server answered that there is none. False offline with
         * nothing cached (after the wait) or when its read failed: iOS `currentOrganization != nil`.
         */
        val organizationLoaded: Boolean,
        /** `resolveOrganizationCurrency`; null only when the organisation document was not read. */
        val currency: String?,
        val invoicing: JsonObject,
        val run: PayRun,
        val role: JsonObject,
        /** `{ id, formerIds, aliasIds, role }` (`UserTimesheetViewer`). */
        val timesheetViewer: JsonObject,
        /** Parsed users (`parseUserDocument`). */
        val users: List<JsonObject>,
        /** Users with their `StaffAccountRole`, `timesheetSelfSigned` and `sameEmailUserIds` (`UserTimesheetQueueMember`). */
        val members: List<JsonObject>,
        val operatives: List<JsonObject>,
        /** The signed-in person's `bookingQueryPlan` ([siteBookings]); null when the rulebook gave no answer. */
        val bookingPlan: List<PlannedQuery>?,
        val offline: Boolean,
        /** [users] are the server's, not this phone's copy of them. */
        val rosterLoaded: Boolean = false,
        /** Nobody is in [users] because the list of people was not read. */
        val rosterUnread: NotRead? = null,
        /**
         * Whether [organization] is only what this phone remembers ([Live.Rows.readFailed]): false once the server answered it
         * and has not refused it since, true after a failed or refused read, null while the server may still answer. Only in
         * [baseWithAnswers]; null in [base].
         */
        val settingsFailed: Boolean? = null,
        /** The same of [operatives]. */
        val operativesFailed: Boolean? = null,
    ) {
        /** The payment runs were changed at least once, so somebody's stored sheet may be of a run of an earlier setting. */
        val runsChanged: Boolean get() = !(invoicing["paymentRunHistory"] as? JsonArray).isNullOrEmpty()

        fun user(id: String): JsonObject? = users.firstOrNull { it.text("id") == id }
        fun member(id: String): JsonObject? = members.firstOrNull { it.text("id") == id }
    }

    /** [base] with whether the server answered what it was made of, for the Payrun Snapshot ([Base.settingsFailed]). */
    internal val baseWithAnswers: Flow<PayLoad<Base>> = combine(org.viewer, org.users, org.operatives, organizationDocument, midnight) { viewer, users, operatives, orgDoc, now ->
        Inputs(viewer, users, operatives, orgDoc, now)
    }.transformLatest { input ->
        // Offline with no organisation document cached, the listener gives only this cache snapshot: wait for the
        // server, then go on without it (shown offline). A server snapshot cancels the wait. As `ComplianceData`.
        val orgDoc = input.orgDoc as? Live.Rows
        if (orgDoc != null && orgDoc.items.isEmpty() && orgDoc.fromCache && orgDoc.failedSources == 0) {
            emit(PayLoad.Loading)
            delay(offlineWaitMs)
            emit(buildBase(input, orgTimedOut = true))
        } else {
            emit(buildBase(input, orgTimedOut = false))
        }
    }.startedAgain(listener.retryAsks) { it == PayLoad.RulesUnavailable }.distinctUntilChanged().shareIn(scope, sharing, 1)

    /** What every pay page reads: the server saying that nothing changed is no news to them, and opens nothing anew. */
    internal val base: Flow<PayLoad<Base>> = baseWithAnswers.map { load ->
        if (load is PayLoad.Ready) load.copy(value = load.value.copy(settingsFailed = null, operativesFailed = null)) else load
    }.distinctUntilChanged().shareIn(scope, sharing, 1)

    private data class Inputs(val viewer: ViewerState, val users: Live, val operatives: Live, val orgDoc: Live, val now: Long)

    private suspend fun buildBase(input: Inputs, orgTimedOut: Boolean): PayLoad<Base> {
        val viewer = input.viewer
        if (viewer is ViewerState.RulesUnavailable || listOf(input.users, input.operatives, input.orgDoc).any { it is Live.RulesUnavailable }) return PayLoad.RulesUnavailable
        if (viewer !is ViewerState.Ready) return PayLoad.Loading
        val users = input.users as Live.Rows
        val operatives = input.operatives as Live.Rows
        val orgDoc = input.orgDoc as Live.Rows
        val unavailable = PayLoad.RulesUnavailable
        val nowIso = DailyOverviewInput.iso(input.now)
        val today = engine.dayKeyInOrganizationZone(nowIso, zone) ?: return unavailable
        // A document the server says is missing reads as the defaults, as iOS's `?? .default`. One not read (offline
        // and not cached, or refused) is not loaded: the PAYE pages and money then wait or say the rules are unavailable.
        val organizationLoaded = orgDoc.items.isNotEmpty() || (!orgDoc.fromCache && orgDoc.failedSources == 0 && !orgTimedOut)
        val organization = orgDoc.items.firstOrNull() ?: JsonObject(emptyMap())
        val invoicing = engine.parseInvoicing(organization["invoicing"] as? JsonObject) ?: return unavailable
        val summary = engine.activePaymentRunSummary(invoicing, nowIso, zone) ?: return unavailable
        // RULEBOOK §4.5 (1.204.0): a timesheet's current run is the one that holds today, which begins on the first day no ended run
        // holds after the payment runs were changed. The summary knows the present setting only: its words where they are one run.
        val holding = engine.paymentRunHoldingDay(today, invoicing, zone) ?: return unavailable
        val run = PayRun(
            holding.startDayKey, holding.endDayKey,
            (if (summary.text("start") == holding.startDayKey && summary.text("end") == holding.endDayKey) summary.text("label")
            else engine.paymentRunLabel(holding.startDayKey, holding.endDayKey, summary.text("payDate").takeIf { summary.text("end") == holding.endDayKey }))
                ?: return unavailable,
        )
        val currency = if (organizationLoaded) engine.resolveOrganizationCurrency(organization) ?: return unavailable else null
        val role = engine.taskViewerRole(session.userDocument) ?: return unavailable
        val members = engine.payMembers(users.items, orgId, organization) ?: return unavailable
        val ids = (viewer.viewer.viewer["ids"] as? JsonArray) ?: JsonArray(emptyList())
        val timesheetViewer = JsonObject(mapOf(
            "id" to JsonPrimitive(session.uid),
            "formerIds" to (session.user["formerUserIds"] ?: JsonArray(emptyList())),
            "aliasIds" to ids,
            "role" to role,
        ))
        val operativeRows = idsAndEmails(operatives.items)
        val bookingPlan = viewer.viewer.let { engine.bookingQueryPlan(it.viewer, it.ownBookingIds, it.enforcedReads, it.ownManagerBookingIds, it.formerLoginIds) }
        val offline = orgTimedOut || listOf(users, operatives, orgDoc).any { it.failedSources > 0 }
        return PayLoad.Ready(
            Base(nowIso, today, organization, organizationLoaded, currency, invoicing, run, role, timesheetViewer, users.items, members, operativeRows, bookingPlan, offline, rosterLoaded = !users.fromCache && users.failedSources == 0, rosterUnread = users.notRead(), settingsFailed = orgDoc.readFailed, operativesFailed = operatives.readFailed),
            offline = offline,
        )
    }

    private fun idsAndEmails(rows: List<JsonObject>): List<JsonObject> =
        rows.map { row -> JsonObject(mapOf("id" to (row["id"] ?: JsonNull), "email" to (row["email"] ?: JsonNull))) }

    /** The people list, the Operatives rows and the organisation document as read now: a person's booking ids and pay are worked out from them. */
    private data class PeopleRead(val operatives: List<JsonObject>, val loaded: Boolean, val failed: Boolean)

    /**
     * Whether what [b] was made from is what the server has: a refused list arrives empty, and a kept one may be old, and
     * then bookings filed under an id of the person's are never asked for (web `operativesLoaded` and `users.length`, iOS
     * `operativesLoaded`). [b] itself is worked out just after the lists arrive, so it has to be of these very rows
     * ([TimesheetExportReads]). Null: no rulebook answer.
     */
    private fun peopleRead(b: Base): Flow<PeopleRead?> = combine(org.users, org.operatives, organizationDocument) { users, operatives, orgDoc ->
        if (users !is Live.Rows || operatives !is Live.Rows || orgDoc !is Live.Rows) return@combine null
        val reads = listOf(users, operatives, orgDoc)
        val current = b.organizationLoaded && b.users == users.items && b.operatives == idsAndEmails(operatives.items) &&
            b.organization == (orgDoc.items.firstOrNull() ?: JsonObject(emptyMap()))
        PeopleRead(operatives.items, loaded = current && reads.none { it.fromCache || it.failedSources > 0 }, failed = reads.any { it.failedSources > 0 })
    }.distinctUntilChanged()

    private suspend fun selfSigned(people: List<JsonObject>, organization: JsonObject): List<Boolean>? =
        engine.selfSignedIn(people, orgId, organization)

    internal fun name(row: JsonObject?, fallback: String = ""): String =
        listOf("displayName", "name", "email").firstNotNullOfOrNull { row?.text(it)?.takeIf(String::isNotBlank) } ?: fallback

    internal fun <T> Flow<PayLoad<Base>>.then(block: suspend (Base) -> Flow<PayLoad<T>>): Flow<PayLoad<T>> = flatMapLatest { load ->
        when (load) {
            PayLoad.Loading -> flowOf<PayLoad<T>>(PayLoad.Loading)
            PayLoad.RulesUnavailable -> flowOf<PayLoad<T>>(PayLoad.RulesUnavailable)
            is PayLoad.Ready -> flow<PayLoad<T>> { emitAll(block(load.value)) }
        }
    }

    internal fun live(collection: String, field: String, values: List<String>, op: String = "=="): List<PlannedQuery> =
        if (op == "in") values.distinct().chunked(10).map { PlannedQuery.Where(collection, field, "in", it) }
        else values.distinct().map { PlannedQuery.Where(collection, field, "==", listOf(it)) }

    /**
     * The labour bookings of [personId], who goes by [ids] (`operativeId ==` each). Where the signed-in person's
     * `bookingQueryPlan` reads their own bookings only, their own page asks for the ids that plan lists, as every other
     * page of theirs does: the rules refuse an id that is not proved theirs, and that would fail the page. A login from
     * before in another company stays the plan's own read, on its own, where refused means none (1.194.0, point 93). Null:
     * no rulebook answer.
     */
    internal fun labourBookings(b: Base, personId: String, ids: List<String>): Flow<PlannedRows>? =
        labourQueries(b, personId, ids)?.let { listener.listen(orgId, it) }

    private fun labourQueries(b: Base, personId: String, ids: List<String>): List<PlannedQuery>? {
        val plan = b.bookingPlan ?: return null
        val (before, now) = (if (personId != session.uid) emptyList() else plan.filterIsInstance<PlannedQuery.Where>().filter { it.collection == LABOUR_BOOKINGS })
            .partition { it.skipRefused }
        return live(LABOUR_BOOKINGS, "operativeId", now.flatMap { it.values }.ifEmpty { ids }) + before
    }

    /**
     * The manager site bookings of [personId], who goes by [ids] (`userId ==` each), as far as the signed-in person's
     * `bookingQueryPlan` reads them (iOS `FirebaseBackend.bookingReadSources`):
     *
     * - it reads every one: whoever's page it is, under [ids];
     * - it reads their own only (somebody at operative level, rulebook 1.183.0 §17: their days from when they were a manager):
     *   on their own page the plan's own reads, which mark a refusal as "none" ([PlannedQuery.Where.skipRefused]): the
     *   security rules refuse them with `enforcedReads` on until those of 1.183.0 are published. Any other failure, no
     *   signal among them, is a failed read or one still to come, as for the labour bookings. On somebody else's page none
     *   is asked for: an empty, complete answer.
     *
     * Null: no rulebook answer.
     */
    internal fun siteBookings(b: Base, personId: String, ids: List<String>): Flow<PlannedRows>? {
        val plan = (b.bookingPlan ?: return null).filter { it.collection == SITE_BOOKINGS }
        return listenOrNone(if (plan.any { it is PlannedQuery.All }) live(SITE_BOOKINGS, "userId", ids) else plan.takeIf { personId == session.uid }.orEmpty())
    }

    private fun listenOrNone(queries: List<PlannedQuery>): Flow<PlannedRows> =
        if (queries.isEmpty()) flowOf(PlannedRows(emptyList(), fromCache = false, failedSources = 0)) else listener.listen(orgId, queries)

    /**
     * A person's own documents of [collection]: `userId ==` their users id ([ids]' first), and the [others] (their other
     * ids). The rules let a person, and their line manager, read them under the users id only, so another read that is
     * refused is no rows and never a failure ([PlannedQuery.Where.skipRefused]): web `listenPersonPayeClaims` /
     * `personTimesheetDocs`, iOS `listenPersonPayeClaims` / `PersonTimesheetLookup.gather`. The first read's refusal is one,
     * and so is any other error of any of them: the list may then miss some ([PlannedRows.missingNotRead]).
     */
    private fun underEveryId(collection: String, ids: List<String>, others: List<PlannedQuery> = emptyList()): Flow<PlannedRows> {
        val queries = (live(collection, "userId", ids) + others).mapIndexed { i, query -> if (i > 0 && query is PlannedQuery.Where) query.copy(skipRefused = true) else query }
        return combine(queries.map { listener.listen(orgId, listOf(it)) }) { parts ->
            PlannedRows(
                parts.flatMap { it.documents }.distinctBy(StoredDocument::id),
                fromCache = parts.any { it.fromCache },
                failedSources = parts.sumOf { it.failedSources },
                pendingWrites = parts.any { it.pendingWrites },
                serverAnswered = parts.all { it.serverAnswered },
            )
        }
    }

    /** Nothing from the server yet and nothing cached: may only mean "offline", never "none". */
    private fun cacheOnlyEmpty(rows: PlannedRows) = rows.fromCache && rows.documents.isEmpty() && rows.failedSources == 0

    /**
     * Builds a page from live [rows]. While a snapshot is cache-only and empty (see [cacheOnlyEmpty]) the page waits;
     * after [offlineWaitMs] it is built from it and shown offline. A server snapshot cancels the wait. As `ComplianceData`.
     * [kept]: the page as last built stands while its rows are read again, instead of "Loading" (known issue #632).
     */
    internal fun <S, T> Flow<S>.settled(rows: (S) -> List<PlannedRows>, kept: KeptPage<T>? = null, build: suspend (S, offline: Boolean) -> PayLoad<T>): Flow<PayLoad<T>> {
        fun shown(load: PayLoad<T>): PayLoad<T> {
            if (load is PayLoad.Ready) kept?.last = load
            return if (load is PayLoad.Loading) kept?.last ?: load else load
        }
        return transformLatest { value ->
            val all = rows(value)
            if (all.any(::cacheOnlyEmpty)) {
                emit(shown(PayLoad.Loading))
                delay(offlineWaitMs)
                emit(shown(build(value, true)))
            } else {
                emit(shown(build(value, all.any { it.failedSources > 0 })))
            }
        }
    }

    /**
     * One page's last answer, for one person and one range. Whenever the list of people or the organisation document changes
     * a page asks for its own rows again; the iPhone's page keeps its rows meanwhile, and so does this one. A timesheet's own page
     * does not use it: what is signed or exported is read again first.
     */
    internal class KeptPage<T> {
        @Volatile var last: PayLoad.Ready<T>? = null

        /** For a new visit, before it shows anything: the page as an earlier one left it, with what no longer holds taken off. */
        fun change(value: (T) -> T) {
            last = last?.let { it.copy(value = value(it.value)) }
        }
    }

    /** With the page as [kept] until this says something: a screen opened again would show it as it was left until then. */
    internal fun <T> Flow<PayLoad<T>>.after(kept: KeptPage<T>): Flow<PayLoad<T>> = onStart { kept.last?.let { emit(it) } }

    /** `payeRangeText({ start, end })` (iOS `OvertimeScreenSupport.rangeTitle`). */
    internal suspend fun rangeTitle(start: String, end: String): String? = engine.payeRangeText(start, end)

    /**
     * The private pay profiles the viewer may read ([RosterPayOverlay]), as the pages take them: a `privatePay` switch
     * nobody could read is not "off", and with it off the pay of somebody whose own company is another one is still read
     * here ([RosterPayProfiles.Read.kept]). Null [platformConfig]: could not be read.
     */
    private suspend fun payProfiles(b: Base): Flow<RosterPayProfiles> =
        platformConfig?.let { RosterPayOverlay(engine, listener, session, it, offlineWaitMs, unreadSwitchIsOff = false, visitorsToo = true).profiles(b.users, b.organization) }
            ?: flowOf(RosterPayProfiles.Unavailable(offline = false))

    /** What a page knows of one person's private pay (web `OwnPayStatus` / `personPayStatus`, iOS `PayOverlayLoad`). */
    private sealed interface PayRead {
        data object RulesUnavailable : PayRead
        data object Loading : PayRead

        /** [offline]: the server gave no answer and the phone holds no copy; false: an error or a refusal. */
        data class Failed(val offline: Boolean) : PayRead

        /**
         * [profile] null: none, or private pay is [off], and the users row counts as stored. [offline]: the phone's copy,
         * or an answer kept from before.
         */
        data class Known(val profile: JsonObject?, val offline: Boolean = false, val off: Boolean = false) : PayRead
    }

    /**
     * The last answer about each person's pay, by their own and former ids, for this session's organisation only (web
     * `lastGood`, iOS `ownPayOverlay.record`): it stands while the same person is read again, and when the server cannot
     * be asked. Only [payOf] reads it, so it decides what a page shows and is never signed, priced or exported from.
     */
    private val lastPay = ConcurrentHashMap<String, PayRead.Known>()

    /**
     * [person]'s pay profile ([OwnPayProfile]: their own id, else a login id they had before). The phone's copy counts
     * while the server cannot be asked, as on the iPhone: for showing only, and never as "no profile". While it is read
     * again [lastPay] stands; a refusal drops it.
     */
    private fun payOf(b: Base, person: JsonObject): Flow<PayRead> = flow {
        val key = "${person.text("id")}|${person["formerUserIds"]}"
        fun keep(known: PayRead.Known): PayRead = known.also { lastPay[key] = it }
        fun unanswered(): PayRead = lastPay[key]?.copy(offline = true) ?: PayRead.Failed(offline = true)
        emitAll(payProfiles(b).transformLatest { state ->
            when (state) {
                RosterPayProfiles.RulesUnavailable -> emit(PayRead.RulesUnavailable)
                RosterPayProfiles.Off -> emit(keep(PayRead.Known(null, off = true)))
                RosterPayProfiles.SwitchLoading -> emit(lastPay[key] ?: PayRead.Loading)
                RosterPayProfiles.Loading -> {
                    // Private pay is on now: "it was off" says nothing about anybody any more.
                    lastPay.values.removeAll { it.off }
                    emit(lastPay[key] ?: PayRead.Loading)
                }
                is RosterPayProfiles.Unavailable -> {
                    if (!state.phoneOnly) lastPay.remove(key)
                    val cached = engine.personPayProfile(person, state.cached.values.toList())
                    emit(when {
                        cached == null -> PayRead.RulesUnavailable
                        cached.value != null -> keep(PayRead.Known(cached.value, offline = true))
                        state.phoneOnly -> unanswered()
                        else -> PayRead.Failed(offline = false)
                    })
                }
                is RosterPayProfiles.Read -> if (state.offFor(person.text("id"))) emit(keep(PayRead.Known(null, off = true)))
                else emitAll(OwnPayProfile(engine, listener, orgId).read(person, state).transformLatest { pay ->
                    when {
                        pay == null -> emit(PayRead.RulesUnavailable)
                        pay.loaded -> emit(keep(PayRead.Known(pay.profile)))
                        pay.refused || pay.failed -> { lastPay.remove(key); emit(PayRead.Failed(offline = false)) }
                        else -> {
                            emit(lastPay[key] ?: PayRead.Loading)
                            delay(offlineWaitMs)
                            emit(unanswered())
                        }
                    }
                })
            }
        })
    }.map { read -> if (read is PayRead.Known) known(person, read) else read }.distinctUntilChanged()

    /** [read], or a failed one when [person] has a change of employment type whose day no calendar has (web `ownPayRecord`, 1.190.0). */
    private suspend fun known(person: JsonObject, read: PayRead.Known): PayRead = when (engine.payTypeUnread(listOf(person to read.profile), zone)?.single()) {
        null -> PayRead.RulesUnavailable
        true -> PayRead.Failed(offline = false)
        false -> read
    }

    /**
     * [page] with [person]'s pay profile, for a rule that reads a pay type: once private pay is on the users row holds
     * none and every rule would take them for self-employed (RULEBOOK §8; web `withOwnPay` and `payStatusOf`, iOS
     * `currentUserWithPay` and the roster overlay). It waits while the profile is read, and is [failed] when it could
     * not be: never decided from the bare row. [withPay] lays the profile over a row.
     */
    internal fun <T> withPayProfile(b: Base, person: JsonObject, failed: T, page: suspend (profile: JsonObject?) -> Flow<PayLoad<T>>): Flow<PayLoad<T>> =
        payOf(b, person).flatMapLatest { read ->
            when (read) {
                PayRead.RulesUnavailable -> flowOf(PayLoad.RulesUnavailable)
                PayRead.Loading -> flowOf(PayLoad.Loading)
                is PayRead.Failed -> flowOf(PayLoad.Ready(failed, b.offline))
                is PayRead.Known -> page(read.profile).map { if (read.offline && it is PayLoad.Ready) it.copy(offline = true) else it }
            }
        }

    /** [row] as the rules read a pay type, with [profile] laid over it (`overlayPayProfile`). Null: no rulebook answer. */
    internal suspend fun withPay(row: JsonObject, profile: JsonObject?): JsonObject? =
        OwnTimesheetLabour.timesheetPerson(row).let { if (profile == null) it else engine.overlayPayProfile(it, profile) }

    internal fun isMe(personId: String): Boolean = personId.equals(session.uid, ignoreCase = true)
    private fun payFailed(personId: String) = if (isMe(personId)) PayFailed.OWN else PayFailed.THEIRS

    /**
     * [page] once the viewer may see [personId]'s overtime, else [hidden]. Their own waits for their own pay
     * ([withPayProfile], [failed] when it could not be read), since `overtimeHubAccess` reads their pay type.
     */
    internal fun <T> overtimeOf(b: Base, personId: String, hidden: T, failed: T, page: suspend () -> Flow<PayLoad<T>>): Flow<PayLoad<T>> {
        suspend fun ask(profile: JsonObject?): Flow<PayLoad<T>> = when (canSeeOvertimeOf(b, personId, profile)) {
            null -> flowOf(PayLoad.RulesUnavailable)
            false -> flowOf(PayLoad.Ready(hidden, b.offline))
            true -> page()
        }
        return if (isMe(personId)) withPayProfile(b, session.user, failed, ::ask) else flow { emitAll(ask(null)) }
    }

    /**
     * The viewer may see [personId]'s overtime, expenses and price work ranges here: themselves when `overtimeHubAccess`
     * gives `mine`, anyone else `overtimeUserSubjects` lists (iOS `OvertimeRangesView.visible`, web `OvertimeScreen`).
     * [ownProfile]: the viewer's own pay profile, asked for on their own page only. Null when the rules gave no answer.
     */
    private suspend fun canSeeOvertimeOf(b: Base, personId: String, ownProfile: JsonObject?): Boolean? {
        if (isMe(personId)) {
            val access = engine.overtimeHubAccess(withPay(session.user, ownProfile) ?: return null, b.users) ?: return null
            if (access.flag("mine") == true) return true
        }
        val subjects = engine.overtimeUserSubjects(session.user, b.users) ?: return null
        return subjects.any { it.equals(personId, ignoreCase = true) }
    }

    // MARK: - Timesheets

    /** A stored sheet as the queue reads it (`UserTimesheetQueueSheet`), with its version. */
    internal data class Sheet(val documentId: String, val baseDocumentId: String, val userId: String, val start: String, val end: String, val revision: Int, val exported: Boolean, val data: JsonObject)

    /** The latest version of each stored pay run among [documents], with its day keys (`timesheetStoredStartDayKey`). */
    private suspend fun sheets(documents: List<StoredDocument>, base: Base): List<Sheet>? {
        // Documents that are not timesheets are left out by the rulebook (`timesheetVersionsForPeriod`).
        return sheetsOf(engine.latestTimesheetVersions(documents) ?: return null, base)
    }

    /** The versions the rulebook gave (`timesheetVersionsForPeriod`), each with its pay run's days. */
    private suspend fun sheetsOf(versions: List<JsonObject>, base: Base): List<Sheet>? {
        val datas = versions.map { it["data"] as? JsonObject ?: JsonObject(emptyMap()) }
        val starts = engine.timesheetStoredDayKeys(datas.map { it["weekStart"] }, zone) ?: return null
        val ends = engine.timesheetStoredDayKeys(datas.map { it["weekEnd"] }, zone) ?: return null
        return versions.mapIndexedNotNull { i, version ->
            val data = datas[i]
            val start = data.text("weekStartKey")?.takeIf(String::isNotBlank) ?: starts[i].takeIf(String::isNotBlank) ?: return@mapIndexedNotNull null
            val storedEnd = data.text("weekEndKey")?.takeIf(String::isNotBlank) ?: ends[i].takeIf(String::isNotBlank)
            val period = engine.resolveTimesheetPeriod(start, storedEnd, base.run.startDayKey, base.run.endDayKey) ?: return null
            Sheet(
                documentId = version.text("documentId") ?: return null,
                baseDocumentId = version.text("baseDocumentId") ?: return null,
                userId = data.text("userId").orEmpty(),
                start = period.text("startDayKey") ?: return null,
                end = period.text("endDayKey") ?: return null,
                revision = (version["revision"] as? JsonPrimitive)?.intOrNull ?: 0,
                exported = (version["exported"] as? JsonPrimitive)?.booleanOrNull == true,
                data = data,
            )
        }
    }

    /** Whose [sheet] is: the id it is stored under, or with none the one its document id names. */
    private suspend fun storedUnder(sheet: Sheet) = sheet.userId.trim().ifEmpty { engine.timesheetDocumentSubjectId(sheet.documentId).orEmpty() }

    /** A person's stored sheets; [whole]: as the server gave them, so a pay run without one has none. */
    internal data class FiledSheets(val sheets: List<Sheet>, val whole: Boolean)

    /**
     * The sheets filed under any id [personId] goes by (`personIdSet`, web `timesheetMemberIds`), for a notice that names one
     * of their pay runs. An id whose sheets are not this viewer's to read has none. Null: they could not be read, which is
     * never "none", or the rulebook gave no answer.
     */
    internal suspend fun sheetsFiledUnder(personId: String): FiledSheets? {
        val b = (base.first { it !is PayLoad.Loading } as? PayLoad.Ready)?.value ?: return null
        val person = b.users.firstOrNull { it.text("id").equals(personId, ignoreCase = true) } ?: JsonObject(mapOf("id" to JsonPrimitive(personId)))
        val ids = (listOf(personId) + (engine.personIdSet(person, JsonArray(b.users)) ?: return null)).distinct()
        val queries = ids.map { PlannedQuery.Where("settings", "userId", "==", listOf(it), skipRefused = true) }
        // The phone's own copy may hold only some of them: it counts once the server has not answered in time.
        var held: PlannedRows? = null
        val rows = withTimeoutOrNull(offlineWaitMs) { listener.listen(orgId, queries).onEach { held = it }.first { !it.fromCache || it.failedSources > 0 } } ?: held
        return rows?.takeUnless { it.failedSources > 0 || cacheOnlyEmpty(it) }?.let { FiledSheets(sheets(it.documents, b) ?: return null, whole = !it.fromCache) }
    }

    private fun sheetJson(sheet: Sheet, change: JsonObject?) = JsonObject(buildMap {
        put("userId", JsonPrimitive(sheet.userId))
        put("startDayKey", JsonPrimitive(sheet.start))
        put("endDayKey", JsonPrimitive(sheet.end))
        put("data", sheet.data)
        put("documentId", JsonPrimitive(sheet.documentId))
        change?.let { put("bookingsChange", it) }
    })

    private val teamFacts = TeamTimesheetFacts(engine, org, session, listener)
    private val figures = FigureReads(engine)

    /**
     * User Timesheets: `userTimesheetQueue` over the stored sheets of everyone `exportedTimesheetHistorySubjects` lists
     * (it holds every `userTimesheetSubjects` person), read under their `personIdSet` ids, for an admin also by recent pay
     * run, and every exported sheet of the company ([TeamTimesheetReads]). The Exported list is the exported versions of
     * those people and, for an admin, of people who have left ("Former: …", "Unknown person · …"). The lists show as soon as
     * the sheets are read; once the bookings and the pay are too, a signed sheet whose bookings changed moves to the list
     * the rulebook then says and each row has its figures ([TeamTimesheetFacts]).
     */
    val userTimesheets: Flow<PayLoad<UserTimesheets>> = base.then { b ->
        val input = JsonObject(mapOf("viewer" to b.timesheetViewer, "members" to JsonArray(b.members)))
        val exportedSubjects = engine.exportedTimesheetHistorySubjects(input) ?: return@then flowOf(PayLoad.RulesUnavailable)
        val subjectRows = exportedSubjects.mapNotNull { row -> row.text("userId")?.let { id -> b.user(id) ?: JsonObject(mapOf("id" to JsonPrimitive(id))) } }
        val idSets = engine.personIdSets(subjectRows, b.users) ?: return@then flowOf(PayLoad.RulesUnavailable)
        // The person each id is theirs: the subject the rulebook listed it under (first listed wins).
        val owner = HashMap<String, String>()
        subjectRows.forEachIndexed { i, row -> (idSets[i] + listOfNotNull(row.text("id"))).forEach { id -> owner.putIfAbsent(id.lowercase(), row.text("id")!!) } }
        val seesEvery = engine.seesEveryUserTimesheet(b.role) ?: return@then flowOf(PayLoad.RulesUnavailable)
        val ids = (idSets.flatten() + subjectRows.mapNotNull { it.text("id") }).distinct()
        // Whoever sees every timesheet also reads the recent pay runs whole, and who has left (web: the same people).
        val recent = if (!seesEvery) emptyList() else TeamTimesheetReads.recentRuns(engine, b, zone) ?: return@then flowOf(PayLoad.RulesUnavailable)
        val read = combine(listener.listen(orgId, TeamTimesheetReads.queries(ids, recent.map { it.first })), if (seesEvery) formerPeople() else flowOf(null)) { rows, former -> rows to former }
            .distinctUntilChanged()
            .settled({ listOf(it.first) }) { rows, offline -> PayLoad.Ready(rows, offline) }
        combine(read, teamFacts.reads(b, payProfiles(b))) { sheets, bookings -> sheets to bookings }.mapLatest { (sheets, bookings) ->
            when (sheets) {
                PayLoad.Loading -> PayLoad.Loading
                PayLoad.RulesUnavailable -> PayLoad.RulesUnavailable
                is PayLoad.Ready -> buildQueue(sheets.value.first, sheets.value.second, bookings, b, input, owner, seesEvery, sheets.offline)
            }
        }
    }.distinctUntilChanged()

    /**
     * The organisation's deleted people (`parseFormerPersonDocument`), for the names of their old sheets. Refused, failed
     * or slow, it is an empty list and those rows read "Unknown person · …", as web and iOS.
     */
    private fun formerPeople(): Flow<List<JsonObject>> = flow {
        val collection = engine.textConstant("DELETED_PEOPLE_COLLECTION")
        if (collection == null) { emit(emptyList()); return@flow }
        val read = listener.listen(orgId, listOf(PlannedQuery.All(collection))).map<PlannedRows, PlannedRows?> { it }.onStart { emit(null) }
        emitAll(combine(read, waited()) { rows, waited ->
            if (rows == null || cacheOnlyEmpty(rows)) { if (waited) emptyList() else null } else engine.parseFormerPeople(rows.documents).orEmpty()
        }.filterNotNull())
    }.distinctUntilChanged()

    /** Someone who has left, as the Exported list names them. */
    private data class Leaver(val name: String, val left: LeftPerson)

    /**
     * [former]: the deleted people's records when the viewer is an admin, who also sees the exported sheets of people
     * nobody in the organisation goes by any more; null for everyone else.
     */
    private suspend fun buildQueue(
        rows: PlannedRows, former: List<JsonObject>?, bookings: TeamBookings, b: Base, input: JsonObject, owner: Map<String, String>, seesEvery: Boolean, offline: Boolean,
    ): PayLoad<UserTimesheets> {
        val unavailable = PayLoad.RulesUnavailable
        // Whose each sheet is, in any letter case. The company-wide reads bring sheets of people who are not on this
        // viewer's list: those are left out here.
        val sheets = (sheets(rows.documents, b) ?: return unavailable).mapNotNull { sheet ->
            val under = storedUnder(sheet)
            if (under.lowercase() in owner) sheet.copy(userId = under) else null
        }
        if (sheets.isNotEmpty() && bookings is TeamBookings.RulesUnavailable) return unavailable
        val live = bookings as? TeamBookings.Ready
        fun team(sheet: Sheet, person: String) = TeamSheet(sheet.documentId, sheet.data, sheet.start, sheet.end, person)
        val changes = if (sheets.isEmpty()) emptyMap() else {
            val scanFrom = teamFacts.scanFrom(b) ?: return unavailable
            sheets.map { it.start }.filter { it >= scanFrom }.minOrNull()?.let { needBookings("team", it) }
            live?.let { ready -> teamFacts.changes(b, ready, sheets.map { team(it, owner.getValue(it.userId.lowercase())) }, scanFrom) ?: return unavailable }.orEmpty()
        }
        val queue = engine.userTimesheetQueue(JsonObject(input + mapOf(
            "members" to JsonArray(live?.withEmployment(b.members) ?: b.members),
            "sheets" to JsonArray(sheets.map { sheetJson(it, changes[it.documentId]) }), "timeZone" to JsonPrimitive(zone),
        ))) ?: return unavailable
        val exportedList = ExportedTimesheets(engine)
        val chains = exportedList.chains(rows.documents) ?: return unavailable
        // Per pay run its latest exported version, with whose it is. A sheet of nobody on the list is left out, but an
        // admin also sees one whose person nobody in the organisation goes by any more.
        val leavers = HashMap<String, Leaver>()
        var everyId: Set<String>? = null
        val exportedSheets = (sheetsOf(chains.map { it.shown }, b) ?: return unavailable).mapNotNull { sheet ->
            val under = storedUnder(sheet)
            owner[under.lowercase()]?.let { return@mapNotNull sheet to it }
            // Nobody is called unknown before the whole roster has arrived.
            if (former == null || !b.rosterLoaded || under.isEmpty()) return@mapNotNull null
            val known = everyId ?: (engine.personIdSets(b.users, b.users) ?: return unavailable).flatten().plus(b.users.mapNotNull { it.text("id") })
                .map(String::lowercase).toSet().also { everyId = it }
            if (under.lowercase() in known) return@mapNotNull null
            if (under !in leavers) leavers[under] = leaver(under, former) ?: return unavailable
            sheet to under
        }
        val labels = HashMap<String, String>()
        if (seesEvery) {
            val people = (queue.mapNotNull { it.text("personId") } + exportedSheets.map { it.second }).distinct() - leavers.keys
            val found = engine.lineManagerLabels(people.map { b.user(it) ?: JsonObject(mapOf("id" to JsonPrimitive(it))) }, b.users) ?: return unavailable
            people.forEachIndexed { i, id -> labels[id] = found[i] }
        }
        val listed = queue.mapNotNull { row ->
            val index = (row["sheetIndex"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
            val sheet = sheets.getOrNull(index) ?: return@mapNotNull null
            val person = row.text("personId") ?: return@mapNotNull null
            SheetRow(
                key = row.text("key") ?: sheet.documentId,
                documentId = sheet.documentId,
                personId = person,
                name = name(b.user(person), person),
                startDayKey = row.text("startDayKey") ?: sheet.start,
                endDayKey = row.text("endDayKey") ?: sheet.end,
                bucket = row.text("bucket") ?: return unavailable,
                revisionLabel = engine.timesheetRevisionLabel(sheet.revision) ?: return unavailable,
                lineManager = labels[person],
            )
        }
        // Money (the versions' totals, a row's price work and expenses) only where the viewer may see the person's pay, as on the sheet itself.
        val waiting = listed.filter { it.bucket == "awaiting" || it.bucket == "signed" }
        // Everybody together, not a question to the rules for each person (known issue #1421).
        val moneyOf = (exportedSheets.map { it.second } + waiting.map { it.personId }).distinct()
        val mayPay = engine.maySeePayOfEach(session, moneyOf.map { b.user(it) ?: JsonObject(mapOf("id" to JsonPrimitive(it))) }, b.users, "timesheetReview")
            ?: return unavailable
        val paid = moneyOf.filterIndexed { i, _ -> mayPay[i] }.toSet()
        val byDocument = sheets.associateBy { it.documentId }
        val figures = if (live == null || b.currency == null) emptyMap() else {
            val shown = waiting.filter { it.personId in paid }.map { team(byDocument.getValue(it.documentId), it.personId) }
            teamFacts.figures(b, live, shown, b.currency) ?: return unavailable
        }
        // An exported pay run whose bookings changed since (`timesheetRevisionDue`): its latest version is the one read above.
        val changed = chains.filter { changes[it.shown.text("documentId")] != null }
        val due = engine.timesheetRevisionsDue(changed.map { JsonArray(it.versions) to changes[it.shown.text("documentId")] }) ?: return unavailable
        val dueIds = changed.filterIndexed { i, _ -> due[i] }.mapNotNull { it.shown.text("documentId") }.toSet()
        val dueText = if (dueIds.isEmpty()) null else engine.textConstant("TIMESHEET_REVISION_DUE_STATUS") ?: return unavailable
        val shownIds = exportedSheets.filter { it.second in paid }.map { it.first.documentId }.toSet()
        val versions = b.currency?.let { currency ->
            exportedList.versions(chains.filter { it.shown.text("documentId") in shownIds }, currency) ?: return unavailable
        }.orEmpty()
        val fieldsOfEach = engine.parseTimesheetStatusFieldsEach(exportedSheets.map { it.first.data }) ?: return unavailable
        val exported = exportedSheets.zip(fieldsOfEach) { (sheet, person), fields ->
            val row = b.user(person)
            SheetRow(
                key = sheet.documentId,
                documentId = sheet.documentId,
                personId = person,
                name = leavers[person]?.name ?: name(row, person),
                startDayKey = sheet.start,
                endDayKey = sheet.end,
                bucket = "exported",
                revisionLabel = engine.timesheetRevisionLabel(sheet.revision) ?: return unavailable,
                // iOS: "Line manager: —" for someone who has left.
                lineManager = if (seesEvery && person in leavers) "—" else labels[person],
                exportedAtMs = (fields["exportedAtMs"] as? JsonPrimitive)?.doubleOrNull,
                versions = versions[sheet.documentId].orEmpty(),
                left = leavers[person]?.left,
                // iOS and web name a stand-in by its first name, so a search for "Former" finds it.
                firstName = leavers[person]?.name ?: row?.text("firstName").orEmpty(),
                surname = row?.text("surname").orEmpty(),
                email = row?.text("email").orEmpty(),
                updateDue = dueText.takeIf { sheet.documentId in dueIds },
            )
        }.let { exportedList.withPeriodTexts(it) ?: return unavailable }
            .sortedByDescending { it.exportedAtMs ?: Double.NEGATIVE_INFINITY } // Display order only: newest export first, as iOS.
        val runs = exportedList.runs(b.invoicing, b.organization, exported, b.today, zone) ?: return unavailable
        val rowsShown = waiting.map { it.copy(figures = figures[it.documentId]) }
        return PayLoad.Ready(
            UserTimesheets(b.today, seesEvery, rowsShown.filter { it.bucket == "awaiting" }, rowsShown.filter { it.bucket == "signed" }, exported, runs, b.run),
            offline = b.offline || offline || (sheets.isNotEmpty() && (bookings as? TeamBookings.Waiting)?.failed == true),
            // Known issue 1410. Without the list of people nobody's sheet is listed either.
            unread = if (waiting.isEmpty() && exported.isEmpty()) rows.notRead() ?: b.rosterUnread else null,
        )
    }

    /** `formerPersonForId` over the deleted people: "Former: Jane Smith", else "Unknown person · 6A9632BA" (iOS `PersonTimesheetLookup.unresolvedPerson`). */
    private suspend fun leaver(id: String, former: List<JsonObject>): Leaver? {
        val record = (engine.formerPersonForId(id, former) ?: return null).value
        if (record != null) return Leaver(engine.formerPersonLabel(record.text("displayName").orEmpty()) ?: return null, LeftPerson(engine.textConstant("FORMER_PERSON_CHIP") ?: return null))
        val unknown = engine.textConstant("UNKNOWN_BOOKING_PERSON_LABEL") ?: return null
        val hint = engine.bookingPersonIdHint(id) ?: return null
        return Leaver(if (hint.isEmpty()) unknown else "$unknown · $hint", LeftPerson(chip = null))
    }

    /**
     * The Timesheets landing: the current run, which tiles show (`showsMyTimesheets`, `canOpenUserTimesheets`,
     * `overtimeHubAccess`), the counts, and whether one of the viewer's own signed sheets changed. It never waits for the last two.
     */
    val landing: Flow<PayLoad<TimesheetsLanding>> = base.then { b -> payOf(b, session.user).flatMapLatest { pay -> landing(b, pay) } }.distinctUntilChanged()

    /**
     * While the viewer's own pay is not known, My Timesheets is not decided (web: `me` is null; iOS `ownPayReady`), the
     * overtime button is asked with the bare row (web `withOwnPay`), and [TimesheetsLanding.ownPay] says so.
     */
    private suspend fun landing(b: Base, pay: PayRead): Flow<PayLoad<TimesheetsLanding>> {
        val known = pay as? PayRead.Known
        val offline = b.offline || known?.offline == true
        val me = if (pay == PayRead.RulesUnavailable) null else withPay(session.user, known?.profile)
        val loading = engine.textConstant("TIMESHEET_EXPORT_PAY_LOADING_MESSAGE")
        if (me == null || loading == null) return flowOf(PayLoad.RulesUnavailable)
        val input = JsonObject(mapOf("viewer" to b.timesheetViewer, "members" to JsonArray(b.members), "rosterLoading" to JsonPrimitive(false)))
        val showsUsers = engine.canOpenUserTimesheets(input)
        val showsMine = if (known == null) false else engine.showsMyTimesheets(me, b.run.startDayKey, b.run.endDayKey, zone)
        val seesEvery = engine.seesEveryUserTimesheet(b.role)
        val overtime = engine.overtimeHubAccess(me, b.users)
        val label = engine.textConstant("OVERTIME_HUB_LABEL")
        if (showsUsers == null || showsMine == null || seesEvery == null || overtime == null || label == null) return flowOf(PayLoad.RulesUnavailable)
        fun flag(name: String) = overtime.flag(name) == true
        // iOS `paymentDateLine`: the days of the month in `specific_dates`, else the weekday (`capitalizeTimesheetWeekday`).
        // No day chosen yet: no line, not "Paid on day" with nothing after it.
        val payDay = if (b.invoicing.text("paymentDateMode") == "specific_dates") {
            PayDay(days = (b.invoicing["paymentDates"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) }).takeIf { it.days.isNotEmpty() }
        } else {
            PayDay(weekday = engine.capitalizeTimesheetWeekday(b.invoicing.text("recurringPaymentDay").orEmpty()) ?: return flowOf(PayLoad.RulesUnavailable))
        }
        val landing = TimesheetsLanding(
            run = b.run,
            note = b.invoicing.text("noteToUsers")?.takeIf(String::isNotBlank),
            showsMine = showsMine,
            showsUsers = showsUsers,
            seesEvery = seesEvery,
            overtimeButton = flag("showButton"),
            overtimeMine = flag("mine"),
            overtimeUsers = flag("users"),
            overtimeLabel = label,
            payDay = payDay,
            awaiting = null, signed = null, exported = null,
            ownPay = if (known != null) null else OwnPayWait(failed = pay is PayRead.Failed, loadingText = loading, offline = (pay as? PayRead.Failed)?.offline == true),
        )
        val counted: Flow<PayLoad<TimesheetsLanding>> = if (!showsUsers) flowOf(PayLoad.Ready(landing, offline)) else userTimesheets.map { queue ->
            when (queue) {
                // Lists that were not read have no figures ("–"), as while they load: never 0.
                is PayLoad.Ready -> if (queue.unread != null) PayLoad.Ready(landing, offline || queue.offline)
                else PayLoad.Ready(landing.copy(awaiting = queue.value.awaiting.size, signed = queue.value.signed.size, exported = queue.value.exported.size), offline || queue.offline)
                PayLoad.RulesUnavailable -> PayLoad.RulesUnavailable
                PayLoad.Loading -> PayLoad.Ready(landing, offline)
            }
        }
        if (!showsMine) return counted
        return combine(counted, myTimesheets.onStart { if (myTimesheets.replayCache.isEmpty()) emit(PayLoad.Loading) }) { page, mine ->
            when {
                page !is PayLoad.Ready || mine == PayLoad.Loading -> page
                mine is PayLoad.Ready -> PayLoad.Ready(page.value.copy(mineChange = mine.value.newestChange), page.offline || mine.offline)
                else -> PayLoad.RulesUnavailable
            }
        }
    }

    /**
     * My Timesheets: the person's stored sheets under every id they go by (`userId ==` each `personIdSet` id, as iOS
     * `listPersonTimesheetStates`, a refused other id left out: [underEveryId]), the latest version of each run and one sheet
     * for each run ([onePerRun]), bucketed by `timesheetListBucket`, and every earlier pay run with no sheet yet
     * ([buildMine]). An admin's list also has their sheets an old build stored without `userId` ([sheetsByDocumentId]), as
     * web and iOS. The list waits for the person's own pay
     * ([payOf]), as [landing] does, and not for their bookings: those are read once, over the signed sheets of the last
     * six pay runs ([OwnSheets.span]), and a row whose bookings changed then says so ([OwnSheetChanges]). Bookings nobody
     * could read leave every row as it is stored. Shared: the landing's triangle and the list are one read and one answer.
     * While the people, the organisation or the day change, the page stands as it was until its rows are read again ([KeptMine]).
     */
    val myTimesheets: SharedFlow<PayLoad<MyTimesheets>> = mineKept().startedAgain(listener.retryAsks) { it == PayLoad.RulesUnavailable }.shareIn(scope, sharing, 1)

    /**
     * What My Timesheets last showed and the bookings it was worked out from, for this session's person and organisation
     * only: they stand while the same is read again (known issue #632), never over a refusal, no rulebook answer, an own pay
     * that is not known any more, or another pay [profile].
     */
    private class KeptMine {
        @Volatile var page: PayLoad.Ready<MyTimesheets>? = null
        @Volatile var bookings: SheetBookings? = null

        /** The signed sheets as they were when [bookings] answered, by document id. */
        @Volatile var checked: Map<String, JsonObject> = emptyMap()

        /**
         * The server has given all their sheets once, or [RUN_WAIT_MS] went by without them: from then on the run is said from
         * what the phone has ([MyTimesheets.runUnsure]), so nobody waits again on the way back from a timesheet.
         */
        @Volatile var runSettled = false
        var profile: JsonObject? = null

        fun clear() { page = null; bookings = null }
    }

    private fun mineKept(): Flow<PayLoad<MyTimesheets>> {
        val kept = KeptMine()
        val pages = myTimesheets(kept).map { load ->
            if (load == PayLoad.RulesUnavailable) kept.clear()
            if (load == PayLoad.Loading) kept.page ?: load else load
        }
        val waited = flow {
            emit(Unit)
            if (kept.runSettled) return@flow
            delay(RUN_WAIT_MS)
            kept.runSettled = true
            emit(Unit)
        }
        return combine(pages, waited) { load, _ -> if (kept.runSettled && load is PayLoad.Ready && load.value.runUnsure) load.copy(load.value.copy(runUnsure = false)) else load }.distinctUntilChanged()
    }

    private fun myTimesheets(kept: KeptMine): Flow<PayLoad<MyTimesheets>> = base.then { b ->
        val ids = (b.timesheetViewer["aliasIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
        val current = engine.timesheetDocumentId(session.uid, b.run.startDayKey, zone) ?: return@then flowOf(PayLoad.RulesUnavailable)
        val selfSigned = selfSigned(listOf(session.user), b.organization)?.single() ?: return@then flowOf(PayLoad.RulesUnavailable)
        val own = (listOf(session.uid) + ids).distinct()
        val byDocumentId = sheetsByDocumentId(own) ?: return@then flowOf(PayLoad.RulesUnavailable)
        val payLoading = engine.textConstant("TIMESHEET_EXPORT_PAY_LOADING_MESSAGE") ?: return@then flowOf(PayLoad.RulesUnavailable)
        val span = MutableStateFlow<Pair<String, String>?>(null)
        val stored = underEveryId("settings", own, others = byDocumentId)
            .distinctUntilChanged()
            .settled({ listOf(it) }) { rows, offline ->
                val theirs = sheetsOfPerson(rows.documents, own)?.let { ownSheets(it, b, selfSigned) } ?: return@settled PayLoad.RulesUnavailable
                span.value = theirs.span
                if (rows.missingNotRead() == null) kept.runSettled = true
                PayLoad.Ready(theirs, offline, unread = rows.notRead())
            }
            .onStart { emit(PayLoad.Loading) }
        val bookings = span.flatMapLatest { days ->
            if (days == null || platformConfig == null) flowOf<PayLoad<SheetBookings?>>(PayLoad.Loading)
            else sheetBookings(b, days.first, days.second).onStart { emit(PayLoad.Loading) }
        }.distinctUntilChanged()
        combine(payOf(b, session.user), stored, bookings) { pay, sheets, read -> Triple(pay, sheets, read) }.mapLatest { (pay, sheets, read) ->
            when {
                pay == PayRead.RulesUnavailable || sheets == PayLoad.RulesUnavailable || read == PayLoad.RulesUnavailable -> PayLoad.RulesUnavailable
                pay !is PayRead.Known -> {
                    kept.clear()
                    PayLoad.Ready(MyTimesheets(b.run, current, emptyList(), emptyList(), runUnsure = b.runsChanged && !kept.runSettled, ownPay = OwnPayWait(pay is PayRead.Failed, payLoading, (pay as? PayRead.Failed)?.offline == true)), b.offline)
                }
                sheets is PayLoad.Ready -> {
                    // Until the bookings answer again, or fail, the last ones say which sheets changed: only of a sheet that is
                    // still as it was then. One signed since is newer than those bookings, and waits for the new ones.
                    val held = (read as? PayLoad.Ready)?.also { answer ->
                        kept.bookings = answer.value
                        kept.checked = sheets.value.signed.associate { it.documentId to it.data }
                    }
                    val (last, checked) = kept.bookings to kept.checked
                    val live = { sheet: Sheet -> last?.takeIf { checked[sheet.documentId] == sheet.data } }
                    buildMine(sheets.value, b, current, selfSigned, pay.profile, live, sheets.offline || pay.offline || held?.offline == true)
                        .let { if (it is PayLoad.Ready) it.copy(it.value.copy(runUnsure = b.runsChanged && !kept.runSettled), unread = sheets.unread) else it }
                        .also { kept.page = it as? PayLoad.Ready; kept.profile = pay.profile }
                }
                else -> { if (kept.profile != pay.profile) kept.page = null; PayLoad.Loading }
            }
        }
    }

    /**
     * The viewer's bookings from [first] to [last], as their signed sheets are checked against them. Somebody who downloads
     * the company's whole collection (the plan of [Base.bookingPlan]) holds theirs in it, as User timesheets reads it, so
     * nothing is read again; anyone else's own reads have them. Loading until the bookings, their jobs and the pay are the
     * server's; null when a read failed.
     */
    private suspend fun sheetBookings(b: Base, first: String, last: String): Flow<PayLoad<SheetBookings?>> =
        if (b.bookingPlan.orEmpty().any { it is PlannedQuery.All && it.collection == LABOUR_BOOKINGS }) {
            needBookings("mine", first)
            teamFacts.reads(b, payProfiles(b)).map { read ->
                when (read) {
                    TeamBookings.RulesUnavailable -> PayLoad.RulesUnavailable
                    is TeamBookings.Waiting -> if (read.failed) PayLoad.Ready(null, offline = true) else PayLoad.Loading
                    is TeamBookings.Ready -> if (read.answered) PayLoad.Ready(SheetBookings(read.labour, read.site, read.jobs, read.from), offline = false) else PayLoad.Loading
                }
            }
        } else ownLabourReads(b, session.user, first, last).map { read ->
            when (read) {
                OwnLabourRead.RulesUnavailable -> PayLoad.RulesUnavailable
                is OwnLabourRead.Ready -> read.inputs.let {
                    when {
                        it.bookingsLoaded && it.payProfileLoaded -> PayLoad.Ready(SheetBookings(it.bookings, it.managerSiteBookings, it.jobs, from = first), offline = false)
                        it.bookingsFailed -> PayLoad.Ready(null, offline = true)
                        else -> PayLoad.Loading
                    }
                }
            }
        }

    /** The first day each list needs bookings from: the team's sheets and the viewer's own ask apart, and one never undoes the other. */
    private val neededFrom = ConcurrentHashMap<String, String>()

    private fun needBookings(list: String, dayKey: String) {
        if (neededFrom.put(list, dayKey) != dayKey) needDays(neededFrom.values.toList())
    }

    /**
     * The reads that find a sheet stored without `userId`: its document id names the person (`timesheet_{id}_…`). Asked for
     * by an admin only: the security rules refuse that list to everybody else while private pay is on, as it is for every
     * company (web `timesheetLookupPlan`, iOS `PersonTimesheetLookup.lookupPlan`). Null: no rulebook answer.
     */
    private suspend fun sheetsByDocumentId(ids: List<String>): List<PlannedQuery>? {
        if (session.permissionLevel != "admin") return emptyList()
        val prefix = engine.timesheetDocumentPrefix() ?: return null
        return ids.map { PlannedQuery.Where("settings", PlannedQuery.DOCUMENT_ID, PlannedQuery.ID_STARTS_WITH, listOf("$prefix${it}_"), skipRefused = true) }
    }

    /**
     * The [documents] of the person who goes by [ids]: a stored `userId` decides, so nobody else's is ever listed; one
     * without is whose its document id names (`timesheetDocumentSubjectId`). Web `personTimesheetDocs`, iOS
     * `PersonTimesheetLookup.documentsForPerson`.
     */
    private suspend fun sheetsOfPerson(documents: List<StoredDocument>, ids: List<String>): List<StoredDocument>? = documents.filter { document ->
        val owner = document.data.text("userId")?.trim()?.ifEmpty { null } ?: engine.timesheetDocumentSubjectId(document.id) ?: return null
        ids.any { it.equals(owner, ignoreCase = true) }
    }

    /**
     * The one of the person's [sheets] to list for each pay run (`ownTimesheetPerPeriod`, known issue #819). Somebody whose
     * login was replaced can have two, one under each login; the other one stays stored as it is. An empty one under the login
     * they use now gives way to a signed one under an older (1.190.0, point 22). One with no stored
     * `weekStart` counts as stored where its first day starts.
     */
    private suspend fun onePerRun(sheets: List<Sheet>): List<Sheet>? {
        if (sheets.isEmpty()) return sheets
        val stored = engine.documentInstantsMs(sheets.map { it.data["weekStart"] }) ?: return null
        val rows = sheets.mapIndexed { i, sheet ->
            JsonObject(mapOf(
                "documentId" to JsonPrimitive(sheet.documentId), "userId" to JsonPrimitive(storedUnder(sheet)),
                "weekStart" to JsonPrimitive(stored[i].value ?: engine.organizationDayStartMs(sheet.start, zone) ?: return null),
                "startDayKey" to JsonPrimitive(sheet.start), "endDayKey" to JsonPrimitive(sheet.end),
                "sheet" to asRead(sheet),
            ))
        }
        val byId = sheets.associateBy { it.documentId }
        return engine.ownTimesheetPerPeriod(rows, session.uid)?.map { byId[it.text("documentId")] ?: return null }
    }

    /** [sheet] as the rulebook's reader has it for `timesheetIsEmpty`: which version it is comes from its id. */
    private fun asRead(sheet: Sheet) = JsonObject(sheet.data + ("revision" to JsonPrimitive(sheet.revision)))

    /**
     * The person's stored sheets, one for each run, as rows in their stored state; [documents] are all of them. [signed]: the
     * ones somebody signed. [all]: also the sheets [onePerRun] leaves out. [opens]: for a run (its first and last day) with a
     * sheet under the login they use now, the one of theirs that opens ([ownSheet]) when one of them is listed. [own]: every sheet under that login. [scanFrom]: the first day of the last six
     * pay runs, whose bookings are checked for changes, and [span] the days from the first signed one among them to the end of
     * this pay run, so signing that one asks for nothing new; null when there is none.
     */
    private data class OwnSheets(
        val documents: List<StoredDocument>, val all: List<Sheet>, val own: List<Sheet>, val opens: Map<Pair<String, String>, String>,
        val sheets: List<Sheet>, val rows: List<SheetRow>, val signed: List<Sheet>, val scanFrom: String?, val span: Pair<String, String>?,
    ) {
        fun opening(row: SheetRow) = opens[row.startDayKey to row.endDayKey]?.let { row.copy(documentId = it) } ?: row
    }

    /** A stored [sheet] as a row in its stored state. */
    private suspend fun storedRow(sheet: Sheet, selfSigned: Boolean): SheetRow? {
        val bucket = engine.parseTimesheetStatusFields(sheet.data)?.let { engine.timesheetListBucket(it, !selfSigned) } ?: return null
        return ownRow(sheet.documentId, sheet.start, sheet.end, bucket, engine.timesheetRevisionLabel(sheet.revision) ?: return null)
    }

    private suspend fun ownSheets(documents: List<StoredDocument>, b: Base, selfSigned: Boolean): OwnSheets? {
        val all = sheets(documents, b) ?: return null
        val sheets = onePerRun(all) ?: return null
        val own = all.filter { storedUnder(it).equals(session.uid, ignoreCase = true) }
        // A run with a sheet under an older login only keeps that one (iOS `aliasSheetIds`, by the run's first and last day). So does
        // one that lists it in place of an empty one (1.190.0, point 22; web `loadOwnTimesheetDraft`): the one listed opens.
        val older = sheets.filterNot { storedUnder(it).equals(session.uid, ignoreCase = true) }.map { it.start to it.end }.toSet()
        val runs = own.map { it.start to it.end }.distinct()
        val opens = runs.zip(engine.timesheetDocumentIds(session.uid, runs.map { it.first }, zone) ?: return null).mapNotNull { (run, id) ->
            val sheet = (ownSheet(run.first, id, all, own) ?: return null).value ?: return@mapNotNull null
            if (run in older && engine.timesheetIsEmpty(asRead(sheet)) ?: return null) null else run to sheet.documentId
        }.toMap()
        val rows = sheets.map { storedRow(it, selfSigned) ?: return null }
        // iOS `SignedTimesheetChanges.isSigned`: a signature or the signed copy.
        val signed = sheets.filterIndexed { i, sheet -> rows[i].bucket != "unsigned" || sheet.data["weeklyReportOverride"] is JsonObject }
        val scanFrom = if (signed.isEmpty()) null else teamFacts.scanFrom(b) ?: return null
        val recent = signed.filter { scanFrom != null && it.start >= scanFrom }
        return OwnSheets(documents, all, own, opens, sheets, rows, signed, scanFrom, if (recent.isEmpty()) null else recent.minOf { it.start } to maxOf(b.run.endDayKey, recent.maxOf { it.end }))
    }

    /**
     * The person's sheet of the pay run that starts on [start], as the iPhone opens it (`loadTimesheetVersionChain`): the one under
     * [todays] id (its latest version), else the one an older build filed under another ([olderSheet]). Looked for among [all] of them
     * by id, and among their [own] by the day. Its value is null when there is none; null: no rulebook answer.
     */
    private suspend fun ownSheet(start: String, todays: String, all: List<Sheet>, own: List<Sheet>): Answered<Sheet>? =
        all.firstOrNull { it.baseDocumentId == todays }?.let { Answered(it) } ?: engine.olderSheet(start, own)

    private fun ownRow(documentId: String, start: String, end: String, bucket: String, revisionLabel: String) =
        SheetRow("$start|$end|$documentId", documentId, session.uid, name(session.user), start, end, bucket, revisionLabel)

    /**
     * [held]'s rows with what the rulebook says of each one's booking change. A sheet with late extras waits for the line
     * manager again; anything else keeps its stored state beside the change's own words, as iOS `pastSubtitle`.
     * [live]: the bookings a signed sheet is checked against; null while there are none to check it against.
     */
    private suspend fun withChanges(held: OwnSheets, b: Base, selfSigned: Boolean, profile: JsonObject?, live: (Sheet) -> SheetBookings?): List<SheetRow>? {
        val scanFrom = held.scanFrom ?: return held.rows
        val facts = OwnSheetChanges(engine, session)
        val (checked, waiting) = held.signed.partition { live(it) != null }
        val changes = listOf(checked, waiting).filter { it.isNotEmpty() }.map { sheets ->
            facts.changes(b, sheets.map { StoredDocument(it.documentId, it.data) }, live(sheets.first()), profile, scanFrom) ?: return null
        }.fold(emptyMap<String, JsonObject>()) { all, some -> all + some }
        if (changes.isEmpty()) return held.rows
        val chains = engine.timesheetVersionsForPeriod(held.documents.map { it.id to it.data }) ?: return null
        return held.rows.mapIndexed { i, row ->
            val change = changes[row.documentId] ?: return@mapIndexed row
            val told = facts.told(row.documentId, row.bucket == "exported", change, chains) ?: return null
            val fields = engine.parseTimesheetStatusFields(held.sheets[i].data) ?: return null
            val bucket = engine.timesheetListBucket(fields, !selfSigned, change) ?: return null
            row.copy(bucket = if (bucket == "awaiting") bucket else row.bucket, change = told.value)
        }
    }

    /**
     * The runs are the rulebook's (`selectableTimesheetPaymentRunPeriods`, iOS `TimesheetPayrollPolicy.selectablePayPeriods`):
     * the organisation's runs, the ones of a schedule it had before, and those of the person's stored sheets, so a run
     * nobody opened yet can be opened, checked and signed. One without a sheet is listed as an empty one and opens under
     * the id the sheet will have, unless they were PAYE on every day of it: they have no timesheet for that run
     * (`showsMyTimesheets`, RULEBOOK §8, 1.11.0). [profile]: their private pay, which holds the pay type. The card on top is
     * the organisation's run now, or the listed one that holds today when a stored sheet of an earlier setting holds some of
     * that run's days (1.204.0).
     */
    private suspend fun buildMine(
        held: OwnSheets, b: Base, current: String, selfSigned: Boolean, profile: JsonObject?, live: (Sheet) -> SheetBookings?, offline: Boolean,
    ): PayLoad<MyTimesheets> {
        val unavailable = PayLoad.RulesUnavailable
        val stored = withChanges(held, b, selfSigned, profile, live) ?: return unavailable
        val now = b.run.startDayKey to b.run.endDayKey
        val covered = stored.map { it.startDayKey to it.endDayKey }.distinct()
        val runs = engine.selectableTimesheetPaymentRunPeriods(b.invoicing, covered, b.today, zone) ?: return unavailable
        val listed = runs.map { (it.text("startDayKey") ?: return unavailable) to (it.text("endDayKey") ?: return unavailable) }
        // Back to the day the organisation was made; a run with a sheet is in [covered] and always listed.
        val without = (ExportedTimesheets.since(engine, listed, b.organization, covered, emptyList(), zone) ?: return unavailable) - (covered + now).toSet()
        val me = withPay(session.user, profile) ?: return unavailable
        // This pay run too, as the last one: the landing page asks the same before it leads here.
        val theirs = engine.showsMyTimesheetsEach(me, without + now, zone) ?: return unavailable
        val others = without.filterIndexed { i, _ -> theirs[i] }
        val starts = others.map { it.first }.distinct()
        val ids = starts.zip(engine.timesheetDocumentIds(session.uid, starts, zone) ?: return unavailable).toMap()
        val empty = if (others.isEmpty()) "" else engine.parseTimesheetStatusFields(JsonObject(emptyMap()))?.let { engine.timesheetListBucket(it, !selfSigned) } ?: return unavailable
        val original = if (others.isEmpty()) "" else engine.timesheetRevisionLabel(0) ?: return unavailable
        val untouched = others.map { (start, end) ->
            // A sheet is filed under the day its run starts: after a change of schedule, a run with the same first day
            // as a stored one opens that sheet (iOS `TimesheetDraftStore.load(userId:weekStart:)`), also one an older build
            // filed under another id ([ownSheet]). Looked for among all of them: the list may have another of that run in its place.
            val same = (ownSheet(start, ids.getValue(start), held.all, held.own) ?: return unavailable).value
                ?.let { sheet -> stored.firstOrNull { it.documentId == sheet.documentId } ?: storedRow(sheet, selfSigned) ?: return unavailable }
            ownRow(same?.documentId ?: ids.getValue(start), start, end, same?.bucket ?: empty, same?.revisionLabel ?: original).copy(change = same?.change)
        }
        // RULEBOOK §4.5 (1.204.0): the runs of the person's stored sheets keep their days, so the organisation's run may not be on their
        // list as it is. Then the current one is the listed run that holds today (web `TimesheetsHub.openRun`, iOS `openPayRun`).
        val open = if (now !in listed) listed.firstOrNull { (it in covered || it in others) && b.today in it.first..it.second } ?: now else now
        val run = if (open == now) b.run else PayRun(open.first, open.second, engine.paymentRunPeriodTexts(listOf(open))?.single() ?: return unavailable)
        val todays = if (open == now) current else engine.timesheetDocumentId(session.uid, open.first, zone) ?: return unavailable
        // This pay run's sheet as web and iOS open it: the one under the login they use now (its latest version, a revision once the
        // original was exported), the one kept under an older login when that is the only one of this run, theirs that starts on its first
        // day ([ownSheet]), or the original's id while nothing is stored. The rulebook says which one is listed (`ownTimesheetPerPeriod`), and that one opens (#819).
        val thisRun = stored.filter { (it.startDayKey to it.endDayKey) == open }
        val opened = held.opens[open] ?: thisRun.singleOrNull()?.documentId
            ?: (ownSheet(open.first, todays, held.all, held.own) ?: return unavailable).value?.documentId ?: todays
        val top = stored.firstOrNull { it.documentId == opened } ?: thisRun.singleOrNull()
            ?: held.all.firstOrNull { it.documentId == opened }?.let { storedRow(it, selfSigned) ?: return unavailable }
        // Display order only: newest first, as iOS. The run now is the card above.
        val past = (stored.filterNot { it in thisRun } + untouched.filterNot { (it.startDayKey to it.endDayKey) == open })
            .sortedWith(compareByDescending<SheetRow> { it.startDayKey }.thenByDescending { it.endDayKey })
        val pending = stored.filter { it.change != null || it.bucket == "awaiting" }.sortedByDescending { it.startDayKey }
        // iOS looks at the last six pay runs only, newest first, for the landing's button, which says that change's own words.
        val newest = pending.firstOrNull { it.change != null && held.scanFrom != null && it.startDayKey >= held.scanFrom }?.let { row ->
            val sheet = held.signed.first { it.documentId == row.documentId }
            val own = if (row.bucket == "exported") null else (OwnSheetChanges(engine, session).message(b, sheet, selfSigned, live(sheet), profile) ?: return unavailable).value
            if (own == null) row.change else row.change?.copy(message = own)
        }
        return PayLoad.Ready(
            MyTimesheets(run, opened, pending.map(held::opening), past.map(held::opening), current = top?.copy(documentId = opened), newestChange = newest, noneThisRun = open == now && top == null && !theirs.last()),
            b.offline || offline,
        )
    }

    /**
     * One timesheet, read only: `settings/{documentId}` (an id from the rulebook: `timesheetDocumentId` or a listed
     * version), its signatures, its price work and expenses (`parseTimesheetEntries`), and the signed snapshot's totals.
     * Money only where `canViewPersonPay(viewer, person, roster, { context: 'timesheetReview' })` allows.
     *
     * Loading each time the page starts reading, also when it comes back after a while away and the people it reads for still
     * stand ([OrganizationData.viewer]): what is signed or exported is read again first, as [KeptPage] says.
     */
    fun sheet(documentId: String, personId: String, startDayKey: String?, endDayKey: String?): Flow<PayLoad<SheetDetail>> =
        sheetPage(documentId, personId, startDayKey, endDayKey, noneStored = AtomicBoolean()).onStart { emit(PayLoad.Loading) }.distinctUntilChanged()

    /**
     * [noneStored]: the server's last word on this sheet was that there is none. Kept for the whole page, not read from
     * [PlannedRows.signalLost]: when the signal goes the list of people becomes this phone's copy, [base] changes and the
     * sheet is read again, by a listener the server has never answered.
     */
    private fun sheetPage(
        documentId: String, personId: String, startDayKey: String?, endDayKey: String?, noneStored: AtomicBoolean,
    ): Flow<PayLoad<SheetDetail>> = base.then { b ->
        val person = b.user(personId) ?: if (personId == session.uid) session.user else JsonObject(mapOf("id" to JsonPrimitive(personId)))
        val payVisible = engine.maySeePayOf(session, person, b.users, "timesheetReview") ?: return@then flowOf(PayLoad.RulesUnavailable)
        val selfSigned = selfSigned(listOf(person), b.organization)?.single() ?: return@then flowOf(PayLoad.RulesUnavailable)
        val revision = engine.parseTimesheetRevisionDocId(documentId)?.get("revision")?.let { (it as? JsonPrimitive)?.intOrNull } ?: 0
        val revisionLabel = engine.timesheetRevisionLabel(revision) ?: return@then flowOf(PayLoad.RulesUnavailable)
        val reviewerInput = reviewerInput(b, person, personId) ?: return@then flowOf(PayLoad.RulesUnavailable)
        val reviewer = engine.timesheetWriterIsReviewer(reviewerInput) ?: return@then flowOf(PayLoad.RulesUnavailable)
        val who = SheetReviewer(reviewer, selfSigned)
        // The person's own sheet shows its labour lines (iOS `MyTimesheetView`), and so does its reviewer's page (A67).
        // Their own sheet: the subject is one of the ids the signed-in person goes by (`personIdSet`).
        val myIds = engine.personIdSet(session.user, JsonArray(b.users)) ?: return@then flowOf(PayLoad.RulesUnavailable)
        val own = ownsSheet(myIds, personId) && !reviewer && payVisible
        // Every id the sheet's person goes by: a file they added under another login of theirs is on the sheet too.
        val ownerIds = if (ownsSheet(myIds, personId)) myIds else engine.personIdSet(person, JsonArray(b.users)) ?: return@then flowOf(PayLoad.RulesUnavailable)
        val labour: Flow<OwnLabourRead?> = when {
            platformConfig == null || !payVisible -> flowOf(null)
            own -> ownLabourReads(b, person, startDayKey, endDayKey, openSheet = documentId)
            reviewer && b.user(personId) != null -> ownLabourReads(b, person, startDayKey, endDayKey, reviewing = true)
            else -> flowOf(null)
        }
        val reviewing = reviewer && !own
        val seesEvery = if (reviewing) engine.seesEveryUserTimesheet(b.role) ?: return@then flowOf(PayLoad.RulesUnavailable) else false
        val versions: Flow<List<StoredDocument>?> = if (reviewing) otherVersions(documentId, revision) else flowOf(null)
        val stored = listener.listenDocument("organizations/$orgId/settings/$documentId").distinctUntilChanged()
            .onEach { if (!it.fromCache && it.failedSources == 0) noneStored.set(it.documents.isEmpty()) }
        val page = combine(stored, labour, versions) { rows, read, others -> Triple(rows, read, others) }
            .distinctUntilChanged()
            .settled({ listOf(it.first) }) { (rows, read, others), offline ->
                buildSheet(
                    rows, b, documentId, name(person, personId), startDayKey, endDayKey, revisionLabel, payVisible, who, ownerIds, offline, read.takeIf { own }, revision,
                    // My Timesheets opens every sheet of theirs as their own users id, an older login's too (known issue #575).
                    signerIds = myIds.takeIf { own && personId == session.uid },
                    signElsewhere = own && personId != session.uid,
                    reviewRead = read.takeIf { !own }, person = person, noneStored = noneStored.get(),
                    context = if (!reviewing) null else SheetReviewContext(
                        versions = others?.let { it + rows.documents.map { row -> StoredDocument(documentId, row.data) } },
                        reviewer = reviewerInput, roster = b.users, viewerIsAdmin = seesEvery, revisionLabel = revisionLabel,
                        nowMs = Instant.parse(b.nowIso).toEpochMilli(),
                    ),
                )
            }
        if (reviewing) ReviewSheetLeaveReads(engine, org.leave, org.readsEveryLeave, zone, bankHolidays, offlineWaitMs, asked).with(page, b.organization, b.operatives)
        else if (!own) page else OwnSheetCardReads(engine, org.leave, underEveryId("settings", (listOf(session.uid) + myIds).distinct()), session, bankHolidays, offlineWaitMs, asked)
            // The document outside the payment runs: asked for again it keeps their answer, so one tap brings both.
            .with(OwnDocumentOffers(engine, session).with(engine.payRunsAgain(page, b.invoicing, asked), asked), myIds, b.organization, b.users, b.operatives)
    }.distinctUntilChanged()

    /**
     * The other stored versions of the pay run of [documentId] (its number is [revision]), for its reviewer: the ones before it
     * and the one after it, each by its own id (`timesheetRevisionDocId`), as the security rules let a reviewer read them. A
     * version that is not stored is left out. Null until the server has answered for all of them, and when a read failed.
     */
    private fun otherVersions(documentId: String, revision: Int): Flow<List<StoredDocument>?> = flow {
        emit(null)
        val base = engine.parseTimesheetRevisionDocId(documentId)?.text("baseDocumentId") ?: return@flow
        // No id past the last revision there may be.
        val ids = (0..revision + 1).mapNotNull { engine.timesheetRevisionDocId(base, it)?.takeIf(String::isNotBlank) }.filter { it != documentId }
        emitAll(combine(ids.map { listener.listenDocument("organizations/$orgId/settings/$it") }) { parts ->
            if (parts.any { it.failedSources > 0 || cacheOnlyEmpty(it) }) null
            else parts.toList().zip(ids).flatMap { (rows, id) -> rows.documents.map { StoredDocument(id, it.data) } }
        })
    }.distinctUntilChanged()

    /** The reads behind the person's own labour lines, or what stops them. */
    internal sealed interface OwnLabourRead {
        data object RulesUnavailable : OwnLabourRead
        data class Ready(val inputs: OwnLabourInputs, val offline: Boolean) : OwnLabourRead
    }

    private fun waited(): Flow<Boolean> = flow { emit(false); delay(offlineWaitMs); emit(true) }

    /**
     * The person's own labour inputs, live (web `TimesheetPeriodPage`, iOS `MyTimesheetView.payrollLines`): their labour
     * and manager site bookings ([siteBookings]) under every id `overtimePersonIds` gives, the organisation's operatives and jobs, their
     * pay profile while `privatePay` is on ([RosterPayOverlay], [OwnPayProfile]) and the pay-rate history `rateHistoryQueryPlan` lets them
     * read. A cache-only read waits [offlineWaitMs], then is used and shown offline. The bookings count as loaded only once
     * the lists their ids come from are the server's ([peopleRead]) and the job of each one from [start] to [end] has
     * answered ([sheetJobs]): what is signed holds the job's number and name. On [openSheet] their other sheets count too, when
     * its days hold a manager site booking ([ownManagerDays]).
     *
     * [reviewing]: [person] is somebody whose sheet the viewer reviews (web and iOS `OperativeTimesheetReviewView`). The
     * bookings asked for are then that person's, whatever the viewer's own plan reads: one the rules refuse is a failed read,
     * so nothing is signed off without it. The pay-rate history is theirs too, as the timesheet export reads it
     * ([TimesheetExportReads]).
     *
     * [openSheet]: the document id of their own sheet, when that is the page. Then their days from when they were a manager are
     * the rulebook's to choose ([OwnLabourInputs.ownManagerDays]). Null for a list of sheets, which only asks what changed
     * since each was signed: that check is always over every booking.
     */
    private fun ownLabourReads(
        b: Base, person: JsonObject, start: String?, end: String?, reviewing: Boolean = false, openSheet: String? = null,
    ): Flow<OwnLabourRead> = flow {
        val ids = engine.overtimePersonIds(person, b.users, b.operatives)
        if (ids == null) { emit(OwnLabourRead.RulesUnavailable); return@flow }
        val creator = b.organization.text("creatorUserId")
        val people = PayrunSnapshotBuilder(engine, zone).people(b.users, null, orgId, creator, organizationAnnualLeaveDefaultsMap(b.organization))
        val viewer = people?.firstOrNull { it.text("id") == session.uid }
        val subject = if (reviewing) people?.firstOrNull { it.text("id") == person.text("id") } else viewer
        if (people == null || viewer == null || subject == null) { emit(OwnLabourRead.RulesUnavailable); return@flow }
        emitAll(payProfiles(b).flatMapLatest { state ->
            when (state) {
                RosterPayProfiles.RulesUnavailable -> flowOf(OwnLabourRead.RulesUnavailable)
                else -> {
                    // A read that failed is said, as a refusal is; one the phone cannot make yet is still to come.
                    val failed = state is RosterPayProfiles.Unavailable && !state.phoneOnly
                    val pay = OwnPayProfile(engine, listener, orgId).read(person, state).map { if (failed) it?.copy(failed = true) else it }.map { own -> own?.let { payTypeKnown(person, it) } }
                    ownLabourRows(b, person, ids, viewer, subject, people, !state.offFor(person.text("id")), pay, start, end, openSheet)
                }
            }
        })
    }.distinctUntilChanged()

    /** [own], or pay the server did not give when [person]'s change of employment type has no day any calendar has (1.190.0). Null: no rulebook answer. */
    private suspend fun payTypeKnown(person: JsonObject, own: OwnPay): OwnPay? = if (!own.loaded) own else when (engine.payTypeUnread(listOf(person to own.profile), zone)?.single()) {
        null -> null
        true -> OwnPay(profile = null, loaded = false, failed = true)
        false -> own
    }

    private suspend fun ownLabourRows(
        b: Base, person: JsonObject, ids: List<String>, viewer: JsonObject, subject: JsonObject, people: List<JsonObject>, privatePay: Boolean,
        ownPay: Flow<OwnPay?>, start: String?, end: String?, openSheet: String?,
    ): Flow<OwnLabourRead> {
        val reviewing = subject !== viewer
        val elsewhere = engine.ownCompanyIsAnother(orgId, ownCompanyOf(session, person)) ?: return flowOf(OwnLabourRead.RulesUnavailable)
        val plan = engine.rateHistoryQueryPlan(viewer, listOf(subject), people, privatePay) ?: return flowOf(OwnLabourRead.RulesUnavailable)
        val history = engine.textConstant("PAY_RATE_HISTORY_COLLECTION") ?: return flowOf(OwnLabourRead.RulesUnavailable)
        val historyAsked = plan.asksHistoryOf(subject.text("id"))
        val historyQueries = when (plan.text("kind")) {
            "all" -> listOf(PlannedQuery.All(history))
            // On the own sheet their users ids only: its subject is the viewer, never a catalogue operative row.
            "people" -> live(history, "userId", (plan["userIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()) +
                if (!reviewing) emptyList()
                else live(history, "operativeId", (plan["operativeIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty())
            else -> return flowOf(OwnLabourRead.RulesUnavailable)
        }
        // Never the viewer's own bookings on somebody else's sheet, and never "none" for a list the viewer may not read.
        val labourRows = (if (reviewing) listenOrNone(live(LABOUR_BOOKINGS, "operativeId", ids)) else labourBookings(b, session.uid, ids)) ?: return flowOf(OwnLabourRead.RulesUnavailable)
        val siteRows = (if (reviewing) listenOrNone(live(SITE_BOOKINGS, "userId", ids)) else siteBookings(b, session.uid, ids)) ?: return flowOf(OwnLabourRead.RulesUnavailable)
        val wanted = MutableStateFlow<Set<String>?>(null)
        // RULEBOOK §8 1.183.0: on the own sheet of somebody who does not read every booking, the rulebook says which of these are on it.
        val chosen = openSheet?.takeIf { !reviewing && b.bookingPlan.orEmpty().none { it is PlannedQuery.All && it.collection == SITE_BOOKINGS } }
        val managerDaysHere = MutableStateFlow(false)
        val bookings = combine(labourRows, siteRows, listenOrNone(historyQueries)) { everyLabour, everySite, everyRate ->
            // One stored date no calendar has and its read failed: no figure, no signature (RULEBOOK §8, 1.190.0).
            val (labour, site) = figures.of(LABOUR_BOOKINGS to everyLabour, SITE_BOOKINGS to everySite) ?: return@combine null
            val rates = figures.of(history to everyRate)?.single() ?: return@combine null
            val parsedLabour = engine.parseBookings(labour.documents, zone)
            val parsedSite = engine.parseManagerSiteBookings(site.documents, zone)
            if (parsedLabour == null || parsedSite == null) return@combine null
            val jobIds = jobIdsBetween(start, end, parsedLabour.map { it to it.text("projectId") } + parsedSite.map { it to it.text("locationId") }) ?: return@combine null
            val choose = chosen != null && (anyBetween(start, end, parsedSite) ?: return@combine null)
            OwnBookings(labour, site, rates, parsedLabour, parsedSite, jobIds, choose).also { wanted.value = jobIds; managerDaysHere.value = choose }
        }
        // Their other sheets are read only while this one's days hold such a booking.
        val notRead = OwnManagerDays(session.uid, otherSheets = null, answered = false)
        val managerDays = managerDaysHere.flatMapLatest { here -> if (here && chosen != null) ownManagerDays(chosen) else flowOf(notRead) }
        val jobReads = combine(org.jobs, wanted.filterNotNull().flatMapLatest(::sheetJobs).onStart { emit(SheetJobs(emptySet())) }) { jobs, sheet -> jobs to sheet }
        return combine(bookings, peopleRead(b), jobReads, waited(), combine(ownPay, managerDays) { pay, days -> pay to days }) { own, lists, (jobs, sheetJobs), waited, (pay, days) ->
            val unavailable = OwnLabourRead.RulesUnavailable
            if (own == null || lists == null || jobs is Live.RulesUnavailable || sheetJobs == null || pay == null || days == null) return@combine unavailable
            val (labour, site, rates) = Triple(own.labour, own.site, own.rates)
            val jobRows = (jobs as? Live.Rows)?.items?.let { rows -> (sheetJobs.items + rows).distinctBy { it.text("id") } }
            val jobsHere = jobRows.orEmpty().mapNotNullTo(HashSet()) { it.text("id") }
            // A line manager signs off the names in these jobs: the server's, never a copy this phone kept.
            val jobsAnswered = !reviewing && jobsHere.containsAll(own.jobIds) || sheetJobs.answered && sheetJobs.ids.containsAll(own.jobIds)
            val parsedRates = engine.parsePayRateHistoryDocuments(rates.documents, zone) ?: return@combine unavailable
            val fromServer = listOf(labour, site).all { !it.fromCache && it.failedSources == 0 } && lists.loaded
            val failed = listOf(labour, site).any { it.failedSources > 0 } || lists.failed
            val managerDaysOn = days.takeIf { own.chooseManagerDays }
            // RULEBOOK §8 (`timesheetSnapshotReady`): loaded means the server answered, never the phone's copy.
            val loaded = fromServer && jobRows != null && jobsAnswered && managerDaysOn?.answered != false
            OwnLabourRead.Ready(
                OwnLabourInputs(
                    person = person,
                    payProfile = pay.profile,
                    aliasUserIds = null,
                    roster = b.users.map { JsonObject(mapOf("id" to (it["id"] ?: JsonNull), "email" to (it["email"] ?: JsonNull))) },
                    bookings = own.labourItems,
                    managerSiteBookings = own.siteItems,
                    operatives = lists.operatives,
                    jobs = jobRows.orEmpty(),
                    payRateHistory = parsedRates,
                    organization = b.organization,
                    bookingsLoaded = loaded,
                    bookingsFailed = failed,
                    bookingsFromServer = fromServer,
                    payProfileLoaded = pay.loaded,
                    rateHistoryLoaded = historyAsked && !rates.fromCache && rates.failedSources == 0,
                    payFailed = when {
                        // What this company pays somebody of another company was not read: never taken for "no rate" (§8, 1.189.0).
                        elsewhere && pay.failed -> PayInputFailed.NOT_READ
                        !historyAsked || rates.failedSources > 0 -> PayInputFailed.HISTORY
                        pay.refused || pay.failed -> PayInputFailed.PROFILE
                        else -> null
                    },
                    ownManagerDays = managerDaysOn,
                    otherCompanyPerson = elsewhere,
                ),
                // The jobs and the pay inputs count as well: with the bookings in and the signal gone, the page said
                // "Loading…" for ever. Pay the server refused is an answer, with a signal ([PayInputFailed.PROFILE] says it).
                offline = failed || rates.failedSources > 0 || (waited && (!loaded || rates.fromCache || !pay.loaded && !pay.refused && !pay.failed)),
            )
        }.distinctUntilChanged()
    }

    private class OwnBookings(
        val labour: PlannedRows, val site: PlannedRows, val rates: PlannedRows,
        val labourItems: List<JsonObject>, val siteItems: List<JsonObject>,
        /** The jobs of those from the sheet's first day to its last. */
        val jobIds: Set<String>,
        /** The sheet's days hold a manager site booking, and the rulebook says which are on it ([ownManagerDays]). */
        val chooseManagerDays: Boolean,
    )

    /**
     * What `ownTimesheetManagerBookings` asks beside the open sheet [openSheet] (RULEBOOK §8 1.183.0; web
     * `lib/timesheets/ownManagerDays.ts`): the person's other stored timesheets, whatever the pay run, read as `userId ==` their
     * account, without the open one and its other versions. Not [OwnManagerDays.answered] until the server has said, as the
     * phone's copy may miss a sheet that paid the day. A read that failed has answered: with none, or with the last the server
     * gave. Null: no rulebook answer.
     */
    private fun ownManagerDays(openSheet: String): Flow<OwnManagerDays?> = flow<OwnManagerDays?> {
        var read: List<JsonObject>? = null
        emit(OwnManagerDays(session.uid, otherSheets = null, answered = false))
        emitAll(listener.listen(orgId, live("settings", "userId", listOf(session.uid))).distinctUntilChanged().map { rows ->
            val failed = rows.failedSources > 0
            if (!failed && rows.serverAnswered) read = otherSheets(openSheet, rows.documents) ?: return@map null
            OwnManagerDays(session.uid, read, answered = failed || read != null)
        })
    }.distinctUntilChanged()

    /** The timesheets of [stored] that are no version of [openSheet] (`timesheetVersionsForPeriod`), without the drawn signatures. Null: no rulebook answer. */
    private suspend fun otherSheets(openSheet: String, stored: List<StoredDocument>): List<JsonObject>? {
        val none = JsonObject(emptyMap())
        val chains = engine.timesheetVersionsForPeriod((listOf(openSheet) + stored.map { it.id }).distinct().map { it to none }) ?: return null
        val others = chains.map { chain -> chain.map { (it as? JsonObject)?.text("documentId") ?: return null } }.filter { openSheet !in it }.flatten().toSet()
        return stored.filter { it.id in others }.map { JsonObject(it.data - DRAWN_SIGNATURES) }
    }

    /** Whether one of the bookings [rows] is on the days [start] to [end], or there is one at all without them. Null: no rulebook answer. */
    private suspend fun anyBetween(start: String?, end: String?, rows: List<JsonObject>): Boolean? {
        if (rows.isEmpty()) return false
        if (start == null || end == null) return true
        val moments = rows.mapNotNull { (it["dateMs"] as? JsonPrimitive)?.doubleOrNull?.let { ms -> DailyOverviewInput.iso(ms.toLong()) } }
        return (engine.dayKeysInOrganizationZone(moments, zone) ?: return null).any { it in start..end }
    }

    /** The jobs [ids], as read for one sheet; [answered] once the server has said what each is, "gone" and "not yours" included. */
    private class SheetJobs(val ids: Set<String>, val items: List<JsonObject> = emptyList(), val answered: Boolean = false)

    /** The job ids of [rows] (a booking and its job) on the days [start] to [end], or of all without them. Null: no rulebook answer. */
    private suspend fun jobIdsBetween(start: String?, end: String?, rows: List<Pair<JsonObject, String?>>): Set<String>? {
        val placed = rows.mapNotNull { (row, job) ->
            val id = job?.trim()?.ifEmpty { null } ?: return@mapNotNull null
            (row["dateMs"] as? JsonPrimitive)?.doubleOrNull?.let { DailyOverviewInput.iso(it.toLong()) to id }
        }
        val days = engine.dayKeysInOrganizationZone(placed.map { it.first }, zone) ?: return null
        return placed.filterIndexed { i, _ -> start == null || end == null || days[i] in start..end }.mapTo(LinkedHashSet()) { it.second }
    }

    /**
     * The jobs behind a sheet's bookings, read by the signed-in person's `jobQueryPlan` (iOS `FirebaseBackend.jobReadSources`).
     * [OrganizationData.jobs] follows the days the Schedule has downloaded, so an operative's list can't say whether a job
     * is still to come or doesn't exist. Staff list every job: that list is the answer, with no second read, unless a read of it
     * failed ([Live.Rows.serverAnswered] counts that as said). A job document that is gone or refused has answered ([FirestorePlannedListener]). Null: no rulebook answer.
     */
    private fun sheetJobs(ids: Set<String>): Flow<SheetJobs?> = org.viewer.distinctUntilChanged().flatMapLatest { state ->
        when (state) {
            ViewerState.Loading -> flowOf(SheetJobs(ids))
            ViewerState.RulesUnavailable -> flowOf(null)
            is ViewerState.Ready -> {
                val plan = engine.jobQueryPlan(state.viewer.viewer, ids.sorted(), state.viewer.enforcedReads)
                when {
                    plan == null -> flowOf(null)
                    plan.isEmpty() -> flowOf(SheetJobs(ids, answered = true))
                    plan.any { it is PlannedQuery.All } -> org.jobs.map { SheetJobs(ids, answered = it is Live.Rows && it.serverAnswered && it.failedSources == 0) }
                    else -> combine(plan.map { query -> listener.listen(orgId, listOf(query)).map { query.collection to it } }) { parts ->
                        val items = parts.map { (collection, rows) -> engine.parseJobs(rows.documents, collection, zone) }
                        if (items.any { it == null }) null else SheetJobs(ids, items.filterNotNull().flatten(), answered = parts.all { it.second.serverAnswered })
                    }.onStart { emit(SheetJobs(ids)) }
                }
            }
        }
    }

    /**
     * `timesheetWriterIsReviewer`'s input for the viewer and [person], as iOS `TimesheetApprovalPolicy.writerIsReviewer`
     * passes (`InvoicingView.swift` :779): every id the viewer goes by (`personIdSet` over the roster), their former ids,
     * whether they are an admin (`seesEveryUserTimesheet`, as web's timesheet page) and the subject's line
     * managers (`lineManagerIds`, as web `lineManagerUserIds`). Null: no rulebook answer.
     */
    private suspend fun reviewerInput(b: Base, person: JsonObject, personId: String): JsonObject? {
        val roster = JsonArray(b.users)
        val aliases = engine.personIdSet(session.user, roster) ?: return null
        val managers = engine.lineManagerIds(person, b.users) ?: return null
        return JsonObject(mapOf(
            "writerUserId" to JsonPrimitive(session.uid),
            "subjectUserId" to JsonPrimitive(personId),
            "writerIsAdmin" to JsonPrimitive(engine.seesEveryUserTimesheet(b.role) ?: return null),
            "writerFormerIds" to (session.user["formerUserIds"] as? JsonArray ?: JsonArray(emptyList())),
            "writerAliasIds" to JsonArray(aliases.map(::JsonPrimitive)),
            "subjectLineManagerIds" to JsonArray(managers.map(::JsonPrimitive)),
            "roster" to roster,
        ))
    }

    private suspend fun buildSheet(
        rows: PlannedRows, b: Base, documentId: String, personName: String, start: String?, end: String?, revisionLabel: String,
        payVisible: Boolean, who: SheetReviewer, ownerIds: List<String>, offline: Boolean, labourRead: OwnLabourRead? = null, revision: Int = 0,
        signerIds: List<String>? = null, signElsewhere: Boolean = false, reviewRead: OwnLabourRead? = null, person: JsonObject? = null,
        context: SheetReviewContext? = null, noneStored: Boolean = false,
    ): PayLoad<SheetDetail> {
        val hasLineManager = !who.subjectSelfSigned
        val unavailable = PayLoad.RulesUnavailable
        // A day no calendar has on the sheet: it was not read, in this page's words for that. No figures, no signature and no
        // entries (web `TimesheetPeriodPage`, RULEBOOK §8, 1.190.0).
        if (engine.recordDatesOffCalendar("settings", rows.documents) ?: return unavailable) return buildSheet(
            rows.copy(documents = emptyList(), failedSources = rows.failedSources + 1), b, documentId, personName, start, end, revisionLabel, payVisible, who, ownerIds, offline, revision = revision,
        )
        // A never-saved sheet offline: `settled` waits, then builds the empty sheet here, shown offline.
        val saved = rows.documents.firstOrNull()?.data ?: JsonObject(emptyMap())
        // Their own sheet: once somebody whose own signature completes it has signed, an earlier line manager's is not on it, so no
        // figure, word or card below is asked with it (web `TimesheetPeriodPage`). A save is compared with what is stored, [saved].
        val data = if (labourRead != null && who.subjectSelfSigned) engine.timesheetSelfApproved(saved, selfSigned = true) ?: return unavailable else saved
        val stored = sheets(rows.documents.map { StoredDocument(documentId, it.data) }, b)?.firstOrNull()
        val fields = engine.parseTimesheetStatusFields(data) ?: return unavailable
        val entries = engine.parseTimesheetEntries(documentId, data, zone, orgId, ownerIds) ?: return unavailable
        // Money needs the organisation's currency (`resolveOrganizationCurrency`) and `formatMoney`: without either answer
        // the sheet says the rules are unavailable rather than guess a currency.
        var noMoneyAnswer = false
        val operativeSigned = engine.isTimesheetOperativeSigned(fields) ?: return unavailable
        val managerSigned = engine.isTimesheetManagerSigned(fields) ?: return unavailable
        // The revision number is the document id's, as on every other page.
        val decisions = engine.timesheetDecisionsApply(JsonObject(data + ("revision" to JsonPrimitive(revision))), viewerIsReviewer = who.reviewer) ?: return unavailable
        // The person's own page: a line manager's change shows as the new amount with the old one struck through.
        val ownPage = labourRead != null
        suspend fun money(value: Double?): String? {
            if (!payVisible || value == null) return null
            return b.currency?.let { engine.formatMoney(value, it) } ?: run { noMoneyAnswer = true; null }
        }
        suspend fun entries(name: String, dayField: String, kind: String): List<SheetEntry>? = (entries[name] as? JsonArray)?.map { raw ->
            val row = raw as? JsonObject ?: return null
            val amount = (row["amount"] as? JsonPrimitive)?.doubleOrNull
            val decision = row.text("managerDecision").orEmpty()
            val revised = (row["managerRevisedAmount"] as? JsonPrimitive)?.doubleOrNull
            val decided = if (payVisible && amount != null) engine.timesheetEntryEffectiveAmount(decision, revised, amount) ?: return null else null
            val evidence = (row["evidence"] as? JsonArray)?.size ?: 0
            val (files, receipt) = if (ownPage) emptyList<JsonObject>() to null else entryEvidence(engine, row) ?: return null
            val waiting = engine.timesheetEntriesDeclinedWaiting(listOf(row))?.single() ?: return null
            val shown = if (ownPage && amount != null && decided != null) {
                // One changed since it was declined pays nothing on any sheet (RULEBOOK §8, T10), so it always shows so.
                engine.timesheetLineAmountsShown(listOf(TimesheetLineAmount(amount, decided, decision)), decisionsApply = decisions.onLines || waiting)?.single() ?: return null
            } else null
            // One changed since it was declined opens on its own new amount, never the £0 of the old decision.
            val opensAt = if (!payVisible) null else if (waiting) amount else revised ?: amount
            SheetEntry(
                id = row.text("id").orEmpty(),
                title = row.text("title").orEmpty(),
                details = row.text("details").orEmpty(),
                dayKey = row.text(dayField),
                amount = money(amount),
                decision = decision,
                kind = kind,
                jobNumber = if (kind == TimesheetEntryKinds.PRICE_WORK) engine.priceWorkJobNumberText(row.text("jobNumber")) ?: return null
                else row.text("jobNumber").orEmpty(),
                agreedManagerName = row.text("agreedManagerName").orEmpty(),
                evidenceCount = engine.claimEvidenceCountText(evidence) ?: return null,
                decidedAmount = money(decided),
                editAmount = opensAt?.let { engine.roundPennies(it) ?: return null },
                editAmountText = money(opensAt),
                shownAmount = money(shown?.amount),
                shownAmountWas = money(shown?.was),
                declinedWaiting = if (waiting) engine.textConstant("TIMESHEET_ENTRY_DECLINED_WAITING_LABEL") ?: return null else null,
                evidence = files,
                legacyReceipt = receipt,
            )
        }
        val totals = engine.timesheetSnapshotTotals(data) ?: return unavailable
        val override = totals.text("source") == "override"
        fun number(name: String) = (totals[name] as? JsonPrimitive)?.doubleOrNull
        suspend fun signedDay(ms: JsonElement?): String? =
            (ms as? JsonPrimitive)?.doubleOrNull?.let { engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(it.toLong()), zone) }
        val priceWork = entries("priceWorkEntries", "startDayKey", TimesheetEntryKinds.PRICE_WORK) ?: return unavailable
        val expenses = entries("expenseEntries", "dayKey", TimesheetEntryKinds.EXPENSE) ?: return unavailable
        val review = if (who.reviewer) {
            val open = engine.timesheetEntriesOpenToReview(data, who) ?: return unavailable
            val held = hasSignedBookingsRecord(data)
            SheetReview(who, canDecide = open && !held, heldForBookingCheck = open && held)
        } else null
        // The ⚙ amount box's sign: only asked when the box can open (a reviewer deciding, pay shown).
        val symbol = if (review?.canDecide == true && payVisible) {
            b.currency?.let { engine.currencySymbol(it) } ?: return unavailable
        } else ""
        val labourTotal = if (override) money(number("labour")) else null
        val extrasTotal = if (override) money(number("extras")) else null
        val total = if (override) money(number("total")) else null
        if (noMoneyAnswer) return unavailable
        val titles = if (ownPage || review == null) engine.timesheetEntryListTitles(managerSigned) ?: return unavailable else null
        val extrasLabel = if (extrasTotal != null) engine.textConstant("TIMESHEET_APPROVED_EXTRAS_TOTAL_LABEL") ?: return unavailable else null
        val sheetStart = stored?.start ?: start
        val sheetEnd = stored?.end ?: end
        val labour: SheetLabour? = when (labourRead) {
            null -> null
            OwnLabourRead.RulesUnavailable -> return unavailable
            is OwnLabourRead.Ready -> {
                val currency = b.currency
                if (currency == null || sheetStart == null || sheetEnd == null) {
                    // The organisation document (currency, working hours) or the pay run is not read: nothing is priced. A read
                    // that failed is said in the rulebook's words, never "loading" for ever.
                    val stopped = labourRead.inputs.takeIf { it.bookingsFailed }?.let {
                        engine.timesheetSnapshotReady(it.bookingsLoaded, it.bookingsFailed, it.payProfileLoaded, it.rateHistoryLoaded) ?: return unavailable
                    }
                    SheetLabour.Waiting(stopped?.text("message") ?: engine.textConstant("TIMESHEET_PAY_INPUTS_LOADING_MESSAGE") ?: return unavailable, failed = stopped != null)
                } else {
                    // The sheet as the rules read it: the stored fields with the entries as `parseTimesheetEntries` reads them.
                    val ruleSheet = JsonObject(data + listOfNotNull(
                        entries["priceWorkEntries"]?.let { "priceWorkEntries" to it },
                        entries["expenseEntries"]?.let { "expenseEntries" to it },
                    ))
                    OwnTimesheetLabour(engine, zone).build(
                        labourRead.inputs, ruleSheet, sheetStart, sheetEnd, currency,
                        managerSigned = managerSigned, operativeSigned = operativeSigned, selfSigned = who.subjectSelfSigned,
                        decisions = decisions, documentId = documentId, lastKnown = labourRead.offline,
                    ) ?: return unavailable
                }
            }
        }
        var ownEntries: OwnSheetEntries? = null
        var note: OwnNote? = null
        val signing = if (labourRead is OwnLabourRead.Ready && labour != null && signerIds != null) {
            val request = OwnSignRequest(
                documentId = documentId,
                personId = session.uid,
                ownerUserIds = signerIds,
                startDayKey = sheetStart.orEmpty(),
                endDayKey = sheetEnd.orEmpty(),
                inputs = labourRead.inputs,
            )
            val loaded = engine.timesheetLoadedSheet(data, documentId, zone, signerIds, Instant.parse(b.nowIso).toEpochMilli()) ?: return unavailable
            val savedSheet = if (data == saved) loaded else engine.timesheetLoadedSheet(saved, documentId, zone, signerIds, Instant.parse(b.nowIso).toEpochMilli()) ?: return unavailable
            // What a save is compared with (`timesheetSavePlan`): null says nothing was stored when this page read it.
            val shown = savedSheet.takeIf { rows.documents.isNotEmpty() }
            // iOS `requiresLineManagerCounterSign`: a note to the person who counter-signs.
            if (sheetStart != null && sheetEnd != null && !who.subjectSelfSigned) {
                val frozen = engine.timesheetSignaturesFrozen(loaded) ?: return unavailable
                val open = !frozen && engine.timesheetPersonMaySign(loaded) ?: return unavailable
                note = OwnNote(OwnEntriesRequest(documentId, session.uid, signerIds, sheetStart, sheetEnd, selfSigned = false, shown = shown), loaded.text("managerNote").orEmpty(), open)
            }
            // Without the pay run or the currency nothing may be changed yet: the card above says it is still loading.
            if (sheetStart != null && sheetEnd != null && b.currency != null) {
                fun approverRow(row: JsonObject) = JsonObject(row + ("organizationId" to JsonPrimitive(orgId)))
                ownEntries = OwnSheetEntriesBuilder(engine, zone).build(
                    OwnEntriesRequest(documentId, session.uid, signerIds, sheetStart, sheetEnd, who.subjectSelfSigned, shown, currency = b.currency),
                    loaded,
                    OwnEntryFormData(
                        person = approverRow(labourRead.inputs.person),
                        roster = b.users.map(::approverRow),
                        jobs = labourRead.inputs.jobs.map { job -> JsonObject(job.filterKeys { it == "jobNumber" || it == "siteName" }) },
                        today = b.today,
                    ),
                    OwnTimesheetLabour(engine, zone).days(labourRead.inputs, sheetStart, sheetEnd) ?: return unavailable,
                ) { engine.formatMoney(it, b.currency) } ?: return unavailable
            }
            OwnSheetSigning(engine, zone).build(request, savedSheet, labour, operativeSigned, who.subjectSelfSigned, b.users) ?: return unavailable
        } else null
        val managerCurrency = b.currency
        val readAtMs = Instant.parse(b.nowIso).toEpochMilli()
        val manager: ManagerSheet? = if (reviewRead == null || person == null || managerCurrency == null || sheetStart == null || sheetEnd == null) null else {
            val inputs = (reviewRead as? OwnLabourRead.Ready ?: return unavailable).inputs
            val owners = engine.personIdSet(person, JsonArray(b.users)) ?: return unavailable
            val loaded = engine.timesheetLoadedSheet(data, documentId, zone, owners, readAtMs) ?: return unavailable
            ManagerSheetBuilder(engine, zone, managerCurrency).build(
                ManagerSheetRequest(documentId, person.text("id").orEmpty(), owners, sheetStart, sheetEnd, inputs, who, shown = loaded, readAtMs = readAtMs),
                stored = data,
                sheet = JsonObject(data + listOf("priceWorkEntries", "expenseEntries").mapNotNull { name -> entries[name]?.let { name to it } }),
                loaded = loaded,
                viewer = session.user,
                decisions = decisions,
                context = context,
            ) ?: return unavailable
        }
        val entryReview = if (manager != null || review?.canDecide != true || person == null || sheetStart == null || sheetEnd == null) null else {
            val owners = engine.personIdSet(person, JsonArray(b.users)) ?: return unavailable
            EntryReviewRequest(
                documentId, person.text("id").orEmpty(), owners, sheetStart, sheetEnd, who,
                shown = engine.timesheetLoadedSheet(data, documentId, zone, owners, readAtMs) ?: return unavailable,
                readAtMs = readAtMs,
            )
        }
        val waitsForPerson = (labour as? SheetLabour.Ready)?.mustSignAgain == true || manager?.waitingForPerson == true
        val signAgain = if (waitsForPerson) engine.textConstant("SIGNED_TIMESHEET_CHANGED_STATUS") ?: return unavailable else null
        val read = (labourRead ?: reviewRead) as? OwnLabourRead.Ready
        val labourOffline = read?.offline == true
        return PayLoad.Ready(
            SheetDetail(
                documentId = documentId,
                personName = personName,
                startDayKey = sheetStart,
                endDayKey = sheetEnd,
                revisionLabel = revisionLabel,
                exists = rows.documents.isNotEmpty(),
                unread = rows.documents.isEmpty() && (rows.failedSources > 0 || (rows.fromCache && !noneStored)),
                bucket = engine.timesheetListBucket(fields, hasLineManager) ?: return unavailable,
                operativeSigned = operativeSigned,
                operativeSignedBy = fields.text("operativeSignedByName").orEmpty(),
                operativeSignedDayKey = signedDay(fields["operativeSignedAtMs"]),
                managerSigned = managerSigned,
                managerSignedBy = fields.text("managerSignedByName").orEmpty(),
                managerSignedDayKey = signedDay(fields["managerSignedAtMs"]),
                decisionsApply = ownPage && decisions.onLines,
                payVisible = payVisible,
                priceWork = priceWork,
                expenses = expenses,
                labourTotal = labourTotal,
                extrasTotal = extrasTotal,
                total = total,
                managerNote = data.text("managerNote")?.takeIf(String::isNotBlank),
                // The bookings are checked here, so nothing is held back for them any more (P232).
                review = if (manager != null) review?.copy(canDecide = manager.canReview, heldForBookingCheck = false, declinedOpen = manager.declinedOpen) else review?.copy(request = entryReview),
                operativeSignatureBase64 = fields.text("operativeSignatureImageBase64").orEmpty(),
                managerSignatureBase64 = fields.text("managerSignatureImageBase64").orEmpty(),
                labour = labour,
                currencySymbol = if (manager != null) engine.currencySymbol(manager.currency) ?: return unavailable else symbol,
                signing = signing,
                note = note,
                signElsewhere = signElsewhere,
                operativeSignedAtMs = (fields["operativeSignedAtMs"] as? JsonPrimitive)?.doubleOrNull,
                managerSignedAtMs = (fields["managerSignedAtMs"] as? JsonPrimitive)?.doubleOrNull,
                timeZone = zone,
                manager = manager,
                entryTitles = titles.takeIf { ownPage },
                listTitles = titles.takeIf { !ownPage },
                extrasLabel = extrasLabel,
                ownEntries = ownEntries,
                cardsInput = cardsInput(data, documentId, revisionLabel, sheetStart, sheetEnd, who, signerIds, labourRead, labour, b),
                payRuns = if (labourRead == null) null else SheetPayRuns(engine.sheetPayRuns(b.invoicing), b.invoicing.text("noteToUsers")?.takeIf(String::isNotBlank)),
                signAgain = signAgain,
                noSignal = when {
                    read == null || !read.offline -> null
                    !read.inputs.bookingsLoaded -> SheetNoSignal.BOOKINGS
                    // The history first, as on the iPhone (`PayInputsLoad.blockMessage`) and in `payFailed`.
                    !read.inputs.rateHistoryLoaded -> SheetNoSignal.PAY_HISTORY
                    !read.inputs.payProfileLoaded -> SheetNoSignal.PAY_DETAILS
                    else -> null
                },
            ),
            offline = b.offline || offline || labourOffline,
        )
    }

    /** What [OwnSheetCards] is worked out from: the signed-in person's own sheet with its labour worked out, else null. */
    private fun cardsInput(
        data: JsonObject, documentId: String, revisionLabel: String, start: String?, end: String?, who: SheetReviewer, signerIds: List<String>?,
        labourRead: OwnLabourRead?, labour: SheetLabour?, b: Base,
    ): OwnCardsInput? = OwnCardsInput(
        data, documentId, start ?: return null, end ?: return null, revisionLabel, who.subjectSelfSigned, signerIds ?: return null,
        (labourRead as? OwnLabourRead.Ready)?.inputs ?: return null,
        // Never from the phone's own copy ([SheetLabour.Ready.held]): the cards correct the sheet and add to it.
        (labour as? SheetLabour.Ready)?.takeIf { it.held == null } ?: return null, b.currency ?: return null,
        Instant.parse(b.nowIso).toEpochMilli(),
    )

    // MARK: - Overtime

    val overtimeHub: Flow<PayLoad<OvertimeHub>> = base.then { b -> payOf(b, session.user).flatMapLatest { pay -> overtimeHub(b, pay) } }.distinctUntilChanged()

    /** The viewer's own pay not readable: asked with the bare row, as web's hub (`withOwnPay`) and iOS (`displayUser`). */
    private suspend fun overtimeHub(b: Base, pay: PayRead): Flow<PayLoad<OvertimeHub>> {
        if (pay == PayRead.Loading) return flowOf(PayLoad.Loading)
        val known = pay as? PayRead.Known
        val me = if (pay == PayRead.RulesUnavailable) null else withPay(session.user, known?.profile)
        val access = me?.let { engine.overtimeHubAccess(it, b.users) }
        val admin = session.user.flag("adminOutsideOperativeMode") == true
        // `loaded` as iOS (`currentOrganization != nil`): an unread organisation document gives no banner, never "not set".
        val bannerAnswer = engine.payePaydayBanner(b.organization, loaded = b.organizationLoaded, viewerIsAdmin = admin)
        val answered = bannerAnswer != null
        val banner = bannerAnswer?.value
        val labels = listOf("OVERTIME_HUB_LABEL", "OVERTIME_MINE_LABEL", "OVERTIME_USERS_LABEL").map { engine.textConstant(it) }
        if (access == null || !answered || labels.any { it == null }) return flowOf(PayLoad.RulesUnavailable)
        val hub = OvertimeHub(access.flag("mine") == true, access.flag("users") == true, banner, labels[0]!!, labels[1]!!, labels[2]!!)
        return flowOf(PayLoad.Ready(hub, b.offline || known?.offline == true))
    }

    /**
     * Users' overtime: `overtimeUserSubjects` by name, as the iPhone and web, each with their pay type once it is read
     * ([PersonRow.paye]). The people are listed before that.
     */
    val overtimePeople: Flow<PayLoad<List<PersonRow>>> = flow {
        val notSetLabel = engine.textConstant("EMPLOYMENT_TYPE_NOT_SET_LABEL")
        if (notSetLabel == null) { emit(PayLoad.RulesUnavailable); return@flow }
        var types = emptyMap<String, PayType>()
        // Whether [types] are the users rows' own: they say nothing once private pay is on.
        var fromRows = false
        emitAll(base.then { b ->
            val ids = engine.overtimeUserSubjects(session.user, b.users) ?: return@then flowOf(PayLoad.RulesUnavailable)
            val byName = Collator.getInstance(Locale.UK).apply { strength = Collator.SECONDARY }
            val people = ids.map { b.user(it) ?: JsonObject(mapOf("id" to JsonPrimitive(it))) }
            val rows = ids.mapIndexed { i, id -> PersonRow(id, name(people[i], id)) }.sortedWith { x, y -> byName.compare(x.name, y.name) }
            payProfiles(b).flatMapLatest { state ->
                when (state) {
                    RosterPayProfiles.RulesUnavailable -> flowOf(null)
                    RosterPayProfiles.SwitchLoading -> flowOf(types)
                    RosterPayProfiles.Loading -> flowOf(if (fromRows) emptyMap() else types)
                    RosterPayProfiles.Off -> flowOf(payTypes(people.map { it to null }))
                    is RosterPayProfiles.Read -> readPayTypes(people, state)
                    is RosterPayProfiles.Unavailable -> flowOf(engine.personPayProfiles(people, state.cached)?.let { theirs ->
                        val (held, none) = people.zip(theirs).partition { it.second != null }
                        payTypes(held)?.plus(none.associate { (person, _) -> person.text("id").orEmpty() to PayType.Unread })
                    })
                }.map { read ->
                    if (read == null) return@map PayLoad.RulesUnavailable
                    if (state != RosterPayProfiles.SwitchLoading) fromRows = state == RosterPayProfiles.Off || (state as? RosterPayProfiles.Read)?.kept != null
                    types = read
                    PayLoad.Ready(rows.map { row -> read[row.id].let { type -> row.copy(paye = type?.paye, typeNotSet = notSetLabel.takeIf { type?.notSet == true }, payUnread = type?.unread == true, payLoading = type == null) } }, b.offline, unread = b.rosterUnread.takeIf { rows.isEmpty() })
                }
            }
        })
    }.distinctUntilChanged()

    /** One person's pay type: PAYE or not, nobody chose one here ([notSet], [idsWithoutType]), or it could not be read ([unread], [payTypeUnread]). */
    private data class PayType(val paye: Boolean?, val notSet: Boolean, val unread: Boolean) {
        companion object {
            val Unread = PayType(null, notSet = false, unread = true)
        }
    }

    /**
     * [payTypes] of [people] from the profiles [state] read. Somebody with none there is asked for by themselves first
     * ([OwnPayProfile]): the server may have refused it, or the read failed, and that is not "no profile" ([PayType.Unread]). They
     * are left out until it answers. Somebody whose pay is on their users row ([offFor]) is read from there.
     */
    private suspend fun readPayTypes(people: List<JsonObject>, state: RosterPayProfiles.Read): Flow<Map<String, PayType>?> {
        val read = people.zip(engine.personPayProfiles(people, state.bySubject) ?: return flowOf(null))
            .map { (person, profile) -> person to profile.takeUnless { state.offFor(person.text("id")) } }
        val (known, unread) = read.partition { it.second != null || state.offFor(it.first.text("id")) }
        val missing = unread.map { it.first }
        if (missing.isEmpty()) return flowOf(payTypes(known))
        val reader = OwnPayProfile(engine, listener, orgId)
        return combine(missing.map { reader.read(it, state) }) { answers ->
            if (answers.any { it == null }) null
            else payTypes(known + missing.indices.filter { answers[it]?.loaded == true }.map { missing[it] to answers[it]?.profile })
                ?.plus(missing.indices.filter { answers[it]?.refused == true || answers[it]?.failed == true }.associate { missing[it].text("id").orEmpty() to PayType.Unread })
        }
    }

    /**
     * Whether each person is PAYE (`isPayeAccount`), by id, with their pay profile laid over their row, or has no type here. Of
     * somebody whose change of type cannot be read neither is said (web `UsersList`, 1.190.0). Null: no rulebook answer.
     */
    private suspend fun payTypes(people: List<Pair<JsonObject, JsonObject?>>): Map<String, PayType>? {
        // No profile: the row as it is ([withPay]).
        val profiled = engine.overlayPayProfiles(people.filter { it.second != null }.map { (row, profile) -> OwnTimesheetLabour.timesheetPerson(row) to profile }) ?: return null
        val laid = profiled.iterator()
        val rows = people.map { (row, profile) -> if (profile == null) OwnTimesheetLabour.timesheetPerson(row) else laid.next() }
        val paye = engine.arePayeAccounts(rows) ?: return null
        val none = engine.idsWithoutType(session, people) ?: return null
        val unread = engine.payTypeUnread(people, zone) ?: return null
        return people.indices.associate { i ->
            val id = people[i].first.text("id").orEmpty()
            id to PayType(paye[i].takeIf { id !in none && !unread[i] }, notSet = id in none && !unread[i], unread = unread[i])
        }
    }

    /** A person's overtime requests (`userId ==` them), as the pages read them, newest first (iOS `listenOvertimeRequests`). Null: no answer. */
    internal suspend fun overtimeRequests(rows: PlannedRows): List<JsonObject>? =
        engine.parseOvertimeRequests(rows.documents)?.sortedByDescending { (it["createdAtMs"] as? JsonPrimitive)?.doubleOrNull ?: 0.0 }

    /**
     * The person's requests that wait for an answer (`overtimePendingRequests`; iOS `OvertimeRangesView`, "WAITING FOR
     * APPROVAL"), for whoever may see their overtime. A read that failed shows none, as on the iPhone.
     */
    fun overtimeWaiting(personId: String): Flow<PayLoad<List<OvertimeWaiting>>> {
        val kept = KeptPage<List<OvertimeWaiting>>()
        return base.then { b ->
            overtimeOf(b, personId, emptyList(), emptyList()) {
                listener.listen(orgId, live("overtimeRequests", "userId", listOf(personId))).distinctUntilChanged()
                    .settled({ listOf(it) }, kept) { rows, offline ->
                        val unavailable = PayLoad.RulesUnavailable
                        val waiting = engine.overtimePendingRequests(overtimeRequests(rows) ?: return@settled unavailable) ?: return@settled unavailable
                        PayLoad.Ready(
                            waiting.map { request ->
                                val start = request.text("rangeStart").orEmpty()
                                val end = request.text("rangeEnd").orEmpty()
                                val title = engine.overtimeRequestTitle(start, end) ?: return@settled unavailable
                                OvertimeWaiting(request.text("id").orEmpty(), title, (request["lines"] as? JsonArray)?.size ?: 0, start, end)
                            },
                            b.offline || offline,
                        )
                    }
            }
        }.distinctUntilChanged()
    }

    internal fun personOf(b: Base, personId: String): JsonObject = b.user(personId) ?: if (personId == session.uid) session.user else JsonObject(mapOf("id" to JsonPrimitive(personId)))

    /** The PAYE payruns of one person's overtime, price work or expenses (`payePayrunPeriod`, `payePastPayruns`). */
    fun ranges(personId: String): Flow<PayLoad<PayRanges>> = base.then { b ->
        val person = personOf(b, personId)
        val words = engine.payePagesCopy() ?: return@then flowOf(PayLoad.RulesUnavailable)
        val hidden = PayRanges(name(person, personId), false, false, null, emptyList(), "", words)
        val failed = hidden.copy(visible = true, payFailed = payFailed(personId))
        overtimeOf(b, personId, hidden, failed) {
            // The payruns come from the organisation's PAYE payday: never from the defaults of an unread document.
            if (!b.organizationLoaded) flowOf(PayLoad.RulesUnavailable)
            else withPayProfile(b, person, failed) { profile -> flowOf(ranges(b, person, personId, profile, words)) }
        }
    }.distinctUntilChanged()

    private suspend fun ranges(b: Base, person: JsonObject, personId: String, profile: JsonObject?, words: PayePagesCopy): PayLoad<PayRanges> {
        val paye = withPay(person, profile)?.let { engine.isPayeAccount(it) }
        val period = engine.payePayrunPeriod(b.organization, b.today)
        val answered = period != null
        val current = period?.value
        val past = engine.payePastPayruns(b.organization, b.today)
        val notSet = engine.textConstant("PAYE_PAYDAY_NOT_SET_MESSAGE")
        val noType = engine.idsWithoutType(session, listOf(person to profile))
        if (paye == null || !answered || past == null || notSet == null || noType == null) return PayLoad.RulesUnavailable
        val addLabels = mapOf(
            PayeClaimKinds.PRICE_WORK to (engine.textConstant("PRICE_WORK_ADD_LABEL") ?: return PayLoad.RulesUnavailable),
            PayeClaimKinds.EXPENSE to (engine.textConstant("EXPENSE_ADD_LABEL") ?: return PayLoad.RulesUnavailable),
        )
        suspend fun range(run: JsonObject, current: Boolean): PayRange? {
            val start = run.text("start") ?: return null
            val end = run.text("end") ?: return null
            val title = rangeTitle(start, end) ?: return null
            return if (current) PayRange(start, end, title, label = engine.payePayrunLabel(run) ?: return null)
            else PayRange(start, end, title, paidText = engine.payePayrunPaidText(run.text("payDate") ?: return null) ?: return null)
        }
        val currentRange = current?.let { range(it, current = true) ?: return PayLoad.RulesUnavailable }
        val pastRanges = past.map { run -> range(run, current = false) ?: return PayLoad.RulesUnavailable }
        return PayLoad.Ready(
            PayRanges(name(person, personId), true, paye, currentRange, pastRanges, notSet, words, b.today, mine = personId == session.uid, addLabels = addLabels, typeNotSet = noType.isNotEmpty()),
            b.offline,
        )
    }

    /**
     * One person's overtime lines in a range (`payeOvertimeLines`): their labour bookings (`operativeId ==`) and manager
     * site bookings ([siteBookings]) under every `overtimePersonIds` id, their overtime requests and reviews
     * (`userId ==` their users id, the only one the rules let them read), as iOS `FirebaseBackend+Overtime`. Each booking goes in as `OvertimeBookingInput` (iOS `OvertimeBookingInputs`: the reader's
     * fields, its organisation day, and the job's number and site name).
     */
    fun overtimeLines(personId: String, start: String, end: String): Flow<PayLoad<OvertimeLines>> {
        val kept = KeptPage<OvertimeLines>()
        return base.then { b ->
            val person = personOf(b, personId)
            val title = rangeTitle(start, end) ?: return@then flowOf(PayLoad.RulesUnavailable)
            val hidden = OvertimeLines(name(person, personId), false, title, emptyList(), "", "", "")
            overtimeOf(b, personId, hidden, hidden) { overtimeLines(b, person, personId, title, start, end, kept) }
        }.distinctUntilChanged()
    }

    private suspend fun overtimeLines(
        b: Base, person: JsonObject, personId: String, title: String, start: String, end: String, kept: KeptPage<OvertimeLines>,
    ): Flow<PayLoad<OvertimeLines>> {
        // `payeOvertimeLines` reads the organisation's overtime settings: never the defaults of an unread document.
        if (!b.organizationLoaded) return flowOf(PayLoad.RulesUnavailable)
        val ids = engine.overtimePersonIds(person, b.users, b.operatives)
        val totalLabel = engine.textConstant("OVERTIME_REPORT_TOTAL_LABEL")
        val empty = engine.textConstant("OVERTIME_NO_LINES_MESSAGE")
        val labourRows = labourBookings(b, personId, ids.orEmpty())
        val siteRows = siteBookings(b, personId, ids.orEmpty())
        if (ids == null || totalLabel == null || empty == null || labourRows == null || siteRows == null) return flowOf(PayLoad.RulesUnavailable)
        return combine(
            labourRows,
            siteRows,
            listener.listen(orgId, live("overtimeRequests", "userId", listOf(personId))),
            listener.listen(orgId, live("overtimeReviews", "userId", listOf(personId))),
            org.jobs,
        ) { bookings, managerBookings, requests, reviews, jobs -> listOf(bookings, managerBookings, requests, reviews) to jobs }
            .distinctUntilChanged()
            .settled({ (rows, _) -> rows }, kept) { (rows, jobs), offline ->
                when (jobs) {
                    null -> PayLoad.Loading
                    Live.RulesUnavailable -> PayLoad.RulesUnavailable
                    is Live.Rows -> buildLines(b, person, personId, ids, start, end, title, rows, jobs.items, totalLabel, empty, offline)
                }
            }
    }

    private suspend fun buildLines(
        b: Base, person: JsonObject, personId: String, ids: List<String>, start: String, end: String, title: String,
        rows: List<PlannedRows>, jobs: List<JsonObject>, totalLabel: String, empty: String, offline: Boolean,
    ): PayLoad<OvertimeLines> {
        val unavailable = PayLoad.RulesUnavailable
        // As [OvertimeWork]: with a booking on a day no calendar has, they were not read.
        val (labourRows, siteRows) = figures.of(LABOUR_BOOKINGS to rows[0], SITE_BOOKINGS to rows[1]) ?: return unavailable
        val labour = engine.parseBookings(labourRows.documents, zone) ?: return unavailable
        val site = engine.parseManagerSiteBookings(siteRows.documents, zone) ?: return unavailable
        val requests = overtimeRequests(rows[2]) ?: return unavailable
        val reviews = engine.parseOvertimeReviews(rows[3].documents) ?: return unavailable
        val inputs = overtimeBookingInputs(engine, labour, site, jobs, zone) ?: return unavailable
        val names = JsonObject(b.users.mapNotNull { u -> u.text("id")?.let { it to JsonPrimitive(name(u, it)) } }.toMap())
        val lines = engine.payeOvertimeLines(JsonObject(mapOf(
            "personIds" to JsonArray(ids.map(::JsonPrimitive)),
            "bookings" to JsonArray(inputs),
            "organization" to b.organization,
            "timeZone" to JsonPrimitive(zone),
            "range" to JsonObject(mapOf("start" to JsonPrimitive(start), "end" to JsonPrimitive(end))),
            "reviews" to JsonArray(reviews),
            "requests" to JsonArray(requests),
            "names" to names,
            "jobs" to JsonArray(overtimeJobRows(jobs)),
        ))) ?: return unavailable
        val total = engine.formatOverviewHours(engine.overtimeLinesTotal(lines) ?: return unavailable) ?: return unavailable
        return PayLoad.Ready(
            OvertimeLines(
                personName = name(person, personId),
                visible = true,
                rangeTitle = title,
                lines = lines.map { line ->
                    OvertimeLineRow(
                        id = "${line.text("collection")}/${line.text("bookingId")}",
                        title = line.text("title").orEmpty(),
                        dayLabel = line.text("dayLabel").orEmpty(),
                        clock = listOfNotNull(line.text("start")?.takeIf(String::isNotBlank), line.text("end")?.takeIf(String::isNotBlank)).joinToString("–"),
                        state = line.text("state").orEmpty(),
                        stateLabel = line.text("stateLabel").orEmpty(),
                        figures = (line["figures"] as? JsonObject)?.text("text").orEmpty(),
                    )
                },
                totalText = "${total}h",
                totalLabel = totalLabel,
                emptyMessage = empty,
            ),
            offline = b.offline || offline,
            unread = if (lines.isEmpty()) missingNotReadAmong(labourRows, siteRows) else null,
        )
    }

    // MARK: - Price work and expenses

    /**
     * One person's price work ([kind] `priceWork`) or expenses (`expense`) in a range: read under every
     * `overtimePersonIds` id (`userId ==`), plus `personUserId ==` their users id when the viewer is someone else, as iOS
     * `listenPersonPayeClaims`; reviews likewise ([underEveryId]). As web and iOS, without the Operatives rows' ids: a
     * claim is filed under the login. Shown only when `canViewPayeClaims`. A self-employed person's page lists the entries
     * on their timesheets instead ([timesheetClaims]), as iOS `PayeClaimsRangeView.timesheetList`.
     */
    fun claims(personId: String, kind: String, start: String, end: String): Flow<PayLoad<PayeClaims>> {
        // By [PayeClaims.paye]: one page is never shown for the other when somebody's pay type changes.
        val kept = mapOf(true to KeptPage<PayeClaims>(), false to KeptPage())
        return base.then { b ->
            val person = personOf(b, personId)
            val visible = engine.canViewPayeClaims(session.user, person, b.users)
            val title = rangeTitle(start, end)
            if (visible == null || title == null) return@then flowOf(PayLoad.RulesUnavailable)
            val none = PayeClaims(name(person, personId), visible, false, emptyList(), null, title)
            if (!visible) flowOf(PayLoad.Ready(none, b.offline))
            else withPayProfile(b, person, none.copy(payFailed = payFailed(personId))) { profile -> claims(b, person, profile, none, kind, start, end, kept) }
        }.distinctUntilChanged()
    }

    /** [none]: the page without its claims, for someone the viewer may see. */
    private suspend fun claims(
        b: Base, person: JsonObject, profile: JsonObject?, none: PayeClaims, kind: String, start: String, end: String, kept: Map<Boolean, KeptPage<PayeClaims>>,
    ): Flow<PayLoad<PayeClaims>> {
        val personId = person.text("id").orEmpty()
        val paye = withPay(person, profile)?.let { engine.isPayeAccount(it) }
        val ids = engine.overtimePersonIds(person, b.users, emptyList())
        val collection = engine.textConstant(if (kind == "expense") "EXPENSE_ITEMS_COLLECTION" else "PRICE_WORK_ITEMS_COLLECTION")
        val reviewsCollection = engine.textConstant("PAYE_CLAIM_REVIEWS_COLLECTION")
        if (paye == null || ids == null || collection == null || reviewsCollection == null) return flowOf(PayLoad.RulesUnavailable)
        if (paye && ids.isEmpty()) return flowOf(PayLoad.Ready(none.copy(paye = true), b.offline))
        // Amounts need the organisation's currency: none (organisation document not read) is "Couldn't load the rules".
        val currency = b.currency ?: return flowOf(PayLoad.RulesUnavailable)
        if (!paye) {
            val owners = ids.ifEmpty { listOf(personId) }
            return underEveryId("settings", owners).distinctUntilChanged().settled({ listOf(it) }, kept[false]) { rows, offline ->
                val datesUnread = engine.recordDatesOffCalendar("settings", rows.documents) ?: return@settled PayLoad.RulesUnavailable
                val entries = if (datesUnread || offline && rows.documents.isEmpty()) TimesheetClaims(emptyList(), null, failed = true)
                else engine.timesheetClaims(rows.documents, owners, kind, start, end, currency, zone, orgId) ?: return@settled PayLoad.RulesUnavailable
                PayLoad.Ready(none.copy(timesheets = entries, missing = rows.missingNotRead()), offline = b.offline || offline)
            }
        }
        // iOS `PayeClaimPeople.approverRow`: the rows carry their home organisation (every row here was read with
        // `organizationId ==` this organisation, so that is what is stored).
        fun approverRow(row: JsonObject) = JsonObject(row + ("organizationId" to JsonPrimitive(orgId)))
        val subject = approverRow(person)
        val approverRoster = b.users.map(::approverRow)
        // Both answers are the rulebook's: `canWritePayeClaim` (own claims only) and `canReviewPayeClaims` (never your own).
        val writable = engine.canWritePayeClaim(session.uid, personId)
        val reviewer = engine.canReviewPayeClaims(session.user, person, b.users)
        if (writable == null || reviewer == null) return flowOf(PayLoad.RulesUnavailable)
        val other = ids.first() != session.uid
        fun read(target: String) = underEveryId(target, ids, others = if (other) live(target, "personUserId", listOf(ids.first())) else emptyList())
        return combine(read(collection), read(reviewsCollection)) { items, reviews -> items to reviews }
            .distinctUntilChanged()
            .settled({ (items, reviews) -> listOf(items, reviews) }, kept[true]) { (stored, reviews), offline ->
                val unavailable = PayLoad.RulesUnavailable
                // One whose day no calendar has may be in the range or not: then they were not read (1.190.0).
                val items = figures.of(collection to stored)?.single() ?: return@settled unavailable
                val parsed = engine.parsePayeClaims(kind, items.documents, zone, orgId) ?: return@settled unavailable
                val parsedReviews = engine.parsePayeClaimReviews(reviews.documents) ?: return@settled unavailable
                val inRange = engine.payeClaimsInRange(parsed, start, end) ?: return@settled unavailable
                val later = engine.payeClaimsLaterText(parsed, start, end) ?: return@settled unavailable
                val listRows = engine.payeClaimListRows(inRange, currency) ?: return@settled unavailable
                val states = engine.payeClaimReviewLabels(inRange, parsedReviews) ?: return@settled unavailable
                val total = engine.payeClaimsTotal(inRange)?.let { engine.formatMoney(it, currency) } ?: return@settled unavailable
                val editable = engine.canEditPayeClaims(session.uid, inRange) ?: return@settled unavailable
                val evidenceTexts = inRange.map { item ->
                    engine.claimEvidenceCountText((item["evidence"] as? JsonArray)?.size ?: 0) ?: return@settled unavailable
                }
                val ready = engine.payeClaimReportReady(inRange) ?: return@settled unavailable
                PayLoad.Ready(
                    PayeClaims(
                        none.personName, true, true,
                        inRange.mapIndexed { i, item ->
                            ClaimRow(
                                id = item.text("id").orEmpty(),
                                title = listRows[i].text("title").orEmpty(),
                                figure = listRows[i].text("figure").orEmpty(),
                                subtitle = listRows[i].text("subtitle").orEmpty(),
                                reviewState = states[i].text("state").orEmpty(),
                                reviewLabel = states[i].text("label").orEmpty(),
                                evidenceText = evidenceTexts[i],
                                editable = editable[i],
                            )
                        },
                        total, none.rangeTitle,
                        items = inRange,
                        reviews = parsedReviews,
                        personIds = ids,
                        subject = subject,
                        approverRoster = approverRoster,
                        writable = writable,
                        reviewer = reviewer,
                        reportReady = ready,
                        currency = currency,
                        // No rulebook export picks the form's first day. iOS `AddPayeClaimSheet.load` (PayeClaimsViews.swift
                        // :1118-1119) takes the organisation's today when the range holds it, else the range's first day; the
                        // same here, a Swift-only default listed in known issue #71 until web exports it.
                        defaultDay = if (b.today in start..end) b.today else start,
                        missing = items.missingNotRead(),
                        laterText = later.value,
                    ),
                    offline = b.offline || offline,
                    unread = items.notRead(),
                )
            }
    }

    /**
     * The saved claim reports of one person and [kind] (`payeClaimReports` where `userId ==`, `parsePayeClaimReportDocument`,
     * `payeClaimReportsOfKind`), each worded by `payeClaimReportRows` (period, total, "made … by …"). Shown with Past PAYE
     * payruns, for PAYE people the viewer may see (iOS `PayeClaimsPastPayrunsView`, which reads them on open; Android
     * listens, so a report just made shows at once).
     */
    fun claimReports(personId: String, kind: String): Flow<PayLoad<SavedReports<ClaimReportRow>>> {
        val kept = KeptPage<SavedReports<ClaimReportRow>>()
        return base.then { b ->
            val person = personOf(b, personId)
            when (engine.canViewPayeClaims(session.user, person, b.users)) {
                null -> flowOf(PayLoad.RulesUnavailable)
                false -> flowOf(PayLoad.Ready(SavedReports(emptyList()), b.offline))
                true -> withPayProfile(b, person, SavedReports<ClaimReportRow>(emptyList(), failed = true)) { profile -> claimReports(b, person, profile, personId, kind, kept) }
            }
        }.distinctUntilChanged()
    }

    private suspend fun claimReports(
        b: Base, person: JsonObject, profile: JsonObject?, personId: String, kind: String, kept: KeptPage<SavedReports<ClaimReportRow>>,
    ): Flow<PayLoad<SavedReports<ClaimReportRow>>> {
        val paye = withPay(person, profile)?.let { engine.isPayeAccount(it) }
        val collection = engine.textConstant("PAYE_CLAIM_REPORTS_COLLECTION")
        val copy = engine.payePagesCopy()
        if (paye == null || collection == null || copy == null) return flowOf(PayLoad.RulesUnavailable)
        if (!paye) return flowOf(PayLoad.Ready(SavedReports(emptyList()), b.offline))
        return listener.listen(orgId, live(collection, "userId", listOf(personId)))
            .distinctUntilChanged()
            .settled({ listOf(it) }, kept) { rows, offline ->
                val unavailable = PayLoad.RulesUnavailable
                val parsed = engine.parsePayeClaimReports(rows.documents) ?: return@settled unavailable
                val ofKind = engine.payeClaimReportsOfKind(parsed, kind) ?: return@settled unavailable
                PayLoad.Ready(
                    SavedReports(ofKind.map { report ->
                        val by = report.text("generatedBy")?.let { id -> b.users.firstOrNull { it.text("id").equals(id, ignoreCase = true) } }
                        val generatorName = by?.let { engine.personSignatureName(it) ?: return@settled unavailable }?.ifBlank { null }
                        val words = engine.payeClaimReportRows(report, zone, generatorName) ?: return@settled unavailable
                        ClaimReportRow(
                            id = report.text("id").orEmpty(),
                            title = listOf(words.text("period"), words.text("totalAmount")).filterNot { it.isNullOrBlank() }.joinToString(" · "),
                            itemCount = (words["itemCount"] as? JsonPrimitive)?.intOrNull ?: return@settled unavailable,
                            generated = generatedText(report, words, copy),
                            report = report,
                            generatedByName = generatorName,
                        )
                    }, failed = offline),
                    offline = b.offline || offline,
                )
            }
    }

    // MARK: - Saved overtime reports

    /** How far the organisation document and the lists that tell every id of a person have come, for a page made from one [Base]. */
    internal data class ReportBasis(val workingHours: OvertimeReadState, val people: OvertimeReadState)

    /**
     * [ReportBasis] of [b], live: only what the server gave counts, and only once [b] is made of those very rows ([peopleRead]); a
     * stored copy of the people may lack an id of the person's, whose bookings are then never asked for.
     */
    internal fun reportBasis(b: Base): Flow<ReportBasis> = combine(org.users, org.operatives, organizationDocument) { users, operatives, orgDoc ->
        val reading = OvertimeReadState.Reading
        if (users !is Live.Rows || operatives !is Live.Rows || orgDoc !is Live.Rows) return@combine ReportBasis(reading, reading)
        val document = orgDoc.items.firstOrNull()
        ReportBasis(
            workingHours = when {
                b.organization != (document ?: JsonObject(emptyMap())) -> reading
                // The server answered that there is none: there are no working hours to check with, never the default ones.
                document.isNullOrEmpty() && orgDoc.readState == OvertimeReadState.Read -> OvertimeReadState.Failed
                else -> orgDoc.readState
            },
            people = when {
                b.users != users.items || b.operatives != idsAndEmails(operatives.items) -> reading
                else -> listOf(users.readState, operatives.readState, if (users.moreToCome) reading else OvertimeReadState.Read).together()
            },
        )
    }.distinctUntilChanged()

    private fun List<OvertimeReadState>.together(): OvertimeReadState =
        listOf(OvertimeReadState.Failed, OvertimeReadState.Reading).firstOrNull { it in this } ?: OvertimeReadState.Read

    /** How far each list behind a saved report of [personId], who goes by [ids], has come: [labour] from [labourBookings], [site] from [siteBookings]. */
    internal fun reportReads(b: Base, basis: ReportBasis, personId: String, ids: List<String>, labour: PlannedRows, site: PlannedRows, requests: PlannedRows, reviews: PlannedRows) =
        OvertimeReportReads(basis.workingHours, basis.people, labourReadState(b, personId, ids, labour), siteReadState(b, personId, site), requests.readState, reviews.readState)

    /**
     * [labour] as read under every one of [ids], as the website's one read per id says. On their own page the plan leaves out a second
     * account on their email that is not linked, and takes a refused login from before as "none" ([labourBookings]): the bookings of
     * neither were read, and a report made where they are would look out of date.
     */
    private fun labourReadState(b: Base, personId: String, ids: List<String>, labour: PlannedRows): OvertimeReadState {
        val asked = labourQueries(b, personId, ids).orEmpty().filterIsInstance<PlannedQuery.Where>().flatMapTo(HashSet()) { it.values }
        return if (labour.skipped.isNotEmpty() || !asked.containsAll(ids)) OvertimeReadState.Failed else labour.readState
    }

    /**
     * [site] as read, or, on somebody else's page of a viewer whose plan reads their own only, where nothing was asked for: an
     * operative has none, as a refused read says on the website; anybody else's were not read.
     */
    private fun siteReadState(b: Base, personId: String, site: PlannedRows): OvertimeReadState = when {
        personId == session.uid || b.bookingPlan.orEmpty().any { it.collection == SITE_BOOKINGS && it is PlannedQuery.All } -> site.readState
        operativeMode(b.member(personId) ?: JsonObject(emptyMap())) -> OvertimeReadState.Read
        else -> OvertimeReadState.Failed
    }

    /**
     * What the saved reports of [personId] are checked against, live, for a page with none of these lists of its own: as the range's
     * page reads them ([OvertimeWork.page]). Null: no rulebook answer.
     */
    private suspend fun reportEvidence(b: Base, personId: String): Flow<ReportEvidence?> {
        val ids = engine.overtimePersonIds(personOf(b, personId), b.users, b.operatives) ?: return flowOf(null)
        val labour = labourBookings(b, personId, ids) ?: return flowOf(null)
        val site = siteBookings(b, personId, ids) ?: return flowOf(null)
        val requests = listener.listen(orgId, live("overtimeRequests", "userId", listOf(personId)))
        val reviews = listener.listen(orgId, live("overtimeReviews", "userId", listOf(personId)))
        return combine(labour, site, requests, reviews, reportBasis(b)) { l, s, r, v, basis -> listOf(l, s, r, v) to basis }
            .distinctUntilChanged()
            .mapLatest { (rows, basis) -> evidence(b, basis, personId, ids, rows) }
            .onStart { emit(ReportEvidence.NOTHING_READ.copy(personIds = ids, organization = b.organization.takeIf { it.isNotEmpty() })) }
    }

    private suspend fun evidence(b: Base, basis: ReportBasis, personId: String, ids: List<String>, rows: List<PlannedRows>): ReportEvidence? {
        // As [OvertimeWork]: with a booking on a day no calendar has, they were not read.
        val (labour, site) = figures.of(LABOUR_BOOKINGS to rows[0], SITE_BOOKINGS to rows[1]) ?: return null
        // A line's job is only its name, which the check does not read.
        val bookings = overtimeBookingInputs(
            engine, engine.parseBookings(labour.documents, zone) ?: return null, engine.parseManagerSiteBookings(site.documents, zone) ?: return null, jobs = emptyList(), zone,
        ) ?: return null
        return ReportEvidence(
            reportReads(b, basis, personId, ids, labour, site, rows[2], rows[3]), ids, bookings,
            reviews = engine.parseOvertimeReviews(rows[3].documents) ?: return null, requests = overtimeRequests(rows[2]) ?: return null,
            organization = b.organization.takeIf { it.isNotEmpty() },
        )
    }

    /**
     * The saved overtime reports of one person (`overtimeReports` where `userId ==`, `parseOvertimeReportDocument`), each
     * with its range title, `overtimeReportRows` and `overtimeReportCheck` over its own range, for Past PAYE payruns (iOS
     * `OvertimePastPayrunsView`, which reads them on open with `loadOvertimeReports`; Android listens, so a report just made shows at
     * once). Only for a person whose overtime the viewer may see ([canSeeOvertimeOf]), newest first ([savedOvertimeReports]).
     */
    fun overtimeReports(personId: String): Flow<PayLoad<SavedReports<OvertimeReportItem>>> {
        val kept = KeptPage<ListedReports>()
        return visitWithReports { visit ->
            kept.change { it.copy(evidence = it.evidence.ofAnEarlierVisit()) }
            base.then { b ->
                overtimeOf(b, personId, SavedReports(emptyList()), SavedReports(emptyList(), failed = true)) {
                    listedReports(b, personId, kept).after(kept).checkedOn(visit, { it.evidence }) { listed, evidence -> listed.copy(evidence = evidence) }
                        .mapLatest { load ->
                            when (load) {
                                PayLoad.Loading -> PayLoad.Loading
                                PayLoad.RulesUnavailable -> PayLoad.RulesUnavailable
                                is PayLoad.Ready -> shownReports(load)
                            }
                        }
                }
            }
        }.distinctUntilChanged()
    }

    /** The saved reports of one person as read, with what they are checked against. */
    private data class ListedReports(val reports: List<StoredReport>, val evidence: ReportEvidence, val failed: Boolean)

    /** `parseOvertimeReportDocument` of each, in `overtimeReportsNewestFirst`'s order (iOS `loadOvertimeReports`). */
    internal suspend fun savedOvertimeReports(documents: List<StoredDocument>): List<JsonObject>? =
        engine.parseOvertimeReports(documents)?.let { engine.overtimeReportsNewestFirst(it) }

    /** When and by whom a saved report was made, "saving…" until the server's time is back (iOS `generatedText` of `OvertimeScreenSupport` and `PayeClaimPeople`). */
    internal fun generatedText(report: JsonObject, rows: JsonObject, words: PayePagesCopy): String =
        if ((report["generatedAtMs"] as? JsonPrimitive)?.doubleOrNull == null) words.savedReportSaving else rows.text("generated").orEmpty()

    /** [reports] with the name of who made each, as the PDF names them. Null: no rulebook answer. */
    internal suspend fun madeBy(b: Base, reports: List<JsonObject>): List<StoredReport>? = reports.map { report ->
        val by = report.text("generatedBy")?.let { id -> b.users.firstOrNull { it.text("id").equals(id, ignoreCase = true) } }
        StoredReport(report, by?.let { engine.personSignatureName(it) ?: return null })
    }

    /** Without a saved report nothing is read to check one against. */
    private fun listedReports(b: Base, personId: String, kept: KeptPage<ListedReports>): Flow<PayLoad<ListedReports>> = channelFlow {
        val stored = listener.listen(orgId, live("overtimeReports", "userId", listOf(personId))).distinctUntilChanged().shareIn(this, SharingStarted.Lazily, 1)
        val evidence = stored.map { it.documents.isNotEmpty() }.distinctUntilChanged()
            .flatMapLatest { any -> if (any) reportEvidence(b, personId) else flowOf(ReportEvidence.NOTHING_READ) }
        combine(stored, evidence) { rows, against -> rows to against }
            .settled({ (rows, _) -> listOf(rows) }, kept) { (rows, against), offline ->
                val reports = savedOvertimeReports(rows.documents)?.let { madeBy(b, it) }
                if (against == null || reports == null) PayLoad.RulesUnavailable
                else PayLoad.Ready(ListedReports(reports, against, failed = offline), offline = b.offline || offline)
            }
            .collect { send(it) }
    }

    private suspend fun shownReports(load: PayLoad.Ready<ListedReports>): PayLoad<SavedReports<OvertimeReportItem>> {
        val unavailable = PayLoad.RulesUnavailable
        val (reports, evidence, failed) = load.value
        val copy = engine.payePagesCopy() ?: return unavailable
        val outOfDate = engine.textConstant("OVERTIME_REPORT_OUT_OF_DATE_LABEL") ?: return unavailable
        val checks = engine.savedReportChecks(reports.map { it.report }, evidence, zone) ?: return unavailable
        val items = reports.zip(checks) { stored, check ->
            val report = stored.report
            val title = rangeTitle(report.text("rangeStart").orEmpty(), report.text("rangeEnd").orEmpty()) ?: return unavailable
            val words = engine.checkedReportRows(stored, check, evidence, zone, nowMs()) ?: return unavailable
            OvertimeReportItem(
                report.text("id").orEmpty(), title, words, generatedText(report, words, copy),
                start = report.text("rangeStart").orEmpty(), end = report.text("rangeEnd").orEmpty(), check = check, outOfDateLabel = outOfDate,
            )
        }
        return PayLoad.Ready(SavedReports(items, failed), load.offline)
    }
}

/** `timesheetSelfSigned` for each of [people], the organisation's creator counted as its Super Admin ([withOrganizationSuperAdmins]). */
internal suspend fun RulebookEngine.selfSignedIn(people: List<JsonObject>, organizationId: String, organization: JsonObject): List<Boolean>? =
    withOrganizationSuperAdmins(people, organizationId, organization.text("creatorUserId"))?.let { timesheetSelfSignedAll(it) }

/** [PayData.Base.members] of [users]: each with their `StaffAccountRole`, `timesheetSelfSigned` ([selfSignedIn]) and `sameEmailUserIds`. Null: no answer. */
internal suspend fun RulebookEngine.payMembers(users: List<JsonObject>, organizationId: String, organization: JsonObject): List<JsonObject>? {
    val roles = taskViewerRoles(users) ?: return null
    val selfSigned = selfSignedIn(users, organizationId, organization) ?: return null
    val roster = rosterPeople(users)?.people ?: return null
    val sameEmail = roster.associate { (it.text("id") ?: "") to (it["sameEmailUserIds"] ?: JsonArray(emptyList())) }
    return users.mapIndexed { i, row ->
        JsonObject(row + mapOf(
            "role" to roles[i],
            "timesheetSelfSigned" to JsonPrimitive(selfSigned[i]),
            "sameEmailUserIds" to (sameEmail[row.text("id")] ?: JsonArray(emptyList())),
        ))
    }
}

/**
 * The one of a person's own [sheets] kept for the pay run that starts on [startDayKey], when none is stored under today's id: an
 * older build filed it under another one, and opening today's would start a second sheet. The rulebook chooses
 * (`pickTimesheetRowForPeriod`, `timesheetSheetHasActivity`), asked as iOS `TimesheetSheetTarget.olderDocumentId` asks it: by the
 * first day alone, as today's id is made. Its value is null when there is none; null: no rulebook answer.
 */
internal suspend fun RulebookEngine.olderSheet(startDayKey: String, sheets: List<PayData.Sheet>): Answered<PayData.Sheet>? {
    val sameDay = sheets.filter { it.start == startDayKey }
    if (sameDay.isEmpty()) return Answered(null)
    val active = timesheetSheetsHaveActivity(sameDay.map { it.data }) ?: return null
    val rows = sameDay.zip(active) { sheet, filledIn -> TimesheetPeriodRow(sheet.start, endDayKey = null, hasActivity = filledIn) }
    return Answered(sameDay.getOrNull(pickTimesheetRowForPeriod(rows, startDayKey, startDayKey) ?: return null))
}
