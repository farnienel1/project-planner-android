package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The wrappers of SessionRules.kt that the earlier tests do not call (choosing the organisation, its name, country and
 * zone, the platform owner and the deletion gate), against the real packed rulebook. Every expected value is what node
 * answered for the same input against `canonical-business.js`.
 */
@RunWith(AndroidJUnit4::class)
class SessionWrappersTest {
    private val engine get() = TestEngine.engine
    private val noon = 1_797_076_800_000L // 2026-12-12T12:00:00Z

    @Test fun accessProbesComeFromTheReads() = runTest {
        assertEquals("allowed", engine.orgAccessProbeFromReads("loaded", "active", listed = false, isCreator = false))
        assertEquals("denied", engine.orgAccessProbeFromReads("loaded", "missing", listed = false, isCreator = false))
        assertEquals("allowed", engine.orgAccessProbeFromReads("loaded", "missing", listed = true, isCreator = false))
        assertEquals("allowed", engine.orgAccessProbeFromReads("loaded", "missing", listed = false, isCreator = true))
        // A read that did not load never denies: unknown, or allowed when the person belongs anyway.
        assertEquals("unknown", engine.orgAccessProbeFromReads("denied", "missing", listed = false, isCreator = false))
        assertEquals("unknown", engine.orgAccessProbeFromReads("loaded", "failed", listed = false, isCreator = false))
        assertEquals("allowed", engine.orgAccessProbeFromReads("loaded", "failed", listed = true, isCreator = false))
        assertEquals("allowed", engine.orgAccessProbeFromReads("failed", "active", listed = false, isCreator = false))

        assertEquals("unknown", engine.accessProbeFromReadError())
    }

    @Test fun theSessionOpensTheFirstOrganisationItMayOpen() = runTest {
        assertEquals(
            SessionOrganizationChoice("org-b", "org-b"),
            engine.chooseSessionOrganization(null, "org-b", "org-a", mapOf("org-b" to "allowed", "org-a" to "allowed")),
        )
        // The remembered one is refused: the users document's, and nothing new is remembered.
        assertEquals(
            SessionOrganizationChoice("org-a", null),
            engine.chooseSessionOrganization(null, "org-b", "org-a", mapOf("org-b" to "denied", "org-a" to "allowed")),
        )
        // An explicit choice comes first; probes match without case.
        assertEquals(
            SessionOrganizationChoice("ORG-C", "ORG-C"),
            engine.chooseSessionOrganization("ORG-C", "org-b", "org-a", mapOf("org-c" to "allowed")),
        )
        // Unknown is not a refusal.
        assertEquals(
            SessionOrganizationChoice("org-b", "org-b"),
            engine.chooseSessionOrganization(null, "org-b", "org-a", mapOf("org-b" to "unknown", "org-a" to "allowed")),
        )
        assertEquals(SessionOrganizationChoice("org-a", null), engine.chooseSessionOrganization(null, null, "  org-a ", emptyMap()))
        // Nothing to open: an empty id, never an invented one.
        assertEquals(SessionOrganizationChoice("", null), engine.chooseSessionOrganization(null, null, null, emptyMap()))
        assertEquals(SessionOrganizationChoice("", null), engine.chooseSessionOrganization(null, "org-b", null, mapOf("org-b" to "denied")))
    }

    @Test fun organisationIdsAreReadFromTextPathsAndReferences() = runTest {
        assertEquals("org-1", engine.organizationIdFromValue(JsonPrimitive(" org-1 ")))
        assertEquals("org-1", engine.organizationIdFromValue(JsonPrimitive("organizations/org-1")))
        assertEquals("org-2", engine.organizationIdFromValue(objOf("""{"id":"organizations/org-2/"}""")))
        assertEquals("", engine.organizationIdFromValue(JsonPrimitive(42)))
        assertEquals("", engine.organizationIdFromValue(JsonNull))
        assertEquals("", engine.organizationIdFromValue(JsonPrimitive("  ")))
    }

