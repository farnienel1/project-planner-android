package us.projectplanner.android.ui.nav

/**
 * Pages and their models as the app keeps them: one model for each page's words ([Page.encode], as [PageRegistry]'s
 * `hiltViewModel(key = page.encode())`), made by [make] and kept until sign-out, also after the page has closed.
 */
internal class SessionModels<M>(private val make: () -> M) {
    private val stack = mutableListOf<Page>()
    private val models = HashMap<String, M>()
    val nav = Navigator(stack, selectTab = {}, forget = {})

    /** The page opened, and its model. */
    fun open(route: String, vararg args: Pair<String, String?>): M {
        nav.open(route, *args)
        return models.getOrPut(stack.last().encode(), make)
    }
}
