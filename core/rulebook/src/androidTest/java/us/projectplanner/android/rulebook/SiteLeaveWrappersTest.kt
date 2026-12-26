package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The site readers and pins of SiteRules.kt and the annual leave wrappers of LeaveRules.kt that `SiteRulesTest` and
 * `LeaveRulesTest` do not call, against the real packed rulebook. Every expected value is what node answered for the
 * same input against `canonical-business.js`. Inputs are shaped as `SiteAuditData`, `HealthSafetyData`, `SiteMapData`,
 * `AnnualLeaveData` and `LeaveTeam` build them.
 */
@RunWith(AndroidJUnit4::class)
class SiteLeaveWrappersTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    private fun role(level: String) =
        """{"isSuperAdmin":false,"isAdmin":${level == "admin"},"isManager":${level == "manager"},"isOperativeMode":${level == "operative"}}"""

    // MARK: - Site

    @Test fun siteAuditsAreReadInTheOrganisationsZone() = runTest {
        val stored = """{"projectId":"j1","type":"Snagging","projectName":"High St","authorName":"Lee","date":{"seconds":1796760000,"nanoseconds":0},
            "visibleToOperatives":false,"items":[{"id":"i1","title":"Crack","location":"Hall"},{"title":""},{"title":"Gap","location":"Kitchen"}]}"""
        assertEquals(
            objsOf(
                """[{"id":"a1","projectId":"j1","projectJobNumber":"","projectName":"High St","type":"Snagging","customTitle":"","authorName":"Lee",
                     "dateMs":1796760000000,"dayKey":"2026-12-08","createdAtMs":1796760000000,"createdByUserId":"","visibleToOperatives":false,
                     "items":[{"id":"i1","idStored":true,"title":"Crack","location":"Hall","assignee":"","comments":"","annotations":"","imageURL":null,
                        "imageCapturedAtMs":null,"createdAtMs":null},
                       {"id":"7EDB431D-BB15-8147-80A1-80AF416D7FAD","idStored":false,"title":"Gap","location":"Kitchen","assignee":"","comments":"",
                        "annotations":"","imageURL":null,"imageCapturedAtMs":null,"createdAtMs":null}],
                     "organizationId":null,"updatedAtMs":null}]""",
            ),
            // No project: refused by the reader and left out.
            engine.parseSiteAudits(listOf(StoredDocument("a1", objOf(stored)), StoredDocument("a2", objOf("""{"type":"Snagging"}"""))), zone),
        )
        // 20:00 UTC on 8 Dec is the 9th in Sydney.
        assertEquals(
            JsonPrimitive("2026-12-09"),
            answered(engine.parseSiteAudits(listOf(StoredDocument("a1", objOf(stored))), "Australia/Sydney")).single()["dayKey"],
        )
    }

    @Test fun personalSiteAuditsAreRead() = runTest {
        assertEquals(
            objsOf(
                """[{"id":"pa1","ownerUserId":"sam","jobNumber":"J-1","jobName":"High St","type":"General","customTitle":"","date":"2026-12-08",
                     "authorName":"","items":[{"id":"item-1","title":"Crack","location":"","comments":"","assignee":"","annotations":"","imagePath":"",
                       "takenAtMs":1796760000000},{"id":"item-2","title":"Gap","location":"","comments":"","assignee":"","annotations":"",
                       "imagePath":"","takenAtMs":null}],"createdAtMs":1796760000000},
                    {"id":"pa2","ownerUserId":"","jobNumber":"","jobName":"","type":"General","customTitle":"","date":"","authorName":"","items":[],
                     "createdAtMs":null}]""",
            ),
            engine.parsePersonalSiteAudits(
                listOf(
                    StoredDocument(
                        "pa1",
                        objOf(
                            """{"ownerUserId":"sam","jobNumber":"J-1","jobName":"High St","date":"2026-12-08",
                                "items":[{"title":"Crack","takenAtMs":1796760000000},{"title":"Gap"}],"createdAt":{"seconds":1796760000,"nanoseconds":0}}""",
                        ),
                    ),
                    StoredDocument("pa2", objOf("{}")),
                ),
                zone,
            ),
        )
    }

    @Test fun theHealthAndSafetyDocumentIsRead() = runTest {
        val data = objOf(
            """{"talks":[{"id":"t1","title":"Ladders","givenBy":"Lee"}],"issues":[{"id":"x1","title":"Trip hazard"}],
                "ramsDocuments":[{"id":"r1","title":"","uploadedAt":{"seconds":1796515200,"nanoseconds":0}},
                  {"id":"r2","title":"Scaffold","trade":"Scaffolding","version":2,"uploadedAt":{"seconds":1796601600,"nanoseconds":0}},{"title":"no id"}],
                "otherDocuments":[{"id":"o1","issuableToClient":true}],"updatedAt":{"seconds":1796760000,"nanoseconds":0}}""",
        )
        assertEquals(
            objOf(
                """{"talks":[{"id":"t1","referenceCode":null,"title":"Ladders","category":"general","isGeneral":true,"trades":[],"purpose":"",
                     "keyPoints":[],"source":"library","status":"approved","version":1,"ownerOrganizationId":null,"fileURL":null,"updatedAtMs":null}],
                   "issues":[{"id":"x1","projectId":"j1","talkId":"","weekCommencingMs":null,"weekCommencingDayKey":null,"issuedByUserId":"",
                     "issuedAtMs":null,"publishAtMs":null,"recipientUserIds":[],"status":"awaiting","ramsDocumentId":null}],
                   "signatures":[],
                   "ramsDocuments":[{"id":"r2","title":"Scaffold","trade":"Scaffolding","version":2,"status":"live","uploadedAtMs":1796601600000,
                       "fileURL":null,"fileName":null,"reviewDateMs":null,"attachedDocTitles":[]},
                     {"id":"r1","title":"Untitled RAMS","trade":"General","version":1,"status":"live","uploadedAtMs":1796515200000,"fileURL":null,
                       "fileName":null,"reviewDateMs":null,"attachedDocTitles":[]}],
                   "otherDocuments":[{"id":"o1","title":"Untitled H&S doc","trade":null,"category":"trade","uploadedAtMs":null,"fileURL":null,
                     "fileName":null,"issuableToClient":true}],
                   "updatedAtMs":1796760000000}""",
            ),
            engine.parseHealthSafetyDocument(data, "j1", zone),
        )
        assertEquals(
            objOf("""{"talks":[],"issues":[],"signatures":[],"ramsDocuments":[],"otherDocuments":[],"updatedAtMs":null}"""),
            engine.parseHealthSafetyDocument(objOf("{}"), "j1", zone),
        )
    }

    @Test fun mapPinsCountTheDaysBookingsAndPeople() = runTest {
        val at = "2026-12-09T09:00:00.000Z"
        // u1 and op7 share an email (one person); the cancelled booking, the office booking and the next day's do not count;
        // j3 is not live.
        val input = objOf(
            """{"jobs":[{"id":"j1"},{"id":"j2"},{"id":"j3","isLive":false}],
                "bookings":[{"projectId":"J1","operativeId":"u1","status":"Confirmed","date":"$at"},
                  {"projectId":"j1","operativeId":"op7","status":"Confirmed","date":"$at"},
                  {"projectId":"j1","operativeId":"kim","status":"Cancelled","date":"$at"},
                  {"projectId":"j2","operativeId":"kim","status":"Confirmed","date":"2026-12-10T09:00:00.000Z"}],
                "managerSiteBookings":[{"locationType":"project","locationId":"j2","userId":"boss","date":"$at"},
                  {"locationType":"office","locationId":"j2","userId":"boss","date":"$at"}],
                "dayKey":"2026-12-09","timeZone":"$zone",
                "people":[{"id":"u1","email":"sam@x.test"},{"id":"op7","email":"sam@x.test"},{"id":"boss","email":"lee@x.test"}]}""",
        )
        assertEquals(
            objsOf("""[{"jobId":"j1","bookingCount":2,"peopleCount":1},{"jobId":"j2","bookingCount":1,"peopleCount":1}]"""),
            engine.siteMapPins(input),
        )
        assertEquals(emptyList<JsonObject>(), engine.siteMapPins(JsonObject(input + ("jobs" to JsonArray(emptyList())))))
    }

    // MARK: - Leave

    @Test fun leaveDefaultsAndAdjustmentsAreRead() = runTest {
        assertEquals(
            objOf("""{"daysPerYear":25,"startMonth":4,"endMonth":3,"carriesOver":true,"maxCarryOverDays":5}"""),
            engine.parseAnnualLeaveDefaults(objOf("""{"daysPerYear":25,"startMonth":4,"endMonth":3,"carriesOver":true,"maxCarryOverDays":5}""")),
        )
        assertEquals(
            objOf("""{"daysPerYear":25,"startMonth":1,"endMonth":12,"carriesOver":false,"maxCarryOverDays":null}"""),
            engine.parseAnnualLeaveDefaults(null),
        )
        assertEquals(
            objOf("""{"daysPerYear":20,"startMonth":1,"endMonth":12,"carriesOver":false,"maxCarryOverDays":null}"""),
            engine.parseAnnualLeaveDefaults(objOf("""{"daysPerYear":"20"}""")),
        )
        // Days round to the half day; a year key that is not a day key is refused and left out.
        assertEquals(
            objsOf(
                """[{"id":"a1","userId":"u1","days":1.5,"reason":"Carry","yearKey":"2026-01-01","createdBy":"boss","createdAtMs":1796515200000},
                   {"id":"a3","userId":"u1","days":-2,"reason":"","yearKey":"2026-01-01","createdBy":"","createdAtMs":null}]""",
            ),
            engine.parseAnnualLeaveAdjustments(
                listOf(
                    StoredDocument(
                        "a1",
                        objOf("""{"userId":"u1","yearKey":"2026-01-01","days":1.26,"reason":"Carry","createdBy":"boss","createdAt":{"seconds":1796515200,"nanoseconds":0}}"""),
                    ),
                    StoredDocument("a2", objOf("""{"userId":"u1","yearKey":"2026","days":1}""")),
                    StoredDocument("a3", objOf("""{"userId":"u1","yearKey":"2026-01-01","days":"-2"}""")),
                ),
            ),
        )
    }

    @Test fun leaveRecordsBelongToAnAccountByIdOperativeOrEmail() = runTest {
        val records = objsOf("""[{"id":"h1","userId":"u1"},{"id":"h2","operativeId":"OP7"},{"id":"h3","userId":"SAM@x.test"},{"id":"h4","userId":"kim"}]""")
        val operatives = objsOf("""[{"id":"op7","email":"sam@x.test"},{"id":"op8","email":"kim@x.test"}]""")
        val sam = objOf("""{"id":"u1","email":"sam@x.test","aliasIds":[]}""")
        val kim = objOf("""{"id":"kim","email":"kim@x.test"}""")
        val sams = objsOf("""[{"id":"h1","userId":"u1"},{"id":"h2","operativeId":"OP7"},{"id":"h3","userId":"SAM@x.test"}]""")
        assertEquals(sams, engine.leaveRecordsForAccount(records, sam, operatives))
        assertEquals(emptyList<JsonObject>(), engine.leaveRecordsForAccount(records, objOf("""{"id":""}"""), operatives))
        assertEquals(
            listOf(sams, objsOf("""[{"id":"h4","userId":"kim"}]""")),
            engine.leaveRecordsForAccounts(records, listOf(sam, kim), operatives),
        )
        assertEquals(emptyList<List<JsonObject>>(), engine.leaveRecordsForAccounts(records, emptyList(), operatives))
    }

    @Test fun theTeamAndTheDecisionQueueFollowLineManagers() = runTest {
        val active = """"passwordSet":true,"isActive":true"""
        val roster = objsOf(
            """[{"id":"boss","email":"lee@x.test","role":"manager",$active},
               {"id":"u1","email":"sam@x.test","role":"operative","assignedManagerUserIds":["boss"],$active},
               {"id":"kim","email":"kim@x.test","role":"operative",$active},
               {"id":"gone","email":"gone@x.test","assignedManagerUserIds":["boss"],"passwordSet":true,"isActive":false}]""",
        )
        // Catalogue rows with an account (by email or link) are not Team people; a repeated or blank id is skipped.
        val catalogue = answered(
            engine.catalogueOperativeSubjects(
                objsOf("""[{"id":"op7","email":"SAM@x.test"},{"id":"op8","email":"new@x.test"},{"id":"op9","linkedUserId":"kim"},{"id":"op8"},{"id":" "}]"""),
                roster,
            ),
        )
        assertEquals(objsOf("""[{"id":"op8","email":"new@x.test","catalogueOperative":true}]"""), catalogue)
        assertEquals(emptyList<JsonObject>(), engine.catalogueOperativeSubjects(emptyList(), roster))

        val people = JsonArray(roster + objsOf("""[{"id":"op8","email":"new@x.test","catalogueOperative":true,"name":"New"},{"id":"u1-old","email":"sam@x.test",$active}]"""))
        fun viewer(id: String, email: String, level: String) =
            objOf("""{"id":"$id","email":"$email","formerUserIds":[],"sameEmailUserIds":[],"role":${role(level)}}""")
        fun input(viewer: JsonObject) = JsonObject(mapOf("viewer" to viewer, "people" to people, "roster" to JsonArray(roster)))
        assertEquals(listOf(roster[1]), engine.annualLeaveTeamPeople(input(viewer("boss", "lee@x.test", "manager"))))
        assertEquals(
            listOf("boss", "u1", "kim", "op8"),
            answered(engine.annualLeaveTeamPeople(input(viewer("ad", "ad@x.test", "admin")))).map { (it["id"] as JsonPrimitive).content },
        )
        assertEquals(emptyList<JsonObject>(), engine.annualLeaveTeamPeople(input(objOf("""{"id":""}"""))))

        val requests = objsOf(
            """[{"id":"q1","userId":"u1","status":"pending"},{"id":"q2","userId":"kim","status":"pending"},
               {"id":"q3","userId":"u1","status":"approved","cancellationRequestedByUserId":"u1"},{"id":"q4","userId":"u1","status":"approved"},
               {"id":"q5","status":"pending"}]""",
        )
        assertEquals(listOf(requests[0], requests[2]), engine.leaveDecisionList(objOf("""{"id":"boss","role":${role("manager")}}"""), requests, roster))
        // 1.196.0 (P175): the latest first day on top, two of one day as they were given, one without a day last.
        val dated = listOf("none" to null, "early" to "2027-02-01", "late" to "2027-03-01", "alsoEarly" to "2027-02-01").map { (id, day) ->
            objOf("""{"id":"$id","userId":"u1","status":"pending"${day?.let { ""","startDayKey":"$it"""" }.orEmpty()}}""")
        }
        assertEquals(
            listOf("late", "early", "alsoEarly", "none"),
            answered(engine.leaveDecisionList(objOf("""{"id":"boss","role":${role("manager")}}"""), dated, roster)).map { (it["id"] as JsonPrimitive).content },
        )
        assertEquals(
            listOf("q1", "q2", "q3"),
            answered(engine.leaveDecisionList(objOf("""{"id":"ad","role":${role("admin")}}"""), requests, roster)).map { (it["id"] as JsonPrimitive).content },
        )
        assertEquals(emptyList<JsonObject>(), engine.leaveDecisionList(objOf("""{"id":"kim","role":${role("operative")}}"""), requests, roster))
    }

    @Test fun theOrganisationsDefaultsFillAnAccountsLeaveYear() = runTest {
        val stored = objOf("""{"name":"Sam Smith","email":"sam@x.test","role":"operative","employmentType":"paye"}""")
        fun leave(row: JsonObject) = JsonObject(row.filterKeys { it.startsWith("annualLeave") })
        val stored0 = """"annualLeaveStored":{"daysPerYear":null,"startMonth":null,"endMonth":null,"carriesOver":null}"""
        assertEquals(
            objOf(
                """{"annualLeaveEnabled":true,"annualLeaveDaysPerYear":20,"annualLeaveYearStartMonth":4,"annualLeaveYearEndMonth":3,
                    "annualLeaveCarriesOver":false,$stored0,"annualLeaveDefaultsPending":false,"annualLeaveYearAllowance":null,
                    "annualLeaveYearAllowanceKey":null}""",
            ),
            leave(answered(engine.parseUserDocument("u1", stored, objOf("""{"daysPerYear":20,"startMonth":4,"endMonth":3}"""), zone))),
        )
        // No organisation defaults yet: the rulebook's own, marked pending.
        val without = answered(engine.parseUserDocument("u1", stored, null, zone))
        assertEquals(
            objOf(
                """{"annualLeaveEnabled":true,"annualLeaveDaysPerYear":25,"annualLeaveYearStartMonth":1,"annualLeaveYearEndMonth":12,
                    "annualLeaveCarriesOver":false,$stored0,"annualLeaveDefaultsPending":true,"annualLeaveYearAllowance":null,
                    "annualLeaveYearAllowanceKey":null}""",
            ),
            leave(without),
        )
        assertEquals(JsonPrimitive("Sam Smith"), without["displayName"])
        assertEquals(JsonPrimitive("paye"), without["employmentType"])
    }

    @Test fun theBalanceAndItsNotesAreTheRulebooks() = runTest {
        val base = objOf(
            """{"annualLeaveEnabled":true,"daysPerYear":20,"startMonth":1,"endMonth":12,"orgDaysPerYear":25,"orgStartMonth":1,"orgEndMonth":12,
                "carriesOver":false,"maxCarryOverDays":null,"employment":{"employmentType":"paye"},"onDayKey":"2026-12-12","timeZone":"$zone",
                "bookings":[{"startDayKey":"2026-12-07","endDayKey":"2026-12-09","timeSlot":"FULL DAY","status":"approved"},
                  {"startDayKey":"2026-12-14","endDayKey":"2026-12-14","timeSlot":"AM","status":"pending"},
                  {"startDayKey":"2026-12-15","endDayKey":"2026-12-15","timeSlot":"FULL DAY","status":"rejected"}],
                "nonWorkingDayKeys":["2026-12-25"],"adjustments":[{"days":1.5,"yearKey":"2026-01-01"},{"days":3,"yearKey":"2025-01-01"}]}""",
        )
        suspend fun balance(vararg more: Pair<String, JsonElement>) = answered(engine.annualLeaveBalance(JsonObject(base + more)))

        val paye = balance()
        assertEquals(
            objOf(
                """{"hasAllowance":true,"startDayKey":"2026-01-01","endDayKey":"2026-12-31","yearKey":"2026-01-01","taken":3,"pending":0.5,
                    "usedThisYear":3,"daysPerYear":20,"yearEntitlement":20,"proRata":false,"carriedForward":0,"yearAllowance":null,"allowanceTaken":3,
                    "allowancePending":0.5,"adjustmentDays":1.5,"allowanceBeforeAdjustments":20,"allowance":21.5,"remaining":18,"shownTaken":3,"shownPending":0.5,
                    "notCountedTaken":0,"notCountedPending":0}""",
            ),
            paye,
        )
        assertEquals(objOf("""{"proRata":null,"notCounted":null,"noAllowance":null}"""), engine.annualLeaveBalanceNotes(paye, showsEmploymentType = true))

        val selfEmployed = balance("employment" to objOf("""{"employmentType":"self_employed"}"""))
        assertEquals(JsonPrimitive(false), selfEmployed["hasAllowance"])
        assertEquals(JsonNull, selfEmployed["remaining"])
        assertEquals(
            objOf(
                """{"proRata":null,"notCounted":null,
                    "noAllowance":"No paid allowance: self-employed, or the allowance is switched off. The count resets at the end of the company leave year."}""",
            ),
            engine.annualLeaveBalanceNotes(selfEmployed, showsEmploymentType = true),
        )
        assertEquals(
            objOf("""{"proRata":null,"notCounted":null,"noAllowance":"No paid allowance this leave year. The count resets at the end of the company leave year."}"""),
            engine.annualLeaveBalanceNotes(selfEmployed, showsEmploymentType = false),
        )

        // PAYE from 8 Dec: the 7th was taken while self-employed and is not counted; the allowance is pro rata.
        val intoPaye = balance(
            "employment" to objOf("""{"employmentType":"paye","employmentTypeTransitionFrom":"self_employed","employmentTypeEffectiveAt":"2026-12-08T00:00:00.000Z"}"""),
        )
        assertEquals(
            objOf(
                """{"hasAllowance":true,"startDayKey":"2026-01-01","endDayKey":"2026-12-31","yearKey":"2026-01-01","taken":3,"pending":0.5,
                    "usedThisYear":3,"daysPerYear":20,"yearEntitlement":1.5,"proRata":true,"carriedForward":0,"yearAllowance":null,"allowanceTaken":2,
                    "allowancePending":0.5,"adjustmentDays":1.5,"allowanceBeforeAdjustments":1.5,"allowance":3,"remaining":0.5,"shownTaken":2,"shownPending":0.5,
                    "notCountedTaken":1,"notCountedPending":0}""",
            ),
            intoPaye,
        )
        assertEquals(
            objOf(
                """{"proRata":"Pro rata: the allowance counts only from the start date or the day PAYE began.",
                    "notCounted":"1 day taken while self-employed does not come out of the allowance.","noAllowance":null}""",
            ),
            engine.annualLeaveBalanceNotes(intoPaye, showsEmploymentType = true),
        )
        assertEquals(
            objOf(
                """{"proRata":"Pro rata: the allowance counts only from part of this leave year.",
                    "notCounted":"1 day taken this leave year does not come out of the allowance.","noAllowance":null}""",
            ),
            engine.annualLeaveBalanceNotes(intoPaye, showsEmploymentType = false),
        )

        // Started in July: pro rata on its own.
        val started = balance("employmentStartDayKey" to JsonPrimitive("2026-07-01"))
        assertEquals(listOf("10.5", "8.5"), listOf("yearEntitlement", "remaining").map { (started[it] as JsonPrimitive).content })
    }
}