    @Test fun theRememberedOrganisationIsClearedOnlyForAnotherPerson() = runTest {
        assertEquals(true, engine.shouldClearRememberedOrganization("sam", "kim"))
        assertEquals(false, engine.shouldClearRememberedOrganization("sam", " sam "))
        assertEquals(false, engine.shouldClearRememberedOrganization(null, "kim"))
        assertEquals(false, engine.shouldClearRememberedOrganization("sam", null))
        assertEquals(true, engine.rememberedOrganizationSurvivesSignOut())
    }

    @Test fun theOrganisationsNameCountryAndZone() = runTest {
        assertEquals("Acme Ltd", engine.parseOrganizationName(objOf("""{"name":"  Acme Ltd "}""")))
        assertEquals("Acme Build", engine.parseOrganizationName(objOf("""{"name":"","settings":{"companyName":"Acme Build"}}""")))
        assertEquals("", engine.parseOrganizationName(objOf("{}")))

        assertEquals("IE", engine.parseCompanyDetails(objOf("""{"countryCode":"ie"}"""))?.text("countryCode"))
        // No country stored is the UK.
        assertEquals("GB", engine.parseCompanyDetails(objOf("{}"))?.text("countryCode"))
        assertEquals("GB", engine.parseCompanyDetails(objOf("""{"settings":{"countryCode":"US"}}"""))?.text("countryCode"))
        assertEquals("XX", engine.parseCompanyDetails(objOf("""{"countryCode":"XX"}"""))?.text("countryCode"))

        assertEquals(
            listOf(
                "Europe/London", "Europe/Dublin", "America/New_York", "Australia/Sydney", "Europe/Berlin", "Europe/London", "Europe/London",
                "Europe/London",
            ),
            listOf("GB", "IE", "US", "AU", "DE", null, "XX", "gb").map { engine.organizationTimeZone(it) },
        )
    }

    /**
     * Known issue #120 (fixed): the session reads the organisation's country from the one `parseCompanyDetails` wrapper
     * (iOS `CanonicalBusinessEngine.parseCompanyDetails(orgDocument:)`); `companyCountryCode` is gone. A country the rulebook
     * cannot place still reads as the stored text, and the zone is the rulebook's for it (node, 1.122.2).
     */
    @Test fun theSessionsCountryIsTheOneCompanyDetailsWrappers() = runTest {
        val details = answered(engine.parseCompanyDetails(objOf("""{"countryCode":"ie","name":"Acme"}""")))
        assertEquals("IE", details.text("countryCode"))
        assertEquals("Europe/Dublin", engine.organizationTimeZone(details.text("countryCode")))
        assertEquals("GB", answered(engine.parseCompanyDetails(objOf("{}"))).text("countryCode"))
    }

    /**
     * Known issue #119 (fixed): `parseUserDocument` is the one wrapper of the users reader, with the organisation's
     * `annualLeaveDefaults` as iOS `CanonicalBusinessEngine.parseUserDocument(documentId:data:annualLeaveDefaults:timeZone:)`
     * takes them. For an organisation with an April–March leave year, a person with no months of their own reads 4 / 3
     * with the defaults and the rulebook's 1 / 12 (pending) without them; every other field is the same (node, 1.122.2).
     * [parseUsers] (the roster) sends the same options.
     */
    @Test fun theOneUserReaderTakesTheOrganisationsLeaveDefaults() = runTest {
        val stored = objOf("""{"firstName":"Sam","lastName":"Lee","email":"sam@x.test","role":"operative"}""")
        val leaveFields = listOf("annualLeaveYearStartMonth", "annualLeaveYearEndMonth", "annualLeaveCarriesOver", "annualLeaveDefaultsPending")
        val without = answered(engine.parseUserDocument("sam", stored, null, "Europe/London"))
        assertEquals(listOf(JsonPrimitive(1), JsonPrimitive(12), JsonPrimitive(false), JsonPrimitive(true)), leaveFields.map { without[it] })
        val defaults = objOf("""{"daysPerYear":25,"startMonth":4,"endMonth":3,"carriesOver":true}""")
        val with = answered(engine.parseUserDocument("sam", stored, defaults, "Europe/London"))
        assertEquals(listOf(JsonPrimitive(4), JsonPrimitive(3), JsonPrimitive(true), JsonPrimitive(false)), leaveFields.map { with[it] })
        // Every other field is the same.
        assertEquals(JsonObject(without - leaveFields.toSet()), JsonObject(with - leaveFields.toSet()))

        // The roster's batch form answers the same rows.
        val docs = listOf(StoredDocument("sam", stored))
        assertEquals(listOf(with), engine.parseUsers(docs, defaults, "Europe/London"))
        assertEquals(listOf(without), engine.parseUsers(docs, null, "Europe/London"))
    }

