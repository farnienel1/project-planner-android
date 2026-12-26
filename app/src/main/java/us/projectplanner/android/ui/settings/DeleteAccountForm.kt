package us.projectplanner.android.ui.settings

import us.projectplanner.android.data.CompanyToDelete
import us.projectplanner.android.data.DeletionOutcome
import us.projectplanner.android.data.DeletionStart
import us.projectplanner.android.data.SuperAdminChange

/**
 * The Delete my account page (A22, iOS `DeleteMyAccountView`) for one moment: what was typed, what the rulebook said
 * before anything was typed ([withStart]) and what the last press came to ([after]). Who must hand over, who deletes
 * the company and every check are the rulebook's and the server's (`AccountDeleter`); this only holds the answers.
 */
data class DeleteAccountForm(
    /** The open company, which [withStart] is about; null at a gate. */
    val organizationId: String? = null,
    /** Waiting for the roster and the organisation before `accountDeletionPath` can be asked. */
    val loading: Boolean = true,
    /** No rulebook answer: "Couldn't load the rules — try again" and no Delete button. */
    val rulesUnavailable: Boolean = false,
    /** `ACCOUNT_HANDOVER_REQUIRED_MESSAGE` (or the server's sentence): red, and no Delete button. */
    val handover: String? = null,
    /** [handover] is about another of their companies, by this name (empty: the server gave none): it is passed on from there. */
    val handoverElsewhere: String? = null,
    /** `ACCOUNT_DELETE_WITH_COMPANY_MESSAGE` (or the server's) above the company-name fields. */
    val companyMessage: String? = null,
    /** The organisations deleted with the account; each name is typed. */
    val companies: List<CompanyToDelete> = emptyList(),
    val typedNames: Map<String, String> = emptyMap(),
    val confirmation: String = "",
    val password: String = "",
    /** Red text under the form (iOS `message`). */
    val message: String? = null,
    /** The last press had no rulebook answer: "Couldn't load the rules — try again" under the form; nothing was sent. */
    val pressRulesUnavailable: Boolean = false,
    val deleting: Boolean = false,
    /** iOS `showsDeleteButton`. */
    val showsDelete: Boolean = true,
    /** Who may take over as Super Admin, under [handover]; null: not offered here. */
    val superAdmin: SuperAdminChange? = null,
    /** Passing Super Admin on from this page. */
    val passing: PassingOn = PassingOn(),
) {
    /** iOS: the button is pressable whenever it is shown and nothing is being sent; the checks run on the press. */
    val canPress: Boolean get() = !loading && !rulesUnavailable && showsDelete && !deleting && !passing.busy && !passing.unsure

    /** "Change Super Admin" is offered: not while nobody knows whether it was already passed on. */
    val offersSuperAdmin: Boolean get() = handover != null && superAdmin != null && !passing.unsure

    /** The server's hand-over is about the open company, where the next Super Admin is chosen on this page. */
    fun isOpen(outcome: DeletionOutcome.Handover): Boolean = outcome.organizationId != null && outcome.organizationId.equals(organizationId, ignoreCase = true)

    /** Any field typed in, so typed passwords are cleared on leaving. */
    val dirty: Boolean get() = confirmation.isNotEmpty() || password.isNotEmpty() || typedNames.values.any { it.isNotEmpty() }

    /** The company [id] is not deleted with the account (it was, or will be, handed over): neither its sentence nor its name's field stays. */
    private fun keeping(id: String?): DeleteAccountForm {
        val left = companies.filterNot { it.orgId.equals(id, ignoreCase = true) }
        if (left.size == companies.size) return this
        return copy(companies = left, companyMessage = companyMessage.takeIf { left.isNotEmpty() }, typedNames = typedNames.filterKeys { typed -> left.any { it.orgId == typed } })
    }

    /** iOS `loadDeletionPath`. */
    fun withStart(start: DeletionStart): DeleteAccountForm = when (start) {
        // A hand-over from this page has been done: the sentence goes and the Delete button comes.
        DeletionStart.Delete -> keeping(organizationId).copy(loading = false, handover = null, handoverElsewhere = null, superAdmin = null, showsDelete = true)
        is DeletionStart.Handover ->
            keeping(organizationId).copy(loading = false, handover = start.message, handoverElsewhere = null, superAdmin = start.change, showsDelete = false)
        is DeletionStart.WithCompany -> copy(
            loading = false, handover = null, handoverElsewhere = null, superAdmin = null, showsDelete = true,
            companyMessage = start.message,
            companies = if (companies.any { it.orgId == start.company.orgId }) companies else companies + start.company,
        )
        DeletionStart.RulesUnavailable -> copy(loading = false)
    }.copy(rulesUnavailable = start == DeletionStart.RulesUnavailable)

    /** iOS `deleteAccount`'s handling of `AccountDeletionClient.Result`. [Deleted][DeletionOutcome.Deleted] signs out. */
    fun after(outcome: DeletionOutcome): DeleteAccountForm = when (outcome) {
        DeletionOutcome.Deleted -> copy(deleting = false, message = null, pressRulesUnavailable = false, password = "")
        is DeletionOutcome.Refused -> copy(deleting = false, message = outcome.message, pressRulesUnavailable = false)
        is DeletionOutcome.Handover -> keeping(outcome.organizationId).copy(
            deleting = false, message = null, pressRulesUnavailable = false, handover = outcome.message, superAdmin = null, showsDelete = false,
            handoverElsewhere = if (outcome.organizationId == null || isOpen(outcome)) null else outcome.organizationName.orEmpty(),
        )
        is DeletionOutcome.CompanyNamesNeeded -> copy(
            deleting = false,
            pressRulesUnavailable = false,
            message = outcome.message,
            companyMessage = companyMessage ?: outcome.message,
            // The server named the organisations whose name is missing: ask for each one not asked yet.
            companies = companies + outcome.companies.filter { org -> companies.none { it.orgId == org.orgId } },
        )
        DeletionOutcome.RulesUnavailable -> copy(deleting = false, message = null, pressRulesUnavailable = true)
    }
}
