package us.projectplanner.android.ui.nav

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.isOrganizationSuperAdmin
import us.projectplanner.android.rulebook.navigationPages
import us.projectplanner.android.rulebook.withOrganizationSuperAdmin

/** Which tabs and More sheet rows a person gets. */
sealed interface MenuState {
    data object Loading : MenuState

    /** The engine had no answer: the sheet says "Couldn't load the rules — try again", never a guessed menu. */
    data object RulesUnavailable : MenuState

    /**
     * [pages]: `navigationPages`' page keys for the signed-in person (the tabs and the rows with a page key).
     * [operativeMode]: the person is in operative mode, which hides "Edit main menu bar" (iOS `MainMenuCatalog`
     * `edit_tab_bar`: `!u.isOperativeMode()`): the session's `permissionLevelOf` answer is "operative".
     */
    data class Ready(val pages: Set<String>, val operativeMode: Boolean) : MenuState
}

/**
 * The person's [MenuState] once the organisation's stored `creatorUserId` is known ([creatorUserId], null when none):
 * `isOrganizationSuperAdmin`, then `navigationPages(user + organizationSuperAdmin, { profileLoading: false })` (RULEBOOK
 * §35; iOS `UserStore.navigationPages` through `CanonicalBusinessEngine.navigationPages`). Any missing answer is
 * [MenuState.RulesUnavailable]; nothing is guessed.
 *
 * Operative mode is the session's `permissionLevelOf(userDocument)` answer ([Session.permissionLevel], read when the
 * session opened). It is exactly iOS `UserStore.isOperativeMode()` (`!isRosterAdmin && (permissions.operativeMode ||
 * role == .operative)`, `UserStore.swift` :2464–2478, `AppModels.swift` :857): admin first (Super Admin, admin access
 * or the admin role), then the operative-mode flag or the operative role. `parseUserDocument`'s `operativeMode` was not
 * used: it is false for a legacy document with the operative role but no flag, which iOS treats as operative mode.
 */
suspend fun menuStateFor(engine: RulebookEngine, session: Session, creatorUserId: String?): MenuState {
    val superAdmin = engine.isOrganizationSuperAdmin(
        viewerId = session.uid,
        viewerIsSuperAdmin = (session.user["isSuperAdmin"] as? JsonPrimitive)?.booleanOrNull == true,
        viewerOrganizationId = (session.user["organizationId"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
        organizationId = session.organizationId,
        creatorUserId = creatorUserId,
    ) ?: return MenuState.RulesUnavailable
    val pages = engine.navigationPages(withOrganizationSuperAdmin(session.userDocument, superAdmin), profileLoading = false)
        ?: return MenuState.RulesUnavailable
    return MenuState.Ready(pages.toSet(), operativeMode = session.permissionLevel == OPERATIVE_LEVEL)
}

/** `permissionLevelOf`'s answer for operative mode. */
private const val OPERATIVE_LEVEL = "operative"
