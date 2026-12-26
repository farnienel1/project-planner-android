package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The bridge's Map arguments ([RuleCall.mapKeys], [callWithMaps]; iOS `CanonicalBusinessEngine.callJSON(_:input:mapKeys:)`)
 * and the linked-row wrappers (LinkedRosterRowRules.kt) against the real packed rulebook (web
 * `lib/canonical/linkedRosterRow.ts`, `bookingPersonId.ts`). Cases ported from iOS `MyProfilePhoneLinkedRowTests`; each
 * expectation is traced through the packed script in the comment above it.
 */
@RunWith(AndroidJUnit4::class)
class LinkedRosterRowRulesTest {
    private val engine get() = TestEngine.engine
    private val org = "org-test"

    private fun text(value: String?): JsonElement = value?.let { JsonPrimitive(it) } ?: JsonNull

    /** iOS `LinkedRosterRowContext.profileDocument(person())`: `{ id, data }` with the fields the rules read. */
    private fun person(
        id: String = "uid-jo",
        email: String = "jo@example.test",
        mobile: String? = "07700 900222",
        storedOrg: String = org,
        firstName: String = "TEST-Jo",
        surname: String = "Nel",
    ) = JsonObject(mapOf(
        "id" to JsonPrimitive(id),
        "data" to JsonObject(mapOf(
            "organizationId" to JsonPrimitive(storedOrg),
            "email" to JsonPrimitive(email),
            "ghost" to JsonPrimitive(false),
            "passwordSet" to JsonPrimitive(true),
            "isActive" to JsonPrimitive(true),
            "firstName" to JsonPrimitive(firstName),
            "surname" to JsonPrimitive(surname),
            "mobileNumber" to text(mobile),
            "payBasis" to JsonPrimitive("day"),
            "dayRate" to JsonPrimitive(180),
        )),
    ))

    /** iOS `rowDoc`: `{ id, data: { id, email, linkedUserId, isActive } }` (`Operative.catalogueOperativeRow`). */
    private fun rowDoc(id: String, email: String, linkedUserId: String? = null) = JsonObject(mapOf(
        "id" to JsonPrimitive(id),
        "data" to JsonObject(mapOf(
            "id" to JsonPrimitive(id),
            "email" to JsonPrimitive(email),
            "linkedUserId" to text(linkedUserId),
            "isActive" to JsonPrimitive(true),
        )),
    ))

    /** iOS `storedRow`: the row as stored. */
    private fun storedRow(phone: String? = "07700 900111") = JsonObject(buildMap {
        put("firstName", JsonPrimitive("TEST-Jo"))
        put("lastName", JsonPrimitive("Nel"))
        put("name", JsonPrimitive("TEST-Jo Nel"))
        put("email", JsonPrimitive("jo@example.test"))
        put("isActive", JsonPrimitive(true))
        put("payBasis", JsonPrimitive("day"))
        put("dayRate", JsonPrimitive(180))
        if (phone != null) put("phone", JsonPrimitive(phone))
    })

    private suspend fun find(
        user: JsonObject = person(),
        rows: List<JsonObject>,
        claims: Map<String, String>? = null,
        actor: LinkedRowActor,
        signedInEmail: String? = null,
    ) = engine.linkedRosterRowFor(org, user, rows, listOf(user), claims, actor, signedInEmail, previousEmail = null)

    private fun data(user: JsonObject) = user["data"] as JsonObject

    /** 1.161.0 §11 (`preferredOperativeRow`): of two active rows of one person, the one with more qualifications, then the newest. */
    @Test fun ofTwoRowsThePreferredOneIsTheirs() = runTest {
        fun row(id: String, qualifications: String, updatedAtMs: Long) = rowDoc(id, "jo@example.test").let { doc ->
            JsonObject(doc + ("data" to JsonObject(data(doc) + mapOf(
                "qualifications" to Json.parseToJsonElement(qualifications),
                "qualificationCertificateURLs" to JsonObject(emptyMap()),
                "qualificationExpiryDates" to JsonObject(emptyMap()),
                "updatedAt" to JsonPrimitive(updatedAtMs),
            ))))
        }
        val held = """[{"id":"cscs","name":"CSCS"}]"""
        suspend fun picked(vararg rows: JsonObject) = find(rows = rows.toList(), actor = LinkedRowActor.STAFF)
        val newest = row("R-a", "[]", 1_796_000_000_000)
        val qualified = row("R-b", held, 1_795_000_000_000)
        assertEquals(LinkedRosterRow.Row("R-b"), picked(newest, qualified))
        assertEquals(LinkedRosterRow.Row("R-b"), picked(qualified, newest))
        val older = row("R-0", held, 1_794_000_000_000)
        assertEquals(LinkedRosterRow.Row("R-b"), picked(older, qualified))
    }

