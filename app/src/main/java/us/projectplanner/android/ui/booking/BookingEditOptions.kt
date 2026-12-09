package us.projectplanner.android.ui.booking

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.text

/**
 * Which parts of Edit booking a screen shows: iOS `OperativeCustomHoursSheet`'s arguments (BookingHoursEditSheet.swift
 * init). Display only: each flag is the iPhone's choice for that screen, and every figure and label still comes from the
 * rulebook. The defaults are Daily Overview's (wave 3 slice 3 part C1).
 *
 * - Job grid labour booking (`ProjectDetailView.projectDetailBookingEditSheet` `.operative`): [inlineWheels].
 * - Job grid manager booking (`.manager`): no overtime rate ([showsRate] false), [inlineWheels].
 * - Subcontractor booking (`SubcontractorBookingEditSheet`): no rate, no break controls, no breakdown or glance, no slot
 *   chips, a solid blue timeline ([forSubcontractor]).
 */
data class BookingEditOptions(
    /** iOS `allowsOtMultiplierOverride`: the "Overtime rate" card and its sheet. Off: no rate is ever passed to the save. */
    val showsRate: Boolean = true,
    /** iOS `showsBreakControls`: the "Unpaid break" switch (and the lunch question on Save). */
    val showsBreakControls: Boolean = true,
    /** iOS `showsBreakdown`: "This booking at a glance", "HOW THE HOURS ADD UP" and "Save · n hours". */
    val showsBreakdown: Boolean = true,
    /** iOS `.withSlotChoice`: the AM / PM / Full day / Custom chips. */
    val showsSlotChips: Boolean = true,
    /** iOS `showsInlineWheels` (the job grid): START and FINISH wheels always open, side by side. */
    val inlineWheels: Boolean = false,
    /** iOS `forceSolidBlueTimeline`: every part of the bar in one colour, no legend. */
    val solidTimeline: Boolean = false,
) {
    companion object {
        /** The job grid's labour booking editor (iOS: Daily Overview's options with inline wheels). */
        val GRID_LABOUR = BookingEditOptions(inlineWheels = true)

        /** The job grid's manager schedule booking editor: times and break only (no rate), inline wheels. */
        val GRID_MANAGER = BookingEditOptions(showsRate = false, inlineWheels = true)

        /** `SubcontractorBookingEditSheet`'s embedded editor. */
        val SUBCONTRACTOR = BookingEditOptions(
            showsRate = false,
            showsBreakControls = false,
            showsBreakdown = false,
            showsSlotChips = false,
            solidTimeline = true,
        )
    }
}

/**
 * "Operatives on site" of a subcontractor booking (iOS `SubcontractorBookingEditSheet.bookedOperativesSection`): the
 * firm's contacts as `parseSubcontractorDocument` reads them, and the booking's stored `bookedContactIds` as
 * `parseSubcontractorBookingDocument` reads them.
 */
data class SubcontractorPeople(
    val firmName: String,
    val contacts: List<SubcontractorContact>,
    val storedContactIds: List<String>,
)

/** One contact row: the reader's `id`, `name` and `email` (blank when none). */
data class SubcontractorContact(val id: String, val name: String, val email: String)

/** The people section as shown: the firm's name for the explanation, and each contact with its tick. */
data class PeopleSectionUi(val firmName: String, val rows: List<PeopleRowUi>)

data class PeopleRowUi(val id: String, val name: String, val email: String, val selected: Boolean)

/**
 * The people section's form state, with no rulebook call (JVM-tested). Only whether the person changed the ticks is
 * decided here: an untouched section sends nothing (RULEBOOK §1 "Never re-save what you didn't change").
 */
object SubcontractorPeopleForm {
    /** A tick toggled: [id] added at the end, or taken out. */
    fun toggle(selected: List<String>, id: String): List<String> = if (id in selected) selected - id else selected + id

    /**
     * `bookedContactIds` for the save: [selected] (ids of contacts no longer on the firm stay, as iOS keeps them in its
     * set), or null when it holds the same ids as [stored] (order aside: iOS stores a set).
     */
    fun changed(stored: List<String>, selected: List<String>): List<String>? =
        if (stored.toSet() == selected.toSet()) null else selected.distinct()

    /**
     * The section for a subcontractor booking: [firm] as `parseSubcontractorDocument` reads it (its `contacts`, each
     * `{ id, name, email }`) and [booking] as `parseSubcontractorBookingDocument` reads it (`bookedContactIds`). Null when
     * the firm is not loaded or has no contacts (iOS shows the section only then).
     */
    fun people(firmName: String, firm: JsonObject?, booking: JsonObject): SubcontractorPeople? {
        val contacts = (firm?.get("contacts") as? JsonArray).orEmpty().mapNotNull { c ->
            val contact = c as? JsonObject ?: return@mapNotNull null
            val id = contact.text("id")?.ifBlank { null } ?: return@mapNotNull null
            SubcontractorContact(id, contact.text("name").orEmpty(), contact.text("email").orEmpty())
        }
        if (contacts.isEmpty()) return null
        val stored = (booking["bookedContactIds"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
        return SubcontractorPeople(firmName, contacts, stored)
    }
}
