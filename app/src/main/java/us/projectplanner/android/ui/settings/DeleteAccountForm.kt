package us.projectplanner.android.ui.settings

import us.projectplanner.android.data.CompanyToDelete
import us.projectplanner.android.data.DeletionOutcome
import us.projectplanner.android.data.DeletionStart

/**
 * The Delete my account page (A22, iOS `DeleteMyAccountView`) for one moment: what was typed, what the rulebook said
 * before anything was typed ([withStart]) and what the last press came to ([after]). Who must hand over, who deletes
 * the company and every check are the rulebook's and the server's (`AccountDeleter`); this only holds the answers.
 */
data class DeleteAccountForm(
    /** Waiting for the roster and the organisation before `accountDeletionPath` can be asked. */
    val loading: Boolean = true,
    /** No rulebook answer: "Couldn't load the rules — try again" and no Delete button. */
    val rulesUnavailable: Boolean = false,
    /** `ACCOUNT_HANDOVER_REQUIRED_MESSAGE` (or the server's sentence): red, and no Delete button. */
    val handover: String? = null,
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
) {
    /** iOS: the button is pressable whenever it is shown and nothing is being sent; the checks run on the press. */
    val canPress: Boolean get() = !loading && !rulesUnavailable && showsDelete && !deleting

    /** Any field typed in, so typed passwords are cleared on leaving. */
    val dirty: Boolean get() = confirmation.isNotEmpty() || password.isNotEmpty() || typedNames.values.any { it.isNotEmpty() }

    /** iOS `loadDeletionPath`. */
    fun withStart(start: DeletionStart): DeleteAccountForm = when (start) {
        DeletionStart.Delete -> copy(loading = false)
        is DeletionStart.Handover -> copy(loading = false, handover = start.message, showsDelete = false)
        is DeletionStart.WithCompany -> copy(
            loading = false,
            companyMessage = start.message,
            companies = if (companies.any { it.orgId == start.company.orgId }) companies else companies + start.company,
        )
        DeletionStart.RulesUnavailable -> copy(loading = false)
    }.copy(rulesUnavailable = start == DeletionStart.RulesUnavailable)

    /** iOS `deleteAccount`'s handling of `AccountDeletionClient.Result`. [Deleted][DeletionOutcome.Deleted] signs out. */
    fun after(outcome: DeletionOutcome): DeleteAccountForm = when (outcome) {
        DeletionOutcome.Deleted -> copy(deleting = false, message = null, pressRulesUnavailable = false, password = "")
        is DeletionOutcome.Refused -> copy(deleting = false, message = outcome.message, pressRulesUnavailable = false)
        is DeletionOutcome.Handover ->
            copy(deleting = false, message = null, pressRulesUnavailable = false, handover = outcome.message, showsDelete = false)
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
