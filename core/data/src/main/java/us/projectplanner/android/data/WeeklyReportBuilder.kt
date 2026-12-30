package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.DayKeyRange
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.WeeklyReportSection
import us.projectplanner.android.rulebook.WeeklyReportWords
import us.projectplanner.android.rulebook.WeeklyReportWorkbookSheet
import us.projectplanner.android.rulebook.employmentTypesNotChosen
import us.projectplanner.android.rulebook.organizationPayPeople
import us.projectplanner.android.rulebook.overlayPayProfiles
import us.projectplanner.android.rulebook.parseFormerPeople
import us.projectplanner.android.rulebook.parseOperatives
import us.projectplanner.android.rulebook.parsePayRateHistoryDocuments
import us.projectplanner.android.rulebook.parseUsers
import us.projectplanner.android.rulebook.personPayProfiles
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.timesheetSelfSignedAll
import us.projectplanner.android.rulebook.weeklyReportFigures
import us.projectplanner.android.rulebook.weeklyReportFileName
import us.projectplanner.android.rulebook.weeklyReportGenerateCheck
import us.projectplanner.android.rulebook.weeklyReportGeneratedLabel
import us.projectplanner.android.rulebook.weeklyReportSections
import us.projectplanner.android.rulebook.weeklyReportTimesheetInputs
import us.projectplanner.android.rulebook.weeklyReportWords
import us.projectplanner.android.rulebook.weeklyReportWorkbookMoneyFormat
import us.projectplanner.android.rulebook.weeklyReportWorkbookSheets

/** One finished Weekly report, for the PDF and the Excel file. Every word, figure and row is the rulebook's. */
data class WeeklyReport(
    val startDayKey: String,
    val endDayKey: String,
    val organizationName: String,
    /** `weeklyReportFigures.periodText` ("16 – 22 November 2026") and `invoicingPeriodLabel`. */
    val periodText: String,
    val invoicingPeriodLabel: String,
    /** `weeklyReportGeneratedLabel` ("23 Nov 2026 at 09:05"), in the organisation's zone. */
    val generatedText: String,
    val sections: List<WeeklyReportSection>,
    /** `weeklyReportWorkbookSheets`: the whole Excel file. */
    val workbook: List<WeeklyReportWorkbookSheet>,
    /** `weeklyReportWorkbookMoneyFormat`: how Excel shows money in the company's currency. */
    val moneyFormat: String,
    /** The files' heading words, and what to say when a file cannot be made. */
    val words: Map<WeeklyReportWords, String>,
    /** `weeklyReportFileName`. */
    val pdfName: String,
    val excelName: String,
    /** `weeklyReportUnreadNotice`: whose details the server refuses, for the page; the files have it under the Warnings Summary. */
    val unreadNotice: String? = null,
)

/** What Generate Report came to. */
sealed interface WeeklyReportResult {
    data class Ready(val report: WeeklyReport) : WeeklyReportResult

    /** No report, and why in the rulebook's words, with Try again. Never a report from part of what it needs. */
    data class Stopped(val message: String) : WeeklyReportResult

    /** The engine had no answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : WeeklyReportResult

    /** `canOpenWeeklyReport` is false. */
    data object Locked : WeeklyReportResult
}

/**
 * The people of one report: everyone's own pay laid over their stored document before it is read.
 *
 * @property users the roster, one row per person (`rosterPeople`), as `parseUserDocument` reads them.
 * @property operatives the Operatives list.
 * @property visitors the ids of those whose own company is another one ([WeeklyReportBuilder.visitors]).
 */
class WeeklyReportPeople(val users: List<JsonObject>, val operatives: List<JsonObject>, val userIdAliases: JsonObject, val visitors: Set<String> = emptySet())

/** Everything read for one report but the timesheets. Lists are the readers' rows ([OrganizationData]). */
class WeeklyReportSources(
    /** The signed-in person's `users` document with its `id`, the one the page's gate read. */
    val viewer: JsonObject,
    val people: WeeklyReportPeople,
    /** `weeklyReportOrganization(document, now)`. */
    val organization: JsonObject,
    val bookings: List<JsonObject>,
    val managerBookings: List<JsonObject>,
    val subcontractorBookings: List<JsonObject>,
    /** The first organisation day from which the labour and manager bookings are all held ('' = every one). */
    val bookingsCoverFromDayKey: String,
    val subcontractors: List<JsonObject>,
    /** Projects and small works, each with its `collection`. */
    val jobs: List<JsonObject>,
    val leave: List<JsonObject>,
    val bankHolidayDayKeys: List<String>,
    val formerPeople: List<StoredDocument>,
    val timesheets: List<StoredDocument>,
    val payRateHistory: List<StoredDocument>,
    /** `{ resolvedKeys, approvedKeys, acceptedClashes }` ([warningDecisions]). */
    val decisions: JsonObject,
    /** `weeklyReportUnreadNotice`: the line about people the server refuses, or null. */
    val unreadNotice: String? = null,
)

