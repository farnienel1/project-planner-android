package us.projectplanner.android.data.write

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import us.projectplanner.android.rulebook.CreateDocument
import us.projectplanner.android.rulebook.CreateDocumentBuilder

/*
 * Create builder answers for the writer's JVM tests. Each one is the `expected` answer of a `ruleCalls` entry of
 * core/rulebook/src/androidTest/assets/CrossPlatformContract.json (rulebook 1.123.0; the manager schedule answer 1.124.0), copied byte for byte. Web
 * generates those answers with node from lib/canonical and its test "the packed script reproduces every direct rule
 * call" runs each one through the packed canonical-business.js, so they are the 1.123.0 pack's real answers; on the
 * emulator `RuleCallsContractTest` runs the same entries through the app's own engine.
 */

/** `bookingCreateDocument`, "custom hours on a project, with a group". */
internal const val BOOKING_CREATE_ANSWER =
    """{"ok":true,"documentId":"A1B2C3D4-0000-4000-8000-000000000001","set":{"id":"A1B2C3D4-0000-4000-8000-000000000001","operativeId":"U-1","projectId":"job-1","date":1797206400000,"timeSlot":"CUSTOM_HOURS","bookedBy":"Sam Lee","notes":"","status":"Confirmed","isBreakRemoved":false,"createdAt":1765700000000,"workStartTime":"07:00","workEndTime":"16:00","bookingGroupId":"G-1","jobCollection":"projects"},"timestampFields":["date","createdAt"],"serverTimeFields":["updatedAt"],"withWriteMetadata":true}"""

/** `subcontractorBookingCreateDocument`, "full day, no contacts". */
internal const val SUBCONTRACTOR_CREATE_ANSWER =
    """{"ok":true,"documentId":"S-1","set":{"id":"S-1","subcontractorId":"firm-1","projectId":"job-1","date":1765670400000,"timeSlot":"FULL DAY","isBreakRemoved":false,"bookedBy":"Sam Lee","status":"Confirmed","bookedContactIds":[],"bookedOperativeNames":[],"createdAt":1765700000000},"timestampFields":["date","createdAt"],"serverTimeFields":["updatedAt"],"withWriteMetadata":true}"""

/** `holidayRequestCreateDocument`, "pending request, three days". */
internal const val LEAVE_PENDING_CREATE_ANSWER =
    """{"ok":true,"documentId":"H-1","set":{"id":"H-1","organizationId":"org-1","userId":"U-1","operativeId":null,"startDate":1797811200000,"endDate":1797984000000,"status":"pending","timeSlot":"FULL DAY","approvedByUserId":null,"cancellationRequestedAt":null,"cancellationRequestedByUserId":null,"decisionNote":null,"approvedAt":null},"timestampFields":["startDate","endDate"],"serverTimeFields":["createdAt","updatedAt"],"withWriteMetadata":true}"""

/** `holidayRequestCreateDocument`, "approved self-booking, BST day". */
internal const val LEAVE_APPROVED_CREATE_ANSWER =
    """{"ok":true,"documentId":"H-2","set":{"id":"H-2","organizationId":"org-1","userId":"U-1","operativeId":null,"startDate":1783292400000,"endDate":1783292400000,"status":"approved","timeSlot":"AM","approvedByUserId":"U-1","cancellationRequestedAt":null,"cancellationRequestedByUserId":null,"decisionNote":null},"timestampFields":["startDate","endDate"],"serverTimeFields":["createdAt","updatedAt","approvedAt"],"withWriteMetadata":true}"""

/** `managerSiteBookingCreateDocument`, "project full day with a rate" (rulebook 1.124.0, web P52). */
internal const val MANAGER_SITE_CREATE_ANSWER =
    """{"ok":true,"documentId":"M-1","set":{"id":"M-1","organizationId":"org","userId":"u1","date":1765670400000,"createdAt":1765600000000,"timeSlot":"FULL_DAY","locationType":"project","isBreakRemoved":false,"locationId":"job-1","otMultiplierOverride":2,"jobCollection":"projects"},"timestampFields":["date","createdAt"],"serverTimeFields":["updatedAt"],"withWriteMetadata":true}"""

/** `notificationCreateDocument`, "booking notice, stored row cannot be read" (rulebook 1.125.0, Android P190). */
internal const val NOTIFICATION_CREATE_ANSWER =
    """{"ok":true,"documentId":"N-1","set":{"organizationId":"ORG","type":"booking_created","title":"T","message":"M","userId":"U-1","relatedId":"job-1","requiresPermission":null,"deepLinkUserId":null,"isRead":false,"actorUserId":"M-1","dayKey":"2026-12-14","catalogue":"projects"},"timestampFields":[],"serverTimeFields":["createdAt"],"withWriteMetadata":false}"""

/** The builder each answer above came from. */
private val BUILDERS = mapOf(
    BOOKING_CREATE_ANSWER to CreateDocumentBuilder.BOOKING,
    SUBCONTRACTOR_CREATE_ANSWER to CreateDocumentBuilder.SUBCONTRACTOR_BOOKING,
    LEAVE_PENDING_CREATE_ANSWER to CreateDocumentBuilder.HOLIDAY_REQUEST,
    LEAVE_APPROVED_CREATE_ANSWER to CreateDocumentBuilder.HOLIDAY_REQUEST,
    MANAGER_SITE_CREATE_ANSWER to CreateDocumentBuilder.MANAGER_SITE_BOOKING,
    NOTIFICATION_CREATE_ANSWER to CreateDocumentBuilder.NOTIFICATION,
)

/** One of the answers above as the rulebook module reads it (`CreateDocumentAnswer.Ok`), with the builder that made it. */
internal fun createDocumentOf(answer: String): CreateDocument {
    val o = Json.parseToJsonElement(answer).jsonObject
    check(o.getValue("ok").jsonPrimitive.boolean)
    return CreateDocument(
        builder = BUILDERS.getValue(answer),
        documentId = o.getValue("documentId").jsonPrimitive.content,
        set = o.getValue("set").jsonObject,
        timestampFields = o.getValue("timestampFields").jsonArray.map { it.jsonPrimitive.content },
        serverTimeFields = o.getValue("serverTimeFields").jsonArray.map { it.jsonPrimitive.content },
        withWriteMetadata = o.getValue("withWriteMetadata").jsonPrimitive.boolean,
    )
}

/** [doc] with its `set` changed by [change]. */
internal fun CreateDocument.withSet(change: MutableMap<String, kotlinx.serialization.json.JsonElement>.() -> Unit): CreateDocument =
    copy(set = JsonObject(set.toMutableMap().apply(change)))
