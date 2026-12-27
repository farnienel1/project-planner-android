package us.projectplanner.android.data

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.memberNamePath
import us.projectplanner.android.rulebook.memberNameValidationError
import us.projectplanner.android.rulebook.memberNameWriteFields
import us.projectplanner.android.rulebook.parseMemberNames
import us.projectplanner.android.rulebook.text

/**
 * Edit user's save for a manager with Operatives whose own company is another one ([EditUserState.Ready.visitor], 1.201.1, P968; web
 * `saveMemberName`): this company's own name for the person, `organizations/{org}/memberNames/{uid}`, and no other document: never their
 * account, their Operatives entry or the claim on their email. The path, the check and the fields are the rulebook's (`memberNamePath`,
 * `memberNameValidationError`, `memberNameWriteFields`). The part of the name nobody changed on the page is written back as it is stored
 * now (`parseMemberNameDocuments`), never as the page opened with it (RULEBOOK §1).
 */
internal suspend fun saveNameHere(engine: RulebookEngine, writer: FirestoreWriter, session: Session, edit: UserEdit, notConfirmed: String, waitMillis: Long): UserEditSave {
    val loaded = edit.loaded
    // The page offers the name alone, so anything else is not from it.
    val typed = edit.name?.takeUnless { edit.copy(name = null).hasChanges } ?: return UserEditSave.RulesUnavailable
    if (!loaded.visitor.editsName) return UserEditSave.Refused(loaded.nameRefusedMessage)
    val refusal = engine.memberNameValidationError(typed.firstName, typed.surname) ?: return UserEditSave.RulesUnavailable
    refusal.value?.let { return UserEditSave.Refused(it) }
    val id = loaded.stored.text("id").orEmpty()
    val path = engine.memberNamePath(session.organizationId, id) ?: return UserEditSave.RulesUnavailable
    val result = withTimeoutOrNull(waitMillis) {
        writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(path)?.let { (engine.parseMemberNames(listOf(StoredDocument(id, it))) ?: noAnswer()).values.singleOrNull() as? JsonObject }
            fun part(field: String, typed: String) =
                stored?.text(field)?.takeIf { typed.trim() == loaded.person.text(field).orEmpty().trim() } ?: typed
            val fields = engine.memberNameWriteFields(part("firstName", typed.firstName), part("surname", typed.surname), session.uid) ?: noAnswer()
            set(path, fields, withMetadata = false, serverTimeFields = listOf("updatedAt"))
        }
    }
    return when (result) {
        // As every save of this page (RULEBOOK §2): what the server has not confirmed is not saved.
        null -> UserEditSave.Failed(notConfirmed)
        is TransactionResult.Committed -> UserEditSave.Saved()
        TransactionResult.RulesUnavailable -> UserEditSave.RulesUnavailable
        TransactionResult.NotAllowed -> UserEditSave.Refused(loaded.nameRefusedMessage)
        is TransactionResult.Failed -> if (result.code == "permission-denied") UserEditSave.Refused(loaded.nameRefusedMessage) else UserEditSave.Failed(result.message)
    }
}
