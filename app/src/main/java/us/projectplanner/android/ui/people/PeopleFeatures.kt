package us.projectplanner.android.ui.people

/**
 * People pages that were built but switched off until the rulebook answered what Android would otherwise decide in Kotlin
 * (AGENTS.md hard rule 3: no rule in Kotlin, not even as a stopgap).
 */
object PeopleFeatures {
    /**
     * Edit user and Change user type (parity A56 / A60): on since rulebook 1.128.0 (web P226), whose
     * `editUserAccess(viewer, target, { creatorUserId })` says who may edit whom and which sections show (the
     * organisation creator counted as the Super Admin, as iOS `UserStore.canOpenEditProfile` /
     * `canEditTargetUserPermissions`). What still differs from iOS: known issue #150.
     */
    val editUser: Boolean = true
}
