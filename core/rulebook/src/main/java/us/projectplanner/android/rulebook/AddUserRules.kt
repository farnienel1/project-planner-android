package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

// The Add user wizard (parity A57; RULEBOOK §8, §11, §16). Web lib/canonical/permissionLevels.ts
// (`addUserPermissionDefaults`), ghostOperatives.ts (`canCreateGhost`, `ghostToggleVisible`, `ghostAddFormRows`,
// `ghostCreateError`, `ghostCreateWrites`, the GHOST_* words), platformConfig.ts (`ghostAccountsEnabled`),
// duplicateUserNames.ts (`usersWithSameName`, `sameNamePersonContactLabel`, the DUPLICATE_NAME_* words),
// createDocuments.ts (`invitationCreateFields`), inviteAccept.ts (`invitationIsOperativeOnly`,
// `invitationProfileFields`), inviteEmailClaim.ts (`inviteEmailOrgLookupConstraints`, `resolveInviteEmailClaim`,
// `invitePlaceholderUserWriteFields`), userProfile.ts (`userCreateRequiresAgeConfirmation`), lineManagers.ts
// (`lineManagerSelectionAfterLevelChange`, `inviteDraftLineManagerSubject`), payRate.ts (`payRateRequiredError`),
// payAccess.ts (`canChangePersonPay`), payProfile.ts (`sharedDocumentPayWrite`, `payProfileWriteFieldsFromProfileWrite`,
// `payProfilePath`) and annualLeaveBalance.ts (`leaveYearEndMonth`, `validateLeaveYearMonths`).
//
// iOS twins: the `CanonicalBusinessEngine` wrappers of the same names (`AddUserView.swift`, `UserStore+Ghosts.swift`,
// `FirebaseBackend.createUserInvitation`, `DuplicateNameRulebook`, `AddUserLineManagerSelection`). Kotlin passes the
// inputs and reads the answers back; a null return is "no answer".

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.asTexts(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

private fun JsonElement?.asObjects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

private suspend fun RulebookEngine.answer(function: String, vararg values: JsonElement): JsonElement? =
    call(function, args(*values)).valueOrNull()

private suspend fun RulebookEngine.text(name: String): String? = constant(name).valueOrNull().asText()

/** A text-or-null answer: [Answered] with null for the rulebook's null, null for no answer. */
private fun nullableText(answer: JsonElement?): Answered<String>? = when (answer) {
    null -> null
    JsonNull -> Answered(null)
    else -> answer.asText()?.let { Answered(it) }
}

// MARK: Permission defaults (§11)

/** `addUserPermissionDefaults(level)`: the toggles a new person of [level] starts with. iOS: `AddUserPermissionSeeding`. */
suspend fun RulebookEngine.addUserPermissionDefaults(level: String): Map<String, Boolean>? =
    (answer("addUserPermissionDefaults", JsonPrimitive(level)) as? JsonObject)?.mapValues { (_, v) -> v.asBool() ?: return null }

// MARK: Ghost accounts (§11, §18; 1.34.0)

/** `canCreateGhost(viewer)`. iOS: `GhostRulebook.canCreateGhost`. */
suspend fun RulebookEngine.canCreateGhost(viewer: JsonObject): Boolean? = answer("canCreateGhost", viewer).asBool()

/** `ghostAccountsEnabled(config, organizationId)`: the `platformConfig/app` switch. iOS: `SecuritySwitchContext.ghostAccounts`. */
suspend fun RulebookEngine.ghostAccountsEnabled(config: JsonObject?, organizationId: String): Boolean? =
    answer("ghostAccountsEnabled", config ?: JsonNull, JsonPrimitive(organizationId)).asBool()

/** `ghostToggleVisible({ canCreateGhost, ghostAccountsEnabled })`. iOS: `CanonicalBusinessEngine.ghostToggleVisible`. */
suspend fun RulebookEngine.ghostToggleVisible(canCreateGhost: Boolean, ghostAccountsEnabled: Boolean): Boolean? =
    answer(
        "ghostToggleVisible",
        JsonObject(mapOf("canCreateGhost" to JsonPrimitive(canCreateGhost), "ghostAccountsEnabled" to JsonPrimitive(ghostAccountsEnabled))),
    ).asBool()

/** One Add user form field and whether it shows (`ghostAddFormRows`). */
data class GhostFormRow(val field: String, val visible: Boolean, val required: Boolean)

/** `ghostAddFormRows({ ghost, canCreateGhost, ghostAccountsEnabled })`. iOS: `CanonicalBusinessEngine.ghostAddFormRows`. */
suspend fun RulebookEngine.ghostAddFormRows(ghost: Boolean, canCreateGhost: Boolean, ghostAccountsEnabled: Boolean): List<GhostFormRow>? =
    answer(
        "ghostAddFormRows",
        JsonObject(
            mapOf(
                "ghost" to JsonPrimitive(ghost),
                "canCreateGhost" to JsonPrimitive(canCreateGhost),
                "ghostAccountsEnabled" to JsonPrimitive(ghostAccountsEnabled),
            ),
        ),
    ).asObjects()?.map { r ->
        GhostFormRow(r["field"].asText() ?: return null, r["visible"].asBool() ?: return null, r["required"].asBool() ?: return null)
    }

/** `ghostCreateError(draft, { roster })`: [Answered] null when the ghost can be saved. iOS: same name. */
suspend fun RulebookEngine.ghostCreateError(draft: JsonObject, roster: List<JsonObject>): Answered<String>? =
    nullableText(answer("ghostCreateError", draft, JsonObject(mapOf("roster" to JsonArray(roster)))))

/** One document of a ghost plan: written whole, with SDK server time in [serverTimeFields]. */
data class PlannedDocument(val path: String, val fields: JsonObject, val serverTimeFields: List<String>)

/** `ghostCreateWrites`: `users/{ghostId}`, then the pay profile while `privatePay` is on. */
data class GhostCreatePlan(val user: PlannedDocument, val payProfile: PlannedDocument?)

private fun plannedDocument(row: JsonElement?): PlannedDocument? {
    val o = row as? JsonObject ?: return null
    return PlannedDocument(o["path"].asText() ?: return null, o["fields"] as? JsonObject ?: return null, o["serverTimestampFields"].asTexts() ?: return null)
}

/**
 * `ghostCreateWrites({ organizationId, ghostId, draft, actorUserId, platform: 'android', privatePay, roster })`. Null for
 * no answer or a refused draft. iOS: `CanonicalBusinessEngine.ghostCreateWrites` (`UserStore.createGhost`).
 */
suspend fun RulebookEngine.ghostCreateWrites(
    organizationId: String,
    ghostId: String,
    draft: JsonObject,
    actorUserId: String,
    privatePay: Boolean,
    roster: List<JsonObject>,
): GhostCreatePlan? {
    val input = JsonObject(
        mapOf(
            "organizationId" to JsonPrimitive(organizationId),
            "ghostId" to JsonPrimitive(ghostId),
            "draft" to draft,
            "actorUserId" to JsonPrimitive(actorUserId),
            "platform" to JsonPrimitive("android"),
            "privatePay" to JsonPrimitive(privatePay),
            "roster" to JsonArray(roster),
        ),
    )
    val plan = answer("ghostCreateWrites", input) as? JsonObject ?: return null
    val pay = plan["payProfile"]
    return GhostCreatePlan(
        plannedDocument(plan["user"]) ?: return null,
        if (pay == null || pay is JsonNull) null else plannedDocument(pay) ?: return null,
    )
}

/** The ghost words Add user shows. iOS: `CanonicalBusinessEngine.ghostToggleLabel` and friends. */
data class GhostWords(
    val toggleLabel: String,
    val toggleHelp: String,
    val explanation: String,
    val rateRequired: String,
    val lineManagerRequired: String,
    val lineManagerInvalid: String,
    val createRefused: String,
)

suspend fun RulebookEngine.ghostWords(): GhostWords? = GhostWords(
    toggleLabel = text("GHOST_TOGGLE_LABEL") ?: return null,
    toggleHelp = text("GHOST_TOGGLE_HELP") ?: return null,
    explanation = text("GHOST_OPERATIVE_EXPLANATION") ?: return null,
    rateRequired = text("GHOST_RATE_REQUIRED_MESSAGE") ?: return null,
    lineManagerRequired = text("GHOST_LINE_MANAGER_REQUIRED_MESSAGE") ?: return null,
    lineManagerInvalid = text("GHOST_LINE_MANAGER_INVALID_MESSAGE") ?: return null,
    createRefused = text("GHOST_CREATE_REFUSED_MESSAGE") ?: return null,
)

// MARK: Same name (§11, 1.36.0)

/** One person with the same first and last name (`usersWithSameName`). */
data class SameNamePerson(val id: String, val displayName: String, val email: String, val ghost: Boolean, val segment: String)

/** `usersWithSameName(roster, { firstName, lastName }, { claimedEmails })`. iOS: `CanonicalBusinessEngine.usersWithSameName`. */
suspend fun RulebookEngine.usersWithSameName(roster: List<JsonObject>, firstName: String, lastName: String, claimedEmails: List<String>?): List<SameNamePerson>? =
    answer(
        "usersWithSameName",
        JsonArray(roster),
        JsonObject(mapOf("firstName" to JsonPrimitive(firstName), "lastName" to JsonPrimitive(lastName))),
        JsonObject(mapOf("claimedEmails" to (claimedEmails?.let { list -> JsonArray(list.map(::JsonPrimitive)) } ?: JsonNull))),
    ).asObjects()?.map { p ->
        SameNamePerson(
            p["id"].asText() ?: return null,
            p["displayName"].asText() ?: return null,
            p["email"].asText().orEmpty(),
            p["ghost"].asBool() ?: false,
            p["segment"].asText().orEmpty(),
        )
    }

/** `sameNamePersonContactLabel({ email, ghost })`. iOS: same name. */
suspend fun RulebookEngine.sameNamePersonContactLabel(email: String, ghost: Boolean): String? =
    answer("sameNamePersonContactLabel", JsonObject(mapOf("email" to JsonPrimitive(email), "ghost" to JsonPrimitive(ghost)))).asText()

/** `rosterStatusLabel(profile)`: "Active", "Inactive" or "Pending" for a roster row (`rosterSegment`'s words). */
suspend fun RulebookEngine.rosterStatusLabel(profile: JsonObject): String? = answer("rosterStatusLabel", profile).asText()

/** The duplicate-name warning words (`DUPLICATE_NAME_*`). */
data class DuplicateNameWords(val title: String, val message: String, val confirm: String, val cancel: String)

suspend fun RulebookEngine.duplicateNameWords(): DuplicateNameWords? = DuplicateNameWords(
    title = text("DUPLICATE_NAME_WARNING_TITLE") ?: return null,
    message = text("DUPLICATE_NAME_WARNING_MESSAGE") ?: return null,
    confirm = text("DUPLICATE_NAME_CONFIRM_LABEL") ?: return null,
    cancel = text("DUPLICATE_NAME_CANCEL_LABEL") ?: return null,
)

// MARK: Invitations (§11, §16)

/** `inviteEmailOrgLookupConstraints(organizationId, email)`: the trimmed organisation and the lower-case email. */
suspend fun RulebookEngine.inviteEmailOrgLookup(organizationId: String, email: String): Pair<String, String>? {
    val o = answer("inviteEmailOrgLookupConstraints", JsonPrimitive(organizationId), JsonPrimitive(email)) as? JsonObject ?: return null
    return (o["organizationId"].asText() ?: return null) to (o["email"].asText() ?: return null)
}

/** `resolveInviteEmailClaim(input)`: "allow" (with the placeholder id to reuse, if any) or "block". */
data class InviteEmailClaim(val action: String, val reuseUserId: String?)

suspend fun RulebookEngine.resolveInviteEmailClaim(inviteEmail: String, existingUsers: List<JsonObject>, emailPointer: JsonObject?): InviteEmailClaim? {
    val input = JsonObject(
        mapOf(
            "inviteEmail" to JsonPrimitive(inviteEmail),
            "existingUsers" to JsonArray(existingUsers),
            "emailPointer" to (emailPointer ?: JsonNull),
        ),
    )
    val o = answer("resolveInviteEmailClaim", input) as? JsonObject ?: return null
    return InviteEmailClaim(o["action"].asText() ?: return null, o["reuseUserId"].asText()?.ifBlank { null })
}

/** `userCreateRequiresAgeConfirmation({ creatorUserId, targetUserId })`. iOS: same name. */
suspend fun RulebookEngine.userCreateRequiresAgeConfirmation(creatorUserId: String, targetUserId: String): Boolean? =
    answer(
        "userCreateRequiresAgeConfirmation",
        JsonObject(mapOf("creatorUserId" to JsonPrimitive(creatorUserId), "targetUserId" to JsonPrimitive(targetUserId))),
    ).asBool()

/** `invitationCreateFields(input)`: the new `invitations/{id}` document. iOS: `InvitationDocument.createFields`. */
suspend fun RulebookEngine.invitationCreateFields(input: JsonObject): JsonObject? = answer("invitationCreateFields", input) as? JsonObject

/** `invitationIsOperativeOnly(invitation)`. iOS: `InvitationDocument.requireAllowed`. */
suspend fun RulebookEngine.invitationIsOperativeOnly(invitation: JsonObject): Boolean? = answer("invitationIsOperativeOnly", invitation).asBool()

/** `invitationProfileFields(invitation)`: the level, toggles, employment, pay and line manager the invitation gives. */
suspend fun RulebookEngine.invitationProfileFields(invitation: JsonObject): JsonObject? = answer("invitationProfileFields", invitation) as? JsonObject

/** `invitePlaceholderUserWriteFields()`: the pending invite's flags. iOS: same name. */
suspend fun RulebookEngine.invitePlaceholderUserWriteFields(): JsonObject? = answer("invitePlaceholderUserWriteFields") as? JsonObject

/** `userMissingLevel(user)`. iOS: `RulebookRosterLists.inviteHasNoLevel`. */
suspend fun RulebookEngine.userMissingLevel(user: JsonObject): Boolean? = answer("userMissingLevel", user).asBool()

// MARK: Line managers while adding (§11)

/** `inviteDraftLineManagerSubject({ email, level })`: the person the line-manager rules read for an invite. */
suspend fun RulebookEngine.inviteDraftLineManagerSubject(email: String, level: String): JsonObject? =
    answer("inviteDraftLineManagerSubject", JsonObject(mapOf("email" to JsonPrimitive(email), "level" to JsonPrimitive(level)))) as? JsonObject

/** `lineManagerSelectionAfterLevelChange(picks, level, roster, person)`. iOS: `AddUserLineManagerSelection`. */
suspend fun RulebookEngine.lineManagerSelectionAfterLevelChange(
    lineManagerIds: List<String>,
    hasNoLineManager: Boolean,
    level: String,
    roster: List<JsonObject>,
    person: JsonObject,
): Pair<List<String>, Boolean>? {
    val picks = JsonObject(mapOf("lineManagerIds" to JsonArray(lineManagerIds.map(::JsonPrimitive)), "hasNoLineManager" to JsonPrimitive(hasNoLineManager)))
    val o = answer("lineManagerSelectionAfterLevelChange", picks, JsonPrimitive(level), JsonArray(roster), person) as? JsonObject ?: return null
    return (o["lineManagerIds"].asTexts() ?: return null) to (o["hasNoLineManager"].asBool() ?: return null)
}

// MARK: Pay and leave (§4.4, §8)

/**
 * Whose person the rate check is asked about, and what the form opened with (1.181.0, P811): the open company, the one their
 * account names ([homeOrganizationId], as stored) and the type, basis and amount of the record the form started from.
 * [openedEmploymentType] is blank while nobody has chosen one in this company ([employmentTypeNotChosen]).
 */
data class RateVisitor(
    val organizationId: String,
    val homeOrganizationId: JsonElement?,
    val openedEmploymentType: String,
    val openedPayBasis: String,
    val openedAmount: Double?,
)

/**
 * `payRateRequiredError({ employmentType, payBasis, dayRate }, { organizationId, homeOrganizationId, opened })`. With [visitor],
 * somebody whose own company is another one is refused only once their type, basis or rate is no longer what the form opened
 * with. [employmentType] is blank while none is chosen (1.189.0): their first rate is then refused with
 * `EMPLOYMENT_TYPE_REQUIRED_MESSAGE`. iOS: `PayRateRequiredRulebook.error`.
 */
suspend fun RulebookEngine.payRateRequiredError(employmentType: String, payBasis: String, amount: Double?, visitor: RateVisitor? = null): Answered<String>? {
    fun pay(type: String, basis: String, rate: Double?) = JsonObject(mapOf(
        "employmentType" to JsonPrimitive(type),
        "payBasis" to JsonPrimitive(basis),
        (if (basis == "hourly") "hourlyRate" else "dayRate") to (rate?.let(::JsonPrimitive) ?: JsonNull),
    ))
    val person = pay(employmentType, payBasis, amount)
    if (visitor == null) return nullableText(answer("payRateRequiredError", person))
    val whose = JsonObject(mapOf(
        "organizationId" to JsonPrimitive(visitor.organizationId),
        "homeOrganizationId" to (visitor.homeOrganizationId ?: JsonNull),
        "opened" to pay(visitor.openedEmploymentType, visitor.openedPayBasis, visitor.openedAmount),
    ))
    return nullableText(answer("payRateRequiredError", person, whose))
}

/** `canChangePersonPay(writer, subject)`. iOS: `UserStore.canChangePayOfNewPerson`. */
suspend fun RulebookEngine.canChangePersonPay(writer: JsonObject, subject: JsonObject): Boolean? =
    answer("canChangePersonPay", writer, subject).asBool()

/** `leaveYearEndMonth(startMonth)`. iOS: `CanonicalBusinessEngine.leaveYearEndMonth`. */
suspend fun RulebookEngine.leaveYearEndMonth(startMonth: Int): Int? =
    (answer("leaveYearEndMonth", JsonPrimitive(startMonth)) as? JsonPrimitive)?.intOrNull

/** `validateLeaveYearMonths(start, end)`: [Answered] null when the year is 12 months. iOS: `leaveYearMonthsError`. */
suspend fun RulebookEngine.validateLeaveYearMonths(startMonth: Int, endMonth: Int): Answered<String>? =
    nullableText(answer("validateLeaveYearMonths", JsonPrimitive(startMonth), JsonPrimitive(endMonth)))

/** `sharedDocumentPayWrite(write, { privatePay })`: the users-document fields without pay while `privatePay` is on. */
suspend fun RulebookEngine.sharedDocumentPayWrite(write: JsonObject, privatePay: Boolean): JsonObject? =
    answer("sharedDocumentPayWrite", write, JsonObject(mapOf("privatePay" to JsonPrimitive(privatePay)))) as? JsonObject

/** `payProfileWriteFieldsFromProfileWrite(subjectId, write)`: [Answered] null when the write carries no pay. */
suspend fun RulebookEngine.payProfileWriteFieldsFromProfileWrite(subjectId: String, write: JsonObject): Answered<JsonObject>? =
    when (val a = answer("payProfileWriteFieldsFromProfileWrite", JsonPrimitive(subjectId), write)) {
        null -> null
        JsonNull -> Answered(null)
        is JsonObject -> Answered(a)
        else -> null
    }

/** `defaultTimesheetsEnabled({ operativeMode, employmentType })`. iOS: `AppUser.defaultTimesheetsEnabled`. */
suspend fun RulebookEngine.defaultTimesheetsEnabled(operativeMode: Boolean, employmentType: String): Boolean? =
    answer(
        "defaultTimesheetsEnabled",
        JsonObject(mapOf("operativeMode" to JsonPrimitive(operativeMode), "employmentType" to JsonPrimitive(employmentType))),
    ).asBool()

/**
 * Whether [email] has the rulebook's email shape: `selfEmailChangeAction({ storedEmail: '', nextEmail })` is neither
 * "invalid" nor "unchanged" (empty). iOS Add user checks the shape in Swift (`isValidEmail`); Android reads the
 * rulebook's shape instead (known issue #151).
 */
suspend fun RulebookEngine.emailHasValidShape(email: String): Boolean? =
    answer(
        "selfEmailChangeAction",
        JsonObject(mapOf("storedEmail" to JsonPrimitive(""), "nextEmail" to JsonPrimitive(email))),
    ).asText()?.let { it != "invalid" && it != "unchanged" }

// MARK: Sending the sign-up email again (§11, 1.178.0, P694)

/** The invitation that goes out again: the level it gives ([role]: admin, manager or operative) and the first name on it. */
data class OpenInvitation(val id: String, val role: String, val firstName: String)

/**
 * `pickOpenInvitation(rows)`: the newest of a person's [invitations] that is not used, or `Answered(null)` when there is none
 * ([resendNoOpenInvitationMessage]). Each with `createdAt` in milliseconds. Null without an answer. iOS: none, it writes a
 * new invitation each time (`ManageUsersView.sendSignUpEmail`).
 */
suspend fun RulebookEngine.pickOpenInvitation(invitations: List<StoredDocument>): Answered<OpenInvitation>? {
    val rows = JsonArray(invitations.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "data" to it.data)) })
    return when (val picked = answer("pickOpenInvitation", rows)) {
        JsonNull -> Answered(null)
        is JsonObject -> Answered(
            OpenInvitation(picked["id"].asText() ?: return null, picked["role"].asText() ?: return null, picked["firstName"].asText() ?: return null),
        )
        else -> null
    }
}

/** `RESEND_NO_OPEN_INVITATION_MESSAGE`: said when there is no invitation to send again. */
suspend fun RulebookEngine.resendNoOpenInvitationMessage(): String? = text("RESEND_NO_OPEN_INVITATION_MESSAGE")
