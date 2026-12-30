package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import java.io.File

/**
 * The packed script's own answers, recorded by web in the cross-platform contract (`CrossPlatformContract.json`, the copy
 * the emulator tests run the real script against).
 */
internal object ReportContract {
    private val calls: List<JsonObject> by lazy {
        Json.parseToJsonElement(File("../rulebook/src/androidTest/assets/CrossPlatformContract.json").readText())
            .jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
    }

    private fun call(function: String, name: String) =
        calls.single { (it["function"] as JsonPrimitive).content == function && (it["name"] as JsonPrimitive).content == name }

    fun input(function: String, name: String): JsonObject = call(function, name).getValue("input").jsonObject
    fun answer(function: String, name: String): JsonElement = call(function, name).getValue("expected")
}

/** Canned answers for the Weekly report and the Payrun Snapshot's reads; records every call. Not canned = no answer. */
internal class ReportEngine(vararg answers: Pair<String, (JsonArray) -> JsonElement>) : RulebookEngine {
    val answers = answers.toMap(mutableMapOf())
    val calls = mutableListOf<Pair<String, JsonArray>>()
    override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
    override suspend fun start() = Unit
    override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = one(function, args)
    override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { one(it.function, it.args) }

    private fun one(function: String, args: JsonArray): RuleAnswer = synchronized(calls) {
        calls += function to args
        answers[function]?.let { RuleAnswer.Value(it(args)) } ?: RuleAnswer.NoAnswer("not canned: $function")
    }

    fun called(function: String): List<JsonArray> = calls.filter { it.first == function }.map { it.second }
    fun input(function: String): JsonObject = called(function).last()[0].jsonObject
}

/**
 * Server reads a test answers by path: a collection in [failing] is refused, one in [queryFailures] and a document in
 * [documentFailures] fail with that code; one never set is empty (a document: not there).
 */
internal class ReportServerReads : UserDeleteReads {
    val collections = mutableMapOf<String, List<StoredDocument>>()
    val documents = mutableMapOf<String, JsonObject>()
    val failing = mutableSetOf<String>()
    val queryFailures = mutableMapOf<String, String?>()
    val documentFailures = mutableMapOf<String, String?>()
    val asked = mutableListOf<String>()

    override suspend fun document(path: String): ServerRead<JsonObject?> = synchronized(asked) {
        asked += path
        if (path in documentFailures) ServerRead.Failed(documentFailures[path], "not read") else ServerRead.Found(documents[path])
    }

    /** A query by person is filed under `path?userId=id`. */
    override suspend fun query(
        collectionPath: String, equals: List<Pair<String, String>>, inField: String?, inValues: List<String>, limit: Long?,
    ): ServerRead<List<StoredDocument>> = synchronized(asked) {
        val key = collectionPath + equals.joinToString("") { "?${it.first}=${it.second}" }
        asked += key
        when (key) {
            in failing -> ServerRead.Failed("permission-denied", "refused")
            in queryFailures -> ServerRead.Failed(queryFailures[key], "not read")
            else -> ServerRead.Found(collections[key].orEmpty())
        }
    }
}

internal fun strings(vararg values: String) = JsonArray(values.map(::JsonPrimitive))

/** The pay on a users document (`organizationPayPerson`). */
private val PAY_FIELDS = setOf("payBasis", "dayRate", "hourlyRate", "employmentType", "employmentTypeTransitionFrom", "employmentTypeEffectiveAt")

/** In its real shape (`WeeklyReportRulesTest` runs the script): another company's pay off, this company's profile on. */
internal val cannedOrganizationPayPerson: Pair<String, (JsonArray) -> JsonElement> = "organizationPayPerson" to { args ->
    val input = args[0].jsonObject
    val person = input.getValue("person").jsonObject
    if ((person["organizationId"] ?: input["organizationId"]) == input["organizationId"]) person
    else JsonObject(person - PAY_FIELDS + ((input["payProfile"] as? JsonObject)?.getValue("fields")?.jsonObject ?: JsonObject(emptyMap())))
}

/**
 * What the roster rules answer for the made-up company, in their real shapes (`OrganizationRosterRulesTest` runs the
 * script itself): everyone in `members` and the creator are anchored; somebody whose document names another company has
 * their `members` role and that level's toggles.
 */
