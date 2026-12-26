package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The timesheet wrappers of PayRules.kt that `PayRulesTest` does not call (who sees whose sheets, the queue, the stored
 * versions and the sheet readers), against the real packed rulebook. Every expected value is what node answered for the
 * same input against `canonical-business.js`. Inputs are shaped as `PayData` builds them: members carry the
 * `taskViewerRole` row as `role`, the viewer is `{id, formerIds, aliasIds, role}`.
 */
@RunWith(AndroidJUnit4::class)
class PayTimesheetWrappersTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    private fun role(level: String) =
        """{"isSuperAdmin":false,"isAdmin":${level == "admin"},"isManager":${level == "manager"},"isOperativeMode":${level == "operative"}}"""

    private fun viewer(id: String, level: String) = objOf("""{"id":"$id","formerIds":[],"aliasIds":[],"role":${role(level)}}""")

    /** Boss manages Sam; Sam has an older account on the same email; Kim reports to nobody; Gone left. */
    private fun members(extra: String = "") = arrOf(
        """[{"id":"boss","email":"boss@x.test","role":${role("manager")}$extra},
           {"id":"sam","email":"sam@x.test","role":${role("operative")},"assignedManagerUserIds":["boss"]$extra},
           {"id":"sam-old","email":"sam@x.test","role":${role("operative")}$extra},
           {"id":"kim","email":"kim@x.test","role":${role("operative")}$extra},
           {"id":"gone","email":"gone@x.test","role":${role("operative")},"assignedManagerUserIds":["boss"],"isActive":false$extra}]""",
    )

    private fun input(viewer: JsonObject, vararg more: Pair<String, JsonElement>, extra: String = "") =
        JsonObject(mapOf("viewer" to viewer, "members" to members(extra)) + more)

    /** Every `ruleCalls` entry of the contract (RULEBOOK §8, 1.179.0): one sheet for each pay run, each as it was given. */
    @Test fun ofTwoSheetsForOnePayRunTheOneUnderThePresentLoginIsTheOneToList() = runTest {
        val entries = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == "ownTimesheetPerPeriod" }
        assertTrue("entries: ${entries.size}", entries.size >= 5)
        for (entry in entries) {
            val (sheets, login) = entry.getValue("args").jsonArray
            assertEquals(
                entry.getValue("name").jsonPrimitive.content, entry.getValue("expected").jsonArray.map { it.jsonObject },
                engine.ownTimesheetPerPeriod(sheets.jsonArray.map { it.jsonObject }, login.jsonPrimitive.content),
            )
        }
    }

    /** What [ownTimesheetPerPeriod] is given as `weekStart`: a stored time to the millisecond, or none. */
    @Test fun aStoredWeekStartIsReadToTheMillisecond() = runTest {
        val stored = objOf("""{"seconds":1796083200,"nanoseconds":0}""")
        assertEquals(listOf(1796083200000L, null, null, 1796083200000L), engine.documentInstantsMs(listOf(stored, null, objOf("{}"), JsonPrimitive("2026-12-01T00:00:00Z")))?.map { it.value })
        assertEquals(emptyList<Answered<Long>>(), engine.documentInstantsMs(emptyList()))
    }

    /** A sheet an older build filed under another id, found by its first day alone (iOS `TimesheetSheetTargetTests`): the filled in one first. */
    @Test fun anOlderSheetIsPickedByItsFirstDay() = runTest {
        assertEquals(
            listOf(false, true, true),
            engine.timesheetSheetsHaveActivity(listOf(objOf("""{"priceWorkEntries":[]}"""), objOf("""{"operativeSignedAt":{"seconds":1796083200,"nanoseconds":0}}"""), objOf("""{"managerNote":"Late start"}"""))),
        )
        fun row(start: String, active: Boolean, end: String? = null) = TimesheetPeriodRow(start, end, active)
        val rows = listOf(row("2026-07-01", false), row("2026-07-01", true), row("2026-07-16", false))
        assertEquals(1, engine.pickTimesheetRowForPeriod(rows, "2026-07-01", "2026-07-01"))
        assertEquals(2, engine.pickTimesheetRowForPeriod(rows, "2026-07-16", "2026-07-16"))
        assertEquals("none starts then", -1, engine.pickTimesheetRowForPeriod(rows, "2026-08-01", "2026-08-01"))
        assertEquals("a known last day must be the same", -1, engine.pickTimesheetRowForPeriod(listOf(row("2026-07-01", true, "2026-07-07")), "2026-07-01", "2026-07-15"))
        assertEquals(-1, engine.pickTimesheetRowForPeriod(emptyList(), "2026-07-01", "2026-07-15"))
    }

    @Test fun eachUsersRoleIsTheRulebooks() = runTest {
        assertEquals(
            objsOf(
                """[{"isSuperAdmin":true,"isAdmin":true,"isManager":false,"isOperativeMode":false},
                   {"isSuperAdmin":false,"isAdmin":false,"isManager":false,"isOperativeMode":true},
                   {"isSuperAdmin":false,"isAdmin":false,"isManager":true,"isOperativeMode":false}]""",
            ),
            engine.taskViewerRoles(objsOf("""[{"role":"admin","isSuperAdmin":true},{"role":"operative"},{}]""")),
        )
        assertEquals(emptyList<JsonObject>(), engine.taskViewerRoles(emptyList()))
    }

    @Test fun aManagerSeesTheSheetsOfThoseWhoReportToThem() = runTest {
        // The same email pulls in Sam's older account; the inactive report is left out.
        assertEquals(listOf("sam", "sam-old"), engine.userTimesheetSubjects(input(viewer("boss", "manager"))))
        assertEquals(listOf("boss", "sam", "sam-old", "kim"), engine.userTimesheetSubjects(input(viewer("ad", "admin"))))
        assertEquals(emptyList<String>(), engine.userTimesheetSubjects(input(viewer("sam", "operative"))))

        val loaded = "rosterLoading" to JsonPrimitive(false)
        assertEquals(true, engine.canOpenUserTimesheets(input(viewer("boss", "manager"), loaded)))
        assertEquals(false, engine.canOpenUserTimesheets(input(viewer("sam", "operative"), loaded)))
        // A manager nobody reports to: no tile, unless the roster is still loading.
        assertEquals(false, engine.canOpenUserTimesheets(input(viewer("kim", "manager"), loaded)))
        assertEquals(true, engine.canOpenUserTimesheets(input(viewer("kim", "manager"), "rosterLoading" to JsonPrimitive(true))))
    }

    @Test fun exportedHistoryKeepsLeaversAndTheViewersOwn() = runTest {
        assertEquals(
            objsOf(
                """[{"userId":"boss","own":true},{"userId":"sam","own":false},{"userId":"sam-old","own":false},
                   {"userId":"gone","own":false}]""",
            ),
            engine.exportedTimesheetHistorySubjects(input(viewer("boss", "manager"))),
        )
        assertEquals(emptyList<JsonObject>(), engine.exportedTimesheetHistorySubjects(input(viewer("sam", "operative"))))
    }

    @Test fun theQueueListsEachReportsLatestSheetWithItsBucket() = runTest {
        val sheets = arrOf(
            """[{"userId":"sam","startDayKey":"2026-11-30","endDayKey":"2026-12-06","documentId":"timesheet_sam_1",
                 "data":{"operativeSignedAt":{"seconds":1796515200,"nanoseconds":0},"operativeSignedByName":"Sam"}},
                {"userId":"sam-old","startDayKey":"2026-12-07","endDayKey":"2026-12-13","documentId":"timesheet_sam-old_2","data":{}},
                {"userId":"kim","startDayKey":"2026-12-07","endDayKey":"2026-12-13","documentId":"timesheet_kim_3","data":{}}]""",
        )
        val more = arrayOf("sheets" to sheets, "timeZone" to JsonPrimitive(zone))
        assertEquals(
            objsOf(
                """[{"key":"sam-old|2026-12-07|2026-12-13","personId":"sam-old","sheetUserId":"sam-old","startDayKey":"2026-12-07",
                     "endDayKey":"2026-12-13","documentId":"timesheet_sam-old_2","sheetIndex":1,"bucket":"unsigned"},
                    {"key":"sam|2026-11-30|2026-12-06","personId":"sam","sheetUserId":"sam","startDayKey":"2026-11-30",
                     "endDayKey":"2026-12-06","documentId":"timesheet_sam_1","sheetIndex":0,"bucket":"awaiting"}]""",
            ),
            engine.userTimesheetQueue(input(viewer("boss", "manager"), *more, extra = ""","employmentType":"self_employed"""")),
        )
        assertEquals(
            emptyList<JsonObject>(),
            engine.userTimesheetQueue(input(viewer("sam", "operative"), *more, extra = ""","employmentType":"self_employed"""")),
        )
    }

    @Test fun myTimesheetsShowOnlyForSelfEmployedDays() = runTest {
        assertEquals(true, engine.showsMyTimesheets(objOf("""{"id":"sam","employmentType":"self_employed"}"""), "2026-12-07", "2026-12-13", zone))
        assertEquals(false, engine.showsMyTimesheets(objOf("""{"id":"sam","employmentType":"paye"}"""), "2026-12-07", "2026-12-13", zone))
        assertEquals(
            false,
            engine.showsMyTimesheets(objOf("""{"id":"sam","employmentType":"self_employed","isActive":false}"""), "2026-12-07", "2026-12-13", zone),
        )
    }

    /** RULEBOOK §8 (1.11.0): PAYE until 2 December, so the run that holds that day has a timesheet and the ones before it none. */
    @Test fun aRunThePersonWasPayeThroughoutHasNoTimesheet() = runTest {
        val sam = objOf("""{"id":"sam","employmentType":"self_employed","employmentTypeTransitionFrom":"paye","employmentTypeEffectiveAt":"2026-12-02T00:00:00Z"}""")
        val runs = listOf("2026-12-07" to "2026-12-13", "2026-11-30" to "2026-12-06", "2026-11-23" to "2026-11-29")
        assertEquals(listOf(true, true, false), engine.showsMyTimesheetsEach(sam, runs, zone))
        assertEquals("many at once, as one by one", runs.map { (start, end) -> engine.showsMyTimesheets(sam, start, end, zone) }, engine.showsMyTimesheetsEach(sam, runs, zone))
        assertEquals(emptyList<Boolean>(), engine.showsMyTimesheetsEach(sam, emptyList(), zone))
    }

    @Test fun theLatestVersionOfEachStoredRunIsKept() = runTest {
        val documents = listOf(
            StoredDocument("timesheet_sam_1796601600", objOf("""{"userId":"sam","weekStartKey":"2026-12-07"}""")),
            StoredDocument(
                "timesheet_sam_1796601600_rev2",
                objOf("""{"userId":"sam","weekStartKey":"2026-12-07","exportedAt":{"seconds":1797120000,"nanoseconds":0}}"""),
            ),
            StoredDocument("timesheet_kim_1795996800", objOf("""{"userId":"kim"}""")),
            StoredDocument("warningResolutions_x", objOf("{}")),
        )
        assertEquals(
            objsOf(
                """[{"documentId":"timesheet_sam_1796601600_rev2","baseDocumentId":"timesheet_sam_1796601600","revision":2,"exported":true,
                     "signedOff":false,"data":{"userId":"sam","weekStartKey":"2026-12-07","exportedAt":{"seconds":1797120000,"nanoseconds":0}}},
                    {"documentId":"timesheet_kim_1795996800","baseDocumentId":"timesheet_kim_1795996800","revision":0,"exported":false,
                     "signedOff":false,"data":{"userId":"kim"}}]""",
            ),
            engine.latestTimesheetVersions(documents),
        )
        assertEquals(emptyList<JsonObject>(), engine.latestTimesheetVersions(emptyList()))
    }

    @Test fun storedStartsAreDayKeysInTheOrganisationsZone() = runTest {
        assertEquals(
            listOf("2026-12-07", "2026-12-07", "", "", "2026-12-06"),
            engine.timesheetStoredDayKeys(
                listOf(
                    objOf("""{"seconds":1796601600,"nanoseconds":0}"""),
                    JsonPrimitive("2026-12-07T00:00:00.000Z"),
                    null,
                    JsonPrimitive("nonsense"),
                    objOf("""{"seconds":1796598000}"""),
                ),
                zone,
            ),
        )
        assertEquals(emptyList<String>(), engine.timesheetStoredDayKeys(emptyList(), zone))
    }

    @Test fun aStoredPeriodFallsBackToTheCurrentRun() = runTest {
        assertEquals(
            objOf("""{"startDayKey":"2026-11-30","endDayKey":"2026-12-06"}"""),
            engine.resolveTimesheetPeriod("2026-11-30", "2026-12-06", "2026-12-07", "2026-12-13"),
        )
        assertEquals(
            objOf("""{"startDayKey":"2026-12-07","endDayKey":"2026-12-13"}"""),
            engine.resolveTimesheetPeriod("2026-12-07", null, "2026-12-07", "2026-12-13"),
        )
        assertEquals(
            objOf("""{"startDayKey":"2026-11-30","endDayKey":"2026-11-30"}"""),
            engine.resolveTimesheetPeriod("2026-11-30", null, "2026-12-07", "2026-12-13"),
        )
        assertEquals(
            objOf("""{"startDayKey":"2026-12-07","endDayKey":"2026-12-13"}"""),
            engine.resolveTimesheetPeriod("x", null, "2026-12-07", "2026-12-13"),
        )
    }

    @Test fun signaturesAreReadFromTheStoredSheet() = runTest {
        assertEquals(
            objOf(
                """{"operativeSignedAtMs":1796515200000,"operativeSignedByName":"Sam","operativeSignatureImageBase64":"",
                    "managerSignedAtMs":1796601600000,"managerSignedByName":"Lee","managerSignedByUserId":"boss",
                    "managerSignatureImageBase64":"","exportedAtMs":1797120000000}""",
            ),
            engine.parseTimesheetStatusFields(
                objOf(
                    """{"operativeSignedAt":{"seconds":1796515200,"nanoseconds":0},"operativeSignedByName":" Sam ",
                        "approvedAt":{"seconds":1796601600,"nanoseconds":0},"approvedByName":"Lee","managerSignedByUserId":"boss",
                        "exportedAt":{"seconds":1797120000,"nanoseconds":0}}""",
                ),
            ),
        )
        assertEquals(
            objOf(
                """{"operativeSignedAtMs":null,"operativeSignedByName":"","operativeSignatureImageBase64":"","managerSignedAtMs":null,
                    "managerSignedByName":"","managerSignedByUserId":"","managerSignatureImageBase64":"","exportedAtMs":null}""",
            ),
            engine.parseTimesheetStatusFields(objOf("{}")),
        )
        val sheets = listOf(objOf("{}"), objOf("""{"operativeSignedAt":"2026-12-07T08:00:00Z","operativeSignedByName":"Sam"}"""))
        assertEquals("a list, in order", sheets.map { engine.parseTimesheetStatusFields(it) }, engine.parseTimesheetStatusFieldsEach(sheets))
    }

    @Test fun priceWorkExpensesAndTotalsOfASheet() = runTest {
        val sheet = objOf(
            """{"userId":"sam","expenseEntries":[{"id":"e1","title":"Parking","amount":12.5,"date":{"seconds":1796724000,"nanoseconds":0},
                 "receiptName":"r.jpg"},"junk"],
                "priceWorkEntries":[{"id":"p1","title":"Skirting","amount":80,"startDate":{"seconds":1796202000,"nanoseconds":0},
                 "endDate":{"seconds":1796724000,"nanoseconds":0},"agreedManagerName":""}]}""",
        )
        assertEquals(
            objOf(
                """{"expenseEntries":[{"id":"e1","idStored":true,"title":"Parking","details":"","jobNumber":"","amount":12.5,
                     "managerDecision":"approved","managerRevisedAmount":null,"decisionSource":"unreviewed",
                     "reviewFingerprint":"[\"expense\",\"Parking\",\"\",\"\",\"\",\"1796724000000\",\"\",\"\",\"12.50\",[]]","evidence":[],
                     "dateMs":1796724000000,"dayKey":"2026-12-08","receiptName":"r.jpg"}],
                   "priceWorkEntries":[{"id":"p1","idStored":true,"title":"Skirting","details":"","jobNumber":"","amount":80,
                     "managerDecision":"approved","managerRevisedAmount":null,"decisionSource":"unreviewed",
                     "reviewFingerprint":"[\"priceWork\",\"Skirting\",\"\",\"\",\"\",\"\",\"1796202000000\",\"1796724000000\",\"80.00\",[]]",
                     "evidence":[],"agreedManagerName":"Manager","startMs":1796202000000,"startDayKey":"2026-12-02","endMs":1796724000000,
                     "endDayKey":"2026-12-08"}]}""",
            ),
            engine.parseTimesheetEntries("timesheet_sam_1796601600", sheet, zone, "org1"),
        )
        assertEquals(
            objOf("""{"expenseEntries":[],"priceWorkEntries":[]}"""),
            engine.parseTimesheetEntries("timesheet_sam_1796601600", objOf("{}"), zone, "org1"),
        )
        assertEquals(
            objOf(
                """{"hours":0,"standardHours":0,"overtimeHours":0,"labour":0,"standardLabour":0,"overtimeLabour":0,"priceWork":80,
                    "expenses":12.5,"extras":92.5,"total":92.5,"submittedPriceWork":80,"submittedExpenses":12.5,"submittedExtras":92.5,
                    "pendingEntries":0,"source":"live","invoiceRowCount":2}""",
            ),
            engine.timesheetSnapshotTotals(sheet),
        )
        assertEquals(
            objOf(
                """{"hours":0,"standardHours":0,"overtimeHours":0,"labour":0,"standardLabour":0,"overtimeLabour":0,"priceWork":0,
                    "expenses":0,"extras":0,"total":0,"submittedPriceWork":0,"submittedExpenses":0,"submittedExtras":0,
                    "pendingEntries":0,"source":"live","invoiceRowCount":0}""",
            ),
            engine.timesheetSnapshotTotals(objOf("{}")),
        )
    }
}
