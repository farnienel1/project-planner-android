package us.projectplanner.android.data.push

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.DocumentRead
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.write.ArrayRemoveMarker
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.cannedWriteRules

/**
 * Saving and removing this phone's push token (parity A15, RULEBOOK §13 / P41) with a stand-in engine and sink. The
 * canned push rules copy web lib/canonical/pushTokens.ts for the cases used; the real rulebook is tested on the emulator
 * (core/rulebook PushTokenRulesTest).
 */
class PushTokenRegistrarTest {
    private class Memory : PushTokenMemory {
        val tokens = mutableMapOf<String, String>()
        override fun lastWrittenToken(uid: String): String? = tokens[uid]
        override fun recordWritten(token: String, uid: String) { tokens[uid] = token }
    }

    private fun text(e: JsonElement): String = (e as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()

    private val pushRules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "isPushTokenPlaceholderUserId" to { a ->
            JsonPrimitive(Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$", RegexOption.IGNORE_CASE).matches(text(a[0])))
        },
        "pushTokensReplacedBy" to { a ->
            val now = text(a[0]); val before = text(a[1])
            JsonArray(if (now.isNotEmpty() && before.isNotEmpty() && now != before) listOf(JsonPrimitive(before)) else emptyList())
        },
        "nextStoredPushTokens" to { a ->
            val current = text(a[1])
            val failed = a[2].jsonArray.map(::text).filter { it.isNotEmpty() }.toSet()
            val older = a[0].jsonArray.map(::text).filter { it.isNotEmpty() && it != current && it !in failed }.distinct()
            val keep = current.isNotEmpty() && current !in failed
            val room = 8 - if (keep) 1 else 0
            JsonArray(((if (keep) listOf(current) else emptyList()) + older.take(room)).map(::JsonPrimitive))
        },
        "pushTokensToRemoveOnSignOut" to { a -> JsonArray(listOf(a[0], a[1]).map(::text).filter { it.isNotEmpty() }.distinct().map(::JsonPrimitive)) },
        "pushTokenList" to { a ->
            val raw = a[0]
            val list = if (raw is JsonArray) raw.toList() else listOf(raw)
            JsonArray(list.map(::text).filter { it.isNotEmpty() }.distinct().map(::JsonPrimitive))
        },
        "WRITE_TIMINGS" to { _ -> JsonObject(mapOf("signOutCleanupSeconds" to JsonPrimitive(5))) },
    )

    private class Setup(
        val sink: FakeSink = FakeSink(),
        val memory: Memory = Memory(),
        var uid: String? = "authUid0000000000000000000a",
        var deviceToken: String? = "tokenNEW",
        rules: Map<String, (JsonArray) -> JsonElement>,
        reader: DocumentReader? = null,
    ) {
        val engine = CannedEngine(rules)
        val status = PushRegistrationStatus()
        val registrar = PushTokenRegistrar(
            engine = engine,
            writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000, authUid = { uid }),
            memory = memory,
            status = status,
            currentUid = { uid },
            deviceToken = { deviceToken },
            reader = reader,
            clock = { 42L },
        )
        val path get() = "users/$uid"
    }

    private fun setup(rules: Map<String, (JsonArray) -> JsonElement>? = null, reader: DocumentReader? = null) =
        Setup(rules = rules ?: (cannedWriteRules + pushRules), reader = reader)

    private fun stored(vararg tokens: String) = JsonObject(mapOf("pushTokens" to JsonArray(tokens.map(::JsonPrimitive))))

    @Test fun aNewTokenIsWrittenFirstWithItsTimeAndRemembered() = runTest {
        val s = setup()
        s.sink.docs[s.path] = stored("other")
        assertEquals(PushRegistration.Saved, s.registrar.register(" tokenNEW "))
        val (path, fields) = s.sink.committedMerges.single()
        assertEquals(s.path, path)
        assertEquals(listOf("tokenNEW", "other"), fields["pushTokens"])
        assertEquals("TIMESTAMP(42)", fields["pushTokenUpdatedAt"])
        assertEquals("android", fields["updatedFrom"])
        assertEquals("tokenNEW", s.memory.tokens[s.uid])
        assertEquals(42L, s.status.state.value.lastSavedAtMs)
    }