internal val rosterAnswers: Array<Pair<String, (JsonArray) -> JsonElement>> = arrayOf(
    *otherCompanyAnswers,
    *cannedStatusHere.toList().toTypedArray(),
    "rosterMembersForOrganization" to { args ->
        val input = args[0].jsonObject
        val anchored = (input["members"] as? JsonObject)?.keys.orEmpty() + listOfNotNull((input["creatorUserId"] as? JsonPrimitive)?.takeIf { it.isString }?.content)
        val known = input.getValue("users").jsonArray.map { (it.jsonObject.getValue("id") as JsonPrimitive).content } + input.getValue("missingIds").jsonArray.map { (it as JsonPrimitive).content }
        figuresObj("people" to emptyList<String>(), "userIdAliases" to JsonObject(emptyMap()), "anchoredIds" to anchored.toList(), "unreadIds" to (anchored - known.toSet()).toList())
    },
    "organizationLevelFor" to { args ->
        val input = args[0].jsonObject
        val membership = input["membership"] as? JsonObject
        if (input.getValue("user").jsonObject["organizationId"] == input["organizationId"]) figuresObj("level" to "admin", "isSuperAdmin" to false, "source" to "users")
        // As the rule: a role that names none is a manager's on a membership.
        else if (membership != null) figuresObj("level" to ((membership["role"] as? JsonPrimitive)?.content?.takeIf { it in setOf("admin", "manager", "operative") } ?: "manager"), "isSuperAdmin" to false, "source" to "membership")
        else figuresObj("level" to input.getValue("membersRole"), "isSuperAdmin" to false, "source" to "members")
    },
    // As the rule: no toggle that says a level (asked only of a membership whose role names none).
    "userMissingLevel" to { args ->
        val toggles = args[0].jsonObject["permissions"] as? JsonObject
        JsonPrimitive(listOf("adminAccess", "manager", "operativeMode").none { toggles?.get(it) == JsonPrimitive(true) })
    },
    // "users" at home here, and for a document that stores no company.
    "organizationLineManagerFields" to { args ->
        val input = args[0].jsonObject
        val home = (input.getValue("user").jsonObject["organizationId"] as? JsonPrimitive)?.takeIf { it.isString }
        figuresObj("source" to if (home == null || home == input["organizationId"]) "users" else "none")
    },
    "effectivePermissions" to { args ->
        val role = (args[0].jsonObject.getValue("role") as JsonPrimitive).content
        // An admin's as it is stored, nobody else's.
        val selfSign = role == "admin" && (args[0].jsonObject["permissions"] as? JsonObject)?.get("timesheetSelfSign") == JsonPrimitive(true)
        figuresObj("adminAccess" to (role == "admin"), "manager" to (role == "manager"), "operativeMode" to (role == "operative"), "timesheetSelfSign" to selfSign)
    },
    // As the rule: each as it is stored, the top one first, and Materials on when it is not; the level's flags are the new level's.
    "accountTypePermissions" to { args ->
        val previous = args[1].jsonObject
        fun kept(key: String) = previous[key] ?: (previous["permissions"] as? JsonObject)?.get(key)
        val kind = (args[0] as JsonPrimitive).content
        JsonObject(mapOf(
            "materials" to (kept("materials") ?: JsonPrimitive(true)), "timesheetSelfSign" to (kept("timesheetSelfSign") ?: JsonPrimitive(false)),
            "adminAccess" to JsonPrimitive(kind == "admin"), "manager" to JsonPrimitive(kind != "operative"), "operativeMode" to JsonPrimitive(kind == "operative"),
        ))
    },
    "ORG_MEMBERSHIP_PERMISSION_KEYS" to { JsonArray(listOf("adminAccess", "manager", "operativeMode", "materials", "timesheetSelfSign").map(::JsonPrimitive)) },
    cannedOrganizationPayPerson,
)

/** The people of an unread input whom the server refuses for good ([refused]), or whom asking again may still give. */
private fun unreadIds(args: JsonArray, refused: Boolean): List<String> = args[0].jsonObject.getValue("unread").jsonArray.map { it.jsonObject }
    .filter { person ->
        val forGood = person["refused"] == JsonPrimitive(true) && (person["timesheets"] is JsonArray || person["timesheetsRefused"] == JsonPrimitive(true))
        forGood == refused
    }
    .map { (it.getValue("id") as JsonPrimitive).content }

