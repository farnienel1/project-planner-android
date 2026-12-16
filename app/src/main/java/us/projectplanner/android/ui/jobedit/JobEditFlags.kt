package us.projectplanner.android.ui.jobedit

/**
 * Create project, Create small works and Edit job are built (parity A40) but **off**: the job document and the form's
 * checks (required fields, "Please select a client", the default end day) are not in the rulebook yet, and Android
 * writes no business rule of its own, not even for a while. They come on when web adds `jobCreateDocument`,
 * `jobSaveFields` and `jobFormRequiredProgress` (proposal P222, known issue #149) and Android calls them.
 *
 * While off, no way in is shown: the Projects / Small Works "+", More's Quick create tiles and the job page's Edit.
 */
object JobEditFlags {
    val ENABLED: Boolean = false
}
