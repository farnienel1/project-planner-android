package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** Legal pack wrappers (LegalRules.kt) against the real packed rulebook; expected values are node's answers. */
@RunWith(AndroidJUnit4::class)
class LegalRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun acceptanceIsNeededUntilTheCurrentVersionIsAccepted() = runTest {
        assertEquals(true, engine.legalPackNeedsAcceptance(null, null, "2026-01"))
        assertEquals(true, engine.legalPackNeedsAcceptance(true, "2025-06", "2026-01"))
        assertEquals(false, engine.legalPackNeedsAcceptance(true, "2026-01", "2026-01"))
    }

    @Test fun theAcceptanceWriteCarriesTheTokenAndAndroidMetadata() = runTest {
        assertEquals(
            objOf(
                """{"policyAccepted":true,"policyAcceptedAt":"__legalPackAcceptedAt__","legalPackVersion":"2026-01",
                    "legalPackAcceptedAt":"__legalPackAcceptedAt__","updatedBy":"u1","updatedFrom":"android"}""",
            ),
            engine.legalPackAcceptanceWriteFields("u1", "2026-01"),
        )
        assertNull(engine.legalPackAcceptanceWriteFields(" ", "2026-01"))
    }
}
