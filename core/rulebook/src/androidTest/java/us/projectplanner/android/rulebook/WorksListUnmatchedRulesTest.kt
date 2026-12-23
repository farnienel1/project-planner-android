package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * "Jobs couldn't be matched to you" (WorksListRules.kt, RULEBOOK 1.137.0 P330) from the real packed rulebook. Expected
 * values were taken with node from the packed 1.139.0 script for the same inputs.
 */
@RunWith(AndroidJUnit4::class)
class WorksListUnmatchedRulesTest {
    private val engine get() = TestEngine.engine

    private val viewer = objOf("""{"ids":["u1"],"email":"op@x.test","role":{"isOperativeMode":true}}""")

    @Test fun anOperativeWithNoRowOfTheirsWhileJobsExist() = runTest {
        assertEquals(true, engine.worksListUnmatchedOperative(viewer, emptyList(), 2))
        // A placeholder row never counts.
        assertEquals(true, engine.worksListUnmatchedOperative(viewer, objsOf("""[{"id":"OP1","email":"op@x.test","name":"Placeholder"}]"""), 2))
    }

    @Test fun aRowByEmailOrByOneOfTheirIdsMatches() = runTest {
        // Inactive rows count; the email is trimmed and compared without case.
        assertEquals(false, engine.worksListUnmatchedOperative(viewer, objsOf("""[{"id":"OP1","email":" OP@x.test ","isActive":false}]"""), 2))
        // Owner 21 Dec: also by the other ids (the iPhone matched by email only).
        assertEquals(false, engine.worksListUnmatchedOperative(viewer, objsOf("""[{"id":"U1","email":"other@x.test"}]"""), 2))
    }

    @Test fun noJobsOrNotAnOperativeIsNeverUnmatched() = runTest {
        assertEquals(false, engine.worksListUnmatchedOperative(viewer, emptyList(), 0))
        val manager = objOf("""{"ids":["u1"],"email":"op@x.test","role":{"isOperativeMode":false}}""")
        assertEquals(false, engine.worksListUnmatchedOperative(manager, emptyList(), 2))
    }

    @Test fun theWords() = runTest {
        assertEquals(
            WorksListUnmatchedWords(
                "Jobs couldn\u2019t be matched to you",
                "Your account isn\u2019t matched to an operative record yet, so assigned jobs can\u2019t be listed. Pull to refresh, or ask an admin to check the email on your operative profile.",
                "Retry",
            ),
            engine.worksListUnmatchedWords(),
        )
    }
}
