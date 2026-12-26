package us.projectplanner.android.data

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.BatchWrite
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.rulebook.MemberDetailsHere
import us.projectplanner.android.rulebook.MemberDetailsPart
import us.projectplanner.android.rulebook.MemberDetailsRead
import us.projectplanner.android.rulebook.OrgMembershipWrite
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.memberDetailsPath
import us.projectplanner.android.rulebook.memberDetailsWrites

/**
 * A partial save of `users/{uid}` made in a company that is not the person's own, as `memberDetailsWrites` splits it (RULEBOOK
 * §11, §14, 1.195.0; web `userStore.prepareSaveUser` and `ownDetailsSave.ts`).
 *
 * @param account what is left for `users/{uid}`; with nothing in it that document is not written, not even its write metadata.
 * @param record what goes on this company's record of the person; null: no detail changes.
 * @param refused the details this writer may not change here: with any, nothing of the save is written.
 */
internal class MemberDetailsSplit(val account: MemberDetailsPart, val record: BatchWrite?, val refused: List<String>) {
    /** Every write of it, for one batch; the account's with the write metadata. */
    fun ops(personId: String): List<BatchWrite> = listOfNotNull(
        account.takeUnless { it.isEmpty }?.let {
            BatchWrite.UpdateDocument("users/$personId", RulebookWrite(it.set, it.remove), withMetadata = true, serverTimeFields = it.serverTimeFields)
        },
        record,
    )
}

/** [MemberDetailsSplit] of [set], [remove] and [serverTimeFields]. Null: no rulebook answer. */
internal suspend fun memberDetailsSplit(
    engine: RulebookEngine, writer: FirestoreWriter, organizationId: String, homeOrganizationId: JsonElement?, personId: String,
    set: JsonObject, remove: List<String>, serverTimeFields: List<String>, writerUserId: String, writerIsAdmin: Boolean,
): MemberDetailsSplit? {
    val split = engine.memberDetailsWrites(organizationId, homeOrganizationId, personId, set, remove, serverTimeFields, writerUserId, writerIsAdmin) ?: return null
    val record = split.record?.let { recordOp(writer, split.recordPath ?: return null, it) }
    return MemberDetailsSplit(split.account, record, split.refused)
}

/** The merge at [path]: it makes a record that is not there. Its `updatedBy` and `updatedFrom` are the rule's own. */
private fun recordOp(writer: FirestoreWriter, path: String, part: MemberDetailsPart): BatchWrite {
    val gone = part.remove.associateWith { JsonPrimitive(GONE) }
    return BatchWrite.SetDocument(
        path, JsonObject(part.set + gone), withMetadata = false, merge = true, serverTimeFields = part.serverTimeFields,
        tokens = if (gone.isEmpty()) emptyMap() else mapOf(GONE to writer.deleteField),
    )
}

/**
 * This company's record of [personId] from the server now; [MemberDetailsRead.Failed] when it could not be read: what is not
 * there could then not be told from what is empty. Null: no rulebook answer.
 */
internal suspend fun readMemberDetails(engine: RulebookEngine, reads: UserDeleteReads?, organizationId: String, personId: String): MemberDetailsHere? {
    val path = (engine.memberDetailsPath(organizationId, personId) ?: return null).value ?: return MemberDetailsHere.Failed
    return when (val read = reads?.document(path)) {
        is ServerRead.Found -> MemberDetailsHere(read.value, MemberDetailsRead.Loaded)
        is ServerRead.Failed, null -> MemberDetailsHere.Failed
    }
}

/**
 * [write] on the membership at [path] of [organizationId] (`membershipTogglesWrite`): one that is not there is made whole, with
 * the company's id as the app has it, and one that is there takes the changed fields alone. Its `updatedAt` is the server's.
 */
internal fun membershipTogglesOp(path: String, organizationId: String, write: OrgMembershipWrite): BatchWrite =
    if (write.create) {
        BatchWrite.SetDocument(
            path, JsonObject(mapOf("organizationId" to JsonPrimitive(organizationId)) + write.fields), withMetadata = false, merge = true,
            serverTimeFields = write.serverTimeFields,
        )
    } else {
        BatchWrite.UpdateDocument(path, RulebookWrite(write.fields, write.remove), withMetadata = false, serverTimeFields = write.serverTimeFields)
    }

private const val GONE = "\u0000pp-member-detail:gone"