/**
 * Lays the Weekly report's inputs out as web passes them (`lib/weekly-report/weeklyReportData.ts`,
 * `loadTimesheetFeed.ts`) and reads the answers back: `weeklyReportTimesheetInputs`, `weeklyReportFigures`,
 * `weeklyReportGenerateCheck`, `weeklyReportSections`, `weeklyReportWorkbookSheets`. No figure, date, name or word is made
 * here. The iPhone builds its sections in Swift (`WeeklyReportView.buildExportSections`), so it is not the reference for
 * the figures.
 */
class WeeklyReportBuilder(private val engine: RulebookEngine, private val zone: String) {
    private val people = PayrunSnapshotBuilder(engine, zone)

    /**
     * The people of the report. While `privatePay` is on ([profiles] not null) each stored document has the pay profile
     * that counts for the person laid over it (`personPayProfile`, `overlayPayProfile`) before the readers read it, as
     * web's stores do; someone with none reads as stored. Somebody whose document names another company has that company's
     * pay taken off it, so only this company's pays them (§8 "Somebody in two companies", `organizationPayPerson`). The
     * roster is then folded to one row per email (`rosterPeople`, an admin's login first, as web's). Null: no answer.
     *
     * The pay of the [visitors], the people whose own company is another one, is on this company's profile whatever the switch
     * says (1.189.0): with [privatePay] off only theirs are laid, and nobody else's document or Operatives row changes. One of
     * them nobody chose an employment type for here keeps none (`employmentTypeNotChosen`; web `withTypeAsStored`), where the
     * reader says self-employed.
     *
     * @param organization the stored organisation document. @param profiles `parsePayProfileDocument` rows by `subjectId`.
     */
    suspend fun people(
        users: List<StoredDocument>,
        operatives: List<StoredDocument>,
        profiles: Map<String, JsonObject>?,
        organization: JsonObject,
        organizationId: String,
        visitors: Set<String>,
        privatePay: Boolean,
    ): WeeklyReportPeople? {
        val leaveDefaults = organizationAnnualLeaveDefaultsMap(organization)
        val stored = laid(users, profiles, only = visitors.takeUnless { privatePay }) ?: return null
        val paid = engine.organizationPayPeople(organizationId, stored.documents.mapIndexed { i, document -> document.data to stored.profiles[i] }) ?: return null
        val parsed = engine.parseUsers(stored.documents.mapIndexed { i, document -> StoredDocument(document.id, paid[i]) }, leaveDefaults, zone) ?: return null
        val away = users.indices.filter { users[it].id in visitors }
        val typeless = engine.employmentTypesNotChosen(organizationId, away.map { homeOrganizationOf(users[it].data) to paid[it].text("employmentType") }) ?: return null
        val noType = away.filterIndexed { i, _ -> typeless[i] }.mapTo(HashSet()) { users[it].id }
        val userRows = parsed.map { row -> if (row.text("id") in noType) JsonObject(row - "employmentType") else row }
        val rows = people.people(userRows, null, organizationId, organization.text("creatorUserId"), leaveDefaults) ?: return null
        val folded = engine.rosterPeople(withAdminMarks(rows)) ?: return null
        return WeeklyReportPeople(
            users = folded.people ?: return null,
            operatives = engine.parseOperatives(laid(operatives, profiles.takeIf { privatePay })?.documents ?: return null, zone) ?: return null,
            userIdAliases = folded.userIdAliases ?: return null,
            visitors = visitors,
        )
    }

