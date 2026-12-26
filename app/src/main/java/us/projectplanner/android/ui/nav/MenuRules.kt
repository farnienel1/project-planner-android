package us.projectplanner.android.ui.nav

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.data.PlannedRows
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.homeQuickActionChoices
import us.projectplanner.android.rulebook.homeQuickActionOptions
import us.projectplanner.android.rulebook.homeQuickActionTitles
import us.projectplanner.android.rulebook.isOrganizationSuperAdmin
import us.projectplanner.android.rulebook.menuItemLabels
import us.projectplanner.android.rulebook.navigationPageLabels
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
     * [tiles]: `homeQuickActionChoices` (§38), every quick-action tile the person may have and open; a row whose page is
     * not one of [pages] shows when its page's tile is among them ([MenuEntry.tiles]), so More and Home give one answer.
     * [rowWords] and [pageWords]: `MENU_ITEM_LABELS` and `NAVIGATION_PAGE_LABELS` (§35, P155), the rows' and tabs' words.
     * [addUserWords]: the Add user row's words where the person has it, its Home tile's on one line (`homeQuickActionTitle`):
     * "Add operative" for somebody who may add operatives only.
     */
    data class Ready(
        val pages: Set<String>,
        val operativeMode: Boolean,
        val tiles: Set<String> = emptySet(),
        val rowWords: Map<String, String> = emptyMap(),
        val pageWords: Map<String, String> = emptyMap(),
        val addUserWords: String? = null,
    ) : MenuState
}

/**
 * The person's [MenuState] once the organisation's stored `creatorUserId` is known ([creatorUserId], null when none):
 * `isOrganizationSuperAdmin`, then `navigationPages(user + organizationSuperAdmin, { profileLoading: false })` (RULEBOOK
 * §35; iOS `UserStore.navigationPages` through `CanonicalBusinessEngine.navigationPages`), then for the same user
 * `homeQuickActionChoices` (§38), `homeQuickActionTitle` of Add user and the words. Any missing answer is [MenuState.RulesUnavailable]; nothing is guessed.
 *
 * Operative mode is the session's `permissionLevelOf(userDocument)` answer ([Session.permissionLevel], read when the
 * session opened). It is exactly iOS `UserStore.isOperativeMode()` (`!isRosterAdmin && (permissions.operativeMode ||
 * role == .operative)`, `UserStore.swift` :2464–2478, `AppModels.swift` :857): admin first (Super Admin, admin access
 * or the admin role), then the operative-mode flag or the operative role. `parseUserDocument`'s `operativeMode` was not
 * used: it is false for a legacy document with the operative role but no flag, which iOS treats as operative mode.
 */
suspend fun menuStateFor(engine: RulebookEngine, session: Session, creatorUserId: String?): MenuState {
    val user = permissionSubject(engine, session, creatorUserId) ?: return MenuState.RulesUnavailable
    val pages = engine.navigationPages(user, profileLoading = false) ?: return MenuState.RulesUnavailable
    val tiles = engine.homeQuickActionChoices(user, homeQuickActionOptions(profileLoading = false, organizationId = session.organizationId))
        ?: return MenuState.RulesUnavailable
    val addUser = engine.homeQuickActionTitles(tiles.filter { it == MenuCatalog.ADD_USER_TILE }, user) ?: return MenuState.RulesUnavailable
    return MenuState.Ready(
        pages = pages.toSet(),
        operativeMode = session.operativeMode,
        tiles = tiles.toSet(),
        rowWords = engine.menuItemLabels() ?: return MenuState.RulesUnavailable,
        pageWords = engine.navigationPageLabels() ?: return MenuState.RulesUnavailable,
        addUserWords = addUser[MenuCatalog.ADD_USER_TILE]?.replace('\n', ' '),
    )
}

/**
 * The person as the page rules take them (iOS `AppUser.permissionSubject`): the stored users document with
 * `organizationSuperAdmin` from `isOrganizationSuperAdmin(viewer, org)` ([creatorUserId]: the organisation's stored
 * `creatorUserId`, null when none). Null without an answer. The menu's `navigationPages` and the Clients and Job types
 * pages' `canOpenClients` / `canOpenJobTypes` all take this one subject.
 */
internal suspend fun permissionSubject(engine: RulebookEngine, session: Session, creatorUserId: String?): JsonObject? {
    val superAdmin = engine.isOrganizationSuperAdmin(
        viewerId = session.uid,
        viewerIsSuperAdmin = (session.user["isSuperAdmin"] as? JsonPrimitive)?.booleanOrNull == true,
        viewerOrganizationId = (session.user["organizationId"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
        organizationId = session.organizationId,
        creatorUserId = creatorUserId,
    ) ?: return null
    return withOrganizationSuperAdmin(session.userDocument, superAdmin)
}

/** The organisation document's stored `creatorUserId`, once it is known ([organizationCreator]). */
internal sealed interface OrganizationCreator {
    /** The organisation document has not answered yet. */
    data object Waiting : OrganizationCreator

    /** The stored `creatorUserId` (null when none is stored, or the document is missing or refused). */
    data class Known(val id: String?) : OrganizationCreator
}

/**
 * The organisation document's stored `creatorUserId` as iOS `OrganizationRulebookContext` takes it from the live
 * listener. No document is known (no creator) once the server answered or a read failed, as
 * `ScheduleSources.organizationDocumentMissing`.
 */
internal fun organizationCreator(rows: PlannedRows): OrganizationCreator {
    val doc = rows.documents.firstOrNull()?.data
        ?: return if (rows.fromCache && rows.failedSources == 0) OrganizationCreator.Waiting else OrganizationCreator.Known(null)
    return OrganizationCreator.Known((doc["creatorUserId"] as? JsonPrimitive)?.takeIf { it.isString }?.content)
}

/** `permissionLevelOf`'s answer for operative mode. */
private const val OPERATIVE_LEVEL = "operative"

/** The rulebook's `permissionLevelOf` answer for the person signed in (see [menuStateFor]). */
internal val Session.operativeMode get() = permissionLevel == OPERATIVE_LEVEL
