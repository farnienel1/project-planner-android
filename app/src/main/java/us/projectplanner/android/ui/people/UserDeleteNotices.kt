package us.projectplanner.android.ui.people

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The notice a delete leaves for Manage users (iOS `UserStore.deleteNotice`, shown on `ManageUsersView`): Edit user
 * closes after a delete and posts `FORMER_PERSON_RECORD_SKIPPED_MESSAGE` here when the rulebook's record was dropped;
 * Manage users shows it once. Display only: the words are the rulebook's.
 *
 * The notice keeps the organisation it was posted in, and Manage users reads it only for its own organisation
 * ([noticeFor]): after an organisation switch a notice from the other organisation is never shown (iOS keeps it on the
 * organisation's `UserStore`).
 */
@Singleton
class UserDeleteNotices @Inject constructor() {
    /** A posted notice and the organisation it belongs to. */
    data class Posted(val organizationId: String, val text: String)

    private val _notice = MutableStateFlow<Posted?>(null)
    val notice: StateFlow<Posted?> = _notice.asStateFlow()

    fun post(organizationId: String, text: String) {
        _notice.value = Posted(organizationId, text)
    }

    /** The notice's words for [organizationId]; null when there is none, or it was posted in another organisation. */
    fun noticeFor(organizationId: String): Flow<String?> =
        _notice.map { posted -> posted?.takeIf { it.organizationId == organizationId }?.text }

    fun shown() {
        _notice.value = null
    }
}
