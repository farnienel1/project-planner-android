package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** The write discipline wrappers (WriteRules.kt) answer from the real packed rulebook. */
@RunWith(AndroidJUnit4::class)
class WriteRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun writeMetadataNamesTheUserAndAndroid() = runTest {
        assertEquals(
            JsonObject(mapOf("updatedBy" to JsonPrimitive("u1"), "updatedFrom" to JsonPrimitive("android"))),
            engine.writeMetadataFields("u1"),
        )
        assertNull(engine.writeMetadataFields("  "))
    }

    @Test fun onlyAUserActionOrItsReplayMayWrite() = runTest {
        assertEquals(true, engine.syncWriteAllowed(SyncWriteTrigger.USER_ACTION))
        assertEquals(true, engine.syncWriteAllowed(SyncWriteTrigger.OFFLINE_REPLAY))
        assertEquals(false, engine.syncWriteAllowed("launch"))
        assertEquals(false, engine.syncWriteAllowed("listenerSnapshot"))
    }

    @Test fun anEditOfAMissingDocumentIsRefusedACreateNever() = runTest {
        assertEquals(true, engine.editOfMissingDocumentIsRefused(isCreate = false, code = "not-found"))
        assertEquals(true, engine.editOfMissingDocumentIsRefused(isCreate = false, exists = false))
        assertEquals(false, engine.editOfMissingDocumentIsRefused(isCreate = false, code = "unavailable"))
        assertEquals(false, engine.editOfMissingDocumentIsRefused(isCreate = true, code = "not-found"))
    }

    @Test fun aRefusedReplayIsFinalForPermissionOrAMissingEdit() = runTest {
        assertEquals(true, engine.replayRefusedIsFinal("permission-denied", isCreate = true))
        assertEquals(true, engine.replayRefusedIsFinal("not-found", isCreate = false))
        assertEquals(false, engine.replayRefusedIsFinal("unavailable", isCreate = false))
    }

    @Test fun theEditOfMissingMessageIsExported() = runTest {
        assertEquals("This was deleted on another device.", engine.textConstant("EDIT_OF_MISSING_DOCUMENT_MESSAGE"))
    }

    /** P390: how often this phone reports that its user is active. */
    @Test fun lastActiveIsEvery15MinutesAndNeverTwiceIn2() = runTest {
        assertEquals(LastSeenTimings(intervalMillis = 900_000, minGapMillis = 120_000), engine.lastSeenTimings())
    }
}
