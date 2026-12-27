package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.Maybe
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.clashesApproved
import us.projectplanner.android.rulebook.clashGroupsApproved
import us.projectplanner.android.rulebook.isWarningActiveEach
import us.projectplanner.android.rulebook.isWarningRowInScopeEach
import us.projectplanner.android.rulebook.managerClashCards
import us.projectplanner.android.rulebook.operativeClashCards
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.text

/**
 * The roster's rows as `rosterPeople` folds them for Warnings: it keeps a person's admin login before a newer one and reads
 * that from `admin` (`RosterDocument`), which web (`rosterDocument`) and iOS (`unbookedPeopleOnePerEmail`) pass. Here it is
 * the reader's own answer, `accountKind` (`parseUserDocument`), as the wrapper gives it for every page; said here so that the
 * folded rows still carry it for Warnings.
 */
internal fun withAdminMarks(users: List<JsonObject>): List<JsonObject> =
    users.map { user -> JsonObject(user + ("admin" to JsonPrimitive(user.text("accountKind") == "admin"))) }

/**
 * Warnings' double bookings (parity A34; rulebook 1.159.0, P544). Who is double booked, on which day, every word of the
 * card and what its Dismiss writes are the rulebook's, from one call for each family: `operativeClashCards` and
 * `managerClashCards` over the readers' rows as they are, the folded roster (`rosterPeople`, as web's Warnings page) and
 * today's working hours. A person whose account was erased is left out by the rule (P598, owner 23 Dec). iOS (main
 * cd9b924) builds the same in Swift (`WarningsComputation.operativeTimelineEntry` / `managerTimelineEntry`,
 * `BookingClashWarningCard`); web's page reads the same exports.
 *
 * Kotlin then keeps the scanned days, the viewer's scope (`isWarningRowInScope`) and the decisions: an operative cluster
 * is approved, or hidden once every pair is approved, dismissed or accepted, by `isClashGroupApproved`; a manager's or
 * admin's by `isClashApproved` and `isWarningActive`. A family with any unanswered rule is null: iOS adds no rows for a
 * family whose script gave no answer ("No Swift fallback").
 */
internal class ClashWarningRows(private val engine: RulebookEngine, private val zone: String) {
    /** One family of clash rows: the active cards and the approved ones. */
    class Family(val active: List<ClashCard>, val approved: List<ClashCard>)

    /** The operative and manager clash families; null: that family's rules had no answer (left out, as iOS). */
    class Families(val operative: Family?, val manager: Family?)