    @Test fun thePlatformOwnerMustBeVerified() = runTest {
        assertEquals(true, engine.isVerifiedPlatformOwner("info@projectplanner.us", emailVerified = true))
        assertEquals(true, engine.isVerifiedPlatformOwner(" INFO@projectplanner.us ", emailVerified = true))
        assertEquals(false, engine.isVerifiedPlatformOwner("info@projectplanner.us", emailVerified = false))
        assertEquals(false, engine.isVerifiedPlatformOwner(null, emailVerified = true))
    }

    @Test fun aDeletedOrganisationIsLocked() = runTest {
        // No deletion map: active (the rulebook sends no `locked`, read as not locked; any other state without it is no answer, `OrganizationDeletionReaderTest`).
        assertEquals(OrganizationDeletion("active", false, null), engine.organizationDeletionState(null, noon))
        assertEquals(
            OrganizationDeletion("scheduled", true, 1797336000000.0),
            engine.organizationDeletionState(
                objOf("""{"status":"scheduled","eraseAfter":{"seconds":1797336000,"nanoseconds":0},"requestedBy":"ad"}"""),
                noon,
            ),
        )
        // Scheduled with no erase time that the rulebook reads.
        assertEquals(OrganizationDeletion("scheduled", true, null), engine.organizationDeletionState(objOf("""{"status":"scheduled","eraseAfterMs":1796990400000}"""), noon))
        assertEquals(OrganizationDeletion("erased", true, null), engine.organizationDeletionState(objOf("""{"status":"erased"}"""), noon))
    }

    @Test fun theDeletedMessageNamesTheEraseDayInTheOrganisationsZone() = runTest {
        assertEquals(
            "This organisation has been deleted and will be erased on 15 December 2026.",
            engine.organizationDeletedMessage(1797336000000.0, "Europe/London"),
        )
        // Midnight UTC on 15 Dec is the 15th in London...
        assertEquals(
            "This organisation has been deleted and will be erased on 15 December 2026.",
            engine.organizationDeletedMessage(1797292800000.0, "Europe/London"),
        )
        // ...and still the 14th in New York.
        assertEquals(
            "This organisation has been deleted and will be erased on 14 December 2026.",
            engine.organizationDeletedMessage(1797292800000.0, "America/New_York"),
        )
        assertEquals("This organisation has been deleted and will be erased.", engine.organizationDeletedMessage(null, "Europe/London"))
    }

    /** The fields the open session follows (#1164): every one a name, a phone number or a photo, and nothing about access or pay. */
    @Test fun whatNamesAndReachesAPersonIsTheRulebooks() = runTest {
        assertEquals(
            setOf(
                "firstName", "givenName", "surname", "lastName", "familyName", "displayName", "name",
                "mobileNumber", "mobile", "phone", "phoneNumber", "profilePhotoURL", "photoURL",
            ),
            engine.userDocumentKeys(),
        )
    }

    @Test fun aParsedRowsTrueFalseFieldIsReadOnlyWhenItIsOne() {
        // A field read only (no rule): a stored boolean, not the text "true".
        val row = objOf("""{"isActive":true,"isAdmin":false,"text":"true","n":1}""")
        assertEquals(true, row.flag("isActive"))
        assertEquals(false, row.flag("isAdmin"))
        assertEquals(null, row.flag("text"))
        assertEquals(null, row.flag("n"))
        assertEquals(null, row.flag("missing"))
    }
}
