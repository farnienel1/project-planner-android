package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The new answers of rulebook 1.187.0 for people, their files and site audits, each against every sample of the shared contract. */
@RunWith(AndroidJUnit4::class)
class PeopleFilesAuditsRulesTest {
    private val engine get() = TestEngine.engine

    private class Sample(val name: String, val input: JsonElement?, val args: List<JsonElement>, val expected: JsonElement) {
        val row get() = input!!.jsonObject
        fun text(key: String) = (row[key] as? JsonPrimitive)?.contentOrNull
        fun flag(key: String) = (row[key] as? JsonPrimitive)?.booleanOrNull
        fun count(key: String) = (row[key] as? JsonPrimitive)?.intOrNull ?: 0
        val words get() = expected.jsonPrimitive.contentOrNull
    }

    private fun samples(function: String, count: Int): List<Sample> = (TestEngine.json("CrossPlatformContract.json") as JsonObject)
        .getValue("ruleCalls").jsonArray.map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == function }
        .map { Sample(it.getValue("name").jsonPrimitive.content, it["input"], (it["args"] as? kotlinx.serialization.json.JsonArray).orEmpty(), it.getValue("expected")) }
        .also { assertEquals(function, count, it.size) }

    @Test fun whoSeesTheTaxBoxesOfAPerson() = runTest {
        for (s in samples("sensitiveProfileBoxesShown", 5)) {
            val answer = engine.sensitiveProfileBoxesShown(
                s.text("viewerUserId")!!, s.text("subjectUserId")!!, s.row.getValue("viewerRole").jsonObject, s.text("organizationId")!!, s.row["homeOrganizationId"],
            )
            assertEquals(s.name, s.expected.jsonPrimitive.booleanOrNull, answer)
        }
    }

    @Test fun whatAPhotosDownloadCameTo() = runTest {
        val samples = samples("siteAuditPhotoAnswer", 13)
        val answers = engine.siteAuditPhotoAnswers(samples.map { (it.row["status"] as? JsonPrimitive)?.intOrNull to it.flag("drawable") })!!
        assertEquals(samples.map { it.name to it.words }, samples.map { it.name }.zip(answers.map { it.stored }))
        assertEquals(emptyList<SiteAuditPhotoAnswer>(), engine.siteAuditPhotoAnswers(emptyList()))
    }

    @Test fun whatIsSaidBesideAPdfWithGreyBoxes() = runTest {
        var onAPhone = 0
        for (s in samples("siteAuditPdfPhotosNotice", 5)) {
            // The wrapper always says it is a phone: the browser's sentence is the website's.
            if (s.text("device") != "phone" && s.expected != JsonNull) continue
            onAPhone++
            assertEquals(s.name, Answered(s.words), engine.siteAuditPdfPhotosNotice(s.count("photos"), s.count("photosNotDrawn"), s.count("photosUnreadable")))
        }
        assertEquals(4, onAPhone)
    }

    @Test fun howLargeAPhotoIsInAPdf() = runTest {
        assertEquals(SiteAuditPhotoSpec(maxLongEdge = 1280, quality = 0.85), engine.siteAuditPdfPhotoSpec())
    }

    @Test fun theWordsOfPassingSuperAdminOn() = runTest {
        assertEquals("Pick another administrator to take over.", engine.superAdminChangeSubtitle())
        for (s in samples("superAdminChangedText", 2)) assertEquals(s.name, s.words, engine.superAdminChangedText(s.row))
    }

    @Test fun theHeadingOverTheShareLinks() = runTest {
        for (s in samples("orgComplianceShareLinksHeading", 1)) assertEquals(s.name, s.words, engine.orgComplianceShareLinksHeading(s.input!!.jsonPrimitive.int))
    }

    @Test fun theBoxForATradeThatIsThereAlready() = runTest {
        for (s in samples("variationLabourTwinWarning", 3)) {
            val want = s.expected.jsonObject
            assertEquals(
                s.name, VariationTwinWarning(want.getValue("bold").jsonPrimitive.content, want.getValue("rest").jsonPrimitive.content),
                engine.variationLabourTwinWarning(s.args[0].jsonPrimitive.content, (s.args[1] as? JsonPrimitive)?.doubleOrNull),
            )
        }
    }

    @Test fun whatAReplaceThatWasNotSavedSays() = runTest {
        for (s in samples("onlineReplaceFailureMessage", 7)) {
            assertEquals(s.name, s.words, engine.onlineReplaceFailureMessage(s.text("code"), s.flag("mayWrite"), s.flag("changesBookings")))
        }
    }

    @Test fun whyABookingMayNotBeChanged() = runTest {
        fun viewer(vararg on: String) = JsonObject(mapOf("role" to JsonObject(listOf("isSuperAdmin", "isAdmin", "isManager", "isOperativeMode").associateWith { JsonPrimitive(it in on) })))
        for (role in listOf("isManager", "isAdmin", "isSuperAdmin")) {
            assertEquals(role, true, engine.isStaffAccount(viewer(role)["role"]))
            assertEquals(role, "You can only change bookings on jobs you manage.", engine.bookingNotAllowedMessage(viewer(role)))
        }
        for (viewer in listOf(viewer("isOperativeMode"), viewer("isManager", "isOperativeMode"), viewer())) {
            assertEquals(false, engine.isStaffAccount(viewer["role"]))
            assertEquals("Only admins and the job's managers can change bookings.", engine.bookingNotAllowedMessage(viewer))
        }
        // No role to ask about (a viewer always has one): the rulebook has no answer, and none is made up.
        assertNull(engine.isStaffAccount(null))
        assertNull(engine.bookingNotAllowedMessage(JsonObject(emptyMap())))
    }

    /** `qualificationShownCode` through the library's reader, where Android's rows take their code from: a code that is the entry's own id is none. */
    @Test fun aQualificationsOwnIdIsNotItsCode() = runTest {
        for (s in samples("qualificationShownCode", 5)) {
            val stored = JsonObject(mapOf("name" to JsonPrimitive("IPAF"), "code" to s.args[1]))
            val read = engine.parseQualificationDocument(s.args[0].jsonPrimitive.content, stored)!!.value!!
            if (s.words == null) assertNull(s.name, (read["code"] as? JsonPrimitive)?.contentOrNull) else assertEquals(s.name, s.words, read["code"]?.jsonPrimitive?.content)
        }
    }

    @Test fun aBlankUtrHasItsWords() = runTest {
        assertTrue(engine.textConstant("TIMESHEET_UTR_BLANK_MESSAGE")!!.contains("UTR"))
    }
}
