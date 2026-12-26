package us.projectplanner.android.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.CompanyToDelete
import us.projectplanner.android.data.DeletionOutcome
import us.projectplanner.android.data.DeletionStart
import us.projectplanner.android.data.SuperAdminChange
import us.projectplanner.android.data.SuperAdminSuccessor

/** The Delete my account page's state (A22) as iOS `DeleteMyAccountView` changes it. */
class DeleteAccountFormTest {
    private val acme = CompanyToDelete("o1", "Acme Build")

    @Test fun theButtonWaitsForTheRulebooksAnswer() {
        assertFalse(DeleteAccountForm().canPress)
        assertTrue(DeleteAccountForm().withStart(DeletionStart.Delete).canPress)
    }

    @Test fun aHandoverHidesTheButton() {
        val form = DeleteAccountForm().withStart(DeletionStart.Handover("Hand over."))
        assertEquals("Hand over.", form.handover)
        assertFalse(form.showsDelete)
        assertFalse(form.canPress)
    }

    @Test fun noRulesMeansNoButton() {
        val form = DeleteAccountForm().withStart(DeletionStart.RulesUnavailable)
        assertTrue(form.rulesUnavailable)
        assertFalse(form.canPress)
    }

    /** Known issue #792: Try again's answer takes the words away and leaves what the page would have opened with. */
    @Test fun theWordsGoOnceTheAnswerComes() {
        val waiting = DeleteAccountForm().withStart(DeletionStart.RulesUnavailable)
        for (answer in listOf(DeletionStart.Delete, DeletionStart.WithCompany("Also the organisation.", acme), DeletionStart.Handover("Make another admin the super admin."))) {
            val form = waiting.withStart(answer)
            assertFalse("$answer", form.rulesUnavailable)
            assertEquals(DeleteAccountForm().withStart(answer), form)
        }
        assertTrue(waiting.withStart(DeletionStart.Delete).canPress)
    }

    @Test fun theOnlyMemberIsAskedForTheCompanyOnce() {
        val form = DeleteAccountForm().withStart(DeletionStart.WithCompany("Also the organisation.", acme)).withStart(DeletionStart.WithCompany("x", acme))
        assertEquals(listOf(acme), form.companies)
    }

    @Test fun aRefusalStaysOnThePage() {
        val form = DeleteAccountForm().withStart(DeletionStart.Delete).copy(deleting = true).after(DeletionOutcome.Refused("That password was not accepted."))
        assertEquals("That password was not accepted.", form.message)
        assertFalse(form.deleting)
        assertTrue(form.canPress)
    }

    @Test fun theServersHandoverReplacesTheMessageAndHidesTheButton() {
        val form = DeleteAccountForm().withStart(DeletionStart.Delete).copy(message = "old").after(DeletionOutcome.Handover("Hand over."))
        assertNull(form.message)
        assertEquals("Hand over.", form.handover)
        assertFalse(form.showsDelete)
    }

    @Test fun theServersCompaniesAreAddedOnce() {
        val other = CompanyToDelete("o2", "Second Co")
        val form = DeleteAccountForm().withStart(DeletionStart.WithCompany("Also the organisation.", acme))
            .after(DeletionOutcome.CompanyNamesNeeded("Type the names.", listOf(acme, other)))
        assertEquals(listOf(acme, other), form.companies)
        assertEquals("Type the names.", form.message)
        assertEquals("Also the organisation.", form.companyMessage)
    }

    @Test fun noRulesOnAPressKeepsTheButton() {
        val form = DeleteAccountForm().withStart(DeletionStart.Delete).after(DeletionOutcome.RulesUnavailable)
        assertTrue(form.pressRulesUnavailable)
        assertTrue(form.canPress)
        assertFalse(form.after(DeletionOutcome.Refused("x")).pressRulesUnavailable)
    }

    private val change = SuperAdminChange(listOf(SuperAdminSuccessor("b1", "Bea Boss", "bea@x.test")), "Nobody yet.", "SUBTITLE")