/**
 * One made-up company and week, with the answers the rules give for it: Ollie (self-employed, whose pay profile is filed
 * under an old id), Ada (the admin looking) and a job. The figures, sections, check and words are the packed script's own
 * from [ReportContract].
 */
internal class ReportWorld {
    val range = "2026-11-16" to "2026-11-22"
    val nowMs = 1795424700000L

    val figures = ReportContract.answer("weeklyReportFigures", "an admin, nothing signed").jsonObject
    val sections = ReportContract.answer("weeklyReportSections", "an admin, nothing signed").jsonArray

    val ollie = StoredDocument("ollie", figuresObj("email" to "ollie@x.test", "firstName" to "Ollie", "surname" to "Op", "formerUserIds" to listOf("inv-ollie"), "dayRate" to 1))
    val ada = StoredDocument("ada", figuresObj("email" to "ada@x.test", "firstName" to "Ada", "surname" to "Min", "formerUserIds" to emptyList<String>(), "adminAccess" to true))
    val profile = StoredDocument("inv-ollie", figuresObj("dayRate" to 240))

    val engine = ReportEngine(
        *rosterAnswers,
        *figureDateAnswers.toList().toTypedArray(),
        "canOpenWeeklyReport" to { JsonPrimitive(true) },
        "weeklyReportOrganization" to { ReportContract.answer("weeklyReportOrganization", "the settings from the stored document") },
        "payRunsOverlapping" to { JsonArray(listOf(figuresObj("startDayKey" to "2026-11-15", "endDayKey" to "2026-11-30"))) },
        "securitySwitchOn" to { JsonPrimitive(true) },
        "parseAnnualLeaveDefaults" to { figuresObj("startMonth" to 1) },
        // The reader keeps the stored fields; `accountKind` and the rest are what the rules below read.
        "parseUserDocument" to { args -> JsonObject(args[1].jsonObject + mapOf("id" to args[0], "accountKind" to JsonPrimitive(if (args[0] == JsonPrimitive("ada")) "admin" else "operative"))) },
        "parseOperativeDocument" to { args -> JsonObject(args[1].jsonObject + ("id" to args[0])) },
        "rosterPeople" to { args -> figuresObj("people" to args[0].jsonArray.toList(), "userIdAliases" to JsonObject(mapOf("twin" to JsonPrimitive("ollie")))) },
        "isOrganizationSuperAdmin" to { JsonPrimitive(false) },
        "catalogueOperativePaySubjects" to { JsonArray(emptyList()) },
        "payProfileReadPlan" to { figuresObj("kind" to "all") },
        "PAY_PROFILES_COLLECTION" to { JsonPrimitive("payProfiles") },
        "PAY_RATE_HISTORY_COLLECTION" to { JsonPrimitive("operativeDayRateHistory") },
        "DELETED_PEOPLE_COLLECTION" to { JsonPrimitive("deletedPeople") },
        "MEMBER_NAMES_COLLECTION" to { JsonPrimitive("memberNames") },
        // By lower-case id, and the entry's name over the person's (`OrganizationRosterRulesTest` runs the script itself).
        "parseMemberNameDocuments" to { args -> JsonObject(args[0].jsonArray.associate { (it.jsonObject.getValue("id") as JsonPrimitive).content.lowercase() to it.jsonObject.getValue("data") }) },
        "applyMemberNames" to { args ->
            JsonArray(args[0].jsonArray.map { person ->
                val ids = listOf(person.jsonObject.getValue("id")) + (person.jsonObject["formerUserIds"] as? JsonArray).orEmpty()
                val entry = ids.firstNotNullOfOrNull { args[1].jsonObject[(it as JsonPrimitive).content.lowercase()] as? JsonObject }
                if (entry == null) person else JsonObject(person.jsonObject + entry)
            })
        },
        "payProfilePath" to { args -> JsonPrimitive("organizations/${(args[0] as JsonPrimitive).content}/payProfiles/${(args[1] as JsonPrimitive).content}") },
        "parsePayProfileDocument" to { args -> figuresObj("subjectId" to args[0], "fields" to args[1]) },
        "personPayProfileIds" to { args -> JsonArray(listOf(args[0].jsonObject.getValue("id")) + ((args[0].jsonObject["formerUserIds"] as? JsonArray) ?: JsonArray(emptyList()))) },
        "personPayProfile" to { args -> args[1].jsonArray.firstOrNull() ?: JsonNull },
        "overlayPayProfile" to { args -> JsonObject(args[0].jsonObject + ((args[1] as? JsonObject)?.get("fields")?.jsonObject ?: JsonObject(emptyMap()))) },
        // Who stops the report and who gets the line, for people who have something in the period.
        "weeklyReportUnreadNames" to { args -> JsonArray(unreadIds(args, refused = false).map { JsonPrimitive("name of $it") }) },
        "weeklyReportUnreadNotice" to { args -> unreadIds(args, refused = true).joinToString().ifEmpty { null }?.let { JsonPrimitive("not read: $it") } ?: JsonNull },
        "timesheetSelfSigned" to { JsonPrimitive(false) },
        "weeklyReportTimesheetReads" to { JsonArray(listOf(figuresObj("personId" to "ollie", "userIds" to listOf("ollie", "twin"), "limit" to 80))) },
        "weeklyReportPersonName" to { args -> (args[0] as? JsonObject)?.let { JsonPrimitive("${(it["firstName"] as JsonPrimitive).content} ${(it["surname"] as JsonPrimitive).content}") } ?: JsonPrimitive("Unknown") },
        "reportReadsCheck" to { args ->
            val input = args[0].jsonObject
            val failed = input.values.any { it == JsonPrimitive(true) || (it as? JsonArray)?.isNotEmpty() == true }
            figuresObj("ready" to !failed, "failedNames" to (input["timesheetsFailedNames"] ?: JsonArray(emptyList())), "message" to if (failed) "Could not load: $input" else null)
        },
        "warningResolutionRecords" to { args -> args[0] },
        "resolvedWarningKeys" to { strings("gone") },
        "approvedWarningKeys" to { strings("approved") },
        "parsePayRateHistoryDocuments" to { args -> JsonArray(args[0].jsonArray.map { JsonObject(it.jsonObject.getValue("data").jsonObject + ("id" to it.jsonObject.getValue("id"))) }) },
        "parseFormerPersonDocument" to { args -> JsonObject(args[1].jsonObject + ("id" to args[0])) },
        "dayKeyInOrganizationZone" to { args -> JsonPrimitive((args[0] as JsonPrimitive).content.take(10)) },
        "weeklyReportTimesheetInputs" to { ReportContract.answer("weeklyReportTimesheetInputs", "the bookings are not all held, no sheets stored") },
        "weeklyReportFigures" to { figures },
        "weeklyReportSections" to { sections },
        "weeklyReportGenerateCheck" to { args ->
            val input = args[0].jsonObject
            when {
                input["organizationPayStatus"] == JsonPrimitive("failed") -> ReportContract.answer("weeklyReportGenerateCheck", "the pay could not be read")
                input["buildFailed"] == JsonPrimitive(true) -> ReportContract.answer("weeklyReportGenerateCheck", "the figures failed")
                else -> ReportContract.answer("weeklyReportGenerateCheck", "ready")
            }
        },
        "weeklyReportGeneratedLabel" to { JsonPrimitive("23 Nov 2026 at 09:05") },
        "weeklyReportFileName" to { args -> args[0].jsonObject.let { JsonPrimitive("WeeklyReport-${(it["periodStartDayKey"] as JsonPrimitive).content.replace("-", "")}.${(it["extension"] as JsonPrimitive).content}") } },
        "weeklyReportWorkbookSheets" to { ReportContract.answer("weeklyReportWorkbookSheets", "an admin, nothing signed") },
        "weeklyReportWorkbookMoneyFormat" to { args -> JsonPrimitive("${(args[0] as JsonPrimitive).content} #,##0.00") },
        "WEEKLY_REPORT_BUILD_FAILED_MESSAGE" to { JsonPrimitive("build failed") },
        "WEEKLY_REPORT_GENERATE_FAILED_MESSAGE" to { JsonPrimitive("generate failed") },
        "WEEKLY_REPORT_EXCEL_FAILED_MESSAGE" to { JsonPrimitive("excel failed") },
        "WEEKLY_REPORT_PDF_FAILED_MESSAGE" to { JsonPrimitive("pdf failed") },
        "WEEKLY_REPORT_BRAND" to { JsonPrimitive("PROJECT PLANNER") },
        "WEEKLY_REPORT_TITLE" to { JsonPrimitive("WEEKLY REPORT") },
        "WEEKLY_REPORT_PERIOD_LABEL" to { JsonPrimitive("Period") },
        "WEEKLY_REPORT_INVOICING_PERIOD_LABEL" to { JsonPrimitive("Invoicing period") },
        "WEEKLY_REPORT_GENERATED_LABEL" to { JsonPrimitive("Generated") },
    )