    // MARK: - The bridge

    // A plain object under a map key arrives as a Map: `Object.entries` keeps every pair, so `.get` reads it. The
    // packed `linkedRosterRowFor` calls `input.emailClaims.get(email)` (claimFor, bookingPersonId.ts); a plain object
    // there would throw "get is not a function", which is NoAnswer, never a row.
    @Test fun aMapKeyIsPassedAsAJavaScriptMap() = runTest {
        val answer = engine.linkedRosterRowFor(
            org, person(), listOf(rowDoc("R-jo", "jo@example.test")), listOf(person()),
            emailClaims = mapOf("jo@example.test" to "uid-jo"),
            actor = LinkedRowActor.SELF, signedInEmail = "jo@example.test", previousEmail = null,
        )
        assertEquals(LinkedRosterRow.Row("R-jo"), answer)
    }

    // The same call without the map key: the plain object reaches the rule, `.get` is not a function, the call throws,
    // and the bridge answers NoAnswer (proves the conversion above is what made it work).
    @Test fun withoutTheMapKeyTheRuleCannotReadTheClaims() = runTest {
        val input = JsonObject(mapOf(
            "organizationId" to JsonPrimitive(org),
            "user" to person(),
            "rows" to JsonArray(listOf(rowDoc("R-jo", "jo@example.test"))),
            "users" to JsonArray(listOf(person())),
            "emailClaims" to JsonObject(mapOf("jo@example.test" to JsonPrimitive("uid-jo"))),
            "actor" to JsonPrimitive("self"),
            "signedInEmail" to JsonPrimitive("jo@example.test"),
            "previousEmail" to JsonNull,
        ))
        assertTrue(engine.callWithMaps("linkedRosterRowFor", input, emptyList()) is RuleAnswer.NoAnswer)
        assertTrue(engine.callWithMaps("linkedRosterRowFor", input, listOf("emailClaims")) is RuleAnswer.Value)
    }

    // A null under a map key stays null (`v && typeof v === 'object'` is false): `input.emailClaims ?? null`, so the
    // rule reads the claim from the users documents (`accountByEmail`): the only usable account on jo@ is uid-jo.
    @Test fun aNullMapKeyStaysNull() = runTest {
        assertEquals(LinkedRosterRow.Row("R-jo"), find(rows = listOf(rowDoc("R-jo", "Jo@example.test")), actor = LinkedRowActor.SELF, signedInEmail = "jo@example.test"))
    }

    // MARK: - Which row (`linkedRosterRowFor`)

    // Self: only rows on the signed-in email (lower-cased) match; R-jo's account is uid-jo by the email join; R-other's
    // email differs. `pick` takes the active match.
    @Test fun aSelfSaveFindsTheRowOnTheSignedInEmail() = runTest {
        val rows = listOf(rowDoc("R-jo", "Jo@example.test"), rowDoc("R-other", "other@example.test"))
        assertEquals(LinkedRosterRow.Row("R-jo"), find(rows = rows, actor = LinkedRowActor.SELF, signedInEmail = "jo@example.test"))
    }

    // Self: the row's email (old@) is not the signed-in one, so no match, and a self save has no fallback (null).
    // Staff: the stored link names uid-jo and no claim contradicts it, so `operativeRowAccount` is uid-jo.
    @Test fun aSelfSaveNeverTakesARowOnAnotherEmailEvenWhenLinked() = runTest {
        val rows = listOf(rowDoc("R-linked", "old@example.test", linkedUserId = "uid-jo"))
        assertEquals(LinkedRosterRow.None, find(rows = rows, actor = LinkedRowActor.SELF, signedInEmail = "jo@example.test"))
        assertEquals(LinkedRosterRow.Row("R-linked"), find(rows = rows, actor = LinkedRowActor.STAFF))
    }