    @Test fun anUnchangedListWritesNothing() = runTest {
        val s = setup()
        s.sink.docs[s.path] = stored("tokenNEW", "other")
        assertEquals(PushRegistration.Unchanged, s.registrar.register("tokenNEW"))
        assertTrue(s.sink.committedMerges.isEmpty())
        assertEquals("tokenNEW", s.memory.tokens[s.uid])
    }

    @Test fun theTokenThisPhoneWroteBeforeIsDropped() = runTest {
        val s = setup()
        s.memory.tokens[s.uid!!] = "tokenOLD"
        s.sink.docs[s.path] = stored("tokenOLD", "laptop")
        assertEquals(PushRegistration.Saved, s.registrar.register("tokenNEW"))
        assertEquals(listOf("tokenNEW", "laptop"), s.sink.committedMerges.single().second["pushTokens"])
    }

    @Test fun aMissingUsersDocumentGetsTheList() = runTest {
        val s = setup()
        assertEquals(PushRegistration.Saved, s.registrar.register("tokenNEW"))
        assertEquals(listOf("tokenNEW"), s.sink.committedMerges.single().second["pushTokens"])
    }

    @Test fun aPlaceholderIdIsNeverWritten() = runTest {
        val s = setup()
        s.uid = "3f2504e0-4f89-11d3-9a0c-0305e82c3301"
        assertEquals(PushRegistration.PlaceholderRefused, s.registrar.register("tokenNEW"))
        assertEquals(0, s.sink.transactionRuns)
        assertTrue(s.memory.tokens.isEmpty())
    }

    @Test fun beforeSignInTheTokenIsHeldAndSavedOnSignIn() = runTest {
        val s = setup()
        s.uid = null
        assertEquals(PushRegistration.HeldUntilSignIn, s.registrar.register("tokenHELD"))
        assertEquals(0, s.sink.transactionRuns)
        s.uid = "authUid0000000000000000000a"
        s.deviceToken = null
        assertEquals(PushRegistration.Saved, s.registrar.reregisterIfAvailable())
        assertEquals(listOf("tokenHELD"), s.sink.committedMerges.single().second["pushTokens"])
    }

    @Test fun reregisterAsksFirebaseWhenNoTokenIsKnownAndDoesNothingSignedOut() = runTest {
        val s = setup()
        assertEquals(PushRegistration.Saved, s.registrar.reregisterIfAvailable())
        assertEquals("tokenNEW", s.status.state.value.latestToken)
        s.uid = null
        assertNull(s.registrar.reregisterIfAvailable())
    }

    @Test fun noRulebookAnswerWritesNothing() = runTest {
        val s = setup(rules = cannedWriteRules + pushRules - "nextStoredPushTokens")
        val outcome = s.registrar.register("tokenNEW")
        assertTrue(outcome is PushRegistration.Failed)
        assertTrue(s.sink.committedMerges.isEmpty())
        assertTrue(s.memory.tokens.isEmpty())
        assertEquals(PushTokenRegistrar.RULES_UNAVAILABLE, s.status.state.value.lastSaveError)
    }

    @Test fun signOutRemovesTheCurrentAndPreviousTokensFromTheOwnDocumentOnly() = runTest {
        val s = setup()
        s.sink.docs[s.path] = stored()
        s.registrar.register("tokenNEW")
        s.memory.tokens[s.uid!!] = "tokenOLD"
        s.registrar.removeBeforeSignOut(s.uid!!)
        val (path, fields) = s.sink.written.single()
        assertEquals(s.path, path)
        assertEquals(ArrayRemoveMarker(listOf("tokenNEW", "tokenOLD")), fields["pushTokens"])
        assertNull(s.status.state.value.lastSavedAtMs)
    }

