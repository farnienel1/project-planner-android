package us.projectplanner.android.ui.people

/**
 * People pages that are built but switched off until the rulebook answers what Android would otherwise decide in Kotlin
 * (AGENTS.md hard rule 3: no rule in Kotlin, not even as a stopgap).
 */
object PeopleFeatures {
    /**
     * Edit user and Change user type (parity A56 / A60): off until web proposal P226 (`editUserAccess(viewer, target,
     * { creatorUserId })`) says who may edit whom and which sections show. iOS decides it in Swift
     * (`UserStore.canOpenEditProfile` / `canEditTargetUserPermissions`, the organisation creator counted as the Super
     * Admin). While off, the profile has no "Edit profile" button and the route shows "not built yet" (known issue #150).
     */
    val editUser: Boolean = false
}
