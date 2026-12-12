package us.projectplanner.android.ui.tabs

/**
 * The bottom bar's order on this phone: display ordering only, never who may open a page. Which tabs exist comes only
 * from the rulebook's `navigationPages` answer ([pages] below, `NAVIGATION_PAGE_KEYS` keys); this file only puts the
 * allowed ones in the person's saved order, as iOS `ContentView` does (at iOS `6362bd1`):
 *
 * - [BAR_DEFAULTS] and [MORE_DEFAULTS]: `defaultPrimaryTabItems` (minus Home) and `defaultSecondaryTabItems`
 *   (`ContentView.swift` :1119–1159), each tab kept only when its page is allowed.
 * - [defaults]: `defaultMovableTabItems` (:1161–1170), the two lists joined.
 * - [merged]: `syncMovableTabOrderWithCurrentPermissions` (:1195–1214): the saved order first (tabs hidden for now
 *   included, so they come back in place), then any newly allowed tab; nothing is saved while no tab is allowed.
 * - [layout]: `orderedMovableTabItems` (:1175–1181), `primaryTabItems` / `secondaryTabItems` (:857–873): the allowed
 *   tabs in that order; the bar holds Home and as many as [BAR_DEFAULTS] has allowed, the rest are under More.
 * - [swapped]: `swapMovableTabs` (:986–1002): dragging one tab onto another swaps the two.
 *
 * The tabs are named by their page keys (iOS saves its own tag numbers; the order never leaves the phone).
 */
object TabBarOrder {
    /** Home: always first in the bar and never moved (iOS tag 0). */
    const val HOME = "home"

    /** iOS `defaultPrimaryTabItems` after Home: Projects, Small Works, Manage Operatives. */
    val BAR_DEFAULTS = listOf("projects", "smallWorks", "operatives")

    /** iOS `defaultSecondaryTabItems`: Annual Leave, Managers, Wholesalers, Sub Contractors, Settings, Help. */
    val MORE_DEFAULTS = listOf("annualLeave", "managers", "wholesalers", "subContractors", "settings", "help")

    /** The movable tabs [pages] allows, in iOS's default order. */
    fun defaults(pages: Set<String>): List<String> = (BAR_DEFAULTS + MORE_DEFAULTS).filter { it in pages }

    /** How many movable tabs sit in the bar: iOS `defaultPrimaryTabItems.count - 1`. */
    fun barCount(pages: Set<String>): Int = BAR_DEFAULTS.count { it in pages }

    /**
     * The order to keep: [stored] (duplicates dropped), then each of [defaults] not in it. Null when [defaults] is
     * empty: iOS never touches the saved order in that window ("Permissions can be empty for a moment at launch").
     */
    fun merged(stored: List<String>, defaults: List<String>): List<String>? {
        if (defaults.isEmpty()) return null
        val seen = LinkedHashSet<String>()
        stored.forEach { seen.add(it) }
        defaults.forEach { seen.add(it) }
        return seen.toList()
    }

    /** The bar (Home first) and the tabs under More. */
    data class Layout(val bar: List<String>, val more: List<String>)

    /** [order] laid out for [pages]; an empty [order] is iOS's default order. Only allowed tabs are shown. */
    fun layout(order: List<String>, pages: Set<String>): Layout {
        val allowed = defaults(pages)
        val ordered = if (order.isEmpty()) allowed else order.filter { it in allowed }.distinct()
        val count = barCount(pages)
        return Layout(bar = listOf(HOME) + ordered.take(count), more = ordered.drop(count))
    }

    /**
     * [order] with [source] and [destination] swapped, or null when nothing changes (the same tab, Home, or a tab not
     * in the order). An empty [order] starts from [defaults], as iOS.
     */
    fun swapped(order: List<String>, defaults: List<String>, source: String, destination: String): List<String>? {
        val current = order.ifEmpty { defaults }
        if (source == destination) return null
        val from = current.indexOf(source)
        val to = current.indexOf(destination)
        if (from < 0 || to < 0) return null
        val updated = current.toMutableList()
        updated[from] = destination
        updated[to] = source
        return updated.takeIf { it != current }
    }
}

/** Where the order is kept on this phone, per account. */
interface TabOrderStore {
    fun get(key: String): String?
    fun set(key: String, value: String)
}

/**
 * iOS `LocalLayoutPreferences.loadTabOrder` / `saveTabOrder` (`Core/LocalLayoutPreferences.swift` :24–26, :67–79): one
 * comma-separated list per account under `bottomBarMovableTabOrder.{uid}`, on this phone only (never Firestore). It
 * survives relaunch and sign-in; uninstalling the app clears it. An empty list is never saved.
 */
class TabOrderPreference(private val store: TabOrderStore) {
    fun load(uid: String): List<String> =
        store.get(key(uid)).orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }

    fun save(uid: String, order: List<String>) {
        if (uid.isEmpty() || order.isEmpty()) return
        store.set(key(uid), order.joinToString(","))
    }

    /**
     * iOS `syncMovableTabOrderWithCurrentPermissions`: the saved order merged with [pages]' tabs and saved again. Null
     * (nothing read or saved) while [pages] allows no movable tab.
     */
    fun sync(uid: String, pages: Set<String>): List<String>? {
        val merged = TabBarOrder.merged(load(uid), TabBarOrder.defaults(pages)) ?: return null
        save(uid, merged)
        return merged
    }

    companion object {
        /** iOS `LocalLayoutPreferences.tabOrderKey(userId:)`. */
        fun key(uid: String) = "bottomBarMovableTabOrder.$uid"
    }
}
