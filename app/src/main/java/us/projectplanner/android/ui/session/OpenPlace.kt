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
 * their access changes and every view model is made again for the new one, they stay where they were (iOS `ContentView`:
 * `selectedTab` changes only when `isValidTabTag` refuses it, and its pages stay open). Another person or company, a gate
 * or a sign-out starts at Home, as before ([rememberOpenPlace]).
 *
 * The tab stays whatever changed: the tabs go Home by themselves when the rulebook's pages no longer have it
 * ([us.projectplanner.android.ui.tabs.MainTabs]). The pages open again only when nothing was taken away
 * ([ReopenPages]). Words typed on them and not saved are gone with the old view models (known issue #713).
 */
class OpenPlace(tab: MainTab = MainTab.Home) {
    var tab by mutableStateOf(tab)

    /** The session the open [pages] were opened in; null until the first page host told ([at]). */
    var session: Session? = null
        private set
    var pages: List<Page> = emptyList()
        private set

    /** The pages open now, first to last, in [session]. */
    fun at(session: Session, pages: List<Page>) {
        this.session = session
        this.pages = pages
    }

    companion object {
        /** Only the tab: a rotation keeps the pages with their own state ([us.projectplanner.android.ui.nav.PageHost]). */
        val Saver: Saver<OpenPlace, String> = Saver(
            save = { it.tab.name },
            restore = { name -> OpenPlace(MainTab.entries.firstOrNull { it.name == name } ?: MainTab.Home) },
        )
    }
}

@Composable
fun rememberOpenPlace(session: Session): OpenPlace =
    rememberSaveable(session.uid, session.organizationId, saver = OpenPlace.Saver) { OpenPlace() }

/**
 * Under a new access, opens the pages the person had open before it, when the rulebook took nothing away
 * ([accessTakenAway]): every one of them was theirs to open and still is. Otherwise, and without an answer, they stay
 * closed. Not when another page was opened meanwhile (a push tap). Goes in the page host's `always`
 * ([us.projectplanner.android.ui.nav.PageHost]), so it reads [place] before the new, still empty page stack is told to it.
 */
@Composable
internal fun ReopenPages(place: OpenPlace, session: Session, engine: RulebookEngine) {
    val nav = LocalNavigator.current
    val before = remember { place.session }
    val left = remember { place.pages }
    LaunchedEffect(Unit) {
        if (before == null || before == session || left.isEmpty()) return@LaunchedEffect
        if (engine.accessTakenAway(before, session) == false && nav.depth == 0) left.forEach(nav::open)
    }
}