    @Test fun signOutGoesOnWithoutAnAnswerOrAServer() = runTest {
        val noTimings = setup(rules = cannedWriteRules + pushRules - "WRITE_TIMINGS")
        noTimings.registrar.removeBeforeSignOut("authUid0000000000000000000a")
        assertTrue(noTimings.sink.written.isEmpty())

        val offline = setup()
        offline.sink.answerAtOnce = null // the server never answers
        offline.registrar.removeBeforeSignOut("authUid0000000000000000000a") // returns within the bounded wait
        assertEquals(1, offline.sink.written.size)
    }

    /**
     * Review M1: the person signs out offline (the removal stays queued), then signs in again. The save waits for the
     * queued removal to reach the server before it reads the list, so the token goes back on rather than being taken
     * away after the save.
     */
    @Test fun aSignInAfterAnOfflineSignOutSavesAfterTheQueuedRemovalLands() = runTest {
        val s = setup()
        s.sink.docs[s.path] = stored("tokenNEW")
        s.memory.tokens[s.uid!!] = "tokenNEW"
        s.status.recordToken("tokenNEW")
        s.sink.answerAtOnce = null // offline: the removal is handed over and held
        s.registrar.removeBeforeSignOut(s.uid!!)
        assertEquals(ArrayRemoveMarker(listOf("tokenNEW")), s.sink.written.single().second["pushTokens"])

        s.sink.answerAtOnce = Result.success(Unit) // back online, signed in again
        val save = async { s.registrar.reregisterIfAvailable() }
        runCurrent()
        assertTrue("the save waits for the queued removal", save.isActive)
        assertEquals(0, s.sink.transactionRuns)
        // The queued removal reaches the server.
        s.sink.docs[s.path] = stored()
        s.sink.deliverHeld()
        assertEquals(PushRegistration.Saved, save.await())
        assertEquals(listOf("tokenNEW"), s.sink.committedMerges.single().second["pushTokens"])
    }

    /** Review L4: a sign-out waits for a save in progress, so the save cannot put the token back after the removal. */
    @Test fun signOutWaitsForASaveInProgress() = runTest {
        val s = setup()
        s.sink.docs[s.path] = stored()
        s.sink.holdTransactions = true
        val save = async { s.registrar.register("tokenNEW") }
        runCurrent()
        val signOut = async { s.registrar.removeBeforeSignOut(s.uid!!) }
        runCurrent()
        assertTrue("no removal before the save ends", s.sink.written.isEmpty())
        s.sink.heldTransaction!!.invoke()
        assertEquals(PushRegistration.Saved, save.await())
        signOut.await()
        assertEquals(ArrayRemoveMarker(listOf("tokenNEW")), s.sink.written.single().second["pushTokens"])
    }

    @Test fun signOutWithNoTokenOnThisPhoneWritesNothing() = runTest {
        val s = setup()
        s.deviceToken = null
        s.registrar.removeBeforeSignOut("authUid0000000000000000000a")
        assertTrue(s.sink.written.isEmpty())
    }

    @Test fun savedOnAccountReadsTheServerCopyThroughTheRulebook() = runTest {
        val answer = CompletableDeferred<DocumentRead>()
        val reader = object : DocumentReader {
            override suspend fun serverThenCache(path: String) = error("server only")
            override suspend fun serverOnly(path: String): DocumentRead = answer.await()
        }
        val s = setup(reader = reader)
        s.status.recordToken("tokenNEW")
        answer.complete(DocumentRead.Found(mapOf("pushTokens" to listOf("x", " tokenNEW ")), fromCache = false))
        assertEquals(true, s.registrar.savedOnOwnAccount())
    }

    @Test fun savedOnAccountCannotTellOffline() = runTest {
        val reader = object : DocumentReader {
            override suspend fun serverThenCache(path: String) = error("server only")
            override suspend fun serverOnly(path: String): DocumentRead = DocumentRead.Failed(IllegalStateException("offline"))
        }
        val s = setup(reader = reader)
        s.status.recordToken("tokenNEW")
        assertNull(s.registrar.savedOnOwnAccount())
    }

    @Test fun theTokenSuffixShowsOnlySixCharacters() {
        assertEquals("…456789", PushRegistrationStatus.tokenSuffix("abc123456789"))
        assertEquals("", PushRegistrationStatus.tokenSuffix(null))
    }
}
