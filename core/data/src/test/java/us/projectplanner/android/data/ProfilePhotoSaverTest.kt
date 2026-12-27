package us.projectplanner.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedUploadStalled
import us.projectplanner.android.data.write.cannedWriteRules
import java.io.File

/**
 * My Profile's photo change ([ProfilePhotoSaver], parity A18) against hand-canned rulebook answers copied from web
 * `lib/canonical/profilePhoto.ts` and `uploadPolicy.ts` for the cases used here: online only; the JPEG goes to
 * `profilePhotoStoragePath` after `uploadAllowed('profile_photo')`; then its download link is written on `users/{uid}`
 * as `profilePhotoWriteFields` says (partial update, server times, write metadata), in iOS's order. A failed upload
 * writes nothing. The real answers: core/rulebook `ProfilePhotoRulesTest`.
 */
class ProfilePhotoSaverTest {
    private class FakeStore : ObjectStore {
        val puts = mutableListOf<Pair<String, String>>()
        val deletes = mutableListOf<String>()
        var fail: Exception? = null
        /** True: a put never finishes (until cancelled). */
        var hang = false
        override suspend fun put(path: String, file: File, contentType: String) {
            fail?.let { throw it }
            if (hang) awaitCancellation()
            puts += path to contentType
        }
        override suspend fun delete(path: String) { deletes += path }
    }

    private val path = "organizations/org1/userProfiles/u1/profile.jpg"
    private val url = "https://firebasestorage.googleapis.com/v0/b/x/o/p?alt=media&token=t"
    private val tooLarge = "Profile photo is too large. It must be 2 MB or smaller."

