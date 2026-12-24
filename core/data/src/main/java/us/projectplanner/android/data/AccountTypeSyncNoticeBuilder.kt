package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.accountTypeOutOfSyncMessage
import us.projectplanner.android.rulebook.accountTypeSyncStates
import us.projectplanner.android.rulebook.rosterPeople

/**
 * What the partly saved user type notice compares with: the open organisation's `members` map
 * ([AccountTypeSyncInput.members]), as iOS `organizationMembersSnapshot`.
 */
internal sealed interface MembersRead {
    /** The organisation document has not answered yet. */
    data object Unread : MembersRead

    /** [members] null when there is no organisation document or its read failed (known issue #107 (7)). */
    data class Read(val members: AccountTypeSyncInput.Members?) : MembersRead
}

/**
 * The organisation document's reads as [MembersRead]: [MembersRead.Unread] until it answers, then each answer. A failed
 * read is no `members` map (null), so the notice hides; iOS keeps its last snapshot instead (known issue #107 (7)).
 */
internal fun membersReads(organization: Flow<Live>): Flow<MembersRead> = organization
    .map<Live, MembersRead> { live ->
        val rows = live as Live.Rows
        MembersRead.Read(if (rows.failedSources > 0) null else AccountTypeSyncInput.members(rows.items.firstOrNull()))
    }
    .onStart { emit(MembersRead.Unread) }
    .distinctUntilChanged()

/**
 * The Manage Users notice of people whose user type was only partly saved (parity A55; RULEBOOK §11 1.12.2). iOS
 * `ManageUsersView.usersWithAccountTypeOutOfSync` / `accountTypeOutOfSyncNotice` through
 * `CanonicalBusinessEngine.accountTypeSyncState` and `accountTypeOutOfSyncMessage`. Kotlin decides nothing: who is
 * listed is `accountTypeSyncState`'s `inSync`, the words are `ACCOUNT_TYPE_OUT_OF_SYNC_MESSAGE`, and who may see it is
 * [PeopleState.Ready.viewerIsAdmin] (the session's rulebook `permissionLevelOf`).
 */
internal class AccountTypeSyncNoticeBuilder(private val engine: RulebookEngine, private val organizationId: String) {
    /**
     * Admins only; the active people on the lists (`rosterListFor` then `rosterSegment` "active", as iOS
     * `rosterListed(organizationUsers, segment: .active)`), each asked `accountTypeSyncState` against [read]'s `members`
     * map (absent when the organisation stores none) in one batched trip, with their `sameEmailUserIds` from
     * `rosterPeople([roster])` (1.132.0 row 5, as iOS `accountTypeSyncState(in:)`). [roster] null: not everybody on it has
     * been asked for yet, so nobody is named (known issue #392).
     */
    suspend fun notice(ready: PeopleState.Ready, read: MembersRead, roster: List<JsonObject>?): AccountTypeSyncNotice {
        if (!ready.viewerIsAdmin) return AccountTypeSyncNotice.Hidden
        val members = when (read) {
            MembersRead.Unread -> return AccountTypeSyncNotice.Loading
            is MembersRead.Read -> read.members ?: return AccountTypeSyncNotice.Hidden
        }
        if (roster == null) return AccountTypeSyncNotice.Loading
        val active = ACTIVE_KINDS.flatMap { ready.lists[it].orEmpty() }.filter { it.segment == SEGMENT_ACTIVE }.map { it.person }
        if (active.isEmpty()) return AccountTypeSyncNotice.Hidden
        val folded = engine.rosterPeople(roster)?.people ?: return AccountTypeSyncNotice.RulesUnavailable
        val sameEmail = AccountTypeSyncInput.sameEmailIds(folded)
        val subjects = active.map { AccountTypeSyncInput.subject(it, sameEmail[it.idText()] ?: JsonArray(emptyList())) }
        val states = engine.accountTypeSyncStates(subjects, organizationId, members.roles)
            ?: return AccountTypeSyncNotice.RulesUnavailable
        val out = active.filterIndexed { i, _ -> !states[i].inSync }
        if (out.isEmpty()) return AccountTypeSyncNotice.Hidden
        val message = engine.accountTypeOutOfSyncMessage() ?: return AccountTypeSyncNotice.RulesUnavailable
        return AccountTypeSyncNotice.Shown(out, message)
    }

    private fun JsonObject.idText(): String? = (this["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private companion object {
        /** The lists in iOS's order (`rosterListFor` kinds). */
        val ACTIVE_KINDS = listOf("admins", "managers", "operatives")

        /** The `rosterSegment` answer for the Active segment. */
        const val SEGMENT_ACTIVE = "active"
    }
}
