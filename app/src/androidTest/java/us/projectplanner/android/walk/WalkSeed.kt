package us.projectplanner.android.walk

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.deadlinesDocumentId
import us.projectplanner.android.rulebook.healthSafetyDocumentIds
import us.projectplanner.android.rulebook.toolboxTalkById
import us.projectplanner.android.rulebook.toolboxTalkPicker
import us.projectplanner.android.rulebook.valueOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/**
 * One invented company with something on every page, put into the Firebase emulators with their admin access. The stored
 * names are those of the shared contract's own samples (`CrossPlatformContract.json`, `collections`) and of `WriterRulesRig`;
 * the talk, the claims and the document ids are the rulebook's answers. It has what the table of
 * docs/release/PHONE_WALKTHROUGH.md ("Before you start", A to I) asks for: Ollie is A, Mia B, Ada C and Sam D.
 */
internal class WalkSeed(private val engine: RulebookEngine, private val legalPackVersion: String) {
    class Who(val key: String, val uid: String, val first: String, val last: String, val role: String) {
        val email = "$key@example.test"
        val name = "$first $last"
    }

    companion object {
        const val ORG = "org-walk"
        const val PASSWORD = "walk-password-1"
        const val PROJECT = "job-harbour"
        const val SECOND = "job-mill"
        const val SMALL = "small-gutter"
        val ADMIN = Who("ada", "uid-ada", "Ada", "Admin", "admin")
        val MANAGER = Who("mia", "uid-mia", "Mia", "Manager", "manager")
        val OPERATIVE = Who("ollie", "uid-ollie", "Ollie", "Operative", "operative")

        /** Nobody signs in as them: the person with no bookings. */
        val SPARE = Who("sam", "uid-sam", "Sam", "Spare", "operative")
        private const val STAMP = 1_790_000_000_000L
        private val ZONE = ZoneId.of("Europe/London")

        /** One notification each: its title and its words. */
        val NOTICES = mapOf(
            ADMIN to ("Material order sent" to "Mia Manager sent an order for Harbour Street."), MANAGER to ("Leave request" to "Ollie Operative asked for a day off."),
            OPERATIVE to ("New booking" to "You were booked on Harbour Street."),
        )

        /** The admin's notification of the warning that the manager dismisses in step 21, put there for the admin's own part. */
        const val DISMISSED = "N-DISMISSED"

        /** The day the company was seeded, kept on the phone: a part that goes on after midnight in the UK counts from the same day as its bookings. */
        private val dayFile get() = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "walk-day.txt")
        val today: LocalDate get() = runCatching { LocalDate.parse(dayFile.readText()) }.getOrElse { LocalDate.now(ZONE) }

        /** The Monday of this week: the seed's bookings are counted from it. */
        val monday: LocalDate get() = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

        /** The days of this week with a booking: the working days, and today if it is none of them. */
        fun bookedDays() = ((0L..4L).map(monday::plusDays) + today).distinct()