    suspend fun rows(
        scanDays: Set<String>,
        /** Today's working hours: `payrollPolicyState`, else `payrollPolicy` (`dailyOverviewSettings`). */
        day: JsonElement,
        users: List<JsonObject>,
        operatives: List<JsonObject>,
        jobs: List<JsonObject>,
        labour: List<JsonObject>,
        managerBookings: List<JsonObject>,
        scope: JsonObject,
        decisions: JsonObject,
        /** The job a booking is on (`bookingJobId`, [ScheduleSources.jobIdOf]); null without an answer. */
        jobIdOf: suspend (booking: JsonObject, collection: String) -> Maybe<String>?,
    ): Families {
        val none = Families(null, null)
        val folded = engine.rosterPeople(withAdminMarks(users)) ?: return none
        val input = JsonObject(mapOf(
            "bookings" to JsonArray(labour),
            "operatives" to JsonArray(operatives),
            "users" to JsonArray(folded.people ?: return none),
            "userIdAliases" to (folded.userIdAliases ?: return none),
            // The fields the rule names a job's place and kind from (`ClashEntryJob`); a job's other fields stay here.
            "jobs" to JsonArray(jobs.map { job -> JsonObject(JOB_FIELDS.associateWith { job[it] ?: JsonNull }) }),
            "day" to day,
            "timeZone" to JsonPrimitive(zone),
        ))
        val labourById = labour.associateBy { it.text("id") }
        val managerById = managerBookings.associateBy { it.text("id") }

        fun scopeRow(jobIds: List<JsonElement>, personIds: List<String>) =
            JsonObject(mapOf("jobIds" to JsonArray(jobIds), "personIds" to JsonArray(personIds.map(::JsonPrimitive))))

        // Each question is asked for a whole family at once: the scope and the approvals are long lists every one of them carries (known issue #1761).
        suspend fun inScope(found: List<Found>): List<Found>? =
            engine.isWarningRowInScopeEach(scope, found.map { it.scopeRow })?.let { mine -> found.filterIndexed { at, _ -> mine[at] } }

        suspend fun operativeFamily(): Family? {
            val rows = engine.operativeClashCards(input) ?: return null
            // What hides a clash without approving it: every key resolved, approved or dismissed.
            val hiding = JsonObject(mapOf("resolvedKeys" to (decisions["resolvedKeys"] ?: JsonArray(emptyList())), "acceptedClashes" to (decisions["acceptedClashes"] ?: JsonArray(emptyList()))))
            val found = ArrayList<Found>()
            for (row in rows) {
                val group = row["group"] as? JsonObject ?: return null
                val dayKey = group.text("dayKey") ?: return null
                if (dayKey !in scanDays) continue
                val bookings = group.items().mapNotNull { labourById[it.text("bookingId")] }
                val jobIds = bookings.map { b -> (jobIdOf(b, "bookings") ?: return null).value?.let(::JsonPrimitive) ?: JsonNull }
                found += Found(row, group, dayKey, scopeRow(jobIds, listOfNotNull(group.text("personKey")) + bookings.mapNotNull { it.text("operativeId") }))
            }
            val mine = inScope(found) ?: return null
            val cards = mine.map { (row, group, dayKey) ->
                val pairs = (group["pairs"] as? JsonArray)?.map { pair ->
                    pair as? JsonObject ?: return null
                    ClashPair(pair.text("bookingAId") ?: return null, pair.text("bookingBId") ?: return null, pair.text("clashResolutionKey")?.takeIf { it.isNotEmpty() })
                } ?: return null
                card("operative", row, group, dayKey, pairs, ownKey = null) ?: return null
            }
            val approved = engine.clashGroupsApproved(mine.map { it.group }, decisions) ?: return null
            val hidden = engine.clashGroupsApproved(mine.map { it.group }, hiding) ?: return null
            return Family(cards.filterIndexed { at, _ -> !approved[at] && !hidden[at] }, cards.filterIndexed { at, _ -> approved[at] })
        }

        suspend fun managerFamily(): Family? {
            val rows = engine.managerClashCards(JsonObject(input + ("managerBookings" to JsonArray(managerBookings)))) ?: return null
            val found = ArrayList<Found>()
            for (row in rows) {
                val group = row["group"] as? JsonObject ?: return null
                val dayKey = group.text("dayKey") ?: return null
                if (dayKey.isNotEmpty() && dayKey !in scanDays) continue
                val jobIds = group.items().mapNotNull { item ->
                    val manager = item.text("kind") == "manager"
                    val booking = (if (manager) managerById else labourById)[item.text("bookingId")] ?: return@mapNotNull null
                    (jobIdOf(booking, if (manager) "managerSiteBookings" else "bookings") ?: return null).value?.let(::JsonPrimitive)
                }
                found += Found(row, group, dayKey, scopeRow(jobIds, listOf(group.text("userId").orEmpty())))
            }
            val mine = inScope(found) ?: return null
            val cards = mine.map { (row, group, dayKey) ->
                val pair = ClashPair(group.text("bookingAId") ?: return null, group.text("bookingBId") ?: return null, null)
                card("manager", row, group, dayKey, listOf(pair), ownKey = group.text("resolutionKey")) ?: return null
            }
            val approved = engine.clashesApproved(mine.map { it.group }, decisions) ?: return null
            val active = engine.isWarningActiveEach(mine.map { it.group }, decisions) ?: return null
            return Family(cards.filterIndexed { at, _ -> !approved[at] && active[at] }, cards.filterIndexed { at, _ -> approved[at] })
        }

        return Families(operativeFamily(), managerFamily())
    }

    /** A row of a scanned day, and what `isWarningRowInScope` is asked about it. */
    private data class Found(val row: JsonObject, val group: JsonObject, val dayKey: String, val scopeRow: JsonObject)

    /** The rulebook's row as the page's card. Null when a word, its key or its Dismiss is missing. */
    private fun card(kind: String, row: JsonObject, group: JsonObject, dayKey: String, pairs: List<ClashPair>, ownKey: String?): ClashCard? {
        val words = row["card"] as? JsonObject ?: return null
        val overlap = words["overlap"] as? JsonObject
        val entries = (row["entries"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        return ClashCard(
            key = group.text("resolutionKey")?.takeIf { it.isNotEmpty() } ?: return null,
            kind = kind,
            dayKey = dayKey,
            personName = row.text("name") ?: return null,
            bookings = (words["entries"] as? JsonArray)?.mapIndexed { i, entry ->
                entry as? JsonObject ?: return null
                ClashBooking(
                    // `ClashCardEntry.managerBookingId` is only on a manager site booking.
                    collection = if (entries.getOrNull(i)?.text("managerBookingId") != null) BookingCollection.MANAGER_SCHEDULE else BookingCollection.LABOUR,
                    id = entry.text("bookingId") ?: return null,
                    jobNumber = entry.text("jobNumber"),
                    title = entry.text("title") ?: return null,
                    time = entry.text("time") ?: return null,
                    clashing = entry.text("clashing") ?: return null,
                )
            } ?: return null,
            pairs = pairs,
            ownKey = ownKey,
            severity = group.text("severity"),
            title = words.text("title") ?: return null,
            sentence = WarningCards.words(words["sentence"]) ?: return null,
            dayText = words.text("dayText"),
            overlap = overlap?.let { ClashOverlap(it.text("text") ?: return null, it.text("window"), it.text("peak")) },
            note = words.text("note"),
            dismiss = WarningCards.ask(row["dismiss"] as? JsonObject ?: return null) ?: return null,
            cardId = group.text("pairKey")?.takeIf { it.isNotEmpty() } ?: return null,
            entries = entries,
        )
    }

    private fun JsonObject.items(): List<JsonObject> = (this["items"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

    private companion object {
        val JOB_FIELDS = listOf("id", "jobNumber", "siteName", "jobType", "collection")
    }
}
