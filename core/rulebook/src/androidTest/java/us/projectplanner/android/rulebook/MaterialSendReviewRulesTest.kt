package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The quote and order send wrappers (MaterialSendReviewRules.kt, parity A49, RULEBOOK 1.135.0 "Sending a quote or an
 * order", P400 / P401) answer from the real packed rulebook: one wholesaler per order (`materialOrderWholesalerCheck`,
 * `MATERIAL_ORDER_ONE_WHOLESALER_TITLE` / `_MESSAGE`), the resend review (`partitionMaterialsForResend`,
 * `resendHeadline`, `resendSubheadline`, `MATERIAL_RESEND_REVIEW_COPY`). iOS twin: `MaterialsSendListSheet.beginSend`
 * and `MaterialsResendIncludeExcludeSheet`, whose Swift words these pin.
 */
@RunWith(AndroidJUnit4::class)
class MaterialSendReviewRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun anOrderGoesToOneWholesalerOnly() = runTest {
        assertEquals(MaterialWholesalerCheck(true, null), engine.materialOrderWholesalerCheck("order", listOf("w1")))
        // Ids are trimmed and compared without case; blanks are ignored.
        assertEquals(MaterialWholesalerCheck(true, null), engine.materialOrderWholesalerCheck("order", listOf("w1", " W1 ", "")))
        assertEquals(
            MaterialWholesalerCheck(false, "Orders can only go to one wholesaler at a time."),
            engine.materialOrderWholesalerCheck("order", listOf("w1", "w2")),
        )
        // One-off addresses only (no wholesaler) and any quote are fine.
        assertEquals(MaterialWholesalerCheck(true, null), engine.materialOrderWholesalerCheck("order", emptyList()))
        assertEquals(MaterialWholesalerCheck(true, null), engine.materialOrderWholesalerCheck("quote", listOf("w1", "w2")))
        assertEquals("Multiple wholesalers", engine.materialOrderOneWholesalerTitle())
        assertEquals("Orders can only go to one wholesaler at a time.", engine.materialOrderOneWholesalerMessage())
    }

    @Test fun theResendReviewSplitsTheTickedLines() = runTest {
        val lines = listOf(ResendLine("m1", "draft"), ResendLine("m2", "ordered"), ResendLine("m3", "Sent for quote"), ResendLine("m4", "something"))
        assertEquals(
            ResendPartition(alreadyQuoted = listOf("m3"), alreadyOrdered = listOf("m2"), fresh = listOf("m1", "m4"), needsDialog = true),
            engine.partitionMaterialsForResend(lines, "order"),
        )
        // A quote asks only when a line was already sent for quote.
        assertEquals(true, engine.partitionMaterialsForResend(lines, "quote")?.needsDialog)
        assertEquals(false, engine.partitionMaterialsForResend(listOf(ResendLine("m1", "draft"), ResendLine("m2", "ordered")), "quote")?.needsDialog)
        // An order asks when a line was ordered; new lines only go straight away.
        assertEquals(true, engine.partitionMaterialsForResend(listOf(ResendLine("m2", "order_placed")), "order")?.needsDialog)
        val fresh = engine.partitionMaterialsForResend(listOf(ResendLine("m1", null)), "order")!!
        assertFalse(fresh.needsDialog)
        assertEquals(listOf("m1"), fresh.fresh)
    }

    @Test fun theReviewSpeaksInTheIPhonesWords() = runTest {
        assertEquals("Some items on this list have already been ordered", engine.resendHeadline(0, 1))
        assertEquals("Some items on this list have already been sent for quote", engine.resendHeadline(2, 0))
        assertEquals("Some items have been quoted and some have been ordered", engine.resendHeadline(1, 1))
        assertEquals("Choose which previously sent items to include in this order.", engine.resendSubheadline("order"))
        assertEquals("Choose which previously sent items to include in this quote request.", engine.resendSubheadline("quote"))
        val copy = engine.materialResendReviewCopy()!!
        assertEquals(
            ResendReviewCopy(
                title = "Review materials",
                alreadyQuotedTitle = "Already sent for quote",
                alreadyOrderedTitle = "Already ordered",
                newItemsTitle = "New items",
                excludeHint = "Tap the red \u00D7 to exclude an item from this send.",
                cancelLabel = "Cancel",
                continueLabel = "Continue",
            ),
            copy,
        )
    }
}
