package us.projectplanner.android.ui.people

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The notice a delete leaves for Manage users (iOS `UserStore.deleteNotice`, shown on `ManageUsersView`): Edit user
 * closes after a delete and posts `FORMER_PERSON_RECORD_SKIPPED_MESSAGE` here when the rulebook's record was dropped;
 * Manage users shows it once. Display only: the words are the rulebook's.
 */
@Singleton
class UserDeleteNotices @Inject constructor() {
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    fun post(text: String) {
        _notice.value = text
    }

    fun shown() {
        _notice.value = null
    }
}
