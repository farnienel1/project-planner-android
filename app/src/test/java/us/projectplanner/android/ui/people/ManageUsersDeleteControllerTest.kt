package us.projectplanner.android.ui.people

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.AllowanceToggle
import us.projectplanner.android.data.EditUserState
import us.projectplanner.android.data.PersonState
import us.projectplanner.android.data.ProfilePay
import us.projectplanner.android.data.SensitiveFields
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UserDeleteResult
import us.projectplanner.android.data.UserDeleting
import us.projectplanner.android.rulebook.DeleteUserQuestion
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.LineManagerOptions

/**
 * Manage users' row Delete (parity A55, known issue #250): the menu opens only when the rulebook's `userDeleteRefusal`
 * allows the delete ([EditUserState.Ready.deleteAllowed]), and only online; Delete asks first in the rulebook's
 * words (`deleteUserQuestion`); the delete is the rulebook's ([UserDeleting]) and a refusal
 * shows its message.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ManageUsersDeleteControllerTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val session = Session("a1", "a@x.test", "org1", "Org", "Europe/London", "admin", json("{}"), json("{}"))

    private fun ready(allowed: Boolean = true, id: String = "o1", canEditDelete: Boolean = allowed): EditUserState.Ready {
        val person = json("""{"id":"$id","firstName":"Olly","surname":"Operative"}""")
        return EditUserState.Ready(
            summary = PersonState.Ready(person, "Operative", "", "active", "—", "Mia Manager", ProfilePay.Hidden, emptyList(), false, 0, false),
            stored = person, person = person, roster = emptyList(), storedRoster = emptyList(), members = null,
            level = "operative", isSelf = false, viewerIsAdmin = true, ghost = false, superAdmin = false, canEdit = true,
            sections = EditUserSections(true, true, true, true, true, true, true), canChangeLineManager = true, canWriteName = true,
            permissionRows = emptyList(), candidates = emptyList(), selectedLineManagerIds = listOf("m1"), hasNoLineManager = false,
            lineManagerOptions = LineManagerOptions(required = true, allowsNoLineManager = false, noLineManagerLabel = "", noLineManagerHelp = ""),
            outOfSyncMessage = null, repairLevel = null,
            allowance = AllowanceToggle("Annual leave allowance", "d", "n", on = true), sensitive = SensitiveFields.HeldByAdmin("HELD"), active = true,
            lineManagerLockedMessage = "LOCKED", adminLockedMessage = "ADMIN", nameRefusedMessage = "NAME",
            onlineOnlyMessage = "ONLINE ONLY", pendingSyncLabel = "Pending sync", offline = false, canDelete = canEditDelete, deleteAllowed = allowed,
        )
    }

    private class FakeDeleting(var answer: UserDeleteResult = UserDeleteResult.Deleted()) : UserDeleting {
        val deleted = mutableListOf<String>()
        /** Whether the list still showed them, as each delete was told. */
        val shown = mutableListOf<Boolean>()
        override suspend fun delete(session: Session, loaded: EditUserState.Ready, stillShown: suspend () -> Boolean): UserDeleteResult {
            shown += stillShown()
            deleted += loaded.stored["id"].toString().trim('"')
            return answer
        }
    }

    private fun question(id: String) = DeleteUserQuestion("TITLE", "DELETE $id?", "KEEP", "GO")

    private class Run(val controller: ManageUsersDeleteController, val deleting: FakeDeleting, val notices: UserDeleteNotices, val online: MutableStateFlow<Boolean>, val asked: MutableList<String>)

    private fun TestScope.start(
        state: (String) -> Flow<EditUserState> = { flowOf(ready()) },
        deleting: FakeDeleting = FakeDeleting(),
        online: Boolean = true,
        words: suspend (EditUserState.Ready) -> DeleteUserQuestion? = { question(it.stored.getValue("id").jsonPrimitive.content) },
    ): Run {
        val notices = UserDeleteNotices()
        val connection = MutableStateFlow(online)
        val asked = mutableListOf<String>()
        val controller = ManageUsersDeleteController(backgroundScope, session, { id -> asked += id; state(id) }, words, deleting, notices, connection)
        return Run(controller, deleting, notices, connection, asked)
    }

    @Test
    fun aLongPressOffersDeleteThenAsksThenDeletes() = runTest {
        val run = start()
        run.controller.longPress("o1")
        runCurrent()
        assertEquals("o1", run.controller.ui.value.menuFor)
        run.controller.chooseDelete()
        runCurrent()
        assertNull(run.controller.ui.value.menuFor)
        assertEquals(RowDeleteTarget("o1", question("o1")), run.controller.ui.value.confirm)
        assertTrue(run.deleting.deleted.isEmpty())
        run.controller.confirm()
        runCurrent()
        assertEquals(listOf("o1"), run.deleting.deleted)
        assertEquals(RowDeleteUi(), run.controller.ui.value)
    }

    /** No words from the rulebook: there is nothing to press Delete on, and Try again asks once more. */
    @Test
    fun withoutTheRulebooksQuestionNobodyIsDeleted() = runTest {
        var answers = false
        val run = start(words = { if (answers) question("o1") else null })
        run.controller.longPress("o1")
        runCurrent()
        run.controller.chooseDelete()
        runCurrent()
        assertEquals(RowDeleteTarget("o1", null), run.controller.ui.value.confirm)
        run.controller.confirm()
        runCurrent()
        assertTrue(run.deleting.deleted.isEmpty())
        answers = true
        run.controller.askAgain()
        runCurrent()
        assertEquals(RowDeleteTarget("o1", question("o1")), run.controller.ui.value.confirm)
        run.controller.confirm()
        runCurrent()
        assertEquals(listOf("o1"), run.deleting.deleted)
    }

    /** The page closed while the words were on their way: they open nothing on the next visit. */
    @Test
    fun aQuestionThatComesAfterThePageClosedOpensNothing() = runTest {
        val slow = CompletableDeferred<DeleteUserQuestion?>()
        val run = start(words = { slow.await() })
        run.controller.longPress("o1")
        runCurrent()
        run.controller.chooseDelete()
        runCurrent()
        run.controller.close()
        slow.complete(question("o1"))
        runCurrent()
        assertEquals(RowDeleteUi(), run.controller.ui.value)
    }

    @Test
    fun whenTheRulebookRefusesTheRowOffersNothing() = runTest {
        val run = start(state = { flowOf(ready(allowed = false)) })
        run.controller.longPress("o1")
        runCurrent()
        assertNull(run.controller.ui.value.menuFor)
    }

    @Test
    fun noRulesOrNoPersonOffersNothing() = runTest {
        listOf<EditUserState>(EditUserState.RulesUnavailable, EditUserState.NotFound(offline = false)).forEach { answer ->
            val run = start(state = { flowOf(answer) })
            run.controller.longPress("o1")
            runCurrent()
            assertNull(run.controller.ui.value.menuFor)
        }
    }

    @Test
    fun itWaitsForThePersonsReadsAndGivesUpQuietly() = runTest {
        val states = MutableStateFlow<EditUserState>(EditUserState.Loading)
        val run = start(state = { states })
        run.controller.longPress("o1")
        runCurrent()
        assertNull(run.controller.ui.value.menuFor)
        states.value = ready()
        runCurrent()
        assertEquals("o1", run.controller.ui.value.menuFor)

        val stuck = start(state = { MutableStateFlow(EditUserState.Loading) })
        stuck.controller.longPress("o1")
        advanceTimeBy(ManageUsersDeleteController.LOAD_WAIT_MS + 1)
        runCurrent()
        assertNull(stuck.controller.ui.value.menuFor)
    }

    @Test
    fun offlineTheRowOffersNothing() = runTest {
        val run = start(online = false)
        run.controller.longPress("o1")
        runCurrent()
        assertNull(run.controller.ui.value.menuFor)
        assertTrue(run.asked.isEmpty())
    }

    @Test
    fun goingOfflineBeforeConfirmingSendsNothing() = runTest {
        val run = start()
        run.controller.longPress("o1")
        runCurrent()
        run.controller.chooseDelete()
        runCurrent()
        run.online.value = false
        run.controller.confirm()
        runCurrent()
        assertTrue(run.deleting.deleted.isEmpty())
    }

    @Test
    fun cancelWritesNothing() = runTest {
        val run = start()
        run.controller.longPress("o1")
        runCurrent()
        run.controller.chooseDelete()
        runCurrent()
        run.controller.cancel()
        run.controller.confirm()
        runCurrent()
        assertNull(run.controller.ui.value.confirm)
        assertTrue(run.deleting.deleted.isEmpty())
    }

    @Test
    fun aRefusalOrFailureShowsCouldNotDeleteWithItsMessage() = runTest {
        listOf(
            UserDeleteResult.Refused("REFUSED") to "REFUSED",
            UserDeleteResult.Failed("FAILED") to "FAILED",
            UserDeleteResult.Offline to "ONLINE ONLY",
            UserDeleteResult.RulesUnavailable to "Couldn't load the rules — try again",
        ).forEach { (answer, message) ->
            val run = start(deleting = FakeDeleting(answer))
            run.controller.longPress("o1")
            runCurrent()
            run.controller.chooseDelete()
            runCurrent()
            run.controller.confirm()
            runCurrent()
            assertEquals(message, run.controller.ui.value.error)
            assertFalse(run.controller.ui.value.busy)
            run.controller.errorShown()
            assertNull(run.controller.ui.value.error)
        }
    }

    /** Rulebook 1.186.0: a delete nobody knows the end of is told as no failure, over whatever page is open; a row still there can be pressed again. */
    @Test
    fun aDeleteNobodyKnowsTheEndOfIsNotCalledFailed() = runTest {
        val deleting = FakeDeleting(UserDeleteResult.Unknown("NOT KNOWN YET"))
        var there: EditUserState = ready()
        val run = start(state = { flowOf(there) }, deleting = deleting)
        fun press() {
            run.controller.longPress("o1")
            runCurrent()
            run.controller.chooseDelete()
            runCurrent()
            run.controller.confirm()
            runCurrent()
        }
        press()
        assertEquals(RowDeleteUi(), run.controller.ui.value)
        val told = run.notices.first(session).first()!!
        assertEquals("NOT KNOWN YET" to UserDeleteNotices.End.UNKNOWN, told.text to told.end)
        deleting.answer = UserDeleteResult.Deleted()
        press()
        assertEquals(listOf("o1", "o1"), deleting.deleted)
        assertEquals(RowDeleteUi(), run.controller.ui.value)
        // Firestore leaves them out of the list: there is no row to press again.
        run.controller.longPress("o1")
        runCurrent()
        run.controller.chooseDelete()
        runCurrent()
        there = EditUserState.NotFound(offline = false)
        run.controller.confirm()
        runCurrent()
        assertEquals(listOf(true, true, false), deleting.shown)
    }

    @Test
    fun aKeptWithoutRecordDeleteLeavesItsNoticeForWhoDeleted() = runTest {
        val run = start(deleting = FakeDeleting(UserDeleteResult.Deleted(notice = "NOTICE")))
        run.controller.longPress("o1")
        runCurrent()
        run.controller.chooseDelete()
        runCurrent()
        run.controller.confirm()
        runCurrent()
        assertEquals("NOTICE", run.notices.first(session).first()?.text)
        assertNull(run.controller.ui.value.error)
    }

    /** The row asks `userDeleteRefusal` alone, as iOS's row: Edit user's own gate (`canDelete`) does not hide it. */
    @Test
    fun theRowAsksTheDeleteRuleAloneNotEditUsersGate() = runTest {
        val run = start(state = { flowOf(ready(allowed = true, canEditDelete = false)) })
        run.controller.longPress("o1")
        runCurrent()
        assertEquals("o1", run.controller.ui.value.menuFor)
    }

    /** A long press on another row while "Delete User" is open never changes who is deleted (review of #345). */
    @Test
    fun onlyThePersonTheAlertNamesIsDeleted() = runTest {
        val run = start(state = { id -> flowOf(ready(id = id)) })
        run.controller.longPress("o1")
        runCurrent()
        run.controller.chooseDelete()
        runCurrent()
        run.controller.longPress("o2")
        runCurrent()
        run.controller.confirm()
        runCurrent()
        assertEquals(listOf("o1"), run.deleting.deleted)
    }

    /** A slow first long press is dropped by a second one: the menu, the alert and the delete are the second row's. */
    @Test
    fun aSlowFirstLongPressNeverOpensOverTheSecond() = runTest {
        val slow = MutableStateFlow<EditUserState>(EditUserState.Loading)
        val run = start(state = { id -> if (id == "o1") slow else flowOf(ready(id = id)) })
        run.controller.longPress("o1")
        runCurrent()
        run.controller.longPress("o2")
        runCurrent()
        assertEquals("o2", run.controller.ui.value.menuFor)
        run.controller.chooseDelete()
        slow.value = ready(id = "o1")
        runCurrent()
        assertEquals(RowDeleteTarget("o2", question("o2")), run.controller.ui.value.confirm)
        run.controller.confirm()
        runCurrent()
        assertEquals(listOf("o2"), run.deleting.deleted)
    }

    /** Known issue #815: a notification tap closed Manage users with its question open; the next visit showed it again. */
    @Test
    fun oncePageClosesItsMenuAndQuestionGoButADeleteRunsOn() = runTest {
        val run = start()
        run.controller.longPress("o1")
        runCurrent()
        run.controller.close()
        assertEquals(RowDeleteUi(), run.controller.ui.value)
        run.controller.longPress("o1")
        runCurrent()
        run.controller.chooseDelete()
        runCurrent()
        run.controller.close()
        assertEquals(RowDeleteUi(), run.controller.ui.value)
        assertTrue(run.deleting.deleted.isEmpty())
        // Pressed, then the page closed before the answer.
        run.controller.longPress("o1")
        runCurrent()
        run.controller.chooseDelete()
        runCurrent()
        run.controller.confirm()
        run.controller.close()
        runCurrent()
        assertEquals(listOf("o1"), run.deleting.deleted)
        assertEquals(RowDeleteUi(), run.controller.ui.value)
    }
}
