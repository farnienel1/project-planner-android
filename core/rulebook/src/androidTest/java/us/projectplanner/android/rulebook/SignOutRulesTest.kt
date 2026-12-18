package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The sign-out question's words (web P38, RULEBOOK §36) against the real packed rulebook. Expected values are node's
 * answers at rulebook 1.125.0, and iOS `SignOutConfirmation.swift`'s Swift words, word for word.
 */
@RunWith(AndroidJUnit4::class)
class SignOutRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun nothingWaitingAsksAreYouSure() = runTest {
        assertEquals(
            SignOutConfirmationText("Sign Out", "Are you sure you want to sign out?", pending = false, buttons = listOf("Cancel", "Sign Out")),
            engine.signOutConfirmationText(pendingCount = 0, siteAuditDraftCount = 0),
        )
    }

    /** The screen binds actions by position: [0] Sync now, [1] Sign out anyway, [2] Cancel; [0] Cancel, [1] Sign Out. */
    @Test fun theButtonsComeInTheOrderTheScreenBindsThem() = runTest {
        assertEquals(listOf("Sync now", "Sign out anyway", "Cancel"), engine.signOutConfirmationText(pendingCount = 2, siteAuditDraftCount = 0)?.buttons)
        assertEquals(listOf("Cancel", "Sign Out"), engine.signOutConfirmationText(pendingCount = 0, siteAuditDraftCount = 0)?.buttons)
    }

    @Test fun changesWaitingAreCountedAsItOrThem() = runTest {
        val buttons = listOf("Sync now", "Sign out anyway", "Cancel")
        assertEquals(
            SignOutConfirmationText("Changes waiting to sync", "You have 1 change waiting to sync. Signing out will discard it.", true, buttons),
            engine.signOutConfirmationText(pendingCount = 1, siteAuditDraftCount = 0),
        )
        assertEquals(
            SignOutConfirmationText("Changes waiting to sync", "You have 3 changes waiting to sync. Signing out will discard them.", true, buttons),
            engine.signOutConfirmationText(pendingCount = 3, siteAuditDraftCount = 0),
        )
    }

    /** Android keeps no site audit drafts on the phone and passes 0; the rule still adds iOS's line for drafts. */
    @Test fun draftsAddTheirLineAfterABlankLine() = runTest {
        assertEquals(
            "Are you sure you want to sign out?\n\nYour 2 site audit drafts on this phone will be deleted.",
            engine.signOutConfirmationText(pendingCount = 0, siteAuditDraftCount = 2)?.message,
        )
    }

    @Test fun finishingSyncIsTheRulebooksWords() = runTest {
        assertEquals("Finishing sync…", engine.signOutFinishingSyncText())
    }
}
