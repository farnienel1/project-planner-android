package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The booking delete, tombstone and Replace wrappers (BookingOfflineRules.kt), the "Not synced" wrappers
 * (OfflineSyncResultRules.kt) and the notification create wrappers (NotificationCreateRules.kt) answer from the real
 * packed rulebook (RULEBOOK §2, §13). Every expected value was checked with node against canonical-business.js.
 */
@RunWith(AndroidJUnit4::class)
class BookingOfflineRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    /** 24 Nov 2026 00:00 UTC (London is on GMT), a labour booking as rulebook JSON with its collection. */
    private val booking = JsonObject(mapOf(
        "collection" to JsonPrimitive("bookings"),
        "operativeId" to JsonPrimitive("OP-1"),
        "projectId" to JsonPrimitive("Job-1"),
        "date" to JsonObject(mapOf("seconds" to JsonPrimitive(1795478400L), "nanoseconds" to JsonPrimitive(0))),
        "timeSlot" to JsonPrimitive("FULL DAY"),
        "status" to JsonPrimitive("Confirmed"),
    ))
    private val fingerprint = "bookings|op-1|job-1|||2026-11-24|FULL DAY|||||Confirmed|"

    @Test fun theFingerprintIsTakenInTheOrganisationsZone() = runTest {
        assertEquals(fingerprint, engine.bookingDeleteFingerprint(booking, zone))
    }

    @Test fun tombstonePathAndFields() = runTest {
        assertEquals("organizations/o1/deletedBookings/b1", engine.bookingTombstonePath("o1", "b1")?.value)
        assertNull(engine.bookingTombstonePath("o1", "")!!.value)
        assertEquals(
            JsonObject(mapOf(
                "bookingId" to JsonPrimitive("b1"),
                "collection" to JsonPrimitive("bookings"),
                "deletedBy" to JsonPrimitive("u1"),
                "deletedFrom" to JsonPrimitive("android"),
            )),
            engine.bookingTombstoneWriteFields("b1", "bookings", "u1")?.value,
        )
    }

    // MARK: `offlinePendingBookingOverlay` (1.170.0, P152 / P689): the cases of web `offlinePendingBookings.samples.ts`.

    private fun rows(text: String) = Json.parseToJsonElement(text).jsonArray.map { it.jsonObject }

    private val server = rows("""[{"id":"B1","operativeId":"SAM","day":"2026-12-28"},{"id":"b2","operativeId":"KIM","day":"2026-12-28"},{"id":"B3","operativeId":"LEE","day":"2026-12-29"}]""")

    private fun item(rest: String, organizationId: String = "ORG-A", userId: String = "U-JO", collection: String = "bookings") =
        rows("""[{"organizationId":"$organizationId","userId":"$userId","collection":"$collection",$rest}]""").single()

    private val create = item(""""operation":"save","bookingId":"N1","booking":{"operativeId":"SAM","day":"2026-12-30"}""")
    private val edit = item(""""operation":"save","bookingId":"B2","booking":{"operativeId":"KIM","day":"2026-12-31"}""")
    private val delete = item(""""operation":"delete","bookingId":"b3"""")
    private val replace = item(
        """"operation":"replace","bookingId":"N2","booking":{"operativeId":"SAM","day":"2026-12-28"},"replaced":[{"collection":"bookings","bookingId":"B1"},{"collection":"managerSiteBookings","bookingId":"M1"}]""",
    )

    private suspend fun overlaid(queue: List<JsonObject>, stored: List<JsonObject> = server, collection: String = "bookings", organizationId: String = "org-a", userId: String = "U-JO") =
        engine.offlinePendingBookingOverlay(stored, queue, collection, organizationId, userId)

    @Test fun nothingWaitingIsTheServersList() = runTest { assertEquals(server, overlaid(emptyList())) }

    @Test fun aWaitingBookingIsLaidOverTheServers() = runTest {
        assertEquals(server + rows("""[{"operativeId":"SAM","day":"2026-12-30","id":"N1"}]"""), overlaid(listOf(create)))
        // Already on the server: once.
        assertEquals(listOf("B1", "b2", "B3"), overlaid(listOf(item(""""operation":"save","bookingId":"b1","booking":{"operativeId":"SAM"}""")))!!.map { it.text("id") }.sortedBy { it!!.lowercase() })
    }

    @Test fun aWaitingEditTakesTheRowsPlaceUnderItsStoredId() = runTest {
        val rows = overlaid(listOf(edit))!!
        assertEquals(setOf("B1", "b2", "B3"), rows.map { it.text("id") }.toSet())
        assertEquals("2026-12-31", rows.single { it.text("id") == "b2" }.text("day"))
    }

    @Test fun whatAWaitingDeleteOrReplaceTakesOutIsGone() = runTest {
        assertEquals(listOf("B1", "b2"), overlaid(listOf(delete))!!.map { it.text("id") })
        assertEquals(listOf("b2", "B3", "N2"), overlaid(listOf(replace))!!.map { it.text("id") })
    }

    @Test fun aManagersOwnBookingsAreLaidOverToo() = runTest {
        val stored = rows("""[{"id":"M1","userId":"AL"},{"id":"M3","userId":"JO"}]""")
        val mine = item(""""operation":"save","bookingId":"M2","booking":{"userId":"AL"}""", collection = "managerSiteBookings")
        assertEquals(rows("""[{"id":"M3","userId":"JO"},{"userId":"AL","id":"M2"}]"""), overlaid(listOf(create, replace, mine), stored, "managerSiteBookings"))
    }

    @Test fun anotherAccountOrCompanyNeverCounts() = runTest {
        assertEquals(server, overlaid(listOf(create, delete), userId = "U-AL"))
        assertEquals(server, overlaid(listOf(create, delete), organizationId = "ORG-B"))
    }

    @Test fun deleteActionsAndRefusals() = runTest {
        assertEquals("booking.delete", engine.bookingDeleteOfflineAction("managerSiteBookings"))
        assertEquals("booking.delete_subcontractor", engine.bookingDeleteOfflineAction("subcontractorBookings"))
        assertEquals(OfflineRefusalDecision.ALREADY_GONE, engine.offlineDeleteRefusalDecision("not-found"))
        assertEquals(OfflineRefusalDecision.REFUSE_PERMISSION, engine.offlineDeleteRefusalDecision("permission-denied"))
        assertEquals(OfflineRefusalDecision.RETRY, engine.offlineDeleteRefusalDecision("unavailable"))
        assertEquals(OfflineRefusalDecision.RETRY, engine.offlineReplaceRefusalDecision(null))
        assertEquals(true, engine.bookingReplayRefusedIsFinal("not-found", isCreate = false))
        assertEquals(false, engine.bookingReplayRefusedIsFinal("not-found", isCreate = true))
        assertEquals(true, engine.bookingReplayRefusedIsFinal("permission-denied", isCreate = true))
        assertEquals(false, engine.bookingReplayRefusedIsFinal("unavailable", isCreate = false))
    }

    @Test fun eachDeleteDecision() = runTest {
        val queued = QueuedBookingDelete("b1", "bookings", fingerprint)
        suspend fun decide(live: JsonObject?, tombstoned: Boolean = false, mayDelete: Boolean? = null, q: QueuedBookingDelete = queued) =
            engine.offlineDeleteReplayDecision(q, live, tombstoned, mayDelete, zone)
        assertEquals(OfflineDeleteDecision.APPLY, decide(booking))
        assertEquals(OfflineDeleteDecision.ALREADY_GONE, decide(null))
        assertEquals(OfflineDeleteDecision.ALREADY_GONE, decide(booking, tombstoned = true))
        assertEquals(OfflineDeleteDecision.REFUSE_PERMISSION, decide(booking, mayDelete = false))
        val cancelled = JsonObject(booking + ("status" to JsonPrimitive("Cancelled")))
        assertEquals(OfflineDeleteDecision.REFUSE_CHANGED, decide(cancelled))
        assertEquals(OfflineDeleteDecision.DROP_LOCAL, decide(null, q = queued.copy(createdOffline = true)))
    }

    /** RULEBOOK §2, 1.203.3 (P971): the phone's own writes may still be on their way. The contract file has every case. */
    @Test fun whenALookIsFinal() = runTest {
        suspend fun final(decision: String, missing: Boolean, landed: Boolean = false) = engine.offlineLookIsFinal(decision, missing, landed)
        for (decision in listOf(OfflineDeleteDecision.ALREADY_GONE, OfflineReplaceDecision.CREATE_ONLY, OfflineReplaceDecision.APPLY)) {
            assertEquals(decision, false, final(decision, missing = true))
            assertEquals(decision, true, final(decision, missing = false))
            assertEquals(decision, true, final(decision, missing = true, landed = true))
        }
        assertEquals(false, final(OfflineDeleteDecision.REFUSE_CHANGED, missing = false))
        assertEquals(true, final(OfflineDeleteDecision.REFUSE_CHANGED, missing = false, landed = true))
        for (decision in listOf(OfflineDeleteDecision.DROP_LOCAL, OfflineDeleteDecision.REFUSE_PERMISSION, OfflineReplaceDecision.ALREADY_APPLIED)) {
            assertEquals(decision, true, final(decision, missing = true))
        }
    }

    @Test fun replaceWritesPlan() = runTest {
        val plan = engine.bookingReplaceWrites("o1", BookingRef("bookings", "new1"), listOf(BookingRef("bookings", "old1")), "u1")!!.value!!
        assertEquals("organizations/o1/bookings/new1", plan.bookingPath)
        val delete = plan.deletes.single()
        assertEquals("organizations/o1/bookings/old1", delete.path)
        assertEquals("organizations/o1/deletedBookings/old1", delete.tombstonePath)
        assertEquals(JsonPrimitive("android"), delete.tombstone["deletedFrom"])
        assertNull(engine.bookingReplaceWrites("o1", BookingRef("bookings", "new1"), emptyList(), "u1")!!.value)
    }

    @Test fun eachReplaceDecision() = runTest {
        val newRef = BookingRef("bookings", "new1")
        val queued = listOf(QueuedReplaceTarget("bookings", "old1", fingerprint))
        suspend fun decide(
            live: JsonObject?,
            tombstoned: Boolean = false,
            exists: Boolean = false,
            mayDelete: Boolean? = null,
            deleted: Boolean = false,
        ) = engine.offlineReplaceReplayDecision(
            newRef, queued, deleted, exists, false,
            listOf(ReplaceLiveTarget("bookings", "old1", live, tombstoned, mayDelete)), null, zone,
        )!!
        val apply = decide(booking)
        assertEquals(OfflineReplaceDecision.APPLY, apply.decision)
        assertEquals(listOf(BookingRef("bookings", "old1")), apply.deletes)
        assertNull(apply.message)
        assertEquals(OfflineReplaceDecision.CREATE_ONLY, decide(null, tombstoned = true).decision)
        val changed = decide(JsonObject(booking + ("timeSlot" to JsonPrimitive("AM"))))
        assertEquals(OfflineReplaceDecision.REFUSE_CHANGED, changed.decision)
        assertEquals("Changed on another device — not replaced", changed.message)
        assertEquals(OfflineReplaceDecision.REFUSE_CHANGED, changed.targets.single().outcome)
        val refused = decide(booking, mayDelete = false)
        assertEquals(OfflineReplaceDecision.REFUSE_PERMISSION, refused.decision)
        assertEquals(
            "Not replaced — you can no longer remove the existing booking, so both bookings are as they were",
            refused.message,
        )
        assertEquals(OfflineReplaceDecision.ALREADY_APPLIED, decide(null, tombstoned = true, exists = true).decision)
        assertEquals(OfflineReplaceDecision.DROP_LOCAL, decide(null, deleted = true).decision)
    }

    /** `onlineReplaceDecision` (1.168.0, P712): the cases of web `onlineReplace.test.ts` for a new booking. */
    @Test fun eachOnlineReplaceDecision() = runTest {
        val changed = JsonObject(booking + ("timeSlot" to JsonPrimitive("AM")))
        fun target(id: String = "old1", live: JsonObject? = booking, tombstoned: Boolean = false, shown: String? = fingerprint, mayDelete: Boolean? = null) =
            OnlineReplaceTarget("bookings", id, shown, live, tombstoned, mayDelete)
        suspend fun decide(vararg replaced: OnlineReplaceTarget, exists: Boolean = false, tombstoned: Boolean = false) =
            engine.onlineReplaceDecision(BookingRef("bookings", "new1"), exists, tombstoned, replaced.toList(), zone)!!
        suspend fun refused(decision: String, words: String, answer: OnlineReplaceResult) =
            assertEquals(OnlineReplaceResult(decision, emptyList(), engine.textConstant(words)!!), answer)

        // Every replaced booking is deleted, each once.
        assertEquals(
            OnlineReplaceResult(OnlineReplaceDecision.APPLY, listOf(BookingRef("bookings", "old1"), BookingRef("bookings", "old2")), null),
            decide(target(), target("OLD1"), target("old2")),
        )
        // One already removed or changed stops them all, and the first in order gives the words.
        val gone = OnlineReplaceDecision.REFUSE_ALREADY_GONE
        refused(gone, "BOOKING_REPLACE_ALREADY_GONE_MESSAGE", decide(target(live = null)))
        refused(gone, "BOOKING_REPLACE_ALREADY_GONE_MESSAGE", decide(target(tombstoned = true)))
        refused(gone, "BOOKING_REPLACE_ALREADY_GONE_MESSAGE", decide(target(), target("old2", live = null)))
        refused(OnlineReplaceDecision.REFUSE_CHANGED, "BOOKING_REPLACE_CHANGED_MESSAGE", decide(target(live = changed), target("old2", live = null)))
        // The answer was lost: this very booking is there (or was removed since) and the replaced ones are gone.
        val saved = OnlineReplaceResult(OnlineReplaceDecision.ALREADY_SAVED, emptyList(), null)
        assertEquals(saved, decide(target(live = null, tombstoned = true), exists = true))
        assertEquals(saved, decide(target(live = null, tombstoned = true), tombstoned = true))
        val unusable = OnlineReplaceDecision.REFUSE_UNUSABLE
        refused(unusable, "BOOKING_REPLACE_NOT_SAVED_MESSAGE", decide(target(), exists = true))
        refused(unusable, "BOOKING_REPLACE_NOT_SAVED_MESSAGE", decide())
        refused(unusable, "BOOKING_REPLACE_NOT_SAVED_MESSAGE", decide(target("NEW1")))
        for (shown in listOf(null, " ")) {
            refused(OnlineReplaceDecision.REFUSE_NOT_SHOWN, "BOOKING_REPLACE_NOT_SHOWN_MESSAGE", decide(target(shown = shown)))
        }
        refused(OnlineReplaceDecision.REFUSE_PERMISSION, "BOOKING_REPLACE_REFUSED_MESSAGE", decide(target(mayDelete = false)))
        refused(gone, "BOOKING_REPLACE_ALREADY_GONE_MESSAGE", decide(target(live = null, mayDelete = false)))
        assertEquals(
            with(OnlineReplaceDecision) {
                listOf(APPLY, ALREADY_SAVED, REFUSE_UNUSABLE, REFUSE_NOT_SHOWN, REFUSE_BOOKING_GONE, REFUSE_ALREADY_GONE, REFUSE_CHANGED, REFUSE_PERMISSION)
            },
            engine.constantStrings("ONLINE_REPLACE_DECISIONS"),
        )
    }

    /**
     * A queued create sent again (the first reply was lost) asks the same rule with nothing to replace: the booking or its
     * tombstone is there, so it was applied already; neither is, so it is made.
     */
    @Test fun aQueuedCreateSentAgainAsksTheReplaceRuleWithNothingToReplace() = runTest {
        suspend fun decide(exists: Boolean, tombstoned: Boolean) = engine.offlineReplaceReplayDecision(
            BookingRef("bookings", "new1"), emptyList(), false, exists, tombstoned, emptyList(), null, zone,
        )!!.decision
        assertEquals(OfflineReplaceDecision.CREATE_ONLY, decide(exists = false, tombstoned = false))
        assertEquals(OfflineReplaceDecision.ALREADY_APPLIED, decide(exists = true, tombstoned = false))
        assertEquals(OfflineReplaceDecision.ALREADY_APPLIED, decide(exists = false, tombstoned = true))
    }

    @Test fun replaceOrganisationRead() = runTest {
        assertEquals(OfflineOrganizationReadDecision.REFUSE_PERMISSION, engine.offlineReplaceOrganizationReadDecision("permission-denied", null))
        assertEquals(OfflineOrganizationReadDecision.WAIT, engine.offlineReplaceOrganizationReadDecision("unavailable", null))
    }

    @Test fun messages() = runTest {
        assertEquals("This booking was cancelled or deleted on another device.", engine.textConstant("BOOKING_REPLAY_REFUSED_MESSAGE"))
        assertEquals("Changed on another device — not deleted", engine.textConstant("OFFLINE_DELETE_CHANGED_MESSAGE"))
        assertEquals(
            "Not deleted — you can no longer delete this booking, so it is back on the schedule",
            engine.textConstant("OFFLINE_DELETE_REFUSED_MESSAGE"),
        )
    }

    // MARK: - Not synced

    @Test fun notSyncedRowsNewestFirstInTheOrganisationsZone() = runTest {
        val at = 1795511640000L  // 24 Nov 2026 09:14 UTC
        val changed = JsonObject(mapOf(
            "id" to JsonPrimitive("x1"),
            "kind" to JsonPrimitive("delete"),
            "reason" to JsonPrimitive("changed"),
            "atMs" to JsonPrimitive(at),
            "attempted" to JsonObject(mapOf(
                "dayKey" to JsonPrimitive("2026-11-24"),
                "place" to JsonPrimitive("J-1 · Station Road"),
                "timeSlot" to JsonPrimitive("FULL DAY"),
            )),
            "live" to JsonObject(mapOf("dayKey" to JsonPrimitive("2026-11-25"), "timeSlot" to JsonPrimitive("AM"))),
        ))
        val missing = JsonObject(mapOf(
            "id" to JsonPrimitive("x2"),
            "kind" to JsonPrimitive("edit"),
            "reason" to JsonPrimitive("missing"),
            "atMs" to JsonPrimitive(at + 60_000),
            "attempted" to JsonObject(mapOf(
                "dayKey" to JsonPrimitive("2026-11-24"),
                "startTime" to JsonPrimitive("07:00"),
                "endTime" to JsonPrimitive("16:00"),
            )),
        ))
        val gone = JsonObject(mapOf(
            "id" to JsonPrimitive("x4"),
            "kind" to JsonPrimitive("delete"),
            "reason" to JsonPrimitive("changed"),
            "atMs" to JsonPrimitive(at),
            "attempted" to JsonObject(mapOf("dayKey" to JsonPrimitive("2026-11-24"))),
            "live" to JsonNull,
        ))
        val rows = engine.offlineSyncResultRows(listOf(changed, missing, gone), zone, openOrganizationId = "o1")!!
        assertEquals(listOf("x2", "x1", "x4"), rows.map { it.id })
        assertEquals(
            OfflineSyncResultRow(
                "x2", "You tried to change Tue 24 Nov · 07:00–16:00", "Deleted on another device", "24 Nov, 09:15",
                "2026-11-24", "Open day", "Got it",
            ),
            rows[0],
        )
        assertEquals("You tried to delete Tue 24 Nov · J-1 · Station Road · Full day", rows[1].title)
        assertEquals("Now Wed 25 Nov, now AM", rows[1].detail)
        assertEquals("2026-11-25", rows[1].dayKey)
        assertEquals("Deleted on another device", rows[2].detail)
    }

    /** 1.198.0 (P953): a new booking the server refused, in its own company's words and zone. */
    @Test fun aRefusedNewBookingIsARowOfItsOwnCompany() = runTest {
        fun created(id: String, reason: String, organizationId: String, timeZone: String) = JsonObject(mapOf(
            "id" to JsonPrimitive(id), "kind" to JsonPrimitive(OfflineSyncResultKind.CREATE), "reason" to JsonPrimitive(reason),
            "organizationId" to JsonPrimitive(organizationId), "timeZone" to JsonPrimitive(timeZone), "atMs" to JsonPrimitive(1795511640000L),
            "attempted" to JsonObject(mapOf(
                "dayKey" to JsonPrimitive("2026-12-14"), "place" to JsonPrimitive("C1 Yard"),
                "startTime" to JsonPrimitive("08:00"), "endTime" to JsonPrimitive("16:30"),
            )),
        ))
        val results = listOf(
            created("c1", OfflineSyncResultReason.PERMISSION, "o1", zone),
            created("c2", OfflineSyncResultReason.LEFT_COMPANY, "o2", "Australia/Sydney"),
            created("c3", OfflineSyncResultReason.MISSING, "o1", zone),
        )
        val rows = engine.offlineSyncResultRows(results, zone, openOrganizationId = "o1")!!.associateBy { it.id }
        assertEquals(setOf("You tried to book Mon 14 Dec · C1 Yard · 08:00–16:30"), rows.values.map { it.title }.toSet())
        assertEquals("You no longer have permission", rows.getValue("c1").detail)
        assertEquals("You are no longer in that company", rows.getValue("c2").detail)
        assertEquals("Deleted on another device", rows.getValue("c3").detail)
        assertEquals("only the open company's day can be opened", listOf("2026-12-14", null, "2026-12-14"), listOf("c1", "c2", "c3").map { rows.getValue(it).dayKey })
        assertEquals("24 Nov, 09:14" to "24 Nov, 20:14", rows.getValue("c1").whenText to rows.getValue("c2").whenText)
        assertEquals("no company open", listOf(null, null, null), engine.offlineSyncResultRows(results, zone, openOrganizationId = null)!!.map { it.dayKey })
    }

    @Test fun whyANewBookingWasRefusedIsTheRulebooks() = runTest {
        assertEquals(OfflineSyncResultReason.LEFT_COMPANY, engine.offlineBookingRefusedReason(member = false, tombstoned = true))
        assertEquals(OfflineSyncResultReason.MISSING, engine.offlineBookingRefusedReason(member = true, tombstoned = true))
        assertEquals(OfflineSyncResultReason.PERMISSION, engine.offlineBookingRefusedReason(member = true, tombstoned = false))
        assertEquals("what could not be read", OfflineSyncResultReason.PERMISSION, engine.offlineBookingRefusedReason(member = null, tombstoned = null))
    }

    @Test fun notSyncedTextsAndNotification() = runTest {
        assertEquals(
            OfflineSyncResultTexts(
                "Not synced",
                "Some changes from this phone were not synced. Tap to see what happened.",
                "Everything on this phone has synced.",
            ),
            engine.offlineSyncResultTexts(),
        )
        assertEquals(
            OfflineSyncNotificationText("Some changes were not synced", "2 changes from this phone were not saved. Tap to see what happened."),
            engine.offlineSyncResultNotificationText(2),
        )
        assertEquals(
            "Tue 24 Nov · J-1 · Station Road · 07:00–16:00",
            engine.offlineSyncBookingText(JsonObject(mapOf(
                "dayKey" to JsonPrimitive("2026-11-24"),
                "place" to JsonPrimitive("J-1 · Station Road"),
                "startTime" to JsonPrimitive("07:00"),
                "endTime" to JsonPrimitive("16:00"),
            ))),
        )
    }

    // MARK: - Notification create (no call site yet: P55)

    @Test fun notificationCreateFields() = runTest {
        val input = JsonObject(mapOf(
            "organizationId" to JsonPrimitive("o1"),
            "type" to JsonPrimitive("holiday_request_submitted"),
            "title" to JsonPrimitive("T"),
            "message" to JsonPrimitive("M"),
            "userId" to JsonPrimitive("u2"),
            "relatedId" to JsonPrimitive("h1"),
            "serverTimestamp" to JsonPrimitive("@@SERVER"),
        ))
        val set = engine.notificationCreateFields(input, null)!!.value!!
        assertEquals(JsonPrimitive("u2"), set["userId"])
        assertEquals(JsonPrimitive(false), set["isRead"])
        assertEquals(JsonPrimitive("h1"), set["relatedId"])
        // Already stored: nothing is written again.
        assertNull(engine.notificationCreateFields(input, JsonObject(mapOf("isRead" to JsonPrimitive(true))))!!.value)
        val noUser = JsonObject(input - "userId")
        assertNull(engine.notificationCreateFields(noUser, null)!!.value)
    }

    @Test fun notificationRelatedId() = runTest {
        val input = JsonObject(mapOf("holidayBookingId" to JsonPrimitive("h1")))
        assertEquals("h1", engine.notificationRelatedId("holiday_request_submitted", input)?.value)
        assertNull(engine.notificationRelatedId("timesheet_signed_by_manager", input)!!.value)
        assertNull(engine.notificationRelatedId("not_a_type", input)!!.value)
    }
}
