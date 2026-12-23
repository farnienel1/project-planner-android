# Rows from branch hide-unbuilt-entry-points

## docs/ANDROID_PARITY_CHECKLIST.md

| A45 | Clients (list, detail, new, edit), Job types | 🟡 built read only (list, detail with its jobs, Job types from `parseJobTypesDocument` and `mergeJobTypeCatalogues`) but closed until P36 says who may open them (known issue #37). For testers (branch `hide-unbuilt-entry-points`) nothing leads to the closed pages: no More row (`MenuCatalog.UNBUILT_ROUTES`), no Home tile (`HomeQuickActionsViewModel.UNBUILT`), and a Clients notice opens nothing | 6 | P36 |

## docs/ANDROID_KNOWN_ISSUES.md

| 37 | Clients and Job types are built (read only) but closed ("coming later"): iOS hides Clients from operative-mode accounts and shows Job types to admins only, with Swift-only gates (`MainMenuCatalog.swift`: `!isOperativeMode()`, `hasAdminAccess()`). The rulebook has no rule for them (`NAVIGATION_PAGE_KEYS` has no `clients` or `jobTypes`), and an open Clients page would show every client's phone, email and address to operatives | Nobody can open Clients or Job types on Android yet. Since branch `hide-unbuilt-entry-points` nothing leads to them: their More rows and Home tiles are left out, and a notice whose `notificationDestination` kind is `clients` marks itself read and opens nothing, and the inbox stays open with no message, as for every notice kind Android has no page for (`Navigator.openFromInbox`; a push tap opens the app on Home). iOS `NotificationDeepLink.open` sends it to Clients (`NotificationDeepLink.swift` :272–273) | Proposal P36 (morning prompt item 63): the rulebook says who sees them; then Android opens the pages behind it. |
