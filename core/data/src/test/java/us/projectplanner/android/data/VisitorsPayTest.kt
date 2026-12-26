package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.parseUsers

/**
 * Whether somebody visiting this company is PAYE, from their stored document to what each page gives the rulebook (owner,
 * 26 Dec 2026: only this company says so). Vi's own company, org-2, has her as PAYE on 999 a day. The rulebook's answers
 * are canned in their real shapes; `WeeklyReportRulesTest` asks the real `organizationPayPerson`, `PayrunSnapshotDataTest`
 * the real Snapshot. A timesheet's own figures are in [OperativeSheetReadsTest].
 */
class VisitorsPayTest {
    private val stored = figuresObj("email" to "vi@x.test", "organizationId" to "org-2", "role" to "admin", "payBasis" to "day", "dayRate" to 999, "employmentType" to "paye")
    private val paidHere = figuresObj("subjectId" to "vi", "fields" to figuresObj("employmentType" to "paye", "payBasis" to "day", "dayRate" to 150))

    private val rules: Map<String, (JsonArray) -> JsonElement> = rosterAnswers.toMap() + mapOf<String, (JsonArray) -> JsonElement>(
        // The reader: somebody with no type stored is self-employed.
        "parseUserDocument" to { a ->
            JsonObject(mapOf("employmentType" to JsonPrimitive("self_employed"), "employmentTypeTransitionFrom" to JsonNull, "employmentTypeEffectiveAtMs" to JsonNull) + a[1].jsonObject + ("id" to a[0]))
        },
        "rosterPeople" to { a -> figuresObj("people" to a[0].jsonArray.toList(), "userIdAliases" to JsonObject(emptyMap())) },
        "isOrganizationSuperAdmin" to { JsonPrimitive(false) },
        "overlayPayProfile" to { a -> JsonObject(a[0].jsonObject + (a[1] as? JsonObject)?.getValue("fields")?.jsonObject.orEmpty()) },
        // Edit booking's note.
        "parseBookingDocument" to { a -> figuresObj("ok" to true, "booking" to JsonObject(a[1].jsonObject + ("id" to a[0]))) },
        "resolveBookingPerson" to { a -> figuresObj("accountId" to a[0]) },
        "canViewPersonPay" to { JsonPrimitive(true) },
        "securitySwitchOn" to { a -> (a[0] as? JsonObject)?.get("privatePay") ?: JsonPrimitive(false) },
        "payProfilePath" to { a -> JsonPrimitive("organizations/${a[0].jsonPrimitive.content}/payProfiles/${a[1].jsonPrimitive.content}") },
        "parsePayProfileDocument" to { a -> figuresObj("subjectId" to a[0], "fields" to a[1]) },
        "bookingPersonIsPayeOnDay" to { a ->
            val asked = a[0].jsonObject
            val id = asked.getValue("booking").jsonObject["operativeId"]
            JsonPrimitive(asked.getValue("users").jsonArray.single { it.jsonObject["id"] == id }.jsonObject["employmentType"] == JsonPrimitive("paye"))
        },
    )
    private val engine = CannedEngine(rules)

    /** Vi as every page has her: [OrganizationData.users], [AnchoredPeople] and [SessionNoticeRosters] all read her this way. */
    private suspend fun vi(): JsonObject = engine.parseUsers(listOf(engine.personHere("org-1", StoredDocument("vi", stored), "operative", "ada")!!.document), null, "Europe/London")!!.single()

    /** The Payrun Snapshot and User timesheets read their people here ([PayrunSnapshotBuilder.people], then `withPay`). */
    @Test fun thePayrunSnapshotAndUserTimesheetsHaveThisCompanysType() = runTest {
        val builder = PayrunSnapshotBuilder(engine, "Europe/London")
        suspend fun read(profiles: Map<String, JsonObject>?) = builder.withPay(builder.people(listOf(vi()), profiles, "org-1", "ada", null)!!, profiles)!!.single()
            .let { it["employmentType"] to it["dayRate"] }
        assertEquals("private pay off", JsonPrimitive("self_employed") to null, read(null))
        assertEquals("no pay profile here", JsonPrimitive("self_employed") to null, read(emptyMap()))
        assertEquals("a pay profile here", JsonPrimitive("paye") to JsonPrimitive(150), read(mapOf("vi" to paidHere)))
    }

    @Test fun editBookingsNoteIsAboutThisCompanysType() = runTest {
        val documents = mutableMapOf<String, DocumentRead>()
        val reader = object : DocumentReader {
            override suspend fun serverThenCache(path: String) = documents[path] ?: DocumentRead.Missing
            override suspend fun serverOnly(path: String) = serverThenCache(path)
        }
        val booking = EditableBooking("bookings", "b1", figuresObj("operativeId" to "vi"))
        suspend fun paye() = BookingPersonPay(engine, reader).isPaye("org-1", figuresObj("id" to "ada"), booking, "2026-11-17", listOf(vi()), emptyList(), "Europe/London")
        assertEquals("private pay off", false, paye())
        documents["platformConfig/app"] = DocumentRead.Found(mapOf("privatePay" to true), fromCache = false)
        assertEquals("no pay profile here", false, paye())
        documents["organizations/org-1/payProfiles/vi"] = DocumentRead.Found(mapOf("employmentType" to "paye"), fromCache = false)
        assertEquals("a pay profile here", true, paye())
    }
}
