package us.projectplanner.android.ui.materials

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.R
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.MaterialEmailSending
import us.projectplanner.android.data.MaterialSendInput
import us.projectplanner.android.data.MaterialSendList
import us.projectplanner.android.data.MaterialSendRecipient
import us.projectplanner.android.data.MaterialSendResult
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.WholesalerContactInput
import us.projectplanner.android.data.WholesalerEditing
import us.projectplanner.android.data.WholesalerInput
import us.projectplanner.android.data.WholesalerOpened
import us.projectplanner.android.data.WholesalerSave
import us.projectplanner.android.data.write.ServerConfirmation
import us.projectplanner.android.data.write.ServerReason
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.MaterialWhatsAppRecipient
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.nav.OpenPages
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.nav.SaysWhatFailed
import us.projectplanner.android.ui.nav.SessionModels

/**
 * The Send list's WhatsApp part (parity A49) against canned rulebook answers. `material-whatsapp-canned.json` was
 * produced by running the packed `canonical-business.js` 1.122.2 with node: the list's lines and wholesalers are the
 * rulebook readers' own answers (`parseMaterialLineDocument`, `parseWholesalerDocument`), its delivery is
 * `defaultMaterialDeliveryRequiredAt`, and each entry of `calls` is a function, the exact arguments Android must pass
 * and the rulebook's answer. The fake engine answers only a call whose arguments match exactly, so these tests also
 * prove the input Android builds is iOS `MaterialWhatsAppRulebook.payload`'s (plus the organisation's `timeZone`). The
 * real engine is tested on the emulator (`MaterialWhatsAppRulesTest`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MaterialSendListControllerTest {
    private val canned: JsonObject = Json.parseToJsonElement(javaClass.getResource("/material-whatsapp-canned.json")!!.readText()).jsonObject
    private val listJson = canned["list"]!!.jsonObject
    private val list = MaterialSendList(
        jobNumber = listJson["jobNumber"]!!.jsonPrimitive.content,
        siteName = listJson["siteName"]!!.jsonPrimitive.content,
        siteAddress = listJson["siteAddress"]!!.jsonPrimitive.content,
        siteAddressShown = listJson["siteAddress"]!!.jsonPrimitive.content,
        lines = listJson["lines"]!!.jsonArray.map { it.jsonObject },
        wholesalers = listJson["wholesalers"]!!.jsonArray.map { it.jsonObject },
        countryCode = listJson["countryCode"]!!.jsonPrimitive.content,
        deliveryAt = listJson["deliveryAt"]!!.jsonPrimitive.content,
        // `MATERIAL_STATUS_LABELS`, as the rulebook gives it (1.176.0).
        statusLabels = mapOf("draft" to "Draft", "sentForQuote" to "Sent for quote", "ordered" to "Ordered"),
    )
    private val sender = canned["sender"]!!.jsonObject.let {
        WhatsAppSender(it["organisationName"]!!.jsonPrimitive.content, it["userName"]!!.jsonPrimitive.content, it["timeZone"]!!.jsonPrimitive.content)
    }

    private class Canned(private val calls: List<JsonObject>, private val silent: Set<String> = emptySet()) : RulebookEngine {
        val asked = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            asked += function
            if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
            val hit = calls.firstOrNull { it["function"]!!.jsonPrimitive.content == function && it["args"] == args }
                ?: return RuleAnswer.NoAnswer("not canned: $function $args")
            return RuleAnswer.Value(hit["answer"]!!)
        }
    }

    /** `failureMessage` (1.200.0 §36); the real one is `FailureReasonRulesTest`'s. */
    private val refusedCalls = Json.parseToJsonElement(
        """[{"function":"failureMessage","args":["Could not save the mobile number. Try again.","The server refused it."],"answer":"Could not save the mobile number. The server refused it."}]""",
    ).jsonArray.map { it.jsonObject }

    /**
     * The required delivery editor's answers (`material-delivery-canned.json`, the packed rulebook 1.132.0 run with node):
     * the list's default read back, then a day and a time picked.
     */
    private val deliveryCalls = Json.parseToJsonElement(javaClass.getResource("/material-delivery-canned.json")!!.readText())
        .jsonObject["calls"]!!.jsonArray.map { it.jsonObject }

    /**
     * Sending a quote or an order (`material-send-review-canned.json`, the packed rulebook 1.139.0 run with node): one
     * wholesaler per order and the resend review on this list (m1 draft, m2 ordered; w1 holds c1 and c2, w2 holds c3).
     */
    private val reviewCalls = Json.parseToJsonElement(javaClass.getResource("/material-send-review-canned.json")!!.readText())
        .jsonObject["calls"]!!.jsonArray.map { it.jsonObject }

    /** One-off addresses and who signs (`material-one-off-canned.json`, the packed rulebook 1.164.0 run with node), on this list's contacts. */
    private val oneOffCalls = Json.parseToJsonElement(javaClass.getResource("/material-one-off-canned.json")!!.readText())
        .jsonObject["calls"]!!.jsonArray.map { it.jsonObject }

    private fun engine(silent: Set<String> = emptySet()) = Canned(canned["calls"]!!.jsonArray.map { it.jsonObject } + deliveryCalls + reviewCalls + oneOffCalls + refusedCalls, silent)

    private fun TestScope.controller(engine: RulebookEngine = engine()) = MaterialSendListController(engine, this, sender).also { it.listReady(list) }

    private fun MaterialSendListController.row() = (whatsApp.value!!.row as WhatsAppRowState.Ready).row

    @Test fun everyLineOfTheDayStartsTicked() = runTest {
        val c = controller()
        assertEquals(setOf("m1", "m2"), c.selection.value.lineIds)
        c.toggleLine("m1")
        // A later snapshot keeps the choice (iOS sets the ticks once, on appear).
        c.listReady(list)
        assertEquals(setOf("m2"), c.selection.value.lineIds)
    }

    /** "Draft ready to send" ticks only the drafts `materialDraftSend` names (1.187.0); the other lines can still be ticked. */
    @Test fun onlyTheDraftsStartTickedFromTheBanner() = runTest {
        val c = MaterialSendListController(engine(), this, sender, ticked = materialLinesOf(materialLinesArg(listOf("m2", "gone"))))
        c.listReady(list)
        assertEquals(setOf("m2"), c.selection.value.lineIds)
        assertEquals(listOf("m2"), c.selectedLines(list).map { it["id"]!!.jsonPrimitive.content })
        c.toggleLine("m1")
        c.listReady(list)
        assertEquals(setOf("m1", "m2"), c.selection.value.lineIds)
        // The only draft has no day: nothing is ticked, not everything.
        val none = MaterialSendListController(engine(), this, sender, ticked = materialLinesOf(Page.decode(Page(Routes.JOB_MATERIAL_SEND_LIST, mapOf("lines" to materialLinesArg(emptyList()))).encode()).arg("lines")!!))
        none.listReady(list)
        assertEquals(emptySet<String>(), none.selection.value.lineIds)
    }

    /** The page opens on the phone's own copy, which may miss lines: what the server's list adds to it is ticked too. */
    @Test fun linesTheServerAddsAreTickedUntilATickIsChanged() = runTest {
        val c = MaterialSendListController(engine(), this, sender)
        c.listReady(list.copy(lines = list.lines.take(1), linesRead = false))
        assertEquals(setOf("m1"), c.selection.value.lineIds)
        c.listReady(list)
        assertEquals(setOf("m1", "m2"), c.selection.value.lineIds)
        c.toggleLine("m2")
        c.listReady(list)
        assertEquals(setOf("m1"), c.selection.value.lineIds)
    }

    /** iOS sets the ticks once, as the sheet opens: a line a colleague adds after that is not sent unseen. */
    @Test fun aLineThatComesWhileTheListIsOpenIsNotTicked() = runTest {
        val c = MaterialSendListController(engine(), this, sender)
        c.listReady(list.copy(lines = list.lines.take(1)))
        c.listReady(list)
        assertEquals(setOf("m1"), c.selection.value.lineIds)
        assertEquals(listOf("m1"), c.selectedLines(list).map { it["id"]!!.jsonPrimitive.content })
        c.toggleLine("m2")
        assertEquals("the person can still tick it", setOf("m1", "m2"), c.selection.value.lineIds)
    }

    /** A colleague changes a line, and the server's list comes only then: what was taken off stays off. */
    @Test fun aTickTakenOffStaysOffWhenALineIsChanged() = runTest {
        val c = MaterialSendListController(engine(), this, sender)
        c.listReady(list.copy(linesRead = false))
        c.toggleLine("m1")
        c.listReady(list.copy(lines = list.lines.map { JsonObject(it + ("quantityText" to JsonPrimitive("99"))) }))
        assertEquals(setOf("m2"), c.selection.value.lineIds)
    }

    @Test fun theLastRowStaysWhileTheNextIsWorkedOut() = runTest {
        val c = controller()
        c.toggleContact("c1")
        c.beginWhatsApp(list)
        assertEquals(WhatsAppRowState.Loading, c.whatsApp.value!!.row)
        advanceUntilIdle()
        val order = c.row()
        c.setType(WhatsAppType.Quote)
        // No flicker: the order's row (Copy and Open usable) until the quote's answer arrives.
        assertEquals(order, c.row())
        advanceUntilIdle()
        assertTrue(c.row().message.contains("QUOTE REQUEST"))
        c.setPhone("0113 496 0000")
        assertTrue(c.row().message.contains("QUOTE REQUEST"))
    }

    @Test fun noContactTickedShowsTheAlertAndOpensNothing() = runTest {
        val c = controller()
        c.beginWhatsApp(list)
        assertTrue(c.needsRecipient.value)
        assertNull(c.whatsApp.value)
        c.dismissNeedsRecipient()
        assertFalse(c.needsRecipient.value)
    }

    @Test fun noLineTickedDoesNothing() = runTest {
        val c = controller()
        c.toggleLine("m1")
        c.toggleLine("m2")
        c.toggleContact("c1")
        c.beginWhatsApp(list)
        assertFalse(c.needsRecipient.value)
        assertNull(c.whatsApp.value)
    }

    @Test fun theOrderMessageIsTheRulebooksForTheFirstContact() = runTest {
        val c = controller()
        c.toggleContact("c3")
        c.toggleContact("c1")
        c.beginWhatsApp(list)
        val ui = c.whatsApp.value!!
        // Contacts wholesaler by wholesaler in the list's order: TEST-Supplies' Sam, then Another Wholesale's Kim.
        assertEquals(listOf("c1", "c3"), ui.recipients.map { it.id })
        assertEquals("TEST-Supplies", ui.recipients.first().wholesalerName)
        assertEquals(WhatsAppType.Order, ui.type)
        assertEquals("07700 900123", ui.phone)
        assertEquals(WhatsAppRowState.Loading, ui.row)
        advanceUntilIdle()
        val row = c.row()
        assertTrue(row.ok)
        assertEquals("447700900123", row.digits)
        assertTrue(row.message.contains("Required delivery: Friday 11 December at 08:00"))
        assertTrue(row.message.contains("• Pipe"))
        assertTrue(row.message.contains("• Back box"))
        assertEquals(row.url, c.linkToOpen())
        c.openResult(true)
        assertEquals(WhatsAppHint.Opened, c.whatsApp.value!!.hint)
        c.openResult(false)
        assertEquals(WhatsAppHint.OpenFailed, c.whatsApp.value!!.hint)
    }

    @Test fun aQuoteHasNoDelivery() = runTest {
        val c = controller()
        c.toggleContact("c1")
        c.beginWhatsApp(list)
        c.setType(WhatsAppType.Quote)
        advanceUntilIdle()
        val row = c.row()
        assertTrue(row.message.contains("QUOTE REQUEST"))
        assertFalse(row.message.contains("Required delivery"))
    }

    @Test fun aContactWithNoMobileSaysWhyAndTypingOneAsksAgain() = runTest {
        val c = controller()
        c.toggleContact("c2")
        c.beginWhatsApp(list)
        advanceUntilIdle()
        assertFalse(c.row().ok)
        assertEquals("No mobile number is saved for this contact.", c.row().reason)
        // Open is refused with the rulebook's reason as the hint (iOS `openWhatsApp`).
        assertNull(c.linkToOpen())
        assertEquals(WhatsAppHint.Reason("No mobile number is saved for this contact."), c.whatsApp.value!!.hint)
        c.setPhone("07700 900456")
        assertNull(c.whatsApp.value!!.hint)
        advanceUntilIdle()
        assertTrue(c.row().ok)
        assertEquals("447700900456", c.row().digits)
    }

    @Test fun aLandlineIsRefused() = runTest {
        val c = controller()
        c.toggleContact("c1")
        c.beginWhatsApp(list)
        c.setPhone("0113 496 0000")
        advanceUntilIdle()
        assertEquals("This looks like a landline. WhatsApp needs a mobile number.", c.row().reason)
    }

    @Test fun anotherContactTakesItsOwnMobileAndClearsTheHint() = runTest {
        val c = controller()
        c.toggleContact("c1")
        c.toggleContact("c3")
        c.beginWhatsApp(list)
        advanceUntilIdle()
        c.copied()
        assertEquals(WhatsAppHint.Copied, c.whatsApp.value!!.hint)
        c.selectRecipient("c3")
        assertEquals("+353 87 123 4567", c.whatsApp.value!!.phone)
        assertNull(c.whatsApp.value!!.hint)
        advanceUntilIdle()
        assertEquals("c3", c.row().recipientId)
        assertEquals("353871234567", c.row().digits)
    }

    @Test fun onlyTheTickedLinesGoIn() = runTest {
        val c = controller()
        c.toggleLine("m1")
        c.toggleContact("c1")
        c.beginWhatsApp(list)
        advanceUntilIdle()
        assertFalse(c.row().message.contains("Pipe"))
        assertTrue(c.row().message.contains("Back box"))
    }

    @Test fun noAnswerIsCouldntLoadTheRulesAndTryAgainAsksAgain() = runTest {
        val silent = Canned(canned["calls"]!!.jsonArray.map { it.jsonObject }, setOf("materialWhatsAppRows"))
        val c = controller(silent)
        c.toggleContact("c1")
        c.beginWhatsApp(list)
        advanceUntilIdle()
        assertEquals(WhatsAppRowState.NoAnswer, c.whatsApp.value!!.row)
        assertNull(c.linkToOpen())
        val before = silent.asked.count { it == "materialWhatsAppRows" }
        c.retry()
        advanceUntilIdle()
        assertEquals(before + 1, silent.asked.count { it == "materialWhatsAppRows" })
        // No delivery rule answer either: no row, never a guessed message.
        val noDelivery = controller(engine(setOf("materialOrderIncludesDeliveryRequired")))
        noDelivery.toggleContact("c1")
        noDelivery.beginWhatsApp(list)
        advanceUntilIdle()
        assertEquals(WhatsAppRowState.NoAnswer, noDelivery.whatsApp.value!!.row)
    }

    @Test fun closingForgetsThePage() = runTest {
        val c = controller()
        c.toggleContact("c1")
        c.beginWhatsApp(list)
        c.closeWhatsApp()
        advanceUntilIdle()
        assertNull(c.whatsApp.value)
    }

    // MARK: - The email part (Quote / Order, one-off rows)

    /** The email part's stand-in: the answers [MaterialEmailSending] would give, and every press it was handed. */
    private class FakeEmail(
        var result: MaterialSendResult = MaterialSendResult.Sent(2, 2),
        var may: Boolean? = true,
        /** What [check] answers: null lets the press go on (who may send, online only, the recipient check). */
        var refusal: MaterialSendResult? = null,
    ) : MaterialEmailSending {
        val sent = mutableListOf<MaterialSendInput>()
        val checked = mutableListOf<MaterialSendInput>()
        override suspend fun check(session: Session, input: MaterialSendInput): MaterialSendResult? {
            checked += input
            return refusal
        }
        override val connection: StateFlow<Boolean> = MutableStateFlow(true)
        override suspend fun maySend(session: Session): Boolean? = may
        override suspend fun offlineAllowed(): Boolean? = false
        override suspend fun send(session: Session, input: MaterialSendInput): MaterialSendResult {
            sent += input
            return result
        }
    }

    private val session = Session(
        uid = "u1", email = "ada@org.test", organizationId = "org1", organizationName = "TEST Electrical", timeZone = "Europe/London",
        permissionLevel = "manager", user = JsonObject(mapOf("firstName" to JsonPrimitive("Ada"), "surname" to JsonPrimitive("Admin"), "displayName" to JsonPrimitive("Ada A."))), userDocument = JsonObject(emptyMap()),
    )

    private var oneOffIds = 0

    private fun TestScope.emailController(email: FakeEmail, engine: RulebookEngine = engine()) =
        MaterialSendListController(engine, this, sender, email, session, newId = { "o${++oneOffIds}" })
            .also { it.listReady(list) }

    @Test fun theEmailRulesAreAskedOnOpenAndTryAgainAsksAgain() = runTest {
        val email = FakeEmail(may = null)
        val c = emailController(email)
        advanceUntilIdle()
        assertTrue(c.email.value.rulesUnavailable)
        assertNull(c.email.value.maySend)
        email.may = true
        c.loadEmailRules()
        advanceUntilIdle()
        assertFalse(c.email.value.rulesUnavailable)
        assertEquals(true, c.email.value.maySend)
        assertEquals(false, c.email.value.offlineAllowed)
    }

    /** Why Quote and Order are off, in the rulebook's words (`Constants` below). */
    @Test fun theReasonsQuoteAndOrderAreOffAreTheRulebooks() = runTest {
        val refused = emailController(FakeEmail(may = false), Constants())
        advanceUntilIdle()
        assertEquals("Only admins and managers can send quotes and orders.", refused.email.value.refused)
        assertEquals("Connect to the internet to change this", refused.email.value.onlineOnly)
        val allowed = emailController(FakeEmail(may = true), Constants())
        advanceUntilIdle()
        assertNull(allowed.email.value.refused)
        assertEquals("Connect to the internet to change this", allowed.email.value.onlineOnly)
        assertEquals("Choose a wholesaler contact or add an email address.", allowed.email.value.noRecipient)
    }

    /** The three sentences as the packed rulebook exports them; everything else as [engine]. */
    private inner class Constants(private val rest: RulebookEngine = engine()) : RulebookEngine by rest {
        private val words = mapOf(
            "MATERIAL_ORDER_SEND_REFUSED_MESSAGE" to "Only admins and managers can send quotes and orders.",
            "OFFLINE_ONLINE_ONLY_MESSAGE" to "Connect to the internet to change this",
            "MATERIAL_ORDER_NO_RECIPIENT_MESSAGE" to "Choose a wholesaler contact or add an email address.",
        )
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> =
            calls.map { call -> words[call.function]?.let { RuleAnswer.Value(JsonPrimitive(it)) } ?: rest.batch(listOf(call)).single() }
    }

    private val tooMany = "Add at most 3 email addresses that are not saved on a wholesaler. Save a regular supplier as a wholesaler contact."

    private fun TestScope.type(c: MaterialSendListController, name: String, email: String) {
        c.setOneOffName(name)
        c.setOneOffEmail(email)
        advanceUntilIdle()
    }

    private fun TestScope.add(c: MaterialSendListController, name: String, email: String) {
        type(c, name, email)
        c.addOneOff()
        advanceUntilIdle()
    }

    @Test fun aFilledInOneOffCountsWithoutAddAndAddClearsTheFields() = runTest {
        val c = emailController(FakeEmail())
        advanceUntilIdle()
        type(c, "", "one@other.test")
        assertEquals("an email without a name is a hint, not a recipient", "Add a name to include this email.", c.email.value.needsName)
        assertNull(c.email.value.pending)
        assertEquals(0, c.recipientCount())
        type(c, "One Off", "one@other.test")
        assertNull(c.email.value.needsName)
        assertEquals(1, c.recipientCount())
        c.addOneOff()
        advanceUntilIdle()
        assertEquals(listOf(OneOffRecipient("o1", "One Off", "one@other.test")), c.email.value.added)
        assertEquals("", c.email.value.name)
        assertEquals("", c.email.value.email)
        assertEquals(1, c.recipientCount())
        c.removeOneOff("o1")
        advanceUntilIdle()
        assertTrue(c.email.value.added.isEmpty())
        assertEquals(0, c.recipientCount())
    }

    /** The boxes show the page's own copy: each letter is in it at once, before anything else runs, so none typed fast is lost. */
    @Test fun lettersTypedFastAreAllKept() = runTest {
        val c = emailController(FakeEmail())
        c.toggleContact("c1")
        c.beginWhatsApp(list)
        advanceUntilIdle()
        fun type(text: String, put: (String) -> Unit, shown: () -> String) {
            for (n in 1..text.length) {
                put(text.take(n))
                assertEquals(text.take(n), shown())
            }
        }
        type("One Off", c::setOneOffName) { c.email.value.name }
        type("one@other.test", c::setOneOffEmail) { c.email.value.email }
        type("07700 900456", c::setPhone) { c.whatsApp.value!!.phone }
        advanceUntilIdle()
        assertEquals("the rulebook's answers change none", listOf("One Off", "one@other.test", "07700 900456"), listOf(c.email.value.name, c.email.value.email, c.whatsApp.value!!.phone))
    }

    /** RULEBOOK §28 (P403): an address typed again replaces its row, so a wrong name can be corrected. */
    @Test fun anAddressTypedAgainReplacesItsRow() = runTest {
        val c = emailController(FakeEmail())
        advanceUntilIdle()
        add(c, "One Off", "one@other.test")
        type(c, "Wrong Name", "ONE@other.test")
        assertEquals("counted once", 1, c.recipientCount())
        c.addOneOff()
        advanceUntilIdle()
        assertEquals(listOf(OneOffRecipient("o2", "Wrong Name", "ONE@other.test")), c.email.value.added)
    }

    /** A fourth typed address is refused in the rulebook's words: neither added nor left out of a send in silence. */
    @Test fun aFourthOneOffIsRefusedAndNothingIsSent() = runTest {
        val email = FakeEmail()
        val c = emailController(email)
        advanceUntilIdle()
        add(c, "One Off", "one@other.test")
        add(c, "B", "b@x.test")
        add(c, "C", "c@x.test")
        add(c, "D", "d@x.test")
        assertEquals(tooMany, c.email.value.tooMany)
        assertEquals(listOf("o1", "o2", "o3"), c.email.value.added.map { it.id })
        assertEquals("what was typed stays", "d@x.test", c.email.value.email)
        assertEquals(3, c.recipientCount())
        c.toggleContact("c1")
        c.beginSend(MaterialRequestType.Quote, list, "j1", "2026-12-10")
        advanceUntilIdle()
        assertEquals(MaterialSendResult.Refused(tooMany), c.email.value.error)
        assertTrue(email.sent.isEmpty())
        // A saved wholesaler contact's address takes none of the three places.
        add(c, "Sam Again", "sam@supplies.test")
        assertNull(c.email.value.tooMany)
        assertEquals(4, c.email.value.added.size)
    }

    /** iOS: `displaySiteAddress` on the page, `project.siteAddress` in the order (`MaterialsSendListSheet.swift` :216 and :683). */
    @Test fun thePageShowsTheTidiedAddressAndTheEmailHasTheStoredOne() = runTest {
        val job = list.copy(siteAddress = "1 High St, London sw1x9hr", siteAddressShown = "1 High St, London SW1X 9HR")
        assertEquals("1 High St, London SW1X 9HR", sendListUi(job, "Europe/London").siteAddress)
        val email = FakeEmail()
        val c = emailController(email)
        advanceUntilIdle()
        c.toggleContact("c1")
        c.beginSend(MaterialRequestType.Quote, job, "j1", "2026-12-10")
        advanceUntilIdle()
        assertEquals("1 High St, London sw1x9hr", email.sent.single().siteAddress)
    }

    @Test fun withoutTheOneOffRuleNothingIsAddedOrSent() = runTest {
        val email = FakeEmail()
        val c = emailController(email, engine(setOf("materialOneOffRecipientsWith")))
        advanceUntilIdle()
        add(c, "One Off", "one@other.test")
        assertTrue(c.email.value.added.isEmpty())
        assertTrue(c.email.value.rulesUnavailable)
        c.toggleContact("c1")
        c.beginSend(MaterialRequestType.Quote, list, "j1", "2026-12-10")
        advanceUntilIdle()
        assertEquals(MaterialSendResult.RulesUnavailable, c.email.value.error)
        assertTrue(email.sent.isEmpty())
    }

    // MARK: - "Save mobile to this contact"

    private class FakeWholesalers(var may: Boolean? = true, vararg answers: WholesalerSave) : WholesalerEditing {
        private val queue = ArrayDeque(answers.toList())
        val saved = mutableListOf<Pair<WholesalerOpened?, WholesalerInput>>()
        override val connection = MutableStateFlow(true)
        override suspend fun mayManage(session: Session): Boolean? = may
        override suspend fun blocked(): WholesalerSave? = null
        override suspend fun storedContacts(session: Session, id: String): JsonElement? = null
        override suspend fun formCheck(opened: WholesalerOpened?, input: WholesalerInput, storedContacts: JsonElement?): WholesalerSave? = null
        override fun newContactId() = "new"
        override suspend fun contactRequiredMessage(): String? = null
        override suspend fun save(session: Session, opened: WholesalerOpened?, input: WholesalerInput): WholesalerSave {
            saved += opened to input
            return queue.removeFirst()
        }
        override suspend fun delete(session: Session, id: String): WholesalerSave = WholesalerSave.Saved
        override suspend fun primaryContactId(contacts: List<WholesalerContactInput>): String? = null
    }

    private fun TestScope.whatsAppController(wholesalers: FakeWholesalers) =
        MaterialSendListController(engine(), this, sender, FakeEmail(), session, wholesalers).also { it.listReady(list) }

    /** The hint has no title: what was not saved comes before the server's reason. */
    @Test fun aMobileTheServerRefusesSaysWhatWasNotSavedAndWhy() = runTest {
        for ((reason, said) in listOf("The server refused it." to "Could not save the mobile number. The server refused it.", null to "Could not save the mobile number. Try again.")) {
            val c = whatsAppController(FakeWholesalers(true, WholesalerSave.Failed(reason ?: "Please try again.", ServerReason(reason))))
            c.toggleContact("c2")
            c.beginWhatsApp(list)
            advanceUntilIdle()
            c.setPhone("07700 900456")
            advanceUntilIdle()
            c.saveMobile()
            advanceUntilIdle()
            assertEquals(WhatsAppHint.Reason(said), c.whatsApp.value!!.hint)
        }
    }

    /** Known issue #1873: Back, or another contact, while "Saving…": the refusal went with the page and nobody was told. */
    @Test fun aMobileRefusedOnceItsPageHasGoneIsStillSaid() = runTest {
        for (leave in listOf<(MaterialSendListController) -> Unit>({ it.closeWhatsApp() }, { it.selectRecipient("c3") })) {
            val c = whatsAppController(FakeWholesalers(true, WholesalerSave.Failed("The server refused it.", ServerReason("The server refused it."))))
            c.toggleContact("c2")
            c.toggleContact("c3")
            c.beginWhatsApp(list)
            advanceUntilIdle()
            assertEquals("c2", c.whatsApp.value!!.recipientId)
            c.setPhone("07700 900456")
            val firm = c.whatsApp.value!!.recipients.first { it.id == "c2" }.wholesalerName
            c.saveMobile()
            leave(c)
            advanceUntilIdle()
            val said = "Could not save the mobile number. The server refused it."
            assertEquals(WholesalerAlert.SaveFailed(said, firm), c.mobileAlert.value)
            assertEquals(LateReason.Words(said, firm), c.failed.first())
            c.failedTold()
            assertNull(c.mobileAlert.value)
            assertNull(c.failed.first())
        }
    }

    /** What the app says itself of [c] once its page has closed ([OpenPages.sayWhatFailed]); [close]: a tapped notice closes it. */
    private class Heard(c: MaterialSendListController, scope: CoroutineScope) {
        val said = mutableListOf<LateReason>()
        private val page = Page(Routes.JOB_MATERIAL_SEND_LIST, mapOf("id" to "j1"))
        private val pages = OpenPages().apply { now(listOf(page)) }
        private val model = object : SaysWhatFailed {
            override val failed = c.failed
            override val unread = c.unread
            override fun failedTold() = c.failedTold()
        }

        init {
            pages.sayWhatFailed(model, scope, page) { said += it }
        }

        fun close() = pages.now(emptyList())
    }

    /** Known issue #1873: a notice tapped while the message page says "Saving…" closes the list as well; the refusal was said to nobody. */
    @Test fun aMobileRefusedIsSaidWhenTheWholeListHasClosed() = runTest {
        val refused = WholesalerSave.Failed("The server refused it.", ServerReason("The server refused it."))
        val words = "Could not save the mobile number. The server refused it."
        for (whenRefused in listOf("the list has closed", "its contact's page is open", "only the message page has closed")) {
            val answer = CompletableDeferred<WholesalerSave>()
            val c = whatsAppController(FakeWholesalers(true, WholesalerSave.WaitingForServer(ServerConfirmation { answer.await() })))
            val app = Heard(c, backgroundScope)
            fun settle() { advanceUntilIdle(); runCurrent() }
            c.toggleContact("c2")
            c.beginWhatsApp(list)
            settle()
            c.setPhone("07700 900456")
            val firm = c.whatsApp.value!!.recipient!!.wholesalerName
            c.saveMobile()
            settle()
            when (whenRefused) {
                "the list has closed" -> app.close()
                "only the message page has closed" -> c.closeWhatsApp()
            }
            settle()
            answer.complete(refused)
            settle()
            val readOnThePage = whenRefused == "its contact's page is open"
            if (readOnThePage) assertEquals(WhatsAppHint.Reason(words), c.whatsApp.value!!.hint)
            // Its message over the list, not read yet, goes with the list.
            app.close()
            settle()
            assertEquals(whenRefused, if (readOnThePage) emptyList<LateReason>() else listOf<LateReason>(LateReason.Words(words, firm)), app.said)
            assertNull(whenRefused, c.mobileAlert.value)
        }
    }

    /** Known issue #1873: "Could not send" went with the list when a tapped notice closed it before its OK. */
    @Test fun anEmailThatDidNotGoIsSaidWhenItsAlertGoesUnread() = runTest {
        for (read in listOf(false, true)) {
            val c = emailController(FakeEmail(result = MaterialSendResult.EmailRefused("bad address")))
            val app = Heard(c, backgroundScope)
            fun settle() { advanceUntilIdle(); runCurrent() }
            settle()
            c.toggleContact("c1")
            c.beginSend(MaterialRequestType.Quote, list, "j1", "2026-12-10")
            settle()
            assertNotNull("the page's own alert", c.email.value.error)
            assertTrue("while the page is open it is the page's to say", app.said.isEmpty())
            if (read) c.dismissSendError()
            settle()
            app.close()
            settle()
            val once = listOf<LateReason>(LateReason.Own(R.string.materials_email_not_sent, list.siteName, "bad address"))
            assertEquals("read: $read", if (read) emptyList<LateReason>() else once, app.said)
            assertNull(c.email.value.error)
        }
    }

    /** Another company or a changed access takes the page, not the save. */
    @Test fun aMobileBeingSavedOutlivesItsPagesModel() = runTest(UnconfinedTestDispatcher()) {
        val slow = CompletableDeferred<WholesalerSave>()
        val wholesalers = FakeWholesalers(true, WholesalerSave.WaitingForServer(ServerConfirmation { slow.await() }))
        val page = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + Job())
        val c = MaterialSendListController(engine(), page, sender, FakeEmail(), session, wholesalers).also { it.listReady(list) }
        c.toggleContact("c2")
        c.beginWhatsApp(list)
        c.setPhone("07700 900456")
        c.saveMobile()
        page.cancel()
        assertEquals(1, wholesalers.saved.size)
        slow.complete(WholesalerSave.RulesUnavailable)
        assertEquals(LateReason.NoRules(), c.failed.first())
    }

    @Test fun aTypedMobileIsSavedToTheContact() = runTest {
        val wholesalers = FakeWholesalers(true, WholesalerSave.Failed("Missing or insufficient permissions."), WholesalerSave.Saved)
        val c = whatsAppController(wholesalers)
        c.toggleContact("c2")
        c.beginWhatsApp(list)
        advanceUntilIdle()
        assertFalse("no mobile typed", c.whatsApp.value!!.offersSaveMobile)
        c.setPhone(" 07700 900456 ")
        advanceUntilIdle()
        assertTrue(c.whatsApp.value!!.offersSaveMobile)
        c.saveMobile()
        assertTrue(c.whatsApp.value!!.savingMobile)
        advanceUntilIdle()
        assertEquals(WhatsAppHint.Reason("Missing or insufficient permissions."), c.whatsApp.value!!.hint)
        assertTrue("still offered", c.whatsApp.value!!.offersSaveMobile)
        c.saveMobile()
        advanceUntilIdle()
        assertEquals(WhatsAppHint.MobileSaved, c.whatsApp.value!!.hint)
        assertFalse(c.whatsApp.value!!.offersSaveMobile)
        assertFalse(c.whatsApp.value!!.savingMobile)
        // The firm as read, with that contact's phone and nothing else changed: only the phone goes over what is stored.
        val (opened, input) = wholesalers.saved.last()
        val firm = wholesalerInput(list.wholesalers.first())
        assertEquals(WholesalerOpened("w1", firm), opened)
        assertEquals(firm.copy(contacts = firm.contacts.map { if (it.id == "c2") it.copy(phone = "07700 900456") else it }), input)
    }

    @Test fun saveMobileIsOnlyForAWholesalersContactAndWhoeverMayChangeIt() = runTest {
        val refused = whatsAppController(FakeWholesalers(may = false))
        refused.toggleContact("c2")
        refused.beginWhatsApp(list)
        refused.setPhone("07700 900456")
        advanceUntilIdle()
        assertFalse(refused.whatsApp.value!!.offersSaveMobile)

        val oneOff = whatsAppController(FakeWholesalers())
        advanceUntilIdle()
        add(oneOff, "One Off", "one@other.test")
        oneOff.beginWhatsApp(list)
        oneOff.setPhone("07700 900456")
        advanceUntilIdle()
        assertTrue(oneOff.whatsApp.value!!.mayManageContacts)
        assertFalse(oneOff.whatsApp.value!!.offersSaveMobile)
    }

    @Test fun oneOffsAreWhatsAppRecipientsWithNoMobile() = runTest {
        val c = emailController(FakeEmail())
        advanceUntilIdle()
        c.toggleContact("c1")
        add(c, "One Off", "one@other.test")
        assertEquals(
            listOf(MaterialWhatsAppRecipient("c1", "Sam", "TEST-Supplies", "07700 900123"), MaterialWhatsAppRecipient("o1", "One Off", null, "")),
            c.recipients(list),
        )
    }

    @Test fun anOrderHandsTheTickedLinesContactsAndOneOffsToTheSender() = runTest {
        val email = FakeEmail()
        val c = emailController(email)
        advanceUntilIdle()
        c.toggleLine("m2")
        c.toggleContact("c3")
        c.setOneOffName("One Off")
        c.setOneOffEmail("one@other.test")
        c.setPlainText(true)
        c.beginSend(MaterialRequestType.Order, list, "j1", "2026-12-10")
        advanceUntilIdle()
        val input = email.sent.single()
        assertEquals("order", input.requestType)
        assertEquals("j1", input.jobId)
        assertEquals("2026-12-10", input.dayKey)
        assertEquals(list.jobNumber, input.jobNumber)
        assertEquals(listOf("m1"), input.lines.map { it["id"]!!.jsonPrimitive.content })
        assertEquals(
            listOf(MaterialSendRecipient("Kim", "kim@another.test", "Another Wholesale"), MaterialSendRecipient("One Off", "one@other.test", null)),
            input.recipients,
        )
        assertEquals(listOf("sam@supplies.test", "jo@supplies.test", "kim@another.test"), input.savedContactEmails)
        assertTrue(input.sendAsPlainText)
        assertEquals(list.deliveryAt, input.deliveryAt)
        assertEquals(SendConfirmation(MaterialRequestType.Order, itemCount = 2, recipientCount = 2), c.email.value.sent)
        assertFalse(c.email.value.sending)
    }

    /** The email service refused one address: the sent page counts who got it and names who did not (web, owner decision 3 Nov). */
    @Test fun anAddressTheEmailServiceRefusedReachesTheSentPage() = runTest {
        val c = emailController(FakeEmail(result = MaterialSendResult.Sent(recipientCount = 1, itemCount = 1, refused = listOf("one@other.test"))))
        advanceUntilIdle()
        c.toggleLine("m2")
        c.toggleContact("c3")
        c.setOneOffName("One Off")
        c.setOneOffEmail("one@other.test")
        c.beginSend(MaterialRequestType.Order, list, "j1", "2026-12-10")
        advanceUntilIdle()
        assertEquals(SendConfirmation(MaterialRequestType.Order, itemCount = 1, recipientCount = 1, refused = listOf("one@other.test")), c.email.value.sent)
    }

    @Test fun aTapAfterTheEmailWentSendsNoSecondOne() = runTest {
        val email = FakeEmail()
        val c = emailController(email)
        advanceUntilIdle()
        c.toggleContact("c1")
        c.beginSend(MaterialRequestType.Quote, list, "j1", "2026-12-10")
        c.beginSend(MaterialRequestType.Quote, list, "j1", "2026-12-10")
        advanceUntilIdle()
        assertNotNull(c.email.value.sent)
        c.beginSend(MaterialRequestType.Quote, list, "j1", "2026-12-10")
        advanceUntilIdle()
        assertEquals(1, email.sent.size)
    }

    @Test fun aSendThatDidNotGoShowsWhyAndStaysOnTheList() = runTest {
        val email = FakeEmail(result = MaterialSendResult.Unconfirmed("May have gone"))
        val c = emailController(email)
        advanceUntilIdle()
        c.toggleContact("c1")
        c.beginSend(MaterialRequestType.Quote, list, "j1", "2026-12-10")
        advanceUntilIdle()
        assertEquals(MaterialSendResult.Unconfirmed("May have gone"), c.email.value.error)
        assertNull(c.email.value.sent)
        c.dismissSendError()
        assertNull(c.email.value.error)
    }

    /** Known issue #1182: an order that failed after Back told nobody. [MaterialSendListController.failed] is what the app says then. */
    @Test fun aSendThatDidNotGoIsKnownToTheAppUnderTheJobsName() = runTest {
        val job = list.siteName
        val said = mapOf(
            // Never the page's "Send again is safe": the list opened anew can make another email of it.
            MaterialSendResult.Unconfirmed("Send again is safe") to LateReason.Own(R.string.materials_email_unconfirmed_late, job),
            MaterialSendResult.Unconfirmed(null) to LateReason.Own(R.string.materials_email_unconfirmed_late, job),
            MaterialSendResult.StillSending to LateReason.Own(R.string.materials_email_unconfirmed_late, job),
            MaterialSendResult.OnlineOnly("No signal") to LateReason.Words("No signal", job),
            MaterialSendResult.NotSignedIn to LateReason.Own(R.string.materials_email_not_signed_in, job),
            MaterialSendResult.NotConfigured to LateReason.Own(R.string.materials_email_not_configured, job),
            MaterialSendResult.Refused("Not you") to LateReason.Words("Not you", job),
            MaterialSendResult.EmailRefused("bad address") to LateReason.Own(R.string.materials_email_not_sent, job, "bad address"),
            MaterialSendResult.RulesUnavailable to LateReason.NoRules(job),
            MaterialSendResult.Sent(1, 2) to null,
            MaterialSendResult.Sent(1, 2, listOf("bob@w.test", "ann@w.test")) to LateReason.Own(R.string.materials_email_refused_late, job, "bob@w.test, ann@w.test"),
            // It went: under "Quote sent", never "Change not saved" (row 1785).
            MaterialSendResult.Sent(1, 2, recorded = false) to LateReason.Warning(R.string.materials_email_quote_sent, job, R.string.materials_email_not_recorded),
        )
        for ((result, why) in said) {
            val c = emailController(FakeEmail(result = result))
            advanceUntilIdle()
            c.toggleContact("c1")
            assertNull(c.failed.first())
            c.beginSend(MaterialRequestType.Quote, list, "j1", "2026-12-10")
            assertEquals(MaterialRequestType.Quote, c.email.value.pressed)
            advanceUntilIdle()
            assertEquals(result.toString(), why, c.failed.first())
            c.failedTold()
            assertNull(c.failed.first())
        }
    }

    /** Row 1785: an order's own title over the app, as on its page. */
    @Test fun anOrderThatCouldNotBeRecordedIsSaidUnderOrderPlaced() {
        assertEquals(LateReason.Warning(R.string.materials_email_order_placed, "Station Road", R.string.materials_email_not_recorded), notRecorded(MaterialRequestType.Order, "Station Road"))
        assertEquals(R.string.materials_email_quote_sent, MaterialRequestType.Quote.sentTitle)
    }

    /** An address refused and the send not recorded: the sent page has both, and the app says one after the other. */
    @Test fun aSendWithTwoThingsToSaySaysBoth() = runTest {
        val c = emailController(FakeEmail(result = MaterialSendResult.Sent(1, 2, listOf("bob@w.test"), recorded = false)))
        advanceUntilIdle()
        c.toggleContact("c1")
        c.beginSend(MaterialRequestType.Quote, list, "j1", "2026-12-10")
        advanceUntilIdle()
        assertEquals(SendConfirmation(MaterialRequestType.Quote, itemCount = 2, recipientCount = 1, refused = listOf("bob@w.test"), recorded = false), c.email.value.sent)
        assertEquals(R.string.materials_email_refused_late, (c.failed.first() as LateReason.Own).id)
        c.failedTold()
        assertEquals(R.string.materials_email_not_recorded, (c.failed.first() as LateReason.Warning).note)
        c.failedTold()
        assertNull(c.failed.first())
    }

    /** Press, Back, and only then the answer: said once over the app, and never while the page is open. */
    @Test fun anOrderThatFailsAfterBackIsSaidOnceOverTheApp() = runTest {
        val answer = CompletableDeferred<Unit>()
        val email = object : MaterialEmailSending by FakeEmail() {
            override suspend fun send(session: Session, input: MaterialSendInput): MaterialSendResult {
                answer.await()
                return MaterialSendResult.EmailRefused("bad address")
            }
        }
        val c = MaterialSendListController(engine(), this, sender, email, session).also { it.listReady(list) }
        val model = object : SaysWhatFailed {
            override val failed = c.failed
            override fun failedTold() = c.failedTold()
        }
        val page = Page(Routes.JOB_MATERIAL_SEND_LIST, mapOf("id" to "j1"))
        val pages = OpenPages().apply { now(listOf(page)) }
        val said = mutableListOf<LateReason>()
        pages.sayWhatFailed(model, backgroundScope, page) { said += it }
        advanceUntilIdle()
        runCurrent()
        c.toggleContact("c1")
        c.beginSend(MaterialRequestType.Quote, list, "j1", "2026-12-10")
        advanceUntilIdle()
        runCurrent()
        pages.now(emptyList())
        runCurrent()
        assertTrue(said.isEmpty())
        answer.complete(Unit)
        advanceUntilIdle()
        runCurrent()
        assertEquals(listOf<LateReason>(LateReason.Own(R.string.materials_email_not_sent, list.siteName, "bad address")), said)
        assertNull(c.email.value.error)
    }

    /** The email goes as it was when Quote was pressed and the list closes once it is sent, so nothing is typed or ticked meanwhile. */
    @Test fun nothingIsTypedOrTickedWhileTheEmailIsOnItsWay() = runTest {
        val answer = CompletableDeferred<MaterialSendResult>()
        val email = object : MaterialEmailSending by FakeEmail() {
            override suspend fun send(session: Session, input: MaterialSendInput): MaterialSendResult = answer.await()
        }
        val c = MaterialSendListController(engine(), this, sender, email, session).also { it.listReady(list) }
        advanceUntilIdle()
        c.toggleContact("c1")
        c.beginSend(MaterialRequestType.Quote, list, "j1", "2026-12-10")
        advanceUntilIdle()
        assertTrue(c.email.value.sending)
        val before = Triple(c.email.value, c.selection.value, c.delivery.value)
        fun change(words: String) {
            c.setOneOffName(words)
            c.setOneOffEmail("$words@other.test")
            c.setPlainText(true)
            c.toggleLine("m1")
            c.toggleContact("c2")
            c.setDeliveryTime(9 * 60)
        }
        change("late")
        c.addOneOff()
        advanceUntilIdle()
        assertEquals("not on the list, as it would not be sent", before, Triple(c.email.value, c.selection.value, c.delivery.value))
        answer.complete(MaterialSendResult.EmailRefused("bad address"))
        advanceUntilIdle()
        c.dismissSendError()
        change("after")
        assertEquals("after an email that did not go it can be changed again", listOf("after", "after@other.test"), c.email.value.let { listOf(it.name, it.email) })
        assertEquals(setOf("m2") to setOf("c1", "c2"), c.selection.value.run { lineIds to contactIds })
        assertTrue(c.email.value.plainText)
    }

    /** An order to two wholesalers, stopped once its page was left. */
    @Test fun twoWholesalersAreSaidOverTheAppToo() = runTest {
        val c = emailController(FakeEmail())
        advanceUntilIdle()
        c.toggleLine("m2")
        c.toggleContact("c1")
        c.toggleContact("c3")
        c.beginSend(MaterialRequestType.Order, list, "j1", "2026-12-10")
        advanceUntilIdle()
        assertEquals(LateReason.Words("Orders can only go to one wholesaler at a time.", list.siteName), c.failed.first())
        c.failedTold()
        assertNull(c.email.value.oneWholesaler)
    }

    /** The page was left before "Review materials" could ask: nothing goes, and the app says so. */
    @Test fun aReviewNobodyIsLeftToAnswerSendsNothingAndIsSaid() = runTest {
        val email = FakeEmail()
        val c = emailController(email)
        advanceUntilIdle()
        c.toggleContact("c1")
        c.beginSend(MaterialRequestType.Order, list, "j1", "2026-12-10")
        advanceUntilIdle()
        assertEquals(LateReason.Own(R.string.materials_email_review_left, list.siteName), c.failed.first())
        c.failedTold()
        assertNull(c.email.value.review)
        assertNull(c.failed.first())
        assertTrue(email.sent.isEmpty())
    }

    /** Known issue #817: the send list of the same job and day still said "sent" when it was opened again. */
    @Test fun openedAgainAfterTheEmailWentItIsTheListAgain() = runTest {
        val email = FakeEmail()
        val pages = SessionModels { emailController(email) }
        val args = arrayOf<Pair<String, String?>>("id" to "j1", "kind" to "projects", "day" to "2026-12-10")
        val first = pages.open(Routes.JOB_MATERIAL_SEND_LIST, *args)
        advanceUntilIdle()
        first.toggleContact("c1")
        first.beginSend(MaterialRequestType.Quote, list, "j1", "2026-12-10")
        advanceUntilIdle()
        assertEquals(1, email.sent.size)
        assertTrue(first.email.value.sent != null)
        pages.nav.back()
        val again = pages.open(Routes.JOB_MATERIAL_SEND_LIST, *args)
        advanceUntilIdle()
        assertNull(again.email.value.sent)
    }

    @Test fun nothingIsSentWithNoLineOrNoRecipient() = runTest {
        val email = FakeEmail()
        val c = emailController(email)
        advanceUntilIdle()
        c.beginSend(MaterialRequestType.Quote, list, "j1", "2026-12-10")
        c.toggleContact("c1")
        c.toggleLine("m1")
        c.toggleLine("m2")
        c.beginSend(MaterialRequestType.Quote, list, "j1", "2026-12-10")
        advanceUntilIdle()
        assertTrue(email.sent.isEmpty())
    }

    @Test fun anOrderToTwoWholesalersIsStoppedInTheRulebooksWords() = runTest {
        val email = FakeEmail()
        val c = emailController(email)
        advanceUntilIdle()
        c.toggleLine("m2")
        c.toggleContact("c1")
        c.toggleContact("c3")
        c.beginSend(MaterialRequestType.Order, list, "j1", "2026-12-10")
        advanceUntilIdle()
        // iOS "Multiple wholesalers": `MATERIAL_ORDER_ONE_WHOLESALER_TITLE` and `materialOrderWholesalerCheck`'s message.
        assertEquals(OneWholesalerAlert("Multiple wholesalers", "Orders can only go to one wholesaler at a time."), c.email.value.oneWholesaler)
        assertTrue(email.sent.isEmpty())
        assertFalse(c.email.value.sending)
        c.dismissOneWholesaler()
        assertNull(c.email.value.oneWholesaler)
        // A quote to the same two wholesalers is never refused.
        c.beginSend(MaterialRequestType.Quote, list, "j1", "2026-12-10")
        advanceUntilIdle()
        assertNull(c.email.value.oneWholesaler)
        assertEquals("quote", email.sent.single().requestType)
    }

    @Test fun aTickedWholesalerWithNoIdIsNotGuessed() = runTest {
        // Two wholesalers the reader gave no id: dropping the blanks would pass them as one wholesaler.
        val noIds = list.copy(wholesalers = list.wholesalers.map { JsonObject(it - "id") })
        val email = FakeEmail()
        val c = emailController(email)
        advanceUntilIdle()
        c.toggleLine("m2")
        c.toggleContact("c1")
        c.toggleContact("c3")
        c.beginSend(MaterialRequestType.Order, noIds, "j1", "2026-12-10")
        advanceUntilIdle()
        assertEquals(MaterialSendResult.RulesUnavailable, c.email.value.error)
        assertNull(c.email.value.oneWholesaler)
        assertTrue(email.sent.isEmpty())
        assertFalse(c.email.value.sending)
    }

    @Test fun theSendersChecksComeFirstAsOnTheIPhone() = runTest {
        // iOS `beginSend`: who may send and the recipient check before the wholesaler check and the review.
        val refused = MaterialSendResult.Refused("Every recipient must be a valid email address.")
        val email = FakeEmail(refusal = refused)
        val c = emailController(email)
        advanceUntilIdle()
        c.toggleContact("c1")
        c.toggleContact("c3")
        c.beginSend(MaterialRequestType.Order, list, "j1", "2026-12-10")
        advanceUntilIdle()
        assertEquals(refused, c.email.value.error)
        assertNull(c.email.value.oneWholesaler)
        assertNull(c.email.value.review)
        assertTrue(email.sent.isEmpty())
        assertEquals(1, email.checked.size)
    }

    @Test fun anOrderOfALineAlreadyOrderedOpensTheReview() = runTest {
        val email = FakeEmail()
        val c = emailController(email)
        advanceUntilIdle()
        c.toggleContact("c1")
        c.beginSend(MaterialRequestType.Order, list, "j1", "2026-12-10")
        advanceUntilIdle()
        assertTrue("nothing is sent while the review is open", email.sent.isEmpty())
        val review = c.email.value.review!!
        assertEquals(MaterialRequestType.Order, review.type)
        assertEquals("Some items on this list have already been ordered", review.headline)
        assertEquals("Choose which previously sent items to include in this order.", review.subheadline)
        assertEquals("Review materials", review.copy.title)
        assertEquals(emptyList<ReviewLine>(), review.alreadyQuoted)
        assertEquals(listOf(ReviewLine("m2", "Back box", "10no", "Ordered")), review.alreadyOrdered)
        assertEquals(listOf(ReviewLine("m1", "Pipe", "2no lengths", "Draft")), review.fresh)
        assertEquals(listOf("m2", "m1"), review.chosen)
        assertFalse(c.email.value.sending)

        // The red × leaves the ordered line out; Continue sends the new line only.
        c.toggleReviewLine("m2")
        assertEquals(listOf("m1"), c.email.value.review!!.chosen)
        c.continueReview()
        advanceUntilIdle()
        assertNull(c.email.value.review)
        assertEquals(listOf("m1"), email.sent.single().lines.map { it["id"]!!.jsonPrimitive.content })
        assertEquals(SendConfirmation(MaterialRequestType.Order, itemCount = 2, recipientCount = 2), c.email.value.sent)
    }

    @Test fun theReviewKeepsTheListsOrderAndCancelSendsNothing() = runTest {
        val email = FakeEmail()
        val c = emailController(email)
        advanceUntilIdle()
        c.toggleContact("c1")
        c.beginSend(MaterialRequestType.Order, list, "j1", "2026-12-10")
        advanceUntilIdle()
        c.cancelReview()
        assertNull(c.email.value.review)
        assertTrue(email.sent.isEmpty())

        c.beginSend(MaterialRequestType.Order, list, "j1", "2026-12-10")
        advanceUntilIdle()
        c.continueReview()
        advanceUntilIdle()
        // iOS `proceedSend` sends the chosen lines in the list's order, not the review's.
        assertEquals(listOf("m1", "m2"), email.sent.single().lines.map { it["id"]!!.jsonPrimitive.content })
    }

    @Test fun continueNeedsALineLeftIn() = runTest {
        val email = FakeEmail()
        val c = emailController(email)
        advanceUntilIdle()
        c.toggleLine("m1")
        c.toggleContact("c1")
        c.beginSend(MaterialRequestType.Order, list, "j1", "2026-12-10")
        advanceUntilIdle()
        assertEquals(listOf("m2"), c.email.value.review!!.alreadyOrdered.map { it.id })
        c.toggleReviewLine("m2")
        assertTrue(c.email.value.review!!.chosen.isEmpty())
        c.continueReview()
        advanceUntilIdle()
        assertTrue(email.sent.isEmpty())
        assertTrue("the review stays open", c.email.value.review != null)
        // The + puts it back.
        c.toggleReviewLine("m2")
        assertEquals(listOf("m2"), c.email.value.review!!.chosen)
    }

    @Test fun aQuoteOfAnOrderedLineGoesStraightAway() = runTest {
        // `partitionMaterialsForResend`: a quote asks only when a line was already sent for quote.
        val email = FakeEmail()
        val c = emailController(email)
        advanceUntilIdle()
        c.toggleContact("c1")
        c.beginSend(MaterialRequestType.Quote, list, "j1", "2026-12-10")
        advanceUntilIdle()
        assertNull(c.email.value.review)
        assertEquals(listOf("m1", "m2"), email.sent.single().lines.map { it["id"]!!.jsonPrimitive.content })
    }

    @Test fun noRulebookAnswerForTheChecksSendsNothing() = runTest {
        for (silent in listOf("materialOrderWholesalerCheck", "partitionMaterialsForResend", "resendHeadline", "MATERIAL_RESEND_REVIEW_COPY")) {
            val email = FakeEmail()
            val c = emailController(email, engine = engine(setOf(silent)))
            advanceUntilIdle()
            c.toggleContact("c1")
            c.beginSend(MaterialRequestType.Order, list, "j1", "2026-12-10")
            advanceUntilIdle()
            assertEquals(silent, MaterialSendResult.RulesUnavailable, c.email.value.error)
            assertNull(silent, c.email.value.review)
            assertTrue(silent, email.sent.isEmpty())
            assertFalse(silent, c.email.value.sending)
        }
    }

    // MARK: - The required delivery editor (iOS `MaterialRequiredDeliveryEditor`)

    @Test fun theDeliveryStartsOnTheListsDefaultReadByTheRulebook() = runTest {
        val c = emailController(FakeEmail())
        advanceUntilIdle()
        assertEquals(
            DeliveryUi("2026-12-11T08:00:00.000Z", "2026-12-11", 480, "11 Dec 2026", "08:00", "Friday 11 December at 08:00"),
            c.delivery.value,
        )
        assertTrue(c.delivery.value.ready)
        // A later snapshot of the list does not put the default back over a picked delivery.
        c.setDeliveryDay("2026-12-14")
        advanceUntilIdle()
        c.listReady(list)
        advanceUntilIdle()
        assertEquals("2026-12-14T08:00:00.000Z", c.delivery.value.at)
    }

    @Test fun aPickedDayKeepsTheTimeAndAPickedTimeKeepsTheDay() = runTest {
        val c = emailController(FakeEmail())
        advanceUntilIdle()
        c.setDeliveryDay("2026-12-14")
        advanceUntilIdle()
        assertEquals(
            DeliveryUi("2026-12-14T08:00:00.000Z", "2026-12-14", 480, "14 Dec 2026", "08:00", "Monday 14 December at 08:00"),
            c.delivery.value,
        )
        c.setDeliveryTime(13 * 60 + 45)
        advanceUntilIdle()
        assertEquals(
            DeliveryUi("2026-12-14T13:45:00.000Z", "2026-12-14", 825, "14 Dec 2026", "13:45", "Monday 14 December at 13:45"),
            c.delivery.value,
        )
    }

    @Test fun anOrderCarriesThePickedDelivery() = runTest {
        val email = FakeEmail()
        val c = emailController(email)
        advanceUntilIdle()
        c.setDeliveryDay("2026-12-14")
        advanceUntilIdle()
        c.setDeliveryTime(13 * 60 + 45)
        advanceUntilIdle()
        c.toggleContact("c1")
        c.beginSend(MaterialRequestType.Order, list, "j1", "2026-12-10")
        advanceUntilIdle()
        // m2 is already ordered: through the review, as iOS.
        c.continueReview()
        advanceUntilIdle()
        assertEquals("2026-12-14T13:45:00.000Z", email.sent.single().deliveryAt)
        assertEquals("2026-12-14T13:45:00.000Z", c.deliveryAt(list))
    }

    /** A day picked and Quote pressed at once: the email waits for that day. Without an answer nothing goes, as it would carry the day before. */
    @Test fun aDeliveryPickedJustBeforeThePressGoesWithIt() = runTest {
        val email = FakeEmail()
        val c = emailController(email)
        advanceUntilIdle()
        c.toggleContact("c1")
        c.setDeliveryDay("2026-12-14")
        c.beginSend(MaterialRequestType.Quote, list, "j1", "2026-12-10")
        advanceUntilIdle()
        assertEquals("2026-12-14T08:00:00.000Z", email.sent.single().deliveryAt)

        val unsent = FakeEmail()
        val silent = emailController(unsent, engine = engine(setOf("materialDeliveryInstant")))
        advanceUntilIdle()
        silent.toggleContact("c1")
        silent.setDeliveryDay("2026-12-14")
        silent.beginSend(MaterialRequestType.Quote, list, "j1", "2026-12-10")
        advanceUntilIdle()
        assertEquals(MaterialSendResult.RulesUnavailable, silent.email.value.error)
        assertTrue(unsent.sent.isEmpty() && !silent.email.value.sending)
        // Said on the form by now: pressed again, the delivery it shows goes, as before.
        silent.dismissSendError()
        silent.beginSend(MaterialRequestType.Quote, list, "j1", "2026-12-10")
        advanceUntilIdle()
        assertEquals(list.deliveryAt, unsent.sent.single().deliveryAt)
    }

    @Test fun noRulebookAnswerKeepsTheDeliveryAndSaysSo() = runTest {
        val silent = engine(setOf("materialDeliveryInstant"))
        val c = emailController(FakeEmail(), engine = silent)
        advanceUntilIdle()
        val before = c.delivery.value
        assertTrue(before.ready)
        c.setDeliveryDay("2026-12-14")
        advanceUntilIdle()
        // "Couldn't load the rules — try again"; the delivery is not guessed and stays the last one the rulebook gave.
        assertEquals(before.copy(failed = true), c.delivery.value)
        c.retryDelivery()
        advanceUntilIdle()
        assertEquals(before, c.delivery.value)

        // No reading of the default: the default is still the delivery a send uses, with the failure shown.
        val unread = emailController(FakeEmail(), engine = engine(setOf("formatMaterialDeliveryRequired")))
        advanceUntilIdle()
        assertTrue(unread.delivery.value.failed)
        assertFalse(unread.delivery.value.ready)
        assertEquals(list.deliveryAt, unread.deliveryAt(list))
    }
}
