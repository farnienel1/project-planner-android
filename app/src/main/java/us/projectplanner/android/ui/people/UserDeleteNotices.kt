package us.projectplanner.android.ui.people

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import us.projectplanner.android.data.Session
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What a delete of a person has to say once it went ahead (`UserDeleteResult.Deleted.notice`): the steps that were not done, the
 * jobs that still name them, or `FORMER_PERSON_RECORD_SKIPPED_MESSAGE`; and that nobody knows yet whether it did
 * (`UserDeleteResult.Unknown`): by then the page may say "Person not found", as Firestore already leaves them out. Edit user
 * and the row Delete of Manage users and Operatives post it here, and [UserDeleteNoticeHost] tells it over whatever page is open, once each: Edit user opens from
 * Warnings and a person's page too, and closes on a delete. (iOS tells what was left behind on Edit user, before that closes,
 * `PersonDeleteStoppedAlert`; `UserStore.deleteNotice` alone shows on `ManageUsersView`.)
 *
 * Kept for who deleted, in which organisation: nobody else who signs in on this phone, and no other organisation, is told.
 * Display only.
 */
@Singleton
class UserDeleteNotices @Inject constructor() {
    /** [id]: this one and no other, also beside one with the same words. [unsure]: not known to be deleted, so not under "Deleted". */
    data class Posted(val id: Long, val uid: String, val organizationId: String, val text: String, val unsure: Boolean = false)

    private val ids = AtomicLong()
    private val untold = MutableStateFlow<List<Posted>>(emptyList())

    /** [session]: who deleted. */
    fun post(session: Session, text: String, unsure: Boolean = false) {
        val posted = Posted(ids.incrementAndGet(), session.uid, session.organizationId, text, unsure)
        untold.update { it + posted }
    }

    /** The first one [session]'s person has not been told of; null: none. */
    fun first(session: Session): Flow<Posted?> =
        untold.map { all -> all.firstOrNull { it.uid == session.uid && it.organizationId == session.organizationId } }.distinctUntilChanged()

    /** OK on [id]. */
    fun shown(id: Long) = untold.update { all -> all.filterNot { it.id == id } }
}

@HiltViewModel
class UserDeleteNoticesViewModel @Inject constructor(internal val notices: UserDeleteNotices) : ViewModel()

/** The alert over any page while a delete's notice has not been told (not while the app lock covers it). */
@Composable
fun UserDeleteNoticeHost(session: Session, viewModel: UserDeleteNoticesViewModel = hiltViewModel()) {
    val posted by remember(viewModel, session) { viewModel.notices.first(session) }.collectAsStateWithLifecycle(null)
    posted?.let { notice -> ManageUsersDeleteNotice(notice.text, notice.unsure) { viewModel.notices.shown(notice.id) } }
}