        /** The two invented files: stored with a task, and in the phone's own folders ([WalkPhone.putFilesToPick]). */
        fun photo(): ByteArray {
            val picture = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(0x3A, 0x7B, 0xD5)) }
            return ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        }

        fun pdf(): ByteArray {
            val document = PdfDocument()
            val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
            page.canvas.drawText("Walk test drawing", 72f, 72f, Paint().apply { textSize = 24f })
            document.finishPage(page)
            return ByteArrayOutputStream().also { document.writeTo(it); document.close() }.toByteArray()
        }
    }

    init {
        // Before anything below asks for the day.
        dayFile.writeText("${LocalDate.now(ZONE)}")
    }

    private val org = "organizations/$ORG"
    private fun at(day: LocalDate, hour: Int = 0) = obj("__seconds" to day.atTime(hour, 0).atZone(ZONE).toEpochSecond())
    private val now = obj("__seconds" to Instant.now().epochSecond)
    private val weekBefore = at(today.minusDays(7), 9)
    private val stamps = obj("organizationId" to ORG, "createdAt" to weekBefore, "updatedAt" to weekBefore)

    suspend fun run() {
        company()
        for (who in listOf(ADMIN, MANAGER, OPERATIVE, SPARE)) person(who)
        jobs()
        bookings()
        leave()
        siteWork()
        materials()
        for ((who, said) in NOTICES) put("$org/notifications", "N-${who.first.uppercase()}", notice(who, said.first, said.second))
        put("$org/notifications", DISMISSED, notice(ADMIN, "Warning dismissed by ${MANAGER.name}", "${MANAGER.name} dismissed an operative booking clash warning.", "warning_removed"))
    }

    private fun company() {
        put("organizations", ORG, obj(
            "name" to "Walk Test Builders", "country" to "GB", "countryCode" to "GB", "currencyCode" to "GBP", "currency" to "GBP",
            "officeAddressLine1" to "1 High St", "officeCity" to "Leeds", "officePostcode" to "LS1 1AA", "documentAbbreviation" to "WTB",
            "creatorUserId" to ADMIN.uid, "members" to mapOf(ADMIN.uid to "admin", MANAGER.uid to "manager", OPERATIVE.uid to "operative", SPARE.uid to "operative"),
            "billing" to mapOf("status" to "active"),
            // The walkthrough's table, I: a PAYE payday; and two pay runs a month for everybody else.
            "invoicing" to mapOf("payePayday" to 25, "paymentRunMode" to "date_ranges", "paymentRunDateRanges" to listOf(mapOf("startDay" to 1, "endDay" to 15), mapOf("startDay" to 16, "endDay" to 31))),
            "payrollTimePolicy" to mapOf("standardDayStart" to "07:30", "standardDayEnd" to "16:00", "unpaidBreakMinutes" to 30, "breakWindowStart" to "12:00", "breakWindowEnd" to "12:30"),
            "warningDetection" to mapOf("detectClashes" to true, "clashLookaheadMode" to "days", "clashLookaheadDays" to 14, "includeWeekendsForUnbookedLabour" to false),
            "createdAt" to weekBefore, "updatedAt" to weekBefore,
        ))
        // The security switches as production has them, and Settings' Data health for this company.
        put("platformConfig", "app", JsonObject(listOf("enforcedReads", "privatePay", "operativeOwnLeave", "dataCheckPanel").associate { "${it}OrganizationIds" to json(listOf(ORG)) }))
        put("$org/settings", "jobTypes", obj("jobTypes" to listOf("CAT A", "Fit out", "Small Works")))
    }

    private suspend fun person(who: Who) {
        val admin = who.role == "admin"
        val manager = who.role == "manager"
        val operative = who.role == "operative"
        val permissions = mapOf(
            "adminAccess" to admin, "manager" to manager, "operatives" to !operative, "operativeMode" to operative, "projects" to !operative, "smallWorks" to !operative,
            "materials" to true, "siteAudit" to true, "skills" to !operative, "qualifications" to !operative, "subContractors" to !operative, "wholesalersOrderHistory" to !operative,
            "weeklyReports" to !operative, "dailyOverview" to !operative, "annualLeaveSelfBook" to false, "timesheetSelfSign" to false,
        )
        val lineManager = when { operative -> MANAGER.uid; manager -> ADMIN.uid; else -> null }
        val employment = if (operative) "self_employed" else "paye"
        val user = JsonObject(obj(
            "firstName" to who.first, "lastName" to who.last, "surname" to who.last, "email" to who.email, "role" to who.role, "isActive" to true, "passwordSet" to true,
            "isSuperAdmin" to admin, "permissions" to permissions, "policyAccepted" to true, "legalPackVersion" to legalPackVersion,
            "assignedManagerUserId" to lineManager, "assignedManagerUserIds" to listOfNotNull(lineManager), "hasNoLineManager" to admin, "employmentType" to employment,
        ) + JsonObject(permissions.mapValues { json(it.value) }) + stamps)
        put("users", who.uid, user)
        put("users/${who.uid}/orgMemberships", ORG, obj("role" to who.role, "status" to "active", "isSuperAdmin" to admin, "accountActive" to true, "permissions" to permissions))
        put("$org/userEmails", who.email, obj("userId" to who.uid))
        put("$org/payProfiles", who.uid, obj("userId" to who.uid, "employmentType" to employment, "payBasis" to "day", "dayRate" to 200))
        if (operative) put("$org/operatives", "row-${who.key}", JsonObject(obj(
            "id" to "row-${who.key}", "firstName" to who.first, "lastName" to who.last, "name" to who.name, "email" to who.email, "phone" to "", "isActive" to true,
            "skills" to emptyList<String>(), "qualifications" to emptyList<String>(),
        ) + stamps)) else put("$org/managers", "row-${who.key}", JsonObject(obj(
            "id" to "row-${who.key}", "firstName" to who.first, "lastName" to who.last, "email" to who.email, "isActive" to true,
        ) + stamps))

        val input = obj(
            "uid" to who.uid, "user" to user, "organizations" to mapOf(ORG to mapOf("name" to "Walk Test Builders")), "memberships" to emptyMap<String, Any>(), "stamp" to STAMP,
        )
        val answer = checkNotNull(engine.call("authClaimsForPerson", JsonArray(listOf(input))).valueOrNull() as? JsonObject) { "The rulebook gave no claims" }
        put("users/${who.uid}/private", "authClaims", obj("v" to STAMP))
        if (who == SPARE) return
        auth("accounts", obj("localId" to who.uid, "email" to who.email, "password" to PASSWORD))
        auth("accounts:update", obj("localId" to who.uid, "emailVerified" to true, "customAttributes" to answer.getValue("claims").toString()))
    }

    private fun jobs() {
        val client = mapOf("id" to "client-north", "name" to "Northgate Homes", "email" to "", "phone" to "")
        put("$org/clients", "client-north", JsonObject(obj("id" to "client-north", "name" to "Northgate Homes", "contactPerson" to "Cara Client", "email" to "cara@example.test", "phone" to "", "address" to "2 Low Rd, York") + stamps))
        fun job(id: String, number: String, site: String, type: String) = JsonObject(obj(
            "id" to id, "jobNumber" to number, "siteName" to site, "addressLine1" to "1 $site", "addressLine2" to "", "townCity" to "Leeds", "postcode" to "LS1 1AA",
            "siteAddress" to "1 $site, Leeds, LS1 1AA", "client" to client, "startDate" to at(today.minusDays(30)), "endDate" to at(today.plusDays(60)), "jobType" to type,
            "managerId" to "user:${MANAGER.uid}", "managerIds" to listOf("user:${MANAGER.uid}"), "managerUserIds" to listOf(MANAGER.uid), "isLive" to true,
            "latitude" to 53.7997, "longitude" to -1.5492, "description" to "Walk test job",
        ) + stamps)
        put("$org/projects", PROJECT, job(PROJECT, "J-100", "Harbour Street", "CAT A"))
        put("$org/projects", SECOND, job(SECOND, "J-101", "Mill Lane", "Fit out"))
        put("$org/smallWorks", SMALL, job(SMALL, "SW-7", "Gutter Repair", "Small Works"))
    }

    private fun bookings() {
        fun labour(id: String, day: LocalDate, job: String, collection: String) = put("$org/bookings", id, JsonObject(obj(
            "id" to id, "operativeId" to OPERATIVE.uid, "projectId" to job, "jobCollection" to collection, "date" to at(day), "timeSlot" to "FULL DAY", "bookedBy" to ADMIN.name,
            "bookedByUserId" to ADMIN.uid, "notes" to "", "status" to "Confirmed", "isBreakRemoved" to false,
        ) + stamps))
        fun own(id: String, who: Who, day: LocalDate, place: Map<String, Any?>) = put("$org/managerSiteBookings", id, JsonObject(obj(
            "id" to id, "userId" to who.uid, "date" to at(day), "timeSlot" to "FULL DAY", "isBreakRemoved" to false, "bookedByUserId" to who.uid,
        ) + obj(*place.toList().toTypedArray()) + stamps))
        val harbour = mapOf("locationType" to "project", "locationId" to PROJECT, "jobCollection" to "projects")
        for (day in bookedDays()) {
            labour("B-$day", day, PROJECT, "projects")
            // E: the manager finishes an hour late today.
            own("MM-$day", MANAGER, day, if (day == today) harbour + mapOf("timeSlot" to "CUSTOM_HOURS", "workStartTime" to "07:30", "workEndTime" to "17:00") else harbour)
            own("MA-$day", ADMIN, day, mapOf("locationType" to "office"))
        }
        // Two places at the same hours: the clash of the Warnings page.
        val clash = monday.plusDays(8)
        labour("CLASH-1", clash, PROJECT, "projects")
        labour("CLASH-2", clash, SMALL, "smallWorks")
    }

    /** A day off and a morning off that wait for the manager: step 22 approves the one and declines the other. */
    private fun leave() {
        fun request(id: String, day: LocalDate, slot: String) = put("$org/holidayBookings", id, obj(
            "id" to id, "organizationId" to ORG, "userId" to OPERATIVE.uid, "operativeId" to null, "status" to "pending", "timeSlot" to slot, "approvedByUserId" to null,
            "cancellationRequestedByUserId" to null, "decisionNote" to null, "startDate" to at(day), "endDate" to at(day), "cancellationRequestedAt" to null, "createdAt" to weekBefore, "updatedAt" to weekBefore,
        ))
        request("LEAVE-1", monday.plusDays(28), "FULL DAY")
        request("LEAVE-2", monday.plusDays(31), "AM")
    }

    private suspend fun siteWork() {
        fun task(id: String, title: String, operatives: List<String>, managers: List<String>, files: JsonObject = obj()) = put("$org/tasks", id, JsonObject(obj(
            "id" to id, "projectId" to PROJECT, "title" to title, "details" to "Second floor", "createdBy" to ADMIN.name, "createdByUserId" to ADMIN.uid, "status" to "To Do", "priority" to "Medium",
            "assignedOperativeId" to operatives.firstOrNull(), "assignedOperativeIds" to operatives, "assignedManagerId" to managers.firstOrNull(), "assignedManagerIds" to managers,
            "dueDate" to at(today.plusDays(3)), "items" to emptyList<Any>(), "completedItemIds" to emptyList<String>(),
        ) + files + stamps))
        task("T-SOCKETS", "Fit sockets", listOf("row-ollie"), listOf("row-mia"))
        task("T-SKIP", "Order the skip", emptyList(), listOf("row-ada", "row-mia"))
        // H: one for the admin, with a PDF and a photo.
        task("T-FILES", "Check the drawing", emptyList(), listOf("row-ada"), obj(
            "attachedImageURLs" to listOf(upload("tasks/T-FILES/photo.jpg", "image/jpeg", photo())),
            "attachedFileURL" to upload("tasks/T-FILES/drawing.pdf", "application/pdf", pdf()), "attachedFileName" to "drawing.pdf",
        ))

        put("$org/settings", checkNotNull(engine.deadlinesDocumentId(PROJECT, false)), obj("projectId" to PROJECT, "items" to listOf(mapOf(
            "id" to "D-1", "title" to "First fix complete", "location" to "Ground Floor", "locations" to listOf("Ground Floor"), "dueDayKey" to today.plusDays(10).toString(),
            "assigneeUserIds" to listOf(MANAGER.uid, OPERATIVE.uid), "completed" to false,
        ))))
        put("$org/settings", "deadlineAssignments", obj("projects" to mapOf(PROJECT.uppercase() to listOf(MANAGER.uid, OPERATIVE.uid))))

        val none = JsonArray(emptyList())
        val pick = checkNotNull(engine.toolboxTalkPicker(none, none, "", null)).groups.flatMap { it.talks }.first().id
        val talk = checkNotNull(checkNotNull(engine.toolboxTalkById(none, none, pick)).value)
        put("$org/settings", checkNotNull(engine.healthSafetyDocumentIds(PROJECT, false)).first(), obj(
            "talks" to listOf(talk), "ramsDocuments" to emptyList<Any>(), "otherDocuments" to emptyList<Any>(),
            "issues" to listOf(mapOf(
                "id" to "ISS-1", "projectId" to PROJECT, "talkId" to pick, "weekCommencing" to at(monday), "status" to "awaiting", "issuedByUserId" to ADMIN.uid, "issuedAt" to now, "recipientUserIds" to listOf(OPERATIVE.uid, MANAGER.uid, ADMIN.uid),
            )),
            // Issuing a talk writes a row to sign for each person: only that puts it on their page (RULEBOOK, `toolboxTalksToSign`).
            "signatures" to listOf(OPERATIVE, MANAGER, ADMIN).map { mapOf("id" to "SIG-${it.key}", "issueId" to "ISS-1", "userId" to it.uid, "status" to "pending") },
        ))

        put("$org/variations", "V-1", obj(
            "id" to "V-1", "orgId" to ORG, "parentId" to PROJECT, "parentType" to "project", "parentName" to "J-100 · Harbour Street", "origin" to "app", "voNumber" to "VO-001", "sequence" to 1,
            "voNumberLocked" to false, "numberHistory" to emptyList<Any>(), "heading" to "Extra lighting", "description" to "Client asked for one more", "status" to "open",
            "labour" to listOf(mapOf("id" to "L-1", "trade" to "Electrician", "hours" to 8, "operatives" to 2, "hoursEach" to 4)),
            "materials" to listOf(mapOf("id" to "M-1", "name" to "Double socket", "quantity" to "4", "quantityValue" to 4, "unit" to "no")),
            "customLines" to emptyList<Any>(), "subcontractorLines" to emptyList<Any>(), "evidence" to emptyList<Any>(), "totalLabourHours" to 8, "materialLineCount" to 1, "evidenceCount" to 0,
            "createdByUid" to ADMIN.uid, "createdByName" to ADMIN.name, "isDeleted" to false, "createdAt" to weekBefore, "updatedAt" to weekBefore,
        ))
        put("$org/siteAudits", "AUD-1", JsonObject(obj(
            "id" to "AUD-1", "projectId" to PROJECT, "projectJobNumber" to "J-100", "projectName" to "Harbour Street", "type" to "General", "customTitle" to "Plant room snags", "authorName" to ADMIN.name,
            "date" to at(today.minusDays(2)), "createdByUserId" to ADMIN.uid, "visibleToOperatives" to true,
            "items" to listOf(mapOf("id" to "item-1", "title" to "Leak", "location" to "Plant room", "assignee" to "Bob", "comments" to "Drip under the valve", "annotations" to "", "createdAt" to weekBefore)),
        ) + stamps))
        put("$org/qualifications", "IPAF-3A", obj(
            "name" to "IPAF 3a", "hasEndDate" to true, "code" to "IPAF-3A", "section" to "Plant", "subsection" to "Access", "awardingBody" to "IPAF", "level" to 2, "renewYears" to 5,
            "renewalType" to "Renew", "status" to "Active", "notes" to "Mobile vertical", "createdAt" to weekBefore, "updatedAt" to weekBefore,
        ))
    }

    private fun materials() {
        put("$org/wholesalers", "W-1", JsonObject(obj("id" to "W-1", "name" to "Builders Supplies", "contacts" to listOf(mapOf("id" to "wc-1", "name" to "Orders", "email" to "orders@example.test", "phone" to ""))) + stamps))
        put("$org/materialCatalogue", "CAT-1", JsonObject(obj(
            "id" to "CAT-1", "name" to "Plasterboard 12.5mm", "defaultUnit" to "Box", "orderUnit" to "Pack", "contentAmount" to 10, "contentMeasure" to "pcs", "brand" to "Gyproc", "productCode" to "PB125", "createdByUserId" to ADMIN.uid,
        ) + stamps))
        put("$org/materials", "M-1", JsonObject(obj(
            "id" to "M-1", "projectId" to PROJECT, "material" to "Plasterboard", "quantity" to 10, "unit" to "Number", "orderUnit" to "Each", "contentAmount" to null, "contentMeasure" to null,
            "status" to "not_ordered", "date" to at(today), "addedBy" to ADMIN.name, "addedByUserId" to ADMIN.uid, "addedAt" to weekBefore,
        ) + stamps))
        put("$org/materialSendRecords", "R-1", obj(
            "id" to "R-1", "projectId" to PROJECT, "requestType" to "Order", "sentAt" to weekBefore, "sentBy" to MANAGER.name,
            "recipients" to listOf(mapOf("name" to "Orders", "email" to "orders@example.test", "wholesalerName" to "Builders Supplies")),
            "lines" to listOf(mapOf("materialId" to "M-1", "name" to "Plasterboard", "quantity" to 10, "unit" to "Number", "quantityText" to "10no")),
        ))
        put("$org/subcontractors", "SUB-1", JsonObject(obj(
            "id" to "SUB-1", "name" to "Sparks Electrical", "subcontractorType" to "Electrical", "website" to "", "address" to "",
            "contacts" to listOf(mapOf("id" to "c-1", "name" to "Sue Sub", "email" to "sue@example.test", "contactNumber" to "", "position" to "Installer")),
            "documents" to mapOf("insurance" to emptyList<Any>(), "rams" to emptyList<Any>()),
        ) + stamps))
    }

    private fun notice(who: Who, title: String, message: String, type: String = "booking_created") = obj(
        "organizationId" to ORG, "userId" to who.uid, "type" to type, "title" to title, "message" to message, "isRead" to false, "createdAt" to now,
    )

    // MARK: - The emulators' admin access, as `WriterRulesRig` uses it

    private fun put(parent: String, id: String, data: JsonObject) {
        val name = "projects/${WalkRunner.PROJECT}/databases/(default)/documents/$parent/$id"
        val write = JsonObject(mapOf("update" to JsonObject(mapOf("name" to JsonPrimitive(name), "fields" to fields(data)))))
        val url = "http://${WalkRunner.HOST}:8080/v1/projects/${WalkRunner.PROJECT}/databases/(default)/documents:commit"
        val body = JsonObject(mapOf("writes" to JsonArray(listOf(write))))
        onceMoreIfCutOff { post(url, body, "seeding $parent/$id") }
    }

    /**
     * The phone changes from Wi-Fi to its mobile network once it notices the walk's lock, and drops what is under way. A
     * whole record or file sent again gives the same one.
     */
    private fun <T> onceMoreIfCutOff(send: () -> T): T = try {
        send()
    } catch (e: IOException) {
        println("$e: sent once more")
        Thread.sleep(3_000)
        send()
    }

    /** Puts a file into the Storage emulator and gives its download link, as the app stores one. */
    private fun upload(path: String, type: String, bytes: ByteArray): String = onceMoreIfCutOff { uploadOnce(path, type, bytes) }

    private fun uploadOnce(path: String, type: String, bytes: ByteArray): String {
        val bucket = "https://${WalkRunner.STORAGE}/v0/b/${WalkRunner.PROJECT}.appspot.com/o"
        val name = URLEncoder.encode("$org/$path", "UTF-8")
        val connection = URL("$bucket?name=$name").openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Authorization", "Bearer owner")
        connection.setRequestProperty("Content-Type", type)
        connection.outputStream.use { it.write(bytes) }
        val code = connection.responseCode
        check(code in 200..299) { "storage $path answered $code: ${connection.errorStream?.use { it.readBytes().decodeToString() }.orEmpty().take(500)}" }
        val token = (Json.parseToJsonElement(connection.inputStream.use { it.readBytes().decodeToString() }) as JsonObject)["downloadTokens"]
        return "$bucket/$name?alt=media&token=${(token as JsonPrimitive).content.substringBefore(',')}"
    }

    private fun auth(path: String, body: JsonObject) =
        post("http://${WalkRunner.HOST}:9099/identitytoolkit.googleapis.com/v1/projects/${WalkRunner.PROJECT}/$path", body, "auth $path")

    private fun post(url: String, body: JsonObject, what: String) {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Authorization", "Bearer owner")
        connection.setRequestProperty("Content-Type", "application/json")
        connection.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = connection.responseCode
        val said = if (code in 200..299) "" else connection.errorStream?.use { it.readBytes().decodeToString() }.orEmpty()
        connection.disconnect()
        check(code in 200..299) { "$what answered $code: ${said.take(500)}" }
    }

    private fun fields(data: JsonObject) = JsonObject(data.mapValues { value(it.value) })

    private fun value(v: JsonElement): JsonObject = when {
        v is JsonNull -> JsonObject(mapOf("nullValue" to JsonNull))
        v is JsonObject && v.containsKey("__seconds") ->
            JsonObject(mapOf("timestampValue" to JsonPrimitive(Instant.ofEpochSecond((v["__seconds"] as JsonPrimitive).longOrNull ?: 0).toString())))
        v is JsonObject -> JsonObject(mapOf("mapValue" to JsonObject(mapOf("fields" to fields(v)))))
        v is JsonArray -> JsonObject(mapOf("arrayValue" to JsonObject(mapOf("values" to JsonArray(v.map(::value))))))
        v is JsonPrimitive && v.isString -> JsonObject(mapOf("stringValue" to v))
        v is JsonPrimitive && (v.content == "true" || v.content == "false") -> JsonObject(mapOf("booleanValue" to v))
        v is JsonPrimitive && v.longOrNull != null -> JsonObject(mapOf("integerValue" to JsonPrimitive(v.content)))
        else -> JsonObject(mapOf("doubleValue" to v))
    }
}

private fun obj(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { (k, v) -> k to json(v) })

private fun json(v: Any?): JsonElement = when (v) {
    null -> JsonNull
    is JsonElement -> v
    is String -> JsonPrimitive(v)
    is Number -> JsonPrimitive(v)
    is Boolean -> JsonPrimitive(v)
    is List<*> -> JsonArray(v.map(::json))
    is Map<*, *> -> JsonObject(v.entries.associate { (k, x) -> k.toString() to json(x) })
    else -> error("not JSON: $v")
}
