package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The schedule, clash and warning wrappers of ScheduleRules.kt that `ScheduleRulesTest` does not call, against the real
 * packed rulebook. Every expected value is what node answered for the same input against `canonical-business.js`.
 * Inputs are shaped as `ScheduleSources`, `MyScheduleData`, `WarningsData`, `JobScheduleData` and `WeeklyReportData`
 * build them; `people` is the `BookingPersonInput` shape (`accounts`, `operatives`, `managers`).
 */
@RunWith(AndroidJUnit4::class)
class ScheduleWarningWrappersTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    /** Sam's account u1 (formerly old1) and catalogue row op7 share an email; op9 is catalogue only; manager g1 is Lee's (boss). */
    private val people = objOf(
        """{"accounts":[{"id":"u1","email":"sam@x.test","formerIds":["old1"],"aliasIds":[]},{"id":"boss","email":"lee@x.test","formerIds":[],"aliasIds":[]}],
            "operatives":[{"id":"op7","email":"sam@x.test"},{"id":"op9","email":"zed@x.test"}],"managers":[{"id":"g1","email":"lee@x.test"}]}""",
    )

    private fun labour(id: String, slot: String, person: String, status: String = "Confirmed", job: String = "j1") =
        """{"id":"$id","dayKey":"2026-12-09","timeSlot":"$slot","workStartTime":null,"workEndTime":null,"operativeId":"$person","status":"$status","projectId":"$job"}"""

    @Test fun hoursLabelsAndCellHoursComeFromThePayrollResult() = runTest {
        fun booking(start: String, end: String) = objOf(
            """{"timeSlot":"CUSTOM_HOURS","workStartTime":"$start","workEndTime":"$end","isBreakRemoved":false,"otMultiplierOverride":null}""",
        )
        val long = answered(engine.payrollHoursResult(booking("07:00", "18:00"), "2026-12-09", objOf(POLICY), zone))
        val short = answered(engine.payrollHoursResult(booking("09:00", "15:00"), "2026-12-09", objOf(POLICY), zone))
        assertEquals(objOf("""{"hours":11.75,"label":"11.75h (8h + 2.5h × 1.5)"}"""), engine.bookingHoursLabel(long))
        assertEquals(objOf("""{"hours":5.5,"label":"5.5h"}"""), engine.bookingHoursLabel(short))
        assertEquals(
            objOf("""{"hours":9.5,"label":"9.5h (8h + 1.5h × 1.5)"}"""),
            engine.bookingHoursLabel(objOf("""{"totalPaidHours":9.5,"standardHours":8,"outsideHours":1.5,"outsideMultiplier":1.5}""")),
        )
        assertEquals(objOf("""{"hours":0,"label":"0h"}"""), engine.bookingHoursLabel(objOf("{}")))
        assertEquals(objOf("""{"paidHours":11.75,"overtimeHours":3.75}"""), engine.scheduleCellHours(long))
        assertEquals(objOf("""{"paidHours":5.5,"overtimeHours":0}"""), engine.scheduleCellHours(short))
        assertEquals(objOf("""{"paidHours":0,"overtimeHours":0}"""), engine.scheduleCellHours(objOf("{}")))
    }

    @Test fun namedSlotsTakeTheirTimesFromTheWorkingDay() = runTest {
        val policy = objOf(POLICY)
        suspend fun slot(json: String) = engine.slotInterval(objOf(json), policy)
        assertEquals(Maybe(objOf("""{"start":450,"end":720}""")), slot("""{"timeSlot":"AM"}"""))
        assertEquals(Maybe(objOf("""{"start":750,"end":960}""")), slot("""{"timeSlot":"PM"}"""))
        assertEquals(Maybe(objOf("""{"start":450,"end":960}""")), slot("""{"timeSlot":"FULL DAY"}"""))
        assertEquals(Maybe(objOf("""{"start":960,"end":1200}""")), slot("""{"timeSlot":"EVENING"}"""))
        assertEquals(Maybe(objOf("""{"start":1200,"end":1320}""")), slot("""{"timeSlot":"OVERTIME","workStartTime":null,"workEndTime":null}"""))
        // Overnight custom hours run past midnight.
        assertEquals(Maybe(objOf("""{"start":1320,"end":1800}""")), slot("""{"timeSlot":"CUSTOM_HOURS","workStartTime":"22:00","workEndTime":"06:00"}"""))
        // A day ending at 20:00 leaves no overtime window: the rulebook's null, not no answer.
        val late = JsonObject(policy + ("standardDayEnd" to JsonPrimitive("20:00")))
        assertEquals(Maybe(null), engine.slotInterval(objOf("""{"timeSlot":"OVERTIME"}"""), late))
    }

    /** A Saturday with its own 07:30 to 13:00 window: a full day there ends at 13:00, on a Friday at 16:00. */
    @Test fun aNamedSlotOnAWeekendTakesThatDaysOwnWindow() = runTest {
        val policy = objOf(
            """{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"standardPaidHours":8,"breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,"saturday":{"allHoursAtMultiplierMode":false,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"13:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true},"sunday":{"allHoursAtMultiplierMode":true,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"16:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true}}""",
        )
        suspend fun fullDay(dayKey: String) = engine.slotInterval(objOf("""{"timeSlot":"FULL DAY"}"""), engine.bookingStandardDayOn(policy, dayKey)!!)
        assertEquals(Maybe(objOf("""{"start":450,"end":960}""")), fullDay("2026-12-11"))
        assertEquals(Maybe(objOf("""{"start":450,"end":780}""")), fullDay("2026-12-12"))
    }

    @Test fun dailySettingsAreReadForEachDayOrNotAtAll() = runTest {
        fun input(live: String) = objOf(
            """{"organizationId":"org1","liveOrganizationId":"$live","dayKey":"2026-12-09","timeZone":"$zone","now":"2026-12-09T10:00:00.000Z",
                "data":{"companyDetails":{"country":"United Kingdom"},
                  "warningDetection":{"includeWeekendsForUnbookedLabour":true,"excludedUserIdsFromUnbookedWarnings":["u9"]}}}""",
        )
        assertEquals(
            objsOf(
                """[{"payrollPolicy":$POLICY,"includeWeekendsForUnbookedLabour":true,"excludedUserIdsFromUnbookedWarnings":["u9"],
                     "weekendCoverage":{"saturday":{"enabled":true,"start":null,"end":null},"sunday":{"enabled":true,"start":null,"end":null}},
                     "payrollPolicyState":{"current":$POLICY,"prior":null,"effectiveFrom":null,"scheduled":null,"history":[],"revision":0}}]""",
            ),
            engine.dailyOverviewSettingsBatch(listOf(input("org1"))),
        )
        // Another organisation's data: the rulebook answers null, so there is no list at all.
        assertNull(engine.dailyOverviewSettingsBatch(listOf(input("org1"), input("org2"))))
        assertEquals(emptyList<JsonObject>(), engine.dailyOverviewSettingsBatch(emptyList()))
    }

    @Test fun rowsArePeopleResolvedThroughTheirAccounts() = runTest {
        assertEquals(
            objOf("""{"accountId":"u1","operativeId":"op7","managerId":null,"label":null,"idHint":"OP7","former":null,"key":"account:u1","unresolved":false}"""),
            engine.scheduleRowPerson("op7", people),
        )
        assertEquals(
            objOf("""{"accountId":"u1","operativeId":"op7","managerId":null,"label":null,"idHint":"OLD1","former":null,"key":"account:u1","unresolved":false}"""),
            engine.scheduleRowPerson("old1", people),
        )
        assertEquals(
            objOf("""{"accountId":null,"operativeId":"op9","managerId":null,"label":null,"idHint":"OP9","former":null,"key":"operative:op9","unresolved":false}"""),
            engine.scheduleRowPerson("op9", people),
        )
        assertEquals(
            objOf("""{"accountId":"boss","operativeId":null,"managerId":"g1","label":null,"idHint":"G1","former":null,"key":"account:boss","unresolved":false}"""),
            engine.scheduleRowPerson("g1", people),
        )
        assertEquals(
            objOf(
                """{"accountId":null,"operativeId":null,"managerId":null,"label":"Unknown person · ZZZZ-123","idHint":"ZZZZ-123","former":null,
                    "key":"id:zzzz-1234-abcd","unresolved":true}""",
            ),
            engine.scheduleRowPerson("zzzz-1234-abcd", people),
        )
        assertEquals(
            objOf("""{"accountId":null,"operativeId":null,"managerId":null,"label":"Unknown person","idHint":"","former":null,"key":"id:","unresolved":true}"""),
            engine.scheduleRowPerson("", people),
        )
    }

    @Test fun clashGroupsJoinOnePersonsOverlappingBookings() = runTest {
        // u1 and op7 are one person (AM and full day overlap); op9's cancelled PM does not count; boss is a manager.
        val input = objOf(
            """{"operativeBookings":[${labour("b1", "AM", "u1")},${labour("b2", "FULL DAY", "op7", job = "j2")},${labour("b3", "PM", "op9")},
                  ${labour("b4", "PM", "op9", status = "Cancelled")},${labour("b5", "AM", "boss")}],
                "managerBookings":[{"id":"m1","userId":"boss","dayKey":"2026-12-09","timeSlot":"AM","workStartTime":null,"workEndTime":null},
                  {"id":"m2","userId":"boss","dayKey":"2026-12-09","timeSlot":"FULL_DAY","workStartTime":null,"workEndTime":null},
                  {"id":"m3","userId":"boss","dayKey":"2026-12-10","timeSlot":"AM","workStartTime":null,"workEndTime":null}],
                "people":$people,"managerIds":["boss"],"day":null}""",
        )
        assertEquals(
            objsOf(
                """[{"personKey":"account:u1","operativeId":"u1","dayKey":"2026-12-09",
                     "items":[{"bookingId":"b1","index":0,"interval":{"start":450,"end":720}},{"bookingId":"b2","index":1,"interval":{"start":450,"end":960}}],
                     "bookingIds":["b1","b2"],"pairKey":"b1|b2","bookingAId":"b1","bookingBId":"b2","resolutionKey":"b1|b2",
                     "pairs":[{"bookingAId":"b1","bookingBId":"b2","clashPairKey":"b1|b2","clashResolutionKey":"b1|b2"}],
                     "severity":"high"}]""",
            ),
            engine.operativeClashGroups(input),
        )
        assertEquals(
            objsOf(
                """[{"userId":"boss","dayKey":"2026-12-09",
                     "items":[{"kind":"manager","bookingId":"m1","pairId":"m-m1","index":0,"interval":{"start":450,"end":720}},
                       {"kind":"manager","bookingId":"m2","pairId":"m-m2","index":1,"interval":{"start":450,"end":960}},
                       {"kind":"operative","bookingId":"b5","pairId":"o-b5","index":4,"interval":{"start":450,"end":720}}],
                     "pairKey":"m-m1|m-m2|o-b5","bookingAId":"m1","bookingBId":"m2","resolutionKey":"mgr-clash-boss-2026-12-09-0","severity":"medium"}]""",
            ),
            engine.managerClashGroups(input),
        )
        val operatives = input["operativeBookings"] as JsonArray
        val managers = input["managerBookings"] as JsonArray
        assertEquals(emptyList<JsonObject>(), engine.operativeClashGroups(JsonObject(input + ("operativeBookings" to JsonArray(operatives.drop(2))))))
        assertEquals(
            emptyList<JsonObject>(),
            engine.managerClashGroups(JsonObject(input + mapOf("managerBookings" to JsonArray(managers.drop(2)), "operativeBookings" to JsonArray(emptyList())))),
        )
    }

    @Test fun myScheduleMarksClashesOpenApprovedOrForTheManager() = runTest {
        val base = objOf(
            """{"operativeBookings":[${labour("b1", "AM", "u1")},${labour("b2", "FULL DAY", "op7", job = "j2")}],"managerBookings":[],
                "people":$people,"managerIds":["boss"],"day":null,"decisions":{"resolvedKeys":[],"acceptedClashes":[],"approvedKeys":[]},
                "scanDayKeys":["2026-12-09"],"canOpenWarnings":true,"scope":{"kind":"all"},"viewerIds":["u1"],"viewerEmail":"sam@x.test"}""",
        )
        fun clash(id: String, other: String, overlaps: String, open: Boolean, note: String = "") =
            """{"bookingId":"$id","state":"clash","otherBookingIds":["$other"],"canOpenWarnings":$open,"title":"Booking clash",
                "message":"This booking overlaps $overlaps.$note","actionLabel":${if (open) "\"Open Warnings\"" else "null"}}"""
        assertEquals(
            objsOf("[${clash("b1", "b2", "Wed 9 Dec · Full day", true)},${clash("b2", "b1", "Wed 9 Dec · AM", true)}]"),
            engine.myScheduleClashMarkers(base),
        )
        fun approved(id: String, other: String) =
            """{"bookingId":"$id","state":"approved","otherBookingIds":["$other"],"canOpenWarnings":false,"title":"Clash approved",
                "message":"This clash was already approved. The booking will have to be adjusted manually.","actionLabel":null}"""
        assertEquals(
            objsOf("[${approved("b1", "b2")},${approved("b2", "b1")}]"),
            engine.myScheduleClashMarkers(JsonObject(base + ("decisions" to objOf("""{"resolvedKeys":["b1|b2"],"acceptedClashes":[],"approvedKeys":["b1|b2"]}""")))),
        )
        val ask = " Ask your manager to review this clash."
        assertEquals(
            objsOf("[${clash("b1", "b2", "Wed 9 Dec · Full day", false, ask)},${clash("b2", "b1", "Wed 9 Dec · AM", false, ask)}]"),
            engine.myScheduleClashMarkers(JsonObject(base + mapOf("canOpenWarnings" to JsonPrimitive(false), "decisions" to JsonNull))),
        )
        val one = JsonArray((base["operativeBookings"] as JsonArray).take(1))
        assertEquals(emptyList<JsonObject>(), engine.myScheduleClashMarkers(JsonObject(base + ("operativeBookings" to one))))
    }

    @Test fun aManagersWarningScopeIsTheirJobsAndPeople() = runTest {
        fun viewer(level: String, uid: String) =
            """{"role":{"isSuperAdmin":false,"isAdmin":${level == "admin"},"isManager":${level == "manager"},"isOperativeMode":${level == "operative"}},
                "uid":"$uid","ids":["$uid"],"email":"lee@x.test"}"""
        val scope = answered(
            engine.warningScopeFor(
                objOf(
                    """{"viewer":${viewer("manager", "boss")},"jobs":[{"id":"J1","managerIds":["boss"]},{"id":"j2","managerIds":["kim"]}],
                        "managers":[],"roster":[{"id":"boss","email":"lee@x.test"},
                          {"id":"u1","email":"sam@x.test","assignedManagerUserIds":["boss"],"formerUserIds":["old1"]},{"id":"kim","email":"kim@x.test"}],
                        "people":[],"operatives":[{"id":"op7","email":"sam@x.test"}],"enforced":true}""",
                ),
            ),
        )
        assertEquals(
            objOf(
                """{"kind":"jobs","jobIds":["j1"],"personIds":["boss","u1","old1","op7"],"personEmails":["lee@x.test","sam@x.test"],
                    "unbookedLabour":true}""",
            ),
            scope,
        )
        assertEquals(objOf("""{"kind":"all"}"""), engine.warningScopeFor(objOf("""{"viewer":${viewer("admin", "a")},"jobs":[],"roster":[]}""")))
        assertEquals(
            objOf("""{"kind":"jobs","jobIds":[],"personIds":[],"personEmails":[],"unbookedLabour":false}"""),
            engine.warningScopeFor(objOf("""{"viewer":${viewer("operative", "u1")},"jobs":[],"roster":[]}""")),
        )

        assertEquals(true, engine.isWarningRowInScope(scope, objOf("""{"jobIds":["j1"],"personIds":[],"email":null}""")))
        assertEquals(true, engine.isWarningRowInScope(scope, objOf("""{"jobIds":["j2"],"personIds":["OP7"],"email":null}""")))
        assertEquals(true, engine.isWarningRowInScope(scope, objOf("""{"jobIds":[],"personIds":[],"email":"SAM@x.test"}""")))
        assertEquals(false, engine.isWarningRowInScope(scope, objOf("""{"jobIds":["j2"],"personIds":["kim"],"email":"kim@x.test"}""")))
        assertEquals(true, engine.isWarningRowInScope(objOf("""{"kind":"all"}"""), objOf("""{"jobIds":[]}""")))
    }

    @Test fun resolutionsAndClashDecisionsAreTheRulebooks() = runTest {
        assertEquals(
            objsOf("""[{"id":"r1","resolutionKey":"b1|b2","status":"approved"},{"id":"r2","resolutionKey":"r2","status":"dismissed"}]"""),
            engine.warningResolutionRecords(
                listOf(
                    StoredDocument("r1", objOf("""{"resolutionKey":"b1|b2","status":"Approved"}""")),
                    StoredDocument("r2", objOf("""{"status":"dismissed"}""")),
                    StoredDocument("r3", objOf("""{"status":"open"}""")),
                    StoredDocument("", objOf("""{"status":"approved"}""")),
                ),
                zone,
            ),
        )
        assertEquals(emptyList<JsonObject>(), engine.warningResolutionRecords(emptyList(), zone))

        val group = objOf("""{"pairs":[{"bookingAId":"b1","bookingBId":"b2"},{"bookingAId":"b1","bookingBId":"b3"}]}""")
        assertEquals(false, engine.isClashGroupApproved(group, objOf("""{"approvedKeys":["b1|b2"]}""")))
        assertEquals(true, engine.isClashGroupApproved(group, objOf("""{"approvedKeys":["b1|b2"],"acceptedClashes":["B3|B1"]}""")))
        assertEquals(false, engine.isClashGroupApproved(objOf("""{"pairs":[]}"""), objOf("""{"approvedKeys":[]}""")))

        assertEquals(true, engine.isWarningActive(objOf("""{"resolutionKey":"k1"}"""), objOf("""{"resolvedKeys":[]}""")))
        assertEquals(false, engine.isWarningActive(objOf("""{"resolutionKey":"k1"}"""), objOf("""{"resolvedKeys":["k1"]}""")))
        assertEquals(
            false,
            engine.isWarningActive(
                objOf("""{"resolutionKey":"b1|b2","bookingAId":"b2","bookingBId":"b1"}"""),
                objOf("""{"resolvedKeys":[],"acceptedClashes":[{"bookingAId":"B1","bookingBId":"b2"}]}"""),
            ),
        )
        assertEquals(
            true,
            engine.isWarningActive(objOf("""{"resolutionKey":"b1|b2","bookingAId":"b1","bookingBId":"b2"}"""), objOf("""{"resolvedKeys":[],"acceptedClashes":[]}""")),
        )

        val pair = objOf("""{"bookingAId":"b1","bookingBId":"b2"}""")
        assertEquals(true, engine.isClashApproved(pair, objOf("""{"approvedKeys":["b1|b2"],"resolvedKeys":[]}""")))
        // With approved keys given, a dismissal is not an approval; without them the resolved keys count.
        assertEquals(false, engine.isClashApproved(pair, objOf("""{"approvedKeys":[],"resolvedKeys":["b1|b2"]}""")))
        assertEquals(true, engine.isClashApproved(pair, objOf("""{"resolvedKeys":["b1|b2"]}""")))
        assertEquals(false, engine.isClashApproved(objOf("""{"resolutionKey":"mgr-clash-x"}"""), objOf("""{"approvedKeys":[]}""")))
    }

    @Test fun clashScanDaysAndPayPeriodsFollowTheSettings() = runTest {
        suspend fun scan(vararg extra: Pair<String, JsonElement>) = engine.clashScanDays(
            JsonObject(
                objOf(
                    """{"referenceIso":"2026-12-09T10:00:00.000Z","timeZone":"$zone","clashLookaheadMode":"endOfWorkingWeek","clashLookaheadDays":null,
                        "paymentRunMode":null,"ranges":[],"recurringRunStartDay":null,"recurringRunEndDay":null}""",
                ) + extra,
            ),
        )
        fun days(from: Int, to: Int) = (from..to).joinToString(",") { "\"2026-12-${it.toString().padStart(2, '0')}\"" }
        assertEquals(objOf("""{"startDayKey":"2026-12-07","endDayKey":"2026-12-13","dayKeys":[${days(7, 13)}]}"""), scan())
        // Only a weekend day with a booking is added after Friday.
        assertEquals(
            objOf("""{"startDayKey":"2026-12-07","endDayKey":"2026-12-13","dayKeys":[${days(7, 11)},"2026-12-13"]}"""),
            scan("bookedDayKeys" to JsonArray(listOf(JsonPrimitive("2026-12-13")))),
        )
        assertEquals(
            objOf("""{"startDayKey":"2026-12-09","endDayKey":"2026-12-11","dayKeys":[${days(9, 11)}]}"""),
            scan("clashLookaheadMode" to JsonPrimitive("numberOfDays"), "clashLookaheadDays" to JsonPrimitive(3)),
        )
        assertEquals(
            objOf("""{"startDayKey":"2026-12-09","endDayKey":"2026-12-15","fallbackReason":"lookaheadDaysMissing","dayKeys":[${days(9, 15)}]}"""),
            scan("clashLookaheadMode" to JsonPrimitive("numberOfDays")),
        )
        assertEquals(
            objOf("""{"startDayKey":"2026-12-01","endDayKey":"2026-12-15","dayKeys":[${days(1, 15)}]}"""),
            scan("clashLookaheadMode" to JsonPrimitive("endOfInvoicingPeriod")),
        )

        val periodBase = objOf(
            """{"referenceIso":"2026-12-09T10:00:00.000Z","timeZone":"$zone","paymentRunMode":null,"ranges":[],"recurringRunStartDay":null,
                "recurringRunEndDay":null}""",
        )
        suspend fun period(extra: String) = engine.invoicingPeriod(JsonObject(periodBase + objOf("{$extra}")))
        assertEquals(objOf("""{"startDayKey":"2026-12-01","endDayKey":"2026-12-15"}"""), period(""""paymentRunMode":null"""))
        assertEquals(
            objOf("""{"startDayKey":"2026-12-05","endDayKey":"2026-12-20"}"""),
            period(""""paymentRunMode":"date_ranges","ranges":[{"startDay":5,"endDay":20},{"startDay":21,"endDay":4}]"""),
        )
        assertEquals(
            objOf("""{"startDayKey":"2026-12-03","endDayKey":"2026-12-09"}"""),
            period(""""paymentRunMode":"recurring_timeframe","recurringRunStartDay":"thursday","recurringRunEndDay":"wednesday""""),
        )
    }

    @Test fun jobScheduleLeaveMarksEachPersonsDays() = runTest {
        val input = objOf(
            """{"people":[{"key":"account:u1","ids":["u1","op7"]},{"key":"operative:op9","ids":["op9"]}],
                "holidays":[{"id":"h1","userId":"sam@x.test","startDayKey":"2026-12-08","endDayKey":"2026-12-08","timeSlot":"FULL DAY","status":"approved"},
                  {"id":"h2","operativeId":"op7","startDayKey":"2026-12-09","endDayKey":"2026-12-09","timeSlot":"AM","status":"approved"},
                  {"id":"h3","userId":"u1","startDayKey":"2026-12-09","endDayKey":"2026-12-09","timeSlot":"PM","status":"pending"},
                  {"id":"h4","userId":"u1","startDayKey":"2026-12-10","endDayKey":"2026-12-10","timeSlot":"FULL DAY","status":"rejected"}],
                "dayKeys":["2026-12-08","2026-12-09","2026-12-10"],"timeZone":"$zone","nonWorkingDayKeys":[],
                "roster":[{"id":"u1","email":"sam@x.test"}],"day":null}""",
        )
        fun none(day: String) =
            """{"dayKey":"$day","kind":"none","onLeave":false,"pending":false,"slot":null,"label":"","title":"","recordId":null,"am":null,"pm":null}"""
        assertEquals(
            objsOf(
                """[{"key":"account:u1","days":[
                     {"dayKey":"2026-12-08","kind":"approvedFull","onLeave":true,"pending":false,"slot":"FULL DAY","label":"AL",
                      "title":"Annual leave · Full day","recordId":"h1","am":"approved","pm":"approved"},
                     {"dayKey":"2026-12-09","kind":"approvedHalf","onLeave":true,"pending":false,"slot":"AM","label":"AL AM · AL? PM",
                      "title":"Annual leave · AL AM · AL? PM","recordId":"h2","am":"approved","pm":"pending"},
                     ${none("2026-12-10")}]},
                   {"key":"operative:op9","days":[${none("2026-12-08")},${none("2026-12-09")},${none("2026-12-10")}]}]""",
            ),
            engine.jobScheduleLeaveMarks(input),
        )
        assertEquals(emptyList<JsonObject>(), engine.jobScheduleLeaveMarks(JsonObject(input + ("people" to JsonArray(emptyList())))))
    }

    /**
     * Known issue #117 (fixed): `dayKeysInOrganizationZone` is the one list wrapper of `dayKeyInOrganizationZone` (it
     * replaced `organizationDayKeys`). The same days as before for the summer, winter and clock-change instants; 251
     * instants cross the 250-per-trip line in order; and one instant without an answer (not a moment, or a zone the
     * engine does not know) gives no list at all, never a list with a gap. iOS: `CanonicalBusinessEngine.dayKeyInOrganizationZone`
     * (nil without an answer).
     */
    @Test fun theDayKeyListWrapperGivesEveryDayOrNoList() = runTest {
        val instants = listOf("2026-06-30T23:30:00.000Z", "2026-12-12T23:30:00.000Z", "2026-03-29T00:30:00.000Z")
        val expected = listOf("2026-07-01", "2026-12-12", "2026-03-29")
        assertEquals(expected, engine.dayKeysInOrganizationZone(instants, zone))
        assertEquals(emptyList<String>(), engine.dayKeysInOrganizationZone(emptyList(), zone))

        val start = java.time.Instant.parse("2026-01-01T23:30:00Z")
        val many = (0L until 251L).map { start.plus(java.time.Duration.ofDays(it)).toString() }
        val days = answered(engine.dayKeysInOrganizationZone(many, zone))
        assertEquals(251, days.size)
        assertEquals("2026-01-01", days.first())
        assertEquals("2026-09-09", days.last())

        assertNull(engine.dayKeysInOrganizationZone(instants + "not a moment", zone))
        assertNull(engine.dayKeysInOrganizationZone(instants, "Not/AZone"))
    }

    private companion object {
        /** The default working hours (`dailyOverviewSettings` gives these for an organisation with none saved). */
        const val POLICY = """{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"standardPaidHours":8,
            "breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,
            "saturday":{"allHoursAtMultiplierMode":false,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"13:00",
                "countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true},
            "sunday":{"allHoursAtMultiplierMode":true,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"16:00",
                "countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true}}"""
    }
}
