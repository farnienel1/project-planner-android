package us.projectplanner.android.ui.warnings

import org.junit.Assert.assertEquals
import org.junit.Test

/** The "Details: …" line under "Couldn't load the rules — try again" wraps between words, never inside a name. */
class WarningsFailureDetailTest {
    @Test fun developerNamesAreSplitIntoWords() {
        assertEquals(
            "approvals (warning resolutions / accepted booking clashes read)",
            failureDetailWords("approvals (warningResolutions / acceptedBookingClashes read)"),
        )
        assertEquals("warning lookahead fallback notice", failureDetailWords("warningLookaheadFallbackNotice"))
        assertEquals("can view staff warnings", failureDetailWords(WarningsDiagnostics.GATE))
    }

    @Test fun plainWordsStayAsTheyAre() {
        assertEquals("organisation document", failureDetailWords("organisation document"))
        assertEquals("manager bookings days", failureDetailWords("manager bookings days"))
    }
}
