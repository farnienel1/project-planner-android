package us.projectplanner.android.ui.orgsettings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which stored logo is a PDF (iOS `CompanyLogoPreviewKind.isPDF`): its path's ending, not what follows the "?". */
class StoredLogoKindTest {
    @Test fun aPdfIsKnownByItsPath() {
        assertTrue(isPdfLogo("https://files.test/v0/b/x/o/organizations%2Forg%2Fbranding%2Fcompany_logo%2F1.pdf?alt=media&token=t"))
        assertTrue(isPdfLogo("https://files.test/LOGO.PDF"))
        assertFalse(isPdfLogo("https://files.test/o/branding%2F1.png?alt=media&name=a.pdf"))
        assertFalse(isPdfLogo("https://files.test/pdf"))
        assertFalse(isPdfLogo("not a link .pdf"))
    }
}
