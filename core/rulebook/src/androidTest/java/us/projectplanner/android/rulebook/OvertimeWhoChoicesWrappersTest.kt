package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The wrappers of OvertimeRules.kt that the earlier tests do not call, part 1: who may change or decide overtime, the
 * ✓ ✕ ⚙ choices and their looks, stale and foreign lines, the red ✕ and the cog, and who gets the two notices. Against
 * the real packed rulebook; every expected value is what node answered for the same input against
 * `canonical-business.js`. Bookings are shaped as `OvertimeBookingInputs` builds them, lines are what
 * `payeOvertimeLines` answered for those bookings, and inputs are built as `OvertimeWork`, `OvertimeChoices` and
 * `OvertimeActions` build them.
 */
@RunWith(AndroidJUnit4::class)
class OvertimeWhoChoicesWrappersTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    /** Boss manages Sam (PAYE); Sam has an older account on the same email; Kim (PAYE) reports to nobody; Ad is an admin. */
    private val roster = objsOf(
        """[{"id":"boss","email":"boss@x.test","role":"manager"},
           {"id":"sam","email":"sam@x.test","role":"operative","assignedManagerUserIds":["boss"],"employmentType":"paye"},
           {"id":"sam-old","email":"sam@x.test","role":"operative"},{"id":"kim","email":"kim@x.test","role":"operative","employmentType":"paye"},
           {"id":"ad","email":"ad@x.test","role":"admin"}]""",
    )
    private val boss get() = roster[0]
    private val sam get() = roster[1]
    private val samOld get() = roster[2]
    private val kim get() = roster[3]
    private val admin get() = roster[4]

    private fun edit(row: JsonObject, vararg pairs: Pair<String, Any?>) = JsonObject(row + pairs.associate { (k, v) ->
        k to when (v) {
            null -> JsonNull
            is String -> JsonPrimitive(v)
            is Boolean -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            is JsonObject -> v
            is JsonArray -> v
            else -> error("unsupported")
        }
    })

    private fun booking(id: String, day: String, start: String?, end: String, extra: String = "") = objOf(
        """{"id":"$id","collection":"bookings","personId":"sam","dayKey":"$day","timeSlot":"CUSTOM_HOURS",
            "workStartTime":${start?.let { "\"$it\"" } ?: "null"},"workEndTime":"$end","isBreakRemoved":false,"otMultiplierOverride":null,
            "status":"Confirmed","jobId":"j1","jobNumber":"J-100","jobName":"High St"$extra}""",
    )

    /** b1 runs past the day, b2 is all after it, b3 is an office manager booking after it, b4 sits inside the day. */
    private val b1 = booking("b1", "2026-12-08", "07:00", "18:00")
    private val b2 = booking("b2", "2026-12-09", "17:00", "19:00")
    private val b3 = edit(booking("b3", "2026-12-10", "17:00", "19:00"), "collection" to "managerSiteBookings", "status" to null, "jobId" to null, "jobNumber" to "", "jobName" to "")
    private val b4 = booking("b4", "2026-12-11", "08:00", "16:00")
    private val organization = objOf("{}")

    /** `payeOvertimeLines` for b1–b4 (node): b4 has no overtime, so three lines. */
    private val lines = objsOf(
        """[{"bookingId":"b1","collection":"bookings","dayKey":"2026-12-08","dayLabel":"Tue 8 Dec","jobId":"j1","jobNumber":"J-100","jobName":"High St",
             "title":"J-100 · High St","start":"07:00","end":"18:00","timeSlot":"CUSTOM_HOURS","fingerprint":"2026-12-08|CUSTOM HOURS|07:00|18:00|||confirmed",
             "state":"needsReview","stateLabel":"Needs review","figures":{"clockHours":2.5,"multiplier":1.5,"breakHours":0,"overtimeHours":3.75,
             "text":"2.5h × 1.5 = 3.75h","dayWindow":"07:30–16:00","organizationMultiplier":1.5,"customMultiplier":null},"requestId":null,
             "requestLine":null,"review":null,"decidedBy":null,"deciderName":null,"sentLine":null},
           {"bookingId":"b2","collection":"bookings","dayKey":"2026-12-09","dayLabel":"Wed 9 Dec","jobId":"j1","jobNumber":"J-100","jobName":"High St",
             "title":"J-100 · High St","start":"17:00","end":"19:00","timeSlot":"CUSTOM_HOURS","fingerprint":"2026-12-09|CUSTOM HOURS|17:00|19:00|||confirmed",
             "state":"needsReview","stateLabel":"Needs review","figures":{"clockHours":2,"multiplier":1.5,"breakHours":0,"overtimeHours":3,
             "text":"2h × 1.5 = 3h","dayWindow":"07:30–16:00","organizationMultiplier":1.5,"customMultiplier":null},"requestId":null,
             "requestLine":null,"review":null,"decidedBy":null,"deciderName":null,"sentLine":null},
           {"bookingId":"b3","collection":"managerSiteBookings","dayKey":"2026-12-10","dayLabel":"Thu 10 Dec","jobId":null,"jobNumber":"","jobName":"",
             "title":"Booking","start":"17:00","end":"19:00","timeSlot":"CUSTOM_HOURS","fingerprint":"2026-12-10|CUSTOM HOURS|17:00|19:00|||confirmed",
             "state":"needsReview","stateLabel":"Needs review","figures":{"clockHours":2,"multiplier":1.5,"breakHours":0,"overtimeHours":3,
             "text":"2h × 1.5 = 3h","dayWindow":"07:30–16:00","organizationMultiplier":1.5,"customMultiplier":null},"requestId":null,
             "requestLine":null,"review":null,"decidedBy":null,"deciderName":null,"sentLine":null}]""",
    )

    // MARK: - Who

    @Test fun theLastDayToChangeIsTheEndOfTheCurrentPayrun() = runTest {
        val paid = objOf("""{"invoicing":{"payePaydayHistory":[{"day":28,"effectiveFrom":"2026-10-01"}]}}""")
        assertEquals("2026-12-28", engine.overtimeEditableUntil(paid, "2026-12-12"))
        // No payday set: today.
        assertEquals("2026-12-12", engine.overtimeEditableUntil(organization, "2026-12-12"))
    }

    @Test fun ownOvertimeIsChangedDirectlyOrSentAsARequest() = runTest {
        fun viewer(level: String, uid: String) = objOf(
            """{"role":{"isSuperAdmin":false,"isAdmin":${level == "admin"},"isManager":${level == "manager"},"isOperativeMode":${level == "operative"}},
                "uid":"$uid","ids":["$uid"],"email":null}""",
        )
        val ref = objOf("""{"collection":"bookings","dayKey":"2026-12-08","projectId":"j1"}""")
        val job = objOf("""{"id":"j1","managerIds":["boss"]}""")
        fun input(vararg changes: Pair<String, Any?>) = edit(
            JsonObject(
                mapOf(
                    "viewer" to viewer("operative", "sam"), "isPaye" to JsonPrimitive(true), "booking" to ref, "job" to job,
                    "managers" to JsonArray(emptyList()), "todayKey" to JsonPrimitive("2026-12-12"), "editableUntilKey" to JsonPrimitive("2026-12-28"),
                    "person" to sam, "roster" to JsonArray(roster),
                ),
            ),
            *changes,
        )
        // Sam has an active line manager: his own changes are requests.
        assertEquals("request", engine.canEditOwnBookingOvertime(input()))
        assertEquals("none", engine.canEditOwnBookingOvertime(input("booking" to edit(ref, "dayKey" to "2026-12-29"))))
        assertEquals("none", engine.canEditOwnBookingOvertime(input("isPaye" to false)))
        assertEquals("none", engine.canEditOwnBookingOvertime(input("viewer" to null)))
        // No editable-until day: today is the limit.
        assertEquals("none", engine.canEditOwnBookingOvertime(input("editableUntilKey" to null, "booking" to edit(ref, "dayKey" to "2026-12-13"))))
        // Kim has no line manager: an admin, or the job's manager, changes directly; another job's manager asks.
        assertEquals("direct", engine.canEditOwnBookingOvertime(input("viewer" to viewer("admin", "ad"), "person" to kim)))
        assertEquals("request", engine.canEditOwnBookingOvertime(input("viewer" to viewer("admin", "ad"))))
        assertEquals("direct", engine.canEditOwnBookingOvertime(input("viewer" to viewer("manager", "boss"), "person" to kim)))
        assertEquals(
            "request",
            engine.canEditOwnBookingOvertime(input("viewer" to viewer("manager", "boss"), "person" to kim, "job" to objOf("""{"id":"j2","managerIds":["lee"]}"""))),
        )
        // Without a person: by role alone.
        assertEquals("request", engine.canEditOwnBookingOvertime(JsonObject(input() - "person")))
        assertEquals("direct", engine.canEditOwnBookingOvertime(JsonObject(input("viewer" to viewer("admin", "ad")) - "person")))
    }

    @Test fun aLineManagerCountsOnlyWhenActiveAndAboveOperative() = runTest {
        assertEquals(true, engine.hasActiveLineManager(sam, roster))
        assertEquals(false, engine.hasActiveLineManager(kim, roster))
        assertEquals(false, engine.hasActiveLineManager(sam, roster.map { if (it == boss) edit(it, "isActive" to false) else it }))
        assertEquals(false, engine.hasActiveLineManager(edit(sam, "hasNoLineManager" to true), roster))
        assertEquals(false, engine.hasActiveLineManager(edit(sam, "assignedManagerUserIds" to arrOf("""["kim"]""")), roster))
    }

    @Test fun theLineManagerOrAnAdminDecidesNeverThePersonThemselves() = runTest {
        assertEquals(true, engine.canDecideOvertimeRequest(boss, sam, roster))
        assertEquals(true, engine.canDecideOvertimeRequest(admin, sam, roster))
        assertEquals(false, engine.canDecideOvertimeRequest(kim, sam, roster))
        assertEquals(false, engine.canDecideOvertimeRequest(sam, sam, roster))
        // The same person's other account (same email) is still them.
        assertEquals(false, engine.canDecideOvertimeRequest(samOld, sam, roster))
        assertEquals(false, engine.canDecideOvertimeRequest(edit(boss, "isActive" to false), sam, roster))
        assertEquals(false, engine.canDecideOvertimeRequest(admin, admin, roster))
    }

    // MARK: - Choices

    @Test fun eachLinesChoiceIsWhatWasMarkedElseItsBaseline() = runTest {
        val choices = objOf(
            """{"b1":{"mark":"tick","edit":null},"B2":{"mark":"cross","edit":null},"b3":{"mark":"tick","edit":{"start":"17:00","end":"18:00","multiplier":2}}}""",
        )
        val extra = objsOf(
            """[{"bookingId":"x1","state":"deleted"},{"bookingId":"x2","state":"cancelled"},{"bookingId":"b1","state":"confirmed"},
               {"bookingId":"b2","state":"returnedDeclined"},
               {"bookingId":"b1","state":"waiting","requestLine":{"bookingId":"b1","action":"edit","proposedStart":"07:00","proposedEnd":"17:00",
                 "proposedMultiplier":2,"cancel":false}}]""",
        )
        assertEquals(
            arrOf(
                """[{"mark":"tick","edit":null},{"mark":"cross","edit":null},{"mark":"tick","edit":{"start":"17:00","end":"18:00","multiplier":2}},
                   null,null,{"mark":"tick","edit":null},{"mark":"cross","edit":null},{"mark":"tick","edit":{"start":"07:00","end":"17:00","multiplier":2}}]""",
            ).toList(),
            engine.overtimeLineChoices(lines + extra, choices),
        )
        assertEquals(
            List(3) { objOf("""{"mark":"none","edit":null}""") },
            engine.overtimeLineChoices(lines, objOf("{}")),
        )
        assertEquals(emptyList<Any>(), engine.overtimeLineChoices(emptyList(), choices))
    }

    @Test fun aWaitingLineStartsFromWhatWasSent() = runTest {
        fun sent(action: String, start: String = "null", end: String = "null", multiplier: String = "null", cancel: Boolean = false) = objOf(
            """{"state":"waiting","requestLine":{"bookingId":"b1","action":"$action","proposedStart":$start,"proposedEnd":$end,
                "proposedMultiplier":$multiplier,"cancel":$cancel}}""",
        )
        val inputs = listOf(
            sent("keep"), sent("strike"), sent("strike", cancel = true),
            sent("edit", "\"07:00\"", "\"17:00\"", "2"), sent("edit", "\"07:00\"", "\"17:00\""),
            objOf("""{"state":"returnedChanged"}"""), objOf("""{"state":"returnedDeclined"}"""), objOf("""{"state":"deleted"}"""),
            objOf("""{"state":"needsReview"}"""),
        )
        assertEquals(
            arrOf(
                """[{"mark":"tick","edit":null},{"mark":"cross","edit":null},{"mark":"cross","edit":null},
                   {"mark":"tick","edit":{"start":"07:00","end":"17:00","multiplier":2}},{"mark":"tick","edit":{"start":"07:00","end":"17:00","multiplier":null}},
                   {"mark":"tick","edit":null},{"mark":"cross","edit":null},null,{"mark":"none","edit":null}]""",
            ).toList(),
            engine.overtimeLineBaselineChoices(inputs),
        )
    }

    @Test fun eachChoiceLooksAsTheRulebookDrawsIt() = runTest {
        fun look(choice: String, booking: JsonObject, role: String) = JsonObject(
            mapOf(
                "booking" to booking, "organization" to organization, "timeZone" to JsonPrimitive(zone),
                "choice" to jsonOf(choice), "role" to JsonPrimitive(role),
            ),
        )
        val inputs = listOf(
            look("""{"mark":"tick","edit":null}""", b1, "person"),
            // A ✕ on a booking all after the day removes it; on b1 it trims it to the day.
            look("""{"mark":"cross","edit":null}""", b2, "person"),
            look("""{"mark":"cross","edit":null}""", b1, "person"),
            look("""{"mark":"tick","edit":{"start":"17:00","end":"18:00","multiplier":2}}""", b3, "decider"),
            look("null", b1, "person"),
            look("""{"mark":"cross","edit":null}""", b1, "decider"),
            look("""{"mark":"none","edit":{"start":"07:00","end":"17:00","multiplier":null}}""", b1, "person"),
        )
        assertEquals(
            objsOf(
                """[{"tick":"filled","cross":"grey","cog":"grey","figureStruck":false,"oldFigure":"2.5h × 1.5 = 3.75h","newFigure":null,"label":"Confirmed","complete":true},
                   {"tick":"grey","cross":"filled","cog":"grey","figureStruck":true,"oldFigure":"2h × 1.5 = 3h","newFigure":"Booking removed","label":"Not worked","complete":true},
                   {"tick":"grey","cross":"filled","cog":"grey","figureStruck":true,"oldFigure":"2.5h × 1.5 = 3.75h","newFigure":"No overtime","label":"Not worked","complete":true},
                   {"tick":"filled","cross":"grey","cog":"filled","figureStruck":true,"oldFigure":"2h × 1.5 = 3h","newFigure":"1h × 2 = 2h","label":"Changed","complete":true},
                   {"tick":"idle","cross":"idle","cog":"idle","figureStruck":false,"oldFigure":"2.5h × 1.5 = 3.75h","newFigure":null,"label":"","complete":false},
                   {"tick":"grey","cross":"filled","cog":"grey","figureStruck":true,"oldFigure":"2.5h × 1.5 = 3.75h","newFigure":null,"label":"Declined","complete":true},
                   {"tick":"idle","cross":"idle","cog":"filled","figureStruck":true,"oldFigure":"2.5h × 1.5 = 3.75h","newFigure":"1.5h × 1.5 = 2.25h",
                     "label":"Changed — tick or cross it","complete":false}]""",
            ),
            engine.overtimeChoiceViews(inputs),
        )
        assertEquals(emptyList<JsonObject>(), engine.overtimeChoiceViews(emptyList()))
    }

    @Test fun aLineIsStaleWhenItsBookingChangedOrIsGone() = runTest {
        val sent = "2026-12-08|CUSTOM HOURS|07:00|18:00|||confirmed"
        assertEquals(
            listOf(false, true, true, true),
            engine.overtimeLinesStale(
                listOf(
                    sent to b1,
                    "2026-12-08|CUSTOM HOURS|07:00|17:00|||confirmed" to b1,
                    sent to null,
                    sent to edit(b1, "workEndTime" to "19:00"),
                ),
            ),
        )
    }

    @Test fun aBookingIsTheirsByAnyOfTheirIds() = runTest {
        assertEquals(
            listOf(true, false, true),
            engine.overtimeBookingsAreTheirs(listOf(b1, edit(b1, "personId" to "kim"), edit(b1, "personId" to "SAM-OLD")), listOf("sam", "sam-old")),
        )
    }

    // MARK: - The red ✕ and the cog

    @Test fun theRedCrossTrimsRemovesRefusesOrDoesNothing() = runTest {
        suspend fun strike(booking: JsonObject) = engine.overtimeStrikeOutcome(
            JsonObject(mapOf("booking" to booking, "organization" to organization, "timeZone" to JsonPrimitive(zone))),
        )
        assertEquals(objOf("""{"kind":"trim","start":"07:30","end":"16:00"}"""), strike(b1))
        assertEquals(
            objOf(
                """{"kind":"delete","warning":{"title":"Remove this booking?","body":"This will remove this booking entirely. Your organisation pays a set multiplier for this day. If you still worked this day, use the cog to set the hours you worked and agreed.",
                    "back":"Go back","confirm":"Remove booking","footnote":"This cannot be undone. A manager can book it again.",
                    "summary":"Wed 9 Dec · J-100 High St · 17:00–19:00"}}""",
            ),
            strike(b2),
        )
        assertEquals(
            objOf("""{"kind":"notAllowed","message":"All of this booking is outside the working day. Change its hours with the cog, or ask a scheduler to remove it."}"""),
            strike(b3),
        )
        assertEquals(objOf("""{"kind":"none"}"""), strike(b4))
        assertEquals(objOf("""{"kind":"none"}"""), strike(booking("b5", "2026-12-08", null, "18:00")))
    }

    @Test fun theCogPreviewsTheNewFigure() = runTest {
        suspend fun cog(booking: JsonObject, start: String, end: String, multiplier: Double?) = engine.overtimeCogPreview(
            JsonObject(
                mapOf(
                    "booking" to booking, "organization" to organization, "timeZone" to JsonPrimitive(zone),
                    "start" to JsonPrimitive(start), "end" to JsonPrimitive(end), "multiplier" to (multiplier?.let(::JsonPrimitive) ?: JsonNull),
                ),
            ),
        )
        val before = """{"clockHours":2.5,"multiplier":1.5,"breakHours":0,"overtimeHours":3.75,"text":"2.5h × 1.5 = 3.75h","dayWindow":"07:30–16:00",
            "organizationMultiplier":1.5,"customMultiplier":null}"""
        assertEquals(
            objOf(
                """{"before":$before,"after":{"clockHours":1.5,"multiplier":2,"breakHours":0,"overtimeHours":3,"text":"1.5h × 2 = 3h","dayWindow":"07:30–16:00",
                    "organizationMultiplier":1.5,"customMultiplier":2},"beforeText":"2.5h × 1.5 = 3.75h","afterText":"1.5h × 2 = 3h","changed":true,"error":null}""",
            ),
            cog(b1, "07:00", "17:00", 2.0),
        )
        assertEquals(
            objOf("""{"before":$before,"after":$before,"beforeText":"2.5h × 1.5 = 3.75h","afterText":"2.5h × 1.5 = 3.75h","changed":false,"error":null}"""),
            cog(b1, "07:00", "18:00", null),
        )
        assertEquals(
            objOf(
                """{"before":$before,"after":$before,"beforeText":"2.5h × 1.5 = 3.75h","afterText":"2.5h × 1.5 = 3.75h","changed":false,
                    "error":"Enter a start and finish time (e.g. 07:30)."}""",
            ),
            cog(b1, "09:00", "09:00", null),
        )
        assertEquals(
            objOf(
                """{"before":$before,"after":$before,"beforeText":"2.5h × 1.5 = 3.75h","afterText":"2.5h × 1.5 = 3.75h","changed":false,
                    "error":"Choose an overtime rate from 1 to 3 in steps of 0.25."}""",
            ),
            cog(b1, "07:00", "17:00", 7.0),
        )
        assertEquals(
            objOf("""{"before":null,"after":null,"beforeText":"No overtime","afterText":"No overtime","changed":true,"error":null}"""),
            cog(b4, "08:00", "15:00", null),
        )
    }

    // MARK: - Notices (§13)

    @Test fun theNoticesGoToTheLineManagerAndAdminsAndBackToTheRequester() = runTest {
        assertEquals(listOf("boss", "ad"), engine.overtimeRequestRecipients(sam, roster))
        assertEquals(listOf("ad"), engine.overtimeRequestRecipients(kim, roster))
        // Never the requester themselves.
        assertEquals(emptyList<String>(), engine.overtimeRequestRecipients(admin, roster))
        assertEquals(emptyList<String>(), engine.overtimeRequestRecipients(objOf("{}"), roster))

        assertEquals(listOf("sam"), engine.overtimeReturnedRecipients("sam", boss, roster))
        assertEquals(emptyList<String>(), engine.overtimeReturnedRecipients("sam", sam, roster))
        assertEquals(emptyList<String>(), engine.overtimeReturnedRecipients("sam", samOld, roster))
        assertEquals(emptyList<String>(), engine.overtimeReturnedRecipients("", boss, roster))

        assertEquals(true, engine.overtimeDeciderIsLineManager(boss, sam, roster))
        assertEquals(false, engine.overtimeDeciderIsLineManager(admin, sam, roster))
        assertEquals(false, engine.overtimeDeciderIsLineManager(boss, kim, roster))
        assertEquals(false, engine.overtimeDeciderIsLineManager(objOf("{}"), sam, roster))
    }
}
