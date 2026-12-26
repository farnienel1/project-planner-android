package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The variation Tracker wrappers (VariationRules.kt "Tracker", parity A52) answer from the real packed rulebook (RULEBOOK
 * §22): the ids a job's variations are read under (`variationParentIdForms`), the page's (`isJobManager`, `canRenumberVariations`, `variationRenumberPlan`, `variationPinnedMoveText`), a new
 * order's and a changed number's (`variationRenumberConflict` … `variationNumberChangeTrackerWriteFields`), the tracker's
 * stamps (`variationTrackerWriteFields`) and its words. iOS twins: the `CanonicalBusinessEngine` functions of the same
 * names in `Rulebook+Variations.swift` (`variationTrackerUnlockOrderFields`, `variationTrackerRenumberedFields`).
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

    /** Older iPhone builds stored a job's id in capitals: those variations' numbers were issued too. */
    @Test fun aJobsVariationsMayBeStoredUnderItsOldIdForm() = runTest {
        val id = "3f2504e0-4f89-41d3-9a0c-0305e82c3301"
        assertEquals(listOf(id, id.uppercase()), engine.variationParentIdForms(id))
        assertEquals(listOf(id.uppercase()), engine.variationParentIdForms(id.uppercase()))
        assertEquals(listOf("job_42", "3F863A53-B439-57D0-8561-3C569837DB78"), engine.variationParentIdForms("job_42"))
        assertNull("no job id: nothing to ask for", engine.variationParentIdForms(" "))
    }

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
        assertEquals("a list, in order", listOf(false, true), engine.isJobManagerEach(
            json("""{"ids":["u1"],"email":"a@x.test"}"""), listOf(json("""{"managerIds":["u2"]}"""), job), emptyList(),
        ))
    }

    @Test fun thePlanKeepsTheStoredOrderAndLeavesRemovedOnesOut() = runTest {
        val plan = engine.variationRenumberPlan(rows, prefix = "VO-", padding = 3, orderLocked = false)!!
        assertEquals(
            listOf(
                VariationPlanRow("v1", "VO-001", "VO-001", changed = false, pinned = true, sequence = 1),
                VariationPlanRow("v2", "VO-002", "VO-002", changed = false, pinned = false, sequence = 2),
                VariationPlanRow("v4", "VO-004", "VO-004", changed = false, pinned = true, sequence = 3),
            ),
            plan.rows,
        )
        assertNull("no new order was asked for", plan.refused)
        // A locked order always says so, asked for a new one or not. Its rows are the same: the page shows them.
        val locked = engine.variationRenumberPlan(rows, prefix = "VO-", padding = 3, orderLocked = true)!!
        assertEquals("The order is locked. Unlock it in the tracker to move or renumber variations.", locked.refused)
        assertEquals(plan.rows, locked.rows)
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

    // MARK: - A new order (1.164.0)

    private val open = Json.parseToJsonElement(
        """[
          {"id":"v1","voNumber":"VO-001","status":"submitted","sequence":1},
          {"id":"v2","voNumber":"VO-002","status":"open","sequence":2},
          {"id":"v3","voNumber":"VO-003","status":"open","sequence":3}
        ]""",
    ).jsonArray.map { it.jsonObject }
    private val at = json("""{"seconds":1797861900,"nanoseconds":123000000}""")

    @Test fun aNewOrderGivesTheOpenOnesTheNumbersOfTheirPlaces() = runTest {
        val plan = engine.variationRenumberPlan(open, "VO-", 3, orderLocked = false, order = listOf("v3", "v2"))!!
        assertNull(plan.refused)
        assertEquals(listOf("v1" to "VO-001", "v3" to "VO-002", "v2" to "VO-003"), plan.rows.map { it.id to it.to })
        assertEquals(listOf(1, 2, 3), plan.rows.map { it.sequence })
        assertEquals(setOf("v2", "v3"), plan.changes.map { it.id }.toSet())
        assertNull(engine.variationRenumberMissingRefusal(plan.changes, listOf("v1", "v2", "v3"))!!.value)
        assertTrue(engine.variationRenumberMissingRefusal(plan.changes, listOf("v1", "v2"))!!.value!!.startsWith("VO-003 was saved by an older iPhone"))
        assertEquals("Saved: VO-003 → VO-002, VO-002 → VO-003.", engine.variationRenumberSavedMessage(plan.rows.filter { it.changed }.map { it.from to it.to }, copiesFailed = false))
    }

    @Test fun aLockedOrderAndAPinnedOneMovedAreRefused() = runTest {
        val locked = engine.variationRenumberPlan(open, "VO-", 3, orderLocked = true, order = listOf("v3", "v2"))!!
        assertEquals("The order is locked. Unlock it in the tracker to move or renumber variations.", locked.refused)
        val moved = engine.variationRenumberPlan(open, "VO-", 3, orderLocked = false, order = listOf("v2", "v1", "v3"))!!
        assertEquals(engine.textConstant(VariationTrackerText.PINNED_MESSAGE), moved.refused)
    }

    @Test fun aVariationChangedSinceIsAConflict() = runTest {
        assertEquals(false, engine.variationRenumberConflict(open, open.reversed()))
        assertEquals(true, engine.variationRenumberConflict(open, open.map { if (it.text("id") == "v2") JsonObject(it + ("status" to JsonPrimitive("submitted"))) else it }))
        assertEquals(true, engine.variationRenumberConflict(open, open.dropLast(1)))
    }

    @Test fun onlyAnOpenOnesOldLockIsStale() = runTest {
        val locked = open.map { JsonObject(it + ("voNumberLocked" to JsonPrimitive(true))) }
        assertEquals(listOf("v2", "v3"), engine.variationStaleNumberLocks(locked))
        assertEquals(emptyList<String>(), engine.variationStaleNumberLocks(open))
    }

    @Test fun aRenumberWritesTheNumberItsPlaceAndItsHistory() = runTest {
        assertEquals(
            json("""{"sequence":3,"voNumber":"VO-003","numberHistory":[{"from":"VO-002","to":"VO-003","at":$at,"byUid":"u1"}]}"""),
            engine.variationRenumberWriteFields(open[1], "VO-003", 3, at, "u1")!!.value,
        )
        assertNull(engine.variationRenumberWriteFields(open[1], "VO-002", 2, at, "u1")!!.value)
    }

    @Test fun theTrackersVersionGoesUpWithANewOrder() = runTest {
        assertEquals(json("""{"set":{"version":5},"remove":["lockedByUid"]}"""), engine.variationTrackerRenumberedFields(json("""{"version":4,"lockedByUid":"u9"}"""))!!.value)
    }

    // MARK: - Change number

    private suspend fun choice(typed: String, rows: List<JsonObject> = open, id: String = "v2", locked: Boolean = false, managesJob: Boolean = true) =
        engine.variationNumberChangeChoice(typed, id, rows, "VO-", 3, locked, json("""{"isManager":true}"""), managesJob)

    @Test fun aTypedNumberIsReadAsTheTrackerWritesIt() = runTest {
        for (typed in listOf("9", " vo9 ", "VO-009")) assertEquals(typed, VariationNumberChange.Allowed("VO-009", question = null), choice(typed))
        assertEquals(VariationNumberChange.Refused("VO-001 is already used on this job. Pick another number."), choice("1"))
        for (refused in listOf(choice(""), choice("2"), choice("abc"), choice("9", id = "v1"), choice("9", locked = true), choice("9", managesJob = false), choice("9", id = "gone"))) {
            assertTrue("$refused", refused is VariationNumberChange.Refused && refused.message.isNotBlank())
        }
    }

    @Test fun aNumberARemovedOneHadIsAskedAbout() = runTest {
        val removed = json("""{"id":"v9","voNumber":"VO-009","status":"open","sequence":9,"isDeleted":true}""")
        assertEquals(
            VariationNumberChange.Allowed("VO-009", "VO-009 belonged to a removed variation that was never sent to the client. Use VO-009 again for this variation?"),
            choice("9", open + removed),
        )
    }

    @Test fun aChangedNumberIsWrittenWithItsStamps() = runTest {
        val context = VariationNumberChangeContext(open, "VO-", 3)
        val write = engine.variationNumberChangeWriteFields(open[1], "v2", context, "VO-009", at, "u1")!!.value!!
        assertEquals("VO-009", write.set.text("voNumber"))
        assertEquals(json("""{"a":[{"from":"VO-002","to":"VO-009","at":$at,"byUid":"u1"}]}""")["a"], write.set["numberHistory"])
        assertEquals(listOf("u1", "u1", "android"), listOf("updatedByUid", "updatedBy", "updatedFrom").map { write.set.text(it) })
        assertEquals(false, write.clearStaleLockFirst)
        assertEquals(true, engine.variationNumberChangeWriteFields(JsonObject(open[1] + ("voNumberLocked" to JsonPrimitive(true))), "v2", context, "VO-009", at, "u1")!!.value!!.clearStaleLockFirst)
        assertNull("a submitted one keeps its number", engine.variationNumberChangeWriteFields(open[0], "v1", context, "VO-009", at, "u1")!!.value)
    }

    @Test fun aNumberChangeStampsOrCreatesTheTracker() = runTest {
        assertEquals(
            json("""{"set":{"version":5},"remove":[],"create":false}"""),
            engine.variationNumberChangeTrackerWriteFields(json("""{"version":4}"""), "j1", "project", "u1", at),
        )
        val created = engine.variationNumberChangeTrackerWriteFields(null, "j1", "smallWork", "u1", at)!!
        assertEquals(true, created.flag("create"))
        val set = created.getValue("set").jsonObject
        assertEquals(listOf("j1", "smallWork", "true", "u1", "VO-", "1"), listOf("parentId", "parentType", "enabled", "enabledByUid", "prefix", "version").map { set.getValue(it).jsonPrimitive.content })
        assertEquals(at, set["enabledAt"])
    }

    @Test fun theTrackersWords() = runTest {
        assertEquals("The order is locked. Unlock it in the tracker to move or renumber variations.", engine.textConstant(VariationTrackerText.ORDER_LOCKED_MESSAGE))
        assertEquals("Unlock order", engine.textConstant(VariationTrackerText.UNLOCK_ORDER_BUTTON_LABEL))
        assertEquals("Order unlocked. You can drag open variations again.", engine.textConstant(VariationTrackerText.ORDER_UNLOCKED_MESSAGE))
        assertEquals("Someone else changed the variations — reload", engine.textConstant(VariationTrackerText.STALE_MESSAGE))
        assertEquals("Submitted and closed variations keep their numbers. They cannot be moved.", engine.textConstant(VariationTrackerText.PINNED_MESSAGE))
        assertEquals("This variation was removed or has not loaded yet. Reload and try again.", engine.textConstant(VariationTrackerText.NUMBER_NOT_FOUND_MESSAGE))
        assertEquals("Reopen", engine.textConstant(VariationTrackerText.REOPEN_BUTTON_LABEL))
        assertEquals("Change number", engine.textConstant(VariationTrackerText.CHANGE_NUMBER_BUTTON_LABEL))
        assertEquals("Use it again", engine.textConstant(VariationTrackerText.USE_AGAIN_BUTTON_LABEL))
        assertEquals("Order saved. No numbers changed.", engine.variationRenumberSavedMessage(emptyList(), copiesFailed = false))
        // A job's log with no room left: everything else is saved, and this is said of it.
        val copiesFailed = "The copy older iPhone builds read did not all update — save again."
        assertEquals(copiesFailed, engine.textConstant(VariationTrackerText.COPIES_FAILED_TEXT))
        assertEquals("Order saved. No numbers changed. $copiesFailed", engine.variationRenumberSavedMessage(emptyList(), copiesFailed = true))
        assertEquals("Nothing was renumbered: No signal", engine.variationRenumberFailedMessage("No signal"))
        assertEquals("VO-003 is open again. Drag it to its new place.", engine.variationReopenedMessage("VO-003"))
        // Not in the offline matrix (iOS `UnlistedOfflineAction.renumberVariations`): online only.
        assertEquals(OfflineAvailability.ONLINE_ONLY, engine.offlineAvailability("variations.renumber"))
    }
}
