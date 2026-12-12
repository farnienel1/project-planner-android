package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Job page wrappers (JobDetailRules.kt) against the real packed rulebook; expected values are node's answers. */
@RunWith(AndroidJUnit4::class)
class JobDetailRulesTest {
    private val engine get() = TestEngine.engine
    private val manager = objOf("""{"isSuperAdmin":false,"isAdmin":false,"isManager":true,"isOperativeMode":false}""")

    @Test fun badgesCountTentativeOpenTasksAndPeopleOnTheJob() = runTest {
        val input = objOf(
            """{"jobId":"j1","people":[],"managerSiteBookings":[],
                "bookings":[{"projectId":"j1","status":"Tentative","operativeId":"a"},{"projectId":"j1","status":"Confirmed","operativeId":"b"},
                            {"projectId":"j1","status":"Cancelled","operativeId":"c"},{"projectId":"j2","status":"Tentative","operativeId":"d"}],
                "subcontractorBookings":[{"projectId":"j1","status":"Confirmed","subcontractorId":"f1"}],
                "tasks":[{"projectId":"j1","status":"Open"},{"projectId":"j1","status":"Completed"}]}""",
        )
        assertEquals(mapOf("tentativeBookings" to 1, "openTasks" to 1, "activeUsers" to 3), engine.jobTileBadges(input))
    }

    @Test fun operativesCannotSchedule() = runTest {
        assertEquals(false, engine.canScheduleOperatives(objOf("""{"role":"operative"}""")))
        assertEquals(true, engine.canScheduleOperatives(objOf("""{"role":"manager"}""")))
        assertEquals(false, engine.canScheduleOperatives(objOf("""{"role":"manager","operativeMode":true}""")))
    }

    @Test fun aManagerCreatesOnlyTheKindTheirToggleAllows() = runTest {
        val viewer = objOf("""{"role":$manager,"toggles":{"projects":true,"smallWorks":false}}""")
        assertEquals(true, engine.canCreateJob(viewer, "projects"))
        assertEquals(false, engine.canCreateJob(viewer, "smallWorks"))
        assertEquals(true, engine.canCreateJob(objOf("""{"role":{"isAdmin":true}}"""), "smallWorks"))
    }

    @Test fun variationsAreForStaffOutsideOperativeMode() = runTest {
        assertEquals(true, engine.canSeeVariations(manager))
        assertEquals(false, engine.canSeeVariations(objOf("""{"isSuperAdmin":false,"isAdmin":false,"isManager":true,"isOperativeMode":true}""")))
    }

    @Test fun theJobTypePillPrefersTheCustomTypeThenTheStoredOneThenTheCollection() = runTest {
        assertEquals("Small Works", engine.jobTypeDisplayName(objOf("""{"jobType":"","customJobType":""}"""), "smallWorks"))
        assertEquals("CAT A", engine.jobTypeDisplayName(objOf("{}"), "projects"))
        assertEquals("Fit-out", engine.jobTypeDisplayName(objOf("""{"jobType":"CAT B","customJobType":"  Fit-out "}"""), "projects"))
        assertEquals("CAT B", engine.jobTypeDisplayName(objOf("""{"jobType":"cat b"}"""), "projects"))
    }
}
