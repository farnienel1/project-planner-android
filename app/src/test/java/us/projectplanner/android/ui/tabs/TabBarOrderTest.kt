package us.projectplanner.android.ui.tabs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The bar's order on this phone, after iOS `ContentView` (`defaultPrimaryTabItems` / `defaultSecondaryTabItems`,
 * `syncMovableTabOrderWithCurrentPermissions`, `orderedMovableTabItems`, `primaryTabItems` / `secondaryTabItems`,
 * `swapMovableTabs`) and `LocalLayoutPreferences.loadTabOrder` / `saveTabOrder`. Display ordering only: the page sets
 * below are the rulebook's own `navigationPages` answers (1.122.2, run with node) for an admin, a manager, a manager
 * with the Operatives toggle and an operative. Nothing here decides who sees a page.
 */
class TabBarOrderTest {
    private val admin = setOf("home", "projects", "smallWorks", "operatives", "annualLeave", "managers", "wholesalers", "subContractors", "settings", "help")
    private val manager = setOf("home", "projects", "smallWorks", "annualLeave", "wholesalers", "settings", "help")
    private val managerWithOperatives = manager + "operatives"
    private val operative = setOf("home", "projects", "smallWorks", "annualLeave", "settings")

    private class MemoryStore : TabOrderStore {
        val values = mutableMapOf<String, String>()
        override fun get(key: String): String? = values[key]
        override fun set(key: String, value: String) { values[key] = value }
    }

    @Test fun defaultsAreIosOrderForTheAllowedPages() {
        assertEquals(
            listOf("projects", "smallWorks", "operatives", "annualLeave", "managers", "wholesalers", "subContractors", "settings", "help"),
            TabBarOrder.defaults(admin),
        )
        assertEquals(listOf("projects", "smallWorks", "annualLeave", "wholesalers", "settings", "help"), TabBarOrder.defaults(manager))
        assertEquals(listOf("projects", "smallWorks", "annualLeave", "settings"), TabBarOrder.defaults(operative))
        assertEquals(emptyList<String>(), TabBarOrder.defaults(emptySet()))
    }

    @Test fun theBarHoldsHomeAndTheDefaultBarCount() {
        // iOS `defaultPrimaryTabItems.count - 1`: Projects and Small Works, plus Manage Operatives when allowed.
        assertEquals(TabBarOrder.Layout(listOf("home", "projects", "smallWorks", "operatives"),
            listOf("annualLeave", "managers", "wholesalers", "subContractors", "settings", "help")), TabBarOrder.layout(emptyList(), admin))
        assertEquals(TabBarOrder.Layout(listOf("home", "projects", "smallWorks"),
            listOf("annualLeave", "wholesalers", "settings", "help")), TabBarOrder.layout(emptyList(), manager))
        assertEquals(TabBarOrder.Layout(listOf("home", "projects", "smallWorks"), listOf("annualLeave", "settings")),
            TabBarOrder.layout(emptyList(), operative))
    }

    @Test fun noAnswerShowsHomeOnly() {
        assertEquals(TabBarOrder.Layout(listOf("home"), emptyList()), TabBarOrder.layout(listOf("projects", "help"), emptySet()))
    }

    @Test fun aSavedOrderIsFollowedAndHiddenTabsAreSkipped() {
        val order = listOf("help", "managers", "projects", "smallWorks", "annualLeave", "wholesalers", "settings")
        // A manager is not given Managers: it stays in the order but is not shown, and the bar still holds two tabs.
        assertEquals(TabBarOrder.Layout(listOf("home", "help", "projects"), listOf("smallWorks", "annualLeave", "wholesalers", "settings")),
            TabBarOrder.layout(order, manager))
    }

