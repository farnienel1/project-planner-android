package us.projectplanner.android.ui.jobedit

/**
 * Create project, Create small works and Edit job (parity A40) are **on** since rulebook 1.128.0 (web P222–P224): the
 * job document (`jobCreateDocument`, `jobSaveFields`), the form's checks and words (`jobFormRequiredProgress`), the
 * default end day (`jobFormDefaultEndDay`), Edit's duration (`jobDurationText`) and the admins' notice
 * (`jobCreatedNotices`) are the rulebook's. What still differs from the iPhone is known issue #149.
 *
 * The ways in it governs: the Projects / Small Works "+", More's Quick create tiles and the job page's Edit.
 */
object JobEditFlags {
    val ENABLED: Boolean = true
}
