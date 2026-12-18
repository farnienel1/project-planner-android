package us.projectplanner.android.ui.materials

/**
 * Add, Edit and Delete Wholesaler (parity A51) are **on** since rulebook 1.128.0: the form check, which contacts are
 * saved, the primary contact and the stored contact rows are `wholesalerFields` (web P68(a)), and who may is
 * `canManageWholesalers` (P256). Known issue #165 lists what still differs from the iPhone.
 *
 * Off (false) hides every way in: the Wholesalers "+", the "Add wholesaler" row and the detail page's Edit.
 */
object WholesalerEditFlags {
    val ENABLED: Boolean = true
}