    /** The ids of those of the stored [users] documents whose own company is another one than [organizationId] ([payKeptHere]). Null: no answer. */
    suspend fun visitors(users: List<StoredDocument>, organizationId: String): Set<String>? =
        engine.payKeptHere(organizationId, users.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }, privatePay = false, ::homeOrganizationOf)

    /** Documents with their pay profiles laid over them, and the profile that counts for each (null: none, or not kept on one). */
    private class Laid(val documents: List<StoredDocument>, val profiles: List<JsonObject?>)

    /** [only]: the ids whose pay is on a profile; null: everyone's. */
    private suspend fun laid(documents: List<StoredDocument>, profiles: Map<String, JsonObject>?, only: Set<String>? = null): Laid? {
        if (profiles == null) return Laid(documents, documents.map { null })
        val ids = documents.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "formerUserIds" to (it.data["formerUserIds"] ?: JsonNull))) }
        val chosen = (engine.personPayProfiles(ids, profiles) ?: return null).mapIndexed { i, profile -> profile.takeIf { only == null || documents[i].id in only } }
        val data = engine.overlayPayProfiles(documents.mapIndexed { i, document -> document.data to chosen[i] }) ?: return null
        return Laid(documents.mapIndexed { i, document -> StoredDocument(document.id, data[i]) }, chosen)
    }

    /**
     * The roster with whether each person signs their own timesheet, for the timesheet reads and inputs. Somebody whose own
     * company is another one says so (`otherCompanyPerson`, 1.191.0): their signed sheet then shows the amounts they signed, as
     * the timesheet page does, never today's rate here.
     */
    suspend fun timesheetUsers(people: WeeklyReportPeople): List<JsonObject>? {
        val selfSigned = engine.timesheetSelfSignedAll(people.users) ?: return null
        return people.users.mapIndexed { i, user ->
            val more = mapOf("timesheetSelfSigned" to JsonPrimitive(selfSigned[i])) +
                if (user.text("id") in people.visitors) mapOf("otherCompanyPerson" to JsonPrimitive(true)) else emptyMap()
            JsonObject(user + more)
        }
    }

    /** The report for [range], or why there is none. */
    suspend fun build(range: DayKeyRange, sources: WeeklyReportSources, nowMs: Long): WeeklyReportResult {
        val words = WeeklyReportWords.entries.associateWith { engine.weeklyReportWords(it) ?: return WeeklyReportResult.RulesUnavailable }
        val organization = sources.organization
        val users = timesheetUsers(sources.people) ?: return WeeklyReportResult.RulesUnavailable
        val history = JsonArray(engine.parsePayRateHistoryDocuments(sources.payRateHistory, zone) ?: return WeeklyReportResult.RulesUnavailable)
        val formerPeople = engine.parseFormerPeople(sources.formerPeople) ?: return WeeklyReportResult.RulesUnavailable
        // Two rows on one email: the newest counts (`operativesOnePerEmail` reads `updatedAt`), so its rate does too.
        val operatives = rows(sources.people.operatives.map { OwnTimesheetLabour.withInstants(it) })
        val bookings = rows(sources.bookings.map { OwnTimesheetLabour.withInstants(it) })
        val managerBookings = rows(sources.managerBookings.map { OwnTimesheetLabour.withInstants(it) })

        val timesheets = engine.weeklyReportTimesheetInputs(JsonObject(mapOf(
            "users" to rows(users),
            "operatives" to operatives,
            "storedSheets" to storedSheets(sources.timesheets),
            "bookings" to bookings,
            "managerSiteBookings" to managerBookings,
            "jobs" to rows(sources.jobs),
            "payRateHistory" to history,
            "policyState" to (organization["payrollTimePolicyState"] ?: return WeeklyReportResult.RulesUnavailable),
            "invoicing" to (organization["invoicing"] ?: return WeeklyReportResult.RulesUnavailable),
            "range" to JsonObject(mapOf("startDayKey" to JsonPrimitive(range.startDayKey), "endDayKey" to JsonPrimitive(range.endDayKey))),
            "timeZone" to JsonPrimitive(zone),
            "bookingsCoverFromDayKey" to JsonPrimitive(sources.bookingsCoverFromDayKey),
            "nowMs" to JsonPrimitive(nowMs),
        ))) ?: return WeeklyReportResult.Stopped(words.getValue(WeeklyReportWords.GenerateFailed))

        val figures = engine.weeklyReportFigures(JsonObject(mapOf(
            "organizationName" to (organization["name"] ?: return WeeklyReportResult.RulesUnavailable),
            "startDayKey" to JsonPrimitive(range.startDayKey),
            "endDayKey" to JsonPrimitive(range.endDayKey),
            "bookings" to bookings,
            "managerSiteBookings" to managerBookings,
            "subcontractorBookings" to rows(sources.subcontractorBookings.map { OwnTimesheetLabour.withInstants(it) }),
            "subcontractors" to rows(sources.subcontractors),
            "operatives" to operatives,
            "users" to rows(sources.people.users),
            "projects" to rows(sources.jobs.filter { it.text("collection") == "projects" }),
            "smallWorks" to rows(sources.jobs.filter { it.text("collection") == "smallWorks" }),
            "holidays" to rows(sources.leave),
            "organization" to organization,
            "timesheetWeeks" to rows(timesheets.weeks),
            "timesheetSheets" to rows(timesheets.sheets),
            "payRateHistory" to history,
            "userIdAliases" to sources.people.userIdAliases,
            "warningDecisions" to sources.decisions,
            "viewer" to sources.viewer,
            "bankHolidayDayKeys" to JsonArray(sources.bankHolidayDayKeys.map(::JsonPrimitive)),
            "formerPeople" to rows(formerPeople),
            "unreadNotice" to (sources.unreadNotice?.let(::JsonPrimitive) ?: JsonNull),
        )))
        val sections = figures?.let { engine.weeklyReportSections(it) }

        // Everyone priced has their pay read: the generator goes on only once every pay profile was read whole.
        val priced = listOf("pricedUserIds", "pricedCatalogueOperativeIds").flatMap { (figures?.get(it) as? JsonArray).orEmpty() }
        val check = engine.weeklyReportGenerateCheck(checkInput(sources.viewer, payRead = true, buildFailed = sections == null, priced))
            ?: return WeeklyReportResult.RulesUnavailable
        if (!check.ready) return WeeklyReportResult.Stopped(check.message ?: words.getValue(WeeklyReportWords.GenerateFailed))
        if (figures == null || sections == null) return WeeklyReportResult.Stopped(words.getValue(WeeklyReportWords.BuildFailed))

        val unavailable = WeeklyReportResult.RulesUnavailable
        val name = figures.text("organizationName") ?: return unavailable
        val period = figures.text("periodText") ?: return unavailable
        val invoicingPeriod = figures.text("invoicingPeriodLabel") ?: return unavailable
        val generated = engine.weeklyReportGeneratedLabel(nowMs, zone) ?: return unavailable
        return WeeklyReportResult.Ready(WeeklyReport(
            startDayKey = range.startDayKey,
            endDayKey = range.endDayKey,
            organizationName = name,
            periodText = period,
            invoicingPeriodLabel = invoicingPeriod,
            generatedText = generated,
            sections = sections,
            workbook = engine.weeklyReportWorkbookSheets(figures, period, generated) ?: return unavailable,
            moneyFormat = engine.weeklyReportWorkbookMoneyFormat(figures.text("currencyCode") ?: return unavailable) ?: return unavailable,
            words = words,
            pdfName = engine.weeklyReportFileName(range.startDayKey, "pdf") ?: return unavailable,
            excelName = engine.weeklyReportFileName(range.startDayKey, "xlsx") ?: return unavailable,
            unreadNotice = sources.unreadNotice,
        ))
    }

    /** `weeklyReportGenerateCheck` before anything is worked out: the pay could not be read, in the rulebook's words. */
    suspend fun payFailed(viewer: JsonObject): WeeklyReportResult {
        val check = engine.weeklyReportGenerateCheck(checkInput(viewer, payRead = false, buildFailed = false, emptyList()))
        return check?.message?.let(WeeklyReportResult::Stopped) ?: WeeklyReportResult.RulesUnavailable
    }

    private fun checkInput(viewer: JsonObject, payRead: Boolean, buildFailed: Boolean, pricedIds: List<JsonElement>) = JsonObject(mapOf(
        "viewer" to viewer,
        "periodChosen" to JsonPrimitive(true),
        "organizationPayStatus" to JsonPrimitive(if (payRead) "ready" else "failed"),
        // Asked for before this: a load that failed has already stopped the report (`reportReadsCheck`).
        "bankHolidaysLoaded" to JsonPrimitive(true),
        "buildFailed" to JsonPrimitive(buildFailed),
        "people" to JsonArray(pricedIds.map { JsonObject(mapOf("name" to it, "status" to JsonPrimitive("ready"))) }),
    ))

    private fun rows(items: List<JsonObject>) = JsonArray(items)
}
