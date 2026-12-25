package us.projectplanner.android.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Two new site audits in a row (parity A53). A page's view model is found by [Page.encode] and lives as long as the session,
 * so the second page must not be the first one again: it would open on the first audit's "Audit submitted".
 */
class NewSiteAuditPageTest {
    private val stack = mutableListOf<Page>()
    private val nav = Navigator(stack, selectTab = {}, forget = {})

    /** Opens one, closes it (Submit, then Done), opens the next: the two pages. */
    private fun twoInARow(open: () -> Unit): List<Page> = List(2) { open(); stack.last().also { nav.back() } }

    @Test fun twoInARowFromTheHubAreTwoForms() {
        val (first, second) = twoInARow { nav.openNewSiteAudit() }
        assertEquals(Routes.SITE_AUDIT_CREATE, second.route)
        assertNotEquals(first.encode(), second.encode())
        assertNull(second.arg("job"))
        assertNull(second.arg("draft"))
    }

    @Test fun twoInARowFromAJobAreTwoFormsOnThatJob() {
        val (first, second) = twoInARow { nav.openNewSiteAudit("p1", "smallWorks") }
        assertNotEquals(first.encode(), second.encode())
        assertEquals(listOf("p1", "p1"), listOf(first, second).map { it.arg("job") })
        assertEquals("smallWorks", second.arg("kind"))
        // The same form after a rotation or a saved page stack.
        assertEquals(second, Page.decode(second.encode()))
    }

    /** Changed twice: the second form opens the audit as it is stored by then, not on the first one's "Audit updated". */
    @Test fun twoChangesOfOneAuditAreTwoForms() {
        val (first, second) = twoInARow { nav.openSiteAuditChange("a1", "projects") }
        assertEquals(Routes.SITE_AUDIT_CREATE, second.route)
        assertNotEquals(first.encode(), second.encode())
        assertEquals(listOf("a1", "projects"), listOf(second.arg("audit"), second.arg("kind")))
    }
}