    // The claim names another account: `operativeRowAccount` targets uid-someone-else, which is not in `users`
    // (no-account), so no match; staff fallback refuses it too (`claimed` differs from the user). Claimed by uid-jo: match.
    @Test fun aRowAnotherAccountClaimedIsNeverTaken() = runTest {
        val rows = listOf(rowDoc("R-shared", "jo@example.test"))
        val other = mapOf("jo@example.test" to "uid-someone-else")
        assertEquals(LinkedRosterRow.None, find(rows = rows, claims = other, actor = LinkedRowActor.SELF, signedInEmail = "jo@example.test"))
        assertEquals(LinkedRosterRow.None, find(rows = rows, claims = other, actor = LinkedRowActor.STAFF))
        assertEquals(
            LinkedRosterRow.Row("R-shared"),
            find(rows = rows, claims = mapOf("jo@example.test" to "uid-jo"), actor = LinkedRowActor.SELF, signedInEmail = "jo@example.test"),
        )
    }

    // No rows: `pick([])` is null; a row is never created.
    @Test fun noRowMeansNone() = runTest {
        assertEquals(LinkedRosterRow.None, find(rows = emptyList(), actor = LinkedRowActor.SELF, signedInEmail = "jo@example.test"))
    }

    // The users document names another organisation (`usableAccount` false), so the email join finds no account here
    // and a self save matches nothing (as iOS `testAMemberHomedInAnotherCompany…`).
    @Test fun aMemberHomedInAnotherCompanyGetsNoRowOnASelfSave() = runTest {
        val visitor = person(storedOrg = "home-org")
        assertEquals(
            LinkedRosterRow.None,
            find(user = visitor, rows = listOf(rowDoc("R-v", "jo@example.test")), actor = LinkedRowActor.SELF, signedInEmail = "jo@example.test"),
        )
    }

    // MARK: - What is written (`linkedRosterRowProfileFields`)

    // `rowFieldsFromProfile` (self): phone, and the names (unchanged here, so the name group is not written);
    // `operativeRowWriteFields` keeps only what differs: the phone.
    @Test fun aSelfSaveWritesThePhone() = runTest {
        val write = engine.linkedRosterRowProfileFields(data(person()), storedRow(), LinkedRowActor.SELF, privatePay = false, org, JsonPrimitive(org))
        assertNotNull(write)
        assertEquals(JsonObject(mapOf("phone" to JsonPrimitive("07700 900222"))), write!!["set"])
        assertEquals(JsonArray(emptyList()), write["remove"])
    }

    // A self save never sets email, isActive or pay, whatever the profile says (it returns before those, and the
    // answer is filtered to `LINKED_ROW_SELF_FIELDS`).
    @Test fun aSelfSaveWritesOnlyOwnRowFields() = runTest {
        val user = JsonObject(data(person(email = "elsewhere@example.test")) + mapOf(
            "isActive" to JsonPrimitive(false),
            "dayRate" to JsonPrimitive(999),
        ))
        val write = engine.linkedRosterRowProfileFields(user, storedRow(), LinkedRowActor.SELF, privatePay = false, org, JsonPrimitive(org))!!
        val allowed = engine.linkedRowSelfFields()!!.toSet()
        assertTrue("phone" in allowed)
        (write["set"] as JsonObject).keys.forEach { assertTrue(it, it in allowed) }
        (write["remove"] as JsonArray).forEach { assertTrue(it.toString(), (it as JsonPrimitive).content in allowed) }
    }

