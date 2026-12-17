package us.projectplanner.android.ui.materials

/**
 * Add, Edit and Delete Wholesaler are built (parity A51) but **off**: which contacts are saved, the "name and email"
 * form check, the primary contact and the stored contact rows (iOS `wholesalerPayload` / `canSave`) are not in the
 * rulebook yet, and Android writes no business rule of its own, not even for a while. They come on when web adds
 * `wholesalerFields` (proposal P68(a), known issue #165) and Android calls it.
 *
 * While off, no way in is shown: the Wholesalers "+", the "Add wholesaler" row and the detail page's Edit.
 */
object WholesalerEditFlags {
    val ENABLED: Boolean = false
}