    val reads = ReportServerReads().apply {
        collections["$ORG/payProfiles"] = listOf(profile)
        collections["$ORG/settings?userId=ollie"] = listOf(StoredDocument("timesheet_ollie_1", figuresObj("userId" to "ollie")))
        collections["$ORG/settings?userId=twin"] = listOf(StoredDocument("timesheet_twin_1", figuresObj("userId" to "twin")))
        collections["$ORG/operativeDayRateHistory"] = listOf(StoredDocument("rate-1", figuresObj("oldRate" to 200)))
        collections["$ORG/deletedPeople"] = listOf(StoredDocument("left-1", figuresObj("name" to "Len Left")))
    }

    val session = Session(
        uid = "ada", email = "ada@x.test", organizationId = "org-1", organizationName = "Raccord", timeZone = "Europe/London",
        permissionLevel = "admin", user = ada.data, userDocument = ada.data,
    )

    private val window = DownloadStart.From(1794700800000) // 15 Nov 2026 00:00Z
    fun rows(vararg items: JsonObject, window: DownloadStart.From? = null) = Live.Rows(items.toList(), fromCache = false, failedSources = 0, window = window)

    val organization = MutableStateFlow<Live>(rows(figuresObj("name" to "Raccord", "creatorUserId" to "ada")))
    val users = MutableStateFlow(PlannedRows(listOf(ollie, ada), fromCache = false, failedSources = 0))
    val operatives = MutableStateFlow<Live>(Live.Rows(emptyList(), fromCache = false, failedSources = 0, stored = listOf(StoredDocument("op-1", figuresObj("firstName" to "Kit")))))
    val bookings = MutableStateFlow<Live?>(rows(figuresObj("id" to "b1", "dateMs" to 1795305600000), window = window))
    val managerBookings = MutableStateFlow<Live?>(rows(figuresObj("id" to "m1", "dateMs" to 1795305600000), window = window))
    val subcontractorBookings = MutableStateFlow<Live?>(rows(window = window))
    val subcontractors = MutableStateFlow<Live>(rows())
    val jobs = MutableStateFlow<Live?>(rows(figuresObj("id" to "job-1", "collection" to "projects"), figuresObj("id" to "sw-1", "collection" to "smallWorks")))
    val leave = MutableStateFlow<Live?>(rows(figuresObj("id" to "h1")))
    val downloadUnanswered = MutableStateFlow(false)
    var holidays: Flow<BankHolidayYears> = flowOf(BankHolidayYears(loaded = mapOf(2026 to listOf(BankHoliday("2026-12-25", "Christmas Day")))))
    var config: Flow<PlatformConfigSnapshot> = flowOf(PlatformConfigSnapshot(JsonObject(emptyMap()), fromCache = false, failed = false))
    val needed = mutableListOf<List<String>>()

    fun generator(asked: BankHolidaysNow = BankHolidaysNow { _, _ -> holidays }) = WeeklyReportGenerator(
        engine = engine,
        lists = WeeklyReportLists(organization, users, operatives, bookings, managerBookings, subcontractorBookings, subcontractors, jobs, leave, downloadUnanswered),
        reads = reads,
        holidays = asked,
        platformConfig = config,
        session = session,
        needDays = { synchronized(needed) { needed += it } },
        waitMs = { 30_000 },
        nowMs = { nowMs },
    )

    suspend fun generate() = generator().generate(range.first, range.second)

    companion object {
        const val ORG = "organizations/org-1"
    }
}
