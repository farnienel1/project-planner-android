package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OutboxReplayer
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.LinkedRowActor
import us.projectplanner.android.rulebook.SensitiveProfileWrite
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.linkedRosterRowProfileFields
import us.projectplanner.android.rulebook.myWorksPicksPath
import us.projectplanner.android.rulebook.myWorksPicksWriteFields
import us.projectplanner.android.rulebook.notificationInboxQueryPlan
import us.projectplanner.android.rulebook.parseOperatives
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.sensitiveProfileDocPath
import us.projectplanner.android.rulebook.sensitiveProfileWriteFields
import us.projectplanner.android.rulebook.userNotificationPreferenceFieldPatch
import us.projectplanner.android.rulebook.userProfileWriteFields
import us.projectplanner.android.rulebook.text
import kotlinx.coroutines.Dispatchers

/**
 * The signed-in person's own writes against **web's real security rules** on the Firebase emulator (owner answer Q7:
 * web's `firestore.rules` read in place, never copied), each through the app's own class with the real rulebook:
 *
 * - [OwnAccountWriter]: My Profile's mobile number (`userProfileWriteFields`, iOS `UserStore.updateOwnMobileNumber`),
 *   My notifications' switches (`userNotificationPreferenceFieldPatch`, iOS `AppSettingsStore.updateNotifications`),
 *   both partial updates of `users/{uid}` with `writeMetadataFields(uid, 'android')`; the ⚙ My list
 *   (`myWorksPicksPath` / `myWorksPicksWriteFields`, iOS `FirebaseBackend.writeMyWorksPicks`) and the VAT / UTR
 *   (`sensitiveProfileDocPath` / `sensitiveProfileWriteFields`, iOS `UserStore.updateUserBillingProfile`), which web's
 *   rules allow only WITHOUT the write metadata (`worksListPicks/{uid}`: `projects`, `smallWorks`, `updatedAt`;
 *   `users/{uid}/private/taxIds`: its own four keys), as iOS and web write them; after the VAT / UTR, the old copies
 *   off `users/{uid}` ([TaxIdsSave], `SENSITIVE_PROFILE_FIELDS`), with the write metadata;
 * - [NotificationReadWriter]: `notificationReadWriteFields` (iOS `FirebaseBackend.markNotificationRead`), `{ isRead }`
 *   only (RULEBOOK §13);
 * - [LinkedRowCopier]: `linkedRosterRowFor` / `linkedRosterRowProfileFields` (iOS `UserStore.linkedRowCopy`), a partial
 *   update of the person's own Operatives row with the write metadata;
 * - [LegalPackWriter]: `legalPackAcceptanceWriteFields` (iOS `recordLegalPackAcceptance`).
 *
 * Each case shows the write is accepted for the person it belongs to, and that the same write is refused for someone
 * else: another person of the organisation, a manager, or an admin of another organisation. iOS's rules suite
 * (`app-tests/rules/firestore.rules.test.mjs`: the `users` self-escalate and update-dayRate probes, and the
 * `notifications` and `operatives` rows of `ORG_COLLECTIONS`) checks roles with placeholder bodies against iOS's own
 * rules copy; it has no case for these exact writes, `worksListPicks` or `taxIds`.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.OwnAccountRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class OwnAccountRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var admin: WriterRulesRig.Person
        private lateinit var manager: WriterRulesRig.Person
        /** The person whose own documents are written; an operative with an Operatives row. */
        private lateinit var me: WriterRulesRig.Person
        /** Another operative of the same organisation. */
        private lateinit var colleague: WriterRulesRig.Person
        /** An admin of another organisation. */
        private lateinit var outsider: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("own")
                val otherOrg = "org-own-other-${r.run}"
                r.organisation()
                r.organisation(otherOrg, "Another company")
                r.securitySwitchesOn()
                admin = r.person("ada", "admin")
                manager = r.person("mia", "manager")
                me = r.person("ollie", "operative")
                colleague = r.person("pat", "operative")
                outsider = r.person("xena", "admin", organizationId = otherOrg)
                rig = r
            }
        }
    }

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private val engine get() = TestEngine.engine
    private val online = MutableStateFlow(true)

    private fun ownAccount(who: WriterRulesRig.Person) =
        OwnAccountWriter(engine, rig().writer(who.db), OutboxStore(engine, MemoryOutboxFile(), Dispatchers.IO), online)

    private suspend fun storedUser(who: WriterRulesRig.Person, of: WriterRulesRig.Person = who): JsonObject =
        rig().stored(who.db, "users/${of.uid}")!!

    // MARK: - My Profile: mobile number

    @Test fun myMobileNumberIsSavedWithTheWriteMetadata() = runBlocking<Unit> {
        val r = rig()
        assertEquals(OwnSave.Saved, ownAccount(me).saveMobileNumber(r.session(me), storedUser(me), "07700 900123"))
        val stored = me.db.document("users/${me.uid}").get().await()
        assertEquals("07700 900123", stored.getString("mobileNumber"))
        assertEquals(me.uid, stored.getString("updatedBy"))
        assertEquals("android", stored.getString("updatedFrom"))
        assertTrue(stored.get("updatedAt") is Timestamp)
    }

    /**
     * The same partial update of MY `users` document, sent by a colleague, a manager, or another company's admin (each
     * with their own write metadata), is refused. Through the class too: a writer signed in as the colleague with my
     * session (the class only ever writes the session's own uid) is refused.
     */
    @Test fun someoneElseCannotSaveMyMobileNumber() = runBlocking<Unit> {
        val r = rig()
        val write = RulebookWrite.fromAnswer(engine.userProfileWriteFields(storedUser(me), JsonObject(mapOf("mobileNumber" to JsonPrimitive("07700 900999")))))!!
        for (who in listOf(colleague, manager, outsider)) {
            val result = r.writer(who.db).update("users/${me.uid}", write, who.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true)
            assertEquals(who.key, "permission-denied", (result as WriteResult.Failed).code)
        }
        val viaClass = ownAccount(colleague).saveMobileNumber(r.session(me), storedUser(me), "07700 900999")
        assertTrue("$viaClass", viaClass is OwnSave.Failed)
        assertFalse(me.db.document("users/${me.uid}").get().await().getString("mobileNumber") == "07700 900999")
    }

    // MARK: - My notifications: switches

    @Test fun myNotificationSwitchesAreSavedAsDottedFields() = runBlocking<Unit> {
        val r = rig()
        val changed = mapOf("bookingClashes" to false, "overtime" to true)
        assertEquals(OwnSave.Saved, ownAccount(me).saveNotificationToggles(r.session(me), changed))
        val stored = me.db.document("users/${me.uid}").get().await()
        assertEquals(false, stored.get("notificationPreferences.bookingClashes"))
        assertEquals(true, stored.get("notificationPreferences.overtime"))
        assertEquals("android", stored.getString("updatedFrom"))
    }

    @Test fun aColleagueCannotChangeMyNotificationSwitches() = runBlocking<Unit> {
        val r = rig()
        val patch = engine.userNotificationPreferenceFieldPatch(mapOf("operativeCreated" to false))!!
        for (who in listOf(colleague, manager, outsider)) {
            val result = r.writer(who.db).update("users/${me.uid}", RulebookWrite(patch), who.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true)
            assertEquals(who.key, "permission-denied", (result as WriteResult.Failed).code)
        }
        assertNull(me.db.document("users/${me.uid}").get().await().get("notificationPreferences.operativeCreated"))
    }

    // MARK: - ⚙ My list

    @Test fun myListIsSavedWithoutWriteMetadata() = runBlocking<Unit> {
        val r = rig()
        assertEquals(OwnSave.Saved, ownAccount(manager).saveMyWorksPicks(r.session(manager), "projects", listOf("J-1", "J-2")))
        val stored = manager.db.document(engine.myWorksPicksPath(r.org, manager.uid)!!).get().await()
        assertEquals(listOf("J-1", "J-2"), stored.get("projects"))
        assertTrue(stored.get("updatedAt") is Timestamp)
        assertNull(stored.get("updatedBy"))
    }

    /**
     * Only the person writes their own list: the same set-merge into someone else's list is refused (an admin of the
     * company, another company's admin). And why the list carries no write metadata: with it, the rules refuse it.
     */
    @Test fun someoneElsesListAndTheListWithMetadataAreRefused() = runBlocking<Unit> {
        val r = rig()
        val path = engine.myWorksPicksPath(r.org, manager.uid)!!
        val fields = engine.myWorksPicksWriteFields("projects", listOf("J-9"))!!
        for (who in listOf(admin, outsider)) {
            val result = r.writer(who.db).setMerge(path, fields, who.uid, SyncWriteTrigger.USER_ACTION, withMetadata = false, serverTimeFields = listOf("updatedAt"))
            assertEquals(who.key, "permission-denied", (result as WriteResult.Failed).code)
        }
        val viaClass = ownAccount(admin).saveMyWorksPicks(r.session(manager), "projects", listOf("J-9"))
        assertTrue("$viaClass", viaClass is OwnSave.Failed)
        val withMetadata = r.writer(manager.db).setMerge(path, fields, manager.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true, serverTimeFields = listOf("updatedAt"))
        assertEquals("permission-denied", (withMetadata as WriteResult.Failed).code)
    }

    // MARK: - My Profile: VAT and UTR

    @Test fun myBillingDetailsAreSavedWholeWithoutWriteMetadata() = runBlocking<Unit> {
        val r = rig()
        assertEquals(OwnSave.Saved, ownAccount(me).saveBillingDetails(r.session(me), "GB123456789", "1234567890"))
        val stored = me.db.document(engine.sensitiveProfileDocPath(me.uid)!!).get().await()
        assertEquals("GB123456789", stored.getString("vatNumber"))
        assertEquals("1234567890", stored.getString("utrNumber"))
        assertEquals(me.uid, stored.getString("updatedByUserId"))
        assertTrue(stored.get("updatedAt") is Timestamp)
        assertNull(stored.get("updatedFrom"))
    }

    /**
     * A colleague cannot write my tax ids, even as `sensitiveProfileWriteFields` builds them for themself; nor can I
     * write them with the write metadata (the rules allow only the document's own keys).
     */
    @Test fun aColleaguesWriteAndAWriteWithMetadataAreRefused() = runBlocking<Unit> {
        val r = rig()
        val path = engine.sensitiveProfileDocPath(me.uid)!!
        val theirs = (engine.sensitiveProfileWriteFields("1", "2", colleague.uid) as SensitiveProfileWrite.Fields).fields
        val byColleague = r.writer(colleague.db).setDocument(path, theirs, colleague.uid, SyncWriteTrigger.USER_ACTION, withMetadata = false, serverTimeFields = listOf("updatedAt"))
        assertEquals("permission-denied", (byColleague as WriteResult.Failed).code)
        val viaClass = ownAccount(colleague).saveBillingDetails(r.session(me), "1", "2")
        assertTrue("$viaClass", viaClass is OwnSave.Failed)
        val mine = (engine.sensitiveProfileWriteFields("1", "2", me.uid) as SensitiveProfileWrite.Fields).fields
        val withMetadata = r.writer(me.db).setDocument(path, mine, me.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true, serverTimeFields = listOf("updatedAt"))
        assertEquals("permission-denied", (withMetadata as WriteResult.Failed).code)
    }

    /**
     * Known issue #718. An older app stored the numbers on `users/{uid}`, which colleagues may read: my save takes them off
     * after the private document. A colleague's phone sending that removal is refused.
     */
    @Test fun theOldCopiesOnMyUserDocumentGoWithMySave() = runBlocking<Unit> {
        val r = rig()
        fun older() = r.seed("users", me.uid, JsonObject(me.document + rigObj("utrNumber" to "111", "vatNumber" to "GB1")))
        older()
        val byColleague = TaxIdsSave(engine, r.writer(colleague.db), this).removeOldCopies(me.uid, colleague.uid, SyncWriteTrigger.USER_ACTION)
        assertEquals("permission-denied", (byColleague as WriteResult.Failed).code)
        assertEquals("GB1", me.db.document("users/${me.uid}").get().await().getString("vatNumber"))

        assertEquals(OwnSave.Saved, ownAccount(me).saveBillingDetails(r.session(me), "GB777", "777"))
        assertEquals("GB777", me.db.document(engine.sensitiveProfileDocPath(me.uid)!!).get().await().getString("vatNumber"))
        val user = me.db.document("users/${me.uid}").get().await()
        assertFalse(user.contains("utrNumber"))
        assertFalse(user.contains("vatNumber"))
        assertEquals("the rest of my document stays", me.email, user.getString("email"))
        assertEquals("android", user.getString("updatedFrom"))
    }

    /** The same offline: queued whole, then sent by the queue, the private document first. */
    @Test fun aQueuedSaveTakesTheOldCopiesOffWhenItIsSent() = runBlocking<Unit> {
        val r = rig()
        r.seed("users", me.uid, JsonObject(me.document + rigObj("utrNumber" to "111", "vatNumber" to "GB1")))
        val store = OutboxStore(engine, MemoryOutboxFile(), Dispatchers.IO)
        val (writer, sink) = r.recordingWriter(me.db)
        val offline = OwnAccountWriter(engine, writer, store, MutableStateFlow(false))
        assertEquals(OwnSave.Queued, offline.saveBillingDetails(r.session(me), "GB888", "888"))
        assertEquals("GB1", me.db.document("users/${me.uid}").get().await().getString("vatNumber"))

        assertEquals(1, OutboxReplayer(store, writer, engine, this).replay(me.uid).synced)
        assertEquals("users/${me.uid}" to null, sink.next())
        assertEquals("GB888", me.db.document(engine.sensitiveProfileDocPath(me.uid)!!).get().await().getString("vatNumber"))
        assertFalse(me.db.document("users/${me.uid}").get().await().contains("vatNumber"))
    }

    /**
     * What the pages' own read says (review of #718): nothing saved yet is the server's "none", my numbers once saved, and
     * for somebody the rules refuse, not read (never "none": the page would offer blank fields to type over).
     */
    @Test fun aRefusedReadOfTheTaxIdsIsNotReadAsNoneSaved() = runBlocking<Unit> {
        val r = rig()
        suspend fun read(by: WriterRulesRig.Person, of: WriterRulesRig.Person) = withTimeout(30_000) {
            taxIdsRead(engine, FirestorePlannedListener(by.db), of.uid).first { it != TaxIdsRead.NotRead(failed = false) }
        }
        assertEquals(TaxIdsRead.Read(null), read(colleague, colleague))
        assertEquals(OwnSave.Saved, ownAccount(me).saveBillingDetails(r.session(me), "GB555", "555"))
        for (who in listOf(me, admin)) assertEquals("GB555", (read(who, me) as TaxIdsRead.Read).document?.text("vatNumber"))
        for (who in listOf(colleague, manager, outsider)) assertEquals(who.key, TaxIdsRead.NotRead(failed = true), read(who, me))
    }

    // MARK: - Inbox: the newest 150

    /**
     * Known issue #719: the inbox's own query, from the app's own listener, under the security rules. Behind 150 newer
     * notices an old unread one is not read, so it cannot hold the bell's dot on. Each row's age is its number, in minutes.
     */
    @Test fun theInboxListensToMyNewest150() = runBlocking<Unit> {
        val r = rig()
        fun note(id: String, minutesOld: Long, isRead: Boolean) = r.seed("organizations/${r.org}/notifications", id, rigObj(
            "organizationId" to r.org, "userId" to manager.uid, "type" to "booking_created", "title" to id,
            "message" to "", "isRead" to isRead, "createdAt" to mapOf("__seconds" to 1_799_000_000L - minutesOld * 60),
        ))
        (1L..150L).forEach { note("new-$it", it, isRead = true) }
        note("march", 400_000, isRead = false)
        val rows = withTimeout(30_000) {
            FirestorePlannedListener(manager.db).listen(r.org, engine.notificationInboxQueryPlan(manager.uid)!!).first { !it.fromCache }
        }
        assertEquals(0, rows.failedSources)
        assertEquals((1..150).map { "new-$it" }, rows.documents.map { it.id })
    }

    // MARK: - Inbox: mark read

    /** One unread inbox row for [who]; its id. */
    private fun notification(who: WriterRulesRig.Person): String {
        val r = rig()
        val id = "n-" + java.util.UUID.randomUUID().toString().take(8)
        r.seed("organizations/${r.org}/notifications", id, rigObj(
            "organizationId" to r.org, "userId" to who.uid, "type" to "booking_created", "title" to "New booking",
            "message" to "You were booked", "isRead" to false, "createdAt" to mapOf("__seconds" to 1_799_000_000L),
        ))
        return id
    }

    /** Marks the row read through [NotificationReadWriter], waiting for the write it launches. */
    private suspend fun markRead(who: WriterRulesRig.Person, id: String): NotificationReadWriter.Result = coroutineScope {
        NotificationReadWriter(engine, rig().writer(who.db), online, this).markRead(rig().org, id, wasRead = false, uid = who.uid)
    }

    @Test fun iMarkMyNotificationRead() = runBlocking<Unit> {
        rig()
        val id = notification(me)
        assertEquals(NotificationReadWriter.Result.Sending, markRead(me, id))
        val stored = me.db.document("organizations/${rig().org}/notifications/$id").get().await()
        assertEquals(true, stored.getBoolean("isRead"))
        assertEquals("New booking", stored.getString("title"))
    }

    /**
     * A colleague's, a manager's or another company's phone sends the same `{ isRead: true }` for my row: the write is
     * sent (the recording sink hears the server) and refused with permission-denied; the row stays unread.
     */
    @Test fun someoneElseCannotMarkMyNotificationRead() = runBlocking<Unit> {
        rig()
        val id = notification(me)
        val path = "organizations/${rig().org}/notifications/$id"
        for (who in listOf(colleague, manager, outsider)) {
            val (writer, sink) = rig().recordingWriter(who.db)
            val result = coroutineScope { NotificationReadWriter(engine, writer, online, this).markRead(rig().org, id, wasRead = false, uid = who.uid) }
            assertEquals(NotificationReadWriter.Result.Sending, result)
            assertEquals(who.key, path to "permission-denied", sink.next())
            assertEquals(who.key, false, me.db.document(path).get().await().getBoolean("isRead"))
        }
    }

    // MARK: - My Profile → my Operatives row (linked row copy)

    /** My Operatives row (my email, as staff add it), the `userEmails` claim, and the copy's inputs as `AccountData` makes them. */
    private suspend fun linkedRow(): Pair<String, LinkedRowInputs> {
        val r = rig()
        val rowId = "row-" + java.util.UUID.randomUUID().toString().take(8)
        val row = rigObj("firstName" to "Ollie", "lastName" to "Tester", "email" to me.email, "isActive" to true, "phone" to "07000 000000")
        r.seed("organizations/${r.org}/operatives", rowId, row)
        r.seed("organizations/${r.org}/userEmails", me.email, rigObj("userId" to me.uid))
        val inputs = LinkedRowInputs(
            profile = engine.parseUserDocument(me.uid, storedUser(me), null, WriterRulesRig.ZONE)!!,
            roster = r.roster(),
            rows = engine.parseOperatives(listOf(StoredDocument(rowId, row)), WriterRulesRig.ZONE)!!,
            privatePay = true,
        )
        return rowId to inputs
    }

    @Test fun myNewNumberIsCopiedOntoMyOperativesRow() = runBlocking<Unit> {
        val r = rig()
        val (rowId, inputs) = linkedRow()
        val copier = LinkedRowCopier(engine, r.writer(me.db), FirestoreLinkedRowReads(engine, FirestoreDocumentReader(me.db)))
        assertEquals(LinkedRowCopyResult.Written(rowId), copier.copyOwnMobile(r.session(me), inputs, "07700 900456"))
        val stored = me.db.document("organizations/${r.org}/operatives/$rowId").get().await()
        assertEquals("07700 900456", stored.getString("phone"))
        assertEquals(me.uid, stored.getString("updatedBy"))
        assertEquals("android", stored.getString("updatedFrom"))
        assertTrue(stored.get("updatedAt") is Timestamp)
    }

    /** The same copy (`linkedRosterRowProfileFields`, actor self) onto my row from a colleague or another company: refused. */
    @Test fun someoneElseCannotCopyOntoMyOperativesRow() = runBlocking<Unit> {
        val r = rig()
        val (rowId, inputs) = linkedRow()
        val path = "organizations/${r.org}/operatives/$rowId"
        val profile = JsonObject(inputs.profile + ("mobileNumber" to JsonPrimitive("07700 900777")))
        val answer = engine.linkedRosterRowProfileFields(profile, r.stored(admin.db, path)!!, LinkedRowActor.SELF, privatePay = true, r.org, homeOrganizationOf(profile))
        val write = RulebookWrite.fromAnswer(answer)!!
        for (who in listOf(colleague, outsider)) {
            val result = r.writer(who.db).update(path, write, who.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true)
            assertEquals(who.key, "permission-denied", (result as WriteResult.Failed).code)
        }
        assertEquals("07000 000000", admin.db.document(path).get().await().getString("phone"))
    }

    // MARK: - Legal pack

    @Test fun iAcceptTheLegalPack() = runBlocking<Unit> {
        val r = rig()
        for (who in listOf(admin, me)) {
            val result = LegalPackWriter(engine, r.writer(who.db)).accept(who.uid, who.email, r.orgName, "2026-11-01", authorisedToBind = who == admin)
            assertEquals(who.key, LegalPackWriter.Result.Saved, result)
            val stored = who.db.document("users/${who.uid}").get().await()
            assertEquals("2026-11-01", stored.getString("legalPackVersion"))
            assertEquals(true, stored.getBoolean("policyAccepted"))
            assertTrue(stored.get("legalPackAcceptedAt") is Timestamp)
            assertEquals("android", stored.getString("updatedFrom"))
            assertEquals(who.uid, stored.getString("updatedBy"))
        }
    }

    /** Nobody accepts the terms for someone else: a colleague for me, another company's admin for our admin. */
    @Test fun nobodyAcceptsTheLegalPackForSomeoneElse() = runBlocking<Unit> {
        val r = rig()
        for ((who, forWhom) in listOf(colleague to me, outsider to admin, manager to me)) {
            val (writer, sink) = r.recordingWriter(who.db)
            val result = LegalPackWriter(engine, writer).accept(forWhom.uid, forWhom.email, r.orgName, "2099-01-01", authorisedToBind = false)
            assertTrue("${who.key} for ${forWhom.key}: $result", result is LegalPackWriter.Result.Failed)
            // The result carries only a message; the sink shows the server's code.
            assertEquals("${who.key} for ${forWhom.key}", "users/${forWhom.uid}" to "permission-denied", sink.next())
            assertFalse(admin.db.document("users/${forWhom.uid}").get().await().getString("legalPackVersion") == "2099-01-01")
        }
    }
}