    /** Handed over: the sentence and the choice go, the button comes, and what was typed stays. */
    @Test fun afterTheHandoverTheButtonComes() {
        val asked = DeleteAccountForm().withStart(DeletionStart.Handover("Hand over.", change)).copy(password = "secret-1")
        assertTrue(asked.offersSuperAdmin)
        assertFalse(asked.canPress)
        val done = asked.withStart(DeletionStart.Delete)
        assertNull(done.handover)
        assertFalse(done.offersSuperAdmin)
        assertTrue(done.canPress)
        assertEquals("secret-1", done.password)
        // Everybody else left meanwhile: the company goes with the account, so its name is asked for.
        val alone = asked.withStart(DeletionStart.WithCompany("Also the organisation.", acme))
        assertNull(alone.handover)
        assertEquals(listOf(acme), alone.companies)
        assertTrue(alone.canPress)
    }

    /** While it is sent, or nobody knows whether it was, the account cannot be deleted nor another one chosen. */
    @Test fun whileTheHandoverIsNotKnownNothingCanBePressed() {
        val asked = DeleteAccountForm().withStart(DeletionStart.Handover("Hand over.", change))
        assertFalse(asked.copy(passing = PassingOn(unsure = true)).offersSuperAdmin)
        val free = DeleteAccountForm().withStart(DeletionStart.Delete)
        assertFalse(free.copy(passing = PassingOn(busy = true)).canPress)
        assertFalse(free.copy(passing = PassingOn(unsure = true)).canPress)
    }

    /** This company was handed over, and the server names another one of theirs: that one's name, and no choice made here. */
    @Test fun anotherCompanyToHandOverIsNamed() {
        val form = DeleteAccountForm("o1").withStart(DeletionStart.Handover("Hand over.", change)).withStart(DeletionStart.Delete)
        val named = form.after(DeletionOutcome.Handover("Hand over.", "o2", "Second Co"))
        assertEquals("Second Co", named.handoverElsewhere)
        assertFalse(named.offersSuperAdmin || named.canPress)
        assertEquals("a company without a name is still another one", "", form.after(DeletionOutcome.Handover("Hand over.", "o2")).handoverElsewhere)
        assertEquals("at a gate no company is open", "Acme Build", DeleteAccountForm().withStart(DeletionStart.Delete).after(DeletionOutcome.Handover("Hand over.", "o1", "Acme Build")).handoverElsewhere)
        val here = form.after(DeletionOutcome.Handover("Hand over.", "O1", "Acme Build"))
        assertNull("this one is handed over on the page", here.handoverElsewhere)
        assertNull("not known which: the sentence alone", form.after(DeletionOutcome.Handover("Hand over.")).handoverElsewhere)
        assertNull(named.withStart(DeletionStart.Delete).handoverElsewhere)
    }

    /** It began as the only member's page; others joined, so it is handed over: nothing says any more that the company goes too. */
    @Test fun aCompanyHandedOverIsNoLongerDeletedWithTheAccount() {
        val other = CompanyToDelete("o2", "Second Co")
        val began = DeleteAccountForm("o1").withStart(DeletionStart.WithCompany("Also the organisation.", acme)).copy(typedNames = mapOf("o1" to "Acme Build", "o2" to "Second"))
        val refused = began.after(DeletionOutcome.Handover("Hand over.", "O1", "Acme Build"))
        val done = refused.withStart(DeletionStart.Handover("Hand over.", change)).withStart(DeletionStart.Delete)
        for (form in listOf(refused, done, began.withStart(DeletionStart.Delete))) {
            assertEquals(emptyList<CompanyToDelete>(), form.companies)
            assertNull(form.companyMessage)
            assertEquals(emptyMap<String, String>(), form.typedNames)
        }
        assertTrue(done.canPress)
        // Another company the server asked the name of is still deleted with the account.
        val both = began.after(DeletionOutcome.CompanyNamesNeeded("Type the names.", listOf(acme, other))).withStart(DeletionStart.Delete)
        assertEquals(listOf(other), both.companies)
        assertEquals("Also the organisation.", both.companyMessage)
        assertEquals(mapOf("o2" to "Second"), both.typedNames)
    }

    @Test fun aHandoverWithoutChoicesOffersNone() {
        assertFalse(DeleteAccountForm().withStart(DeletionStart.Handover("Hand over.")).offersSuperAdmin)
        assertFalse(DeleteAccountForm().withStart(DeletionStart.Delete).after(DeletionOutcome.Handover("Hand over.", "o2")).offersSuperAdmin)
    }

    @Test fun anythingTypedIsDirty() {
        assertFalse(DeleteAccountForm().dirty)
        assertTrue(DeleteAccountForm(password = "a").dirty)
        assertTrue(DeleteAccountForm(typedNames = mapOf("o1" to "A")).dirty)
    }
}
