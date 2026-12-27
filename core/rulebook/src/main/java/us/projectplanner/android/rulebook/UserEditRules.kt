package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Edit user, Change user type and the line managers picker (parity A56, A60; RULEBOOK §8, §11, §14). Web
// lib/canonical/permissionLevels.ts (`permissionToggleRows`, `permissionsWriteMap`, `accountTypePermissions`,
// `accountTypeChangeWrites`), lineManagers.ts (`lineManagerCandidates`, `lineManagerSelectedIds`, `lineManagerOptions`),
// peopleAccess.ts (`canChangeLineManager`, `lineManagerChanged`, `lineManagerChangeBlock`, `changeRemovesJobManager`,
// `userActiveWrites`), orgLineManagers.ts (`orgLineManagerEditTarget`, `memberLineManagerPath`,
// `memberLineManagerWriteFields`), memberNames.ts (`canWriteMemberName`, `memberNameWriterManagesOperative`),
// leaveRequests.ts (`isSuperAdminAccount`) and annualLeaveBalance.ts (`ANNUAL_LEAVE_ALLOWANCE_COPY`,
// `hasAnnualLeaveAllowance`).
//
// iOS twins: the `CanonicalBusinessEngine` wrappers of the same names (`Rulebook+PermissionLevels.swift`,
// `Rulebook+LineManagers.swift` `LineManagerRulebook`, `Rulebook+PeopleAccess.swift`, `Rulebook+MemberNames.swift`,
// `Rulebook+AnnualLeave.swift`). Kotlin passes the inputs and reads the answers back; a null return is "no answer".

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.asTexts(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

private fun JsonElement?.asObjects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

private suspend fun RulebookEngine.answer(function: String, vararg values: JsonElement): JsonElement? =
    call(function, args(*values)).valueOrNull()

// MARK: Permission rows (§11)

/** One Manage Users permission row (`permissionToggleRows`), as the rulebook gives it. */
data class PermissionToggleRow(
    val field: String,
    val label: String,
    val help: String,
    val visible: Boolean,
    val editable: Boolean,
    val value: Boolean,
    /** Why a visible row is greyed out when it is not the level lock (`SUPER_ADMIN_SELF_MANAGE_MESSAGE`, …); null otherwise. */
    val note: String?,
)

/**
 * `permissionToggleRows({ level, user, mode, viewerIsSubject })`: every Manage Users row in the order both apps show
 * them. [mode] is "add", "edit" or "summary"; [user] null gives the level's Add User defaults. iOS:
 * `CanonicalBusinessEngine.permissionToggleRows` (`EditUserView.editPermissionRows`).
 */
suspend fun RulebookEngine.permissionToggleRows(level: String, user: JsonObject?, mode: String, viewerIsSubject: Boolean = false): List<PermissionToggleRow>? {
    val input = buildMap<String, JsonElement> {
        put("level", JsonPrimitive(level))
        if (user != null) put("user", user)
        put("mode", JsonPrimitive(mode))
        put("viewerIsSubject", JsonPrimitive(viewerIsSubject))
    }
    return answer("permissionToggleRows", JsonObject(input)).asObjects()?.map { row ->
        PermissionToggleRow(
            field = row["field"].asText() ?: return null,
            label = row["label"].asText() ?: return null,
            help = row["help"].asText() ?: return null,
            visible = row["visible"].asBool() ?: return null,
            editable = row["editable"].asBool() ?: return null,
            value = row["value"].asBool() ?: return null,
            note = row["note"].asText(),
        )
    }
}

/**
 * `permissionsWriteMap(draft, level)`: the `permissions` map a save writes for this level (every key; an admin's locked
 * toggles on). iOS: `CanonicalBusinessEngine.permissionsWriteMap`.
 */
suspend fun RulebookEngine.permissionsWriteMap(draft: JsonObject, level: String): JsonObject? =
    answer("permissionsWriteMap", draft, JsonPrimitive(level)) as? JsonObject

/**
 * `accountTypePermissions(kind, previous)`: the toggles a person gets when Change user type moves them to [kind] (every
 * stored toggle kept, only the level flags change). iOS: `CanonicalBusinessEngine.accountTypePermissions`.
 */
suspend fun RulebookEngine.accountTypePermissions(kind: String, previous: JsonObject): JsonObject? =
    answer("accountTypePermissions", JsonPrimitive(kind), previous) as? JsonObject

/** One write of `accountTypeChangeWrites`: [kind] "userProfile", "organizationMember" or "membership". */
data class AccountTypeWrite(
    val path: String,
    val kind: String,
    /** The fields of a `userProfile` / `organizationMember` write (dotted keys: a partial update). */
    val fields: JsonObject,
    /** A `membership` write's `role` and nested `permissions`. */
    val role: String? = null,
    val permissions: JsonObject? = null,
)

/** What `accountTypeChangeWrites` came to. */
sealed interface AccountTypeChange {
    data class Plan(val role: String, val writes: List<AccountTypeWrite>, val note: String?) : AccountTypeChange

    /** [reason] "super_admin" or "invalid"; [message] the rulebook's words. */
    data class Refused(val reason: String, val message: String) : AccountTypeChange
}

/**
 * `accountTypeChangeWrites({ person, kind, organizationId, roster, permissions, members, creatorUserId })`: every write of a
 * user type change in this organisation, as one batch. [person] is the stored users document with its `id` and, as
 * `organizationId`, the company their account names (blank when it names none, never the open one in its place); [roster] the
 * organisation's users documents, each once (`id`, `email`, `organizationId`, and `accountNamesNoCompany` where that is known: a
 * second account that names no company is not written, only its entry among [members]; 1.197.0); [screen] the sheet's toggles; [members] and
 * [creatorUserId] are the organisation document's. Somebody whose account names no company and who is among [members] gets
 * the level on that list and their membership, never on their account (1.191.0).
 * iOS: `CanonicalBusinessEngine.accountTypeChangeWrites` (`UserStore.changeAccountType`).
 */
suspend fun RulebookEngine.accountTypeChangeWrites(
    person: JsonObject,
    kind: String,
    organizationId: String,
    roster: List<JsonObject>,
    screen: JsonObject?,
    members: JsonObject?,
    creatorUserId: String?,
): AccountTypeChange? {
    val input = JsonObject(mapOf(
        "person" to person,
        "kind" to JsonPrimitive(kind),
        "organizationId" to JsonPrimitive(organizationId),
        "roster" to JsonArray(roster),
        "permissions" to (screen ?: JsonNull),
        "members" to (members ?: JsonNull),
        "creatorUserId" to (creatorUserId?.let(::JsonPrimitive) ?: JsonNull),
    ))
    val out = answer("accountTypeChangeWrites", input) as? JsonObject ?: return null
    return when (out["ok"].asBool()) {
        true -> AccountTypeChange.Plan(
            role = out["role"].asText() ?: return null,
            writes = out["writes"].asObjects()?.map { w ->
                AccountTypeWrite(
                    path = w["path"].asText() ?: return null,
                    kind = w["kind"].asText() ?: return null,
                    fields = w["fields"] as? JsonObject ?: JsonObject(emptyMap()),
                    role = w["role"].asText(),
                    permissions = w["permissions"] as? JsonObject,
                )
            } ?: return null,
            note = out["note"].asText(),
        )
        false -> AccountTypeChange.Refused(out["reason"].asText() ?: return null, out["message"].asText() ?: return null)
        null -> null
    }
}

// MARK: Active (§11)

/** One write of `userActiveWrites` or `superAdminTransferWrites`: [kind] "userProfile", "membership" or "organization". */
data class PathWrite(val path: String, val kind: String, val fields: JsonObject)

/**
 * `userActiveWrites({ organizationId, person, isActive, roster })`: `isActive` on every users document of the person in
 * this organisation and `accountActive` on their membership. iOS: `CanonicalBusinessEngine.userActiveWrites`
 * (`UserStore.updateUserActiveStatus`).
 */
suspend fun RulebookEngine.userActiveWrites(organizationId: String, person: JsonObject, isActive: Boolean, roster: List<JsonObject>): List<PathWrite>? =
    answer(
        "userActiveWrites",
        JsonObject(mapOf(
            "organizationId" to JsonPrimitive(organizationId),
            "person" to person,
            "isActive" to JsonPrimitive(isActive),
            "roster" to JsonArray(roster),
        )),
    ).asObjects()?.map { w ->
        PathWrite(w["path"].asText() ?: return null, w["kind"].asText() ?: return null, w["fields"] as? JsonObject ?: return null)
    }

// MARK: Change Super Admin (§11, §16)

/**
 * `canChangeSuperAdmin(viewer, target, { creatorUserId, organizationId })` (1.170.0, P695): only on the viewer's own page, and
 * only for the Super Admin of [organizationId], the open company: its creator included, and since 1.191.0 nobody for being it
 * in their own company when that is another one. iOS works it out in Swift (`EditUserView.canOfferChangeSuperAdmin`).
 */
suspend fun RulebookEngine.canChangeSuperAdmin(viewer: JsonObject, target: JsonObject, creatorUserId: String?, organizationId: String): Boolean? =
    answer(
        "canChangeSuperAdmin", viewer, target,
        JsonObject(mapOf("creatorUserId" to (creatorUserId?.let(::JsonPrimitive) ?: JsonNull), "organizationId" to JsonPrimitive(organizationId))),
    ).asBool()

/**
 * `superAdminSuccessors(roster, currentUserId, { organizationId })` (1.170.0, P695): who may take over, in the order shown.
 * [roster] is the people list (`rosterPeople`) and after it every other account of the company, each as `parseUserDocument` reads
 * it: of several accounts on one email the first of this company decides (1.197.0). [organizationId] is the open company, so that
 * nobody whose own company is another one is among them (1.179.0, P796), nor anybody whose row says `accountNamesNoCompany`
 * (1.197.0, P950). Since 1.188.0 (point 129) by name, somebody
 * without one by their email, so the rows keep their `firstName` and `surname`; since 1.196.0 never a ghost, so they keep
 * their `ghost` too. iOS: `EditUserView.superAdminTransferCandidates` in Swift.
 */
suspend fun RulebookEngine.superAdminSuccessors(roster: List<JsonObject>, currentUserId: String, organizationId: String): List<JsonObject>? =
    answer("superAdminSuccessors", JsonArray(roster), JsonPrimitive(currentUserId), JsonObject(mapOf("organizationId" to JsonPrimitive(organizationId)))).asObjects()

/**
 * `superAdminPromotable(roster, currentUserId, { organizationId })` (1.196.0): who can be made an administrator and the
 * Super Admin in one step on Delete my account, in the order shown. The same [roster] as [superAdminSuccessors], whose people
 * are not among them; never a ghost. iOS: no wrapper yet (`SuperAdminHandover.members` in Swift).
 */
suspend fun RulebookEngine.superAdminPromotable(roster: List<JsonObject>, currentUserId: String, organizationId: String): List<JsonObject>? =
    answer("superAdminPromotable", JsonArray(roster), JsonPrimitive(currentUserId), JsonObject(mapOf("organizationId" to JsonPrimitive(organizationId)))).asObjects()

/** `SUPER_ADMIN_CHANGE_SUBTITLE` (1.187.0, #156): the line under "Change Super Admin". */
suspend fun RulebookEngine.superAdminChangeSubtitle(): String? = textConstant("SUPER_ADMIN_CHANGE_SUBTITLE")

/**
 * `superAdminChangedText({ firstName, surname, email })` (1.187.0, #156): what is said once it has passed to [person], as
 * `parseUserDocument` reads them. iOS: `CanonicalBusinessEngine.superAdminChangedText`.
 */
suspend fun RulebookEngine.superAdminChangedText(person: JsonObject): String? =
    answer("superAdminChangedText", JsonObject(listOf("firstName", "surname", "email").associateWith { person[it] ?: JsonNull })).asText()

/** `SUPER_ADMIN_SUCCESSOR_EMPTY`: what the list says when nobody may take over. */
suspend fun RulebookEngine.superAdminSuccessorEmptyMessage(): String? = textConstant("SUPER_ADMIN_SUCCESSOR_EMPTY")

/** What is asked before something that cannot be undone, as the rulebook words it. */
data class SuperAdminQuestion(val title: String, val message: String, val cancel: String, val confirm: String)

/**
 * `superAdminChangeQuestion(person, { makeAdmin })` (1.188.0, point 130) for each of [people], as [superAdminSuccessors] or,
 * with [makeAdmin], [superAdminPromotable] answers them: what is asked before Super Admin passes to them, and before the same
 * press makes them an administrator. In trips ([batchInTrips]). Null: no answer. iOS has no wrapper yet
 * (`EditUserView.pendingSuperAdminConfirmationMessage`).
 */
suspend fun RulebookEngine.superAdminChangeQuestions(people: List<JsonObject>, makeAdmin: Boolean = false): List<SuperAdminQuestion>? {
    if (people.isEmpty()) return emptyList()
    val options = if (makeAdmin) listOf(JsonObject(mapOf("makeAdmin" to JsonPrimitive(true)))) else emptyList()
    return batchInTrips(people.map { RuleCall("superAdminChangeQuestion", JsonArray(listOf(it) + options)) }).map { answer ->
        val words = answer.valueOrNull() as? JsonObject ?: return null
        SuperAdminQuestion(
            title = words["title"].asText() ?: return null, message = words["message"].asText() ?: return null,
            cancel = words["cancel"].asText() ?: return null, confirm = words["confirm"].asText() ?: return null,
        )
    }
}

/**
 * `superAdminTransferWrites({ organizationId, fromUserId, toUserId, previousCreatorUserId, roster })`: Super Admin passed
 * from one person to another, as one batch: the organisation's creator and `members` entry, the new Super Admin's flags,
 * and those of whoever is no longer it. [roster] is every users document of the organisation as stored, with its `id` and,
 * as `homeOrganizationId`, the company the account names: the account of somebody whose own company is another one is not
 * written, only this company and their membership of it (1.191.0). Its `ghost` stays on the row (1.196.0), and
 * `accountNamesNoCompany` where that is known: such an account is left alone too, but for [fromUserId]'s own (1.197.0).
 * `Answered(null)`: the rule refused it, so nothing is changed ([toUserId] is [fromUserId], missing, a ghost, or somebody whose
 * account names no company). Null: no answer. iOS: `CanonicalBusinessEngine.superAdminTransferWrites` (`UserStore.transferSuperAdmin`), where both are null.
 */
suspend fun RulebookEngine.superAdminTransferWrites(
    organizationId: String,
    fromUserId: String,
    toUserId: String,
    previousCreatorUserId: String?,
    roster: List<JsonObject>,
): Answered<List<PathWrite>>? {
    val said = answer(
        "superAdminTransferWrites",
        JsonObject(mapOf(
            "organizationId" to JsonPrimitive(organizationId),
            "fromUserId" to JsonPrimitive(fromUserId),
            "toUserId" to JsonPrimitive(toUserId),
            "previousCreatorUserId" to (previousCreatorUserId?.let(::JsonPrimitive) ?: JsonNull),
            "roster" to JsonArray(roster),
        )),
    )
    if (said == JsonNull) return Answered(null)
    val writes = said.asObjects()?.map { w ->
        PathWrite(w["path"].asText() ?: return null, w["kind"].asText() ?: return null, w["fields"] as? JsonObject ?: return null)
    }
    return writes?.ifEmpty { null }?.let { Answered(it) }
}

// MARK: Line managers (§8, §11)

/**
 * One person who may be picked as a line manager (`lineManagerCandidates`). [level] "admin" or "manager". [email] is
 * their own roster row's, the picker's second line; null when it is what stands in for a missing name.
 */
data class LineManagerCandidate(val id: String, val name: String, val level: String, val email: String? = null)

/** `lineManagerCandidates(person, roster)`. iOS: `LineManagerRulebook.candidates`. */
suspend fun RulebookEngine.lineManagerCandidates(person: JsonObject, roster: List<JsonObject>): List<LineManagerCandidate>? =
    answer("lineManagerCandidates", person, JsonArray(roster)).asObjects()?.map { c ->
        val (id, name) = (c["id"].asText() ?: return null) to (c["name"].asText() ?: return null)
        val email = roster.firstOrNull { it["id"].asText()?.trim() == id }?.get("email").asText()?.trim()
        LineManagerCandidate(id, name, c["level"].asText() ?: return null, email?.takeIf { it.isNotEmpty() && it != name })
    }

/** `lineManagerSelectedIds(person, roster)`: the picker's selected candidate ids. iOS: `LineManagerRulebook.selectedIds`. */
suspend fun RulebookEngine.lineManagerSelectedIds(person: JsonObject, roster: List<JsonObject>): List<String>? =
    answer("lineManagerSelectedIds", person, JsonArray(roster)).asTexts()

/** `lineManagerOptions(person)`. iOS: `LineManagerRulebook.allowsNoLineManager`. */
data class LineManagerOptions(val required: Boolean, val allowsNoLineManager: Boolean, val noLineManagerLabel: String, val noLineManagerHelp: String)

suspend fun RulebookEngine.lineManagerOptions(person: JsonObject): LineManagerOptions? {
    val o = answer("lineManagerOptions", person) as? JsonObject ?: return null
    return LineManagerOptions(
        required = o["required"].asBool() ?: return null,
        allowsNoLineManager = o["allowsNoLineManager"].asBool() ?: return null,
        noLineManagerLabel = o["noLineManagerLabel"].asText() ?: return null,
        noLineManagerHelp = o["noLineManagerHelp"].asText() ?: return null,
    )
}

/**
 * `canChangeLineManager(actor, target, { isCreate })`: admins any time; an Operatives manager only for an operative
 * while adding them. iOS: `CanonicalBusinessEngine.canChangeLineManager`.
 */
suspend fun RulebookEngine.canChangeLineManager(actor: JsonObject, target: JsonObject, isCreate: Boolean): Boolean? =
    answer("canChangeLineManager", actor, target, JsonObject(mapOf("isCreate" to JsonPrimitive(isCreate)))).asBool()

/** `lineManagerChanged(before, after)`. iOS: `CanonicalBusinessEngine.lineManagerChanged`. */
suspend fun RulebookEngine.lineManagerChanged(before: JsonObject, after: JsonObject): Boolean? =
    answer("lineManagerChanged", before, after).asBool()

/** `lineManagerChangeBlock`'s answer: [reports] the people who report to the person (names). */
data class LineManagerBlock(val blocked: Boolean, val reports: List<String>, val message: String?)

/**
 * `lineManagerChangeBlock({ person, roster, change })`. [change] `{ kind: "level", to }`, `{ kind: "deactivate" }` or
 * `{ kind: "delete" }` ([personAccessChange]). iOS: `UserStore.lineManagerChangeBlockMessage`.
 */
suspend fun RulebookEngine.lineManagerChangeBlock(person: JsonObject, roster: List<JsonObject>, change: JsonObject): LineManagerBlock? {
    val o = answer("lineManagerChangeBlock", JsonObject(mapOf("person" to person, "roster" to JsonArray(roster), "change" to change))) as? JsonObject
        ?: return null
    return LineManagerBlock(
        blocked = o["blocked"].asBool() ?: return null,
        reports = o["reports"].asObjects()?.map { it["name"].asText() ?: return null } ?: return null,
        message = o["message"].asText(),
    )
}

/** `changeRemovesJobManager(person, change)`. iOS: `CanonicalBusinessEngine.changeRemovesJobManager`. */
suspend fun RulebookEngine.changeRemovesJobManager(person: JsonObject, change: JsonObject): Boolean? =
    answer("changeRemovesJobManager", person, change).asBool()

/** A `PersonAccessChange` as the rulebook reads it: a level change to [toLevel], else [kind] "deactivate" / "delete". */
fun personAccessChange(kind: String, toLevel: String? = null): JsonObject =
    JsonObject(buildMap { put("kind", JsonPrimitive(kind)); if (toLevel != null) put("to", JsonPrimitive(toLevel)) })

/**
 * `orgLineManagerEditTarget({ organizationId, homeOrganizationId })`: "users" in the person's home organisation,
 * "record" elsewhere; `Answered(null)` when the home is unknown (the save is refused). iOS:
 * `CanonicalBusinessEngine.orgLineManagerEditTarget`.
 */
suspend fun RulebookEngine.orgLineManagerEditTarget(organizationId: String, homeOrganizationId: JsonElement?): Answered<String>? =
    when (val v = answer("orgLineManagerEditTarget", JsonObject(mapOf("organizationId" to JsonPrimitive(organizationId), "homeOrganizationId" to (homeOrganizationId ?: JsonNull))))) {
        null -> null
        JsonNull -> Answered(null)
        else -> v.asText()?.let { Answered(it) }
    }

/**
 * `ownCompanyIsAnother({ organizationId, homeOrganizationId })` (1.179.0, P796): whether a person's own company, the one their
 * account names ([homeOrganizationId], as stored), is another one than [organizationId], the open one. False while the
 * account names none. Null: no answer. iOS: none yet (web's note `docs/ios-handoff/v1.179.0.md`, 13).
 */
suspend fun RulebookEngine.ownCompanyIsAnother(organizationId: String, homeOrganizationId: JsonElement?): Boolean? =
    (answer("ownCompanyIsAnother", JsonObject(mapOf("organizationId" to JsonPrimitive(organizationId), "homeOrganizationId" to (homeOrganizationId ?: JsonNull)))) as? JsonPrimitive)
        ?.takeUnless { it.isString }?.booleanOrNull

/**
 * `homeCompanyEditRefusal({ organizationId, homeOrganizationId, changedFields, firstName, privatePay, isSelf })` (1.174.0,
 * 1.179.0; RULEBOOK §11 "Settings that belong to the person's own company"): the sentence that refuses a save of
 * [changedFields], the `users/{uid}` fields it would write, because one of them belongs to the person's own company and
 * another is open: "Change this in Sam's own company."; `Answered(null)` when the save may go on. A toggle, the trade,
 * Timesheets on or off and an annual leave setting always do; the pay does unless [privatePay] is on for the open company
 * (null: not known, taken as off); the mobile number, the photo and (1.187.0) `email` do unless [isSelf], the signed-in
 * person changing their own. Null: no answer, and nothing is written. iOS: `CanonicalBusinessEngine.homeCompanyEditRefusal`
 * (`Rulebook+OrgLineManagers.swift`).
 */
suspend fun RulebookEngine.homeCompanyEditRefusal(
    organizationId: String,
    homeOrganizationId: JsonElement?,
    changedFields: Collection<String>,
    firstName: String?,
    privatePay: Boolean?,
    isSelf: Boolean,
): Answered<String>? {
    val input = JsonObject(mapOf(
        "organizationId" to JsonPrimitive(organizationId),
        "homeOrganizationId" to (homeOrganizationId ?: JsonNull),
        "changedFields" to JsonArray(changedFields.map(::JsonPrimitive)),
        "firstName" to JsonPrimitive(firstName),
        "privatePay" to JsonPrimitive(privatePay),
        "isSelf" to JsonPrimitive(isSelf),
    ))
    return when (val v = answer("homeCompanyEditRefusal", input)) {
        null -> null
        JsonNull -> Answered(null)
        else -> v.asText()?.let { Answered(it) }
    }
}

/** `memberLineManagerPath(organizationId, userId)`. iOS: `CanonicalBusinessEngine.memberLineManagerPath`. */
suspend fun RulebookEngine.memberLineManagerPath(organizationId: String, userId: String): String? =
    answer("memberLineManagerPath", JsonPrimitive(organizationId), JsonPrimitive(userId)).asText()

/**
 * `memberLineManagerWriteFields({ assignedManagerUserIds, hasNoLineManager, writerUserId, platform: 'android' })`: the
 * whole `memberLineManagers/{uid}` record (the app adds the server `updatedAt`). iOS:
 * `CanonicalBusinessEngine.memberLineManagerWriteFields`.
 */
suspend fun RulebookEngine.memberLineManagerWriteFields(ids: List<String>, hasNoLineManager: Boolean, writerUserId: String): JsonObject? =
    answer(
        "memberLineManagerWriteFields",
        JsonObject(mapOf(
            "assignedManagerUserIds" to JsonArray(ids.map(::JsonPrimitive)),
            "hasNoLineManager" to JsonPrimitive(hasNoLineManager),
            "writerUserId" to JsonPrimitive(writerUserId),
            "platform" to JsonPrimitive("android"),
        )),
    ) as? JsonObject

// MARK: Names, super admin, leave allowance

/**
 * `canWriteMemberName({ writerUserId, subjectUserId, writerIsAdmin, writerManagesOperative })`. iOS:
 * `UserStore.canEditName(of:)` through `CanonicalBusinessEngine.canWriteMemberName`.
 */
suspend fun RulebookEngine.canWriteMemberName(writerUserId: String, subjectUserId: String, writerIsAdmin: Boolean, writerManagesOperative: Boolean): Boolean? =
    answer(
        "canWriteMemberName",
        JsonObject(mapOf(
            "writerUserId" to JsonPrimitive(writerUserId),
            "subjectUserId" to JsonPrimitive(subjectUserId),
            "writerIsAdmin" to JsonPrimitive(writerIsAdmin),
            "writerManagesOperative" to JsonPrimitive(writerManagesOperative),
        )),
    ).asBool()

/** `memberNameWriterManagesOperative({ writer, subject })`. iOS: `CanonicalBusinessEngine.memberNameWriterManagesOperative`. */
suspend fun RulebookEngine.memberNameWriterManagesOperative(writer: JsonObject, subject: JsonObject): Boolean? =
    answer("memberNameWriterManagesOperative", JsonObject(mapOf("writer" to writer, "subject" to subject))).asBool()

/** `isSuperAdminAccount(user)`. iOS: `CanonicalBusinessEngine.isSuperAdminAccount`. */
suspend fun RulebookEngine.isSuperAdminAccount(user: JsonObject): Boolean? = answer("isSuperAdminAccount", user).asBool()

/** `hasAnnualLeaveAllowance(enabled)`: a stored `annualLeaveEnabled` read as on or off. iOS: `CanonicalBusinessEngine.hasAnnualLeaveAllowance`. */
suspend fun RulebookEngine.hasAnnualLeaveAllowance(enabled: Boolean?): Boolean? =
    answer("hasAnnualLeaveAllowance", enabled?.let(::JsonPrimitive) ?: JsonNull).asBool()

/** `ANNUAL_LEAVE_ALLOWANCE_COPY`: `{ toggleTitle, toggleDescription, toggleNote, … }`. iOS: `CanonicalBusinessEngine.annualLeaveAllowanceCopy`. */
suspend fun RulebookEngine.annualLeaveAllowanceCopy(): JsonObject? = constant("ANNUAL_LEAVE_ALLOWANCE_COPY").valueOrNull() as? JsonObject

// MARK: Jobs a person stops managing (§11, 1.31.0)

/** One job update of `jobManagerRemovalWrites`: [set] the manager lists without the person, [remove] the lists left empty. */
data class JobManagerRemoval(val path: String, val set: JsonObject, val remove: List<String>)

/**
 * `jobManagerRemovalWrites({ organizationId, person, change, jobs, roster, managers })`: when [change] takes the person
 * off the jobs they manage (made an operative, deactivated), every job naming any of their ids loses them. [jobs] are
 * `{ id, collection, managerId, managerIds, managerUserIds, assignedManagerUserIds }` as stored; [managers] the
 * `managers` rows (`id`, `email`, the names, and in `userId` the account the row names, [personRosterRowLink]). [onEmail], after
 * a delete: somebody else on the same email keeps their jobs (1.186.0). iOS: `CanonicalBusinessEngine.jobManagerRemovalWrites`
 * (`UserStore.removeFromManagedJobs`).
 */
suspend fun RulebookEngine.jobManagerRemovalWrites(
    organizationId: String,
    person: JsonObject,
    change: JsonObject,
    jobs: List<JsonObject>,
    roster: List<JsonObject>,
    managers: List<JsonObject>,
    onEmail: AccountsOnEmail? = null,
): List<JobManagerRemoval>? =
    answer(
        "jobManagerRemovalWrites",
        JsonObject(mapOf(
            "organizationId" to JsonPrimitive(organizationId),
            "person" to person,
            "change" to change,
            "jobs" to JsonArray(jobs),
            "roster" to JsonArray(roster),
            "managers" to JsonArray(managers),
        ) + onEmail?.input().orEmpty()),
    ).asObjects()?.map { w ->
        JobManagerRemoval(w["path"].asText() ?: return null, w["set"] as? JsonObject ?: return null, w["remove"].asTexts() ?: return null)
    }

/** `JOB_MANAGER_REMOVED_NOTICE_TYPE` (`job_manager_removed`): the admins' notice when a person comes off their jobs. */
suspend fun RulebookEngine.jobManagerRemovedNoticeType(): String? = textConstant("JOB_MANAGER_REMOVED_NOTICE_TYPE")

/** [jobManagerRemovedNoticeText]'s words. */
data class JobManagerRemovedNotice(val title: String, val message: String)

/**
 * `jobManagerRemovedNoticeText(name, jobCount)`: "Manager removed from jobs" and its sentence. iOS:
 * `CanonicalBusinessEngine.jobManagerRemovedNoticeText` (`NotificationService.notifyJobManagerRemoved`).
 */
suspend fun RulebookEngine.jobManagerRemovedNoticeText(name: String, jobCount: Int): JobManagerRemovedNotice? {
    val words = answer("jobManagerRemovedNoticeText", JsonPrimitive(name), JsonPrimitive(jobCount)) as? JsonObject ?: return null
    return JobManagerRemovedNotice(words["title"].asText() ?: return null, words["message"].asText() ?: return null)
}
