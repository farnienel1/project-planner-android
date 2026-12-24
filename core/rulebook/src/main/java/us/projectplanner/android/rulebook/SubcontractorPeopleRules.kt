package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * The people named on a subcontractor booking (RULEBOOK §1, §37; 1.144.0, P75 and P218). Web
 * lib/canonical/subcontractorBookingPeople.ts and dailyOverviewPeople.ts. Kotlin passes the ids picked and the firm as
 * its reader gave it; which names go with them, their order and who shows are the rulebook's. Null: no answer, so
 * nothing is written and the screen says "Couldn't load the rules — try again".
 */

/**
 * `subcontractorBookingPeopleWriteFields(contactIds, subcontractor, stored)` → `{ bookedContactIds, bookedOperativeNames }`,
 * the two people fields a save writes together, or `{}` when an edit left the people as they are (1.160.0): then neither
 * is written, so names stored for a person since taken off the firm stay. The ids stay as given; the names are the
 * firm's contacts with those ids in the firm's own order; nobody picked clears both. [firm] null: not loaded.
 * [storedIds] and [storedNames]: the booking's own people for an edit, both null for a new booking. For a new booking the
 * fields go into `subcontractorBookingCreateDocument`, for an edit into [subcontractorBookingWriteFields]' `next`. iOS
 * twin: none yet (`SubcontractorBooking.bookedOperativeNames(subcontractor:)` works the names out in Swift).
 */
suspend fun RulebookEngine.subcontractorBookingPeopleWriteFields(
    contactIds: List<String>,
    firm: JsonObject?,
    storedIds: List<String>? = null,
    storedNames: List<String>? = null,
): JsonObject? {
    fun list(values: List<String>?) = JsonArray(values.orEmpty().map(::JsonPrimitive))
    val stored = if (storedIds == null && storedNames == null) JsonNull
    else JsonObject(mapOf("bookedContactIds" to list(storedIds), "bookedOperativeNames" to list(storedNames)))
    return call("subcontractorBookingPeopleWriteFields", JsonArray(listOf(list(contactIds), firm ?: JsonNull, stored))).valueOrNull() as? JsonObject
}

/**
 * `resolveSubcontractorBookingPeople(booking, firm)`: the names of the people a subcontractor booking names, to show: its
 * stored names, else its contacts' names from the firm; empty for a firm-wide booking. [booking] is the reader's row
 * (`parseSubcontractorBookingDocument`). iOS twin: none yet (the same Swift function, from the contacts only).
 */
suspend fun RulebookEngine.resolveSubcontractorBookingPeople(booking: JsonObject, firm: JsonObject?): List<String>? =
    (call("resolveSubcontractorBookingPeople", JsonArray(listOf(booking, firm ?: JsonNull))).valueOrNull() as? JsonArray)
        ?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }
