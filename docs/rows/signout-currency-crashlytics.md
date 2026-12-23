# Rows from branch signout-currency-crashlytics

## docs/ANDROID_KNOWN_ISSUES.md

| 497 | Add user's rate boxes show the organisation's currency sign on Android; iOS always shows "£" (owner's request of 23 Dec 2026, branch `signout-currency-crashlytics`) | [Certain] Android: the day and hourly rate boxes (invite and ghost) show `currencySymbol` of `resolveOrganizationCurrency(organisation)`, as Review Timesheet's amount box does, and no sign at all until the organisation document has loaded or when the rulebook gives no answer. iOS `AddUserView` hard-codes `Text("£")` beside both rate boxes (lines 253 and 939). A company set to euros or dollars sees "€" or "$" on Android and "£" on the iPhone. | Android keeps the rulebook's sign. Tell the iOS owner as a proposal for an iOS session (`OrgMoney.symbol(currencyCode:)` already exists there). |
