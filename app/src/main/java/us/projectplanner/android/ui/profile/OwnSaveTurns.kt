package us.projectplanner.android.ui.profile

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex

/**
 * The signed-in person's own saves, one after the other. My Profile's view model goes when another company opens, and what it was
 * saving goes on to its end: without this, that older mobile number, billing detail or photo could land over a newer one made in the
 * second company. A [Mutex] serves in the order it was asked, so the last one made is stored last.
 */
@Singleton
class OwnSaveTurns @Inject constructor() {
    /** The mobile number and the billing details. */
    val details = Mutex()

    /** The profile photo. */
    val photo = Mutex()
}