    private fun answers(availability: String = "onlineOnly"): Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + cannedUploadStalled + mapOf<String, (JsonArray) -> JsonElement>(
        "offlineAvailability" to { _ -> JsonPrimitive(availability) },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("You're offline. This needs the internet.") },
        "UPLOAD_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "UPLOAD_DIMENSION_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "imageDimensionsFromHeader" to { _ -> JsonObject(mapOf("width" to JsonPrimitive(2560), "height" to JsonPrimitive(1920))) },
        "photoPrepareRefusal" to { a ->
            if (a[0].jsonObject["sizeBytes"]!!.jsonPrimitive.long > 40) {
                JsonObject(mapOf("reason" to JsonPrimitive("bytes"), "message" to JsonPrimitive("This photo is too large to prepare.")))
            } else JsonNull
        },
        "uploadAllowed" to { a ->
            val input = a[0].jsonObject
            when {
                input["kind"]!!.jsonPrimitive.content != "profile_photo" -> error("wrong kind")
                input["fileName"]!!.jsonPrimitive.content != "profile.jpg" -> error("wrong name")
                input["sizeBytes"]!!.jsonPrimitive.long > 20 -> JsonObject(mapOf("allowed" to JsonPrimitive(false), "reason" to JsonPrimitive("too_large"), "message" to JsonPrimitive(tooLarge)))
                else -> JsonObject(mapOf("allowed" to JsonPrimitive(true), "contentType" to JsonPrimitive("image/jpeg")))
            }
        },
        "uploadFileExtension" to { _ -> JsonPrimitive("jpg") },
        "profilePhotoStoragePath" to { a ->
            val org = a[0].jsonPrimitive.content
            val uid = a[1].jsonPrimitive.content
            JsonPrimitive(if (org.isBlank() || uid.isBlank()) "" else "organizations/$org/userProfiles/$uid/profile.jpg")
        },
        "profilePhotoWriteFields" to { a ->
            val value = a[0].jsonPrimitive.content.trim()
            JsonObject(mapOf(
                "set" to JsonObject(if (value.isEmpty()) emptyMap() else mapOf("profilePhotoURL" to JsonPrimitive(value))),
                "remove" to JsonArray(if (value.isEmpty()) listOf(JsonPrimitive("profilePhotoURL")) else emptyList()),
                "serverTimeFields" to JsonArray(listOf(JsonPrimitive("profilePhotoUpdatedAt"), JsonPrimitive("updatedAt"))),
                "withWriteMetadata" to JsonPrimitive(true),
            ))
        },
    )

    private val session = Session(
        uid = "u1", email = "ann@example.test", organizationId = "org1", organizationName = "Acme", timeZone = "Europe/London",
        permissionLevel = "operative", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )
    private val sink = FakeSink()
    private val store = FakeStore()
    private val online = MutableStateFlow(true)
    private val linksAsked = mutableListOf<String>()
    private var linkFails = false
    private var linkHangs = false

    private fun saver(engine: CannedEngine = CannedEngine(answers())) = ProfilePhotoSaver(
        engine,
        FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000, serverAnswerMillis = 1_000),
        StorageUploader(engine, store, Dispatchers.Unconfined),
        FileLinks { p ->
            linksAsked += p
            if (linkHangs) awaitCancellation()
            if (linkFails) throw IllegalStateException("Object does not exist") else url
        },
        OfflineGate(engine),
        online,
    )

    private fun jpeg(size: Int = 10): File = File.createTempFile("profile", ".jpg").apply {
        deleteOnExit()
        writeBytes(ByteArray(size) { if (it == 0) 0xFF.toByte() else 1 })
    }

    /** Known issue #1549: given up after a minute with nothing sent. The photo there now has the same name, so nothing is deleted. */
    @Test fun aPhotoThatStandsStillIsGivenUpAndTheOldOneStays() = runTest {
        store.hang = true
        val outcome = withTimeoutOrNull(10 * 60_000L) { saver().save(session, jpeg()) }
        assertEquals(ProfilePhotoOutcome.Failed("profile.jpg stopped uploading. Check your connection and retry."), outcome)
        assertEquals("a minute after it stood still", 60_000L, testScheduler.currentTime)
        assertTrue(store.deletes.isEmpty() && linksAsked.isEmpty() && sink.written.isEmpty())
    }

    @Test fun thePhotoIsUploadedThenItsLinkIsWrittenAsTheRulebookSays() = runTest {
        assertEquals(ProfilePhotoOutcome.Saved, saver().save(session, jpeg()))
        assertEquals(listOf(path to "image/jpeg"), store.puts)
        assertEquals(listOf(path), linksAsked)
        val (doc, fields) = sink.written.single()
        assertEquals("users/u1", doc)
        assertEquals(
            mapOf(
                "profilePhotoURL" to url,
                "profilePhotoUpdatedAt" to "SERVER_TIME",
                "updatedAt" to "SERVER_TIME",
                "updatedBy" to "u1",
                "updatedFrom" to "android",
            ),
            fields,
        )
        assertTrue(sink.sets.isEmpty())
    }

    /** Edit user (parity A56): the photo and its link go to the person it is of; "changed by" stays the one who did it. */
    @Test fun anAdminChangesSomebodyElsesPhoto() = runTest {
        assertEquals(ProfilePhotoOutcome.Saved, saver().save(session, jpeg(), PhotoOwner("o1", JsonPrimitive("org1"), "Olly")))
        val theirs = "organizations/org1/userProfiles/o1/profile.jpg"
        assertEquals(listOf(theirs to "image/jpeg"), store.puts)
        assertEquals(listOf(theirs), linksAsked)
        val (doc, fields) = sink.written.single()
        assertEquals("users/o1", doc)
        assertEquals(url, fields["profilePhotoURL"])
        assertEquals("u1", fields["updatedBy"])
    }

    private val sam = PhotoOwner("o1", JsonPrimitive("org2"), "Sam")
    private val onTheRecord = mapOf(
        "profilePhotoURL" to url, "profilePhotoUpdatedAt" to "SERVER_TIME", "updatedAt" to "SERVER_TIME", "updatedBy" to "u1", "updatedFrom" to "android",
    )

    /** 1.195.0: an admin's photo of somebody of another company is this company's own of them; their account is not written. */
    @Test fun thePhotoOfAnotherCompanysPersonGoesOnThisCompanysRecord() = runTest {
        assertEquals(ProfilePhotoOutcome.Saved, saver().save(session.copy(permissionLevel = "admin"), jpeg(), sam))
        assertEquals(listOf("organizations/org1/userProfiles/o1/profile.jpg" to "image/jpeg"), store.puts)
        val op = sink.batches.single().single() as SinkOp.SetDoc
        assertEquals("organizations/org1/memberDetails/o1" to true, op.path to op.merge)
        assertEquals(onTheRecord, op.fields)
    }

    /** Edit user says who saves as an administrator (the company's creator too, whatever the session's level), as its own Save asks. */
    @Test fun editUsersOwnAnswerDecidesWhoSavesAsAnAdministrator() = runTest {
        assertEquals(ProfilePhotoOutcome.Saved, saver().save(session, jpeg(), sam.copy(byAdministrator = true)))
        assertEquals("organizations/org1/memberDetails/o1", (sink.batches.single().single() as SinkOp.SetDoc).path)
        assertEquals(
            ProfilePhotoOutcome.Refused("Change this in Sam's own company."),
            saver().save(session.copy(permissionLevel = "admin"), jpeg(), sam.copy(byAdministrator = false)),
        )
    }

    /** One who may not write that record: said before anything is uploaded. No answer: nothing either. */
    @Test fun whoMayNotChangeItHereIsRefusedBeforeItsUpload() = runTest {
        assertEquals(ProfilePhotoOutcome.Refused("Change this in Sam's own company."), saver().save(session, jpeg(), sam))
        for (missing in listOf("detailsKeptHere", "memberDetailsWrites", "homeCompanyEditRefusal")) {
            assertEquals(missing, ProfilePhotoOutcome.RulesUnavailable, saver(CannedEngine(answers() - missing)).save(session, jpeg(), sam))
        }
        assertTrue(store.puts.isEmpty() && sink.written.isEmpty())
    }

    @Test fun aRefusedRecordIsNotSaved() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        assertTrue(saver().save(session.copy(permissionLevel = "admin"), jpeg(), sam) is ProfilePhotoOutcome.Failed)
    }

    /** Their own photo, in any company: the session's copy names their own beside the open one. */
    @Test fun theirOwnPhotoIsChangedInAnyCompany() = runTest {
        val second = session.copy(
            user = JsonObject(mapOf("firstName" to JsonPrimitive("Ann"))),
            userDocument = JsonObject(mapOf("organizationId" to JsonPrimitive("org1"), "homeOrganizationId" to JsonPrimitive("org2"))),
        )
        assertEquals(PhotoOwner("u1", JsonPrimitive("org2"), "Ann"), PhotoOwner.self(second))
        assertEquals(ProfilePhotoOutcome.Saved, saver().save(second, jpeg()))
        // That company's own of them (1.195.0).
        assertEquals("organizations/org1/memberDetails/u1" to onTheRecord, sink.written.single())
    }

    /** Who may: §24's answer for that person's own photo path, asked as the viewer. No answer is never a yes. */
    @Test fun whoMayReplaceAPhotoIsAskedForItsPath() = runTest {
        val admin = JsonObject(mapOf("isAdmin" to JsonPrimitive(true)))
        val asked = mutableListOf<JsonObject>()
        val rules = answers() + mapOf<String, (JsonArray) -> JsonElement>("fileDeletePermission" to { a ->
            asked += a[0].jsonObject
            JsonObject(mapOf("allowed" to JsonPrimitive(a[0].jsonObject["viewerRole"] == admin)))
        })
        assertEquals(true, mayReplaceProfilePhoto(CannedEngine(rules), session, "o1", admin, 5))
        assertEquals(false, mayReplaceProfilePhoto(CannedEngine(rules), session, "o1", JsonObject(emptyMap()), 5))
        assertEquals("organizations/org1/userProfiles/o1/profile.jpg", asked.first()["storagePath"]!!.jsonPrimitive.content)
        assertEquals("u1", asked.first()["viewerUserId"]!!.jsonPrimitive.content)
        assertNull(mayReplaceProfilePhoto(CannedEngine(answers()), session, "o1", admin, 5))
    }

    @Test fun offlineNothingIsSentAndTheRulebooksWordsAreShown() = runTest {
        online.value = false
        assertEquals(ProfilePhotoOutcome.Offline("You're offline. This needs the internet."), saver().save(session, jpeg()))
        assertTrue(store.puts.isEmpty())
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aRefusedPhotoIsNotUploadedOrWritten() = runTest {
        assertEquals(ProfilePhotoOutcome.Refused(tooLarge), saver().save(session, jpeg(size = 30)))
        assertTrue(store.puts.isEmpty())
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aFailedUploadWritesNothing() = runTest {
        store.fail = IllegalStateException("User does not have permission to access this object.")
        assertEquals(ProfilePhotoOutcome.Failed("User does not have permission to access this object."), saver().save(session, jpeg()))
        assertTrue(linksAsked.isEmpty())
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aFailedLinkLeavesTheStoredPhotoAsItWas() = runTest {
        linkFails = true
        assertEquals(ProfilePhotoOutcome.Failed("Object does not exist"), saver().save(session, jpeg()))
        assertEquals(1, store.puts.size)
        assertTrue(store.deletes.isEmpty())
        assertTrue(sink.written.isEmpty())
    }

    /** Known issue #1748: the signal drops once the photo is up; Storage itself would go on trying for minutes. */
    @Test fun aLinkThatNeverComesIsGivenUp() = runTest {
        linkHangs = true
        // Beside the test: the save cannot be stopped by then, so a link without a limit would hold the test up for ever.
        val saving = backgroundScope.async { saver().save(session, jpeg()) }
        testScheduler.advanceTimeBy(15_000)
        assertFalse(saving.isCompleted)
        testScheduler.runCurrent()
        assertTrue("after 15 seconds", saving.isCompleted)
        assertEquals(ProfilePhotoOutcome.Failed("profile.jpg stopped uploading. Check your connection and retry."), saving.await())
        assertTrue(store.deletes.isEmpty() && sink.written.isEmpty())
    }

    @Test fun aRefusedWriteIsNotSaved() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        val outcome = saver().save(session, jpeg())
        assertTrue(outcome is ProfilePhotoOutcome.Failed)
        assertTrue(store.deletes.isEmpty())
    }

    @Test fun withoutAPathOrAnAnswerNothingIsSent() = runTest {
        assertEquals(ProfilePhotoOutcome.RulesUnavailable, saver().save(session.copy(organizationId = ""), jpeg()))
        val noBuilder = CannedEngine(answers() - "profilePhotoWriteFields")
        assertEquals(ProfilePhotoOutcome.RulesUnavailable, saver(noBuilder).save(session, jpeg()))
        assertTrue(sink.written.isEmpty())
        val noGate = CannedEngine(answers() - "offlineAvailability")
        store.puts.clear()
        assertEquals(ProfilePhotoOutcome.RulesUnavailable, saver(noGate).save(session, jpeg()))
        assertTrue(store.puts.isEmpty())
    }

    @Test fun aPickedPhotoOverThePrepareLimitIsRefusedBeforeItIsDecoded() = runTest {
        assertEquals(ProfilePhotoOutcome.Refused("This photo is too large to prepare."), saver().checkPicked(jpeg(size = 50)))
        assertNull(saver().checkPicked(jpeg(size = 30)))
        assertEquals(ProfilePhotoOutcome.RulesUnavailable, saver(CannedEngine(answers() - "photoPrepareRefusal")).checkPicked(jpeg()))
    }
}