    @Test fun mergeKeepsTheSavedOrderThenAddsNewlyAllowedTabs() {
        val stored = listOf("help", "managers", "projects")
        assertEquals(listOf("help", "managers", "projects", "smallWorks", "annualLeave", "wholesalers", "settings"),
            TabBarOrder.merged(stored, TabBarOrder.defaults(manager)))
        // Duplicates in what was saved are dropped, as iOS `seen.insert`.
        assertEquals(listOf("settings", "projects", "smallWorks", "annualLeave"),
            TabBarOrder.merged(listOf("settings", "settings", "projects"), TabBarOrder.defaults(operative)))
    }

    @Test fun mergeNeverRunsWithNoAllowedTab() {
        assertNull(TabBarOrder.merged(listOf("help"), emptyList()))
    }

    @Test fun aNewlyAllowedTabJoinsWithoutWipingTheOrder() {
        val store = MemoryStore()
        val preference = TabOrderPreference(store)
        val first = preference.sync("u1", manager)!!
        val moved = TabBarOrder.swapped(first, TabBarOrder.defaults(manager), "help", "projects")!!
        preference.save("u1", moved)
        assertEquals(listOf("help", "smallWorks", "annualLeave", "wholesalers", "settings", "projects"), preference.load("u1"))
        // The Operatives toggle is switched on: the tab is added at the end, the person's order stays.
        assertEquals(listOf("help", "smallWorks", "annualLeave", "wholesalers", "settings", "projects", "operatives"),
            preference.sync("u1", managerWithOperatives))
        assertEquals(TabBarOrder.Layout(listOf("home", "help", "smallWorks", "annualLeave"), listOf("wholesalers", "settings", "projects", "operatives")),
            TabBarOrder.layout(preference.load("u1"), managerWithOperatives))
        // Switched off again: hidden, but its place is kept.
        assertEquals(listOf("help", "smallWorks", "annualLeave", "wholesalers", "settings", "projects", "operatives"), preference.sync("u1", manager))
    }

    @Test fun nothingIsSavedWhileNoTabIsAllowed() {
        val store = MemoryStore()
        val preference = TabOrderPreference(store)
        store.values[TabOrderPreference.key("u1")] = "help,projects"
        assertNull(preference.sync("u1", emptySet()))
        assertEquals("help,projects", store.values[TabOrderPreference.key("u1")])
    }

    @Test fun ordersAreKeptPerAccountUnderTheIosKey() {
        val store = MemoryStore()
        val preference = TabOrderPreference(store)
        preference.save("u1", listOf("help", "projects"))
        preference.save("u2", listOf("projects", "help"))
        assertEquals("help,projects", store.values["bottomBarMovableTabOrder.u1"])
        assertEquals(listOf("projects", "help"), preference.load("u2"))
        assertEquals(emptyList<String>(), preference.load("u3"))
    }

    @Test fun anEmptyOrderIsNeverSaved() {
        val store = MemoryStore()
        TabOrderPreference(store).save("u1", emptyList())
        TabOrderPreference(store).save("", listOf("help"))
        assertEquals(emptyMap<String, String>(), store.values)
    }

    @Test fun loadTrimsAndSkipsEmptyEntries() {
        val store = MemoryStore()
        store.values[TabOrderPreference.key("u1")] = " help , ,projects,"
        assertEquals(listOf("help", "projects"), TabOrderPreference(store).load("u1"))
    }

    @Test fun swapSwapsTwoTabsAcrossTheBarAndMore() {
        val defaults = TabBarOrder.defaults(manager)
        // From iOS's default order when nothing is saved yet.
        assertEquals(listOf("projects", "settings", "annualLeave", "wholesalers", "smallWorks", "help"),
            TabBarOrder.swapped(emptyList(), defaults, "smallWorks", "settings"))
    }

    @Test fun swapIgnoresHomeTheSameTabAndUnknownTabs() {
        val order = TabBarOrder.defaults(manager)
        assertNull(TabBarOrder.swapped(order, order, "projects", "projects"))
        assertNull(TabBarOrder.swapped(order, order, "projects", "home"))
        assertNull(TabBarOrder.swapped(order, order, "home", "projects"))
        assertNull(TabBarOrder.swapped(order, order, "projects", "managers"))
    }
}
