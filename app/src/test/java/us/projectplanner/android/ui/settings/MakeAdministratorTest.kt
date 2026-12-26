package us.projectplanner.android.ui.settings

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.AllowanceToggle
import us.projectplanner.android.data.EditUserState
import us.projectplanner.android.data.PersonState
import us.projectplanner.android.data.ProfilePay
import us.projectplanner.android.data.SensitiveFields
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UserEdit
import us.projectplanner.android.data.UserEditSave
import us.projectplanner.android.data.UserEditing
import us.projectplanner.android.data.UserEditor
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.LineManagerOptions

/** Delete my account's first step for a member picked as the next Super Admin: Edit user's own change of user type. */
@OptIn(ExperimentalCoroutinesApi::class)
class MakeAdministratorTest {
    private val nobody = JsonObject(emptyMap())
    private val session = Session("a1", "a@x.test", "org1", "Org", "Europe/London", "admin", nobody, nobody)

    private fun mel(mayChangeType: Boolean = true): EditUserState.Ready {
        val person = JsonObject(mapOf("id" to JsonPrimitive("m1")))
        return EditUserState.Ready(
            summary = PersonState.Ready(person, "Operative", "", "active", "", "", ProfilePay.Hidden, emptyList(), false, 0, false),
            stored = person, person = person, roster = emptyList(), storedRoster = emptyList(), members = null,
            level = "operative", isSelf = false, viewerIsAdmin = true, ghost = false, superAdmin = false, canEdit = true,
            sections = EditUserSections.NONE.copy(changeUserType = mayChangeType), canChangeLineManager = true, canWriteName = true, permissionRows = emptyList(),
            candidates = emptyList(), selectedLineManagerIds = emptyList(), hasNoLineManager = false,
            lineManagerOptions = LineManagerOptions(required = false, allowsNoLineManager = false, noLineManagerLabel = "", noLineManagerHelp = ""),
            outOfSyncMessage = null, repairLevel = null, allowance = AllowanceToggle("", "", "", on = true), sensitive = SensitiveFields.HeldByAdmin(""), active = true,
            lineManagerLockedMessage = "", adminLockedMessage = "", nameRefusedMessage = "", onlineOnlyMessage = "", pendingSyncLabel = "", offline = false,
        )
    }

    private class Editing(val answer: UserEditSave) : UserEditing {
        override val connection = MutableStateFlow(true)
        val sent = mutableListOf<Triple<EditUserState.Ready, String, Map<String, Boolean>>>()
        override suspend fun save(session: Session, edit: UserEdit) = error("only the user type is changed")
        override suspend fun changeType(session: Session, loaded: EditUserState.Ready, kind: String, screen: Map<String, Boolean>): UserEditSave {
            sent += Triple(loaded, kind, screen)
            return answer
        }
    }

    @Test fun theyAreMadeAnAdministratorOnceTheirProfileIsIn() = runTest {
        val person = mel()
        for (answer in listOf(UserEditSave.Saved(), UserEditSave.Refused("NOT THEM"), UserEditSave.Failed(UserEditor.NOT_CONFIRMED))) {
            val editing = Editing(answer)
            assertEquals(answer, makeAdministrator(session, flowOf(EditUserState.Loading, person), editing))
            assertEquals(listOf(Triple(person, "admin", emptyMap<String, Boolean>())), editing.sent)
        }
    }

    /** Their profile did not come, so nothing was sent: it says that, never that the server did not confirm a save. */
    @Test fun aProfileThatDoesNotComeIsSaidToBeUnread() = runTest {
        val unread = UserEditSave.Failed("Their profile could not be read, so nothing was saved. Check your connection and try again.")
        val never: Flow<EditUserState> = flow { emit(EditUserState.Loading); kotlinx.coroutines.awaitCancellation() }
        for (states in listOf(never, flowOf(EditUserState.NotFound(offline = true)), flowOf(EditUserState.NotFound(offline = false)), flowOf(EditUserState.Loading))) {
            val editing = Editing(UserEditSave.Saved())
            assertEquals(unread, makeAdministrator(session, states, editing))
            assertEquals(0, editing.sent.size)
        }
        assertEquals("waited for once, no longer than that", PERSON_WAIT_MILLIS, currentTime)
    }

    @Test fun withoutTheRulesOrTheRightNothingIsSent() = runTest {
        val editing = Editing(UserEditSave.Saved())
        assertEquals(UserEditSave.RulesUnavailable, makeAdministrator(session, flowOf(EditUserState.RulesUnavailable), editing))
        assertEquals(UserEditSave.Failed("This change can't be saved."), makeAdministrator(session, flowOf(mel(mayChangeType = false)), editing))
        assertEquals(0, editing.sent.size)
    }
}
