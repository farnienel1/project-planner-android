package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.bookingPersonIsPayeOnDay
import us.projectplanner.android.rulebook.canViewPersonPay
import us.projectplanner.android.rulebook.parseBookings
import us.projectplanner.android.rulebook.parsePayProfileDocument
import us.projectplanner.android.rulebook.payKeptInCompanyProfile
import us.projectplanner.android.rulebook.payProfilePath
import us.projectplanner.android.rulebook.resolveBookingPerson
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.securitySwitchOn
import us.projectplanner.android.rulebook.text

/** Where one person's pay type is stored: their users row, or their pay profile here (`payKeptInCompanyProfile`). */
internal sealed interface StoredPay {
    /** This company keeps no pay profile for them, or none is stored: their users row as it is (`overlayPayProfile`). */
    data object OnTheirRow : StoredPay

    /** `parsePayProfileDocument`'s answer, for `overlayPayProfile`. */
    data class Profile(val profile: JsonObject) : StoredPay

    /** The switch or a pay profile could not be read (this viewer may not, or no connection): the pay type is not known. */
    data object Unreadable : StoredPay

    data object NoAnswer : StoredPay
}

/**
 * [person]'s [StoredPay] (a users row): `securitySwitchOn(config, org, "privatePay")`, then, when this company keeps their pay on
 * a profile (`payKeptInCompanyProfile`: everybody's with the switch on, and always that of somebody whose own company
 * [ownCompany] is another one), their pay profile (`payProfilePath`, their own id, else a former id), each read once. The first that cannot be read ends it: an older
 * profile under a former id never stands in for one this phone could not read. A former id the server refuses has none
 * ([PlannedListener.listenOldLoginDocument]); their own id refused is unreadable. Read only.
 */
internal suspend fun storedPay(engine: RulebookEngine, reader: DocumentReader, organizationId: String, person: JsonObject, ownCompany: JsonElement?): StoredPay {
    val config = when (val read = reader.serverThenCache("platformConfig/app")) {
        is DocumentRead.Found -> FirestoreJson.document(read.data)
        DocumentRead.Missing -> null
        // The switch is not known, which is not "off".
        is DocumentRead.Failed -> return StoredPay.Unreadable
    }
    val privatePay = engine.securitySwitchOn(config, organizationId, "privatePay") ?: return StoredPay.NoAnswer
    if (!(engine.payKeptInCompanyProfile(organizationId, ownCompany, privatePay) ?: return StoredPay.NoAnswer)) return StoredPay.OnTheirRow
    val former = (person["formerUserIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty()
    val current = person.text("id")
    for (subject in listOfNotNull(current) + former) {
        val path = engine.payProfilePath(organizationId, subject) ?: return StoredPay.NoAnswer
        when (val read = reader.serverThenCache(path)) {
            is DocumentRead.Found ->
                return StoredPay.Profile(engine.parsePayProfileDocument(subject, FirestoreJson.document(read.data)) ?: return StoredPay.NoAnswer)
            DocumentRead.Missing -> Unit
            is DocumentRead.Failed -> if (subject == current || !read.refused) return StoredPay.Unreadable
        }
    }
    return StoredPay.OnTheirRow
}

/**
 * Whether the person on a labour booking is PAYE on the booking's day, for Edit booking's note (RULEBOOK §25, P73;
 * iOS `LabourBookingEditOptions.isPaye`, in Swift). An employment type is pay, so it is given only to someone
 * `canViewPersonPay` lets see this person's pay (§8 "Who may see pay", context `profile`; the iPhone does not ask), and
 * nothing is read for anyone else. The answer is `bookingPersonIsPayeOnDay`'s; Kotlin gathers its inputs: the booking
 * through its reader, the roster folded to one row per person (`rosterPeople`: a second login's row must not answer for
 * the person) and the Operatives rows the screen holds, and the booked person's pay profile, where this company keeps one,
 * laid over their row ([storedPay]). A profile that cannot be read leaves the row with no pay type, and so does somebody of
 * another company with no type chosen here ([typeNotChosen]): the rule answers "not known" and no note shows. Read only.
 */
class BookingPersonPay(private val engine: RulebookEngine, private val reader: DocumentReader) {

    /** [isPaye] for the person signed in: their row names the open company, and their own is in their account document. */
    suspend fun isPaye(session: Session, booking: EditableBooking, dayKey: String, users: List<JsonObject>, operatives: List<JsonObject>): Boolean? =
        isPaye(session.organizationId, session.user, booking, dayKey, users, operatives, session.timeZone, homeOrganizationOf(session.userDocument))

    /**
     * True or false on [dayKey]; null when [viewer] (the signed-in users row) may not see this person's pay, when it is
     * not known, for any other collection, or without a rulebook answer. [viewerCompany]: the company the viewer's own account
     * names.
     */
    suspend fun isPaye(
        organizationId: String,
        viewer: JsonObject,
        booking: EditableBooking,
        dayKey: String,
        users: List<JsonObject>,
        operatives: List<JsonObject>,
        timeZone: String,
        viewerCompany: JsonElement? = homeOrganizationOf(viewer),
    ): Boolean? {
        if (booking.collection != BookingCollection.LABOUR) return null
        val row = engine.parseBookings(listOf(StoredDocument(booking.id, booking.stored)), timeZone)?.singleOrNull() ?: return null
        val operativeId = row.text("operativeId")?.takeIf(String::isNotBlank) ?: return null
        val roster = engine.rosterPeople(users) ?: return null
        val folded = roster.people ?: return null
        val people = bookingPersonInputFromRoster(folded, operatives)
        val accountId = (engine.resolveBookingPerson(operativeId, people) ?: return null).text("accountId") ?: return null
        val person = folded.firstOrNull { it.text("id") == accountId } ?: return null
        if (engine.canViewPersonPay(viewer, person, users, "profile", organizationId, viewerCompany) != true) return null
        val own = if (accountId == viewer.text("id")) viewerCompany else homeOrganizationOf(person)
        val pay = storedPay(engine, reader, organizationId, person, own)
        if (pay == StoredPay.NoAnswer) return null
        val unknown = pay == StoredPay.Unreadable ||
            engine.typeNotChosen(organizationId, person, own, (pay as? StoredPay.Profile)?.profile) ?: return null
        val profile = (pay as? StoredPay.Profile)?.let { mapOf(accountId to it.profile) }
        val builder = PayrunSnapshotBuilder(engine, timeZone)
        val shown = folded.map { user ->
            if (user !== person) return@map JsonObject(user + (builder.employment(user, null, null) ?: return null))
            if (unknown) return@map JsonObject(user + ("employmentType" to JsonNull))
            JsonObject(user + (builder.employment(user, profile, null) ?: return null))
        }
        return engine.bookingPersonIsPayeOnDay(operativeId, operatives, shown, dayKey, timeZone, roster.userIdAliases)?.value
    }
}
