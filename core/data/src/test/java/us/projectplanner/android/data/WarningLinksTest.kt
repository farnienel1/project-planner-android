package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.Maybe
import us.projectplanner.android.rulebook.StoredDocument

/**
 * What a Warnings card may open or delete ([WarningLinkRules]): only what the rulebook allowed, for the person the row
 * names. The stand-in answers for `canScheduleOperatives`, `schedulablePeople`, `editUserAccess` and
 * `normalizeDocumentId`; the real engine is checked on the emulator (`PeopleFormRulesTest`, `BookingWizardRulesTest`).
 */
class WarningLinksTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun card(key: String, kind: String, book: String? = null, ids: List<String> = emptyList()) =
        NoticeCard(key, kind, "2026-12-15", "title", "high", emptyList(), emptyList(), emptyList(), null, listOf(key), null, bookLabel = book, personIds = ids)

    private val unbooked = card("day", NoticeRow.UNBOOKED, book = "Book labour for this day", ids = listOf("u-ada", "u-bob"))
    private val leaveOfSam = card("leave-sam", NoticeRow.LEAVE, ids = listOf("U-SAM", "op-sam"))
    private val leaveOfMine = card("leave-me", NoticeRow.LEAVE, ids = listOf("OLD-ME"))
    private val expired = card("qual", NoticeRow.QUALIFICATION, ids = listOf("op1"))
    private val clash = ClashCard("k", "manager", "2026-12-08", "Mia Manager", listOf(
        ClashBooking("m1", null, "Office", "07:30–12:00", "4.5h clashing", BookingCollection.MANAGER_SCHEDULE), ClashBooking("b10", "C1", "One", "All day", "4.5h clashing"),
    ))
    private val job = json("""{"id":"job-1"}""")

    private fun state(vararg cards: NoticeCard) = WarningsState.Ready(
        listOf(clash), emptyList(), null, fromCache = false, failedSources = 0,
        cards = NoticeCards(cards.associateBy { it.key }),
        context = WarningsContext(
            viewer = json("""{"uid":"me"}"""), viewerIds = listOf("me", "old-me"), organization = json("""{"creatorUserId":"boss"}"""),
            managers = emptyList(), users = emptyList(), operatives = emptyList(),
            storedOperatives = listOf(StoredDocument("op1", json("""{"email":"kay@site.test"}"""))),
            bookings = mapOf((BookingCollection.MANAGER_SCHEDULE to "m1") to json("{}"), (BookingCollection.LABOUR to "b10") to json("""{"operativeId":"mia"}""")),
            bookingJobs = mapOf((BookingCollection.LABOUR to "b10") to job),
        ),
    )

    private fun answers(canEdit: Boolean = true): Map<String, (JsonArray) -> JsonElement> = mapOf(
        "canScheduleOperatives" to { a -> JsonPrimitive(a[0].jsonObject["may"] != null) },
        "normalizeDocumentId" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.lowercase()) },
        "schedulablePeople" to { a ->
            assertEquals("op1", (a[0].jsonObject.getValue("operatives") as JsonArray).single().jsonObject.getValue("id").jsonPrimitive.content)
            Json.parseToJsonElement("""[{"id":"u-kay","userId":"u-kay","kind":"operative","name":"Kay Lee","email":"kay@site.test","badge":"Operative","ghostBadge":null,"trade":"","bookingIds":["op1","u-kay"],"hasBookingOnJob":false}]""")
        },
        "editUserAccess" to { a ->
            assertEquals("me", a[0].jsonObject.getValue("id").jsonPrimitive.content)
            assertEquals("u-kay", a[1].jsonObject.getValue("id").jsonPrimitive.content)
            assertEquals("boss", a[2].jsonObject.getValue("creatorUserId").jsonPrimitive.content)
            json("""{"canEdit":$canEdit,"targetIsSuperAdmin":false,"sections":{"lineManagers":true,"allowance":true,"sensitive":true,"permissions":true,"changeUserType":true,"activeAction":true,"adminMembershipWrite":true,"trade":true}}""")
        },
    )

    private val users = listOf(StoredDocument("u-kay", json("""{"email":"kay@site.test"}""")))
    private suspend fun links(state: WarningsState.Ready, answers: Map<String, (JsonArray) -> JsonElement> = answers(), viewer: String = """{"may":true}""", remove: String? = "none") =
        WarningLinkRules(CannedEngine(answers), removeAction = { _, _ -> remove }).links(state, users, json(viewer), "me", "o1")

    @Test fun bookingIsOfferedOnlyToWhoeverMaySchedule() = runTest {
        assertEquals(true, links(state(unbooked)).canBook)
        assertEquals(false, links(state(unbooked), viewer = "{}").canBook)
        assertEquals("no answer offers nothing", false, links(state(unbooked), answers() - "canScheduleOperatives").canBook)
        assertEquals("no card to book from", false, links(state(expired)).canBook)
    }

    /** iOS `openAnnualLeave`: my own leave when the row names me under any id, whatever its case; else that person's. */
    @Test fun annualLeaveOpensMineOrThatPersons() = runTest {
        val found = links(state(leaveOfSam, leaveOfMine)).leave
        assertEquals(LeavePageTarget("U-SAM"), found["leave-sam"])
        assertEquals(LeavePageTarget(null), found["leave-me"])
        assertEquals(emptyMap<String, LeavePageTarget>(), links(state(leaveOfSam), answers() - "normalizeDocumentId").leave)
    }

    @Test fun aCertificateOpensItsPersonsAccountOnlyWhenTheViewerMayEditIt() = runTest {
        assertEquals(mapOf("qual" to "u-kay"), links(state(expired)).operatives)
        assertEquals(emptyMap<String, String>(), links(state(expired), answers(canEdit = false)).operatives)
        // The person has no account document: nothing to open (iOS `isStoredUserDocument`).
        val none = WarningLinkRules(CannedEngine(answers()), removeAction = { _, _ -> null }).links(state(expired), emptyList(), json("{}"), "me", "o1")
        assertEquals(emptyMap<String, String>(), none.operatives)
    }

    /** 1.201.1 (P968): it opens for a manager with Operatives whose own company is another one too, for whom the page has only the name used here and the qualifications. */
    @Test fun aCertificateOpensForWhoeverMayChangeTheQualifications() = runTest {
        val asked = mutableListOf<JsonArray>()
        fun visiting(opens: Boolean) = answers(canEdit = false) + mapOf<String, (JsonArray) -> JsonElement>(
            "visitingOperativesManagerAccess" to { a -> asked += a; json("""{"visiting":true,"editsName":$opens,"editsQualifications":$opens}""") },
        )
        assertEquals(mapOf("qual" to "u-kay"), links(state(expired), visiting(true)).operatives)
        assertEquals(json("""{"organizationId":"o1","creatorUserId":"boss"}"""), asked.single()[2])
        assertEquals(emptyMap<String, String>(), links(state(expired), visiting(false)).operatives)
        assertEquals("no answer offers nothing", emptyMap<String, String>(), links(state(expired), answers(canEdit = false)).operatives)
    }

    /** The trash asks `bookingRemoveAction` with the booking as stored and its own job; anything but `delete` hides it. */
    @Test fun theTrashIsOnlyOnTheBookingsTheRulebookLetsMeDelete() = runTest {
        val asked = mutableListOf<Triple<String, String, JsonObject?>>()
        val links = WarningLinkRules(CannedEngine(answers()), removeAction = { access, booking ->
            asked += Triple(booking.collection, booking.id, access.job)
            if (booking.id == "b10") "delete" else null
        }).links(state(), users, json("{}"), "me", "o1")
        assertEquals(setOf("k" to "b10"), links.removable)
        assertEquals(listOf(Triple(BookingCollection.MANAGER_SCHEDULE, "m1", null), Triple(BookingCollection.LABOUR, "b10", job)), asked)
        assertEquals(emptySet<Pair<String, String>>(), links(state()).removable)
    }

    /**
     * A job stored in both lists (known issue #842): a clash booking that names the small work is judged by the small
     * work's managers, as Daily Overview and the security rules do; one that names the project, or none, by the project's.
     * The place a manager booking's reader fills in is not the booking naming one. A job stored once: that one.
     */
    @Test fun aClashBookingIsJudgedByTheJobItNames() = runTest {
        val labour = BookingCollection.LABOUR; val schedule = BookingCollection.MANAGER_SCHEDULE
        fun live(vararg docs: Pair<String, String>, read: String = "") = Live.Rows(
            docs.map { (id, data) -> JsonObject(json(data) + json("""{"id":"$id"$read}""")) }, fromCache = false, failedSources = 0,
            stored = docs.map { (id, data) -> StoredDocument(id, json(data)) },
        )
        val lists = mapOf(
            labour to live(
                "small" to """{"projectId":"J-1","jobCollection":"smallWorks"}""", "project" to """{"projectId":"J-1","jobCollection":"projects"}""",
                "none" to """{"projectId":"J-1"}""", "once" to """{"projectId":"s-2","jobCollection":"smallWorks"}""", "gone" to """{"projectId":"j-9"}""",
            ),
            schedule to live("small" to """{"locationId":"J-1","jobCollection":"smallWorks"}""", "none" to """{"locationId":"J-1"}""", read = ""","jobCollection":"smallWorks""""),
        )
        val project = json("""{"id":"J-1","collection":"projects"}"""); val twin = json("""{"id":"j-1","collection":"smallWorks"}"""); val once = json("""{"id":"s-2","collection":"smallWorks"}""")
        val rows = listOf("small", "project", "none", "once", "gone", "not read").map { ClashBooking(it, null, "", "", "", labour) } +
            listOf("small", "none").map { ClashBooking(it, null, "", "", "", schedule) }
        val (stored, jobs) = CannedEngine(answers()).clashBookings(rows, lists, Live.Rows(listOf(project, once), fromCache = false, failedSources = 0, twinSmallWorks = listOf(twin))) { row, collection ->
            Maybe(row[if (collection == schedule) "locationId" else "projectId"]?.jsonPrimitive?.content)
        }
        assertEquals(
            mapOf((labour to "small") to twin, (labour to "project") to project, (labour to "none") to project, (labour to "once") to once, (schedule to "small") to twin, (schedule to "none") to project),
            jobs,
        )
        assertEquals("as stored, never as read", json("""{"locationId":"J-1"}"""), stored[schedule to "none"])
        assertEquals(setOf(labour to "small", labour to "project", labour to "none", labour to "once", labour to "gone", schedule to "small", schedule to "none"), stored.keys)
        // The buttons are asked with that job.
        val context = state().context!!.let { WarningsContext(it.viewer, it.viewerIds, it.organization, it.managers, it.users, it.operatives, it.storedOperatives, stored, jobs) }
        assertEquals(twin, context.booking(rows.first())!!.second.job)
    }

    /** A booking that was not read as stored has no trash and nothing to delete. */
    @Test fun aBookingThatWasNotReadHasNoTrash() = runTest {
        assertNull(state().context!!.booking(ClashBooking("gone", null, "Office", "", "")))
        assertEquals(WarningLinks(), links(state(unbooked).copy(context = null)))
    }
}