    // `phone: null` with a stored phone → `remove: ["phone"]`; with none stored → nothing.
    @Test fun anEmptyPhoneRemovesTheRowPhone() = runTest {
        val write = engine.linkedRosterRowProfileFields(data(person(mobile = null)), storedRow(), LinkedRowActor.SELF, privatePay = false, org, JsonPrimitive(org))!!
        assertEquals(JsonArray(listOf(JsonPrimitive("phone"))), write["remove"])
        assertNull((write["set"] as JsonObject)["phone"])
        val none = engine.linkedRosterRowProfileFields(data(person(mobile = null)), storedRow(phone = null), LinkedRowActor.SELF, privatePay = false, org, JsonPrimitive(org))!!
        assertEquals(JsonObject(emptyMap()), none["set"])
        assertEquals(JsonArray(emptyList()), none["remove"])
    }

    // Edit user (staff, §11): the same phone rule, a changed mobile onto the row and a cleared one off it.
    @Test fun aStaffSaveCopiesTheMobileToo() = runTest {
        val changed = engine.linkedRosterRowProfileFields(data(person()), storedRow(), LinkedRowActor.STAFF, privatePay = true, org, JsonPrimitive(org))!!
        assertEquals(JsonPrimitive("07700 900222"), (changed["set"] as JsonObject)["phone"])
        val cleared = engine.linkedRosterRowProfileFields(data(person(mobile = null)), storedRow(), LinkedRowActor.STAFF, privatePay = true, org, JsonPrimitive(org))!!
        assertTrue(JsonPrimitive("phone") in (cleared["remove"] as JsonArray))
        assertNull((cleared["set"] as JsonObject)["phone"])
    }

    // Phone and names already match the row: nothing to write.
    @Test fun aProfileAlreadyMatchingItsRowWritesNothing() = runTest {
        val write = engine.linkedRosterRowProfileFields(data(person(mobile = "07700 900111")), storedRow(), LinkedRowActor.SELF, privatePay = false, org, JsonPrimitive(org))!!
        assertEquals(JsonObject(emptyMap()), write["set"])
        assertEquals(JsonArray(emptyList()), write["remove"])
    }

