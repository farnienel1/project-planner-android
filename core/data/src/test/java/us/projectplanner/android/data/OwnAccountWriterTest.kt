package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.MemoryOutboxFile
import us.projectplanner.android.data.offline.OutboxReplayer
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.offline.RefusedReplay
import us.projectplanner.android.data.offline.ReplayReport
import us.projectplanner.android.data.offline.cannedOfflineRules
import us.projectplanner.android.data.offline.myListEntry
import us.projectplanner.android.data.offline.partial
import us.projectplanner.android.data.offline.partialEntry
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.cannedTaxNumberChange
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.SinkOp

/*
 * The own-account writes' routing with a stand-in engine (WriteFakes.kt, OutboxFakes.kt). The canned builders copy web
 * lib/canonical's answers for the cases used here only; the real rulebook is tested on the emulator
 * (core/rulebook OwnAccountRulesTest).
 */
class OwnAccountWriterTest {
    private val builders: Map<String, (JsonArray) -> JsonElement> = mapOf(
        // Only the changed field: `{ set, remove }`.
        "userProfileWriteFields" to { a ->
            val before = a[0].jsonObject["mobileNumber"]
            val next = a[1].jsonObject["mobileNumber"]
            when {
                next == before -> JsonObject(mapOf("set" to JsonObject(emptyMap()), "remove" to JsonArray(emptyList())))
                next is JsonNull -> JsonObject(mapOf("set" to JsonObject(emptyMap()), "remove" to JsonArray(listOf(JsonPrimitive("mobileNumber")))))
                else -> JsonObject(mapOf("set" to JsonObject(mapOf("mobileNumber" to next!!)), "remove" to JsonArray(emptyList())))
            }
        },
        "userNotificationPreferenceFieldPatch" to { a ->
            JsonObject(a[0].jsonObject.mapKeys { "notificationPreferences.${it.key}" })
        },
        "sensitiveProfileDocPath" to { a -> JsonPrimitive("users/${a[0].jsonPrimitive.content}/private/taxIds") },
        cannedTaxNumberChange,
        "SENSITIVE_PROFILE_FIELDS" to { _ -> JsonArray(listOf(JsonPrimitive("utrNumber"), JsonPrimitive("vatNumber"))) },
        "myWorksPicksPath" to { a -> JsonPrimitive("organizations/${a[0].jsonPrimitive.content}/worksListPicks/${a[1].jsonPrimitive.content}") },
        "myWorksPicksWriteFields" to { a -> JsonObject(mapOf(a[0].jsonPrimitive.content to a[1], "updatedAt" to JsonNull)) },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("You're offline. This needs the internet.") },
    )
    private val engine = CannedEngine(cannedOfflineRules + builders)
    private val sink = FakeSink()
    private val online = MutableStateFlow(true)
    private val file = MemoryOutboxFile()
    private val store = OutboxStore(engine, file, Dispatchers.Unconfined)
    private val session = Session(
        uid = "u1", email = "ann@example.com", organizationId = "o1", organizationName = "Acme", timeZone = "Europe/London",
        permissionLevel = "manager", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    private fun writer(e: CannedEngine = engine) =
        OwnAccountWriter(e, FirestoreWriter(e, sink, PendingWrites(), waitMillis = 1_000), store, online, now = { 5L }, newId = { "q1" })

    @Test fun aNewMobileNumberIsAPartialUpdateWithMetadata() = runTest {
        val stored = JsonObject(mapOf("mobileNumber" to JsonPrimitive("0700")))
        assertEquals(OwnSave.Saved, writer().saveMobileNumber(session, stored, "  07123 456789 "))
        val (path, fields) = sink.written.single()
        assertEquals("users/u1", path)
        assertEquals(
            mapOf("mobileNumber" to "07123 456789", "updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"),
            fields,
        )
        assertTrue(sink.sets.isEmpty())
    }

    /** Known issue #47 (3): a number the server confirms after the wait is heard, so its Operatives row follows it. */
    @Test fun aNumberConfirmedLateIsHeardOnce() = runTest {
        var heard = 0
        val stored = JsonObject(mapOf("mobileNumber" to JsonPrimitive("0700")))
        sink.answerAtOnce = null
        assertEquals(OwnSave.PendingSync, writer().saveMobileNumber(session, stored, "0711") { heard++ })
        assertEquals(0, heard)
        sink.finish!!(null)
        assertEquals(1, heard)
        // Refused late, or confirmed in time: nothing more to copy here.
        writer().saveMobileNumber(session, stored, "0712") { heard++ }
        sink.finish!!(Refusal("permission-denied"))
        sink.answerAtOnce = Result.success(Unit)
        assertEquals(OwnSave.Saved, writer().saveMobileNumber(session, stored, "0713") { heard++ })
        assertEquals(1, heard)
    }

    /**
     * The page said that the change waits for the server, which then refuses it: the app hears which one and why. Fails without the
     * cure: nobody was told, and the old value was there again.
     */
    @Test fun anOwnChangeRefusedLateIsTold() = runTest {
        val heard = mutableListOf<Triple<Session, String, String?>>()
        fun telling(e: CannedEngine = engine) = OwnAccountWriter(
            e, FirestoreWriter(e, sink, PendingWrites(), waitMillis = 1_000), store, online,
            lateScope = CoroutineScope(Dispatchers.Unconfined), lateRefused = { asked, change, why -> heard += Triple(asked, change, why) },
        )
        val saves = listOf<Pair<String, suspend (OwnAccountWriter) -> OwnSave>>(
            OwnAccountWriter.PROFILE_ACTION to { it.saveMobileNumber(session, JsonObject(emptyMap()), "0712") },
            // In a company that is not their own.
            OwnAccountWriter.PROFILE_ACTION to { it.saveMobileNumber(session, away, "0712", shownMobile = "0700") },
            OwnAccountWriter.TOGGLES_ACTION to { it.saveNotificationToggles(session, mapOf("bookedOntoJob" to true)) },
            OwnAccountWriter.MY_LIST_ACTION to { it.saveMyWorksPicks(session, "projects", listOf("j1")) },
        )
        for ((change, save) in saves) {
            heard.clear()
            sink.answerAtOnce = null
            assertEquals(change, OwnSave.PendingSync, save(telling()))
            sink.finish!!(null)
            assertEquals("$change, saved late", emptyList<Any>(), heard)
            assertEquals(change, OwnSave.PendingSync, save(telling()))
            assertEquals("$change, still waiting", emptyList<Any>(), heard)
            sink.finish!!(Refusal("permission-denied"))
            assertEquals(listOf(Triple(session, change, "The server refused it.")), heard)
            // Refused while the page waits: the page says it, and nothing else does.
            sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
            assertTrue(change, save(telling()) is OwnSave.Failed)
            assertEquals(change, 1, heard.size)
        }
        // Without the rulebook's answer it is told all the same, without its words.
        sink.answerAtOnce = null
        saves.last().second(telling(CannedEngine(engine.answers - "editOfMissingDocumentIsRefused")))
        sink.finish!!(Refusal("permission-denied"))
        assertEquals(Triple(session, OwnAccountWriter.MY_LIST_ACTION, null), heard.last())
    }

    @Test fun aBlankMobileNumberRemovesTheStoredOne() = runTest {
        val stored = JsonObject(mapOf("mobileNumber" to JsonPrimitive("0700")))
        writer().saveMobileNumber(session, stored, "   ")
        assertEquals("DELETE", sink.written.single().second["mobileNumber"])
    }

    @Test fun anUnchangedMobileNumberWritesNothing() = runTest {
        val stored = JsonObject(mapOf("mobileNumber" to JsonPrimitive("0700")))
        assertEquals(OwnSave.NothingToSave, writer().saveMobileNumber(session, stored, "0700"))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun offlineTheMobileNumberIsQueued() = runTest {
        online.value = false
        assertEquals(OwnSave.Queued, writer().saveMobileNumber(session, JsonObject(emptyMap()), "0712"))
        assertTrue(sink.written.isEmpty())
        val entry = store.entries.value.single()
        assertEquals(OwnAccountWriter.PROFILE_ACTION, entry.actionId)
        val p = entry.partial()
        assertEquals("users/u1", p.documentPath)
        assertEquals(mapOf("mobileNumber" to JsonPrimitive("0712")), p.set)
        assertTrue(p.withMetadata)
        assertFalse(p.replacesDocument)
    }

    @Test fun puttingBackTheStoredNumberOverAQueuedOneWritesItThroughTheQueue() = runTest {
        // Stored A, queued B (not sent yet), saved as A: A is written (not NothingToSave), queued so it merges over B.
        val stored = JsonObject(mapOf("mobileNumber" to JsonPrimitive("0700")))
        assertEquals(OwnSave.Queued, writer().saveMobileNumber(session, stored, "0700", queuedMobile = "0711"))
        assertTrue(sink.written.isEmpty())
        val p = store.entries.value.single().partial()
        assertEquals("users/u1", p.documentPath)
        assertEquals(mapOf("mobileNumber" to JsonPrimitive("0700")), p.set)
        assertTrue(p.withMetadata)
    }

    @Test fun aQueuedNumberSavedAgainWritesNothing() = runTest {
        val stored = JsonObject(mapOf("mobileNumber" to JsonPrimitive("0700")))
        assertEquals(OwnSave.NothingToSave, writer().saveMobileNumber(session, stored, "0711", queuedMobile = "0711"))
        assertTrue(store.entries.value.isEmpty())
    }

    private val away = JsonObject(mapOf("mobileNumber" to JsonPrimitive("THEIR COMPANY'S"), "homeOrganizationId" to JsonPrimitive("o2")))
    private val myRecord = "organizations/o1/memberDetails/u1"

    /** 1.195.0: in a company that is not their own the number is that company's own of them, compared with the one shown there. */
    @Test fun inAnotherCompanyTheNumberGoesOnThatCompanysRecord() = runTest {
        assertEquals(OwnSave.Saved, writer().saveMobileNumber(session, away, " 0712 ", shownMobile = "0700"))
        val op = sink.batches.single().single() as SinkOp.SetDoc
        assertEquals(myRecord to true, op.path to op.merge)
        assertEquals(mapOf("mobileNumber" to "0712", "updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME"), op.fields)
        writer().saveMobileNumber(session, away, "", shownMobile = "0700")
        assertEquals("DELETE", sink.written.last().second["mobileNumber"])
        assertEquals(OwnSave.NothingToSave, writer().saveMobileNumber(session, away, "0700", shownMobile = "0700"))
        assertTrue("never their account", sink.written.all { it.first == myRecord } && sink.written.size == 2)
    }

    /** Known issue #1612: a number waiting for one company does not hold back the one typed with a signal in another. */
    @Test fun aNumberWaitingForAnotherCompanyDoesNotHoldThisOneBack() = runTest {
        // Their own company is o2 ([away]): o1 and o3 keep their own number of them.
        for ((waiting, open, place) in listOf(Triple("o2", "o1", myRecord), Triple("o3", "o1", myRecord), Triple("o1", "o2", "users/u1"))) {
            sink.written.clear()
            store.enqueue(partialEntry(id = waiting, organizationId = waiting, set = mapOf("mobileNumber" to "0700")))
            assertEquals("$waiting, $open", OwnSave.Saved, writer().saveMobileNumber(session.copy(organizationId = open), away, "0712", shownMobile = "0701"))
            assertEquals("$waiting, $open", listOf(place), sink.written.map { it.first })
            store.remove(waiting)
        }
        // An account that names no company keeps one number for them all: the newer one waits behind the older.
        store.enqueue(partialEntry(id = "older", organizationId = "o2", set = mapOf("mobileNumber" to "0700")))
        val oneNumber = JsonObject(mapOf("mobileNumber" to JsonPrimitive("0701")))
        assertEquals(OwnSave.Queued, writer().saveMobileNumber(session, oneNumber, "0712"))
        assertEquals(listOf("older", "q1"), store.entries.value.map { it.id })
    }

    @Test fun aRefusedNumberThereOrNoAnswerIsNotSaved() = runTest {
        for (missing in listOf("detailsKeptHere", "memberDetailsWrites")) {
            assertEquals(missing, OwnSave.RulesUnavailable, writer(CannedEngine(engine.answers - missing)).saveMobileNumber(session, away, "0712", shownMobile = "0700"))
        }
        assertTrue(sink.written.isEmpty())
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        assertTrue(writer().saveMobileNumber(session, away, "0712", shownMobile = "0700") is OwnSave.Failed)
    }

    /** Typed without a signal: the change waits as it is, and is split when it is sent (OutboxReplayer). */
    @Test fun offlineInAnotherCompanyTheNumberIsQueuedAsTyped() = runTest {
        online.value = false
        assertEquals(OwnSave.Queued, writer().saveMobileNumber(session, away, "0712", shownMobile = "0700"))
        val waiting = store.entries.value.single().partial()
        assertEquals("users/u1", waiting.documentPath)
        assertEquals(mapOf("mobileNumber" to JsonPrimitive("0712")), waiting.set)
        assertEquals("compared with what this company had", JsonObject(mapOf("mobileNumber" to JsonPrimitive("0700"))), waiting.before)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun notificationSwitchesWriteOnlyTheChangedDottedFields() = runTest {
        assertEquals(OwnSave.Saved, writer().saveNotificationToggles(session, mapOf("bookedOntoJob" to true)))
        val (path, fields) = sink.written.single()
        assertEquals("users/u1", path)
        assertEquals(true, fields["notificationPreferences.bookedOntoJob"])
        assertEquals("android", fields["updatedFrom"])
    }

    @Test fun noChangedSwitchWritesNothing() = runTest {
        assertEquals(OwnSave.NothingToSave, writer().saveNotificationToggles(session, emptyMap()))
        assertTrue(sink.written.isEmpty())
    }

    private val taxIds = "users/u1/private/taxIds"

    /** Each time the private document was written, in order (always whole, in a transaction). */
    private val taxWrites get() = sink.committed.flatten().filter { it.first == taxIds }.map { it.second!! }

    @Test fun billingDetailsAreTheWholeDocumentWithServerTimeAndNoMetadata() = runTest {
        assertEquals(OwnSave.Saved, writer().saveBillingDetails(session, vatNumber = "GB123", utrNumber = ""))
        assertEquals(mapOf("utrNumber" to "", "vatNumber" to "GB123", "updatedByUserId" to "u1", "updatedAt" to "SERVER_TIME"), taxWrites.single())
        assertTrue("never a merge, nor a write of its own", sink.sets.isEmpty())
    }

    /** Point 43: an admin changed the UTR while My Profile was open; the VAT number typed here leaves theirs alone. */
    @Test fun onlyTheTypedNumberIsChanged() = runTest {
        sink.docs[taxIds] = JsonObject(mapOf("utrNumber" to JsonPrimitive("NEW-UTR"), "vatNumber" to JsonPrimitive("GB1")))
        assertEquals(OwnSave.Saved, writer().saveBillingDetails(session, vatNumber = "GB2", utrNumber = null, shownVat = "GB1", shownUtr = "OLD-UTR"))
        assertEquals("NEW-UTR" to "GB2", taxWrites.single().let { it["utrNumber"] to it["vatNumber"] })
        // The same for one queued without a signal: the number alone waits, and goes over what is stored when it is sent.
        online.value = false
        assertEquals(OwnSave.Queued, writer().saveBillingDetails(session, vatNumber = null, utrNumber = "", shownVat = "GB2", shownUtr = "NEW-UTR"))
        val waiting = store.entries.value.single().partial()
        assertEquals(JsonObject(mapOf("utrNumber" to JsonPrimitive(""))) to true, waiting.set to waiting.taxNumbersOnly)
        assertEquals("what the page showed goes with it", JsonObject(mapOf("utrNumber" to JsonPrimitive("NEW-UTR"))), waiting.before)
        sink.docs[taxIds] = JsonObject(mapOf("utrNumber" to JsonPrimitive("NEW-UTR"), "vatNumber" to JsonPrimitive("GB3")))
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertEquals("" to "GB3", taxWrites.last().let { it["utrNumber"] to it["vatNumber"] })
    }

    /** Nothing private yet: the number an older app left on the user document stays the person's. */
    @Test fun theOtherNumberComesFromTheOldCopyWhenNothingIsPrivateYet() = runTest {
        sink.docs["users/u1"] = JsonObject(mapOf("utrNumber" to JsonPrimitive("55")))
        assertEquals(OwnSave.Saved, writer().saveBillingDetails(session, vatNumber = "GB2", utrNumber = null))
        assertEquals("55" to "GB2", taxWrites.single().let { it["utrNumber"] to it["vatNumber"] })
    }

    // MARK: Known issue #718: the VAT and UTR an older app left on `users/{uid}` go after the private save, never before.

    private val oldCopiesOff = mapOf(
        "utrNumber" to "DELETE", "vatNumber" to "DELETE", "updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME",
    )

    @Test fun theOldCopiesAreRemovedAfterThePrivateSave() = runTest {
        sink.onUpdate = { assertEquals("the private document is there first", 1, taxWrites.size) }
        assertEquals(OwnSave.Saved, writer().saveBillingDetails(session, vatNumber = "GB123", utrNumber = "999"))
        assertEquals("users/u1" to oldCopiesOff, sink.written.single())
    }

    @Test fun aRefusedPrivateSaveRemovesNothing() = runTest {
        sink.transactionErrors += Refusal("permission-denied")
        val out = writer().saveBillingDetails(session, vatNumber = "GB123", utrNumber = "999")
        assertTrue("$out", out is OwnSave.Failed)
        assertTrue(taxWrites.isEmpty() && sink.written.isEmpty())
    }

    /** As web's `.catch(() => undefined)` and iOS's logged failure: the private document already wins on every read. */
    @Test fun aFailedRemovalIsStillSaved() = runTest {
        sink.onUpdate = { path -> if (path == "users/u1") sink.answerAtOnce = Result.failure(Refusal("unavailable")) }
        assertEquals(OwnSave.Saved, writer().saveBillingDetails(session, vatNumber = "GB123", utrNumber = "999"))
        assertEquals(1 to 1, taxWrites.size to sink.written.size)
    }

    /** A slow server: a save made over the stored numbers is never left pending. The old copies go only once it is confirmed. */
    @Test fun aSaveTheServerConfirmsLateRemovesTheOldCopiesThen() = runTest {
        sink.holdTransactions = true
        val saving = async { writer().saveBillingDetails(session, vatNumber = "GB123", utrNumber = "999") }
        testScheduler.runCurrent()
        assertTrue("nothing is removed while the private save is not confirmed", saving.isActive && sink.written.isEmpty())
        sink.heldTransaction!!()
        assertEquals(OwnSave.Saved, saving.await())
        assertEquals("users/u1" to oldCopiesOff, sink.written.single())
    }

    @Test fun aSaveTheServerRefusesLateRemovesNothing() = runTest {
        sink.holdTransactions = true
        sink.transactionErrors += Refusal("permission-denied")
        val saving = async { writer().saveBillingDetails(session, vatNumber = "GB123", utrNumber = "999") }
        testScheduler.runCurrent()
        sink.heldTransaction!!()
        assertTrue(saving.await() is OwnSave.Failed)
        assertTrue(taxWrites.isEmpty() && sink.written.isEmpty())
    }

    /** Offline: one queued change, and the queue sends the private document first, then removes the old copies. */
    @Test fun aQueuedSaveIsSentThenRemovesTheOldCopies() = runTest {
        online.value = false
        assertEquals(OwnSave.Queued, writer().saveBillingDetails(session, vatNumber = "GB123", utrNumber = "999"))
        assertEquals(1, store.entries.value.size)
        assertTrue(taxWrites.isEmpty() && sink.written.isEmpty())
        sink.onUpdate = { assertEquals("the private document is there first", 1, taxWrites.size) }
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertEquals("users/u1" to oldCopiesOff, sink.written.single())
        assertTrue(store.entries.value.isEmpty())
    }

    /**
     * Known issue #735: billing details queued without a signal, then newer ones saved online before the queue was sent.
     * The newer ones went straight to the server and the older ones were sent after them, so the older numbers won.
     */
    @Test fun newerBillingDetailsWaitBehindTheQueuedOnesSoTheOlderNeverWin() = runTest {
        online.value = false
        writer().saveBillingDetails(session, vatNumber = "GB-OLD", utrNumber = "111")
        online.value = true
        assertEquals(OwnSave.Queued, writer().saveBillingDetails(session, vatNumber = "GB-NEW", utrNumber = "222"))
        assertTrue(taxWrites.isEmpty())
        replayer().replay("u1")
        assertEquals("GB-NEW", taxWrites.single()["vatNumber"])
        assertEquals("222", taxWrites.single()["utrNumber"])
        assertTrue(store.entries.value.isEmpty())
        // Nothing waits any more: the next save goes straight to the server.
        assertEquals(OwnSave.Saved, writer().saveBillingDetails(session, vatNumber = "GB-3", utrNumber = "333"))
        assertEquals("GB-3", taxWrites.last()["vatNumber"])
    }

    /** The same for a notification switch turned on without a signal and off again with one. */
    @Test fun aNewerSwitchWaitsBehindTheQueuedOne() = runTest {
        online.value = false
        writer().saveNotificationToggles(session, mapOf("bookedOntoJob" to true))
        online.value = true
        assertEquals(OwnSave.Queued, writer().saveNotificationToggles(session, mapOf("bookedOntoJob" to false)))
        assertTrue(sink.written.isEmpty())
        replayer().replay("u1")
        assertEquals(false, sink.written.last().second["notificationPreferences.bookedOntoJob"])
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun aQueuedSaveThatIsRefusedRemovesNothing() = runTest {
        online.value = false
        writer().saveBillingDetails(session, vatNumber = "GB123", utrNumber = "999")
        sink.transactionErrors += Refusal("permission-denied")
        assertEquals(ReplayReport(0, 0, 1), replayer().replay("u1"))
        assertTrue(taxWrites.isEmpty() && sink.written.isEmpty())
    }

    @Test fun aQueuedSaveConfirmedLateRemovesTheOldCopiesOnlyForTheSameAccount() = runTest {
        for (stillSignedIn in listOf(true, false)) {
            sink.written.clear()
            online.value = false
            writer().saveBillingDetails(session, vatNumber = "GB123", utrNumber = "999")
            sink.holdTransactions = true
            val replayer = replayer()
            val pass = async { replayer.replay("u1") }
            testScheduler.runCurrent()
            assertTrue(sink.written.isEmpty())
            if (!stillSignedIn) replayer.signedIn("someone-else")
            sink.holdTransactions = false
            sink.heldTransaction!!()
            pass.await()
            assertEquals("signed in still: $stillSignedIn", if (stillSignedIn) 1 else 0, sink.written.size)
        }
    }

    /** The private change has gone: a removal that fails never puts it back in the queue. */
    @Test fun aFailedRemovalNeverPutsTheQueuedSaveBack() = runTest {
        online.value = false
        writer().saveBillingDetails(session, vatNumber = "GB123", utrNumber = "999")
        sink.onUpdate = { path -> if (path == "users/u1") sink.answerAtOnce = Result.failure(Refusal("unavailable")) }
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertEquals(1 to 1, taxWrites.size to sink.written.size)
        assertTrue(store.entries.value.isEmpty())
    }

    @Test fun aTooLongValueIsRefusedByTheRulebookAndNothingIsWritten() = runTest {
        assertEquals(OwnSave.Invalid("too_long"), writer().saveBillingDetails(session, vatNumber = "1".repeat(21), utrNumber = ""))
        assertTrue(sink.written.isEmpty() && taxWrites.isEmpty())
    }

    @Test fun offlineBillingDetailsAreQueued() = runTest {
        online.value = false
        assertEquals(OwnSave.Queued, writer().saveBillingDetails(session, vatNumber = "GB123", utrNumber = "12345"))
        val p = store.entries.value.single().partial()
        assertEquals("users/u1/private/taxIds", p.documentPath)
        assertTrue(p.replacesDocument)
        assertFalse(p.withMetadata)
        assertEquals(listOf("updatedAt"), p.serverTimeFields)
    }

    @Test fun myListIsSetMergedWithServerTimeAndNoMetadata() = runTest {
        assertEquals(OwnSave.Saved, writer().saveMyWorksPicks(session, "projects", listOf("j1", "j2")))
        val (path, fields, merge) = sink.sets.single()
        assertEquals("organizations/o1/worksListPicks/u1", path)
        assertTrue(merge)
        assertEquals(setOf("projects", "updatedAt"), fields.keys)
        assertEquals("SERVER_TIME", fields["updatedAt"])
    }

    /**
     * 1.124.0 (P59): `offlineAvailability("works.my_list")` is `allowedOffline`, so offline the Save is queued as a
     * set-merge of the builder's fields, server-time `updatedAt`, no metadata, and nothing reaches Firestore yet.
     */
    @Test fun offlineMyListIsQueuedAsASetMerge() = runTest {
        online.value = false
        assertEquals(OwnSave.Queued, writer().saveMyWorksPicks(session, "projects", listOf("j1")))
        assertTrue(sink.sets.isEmpty())
        assertTrue(sink.written.isEmpty())
        val entry = store.entries.value.single()
        assertEquals(OwnAccountWriter.MY_LIST_ACTION, entry.actionId)
        assertEquals("o1", entry.organizationId)
        assertEquals("u1", entry.userId)
        val p = entry.partial()
        assertEquals("organizations/o1/worksListPicks/u1", p.documentPath)
        assertEquals(setOf("projects", "updatedAt"), p.set.keys)
        assertEquals(JsonArray(listOf(JsonPrimitive("j1"))), p.set["projects"])
        assertTrue(p.mergesDocument)
        assertFalse(p.replacesDocument)
        assertFalse(p.withMetadata)
        assertEquals(listOf("updatedAt"), p.serverTimeFields)
    }

    /** The ⚙ picker closes on this call: once, when Firestore or the queue holds the list, and never when nothing does. */
    @Test fun myListSaysWhenItWasHandedOver() = runTest {
        var handed = 0
        writer().saveMyWorksPicks(session, "projects", listOf("j1")) { handed++ }
        assertEquals(1, handed)
        online.value = false
        writer().saveMyWorksPicks(session, "projects", listOf("j2")) { handed++ }
        assertEquals(2, handed)
        assertEquals(OwnSave.RulesUnavailable, writer(CannedEngine(cannedOfflineRules)).saveMyWorksPicks(session, "projects", listOf("j3")) { handed++ })
        assertEquals(2, handed)
    }

    /** The rulebook decides: with `works.my_list` online only, nothing is queued or written. */
    @Test fun offlineMyListIsRefusedWhenTheRulebookSaysOnlineOnly() = runTest {
        online.value = false
        val onlineOnly = CannedEngine(cannedOfflineRules + builders + ("offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") }))
        val s = OutboxStore(onlineOnly, MemoryOutboxFile(), Dispatchers.Unconfined)
        val w = OwnAccountWriter(onlineOnly, FirestoreWriter(onlineOnly, sink, PendingWrites(), waitMillis = 1_000), s, online)
        assertEquals(OwnSave.OnlineOnly("You're offline. This needs the internet."), w.saveMyWorksPicks(session, "projects", listOf("j1")))
        assertTrue(s.entries.value.isEmpty())
        assertTrue(sink.sets.isEmpty())
    }

    /** Two offline saves (one per kind) join into one queued set-merge; the list shows both until they are sent. */
    @Test fun queuedMyListsJoinAndAreShownUntilSent() = runTest {
        online.value = false
        val w = writer()
        assertNull(w.queuedMyWorksPicks(session).first())
        w.saveMyWorksPicks(session, "projects", listOf("j1"))
        w.saveMyWorksPicks(session, "smallWorks", listOf("s1"))
        w.saveMyWorksPicks(session, "projects", listOf("j2"))
        assertTrue(store.entries.value.single().partial().mergesDocument)
        assertEquals(
            JsonObject(mapOf("projects" to JsonArray(listOf(JsonPrimitive("j2"))), "smallWorks" to JsonArray(listOf(JsonPrimitive("s1"))))),
            w.queuedMyWorksPicks(session).first(),
        )
        // Another account's or another organisation's queued list is never shown here.
        val other = session.copy(organizationId = "o2")
        assertNull(w.queuedMyWorksPicks(other).first())
        store.remove(store.entries.value.single().id)
        assertNull(w.queuedMyWorksPicks(session).first())
    }

    private fun TestScope.replayer() =
        OutboxReplayer(store, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), engine, backgroundScope) { 42L }

    private fun projectsOf(fields: Map<String, Any?>) = fields["projects"]

    /**
     * Review M1, order 1: a My list queued offline, then a newer one saved online before it was sent. The online save
     * joins the queued one (later wins), so the older list is never sent over the newer one.
     */
    @Test fun anOnlineSaveWithAQueuedMyListJoinsTheQueue() = runTest {
        online.value = false
        writer().saveMyWorksPicks(session, "projects", listOf("old"))
        online.value = true
        assertEquals(OwnSave.Queued, writer().saveMyWorksPicks(session, "projects", listOf("new")))
        assertTrue(sink.sets.isEmpty())
        assertEquals(JsonArray(listOf(JsonPrimitive("new"))), store.entries.value.single().partial().set["projects"])
        assertEquals(ReplayReport(1, 0, 0), replayer().replay("u1"))
        assertEquals(listOf(listOf("new")), sink.sets.map { projectsOf(it.second) })
        assertTrue(store.entries.value.isEmpty())
    }

    private val newList = JsonArray(listOf(JsonPrimitive("new")))

    /** Replays the queue once it holds the newer list, as [OutboxSync] starts a pass when a change is queued. */
    private fun TestScope.replayOnceQueued() {
        val r = replayer()
        backgroundScope.launch {
            store.entries.first { list -> list.any { it.partial().set["projects"] == newList } }
            r.replay("u1")
        }
    }

    /**
     * iOS waits for Firestore's answer (`MyWorksPicksSaveOutcome.run`): an online save that joined a queued My list
     * waits for the queue to send it, and is saved (the "saved" haptic, no Pending sync) once it has.
     */
    @Test fun anOnlineSaveThatJoinsTheQueueIsSavedOnceTheQueueSendsIt() = runTest {
        online.value = false
        writer().saveMyWorksPicks(session, "projects", listOf("old"))
        online.value = true
        replayOnceQueued()
        assertEquals(OwnSave.Saved, writer().saveMyWorksPicks(session, "projects", listOf("new")))
        assertEquals(listOf(listOf("new")), sink.sets.map { projectsOf(it.second) })
        assertTrue(store.entries.value.isEmpty())
    }

    /** The queue refused it for good: not sent (the queue's own refusal tells the person), never "saved". */
    @Test fun anOnlineSaveThatJoinsTheQueueAndIsRefusedIsNotSent() = runTest {
        online.value = false
        writer().saveMyWorksPicks(session, "projects", listOf("old"))
        online.value = true
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        replayOnceQueued()
        assertEquals(OwnSave.NotSent, writer().saveMyWorksPicks(session, "projects", listOf("new")))
        assertTrue(store.entries.value.isEmpty())
    }

    /**
     * Review M1, order 2: an older My list stopped at the try limit (it cannot be joined), then a newer one saved online.
     * The newer waits behind it, and after Retry both are sent in the order they were made: the newer one lands last.
     */
    @Test fun anOnlineSaveBehindAStuckMyListIsSentAfterIt() = runTest {
        store.enqueue(myListEntry(ids = listOf("old"), attempts = OutboxReplayer.MAX_ATTEMPTS, id = "stuck"))
        assertEquals(OwnSave.Queued, writer().saveMyWorksPicks(session, "projects", listOf("new")))
        assertTrue(sink.sets.isEmpty())
        assertEquals(2, store.entries.value.size)
        val r = replayer()
        assertEquals(ReplayReport(0, 0, 0, waiting = 2), r.replay("u1"))
        assertTrue(sink.sets.isEmpty())
        store.resetAttempts("stuck")
        assertEquals(ReplayReport(2, 0, 0), r.replay("u1"))
        assertEquals(listOf(listOf("old"), listOf("new")), sink.sets.map { projectsOf(it.second) })
    }

    /** With nothing queued, an online save is written straight away (unchanged). */
    @Test fun anOnlineSaveWithNothingQueuedIsWrittenAtOnce() = runTest {
        store.enqueue(partialEntry())
        assertEquals(OwnSave.Saved, writer().saveMyWorksPicks(session, "projects", listOf("j1")))
        assertEquals(1, sink.sets.size)
        assertEquals(1, store.entries.value.size)
    }

    /** Review L1: only this account's refused My list of this organisation and kind is told on the list. */
    @Test fun refusedMyListIsPickedByAccountOrganisationAndKind() = runTest {
        val projects = RefusedReplay(myListEntry(kind = "projects", id = "p"), null, 1L)
        val small = RefusedReplay(myListEntry(kind = "smallWorks", id = "s"), "No.", 1L)
        val otherOrg = RefusedReplay(
            myListEntry(path = "organizations/o2/worksListPicks/u1", organizationId = "o2", id = "o"), null, 1L,
        )
        val profile = RefusedReplay(partialEntry(id = "x"), null, 1L)
        val all = listOf(projects, small, otherOrg, profile)
        assertEquals(listOf(projects), writer().refusedMyList(all, session, "projects"))
        assertEquals(listOf(small), writer().refusedMyList(all, session, "smallWorks"))
    }

    @Test fun withoutABuilderAnswerNothingIsWritten() = runTest {
        val bare = CannedEngine(cannedOfflineRules)
        assertEquals(OwnSave.RulesUnavailable, writer(bare).saveMobileNumber(session, JsonObject(emptyMap()), "0712"))
        assertEquals(OwnSave.RulesUnavailable, writer(bare).saveNotificationToggles(session, mapOf("bookedOntoJob" to true)))
        assertEquals(OwnSave.RulesUnavailable, writer(bare).saveBillingDetails(session, "GB1", ""))
        assertEquals(OwnSave.RulesUnavailable, writer(bare).saveMyWorksPicks(session, "projects", emptyList()))
        assertTrue(sink.written.isEmpty())
    }

    // MARK: - A phone with no space left

    /** Each own save is a failed one (the page keeps what was typed), and My list's sheet is never told it was handed over. */
    @Test fun onAFullPhoneNoOwnChangeIsToldAsKept() = runTest {
        online.value = false
        file.full = true
        val notSaved = OwnSave.Failed("This change couldn't be sent.")
        assertEquals(notSaved, writer().saveMobileNumber(session, JsonObject(emptyMap()), "0712"))
        assertEquals(notSaved, writer().saveNotificationToggles(session, mapOf("bookedOntoJob" to true)))
        assertEquals(notSaved, writer().saveBillingDetails(session, vatNumber = "GB123", utrNumber = null))
        assertEquals(notSaved, writer().saveMyWorksPicks(session, "projects", listOf("j1")) { error("handed over") })
        assertTrue(store.entries.value.isEmpty())
        assertTrue(sink.written.isEmpty() && sink.sets.isEmpty())
    }

    /** With a signal, behind an older one that waits: written past it the older one would land last, so it is not saved. */
    @Test fun onAFullPhoneAnOnlineChangeBehindAWaitingOneIsNotSaved() = runTest {
        store.enqueue(partialEntry(id = "older", set = mapOf("mobileNumber" to "0700")))
        file.full = true
        assertEquals(OwnSave.Failed("This change couldn't be sent."), writer().saveMobileNumber(session, JsonObject(emptyMap()), "0712"))
        assertEquals(JsonPrimitive("0700"), store.entries.value.single().partial().set["mobileNumber"])
        assertTrue(sink.written.isEmpty())
    }
}
