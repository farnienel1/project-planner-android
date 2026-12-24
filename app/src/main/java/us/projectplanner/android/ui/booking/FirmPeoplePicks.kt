package us.projectplanner.android.ui.booking

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.normalizeDocumentIds
import us.projectplanner.android.rulebook.subcontractorBookingPeopleWriteFields
import us.projectplanner.android.rulebook.text

/**
 * "Operatives on site" on a firm's booking (iOS `SubcontractorBookingEditSheet`'s `selectedContactIds`): the firm's
 * people, in the firm's order, and which of them the booking names. It only holds the ticks: whether an id on the booking
 * is one of the firm's people is `normalizeDocumentId` (the rulebook's "same id"), and what a save writes for them is
 * `subcontractorBookingPeopleWriteFields` (1.144.0, P75, and 1.160.0): ids and names together, the names the rulebook's,
 * and nothing when the people are as stored.
 *
 * An id on the booking that the firm no longer lists has no row and stays on the booking, as on the iPhone.
 */
internal class FirmPeoplePicks private constructor(
    private val firm: JsonObject,
    /** The firm's contacts as its reader gives them (`{ id, name, email, … }`). */
    val contacts: List<JsonObject>,
    /** `bookedContactIds` as stored: what was ticked when the editor opened. */
    val opened: List<String>,
    /** `bookedOperativeNames` as stored. */
    private val storedNames: List<String>,
    /** Each id here (a contact's or a stored one) → `normalizeDocumentId` of it. */
    private val sameAs: Map<String, String>,
) {
    /** The rows for these [picks]. */
    fun shown(picks: List<String>): OnSite {
        val on = keys(picks)
        return OnSite(
            firmName = firm.text("name").orEmpty(),
            people = contacts.map { c ->
                val id = c.text("id").orEmpty()
                OnSitePerson(id, c.text("name").orEmpty(), c.text("email")?.ifBlank { null }, picked = sameAs[id] in on)
            },
        )
    }

    /** [picks] with one of the firm's people ticked or unticked; ticked again, an id goes back as the booking stored it. */
    fun toggle(picks: List<String>, contactId: String): List<String> {
        val key = sameAs[contactId] ?: return picks
        if (contacts.none { it.text("id") == contactId }) return picks
        return if (key in keys(picks)) picks.filter { sameAs[it] != key }
        else picks + (opened.firstOrNull { sameAs[it] == key } ?: contactId)
    }

    /** What a save writes for [picks]: no fields when the people are as stored. Null: no rulebook answer. */
    suspend fun write(engine: RulebookEngine, picks: List<String>): JsonObject? =
        engine.subcontractorBookingPeopleWriteFields(picks, firm, opened, storedNames)

    private fun keys(ids: List<String>): Set<String> = ids.mapNotNull { sameAs[it] }.toSet()

    companion object {
        /** The picks for [booking] (its reader's row) and [firm] (its reader's row). Null: no rulebook answer. */
        suspend fun open(engine: RulebookEngine, firm: JsonObject, booking: JsonObject): FirmPeoplePicks? {
            val contacts = (firm["contacts"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            fun words(name: String) = (booking[name] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            val stored = words("bookedContactIds")
            val ids = (contacts.mapNotNull { it.text("id") } + stored).distinct()
            val keys = engine.normalizeDocumentIds(ids) ?: return null
            return FirmPeoplePicks(firm, contacts, stored, words("bookedOperativeNames"), ids.zip(keys).toMap())
        }
    }
}
