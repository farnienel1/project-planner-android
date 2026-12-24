package us.projectplanner.android.ui.session

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.accessTakenAway
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.tabs.MainTab

/**
 * Where a person is in the open app: the tab and the pages over it. It stands outside [SessionViewModelScope], so when
 * their access changes and every view model is made again for the new one, they can go back to where they were (iOS
 * `ContentView`: `selectedTab` changes only when `isValidTabTag` refuses it, and its pages stay open). Another person or
 * company, a gate or a sign-out starts at Home, as before ([rememberOpenPlace]).
 *
 * Under a new access the app starts at Home ([enter]). The tab and its pages come back only once the rulebook says
 * nothing was taken away ([back]): not while it is asked, and not without an answer, because some tabs have no check of
 * their own. Words typed on them and not saved are gone with the old view models (known issue #713).
 */
class OpenPlace(tab: MainTab = MainTab.Home) {
    var tab by mutableStateOf(tab)

    /** Where the person was in [session], under an earlier access. */
    class Left(val session: Session, val tab: MainTab, val pages: List<Page>)

    /** Null when there is nowhere to go back to. */
    private var left: Left? = null

    // The session last shown, its access count ([AccessCount]) and its page stack; no session until the first page host told.
    private var session: Session? = null
    private var access = 0
    private var pages: () -> List<Page> = { emptyList() }

    /**
     * [session] is shown, and [pages] reads its open pages, first to last. Read only when the access changes ([enter]): a
     * page opened or closed in that same frame was never drawn, and still counts.
     */
    fun at(session: Session, access: Int, pages: () -> List<Page>) {
        this.session = session
        this.access = access
        this.pages = pages
    }

    /**
     * Called before anything of [access] is shown. Another access than the one shown last starts at Home and remembers
     * where the person was. A second change before the first was answered keeps the first place, unless they went on from Home.
     */
    fun enter(access: Int) {
        val before = session ?: return
        if (access == this.access) return
        val open = pages()
        if (left == null || tab != MainTab.Home || open.isNotEmpty()) left = Left(before, tab, open)
        tab = MainTab.Home
    }

    /** Where to go back to under [session]: only when [accessTakenAway] answers that nothing was. Null: stay at Home. */
    suspend fun back(session: Session, engine: RulebookEngine): Left? {
        val was = left ?: return null
        val kept = engine.accessTakenAway(was.session, session) == false
        if (left !== was) return null
        left = null
        // Not when they chose another tab meanwhile.
        return was.takeIf { kept && tab == MainTab.Home }
    }

    companion object {
        /** Only the tab: a rotation keeps the pages with their own state ([us.projectplanner.android.ui.nav.PageHost]). */
        val Saver: Saver<OpenPlace, String> = Saver(
            save = { it.tab.name },
            restore = { name -> OpenPlace(MainTab.entries.firstOrNull { it.name == name } ?: MainTab.Home) },
        )
    }
}

/** The place of [session]; [access] is its count, as in [sessionScopeKey]. */
@Composable
fun rememberOpenPlace(session: Session, access: Int): OpenPlace {
    val place = rememberSaveable(session.uid, session.organizationId, saver = OpenPlace.Saver) { OpenPlace() }
    // While composing, not in an effect: nothing of the new access is drawn on the old tab first.
    return remember(place, access) { place.apply { enter(access) } }
}

/**
 * Takes the person back to where they were before their access changed, when [OpenPlace.back] allows it: every page was
 * theirs to open and still is. Not when a page was opened meanwhile (a push tap). Goes in the page host's `always`
 * ([us.projectplanner.android.ui.nav.PageHost]).
 */
@Composable
internal fun ReturnToPlace(place: OpenPlace, session: Session, engine: RulebookEngine) {
    val nav = LocalNavigator.current
    LaunchedEffect(Unit) {
        val left = place.back(session, engine) ?: return@LaunchedEffect
        if (nav.depth != 0) return@LaunchedEffect
        place.tab = left.tab
        left.pages.forEach(nav::open)
    }
}
