package us.projectplanner.android.ui.materials

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.MaterialSendList
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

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
        lines = listJson["lines"]!!.jsonArray.map { it.jsonObject },
        wholesalers = listJson["wholesalers"]!!.jsonArray.map { it.jsonObject },
        countryCode = listJson["countryCode"]!!.jsonPrimitive.content,
        deliveryAt = listJson["deliveryAt"]!!.jsonPrimitive.content,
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

    private fun engine(silent: Set<String> = emptySet()) = Canned(canned["calls"]!!.jsonArray.map { it.jsonObject }, silent)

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

    @Test fun linesTheServerAddsAreTickedUntilATickIsChanged() = runTest {
        val c = MaterialSendListController(engine(), this, sender)
        c.listReady(list.copy(lines = list.lines.take(1)))
        assertEquals(setOf("m1"), c.selection.value.lineIds)
        c.listReady(list)
        assertEquals(setOf("m1", "m2"), c.selection.value.lineIds)
        c.toggleLine("m2")
        c.listReady(list)
        assertEquals(setOf("m1"), c.selection.value.lineIds)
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
}
