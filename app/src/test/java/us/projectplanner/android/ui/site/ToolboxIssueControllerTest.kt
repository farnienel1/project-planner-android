package us.projectplanner.android.ui.site

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.HsRamsView
import us.projectplanner.android.data.HsTalkPdf
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.RamsSignatureRequest
import us.projectplanner.android.data.ToolboxAddPeopleRequest
import us.projectplanner.android.data.ToolboxIssueOutcome
import us.projectplanner.android.data.ToolboxIssueRequest
import us.projectplanner.android.data.ToolboxJob
import us.projectplanner.android.data.ToolboxPeople
import us.projectplanner.android.data.ToolboxPlatformTalks
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RamsSignatureCopy
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.ToolboxPeopleSources
import us.projectplanner.android.rulebook.ToolboxPickerTalk
import us.projectplanner.android.rulebook.ToolboxScheduleChoice
import us.projectplanner.android.ui.components.PageState
import java.io.File

/**
 * The state behind "Issue toolbox talk" and "Send to further operatives" (parity A54, iOS `HSIssueTalkSheet`,
 * `HSAddRecipientsSheet`). The rulebook's answers are the contract's own samples (`toolboxTalkPicker`,
 * `toolboxTalkRecipientChoices`, `toolboxScheduleTime`…); the writes are fakes. These tests check what is asked, what is
 * handed over and when the page closes; the writes are core/data `ToolboxIssuerTest`'s.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ToolboxIssueControllerTest {
    private fun sample(function: String, name: String): JsonElement = contract.first {
        it["function"]!!.jsonPrimitive.content == function && it["name"]!!.jsonPrimitive.content.startsWith(name)
    }["expected"]!!

    private inner class Canned(var silent: Set<String> = emptySet()) : RulebookEngine {
        val asked = mutableListOf<Pair<String, JsonObject>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
            val input = args.firstOrNull() as? JsonObject ?: JsonObject(emptyMap())
            asked += function to input
            fun word(key: String) = (input[key] as? JsonPrimitive)?.contentOrNull
            return RuleAnswer.Value(when (function) {
                "TOOLBOX_ISSUE_COPY" -> COPY
                "TOOLBOX_LIVE_CHIP" -> JsonPrimitive("Live")
                "toolboxTalkPicker" -> sample(function, "every talk")
                "toolboxTalkById" -> when (word("talkId")) {
                    "TBT-GEN-001" -> sample(function, "tbt-gen-001")
                    "up-1" -> sample(function, "up-1")
                    else -> JsonNull
                }
                "toolboxTalksForJob" -> Json.parseToJsonElement(JOB_TALKS)
                "toolboxTalkTradeText" -> JsonPrimitive((input["trades"] as? JsonArray)?.joinToString { it.jsonPrimitive.content }?.ifEmpty { null } ?: "General")
                "toolboxTalkDetailText" -> JsonPrimitive("TBT-GEN-001 · library · General")
                "storedFileTarget" -> JsonObject(mapOf("kind" to JsonPrimitive("url"), "url" to args[0]))
                "toolboxTalkRecipientChoices" -> sample(function, if (word("trade") == "Live") "only the people booked" else if (input["alreadySentUserIds"] != JsonArray(emptyList())) "sending to more people" else "everyone")
                "RAMS_SIGNATURE_COPY" -> Json.parseToJsonElement("""{"button":"Send for signatures","heading":"Send RAMS for signatures","intro":"Choose everyone."}""")
                "ramsSignatureRequest" -> args[0].jsonArray.firstOrNull { it.jsonObject["ramsDocumentId"] == args[1] } ?: JsonNull
                "ramsRecipientChoices" -> sample(function, if (word("trade") == "Live") "the people booked" else "everybody who can sign")
                "toolboxRecipientsSelectedText" -> JsonPrimitive(args[0].jsonPrimitive.int.let { if (it == 0) "Select at least one recipient." else "$it selected" })
                "toolboxScheduleDefaults" -> Json.parseToJsonElement("""{"dayKey":"2026-12-25","time":"08:00"}""")
                "toolboxScheduleTime" -> sample(function, if (word("time") == "08:00") "a coming day" else "a time that has passed")
                "toolboxTalkNotNotifiedText" -> JsonPrimitive("${args[0]} not told, ${args[1].jsonObject["scheduled"]}")
                "taskDateText", "dayKeyText" -> JsonPrimitive("25 Dec 2026")
                else -> return RuleAnswer.NoAnswer("not canned: $function")
            })
        }
    }

    private val issued = mutableListOf<ToolboxIssueRequest>()
    private val added = mutableListOf<ToolboxAddPeopleRequest>()
    private val signed = mutableListOf<RamsSignatureRequest>()
    private var answer: suspend () -> ToolboxIssueOutcome = { ToolboxIssueOutcome.Saved("ID-1") }
    private val roster = listOf(JsonObject(mapOf("id" to JsonPrimitive("U-1"))))
    private val empty = JsonArray(emptyList())
    private val stored = JsonArray(listOf(JsonObject(mapOf("id" to JsonPrimitive("up-1")))))
    private val people = MutableStateFlow<ToolboxPeople>(ToolboxPeople.Ready(ToolboxPeopleSources(empty, empty, empty, empty, empty), roster, offline = false))
    private val ladders = ToolboxPickerTalk("TBT-GEN-001", "TBT-GEN-001", "Ladders", "")
    private val sentTalk = HsIssueView("I1", "Ladders", "T1", null, false, null, null, null, null, "awaiting", 1, recipientUserIds = listOf("U-1"))

    private fun TestScope.controller(engine: Canned = Canned()): ToolboxIssueController {
        var next = 0
        val controller = ToolboxIssueController(
            engine, "Europe/London", backgroundScope,
            job = flowOf(ToolboxIssueController.JobTalks(ToolboxJob("p1", false, "Station Road"), stored)),
            platformTalks = flowOf(ToolboxPlatformTalks.Ready(empty, failed = true)),
            people = people,
            issue = { issued += it; answer() }, addPeople = { added += it; answer() }, askToSign = { signed += it; answer() },
            nowMs = { 1_798_104_600_000 }, newId = { "ID-${++next}" },
        )
        backgroundScope.launch { controller.page.collect { } }
        return controller
    }

    private fun ToolboxIssueController.ready() = (page.value as PageState.Ready).value

    // MARK: The Library tab

    /** iOS `managerLibrary`: the same talks as the issue form's, with the tab's own search and chip. */
    /** Known issue #1410: "nobody to send it to" was said of a people list this phone never read. */
    @Test fun peopleThatWereNotReadAreToldToThePage() = runTest(UnconfinedTestDispatcher()) {
        people.value = (people.value as ToolboxPeople.Ready).copy(unread = NotRead.WAITING)
        val c = controller()
        c.openIssue()
        backgroundScope.launch { c.page.collect { } }
        assertEquals(NotRead.WAITING, (c.page.value as PageState.Ready).value.peopleUnread)
    }

    @Test fun theLibraryTabHasItsOwnSearchAndChip() = runTest(UnconfinedTestDispatcher()) {
        val engine = Canned()
        val c = controller(engine)
        backgroundScope.launch { c.libraryPage.collect { } }
        val list = (c.libraryPage.value as PageState.Ready).value
        assertEquals("5 talks", list.picker.countText)
        assertTrue(list.incomplete)
        c.editBrowse { it.copy(search = "hot", trade = "General") }
        val asked = engine.asked.last { it.first == "toolboxTalkPicker" }.second
        assertEquals(listOf(stored, empty, JsonPrimitive("hot"), JsonPrimitive("General")), listOf("storedTalks", "platformTalks", "search", "trade").map { asked[it] })
        assertNull("no issue form is open", c.form.value)
        c.openIssue()
        assertEquals(listOf("", null), listOf(c.form.value?.talkSearch, c.form.value?.talkTrade))
    }

    /** iOS `HSLibraryRow`: the purpose, trade and status of the job's talks, read once and not for every letter typed. */
    @Test fun theLibraryRowsSayWhatEachTalkIsFor() = runTest(UnconfinedTestDispatcher()) {
        val engine = Canned()
        val c = controller(engine)
        backgroundScope.launch { c.libraryPage.collect { } }
        fun facts() = (c.libraryPage.value as PageState.Ready).value.facts
        val expected = mapOf(
            "TBT-GEN-001" to ToolboxTalkRowFacts("Why: Ladders", "General", approved = true, uploaded = false),
            "TBT-GEN-002" to ToolboxTalkRowFacts("", "General", approved = true, uploaded = false),
            "up-1" to ToolboxTalkRowFacts("Our own", "Roofing", approved = false, uploaded = true),
        )
        assertEquals(expected, facts())
        val talks = engine.asked.single { it.first == "toolboxTalksForJob" }.second
        assertEquals(listOf(stored, empty), listOf("storedTalks", "platformTalks").map { talks[it] })
        assertEquals("a trade line shared by two talks is asked for once", 2, engine.asked.count { it.first == "toolboxTalkTradeText" })
        c.editBrowse { it.copy(search = "hot") }
        assertEquals(expected, facts())
        assertEquals(1, engine.asked.count { it.first == "toolboxTalksForJob" })
    }

    @Test fun aTalkOpensItsOwnPageAndIsIssuedFromIt() = runTest(UnconfinedTestDispatcher()) {
        val c = controller()
        backgroundScope.launch { c.talkPage.collect { } }
        assertNull(c.talkPage.value)
        c.editBrowse { it.copy(openTalkId = "TBT-GEN-001") }
        val talk = (c.talkPage.value as PageState.Ready).value
        assertEquals(ToolboxTalkPage(ladders.copy(detailText = "TBT-GEN-001 · library · General"), "General", "Why: Ladders", listOf("One", "Two"), uploaded = false, fileUrl = null, pdf = talk.pdf), talk)
        assertEquals("its PDF is laid out from the talk itself", listOf("TBT-GEN-001", "Ladders"), listOf("id", "title").map { talk.pdf.talk.getValue(it).jsonPrimitive.content })
        c.editBrowse { it.copy(openTalkId = null) }
        assertNull(c.talkPage.value)
        c.openIssue(talk.talk)
        assertEquals(talk.talk, c.form.value?.talk)
        c.edit { it.copy(chosen = listOf("U-1")) }
        c.send { }
        assertEquals("Ladders", issued.single().talk?.get("title")?.jsonPrimitive?.content)
    }

    @Test fun anUploadedTalkOpensItsFileAndATalkThatIsGoneHasNoPage() = runTest(UnconfinedTestDispatcher()) {
        val c = controller()
        backgroundScope.launch { c.talkPage.collect { } }
        c.editBrowse { it.copy(openTalkId = "up-1") }
        val talk = (c.talkPage.value as PageState.Ready).value
        assertTrue(talk.uploaded)
        assertEquals("https://files.test/o/organizations%2FORG%2FHot%20works.pdf?alt=media", talk.fileUrl)
        c.editBrowse { it.copy(openTalkId = "gone") }
        assertNull(c.talkPage.value)
    }

    @Test fun theLibraryTabWithoutTheRulesSaysSo() = runTest(UnconfinedTestDispatcher()) {
        for (function in listOf("toolboxTalkPicker", "toolboxTalksForJob", "toolboxTalkById", "toolboxTalkTradeText", "toolboxTalkDetailText", "storedFileTarget")) {
            val c = controller(Canned(silent = setOf(function)))
            backgroundScope.launch { c.libraryPage.collect { } }
            backgroundScope.launch { c.talkPage.collect { } }
            c.editBrowse { it.copy(openTalkId = "up-1") }
            assertEquals(function, PageState.RulesUnavailable, if (function in setOf("toolboxTalkPicker", "toolboxTalksForJob")) c.libraryPage.value else c.talkPage.value)
        }
    }

    @Test fun theFormShowsTheRulebooksListsAndSendsWhatWasPicked() = runTest(UnconfinedTestDispatcher()) {
        val engine = Canned()
        val c = controller(engine)
        assertEquals(PageState.Loading, c.page.value)
        c.openIssue()
        val page = c.ready()
        assertEquals("Issue toolbox talk", page.copy.issueTitle)
        assertEquals("5 talks", page.library?.countText)
        assertTrue(page.libraryIncomplete)
        assertEquals("Select at least one recipient.", page.selectedText)
        assertEquals("Goes live Friday 25 Dec 2026 at 08:00", page.schedule.time.goesLiveText)
        assertEquals(stored, engine.asked.last { it.first == "toolboxTalkPicker" }.second["storedTalks"])

        c.edit { it.copy(talk = ladders) }
        c.togglePerson("U-2")
        c.togglePerson("U-1")
        assertEquals("2 selected", c.ready().selectedText)
        // Another chip shows fewer people; those already chosen stay chosen, by name.
        c.edit { it.copy(peopleTrade = "Live") }
        assertEquals(listOf("Bo Test", "Ann Test"), c.ready().chosen.map { it.name })
        assertEquals("only the people booked on the job", 1, c.ready().people.groups.count { it.trade == "Glazier" })

        var opened: String? = "untouched"
        c.send { opened = it }
        val request = issued.single()
        assertEquals("ID-1", request.issueId)
        assertEquals("Ladders", request.talk?.get("title")?.jsonPrimitive?.content)
        assertEquals(listOf("U-2", "U-1"), request.recipientUserIds)
        // "Sign as issuer" is ticked when the page opens, as on web.
        assertEquals(true, request.includeIssuer)
        assertEquals(false, request.scheduled)
        assertNull(request.publishAtMs)
        assertEquals(roster, request.roster)
        assertEquals(ToolboxJob("p1", false, "Station Road"), request.job)
        assertNull(c.form.value)
        assertNull(c.outcome.value?.outcome)
        assertNull(opened)
    }

    @Test fun aScheduledTalkSendsTheRulebooksMoment() = runTest(UnconfinedTestDispatcher()) {
        val c = controller()
        c.openIssue()
        c.edit { it.copy(talk = ladders, chosen = listOf("U-1"), scheduled = true) }
        c.send { }
        assertEquals(1_798_185_600_000, issued.single().publishAtMs)
        c.openIssue()
        c.edit { it.copy(talk = ladders, chosen = listOf("U-1"), scheduled = true, time = ToolboxScheduleChoice("2026-12-24", "06:00")) }
        assertEquals("Issue now (time is in the past)", c.ready().schedule.time.buttonText)
        c.send { }
        assertEquals(1_798_104_600_000, issued.last().publishAtMs)
        assertTrue(issued.last().scheduled)
    }

    /** One id per opened form: a press that failed and its retry are the same talk; the next form is another. */
    @Test fun theIssueIdBelongsToTheFormNotThePress() = runTest(UnconfinedTestDispatcher()) {
        val c = controller()
        c.openIssue()
        c.edit { it.copy(talk = ladders, chosen = listOf("U-1")) }
        answer = { ToolboxIssueOutcome.Failed("No connection.") }
        c.send { }
        assertEquals(ToolboxIssueOutcome.Failed("No connection."), c.outcome.value?.outcome)
        assertEquals(listOf("U-1"), c.form.value?.chosen)
        c.dismissOutcome()
        c.togglePerson("U-2")
        answer = { ToolboxIssueOutcome.Saved("ID-1", notTold = 1) }
        c.send { }
        assertEquals(listOf("ID-1", "ID-1"), issued.map { it.issueId })
        // The talk is saved, and the page still says somebody could not be told.
        assertEquals(ToolboxIssueOutcome.Saved("ID-1", notTold = 1), c.outcome.value?.outcome)
        assertNull(c.form.value)
        c.openIssue()
        assertEquals("ID-2", c.form.value?.issueId)
        assertEquals(emptyList<String>(), c.form.value?.chosen)
    }

    /** An earlier press had reached the server: the page closes, says so, and the stored talk's own page opens. */
    @Test fun aTalkAlreadySentOpensItsOwnPage() = runTest(UnconfinedTestDispatcher()) {
        val c = controller()
        c.openIssue()
        c.edit { it.copy(talk = ladders, chosen = listOf("U-1")) }
        answer = { ToolboxIssueOutcome.AlreadySent("ID-1", addedNow = false) }
        var opened: String? = null
        c.send { opened = it }
        assertEquals("ID-1", opened)
        assertNull(c.form.value)
        assertEquals(ToolboxIssueOutcome.AlreadySent("ID-1", addedNow = false), c.outcome.value?.outcome)
    }

    /** The earlier press had sent another talk: this one stays picked, under an id of its own, so the next press sends it. */
    @Test fun aTalkPickedAfterAnotherWentOutIsSentByTheNextPress() = runTest(UnconfinedTestDispatcher()) {
        val c = controller()
        c.openIssue()
        c.edit { it.copy(talk = ladders, chosen = listOf("U-1")) }
        answer = { ToolboxIssueOutcome.Unconfirmed }
        c.send { }
        assertEquals(ToolboxIssueOutcome.Unconfirmed, c.outcome.value?.outcome)
        assertEquals("ID-1", c.form.value?.issueId)
        answer = { ToolboxIssueOutcome.AlreadySent("ID-1", addedNow = false, sameTalk = false) }
        var opened: String? = "untouched"
        c.send { opened = it }
        assertEquals("nothing opens over the page", "untouched", opened)
        assertEquals(ToolboxIssueOutcome.AlreadySent("ID-1", addedNow = false, sameTalk = false), c.outcome.value?.outcome)
        assertEquals(ladders, c.form.value?.talk)
        answer = { ToolboxIssueOutcome.Saved("ID-2") }
        c.send { opened = it }
        assertEquals(listOf("ID-1", "ID-1", "ID-2"), issued.map { it.issueId })
        assertNull(c.form.value)
        assertNull(opened)
    }

    @Test fun aSecondPressWhileSendingDoesNothingAndNothingChanges() = runTest(UnconfinedTestDispatcher()) {
        val c = controller()
        c.openIssue()
        c.edit { it.copy(talk = ladders, chosen = listOf("U-1")) }
        val server = CompletableDeferred<ToolboxIssueOutcome>()
        answer = { server.await() }
        c.send { }
        assertTrue(c.sending.value)
        c.send { }
        c.togglePerson("U-2")
        c.close()
        assertEquals(1, issued.size)
        assertEquals(listOf("U-1"), c.form.value?.chosen)
        server.complete(ToolboxIssueOutcome.Saved("ID-1"))
        assertEquals(false, c.sending.value)
        assertNull(c.form.value)
    }

    @Test fun morePeopleLeavesOutThoseWhoHaveIt() = runTest(UnconfinedTestDispatcher()) {
        val engine = Canned()
        val c = controller(engine)
        c.openAdd(sentTalk)
        assertNull(c.ready().library)
        assertEquals(JsonArray(listOf(JsonPrimitive("U-1"))), engine.asked.last { it.first == "toolboxTalkRecipientChoices" }.second["alreadySentUserIds"])
        c.togglePerson("U-2")
        answer = { ToolboxIssueOutcome.NobodyNew }
        c.send { }
        assertEquals(listOf("U-2"), added.single().userIds)
        assertEquals("I1", added.single().issueId)
        assertEquals("Ladders", added.single().talkTitle)
        assertTrue(issued.isEmpty())
        // Nothing was sent: the page stays, and says so.
        assertEquals(ToolboxIssueOutcome.NobodyNew, c.outcome.value?.outcome)
        assertEquals("I1", c.form.value?.issueId)
        c.close()
        assertNull(c.form.value)
        // A new talk opened next never shows the add page's people list.
        c.openIssue()
        assertEquals("5 talks", c.ready().library?.countText)
    }

    // MARK: A RAMS to be signed (P710)

    private val roofRams = HsRamsView("R1", "Roof RAMS", "Roofing", "2", "Active", null, null, null, null, active = true)
    private val sentRams = HsIssueView("I2", "Roof RAMS", "R1", "Roofing", true, null, null, null, null, "awaiting", 1, recipientUserIds = listOf("old-bob"))
    private val ramsCopy = RamsSignatureCopy("Send for signatures", "Send RAMS for signatures", "Choose everyone.")

    /** The people on the RAMS's request are left out; the chips and "Live" are the rulebook's; one id for every press. */
    @Test fun aRamsIsSentToWhoeverMustSignIt() = runTest(UnconfinedTestDispatcher()) {
        val engine = Canned()
        val c = controller(engine)
        backgroundScope.launch { c.ramsCopy.collect { } }
        assertEquals(ramsCopy, c.ramsCopy.value)
        c.openSign(roofRams, listOf(sentTalk, sentRams), ramsCopy)
        assertNull("a RAMS picks no talk", c.ready().library)
        assertEquals(listOf("All", "Live", "General"), c.ready().people.trades)
        fun asked() = engine.asked.last { it.first == "ramsRecipientChoices" }.second
        assertEquals(JsonArray(listOf(JsonPrimitive("old-bob"))), asked()["alreadySentUserIds"])
        c.edit { it.copy(peopleTrade = "Live") }
        assertEquals(JsonPrimitive("Live"), asked()["trade"])
        assertTrue(engine.asked.none { it.first == "toolboxTalkRecipientChoices" })
        c.togglePerson("u-ann")
        answer = { ToolboxIssueOutcome.Failed("") }
        c.send { }
        assertEquals("the page says it was a RAMS", true, c.outcome.value?.rams)
        answer = { ToolboxIssueOutcome.Saved("I2") }
        var opened: String? = "nothing"
        c.send { opened = it }
        assertEquals(listOf("ID-1", "ID-1"), signed.map { it.issueId })
        assertEquals(RamsSignatureRequest(ToolboxJob("p1", false, "Station Road"), "ID-1", "R1", listOf("u-ann"), roster), signed.last())
        assertNull(opened)
        assertNull(c.form.value)
        assertTrue(issued.isEmpty() && added.isEmpty())
        // Another RAMS, never sent: nobody is left out, and it has an id of its own.
        c.openSign(roofRams.copy(id = "R2"), listOf(sentTalk, sentRams), ramsCopy)
        assertEquals(JsonArray(emptyList()), asked()["alreadySentUserIds"])
        assertEquals("ID-2", c.form.value?.issueId)
    }

    /** The rulebook's "could not be notified" is about "the talk", so it is not said of a RAMS. */
    @Test fun aRamsNeverSaysTheTalkIsSaved() = runTest(UnconfinedTestDispatcher()) {
        val c = controller(Canned())
        c.openSign(roofRams, listOf(sentTalk, sentRams), ramsCopy)
        c.togglePerson("u-ann")
        answer = { ToolboxIssueOutcome.Saved("I2", notTold = 1) }
        c.send { }
        assertEquals(1, signed.size)
        assertNull(c.form.value)
        assertNull(c.outcome.value)
        // More people for one already sent, from Sign-off tracking.
        c.openAdd(sentRams)
        c.togglePerson("u-ann")
        c.send { }
        assertEquals("I2", added.single().issueId)
        assertNull(c.form.value)
        assertNull(c.outcome.value)
        // One that failed is a RAMS that was not sent, never "the talk".
        c.openAdd(sentRams)
        c.togglePerson("u-ann")
        answer = { ToolboxIssueOutcome.Failed("") }
        c.send { }
        assertEquals(true, c.outcome.value?.rams)
    }

    @Test fun withoutTheRulesARamsIsNotSent() = runTest(UnconfinedTestDispatcher()) {
        for (function in listOf("ramsSignatureRequest", "ramsRecipientChoices")) {
            val c = controller(Canned(silent = setOf(function)))
            c.openSign(roofRams, listOf(sentRams), ramsCopy)
            assertEquals(function, PageState.RulesUnavailable, c.page.value)
            c.send { }
        }
        assertTrue(signed.isEmpty())
    }

    /** What a press came to is said in the rulebook's own sentences (1.166.0), loaded before the press is sent. */
    @Test fun everyOutcomeIsWordedByTheRulebook() = runTest(UnconfinedTestDispatcher()) {
        fun said(outcome: ToolboxIssueOutcome): List<String> {
            val engine = Canned()
            val c = controller(engine)
            c.openIssue()
            c.edit { it.copy(talk = ladders, chosen = listOf("U-1", "U-2")) }
            // The rules stop answering once the press has gone out: what it came to is said all the same.
            answer = { outcome.also { engine.silent = setOf("TOOLBOX_ISSUE_COPY", "toolboxTalkNotNotifiedText") } }
            c.send { }
            return c.outcome.value!!.words
        }
        fun already(added: Boolean = false, same: Boolean = true, scheduled: Boolean = false, notTold: Int = 0) =
            ToolboxIssueOutcome.AlreadySent("ID-1", addedNow = added, sameTalk = same, scheduled = scheduled, notTold = notTold)
        assertEquals(listOf("ALREADY SENT"), said(already()))
        assertEquals(listOf("ALREADY SENT, ADDED"), said(already(added = true)))
        assertEquals(listOf("ALREADY SCHEDULED"), said(already(scheduled = true)))
        assertEquals(listOf("ALREADY SCHEDULED, ADDED", "2 not told, true"), said(already(added = true, scheduled = true, notTold = 2)))
        assertEquals(listOf("OTHER TALK"), said(already(same = false, scheduled = true)))
        assertEquals(listOf("NOBODY NEW"), said(ToolboxIssueOutcome.NobodyNew))
        assertEquals(listOf("NOT CONFIRMED"), said(ToolboxIssueOutcome.Unconfirmed))
        assertEquals(listOf("1 not told, false"), said(ToolboxIssueOutcome.Saved("ID-1", notTold = 1)))
        assertEquals(emptyList<String>(), said(ToolboxIssueOutcome.Refused("Choose a toolbox talk.")))
        // More people than this press picked, and no answer any more: what is known is still said.
        assertEquals(listOf("ALREADY SENT"), said(already(notTold = 9)))
    }

    /** Without the sentences nothing is sent: the form stays, so nobody is asked to try again on a talk that went out. */
    @Test fun withoutTheSentencesNothingIsSent() = runTest(UnconfinedTestDispatcher()) {
        for (function in listOf("TOOLBOX_ISSUE_COPY", "toolboxTalkNotNotifiedText")) {
            val engine = Canned()
            val c = controller(engine)
            c.openIssue()
            c.edit { it.copy(talk = ladders, chosen = listOf("U-1")) }
            engine.silent = setOf(function)
            c.send { }
            assertEquals(function, ToolboxIssueOutcome.RulesUnavailable, c.outcome.value?.outcome)
            assertEquals(function, listOf("U-1"), c.form.value?.chosen)
            assertEquals(false, c.sending.value)
        }
        assertTrue(issued.isEmpty())
    }

    @Test fun withoutTheRulesThereIsNoPageAndNoSend() = runTest(UnconfinedTestDispatcher()) {
        for (function in listOf("toolboxTalkPicker", "toolboxTalkRecipientChoices", "toolboxScheduleTime", "TOOLBOX_ISSUE_COPY", "toolboxRecipientsSelectedText")) {
            val c = controller(Canned(silent = setOf(function)))
            c.openIssue()
            assertEquals(function, PageState.RulesUnavailable, c.page.value)
            c.send { }
        }
        assertTrue(issued.isEmpty())
    }

    @Test fun aTalkTheRulesCannotFindIsLeftForThemToRefuse() = runTest(UnconfinedTestDispatcher()) {
        val c = controller()
        c.openIssue()
        c.edit { it.copy(talk = ladders.copy(id = "gone"), chosen = listOf("U-1")) }
        answer = { ToolboxIssueOutcome.Refused("Choose a toolbox talk.") }
        c.send { }
        assertNull(issued.single().talk)
        assertEquals(ToolboxIssueOutcome.Refused("Choose a toolbox talk."), c.outcome.value?.outcome)
    }

    @Test fun thePageWaitsForThePeople() = runTest(UnconfinedTestDispatcher()) {
        people.value = ToolboxPeople.Loading
        val c = controller()
        c.openIssue()
        assertEquals(PageState.Loading, c.page.value)
        people.value = ToolboxPeople.RulesUnavailable
        assertEquals(PageState.RulesUnavailable, c.page.value)
    }

    private companion object {
        val contract: List<JsonObject> by lazy {
            Json.parseToJsonElement(File("../core/rulebook/src/androidTest/assets/CrossPlatformContract.json").readText())
                .jsonObject["ruleCalls"]!!.jsonArray.map { it.jsonObject }
        }

        /** `toolboxTalksForJob`'s rows, down to the fields a Library row reads. */
        const val JOB_TALKS = """[{"id":"TBT-GEN-001","purpose":"Why: Ladders","status":"approved","source":"library","isGeneral":true,"trades":[]},
            {"id":"TBT-GEN-002","status":"approved","source":"library","isGeneral":true,"trades":[]},
            {"id":"up-1","purpose":"Our own","status":"draft","source":"uploaded","isGeneral":false,"trades":["Roofing"]}]"""

        /** `TOOLBOX_ISSUE_COPY` as packed, its sentences shortened (core/rulebook ToolboxIssueRulesTest reads the real one). */
        val COPY: JsonElement = Json.parseToJsonElement(
            """{"issueTitle":"Issue toolbox talk","scheduleTitle":"Schedule toolbox talk","issueNow":"Issue now","scheduleTalk":"Schedule talk",
            "addTitle":"Send to further operatives","addHeading":"People who have not received this talk yet","addRecipients":"Add recipients",
            "signAsIssuer":"Sign as issuer","searchPeople":"Search people or trade","selectAll":"Select all","clearGroup":"Clear",
            "alreadySent":"ALREADY SENT","alreadySentAdded":"ALREADY SENT, ADDED","alreadyScheduled":"ALREADY SCHEDULED","alreadyScheduledAdded":"ALREADY SCHEDULED, ADDED",
            "nobodyNew":"NOBODY NEW","otherTalkSent":"OTHER TALK","notConfirmed":"NOT CONFIRMED"}""",
        )
    }
}
