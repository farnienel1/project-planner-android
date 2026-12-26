package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Work that got lost or was saved over (KeepingWorkRules.kt; 1.190.0, part b): every contract case, answered by the real packed rulebook. */
@RunWith(AndroidJUnit4::class)
class KeepingWorkRulesTest {
    private val engine get() = TestEngine.engine

    private fun cases(function: String, atLeast: Int): List<JsonObject> {
        val found = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == function }
        assertTrue("$function: ${found.size}", found.size >= atLeast)
        return found
    }

    private val JsonObject.said get() = getValue("name").jsonPrimitive.content
    private val JsonObject.input get() = getValue("input").jsonObject
    private val JsonObject.expected: JsonElement get() = getValue("expected")
    private fun JsonObject.obj(name: String) = this[name] as? JsonObject
    private fun JsonObject.rows(name: String) = getValue(name).jsonArray.map { it.jsonObject }
    private fun JsonElement?.ids() = (this as JsonArray).map { it.jsonPrimitive.content }
    private fun JsonObject.flag(name: String) = this[name] == JsonPrimitive(true)
    private fun JsonElement?.words() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    @Test fun whetherALeaveRequestStillWaitsIsTheContracts() = runTest {
        for (c in cases("leaveDecisionState", 13)) {
            val i = c.input
            val answer = engine.leaveDecisionState(i.text("action")!!, i.text("approverUid")!!, i.obj("stored"), i.flag("sentBefore"), i.obj("seen"))
            assertEquals(c.said, c.expected.words(), answer?.name?.lowercase())
        }
        assertTrue(engine.leaveDecisionClosedMessage()!!.contains("Your decision was not saved"))
    }

    @Test fun whoAndWhatADeadlineKeepsIsTheContracts() = runTest {
        for (c in cases("deadlineFormKept", 4)) {
            val i = c.input
            val answer = engine.deadlineFormKept(i.obj("item"), i.rows("people").map { it.text("id")!! }, i.rows("audits").map { it.text("id")!! })!!
            val expected = c.expected.jsonObject
            assertEquals(c.said, expected.rows("people").map { DeadlinePersonRow(it.text("id")!!, it.text("name")!!, it.text("subtitle")!!, it.flag("isLive")) }, answer.people)
            assertEquals(c.said, expected.obj("audit")?.let { it.text("id") to it.text("title") } ?: (null to ""), answer.auditId to answer.auditTitle)
            assertTrue(answer.people.all { it.subtitle == engine.textConstant("DEADLINE_KEPT_PERSON_SUBTITLE") })
        }
    }

    @Test fun onlyTheTypedTaxNumberChanges() = runTest {
        for (c in cases("sensitiveProfileChangeFields", 4)) {
            val i = c.input
            val changed = i.getValue("changed").jsonObject
            val answer = engine.sensitiveProfileChangeFields(
                i.obj("privateDoc"), i.obj("legacyUser"), changed["utrNumber"].words(), changed["vatNumber"].words(), i.text("updatedByUserId")!!,
            )
            val expected = c.expected.jsonObject
            assertEquals(c.said, if (expected.flag("ok")) SensitiveProfileWrite.Fields(expected.getValue("fields").jsonObject) else SensitiveProfileWrite.Refused(expected.text("error")!!), answer)
        }
    }

    @Test fun aSettingsPageSavesOnlyWhatWasChangedOnIt() = runTest {
        for (c in cases("settingsWithMyChanges", 5)) {
            val i = c.input
            val sets = (i["sets"] as? JsonArray)?.ids().orEmpty()
            assertEquals(c.said, c.expected, engine.settingsWithMyChanges(i.obj("opened"), i.getValue("stored").jsonObject, i.getValue("draft").jsonObject, sets))
        }
    }

    @Test fun whatHappensToWaitingChangesIsTheContracts() = runTest {
        for (c in cases("waitingChangesPlan", 6)) {
            val i = c.input
            val items = i.rows("items").map { WaitingChange(it.text("id")!!, it.text("organizationId").orEmpty(), it.text("userId").orEmpty(), it.number("keptSinceMs")?.toLong()) }
            val answer = engine.waitingChangesPlan(
                WaitingChangesMoment.entries.first { it.code == i.text("moment") }, items, i["userId"].words(), i["organizationId"].words(),
                (i["memberOrganizationIds"] as? JsonArray)?.ids(), i.number("nowMs")!!.toLong(),
            )
            val e = c.expected.jsonObject
            val expected = WaitingChangesPlan(
                e["send"].ids(), e["keep"].ids(), e["remove"].ids(), e.rows("notSent").map { WaitingChangeNotSent(it.text("id")!!, it.text("reason")!!) },
            )
            assertEquals(c.said, expected, answer)
        }
        val reasons = cases("waitingChangesPlan", 6).flatMap { it.expected.jsonObject.rows("notSent") }.map { it.text("reason") }.toSet()
        assertEquals("the reasons Not synced knows", setOf(OfflineSyncResultReason.WAITED_TOO_LONG, OfflineSyncResultReason.LEFT_COMPANY), reasons)
    }

    @Test fun whatTheSignInPageSaysIsTheContracts() = runTest {
        for (c in cases("waitingChangesKeptText", 3)) {
            assertEquals(c.said, TextOrNone(c.expected.words()), engine.waitingChangesKeptText(c.getValue("input").jsonPrimitive.content.toInt()))
        }
        assertEquals(30, engine.keptOnDeviceDays())
    }

    /** The two new reasons on the Not synced page. */
    @Test fun theNotSyncedPageHasWordsForWhatWaitedTooLongAndACompanyTheyLeft() = runTest {
        val c = cases("offlineSyncResultRows", 1).last { it.getValue("input").jsonArray.any { row -> row.jsonObject.text("reason") == OfflineSyncResultReason.WAITED_TOO_LONG } }
        val rows = engine.offlineSyncResultRows(c.getValue("input").jsonArray.map { it.jsonObject }, "Europe/London", openOrganizationId = null)!!
        assertEquals(c.expected.jsonArray.map { it.jsonObject.text("detail") }, rows.map { it.detail })
        assertEquals(c.expected.jsonArray.map { it.jsonObject.text("title") }, rows.map { it.title })
    }

    /** A change that is no booking: the sync list's title where a booking has its place, and a leave request's first day. */
    @Test fun theNotSyncedPageNamesAChangeThatIsNoBooking() = runTest {
        fun row(id: String, vararg attempted: Pair<String, String>) = JsonObject(mapOf(
            "id" to JsonPrimitive(id), "kind" to JsonPrimitive("edit"), "reason" to JsonPrimitive(OfflineSyncResultReason.WAITED_TOO_LONG),
            "attempted" to JsonObject(attempted.associate { (key, value) -> key to JsonPrimitive(value) }),
        ))
        val rows = engine.offlineSyncResultRows(
            listOf(row("a", "dayKey" to "2027-01-05", "place" to "Annual leave request"), row("b", "place" to "My profile")), "Europe/London", openOrganizationId = null,
        )!!
        assertEquals(listOf("You tried to change Tue 5 Jan · Annual leave request", "You tried to change My profile"), rows.map { it.title })
        assertEquals(listOf("2027-01-05", null), rows.map { it.dayKey })
    }

    @Test fun whetherAKeptChangeIsStillSentIsTheContracts() = runTest {
        for (c in cases("keptChangeDecision", 9)) {
            val i = c.input
            val before = when (val b = i["before"]) {
                null -> KeptBefore.Unknown
                is JsonNull -> KeptBefore.NewRecord
                else -> KeptBefore.Known(b.jsonObject)
            }
            val expected = when (c.expected.words()) {
                "send" -> KeptChangeDecision.SEND
                "alreadySaved" -> KeptChangeDecision.ALREADY_SAVED
                "refuseChanged" -> KeptChangeDecision.REFUSE_CHANGED
                "gone" -> KeptChangeDecision.GONE
                else -> null
            }
            assertEquals(c.said, expected, engine.keptChangeDecision(before, i.getValue("after").jsonObject, i.obj("live"), i.flag("tombstoned")))
        }
    }

    @Test fun whatResendInvitationDoesIsTheContracts() = runTest {
        fun JsonObject.stored() = StoredRow(text("id")!!, getValue("data").jsonObject)
        for (c in cases("resendInvitationPlan", 11)) {
            val i = c.input
            val answer = engine.resendInvitationPlan(
                i.rows("invitations").map { it.stored() }, i.flag("seesAll"), i.flag("everythingRead"), i.obj("person")?.stored(), i.rows("accounts").map { it.stored() },
                i.text("organizationId")!!, i.text("invitedBy")!!, i.number("createdAt")!!.toLong(),
            )
            val e = c.expected.jsonObject
            val expected = when (e.text("action")) {
                "resend" -> ResendInvitationPlan.Resend(e.getValue("invitation").jsonObject)
                "create" -> ResendInvitationPlan.Create(e.getValue("fields").jsonObject)
                else -> ResendInvitationPlan.Refuse(e.text("reason")!!, e.text("message")!!)
            }
            assertEquals(c.said, expected, answer)
        }
        val refusals = engine.constant("RESEND_INVITATION_REFUSALS").valueOrNull()!!.jsonObject
        assertTrue("${refusals.keys}", refusals.keys.containsAll(listOf("joined", "gone", "mayBeOpen", "unread", "noLevel")))
        for (reason in listOf("joined", "invalid")) assertEquals(reason, refusals.getValue(reason).words(), engine.resendInvitationRefusal(reason))
    }

    @Test fun whatIsSaidOfTheNewInvitationIsTheContracts() = runTest {
        for (c in cases("newInvitationMessage", 4)) {
            assertEquals(c.said, TextOrNone(c.expected.words()), engine.newInvitationMessage(c.getValue("input").jsonPrimitive.content))
        }
    }
}
