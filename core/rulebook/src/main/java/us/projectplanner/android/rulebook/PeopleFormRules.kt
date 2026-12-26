package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Edit user's access and the Add user form (1.128.0, web P226, P227, P229–P231; RULEBOOK §11). Web
// lib/canonical/userForms.ts (`editUserAccess`, `INVITE_EMAIL_PATTERN`, `inviteEmailValid`, `inviteDetailsError`,
// `addUserLeaveDaysCheck`, `addUserDefaultLineManagers`, `invitePlaceholderUserCreateFields`, `operativeCreatedNotices`) and
// staffTrade.ts (`STAFF_TRADE_TYPES`, `staffTradeComplete`).
//
// iOS twins: none yet (iOS hand-off 1.128.0). Until iOS syncs, iOS decides these in Swift: `UserStore.canOpenEditProfile`
// / `canEditTargetUserPermissions` and the `EditUserView` section conditions (editUserAccess), `StaffTradeType` /
// `StaffTradeTypeFormSection.isValid` (the trade list and check), `AddUserView.isValidEmail` and `canProceed` (the
// details check), `parseAnnualLeaveDaysForInvite` (leave days), the `managerAddingOperative` seed (default line
// manager), `FirebaseBackend.createUserInvitation`'s `AppUser(...)` (the placeholder) and
// `NotificationService.notifyOperativeInvited` (the notice). Kotlin passes the inputs and reads the answers back; a null
// return is "no answer".

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.asTexts(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

private fun JsonElement?.asObjects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

private suspend fun RulebookEngine.answer(function: String, vararg values: JsonElement): JsonElement? =
    call(function, args(*values)).valueOrNull()

// MARK: Edit user (P226)

/**
 * What the viewer may change on Edit user (`editUserAccess(...).sections`). Every field false when [EditUserAccess.canEdit]
 * is false.
 *
 * @property lineManagers the line managers row is editable (`canChangeLineManager`; never their own or the Super Admin's).
 * @property allowance the leave allowance switch.
 * @property sensitive VAT and UTR are editable (admins; not a ghost, nor, since 1.187.0, somebody of another company).
 * @property permissions the permission toggles are editable (not a ghost or the Super Admin).
 * @property changeUserType Change user type shows (admins; not a ghost or the Super Admin).
 * @property activeAction Deactivate / Reactivate shows (not themself or the Super Admin).
 * @property adminMembershipWrite the membership update is sent with Active (admins; web `setUserActive`).
 * @property trade the trade is editable (1.146.0, P303: whoever may edit the person, a ghost included); otherwise it is
 *   read only (`staffTradeLabel`).
 */
data class EditUserSections(
    val lineManagers: Boolean,
    val allowance: Boolean,
    val sensitive: Boolean,
    val permissions: Boolean,
    val changeUserType: Boolean,
    val activeAction: Boolean,
    val adminMembershipWrite: Boolean,
    val trade: Boolean = false,
) {
    companion object {
        /** View only: nothing may be changed. */
        val NONE = EditUserSections(false, false, false, false, false, false, false, false)
    }
}

/**
 * `editUserAccess`'s answer: [canEdit] "Edit profile" (true) or "View full profile" / View only (false).
 * [targetIsSuperAdmin] (1.147.0, P282): the person is shown as the Super Admin (their card and wording) — the
 * organisation's creator (ids compared without case) or a person marked Super Admin. It needs no viewer.
 */
data class EditUserAccess(val canEdit: Boolean, val sections: EditUserSections, val targetIsSuperAdmin: Boolean)

/**
 * The invitation the viewer sent the person, as `canChangeLineManager` takes it (RULEBOOK 1.33.0 §11): [accepted] once it
 * was used to join, [invitedBy] the sender's users id. iOS: `FirebaseBackend.loadSentInvitation`'s answer.
 */
data class SentInvitation(val accepted: Boolean, val invitedBy: String)

/**
 * `editUserAccess(viewer, target, { creatorUserId, organizationId, invitation })` (1.128.0, P226): who may edit whom on
 * Edit user and which sections show. [viewer] and [target] are users documents as stored, each with its `id`; [creatorUserId] the open
 * organisation's `creatorUserId` (the creator counts as the Super Admin even without `isSuperAdmin` stored);
 * [organizationId] the open organisation (an Operatives manager edits only an operative of this company, and since 1.187.0
 * `sections.sensitive` is false of somebody else whose own company is another one); [invitation] the
 * one the viewer sent the person, if any: until it is accepted an Operatives manager may change that operative's line
 * manager (`sections.lineManagers`; iOS `EditUserView.mayChangeLineManager`, `canChangeLineManager`). iOS:
 * `UserStore.canOpenEditProfile` / `canEditTargetUserPermissions` and `EditUserView`'s section conditions (Swift; no
 * wrapper yet); `targetIsSuperAdmin` is iOS `isOrganizationCreator` or `isSuperAdmin` (`EditUserView`'s Super Admin card).
 */
suspend fun RulebookEngine.editUserAccess(
    viewer: JsonObject,
    target: JsonObject,
    creatorUserId: String?,
    organizationId: String?,
    invitation: SentInvitation? = null,
): EditUserAccess? {
    val options = JsonObject(buildMap {
        put("creatorUserId", creatorUserId?.let(::JsonPrimitive) ?: JsonNull)
        if (organizationId != null) put("organizationId", JsonPrimitive(organizationId))
        if (invitation != null) {
            put("invitation", JsonObject(mapOf("accepted" to JsonPrimitive(invitation.accepted), "invitedBy" to JsonPrimitive(invitation.invitedBy))))
        }
    })
    val o = answer("editUserAccess", viewer, target, options) as? JsonObject ?: return null
    val s = o["sections"] as? JsonObject ?: return null
    return EditUserAccess(
        canEdit = o["canEdit"].asBool() ?: return null,
        targetIsSuperAdmin = o["targetIsSuperAdmin"].asBool() ?: return null,
        sections = EditUserSections(
            lineManagers = s["lineManagers"].asBool() ?: return null,
            allowance = s["allowance"].asBool() ?: return null,
            sensitive = s["sensitive"].asBool() ?: return null,
            permissions = s["permissions"].asBool() ?: return null,
            changeUserType = s["changeUserType"].asBool() ?: return null,
            activeAction = s["activeAction"].asBool() ?: return null,
            adminMembershipWrite = s["adminMembershipWrite"].asBool() ?: return null,
            trade = s["trade"].asBool() ?: return null,
        ),
    )
}

/**
 * `editUserAccess(viewer, target, { creatorUserId, organizationId }).canEdit` ([editUserAccess]) for many [targets] in trips
 * of 100 ([batchInTrips]), in order; null when any had no answer. For a list that offers what Edit user offers.
 */
suspend fun RulebookEngine.mayEditUsers(viewer: JsonObject, targets: List<JsonObject>, creatorUserId: String?, organizationId: String): List<Boolean>? {
    val options = JsonObject(mapOf("creatorUserId" to (creatorUserId?.let(::JsonPrimitive) ?: JsonNull), "organizationId" to JsonPrimitive(organizationId)))
    return batchInTrips(targets.map { RuleCall("editUserAccess", args(viewer, it, options)) })
        .map { answer -> (answer.valueOrNull() as? JsonObject)?.get("canEdit").asBool() ?: return null }
}

// MARK: Trade (P227)

/** One trade the picker offers (`STAFF_TRADE_TYPES`): [value] is stored as `tradeTypePreset`, [label] is shown. */
data class StaffTradeType(val value: String, val label: String)

/** `STAFF_TRADE_TYPES`: the trades in the iPhone's order, "Other" last. iOS: `StaffTradeType.pickerCases`. */
suspend fun RulebookEngine.staffTradeTypes(): List<StaffTradeType>? =
    constant("STAFF_TRADE_TYPES").valueOrNull().asObjects()?.map { row ->
        StaffTradeType(row["value"].asText() ?: return null, row["label"].asText() ?: return null)
    }

/**
 * `staffTradeComplete(preset, custom)`: a trade is chosen, and "Other" has its own words. iOS:
 * `StaffTradeTypeFormSection.isValid(presetRaw:customText:)`.
 */
suspend fun RulebookEngine.staffTradeComplete(preset: String, custom: String): Boolean? =
    answer("staffTradeComplete", JsonPrimitive(preset), JsonPrimitive(custom)).asBool()

/**
 * `editUserTradeError(before, after)` (1.146.0, P303): `EDIT_USER_TRADE_REQUIRED_MESSAGE` when the viewer changed the
 * trade and the new one is not complete (`staffTradeComplete`), else `Answered(null)`, so an old incomplete trade never
 * blocks another change. Each side is the stored `tradeTypePreset` / `tradeTypeCustom` (null for none). iOS:
 * `EditUserView.runPersistUserEdits`' `tradeDirty && !StaffTradeTypeFormSection.isValid` (Swift; no wrapper yet). Null:
 * no answer.
 */
suspend fun RulebookEngine.editUserTradeError(
    beforePreset: String?,
    beforeCustom: String?,
    afterPreset: String?,
    afterCustom: String?,
): Answered<String>? {
    fun side(preset: String?, custom: String?) = JsonObject(mapOf(
        "tradeTypePreset" to (preset?.let(::JsonPrimitive) ?: JsonNull),
        "tradeTypeCustom" to (custom?.let(::JsonPrimitive) ?: JsonNull),
    ))
    return when (val v = answer("editUserTradeError", side(beforePreset, beforeCustom), side(afterPreset, afterCustom))) {
        null -> null
        JsonNull -> Answered(null)
        else -> v.asText()?.let { Answered(it) }
    }
}

/** `EDIT_USER_TRADE_REQUIRED_MESSAGE` (1.146.0, P303): Edit user's refusal of an incomplete changed trade. */
suspend fun RulebookEngine.editUserTradeRequiredMessage(): String? = constant("EDIT_USER_TRADE_REQUIRED_MESSAGE").valueOrNull().asText()

// MARK: The Add user details step (P230)

/** `INVITE_EMAIL_PATTERN`: the iPhone's email expression, as text. */
suspend fun RulebookEngine.inviteEmailPattern(): String? = constant("INVITE_EMAIL_PATTERN").valueOrNull().asText()

/** `inviteEmailValid(email)`: the iPhone's email check (spaces around it ignored). iOS: `AddUserView.isValidEmail`. */
suspend fun RulebookEngine.inviteEmailValid(email: String): Boolean? = answer("inviteEmailValid", JsonPrimitive(email)).asBool()

/**
 * `inviteDetailsError({ firstName, surname, email, level, tradeTypePreset, tradeTypeCustom })`: the message that stops
 * Next on Add user's details step (names, the email, and for an operative or a manager a complete trade), or
 * `Answered(null)` when nothing does. iOS: `AddUserView.canProceed` step 2 with `tradeRequiredAndValid`.
 */
suspend fun RulebookEngine.inviteDetailsError(
    firstName: String,
    surname: String,
    email: String,
    level: String,
    tradeTypePreset: String,
    tradeTypeCustom: String,
): Answered<String>? {
    val draft = JsonObject(mapOf(
        "firstName" to JsonPrimitive(firstName),
        "surname" to JsonPrimitive(surname),
        "email" to JsonPrimitive(email),
        "level" to JsonPrimitive(level),
        "tradeTypePreset" to JsonPrimitive(tradeTypePreset),
        "tradeTypeCustom" to JsonPrimitive(tradeTypeCustom),
    ))
    return when (val v = answer("inviteDetailsError", draft)) {
        null -> null
        JsonNull -> Answered(null)
        else -> v.asText()?.let { Answered(it) }
    }
}

/**
 * `inviteNeedsTrade(level)` (1.147.0, P285): an invite at [level] must name a trade, so Add user's trade picker shows —
 * operatives and managers, never an admin. Null: no answer. iOS: `StaffTradeTypeFormSection` shown for an invited
 * operative or manager (`AddUserView.swift` :922).
 */
suspend fun RulebookEngine.inviteNeedsTrade(level: String): Boolean? = answer("inviteNeedsTrade", JsonPrimitive(level)).asBool()

// MARK: Around the save (P231)

/**
 * `addUserLeaveDaysCheck(typed, { daysPerYear })` (1.188.0, point 136): a person's own days of leave a year, asked before an
 * invite, a ghost or Edit user is saved. Less than 0 and more than 365 are refused in the words of the company's own
 * setting ([annualLeaveDaysPerYearCheck]); 0 is allowed for a person; blank or words are the company's days
 * [orgDaysPerYear]. Null: no answer. iOS has no wrapper yet (`AddUserView.parseAnnualLeaveDaysForInvite`).
 */
suspend fun RulebookEngine.addUserLeaveDaysCheck(typed: String, orgDaysPerYear: Double?): LeaveDaysCheck? = readLeaveDaysCheck(
    answer("addUserLeaveDaysCheck", JsonPrimitive(typed), JsonObject(mapOf("daysPerYear" to (orgDaysPerYear?.let(::JsonPrimitive) ?: JsonNull)))),
)

/**
 * `addUserDefaultLineManagers(viewer, { level, ghost })`: the line managers Add user starts with (a manager adding an
 * operative, a ghost included, starts with themself). [viewer] is the adder's users document with its `id`. iOS: the
 * `managerAddingOperative` seed in `AddUserView`.
 */
suspend fun RulebookEngine.addUserDefaultLineManagers(viewer: JsonObject, level: String, ghost: Boolean): List<String>? =
    answer(
        "addUserDefaultLineManagers",
        viewer,
        JsonObject(mapOf("level" to JsonPrimitive(level), "ghost" to JsonPrimitive(ghost))),
    ).asTexts()

/** What `invitePlaceholderUserCreateFields` came to. */
sealed interface InvitePlaceholder {
    /**
     * The whole placeholder: [set] written at [path] as a create, [serverTimeFields] the server's time, the write
     * metadata added when [withWriteMetadata].
     */
    data class Fields(
        val path: String,
        val documentId: String,
        val set: JsonObject,
        val serverTimeFields: List<String>,
        val withWriteMetadata: Boolean,
    ) : InvitePlaceholder

    /** [errors]: `missing_id`, `missing_email`, `missing_organization`, `missing_level`. */
    data class Refused(val errors: List<String>) : InvitePlaceholder
}

/**
 * `invitePlaceholderUserCreateFields(invitation, { userId })` (1.128.0, P229): the whole placeholder `users/{userId}` of an
 * invitation, from the invitation as stored ([invitation] is `invitationCreateFields`' answer). Pay is split after it as
 * before (`sharedDocumentPayWrite`, `payProfileWriteFieldsFromProfileWrite`). iOS: `FirebaseBackend.createUserInvitation`'s
 * `AppUser(...)` (Swift; no wrapper yet).
 */
suspend fun RulebookEngine.invitePlaceholderUserCreateFields(invitation: JsonObject, userId: String): InvitePlaceholder? {
    val o = answer("invitePlaceholderUserCreateFields", invitation, JsonObject(mapOf("userId" to JsonPrimitive(userId)))) as? JsonObject
        ?: return null
    return when (o["ok"].asBool()) {
        true -> InvitePlaceholder.Fields(
            path = o["path"].asText() ?: return null,
            documentId = o["documentId"].asText() ?: return null,
            set = o["set"] as? JsonObject ?: return null,
            serverTimeFields = o["serverTimeFields"].asTexts() ?: return null,
            withWriteMetadata = o["withWriteMetadata"].asBool() ?: return null,
        )
        false -> InvitePlaceholder.Refused(o["errors"].asTexts() ?: return null)
        null -> null
    }
}

/**
 * `operativeCreatedNotices(person, { organizationId, actorUserId, actorEmail, roster })` (1.128.0, P231): "Operative
 * added" to the organisation's admins, never the adder. [person] is `{ id, firstName, surname, email }`; [roster] the
 * organisation's people as `parseUserDocument` reads them. Each row is a `notificationCreateDocument` input (`id`,
 * `type`, `title`, `message`, `userId`, `actorUserId`, `organizationId`, `relatedId`, `catalogue`). iOS:
 * `NotificationService.notifyOperativeInvited` (Swift; no wrapper yet).
 */
suspend fun RulebookEngine.operativeCreatedNotices(
    person: JsonObject,
    organizationId: String,
    actorUserId: String,
    actorEmail: String?,
    roster: List<JsonObject>,
): List<JsonObject>? =
    answer(
        "operativeCreatedNotices",
        person,
        JsonObject(mapOf(
            "organizationId" to JsonPrimitive(organizationId),
            "actorUserId" to JsonPrimitive(actorUserId),
            "actorEmail" to (actorEmail?.let(::JsonPrimitive) ?: JsonNull),
            "roster" to JsonArray(roster),
        )),
    ).asObjects()