    /** 1.179.0 (P796): of somebody whose own company is another one neither the pay nor the account's status: every sample. */
    @Test fun anotherCompanysPayAndStatusAreNotCopied() = runTest {
        val samples = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it.text("function") == "linkedRosterRowProfileFields" }
        assertTrue(samples.isNotEmpty())
        for (sample in samples) {
            val input = sample.getValue("input").jsonObject
            val answer = engine.linkedRosterRowProfileFields(
                input.getValue("user").jsonObject, input.getValue("row").jsonObject, LinkedRowActor.entries.single { it.token == input.text("actor") },
                privatePay = input["privatePay"] == JsonPrimitive(true), organizationId = input.text("organizationId").orEmpty(),
                homeOrganizationId = input["homeOrganizationId"], activeHere = input["activeHere"]?.jsonPrimitive?.booleanOrNull,
                previousMobile = input.text("previousMobile"),
            )
            assertEquals("${sample["name"]}", sample["expected"], answer)
        }
    }

    // MARK: - What the page says when the copy failed (`profileSaveStepFailedText`, P585)

    // The contract's own cases (`cross-platform-contract.json`, "Edit user, …" and "My Profile").
    @Test fun aFailedStepAfterASavedProfileIsSaidInTheRulebooksWords() = runTest {
        val refused = "Missing or insufficient permissions."
        assertEquals(
            "Sam Lee's profile was saved, but updating their Operatives record failed: Missing or insufficient permissions. Open their profile and check it.",
            engine.profileSaveStepFailedText(ProfileSaveStep.OPERATIVES_RECORD, LinkedRowActor.STAFF, "Sam Lee", refused),
        )
        assertEquals(
            "Sam Lee's profile was saved, but changing whether they are active failed: the server refused it. Open their profile and check it.",
            engine.profileSaveStepFailedText(ProfileSaveStep.ACTIVE, LinkedRowActor.STAFF, "Sam Lee", null),
        )
        assertEquals(
            "Sam Lee's profile was saved, but removing them from their jobs failed: the server refused it. Open their profile and check it.",
            engine.profileSaveStepFailedText(ProfileSaveStep.JOBS, LinkedRowActor.STAFF, "Sam Lee", null),
        )
        assertEquals(
            "Saved. Updating your Operatives record failed: Missing or insufficient permissions.",
            engine.profileSaveStepFailedText(ProfileSaveStep.OPERATIVES_RECORD, LinkedRowActor.SELF, null, refused),
        )
    }

    // MARK: - Every entry of somebody of another company (1.191.0)

    private fun samples(function: String): List<JsonObject> = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == function }
        .also { assertTrue("the contract has samples of $function", it.size >= 10) }
    private fun JsonObject.stored() = StoredDocument(getValue("id").jsonPrimitive.content, getValue("data").jsonObject)
    private fun JsonObject.docs(key: String) = (this[key] as? JsonArray).orEmpty().map { it.jsonObject }

    /** A sample's company, as the app gives it: both lists, its own people and its email claims. */
    private fun JsonObject.staff() = CompanyStaff(
        rows = docs("rows").map { StaffRow(it.getValue("collection").jsonPrimitive.content, it.stored()) },
        users = docs("users").map { it.stored() },
        emailClaims = (this["emailClaims"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content },
    )

    @Test fun theirOwnEntriesAreTheContracts() = runTest {
        for (one in samples("ownStaffRows")) {
            val input = one.getValue("input").jsonObject
            val want = one.getValue("expected").jsonArray.map { it.jsonObject }.map { StaffRow(it.getValue("collection").jsonPrimitive.content, it.stored()) }
            assertEquals("${one["name"]}", want, engine.ownStaffRows(input.getValue("organizationId").jsonPrimitive.content, input.getValue("user").jsonObject.stored(), input.staff()))
        }
    }

    /** What Deactivate and Reactivate here write on them, and the note of which went off. */
    @Test fun turningTheirEntriesOffAndOnIsTheContracts() = runTest {
        for (one in samples("staffRowsActiveWrites")) {
            val input = one.getValue("input").jsonObject
            val want = one.getValue("expected").jsonObject
            val note = want.getValue("membership").jsonObject
            val answer = engine.staffRowsActiveWrites(
                input.getValue("organizationId").jsonPrimitive.content, input["homeOrganizationId"], input.getValue("user").jsonObject.stored(), input.staff(),
                input["membership"] as? JsonObject, input.getValue("isActive").jsonPrimitive.booleanOrNull!!, input.getValue("level").jsonPrimitive.content,
            )
            assertEquals("${one["name"]}", StaffRowsActive(
                want.docs("entries").map { StaffRowActive(it.getValue("collection").jsonPrimitive.content, it.getValue("id").jsonPrimitive.content, it.getValue("isActive").jsonPrimitive.booleanOrNull!!) },
                note.getValue("set").jsonObject, note.getValue("remove").jsonArray.map { it.jsonPrimitive.content },
            ), answer)
        }
    }

    // MARK: - The email claims (1.172.0, P61)

    @Test fun whoseEachClaimIs() = runTest {
        val claims = listOf(JsonObject(mapOf("userId" to JsonPrimitive(" u-Jo "))), JsonObject(emptyMap()), JsonObject(mapOf("userId" to JsonPrimitive("u-2"))))
        assertEquals(listOf(Answered("u-Jo"), Answered<String>(null), Answered("u-2")), engine.parseUserEmailClaims(claims))
        assertEquals(emptyList<Answered<String>>(), engine.parseUserEmailClaims(emptyList()))
    }

    @Test fun theClaimsPathAndOwner() = runTest {
        assertEquals(Answered("organizations/ORG-1/userEmails/jo@x.test"), engine.userEmailClaimPath(" ORG-1 ", " Jo@X.test "))
        for ((organization, email) in listOf("ORG-1" to "", "" to "jo@x.test", "ORG-1" to "a/b@x.test")) {
            assertEquals("$organization, $email", Answered<String>(null), engine.userEmailClaimPath(organization, email))
        }
        assertEquals(Answered("u-Jo"), engine.parseUserEmailClaim(JsonObject(mapOf("userId" to JsonPrimitive(" u-Jo ")))))
        for (nobody in listOf(null, JsonObject(emptyMap()), JsonObject(mapOf("userId" to JsonPrimitive(" "))))) {
            assertEquals("$nobody", Answered<String>(null), engine.parseUserEmailClaim(nobody))
        }
    }
}
