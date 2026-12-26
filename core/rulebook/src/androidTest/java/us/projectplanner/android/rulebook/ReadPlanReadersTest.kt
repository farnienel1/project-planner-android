package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The query plans and document readers of ReadPlanRules.kt against the real packed rulebook (`ReadPlanEngineTest` has
 * the viewer, switch and day wrappers). Every expected value is what node answered for the same input against
 * `canonical-business.js`. The viewer is shaped as `OrganizationData` builds it; timestamps as `FirestoreJson` gives
 * them (`{"seconds","nanoseconds"}`). Each reader gets a full document and one it refuses or that lacks fields.
 */
@RunWith(AndroidJUnit4::class)
class ReadPlanReadersTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    private fun viewer(level: String, uid: String = "u1", ids: String = """["u1","old1"]""") = objOf(
        """{"role":{"isSuperAdmin":false,"isAdmin":${level == "admin"},"isManager":${level == "manager"},"isOperativeMode":${level == "operative"}},
            "toggles":{"projects":true,"smallWorks":true},"uid":"$uid","ids":$ids,"email":"sam@x.test"}""",
    )

    @Test fun jobsAreReadByIdForOperativesAndWhollyForStaff() = runTest {
        val ids = listOf("J1", "j1", "j2", "J2")
        assertEquals(
            listOf(PlannedQuery.Documents("projects", ids), PlannedQuery.Documents("smallWorks", ids)),
            engine.jobQueryPlan(viewer("operative"), listOf("J1", " j2 ", "J1"), enforced = true),
        )
        assertEquals(emptyList<PlannedQuery>(), engine.jobQueryPlan(viewer("operative"), emptyList(), enforced = true))
        assertEquals(listOf(PlannedQuery.All("projects"), PlannedQuery.All("smallWorks")), engine.jobQueryPlan(viewer("manager"), emptyList(), enforced = true))
        // No uid and no ids: nothing is read.
        assertEquals(emptyList<PlannedQuery>(), engine.jobQueryPlan(viewer("manager", uid = "", ids = "[]"), listOf("x"), enforced = true))
    }

    /** `notificationInboxQueryPlan` (P718): the person's own newest 150; nobody signed in reads nothing. */
    @Test fun theInboxReadsThePersonsNewest() = runTest {
        assertEquals(
            listOf(PlannedQuery.Where("notifications", "userId", "==", listOf("u1"), PlannedQuery.Newest("createdAt", 150))),
            engine.notificationInboxQueryPlan("u1"),
        )
        assertEquals(emptyList<PlannedQuery>(), engine.notificationInboxQueryPlan(" "))
        assertEquals("operativeDayRateHistory", engine.textConstant("PAY_RATE_HISTORY_COLLECTION"))
    }

    @Test fun bookingsAreReadByOwnIdsInFoursOrWhollyForStaff() = runTest {
        assertEquals(
            listOf(
                PlannedQuery.Where("bookings", "operativeId", "in", listOf("u1", "old1", "op7", "op8")),
                PlannedQuery.Where("bookings", "operativeId", "in", listOf("op9")),
            ),
            engine.bookingQueryPlan(viewer("operative"), listOf("u1", "old1", "op7", "op8", "op9"), enforced = true),
        )
        // No own ids sent: the viewer's ids.
        assertEquals(
            listOf(PlannedQuery.Where("bookings", "operativeId", "in", listOf("u1", "old1"))),
            engine.bookingQueryPlan(viewer("operative"), emptyList(), enforced = false),
        )
        assertEquals(
            listOf(PlannedQuery.All("bookings"), PlannedQuery.All("managerSiteBookings"), PlannedQuery.All("subcontractorBookings")),
            engine.bookingQueryPlan(viewer("admin"), emptyList(), enforced = true),
        )
    }

    @Test fun leaveIsReadByOwnIdsAndEmailOnlyWhenTheSwitchIsOn() = runTest {
        assertEquals(
            LeaveReadPlan(listOf(PlannedQuery.AnyOf("holidayBookings", listOf("userId" to listOf("u1", "old1", "Sam@X.test", "sam@x.test"), "operativeId" to listOf("u1", "old1")))), readsEveryLeave = false),
            engine.leaveQueryPlan(viewer("operative"), listOf("u1", "old1"), "Sam@X.test", operativeOwnLeave = true),
        )
        assertEquals(LeaveReadPlan(listOf(PlannedQuery.All("holidayBookings")), readsEveryLeave = true), engine.leaveQueryPlan(viewer("operative"), listOf("u1"), null, operativeOwnLeave = false))
        // Six ids a query; no email sent: the viewer's own.
        assertEquals(
            listOf(
                PlannedQuery.AnyOf(
                    "holidayBookings",
                    listOf("userId" to listOf("u1", "a", "b", "c", "d", "e", "sam@x.test"), "operativeId" to listOf("u1", "a", "b", "c", "d", "e")),
                ),
                PlannedQuery.AnyOf("holidayBookings", listOf("userId" to listOf("f", "g"), "operativeId" to listOf("f", "g"))),
            ),
            engine.leaveQueryPlan(viewer("operative"), listOf("a", "b", "c", "d", "e", "f", "g"), null, operativeOwnLeave = true)?.queries,
        )
    }

    @Test fun readEachKeepsOrderAcrossTripsAndDropsRefusedDocuments() = runTest {
        // 251 documents: two trips of READ_EACH_PER_TRIP. The empty one is refused by the reader (null) and left out.
        val documents = (0..250).map { StoredDocument("g$it", objOf("""{"name":"Person $it"}""")) } + StoredDocument("g-empty", objOf("{}"))
        val rows = answered(engine.readEach("parseManagerDocument", documents))
        assertEquals(251, rows.size)
        assertEquals((0..250).map { "g$it" }, rows.map { (it["id"] as JsonPrimitive).content })
        assertEquals(emptyList<JsonObject>(), engine.readEach("parseManagerDocument", emptyList()))
        // Trailing arguments go after the id and data: 20:00 UTC on 8 Dec is the 8th in London, the 9th in Sydney.
        val late = listOf(StoredDocument("s1", objOf("""{"subcontractorId":"c1","projectId":"j1","date":{"seconds":1796760000,"nanoseconds":0}}""")))
        assertEquals(
            listOf("2026-12-08", "2026-12-09"),
            listOf("Europe/London", "Australia/Sydney").map { zone ->
                (answered(engine.readEach("parseSubcontractorBookingDocument", late, listOf(objOf("""{"timeZone":"$zone"}""")))).single()["dayKey"] as JsonPrimitive).content
            },
        )
    }

    @Test fun labourAndManagerBookingsKeepOnlyReadableRows() = runTest {
        val labour = listOf(
            StoredDocument(
                "b1",
                objOf(
                    """{"operativeID":"op7","projectId":"j1","date":{"seconds":1796724000,"nanoseconds":0},"status":"confirmed","timeSlot":"AM",
                        "bookedBy":"boss","notes":"n","workStartTime":"07:30","otMultiplierOverride":2,"jobCollection":"smallWorks"}""",
                ),
            ),
            StoredDocument("b2", objOf("""{"projectId":"j1"}""")),
        )
        assertEquals(
            objsOf(
                """[{"id":"b1","operativeId":"op7","projectId":"j1","dateMs":1796724000000,"timeSlot":"AM","status":"Confirmed","bookedBy":"boss",
                     "notes":"n","isBreakRemoved":false,"operativeIdIsUuid":false,"projectIdIsUuid":false,"workStartTime":"07:30",
                     "otMultiplierOverride":2,"jobCollection":"smallWorks"}]""",
            ),
            engine.parseBookings(labour, zone),
        )
        val site = listOf(
            StoredDocument("m1", objOf("""{"userId":"boss","date":{"seconds":1796724000,"nanoseconds":0},"timeSlot":"FULL DAY","locationType":"project","locationId":"j1"}""")),
            StoredDocument("m2", objOf("""{"userId":"boss","date":{"seconds":1796724000,"nanoseconds":0},"timeSlot":"PM","locationType":"moon"}""")),
            StoredDocument("m3", objOf("""{"userId":"boss"}""")),
        )
        assertEquals(
            objsOf(
                """[{"id":"m1","userId":"boss","dateMs":1796724000000,"timeSlot":"FULL_DAY","locationType":"project","isBreakRemoved":false,
                     "locationId":"j1","jobCollection":"projects"},
                    {"id":"m2","userId":"boss","dateMs":1796724000000,"timeSlot":"PM","locationType":"project","isBreakRemoved":false,
                     "jobCollection":"projects"}]""",
            ),
            engine.parseManagerSiteBookings(site, zone),
        )
    }

    @Test fun subcontractorsAndTheirBookingsAreRead() = runTest {
        assertEquals(
            objsOf(
                """[{"id":"s1","subcontractorId":"c1","projectId":"j1","dateMs":1796724000000,"dayKey":"2026-12-08","timeSlot":"FULL DAY",
                     "workStartTime":null,"workEndTime":null,"isBreakRemoved":false,"bookedBy":"boss","status":"Confirmed","bookedContactIds":["k1"],
                     "bookedOperativeNames":["Ann"],"createdAtMs":null,"updatedAtMs":null,"jobCollection":null,"idsAreUuid":false}]""",
            ),
            engine.parseSubcontractorBookings(
                listOf(
                    StoredDocument(
                        "s1",
                        objOf(
                            """{"subcontractorId":"c1","projectId":"j1","date":{"seconds":1796724000,"nanoseconds":0},"bookedContactIds":["k1"],
                                "bookedOperativeNames":["Ann"],"bookedBy":"boss"}""",
                        ),
                    ),
                    StoredDocument("s2", objOf("""{"subcontractorId":"c1","date":{"seconds":1796724000,"nanoseconds":0}}""")),
                ),
                zone,
            ),
        )
        assertEquals(
            objsOf(
                """[{"id":"c1","name":"Sparks Ltd","subcontractorType":"Electrical","website":"https://sparks.test","address":null,
                     "contacts":[{"id":"k1","idStored":true,"name":"Ann","email":"ann@sparks.test","contactNumber":"","position":"Installer",
                       "tradeType":null,"createdAtMs":null},
                      {"id":"BBE701E5-C51D-8DFF-A63A-4557713D3455","idStored":false,"name":"Bob","email":"","contactNumber":"",
                       "position":"Installer","tradeType":null,"createdAtMs":null}],
                     "createdAtMs":1796515200000,"updatedAtMs":1796515200000}]""",
            ),
            engine.parseSubcontractors(
                listOf(
                    StoredDocument(
                        "c1",
                        objOf(
                            """{"name":"Sparks Ltd","subcontractorType":"Electrical","website":"https://sparks.test",
                                "contacts":[{"id":"k1","name":"Ann","email":"ann@sparks.test"},{"name":""},{"name":"Bob"}],
                                "createdAt":{"seconds":1796515200,"nanoseconds":0}}""",
                        ),
                    ),
                    StoredDocument("c2", objOf("""{"name":"No type"}""")),
                ),
            ),
        )
    }

    @Test fun jobsAreReadForTheirCollection() = runTest {
        val jobs = answered(
            engine.parseJobs(
                listOf(
                    StoredDocument(
                        "j1",
                        objOf(
                            """{"jobNumber":1042,"siteName":"High St","addressLine1":"1 High St","townCity":"Leeds","postcode":"LS1 1AA",
                                "client":{"name":"Acme"},"startDate":{"seconds":1796601600,"nanoseconds":0},"managerIds":["boss"],"isLive":false,
                                "latitude":53.8,"longitude":-1.55}""",
                        ),
                    ),
                ),
                "smallWorks",
                zone,
            ),
        )
        assertEquals(
            objsOf(
                """[{"id":"j1","kind":"smallWork","collection":"smallWorks","jobNumber":"1042","siteName":"High St","addressLine1":"1 High St",
                     "addressLine2":null,"townCity":"Leeds","postcode":"LS1 1AA","siteAddress":"1 High St, Leeds, LS1 1AA",
                     "client":{"id":"4AB134C7-8002-8C29-8266-0B7170CC9097","idStored":false,"name":"Acme","email":null,"phone":null},
                     "startMs":1796601600000,"startDayKey":"2026-12-07","endMs":1796601600000,"endDayKey":"2026-12-07","jobType":"",
                     "customJobType":null,"managerName":null,"managerId":"boss","managerIds":["boss"],"managerUserIds":[],"isLive":false,
                     "description":null,"notes":null,"latitude":53.8,"longitude":-1.55,"usesMapPinForLocation":false,
                     "hiddenOperativeUserIds":[],"status":null,"organizationId":null,"createdAtMs":null,"updatedAtMs":null}]""",
            ),
            jobs,
        )
        assertEquals(
            objsOf(
                """[{"id":"j2","kind":"project","collection":"projects","jobNumber":"","siteName":"","addressLine1":"","addressLine2":null,
                     "townCity":"","postcode":"","siteAddress":"","client":{"id":"","idStored":false,"name":"","email":null,"phone":null},
                     "startMs":null,"startDayKey":null,"endMs":null,"endDayKey":null,"jobType":"","customJobType":null,"managerName":null,
                     "managerId":null,"managerIds":[],"managerUserIds":[],"isLive":true,"description":null,"notes":null,"latitude":null,
                     "longitude":null,"usesMapPinForLocation":false,"hiddenOperativeUserIds":[],"status":null,"organizationId":null,
                     "createdAtMs":null,"updatedAtMs":null}]""",
            ),
            engine.parseJobs(listOf(StoredDocument("j2", objOf("{}"))), "projects", zone),
        )
    }

    @Test fun operativesManagersAndLeaveAreRead() = runTest {
        assertEquals(
            objsOf(
                """[{"id":"o1","firstName":"Ollie","lastName":"Op","name":"Ollie Op","email":"Ollie@X.test","emailKey":"ollie@x.test","phone":null,
                     "linkedUserId":null,"startDayKey":"2026-01-05","startDateMs":1767614400000,"skills":["Tiling"],"qualifications":[],
                     "qualificationExpiryDates":{},"qualificationCertificateURLs":{},"isActive":false,"payBasis":null,"dayRate":null,
                     "hourlyRate":null,"currencySymbol":null,"notes":null,"tradeTypePreset":null,"tradeTypeCustom":null,"organizationId":null,
                     "createdAtMs":null,"updatedAtMs":null,"isPlaceholder":false}]""",
            ),
            engine.parseOperatives(
                listOf(
                    StoredDocument("o1", objOf("""{"name":"Ollie Op","email":"Ollie@X.test","startDate":"2026-01-05","skills":["Tiling"],"isActive":false}""")),
                    StoredDocument("o2", objOf("""{"phone":"0123"}""")),
                ),
                zone,
            ),
        )
        assertEquals(
            objsOf(
                """[{"id":"g1","firstName":"Lee","lastName":"Boss","name":"Lee Boss","email":"Lee@X.test","emailKey":"lee@x.test","mobile":"07700",
                     "phone":"07700","linkedUserId":null,"department":"Ops","isActive":true,"payBasis":null,"dayRate":null,"hourlyRate":null,
                     "notes":null,"tradeTypePreset":null,"tradeTypeCustom":null,"organizationId":null,"createdAtMs":null,"updatedAtMs":null,
                     "isPlaceholder":false}]""",
            ),
            engine.parseManagers(
                listOf(
                    StoredDocument("g1", objOf("""{"name":"Lee Boss","email":"Lee@X.test","mobile":"07700","department":"Ops"}""")),
                    StoredDocument("g2", objOf("{}")),
                ),
            ),
        )
        assertEquals(
            objsOf(
                """[{"id":"h1","userId":"sam","operativeId":null,"startDayKey":"2026-12-07","endDayKey":"2026-12-09","timeSlot":"FULL DAY",
                     "status":"approved","approved":true,"approvedByUserId":null,"cancellationRequested":false,
                     "cancellationRequestedByUserId":null,"decisionNote":null}]""",
            ),
            engine.parseHolidays(
                listOf(
                    StoredDocument(
                        "h1",
                        objOf(
                            """{"userId":"sam","startDate":{"seconds":1796601600,"nanoseconds":0},"endDate":{"seconds":1796774400,"nanoseconds":0},
                                "status":"approved","timeSlot":"FULL DAY"}""",
                        ),
                    ),
                    StoredDocument("h2", objOf("{}")),
                ),
                zone,
            ),
        )
        assertEquals(emptyList<JsonObject>(), engine.parseHolidays(emptyList(), zone))
    }

    /**
     * Known issues #824 and #827, answered by the rulebook (1.190.0, P786): a date stored in nanoseconds is one no calendar
     * has, and every reader takes it as no date, so a list is read past it. A task or a job stays without that date; leave, a
     * booking and a pay rate, which are nothing without their day, are left out. Then no figure may be worked out from them:
     * `recordDatesOffCalendar` says so of the same stored records.
     */
    @Test fun aDateNoCalendarHasNeverStopsAListAndIsNeverAFigure() = runTest {
        fun rows(fields: (String) -> String) =
            listOf("r1" to "1796601600000", "r2" to "1796601600000000000").map { (id, date) -> StoredDocument(id, objOf(fields(date))) }
        fun List<JsonObject>?.ids() = answered(this).map { (it["id"] as JsonPrimitive).content }
        val tasks = engine.parseTasks(rows { """{"title":"Task","projectId":"p","dueDate":$it}""" }, zone)
        assertEquals(listOf("r1", "r2"), tasks.ids())
        assertEquals(listOf(false, true), tasks!!.map { it["dueDateMs"] == null || it["dueDateMs"] == JsonNull })
        assertEquals(listOf("r1", "r2"), engine.parseJobs(rows { """{"siteName":"Site","startDate":$it}""" }, "projects", zone).ids())
        val figures = mapOf(
            "bookings" to rows { """{"operativeId":"sam","projectId":"p","date":$it,"status":"Confirmed","timeSlot":"FULL DAY"}""" },
            "holidayBookings" to rows { """{"userId":"sam","startDate":$it,"endDate":$it,"status":"approved"}""" },
            "operativeDayRateHistory" to rows { """{"userId":"sam","effectiveAt":$it,"dayRate":200}""" },
        )
        assertEquals(listOf("r1"), engine.parseBookings(figures.getValue("bookings"), zone).ids())
        assertEquals(listOf("r1"), engine.parseHolidays(figures.getValue("holidayBookings"), zone).ids())
        assertEquals(listOf("r1"), engine.parsePayRateHistoryDocuments(figures.getValue("operativeDayRateHistory"), zone).ids())
        for ((collection, records) in figures) {
            assertEquals(collection, listOf(false, true), engine.recordDatesOffCalendarEach(collection, records))
            assertEquals(collection, true, engine.recordDatesOffCalendar(collection, records))
        }
    }
}
