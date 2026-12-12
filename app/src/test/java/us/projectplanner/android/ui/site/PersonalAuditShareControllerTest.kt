package us.projectplanner.android.ui.site

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.ui.pay.claims.AuditCopyMade
import java.io.File

/**
 * Share PDF on a personal site audit's page (parity A53, wave 7 slice 1; iOS `PersonalSiteAuditDetailView.share`):
 * "Making PDF…" while the frozen copy is drawn, the file handed to the share sheet once, "Couldn't load the rules — try
 * again" with Try again when `personalSiteAuditPdfRows` had no answer, and "The PDF could not be made." otherwise.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PersonalAuditShareControllerTest {
    private val audit = JsonObject(mapOf("id" to JsonPrimitive("pa1")))

    @Test
    fun theDrawnCopyIsSharedOnce() = runTest {
        val gate = CompletableDeferred<Unit>()
        val file = File("copy.pdf")
        val made = mutableListOf<JsonObject>()
        val c = PersonalAuditShareController(this) { made += it; gate.await(); AuditCopyMade.Made(file) }
        c.share(audit)
        advanceUntilIdle()
        assertTrue(c.ui.value.busy)
        // A second press while busy does nothing.
        c.share(audit)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(audit), made)
        assertEquals(file, c.ui.value.share)
        assertFalse(c.ui.value.busy)
        c.shared()
        assertNull(c.ui.value.share)
    }

    @Test
    fun noRulebookAnswerOffersTryAgain() = runTest {
        var answer: AuditCopyMade = AuditCopyMade.RulesUnavailable
        val c = PersonalAuditShareController(this) { answer }
        c.share(audit)
        advanceUntilIdle()
        assertTrue(c.ui.value.rulesUnavailable)
        assertNull(c.ui.value.share)
        answer = AuditCopyMade.Made(File("copy.pdf"))
        c.retry()
        advanceUntilIdle()
        assertFalse(c.ui.value.rulesUnavailable)
        assertEquals(File("copy.pdf"), c.ui.value.share)
    }

    @Test
    fun aCopyThatCannotBeDrawnSaysSo() = runTest {
        val c = PersonalAuditShareController(this) { AuditCopyMade.Failed }
        c.share(audit)
        advanceUntilIdle()
        assertTrue(c.ui.value.failed)
        assertNull(c.ui.value.share)
    }
}
