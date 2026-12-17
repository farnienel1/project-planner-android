package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The variation Tracker wrappers (VariationRules.kt "Tracker", parity A52) answer from the real packed rulebook (RULEBOOK
 * §22): `isJobManager`, `canRenumberVariations`, `variationRenumberPlan`, `variationPinnedMoveText`,
 * `variationTrackerWriteFields(stored, { kind: 'unlockOrder' })` and the tracker's words. iOS twins: the
 * `CanonicalBusinessEngine` functions of the same names in `Rulebook+Variations.swift` (`variationTrackerUnlockOrderFields`
 * for the unlock). Expected values are what the packed `canonical-business.js` 1.125.0 answered under node (16 Dec).
 */
@RunWith(AndroidJUnit4::class)
class VariationTrackerRulesTest {
    private val engine get() = TestEngine.engine

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val rows = Json.parseToJsonElement(
        """[
          {"id":"v1","voNumber":"VO-001","status":"submitted","sequence":1,"heading":"Extra socket"},
          {"id":"v2","voNumber":"VO-002","status":"open","sequence":2,"heading":""},
          {"id":"v3","voNumber":"VO-003","status":"open","sequence":3,"heading":"Gone","isDeleted":true},
          {"id":"v4","voNumber":"VO-004","status":"closed","sequence":4,"heading":"Skip"}
        ]""",
    ).jsonArray.map { it.jsonObject }

    @Test fun whoMayReorder() = runTest {
        assertEquals(true, engine.canRenumberVariations(json("""{"isManager":true}"""), managesJob = true))
        assertEquals(false, engine.canRenumberVariations(json("""{"isManager":true}"""), managesJob = false))
        assertEquals(true, engine.canRenumberVariations(json("""{"isAdmin":true}"""), managesJob = false))
        assertEquals(false, engine.canRenumberVariations(json("""{"isAdmin":true,"isOperativeMode":true}"""), managesJob = true))
    }

    @Test fun theJobsManagerIsFoundByIdOrNot() = runTest {
        val job = json("""{"managerIds":["u1"]}""")
        assertEquals(true, engine.isJobManager(json("""{"ids":["u1"],"email":"a@x.test"}"""), job, emptyList()))
        assertEquals(false, engine.isJobManager(json("""{"ids":["u2"],"email":"a@x.test"}"""), job, emptyList()))
    }

    @Test fun thePlanKeepsTheStoredOrderAndLeavesRemovedOnesOut() = runTest {
        val plan = engine.variationRenumberPlan(rows, prefix = "VO-", padding = 3, orderLocked = true)!!
        assertEquals(
            listOf(
                VariationPlanRow("v1", "VO-001", "VO-001", changed = false, pinned = true, sequence = 1),
                VariationPlanRow("v2", "VO-002", "VO-002", changed = false, pinned = false, sequence = 2),
                VariationPlanRow("v4", "VO-004", "VO-004", changed = false, pinned = true, sequence = 3),
            ),
            plan,
        )
    }

    @Test fun thePinnedWordsNameTheStatusAndWhoMayReopen() = runTest {
        assertEquals(
            listOf(
                "VO-001 is submitted and locked. Submitted and closed variations keep their numbers. They cannot be moved. An admin or a manager can reopen it.",
                "VO-004 is closed and locked. Submitted and closed variations keep their numbers. They cannot be moved. An admin or a manager can reopen it.",
            ),
            engine.variationPinnedMoveTextEach(listOf(rows[0], rows[3]), mayReopen = false),
        )
        assertEquals(
            listOf("VO-001 is submitted and locked. Submitted and closed variations keep their numbers. They cannot be moved. To move it, reopen it: change its status back to Open."),
            engine.variationPinnedMoveTextEach(listOf(rows[0]), mayReopen = true),
        )
    }

    @Test fun unlockClearsTheLockAndNothingElse() = runTest {
        val stored = json("""{"orderLocked":true,"orderLockedByUid":"u9","orderLockedByName":"Sam","orderLockedAt":5}""")
        assertEquals(
            json("""{"set":{"orderLocked":false},"remove":["orderLockedByUid","orderLockedByName","orderLockedAt"]}"""),
            engine.variationTrackerUnlockOrderFields(stored)!!.value,
        )
        assertNull(engine.variationTrackerUnlockOrderFields(json("""{"orderLocked":false}"""))!!.value)
        assertNull(engine.variationTrackerUnlockOrderFields(null)!!.value)
    }

    @Test fun theTrackersWords() = runTest {
        assertEquals("The order is locked. Unlock it in the tracker to move or renumber variations.", engine.textConstant(VariationTrackerText.ORDER_LOCKED_MESSAGE))
        assertEquals("Unlock order", engine.textConstant(VariationTrackerText.UNLOCK_ORDER_BUTTON_LABEL))
        assertEquals("Order unlocked. You can drag open variations again.", engine.textConstant(VariationTrackerText.ORDER_UNLOCKED_MESSAGE))
        // Not in the offline matrix (iOS `UnlistedOfflineAction.renumberVariations`): online only.
        assertEquals(OfflineAvailability.ONLINE_ONLY, engine.offlineAvailability("variations.renumber"))
    }
}
