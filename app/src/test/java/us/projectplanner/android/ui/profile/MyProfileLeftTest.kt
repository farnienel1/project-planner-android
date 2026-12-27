package us.projectplanner.android.ui.profile

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import us.projectplanner.android.R
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.LinkedRowClaims
import us.projectplanner.android.data.LinkedRowCopier
import us.projectplanner.android.data.LinkedRowReads
import us.projectplanner.android.data.MyProfile
import us.projectplanner.android.data.OwnAccountWriter
import us.projectplanner.android.data.PhotoOwner
import us.projectplanner.android.data.ProfilePhotoOutcome
import us.projectplanner.android.data.ProfilePhotoSaving
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.StoredRowRead
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import java.io.File
import us.projectplanner.android.ui.nav.LeftPage

/**
 * My Profile while another company opens: the page and its view model go, and what was already started goes on to its end, as the
 * iPhone's does (`SettingsProfileDetailView.saveProfile`, `uploadPickedProfilePhoto`). With stand-in rulebook answers.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MyProfileLeftTest {
    private val sends = SupervisorJob()

    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    /** What still runs (a file's thread) ends before `Dispatchers.Main` is given back. */
    @After fun reset() {
        runBlocking { withTimeoutOrNull(10_000) { sends.children.forEach { it.join() } } }
        Dispatchers.resetMain()
    }

    private class Engine : RulebookEngine {
        /** `editOfMissingDocumentIsRefused`; null: no answer, so a refused write reads as "Couldn't load the rules". */
        var gone: JsonElement? = JsonPrimitive(false)
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }

        private fun answer(function: String, args: JsonArray): RuleAnswer {
            val value: JsonElement = when (function) {
                "syncWriteAllowed" -> JsonPrimitive(true)
                "detailsKeptHere" -> JsonPrimitive(false)
                "offlineAvailability" -> JsonPrimitive("allowedOffline")
                "writeMetadataFields" -> JsonObject(mapOf("updatedBy" to args[0], "updatedFrom" to args[1]))
                "userProfileWriteFields" -> JsonObject(mapOf("set" to args[1], "remove" to JsonArray(emptyList())))
                "sensitiveProfileDocPath" -> JsonPrimitive("users/u1/private/taxIds")
                // The typed number over the stored one; no answer while [gone] has none either.
                "sensitiveProfileChangeFields" -> args[0].jsonObject.let { ask ->
                    if (gone == null) return RuleAnswer.NoAnswer(function)
                    val stored = ask["privateDoc"] as? JsonObject ?: JsonObject(emptyMap())
                    val changed = ask.getValue("changed").jsonObject.filterValues { it !is JsonNull }
                    val numbers = listOf("vatNumber", "utrNumber").associateWith { changed[it] ?: stored[it] ?: JsonPrimitive("") }
                    JsonObject(mapOf("ok" to JsonPrimitive(true), "fields" to JsonObject(numbers)))
                }
                "editOfMissingDocumentIsRefused" -> gone ?: return RuleAnswer.NoAnswer(function)
                else -> return RuleAnswer.NoAnswer("not canned")
            }
            return RuleAnswer.Value(value)
        }
    }

    /** Takes every write and answers when the test says so. */
    private class Sink : WriteSink {
        val written = mutableListOf<Triple<String, Map<String, Any?>, (Throwable?) -> Unit>>()

        /** What a transaction has saved, once the test says so. */
        private val docs = mutableMapOf<String, JsonObject>()
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = epochMs
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) { written += Triple(path, fields, onComplete) }
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) { written += Triple(path, fields, onComplete) }
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = body(
            object : TransactionScope {
                override fun read(path: String): JsonObject? = docs[path]
                override fun set(path: String, fields: Map<String, Any?>) {
                    written += Triple(path, fields) { error ->
                        if (error == null) docs[path] = JsonObject(fields.mapValues { JsonPrimitive(it.value.toString()) })
                        onComplete(error)
                    }
                }
                override fun update(path: String, fields: Map<String, Any?>) = error("no update in one here")
                override fun setMerge(path: String, fields: Map<String, Any?>) = error("no merge in one here")
                override fun delete(path: String) = error("no delete here")
            },
        )
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = error("no batch here")
        override fun errorCode(error: Throwable): String? = null
    }

    private object EmptyFile : OutboxFile {
        override fun read(): String? = null
        override fun write(text: String) = Unit
        override fun keepAside(text: String) = Unit
    }

    private object NoRows : LinkedRowReads {
        override suspend fun emailClaims(organizationId: String, emails: List<String>): LinkedRowClaims = error("no copy here")
        override suspend fun storedRow(organizationId: String, rowId: String): StoredRowRead = error("no copy here")
    }

    /** Each photo is looked at once the test lets it go ([looked]), and refused with words of its own. */
    private class Photos : ProfilePhotoSaving {
        val looked = CompletableDeferred<Unit>()
        override suspend fun gate(): ActionGate = ActionGate.Enabled
        override suspend fun checkPicked(file: File): ProfilePhotoOutcome? {
            looked.await()
            return ProfilePhotoOutcome.Refused("Looked at.")
        }
        override suspend fun save(session: Session, jpeg: File, owner: PhotoOwner): ProfilePhotoOutcome = error("refused before")
    }

    private val none = JsonObject(emptyMap())
    private val session = Session("u1", "me@example.test", "o1", "Test", "Europe/London", "operative", none, none)
    private val engine = Engine()
    private val sink = Sink()
    private val photos = Photos()
    private val queue = OutboxStore(engine, EmptyFile, Dispatchers.Unconfined)
    private val online = MutableStateFlow(true)

    private val me = MyProfile(
        displayName = "Me", email = null, mobile = null, photoUrl = null, organizationName = "Test", rateBasis = null, rate = null,
        employment = null, qualifications = emptyList(), billingVisible = true, vat = "", utr = "", exportOptionLabel = "",
    )

    private fun TestScope.opened(turns: OwnSaveTurns = OwnSaveTurns(), profile: MutableStateFlow<AccountLoad<MyProfile>> = MutableStateFlow(AccountLoad.Ready(me))): MyProfileViewModel {
        val writer = FirestoreWriter(engine, sink, PendingWrites())
        val model = MyProfileViewModel(
            account = { _, _, _ -> error("opened with a profile of its own") },
            writer = OwnAccountWriter(engine, writer, queue, online),
            rowCopier = LinkedRowCopier(engine, writer, NoRows),
            photos = photos,
            waiting = queue.entries,
            sends = CoroutineScope(sends + Dispatchers.Main.immediate),
            turns = turns,
        )
        model.open(session, engine, profile)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.profile.collect {} }
        return model
    }

    /** Another company opens: everything of the one before is cleared. */
    private fun MyProfileViewModel.left() = ViewModelStore().also { it.put("profile", this) }.clear()

    /** The number first, then the billing details: left while the number waits for the server, both are sent. */
    @Test fun bothSavesAreMadeWhenAnotherCompanyOpensMeanwhile() = runTest(UnconfinedTestDispatcher()) {
        val model = opened()
        model.mobileChanged("07700 900123")
        model.vatChanged("GB123")
        model.save()
        assertEquals(listOf("users/u1"), sink.written.map { it.first })
        model.left()
        sink.written.single().third(null)
        assertEquals(listOf("users/u1", "users/u1/private/taxIds"), sink.written.map { it.first })
        assertEquals("GB123", sink.written.last().second["vatNumber"])
        sink.written.last().third(null)
    }

    /** Known issue #1554: what a page under a notice's page is asked; it is the draft that counts, not what was drawn last. */
    @Test fun aSavedNumberIsNoDraftAnyMore() = runTest(UnconfinedTestDispatcher()) {
        val model = opened()
        assertFalse(model.hasDraft)
        model.mobileChanged("07700 900123")
        assertTrue(model.hasDraft)
        model.save()
        assertTrue("not until the server has it", model.hasDraft)
        sink.written.single().third(null)
        assertFalse(model.hasDraft)
    }

    /**
     * Known issue #1450 (1): the VAT number saved in one company is still on its way when a UTR number is saved in the next. The
     * second waits for the first, and keeps the VAT number the first has stored, not the one it opened with.
     */
    @Test fun aSaveInTheNextCompanyWaitsForTheOneBefore() = runTest(UnconfinedTestDispatcher()) {
        val turns = OwnSaveTurns()
        val profile = MutableStateFlow<AccountLoad<MyProfile>>(AccountLoad.Ready(me))
        val before = opened(turns, profile)
        before.mobileChanged("07700 900123")
        before.vatChanged("GB123")
        before.save()
        before.left()
        val after = opened(turns, profile)
        after.utrChanged("1234567890")
        after.save()
        assertEquals("only the first is on its way", listOf("users/u1"), sink.written.map { it.first })
        sink.written.last().third(null)
        assertEquals(listOf("users/u1", "users/u1/private/taxIds"), sink.written.map { it.first })
        profile.value = AccountLoad.Ready(me.copy(vatSaved = "GB123"))
        sink.written.last().third(null)
        assertEquals(3, sink.written.size)
        assertEquals("GB123" to "1234567890", sink.written.last().second.let { it["vatNumber"] to it["utrNumber"] })
        sink.written.last().third(null)
    }

    /** Known issue #1562: a number put back to what it opened with is no change, whatever was saved elsewhere meanwhile. */
    @Test fun aNumberPutBackFollowsWhatIsStored() = runTest(UnconfinedTestDispatcher()) {
        fun stored(mobile: String) = AccountLoad.Ready(me.copy(mobileSaved = mobile))
        for (before in listOf(true, false)) for (typed in listOf("0700", "0700 ")) {
            val profile = MutableStateFlow<AccountLoad<MyProfile>>(stored("0700"))
            val model = opened(profile = profile)
            fun shown() = (profile.value as AccountLoad.Ready).value.let { model.edit.value.mobileShown(it) to model.edit.value.dirty(it) }
            model.mobileChanged("0711")
            assertEquals("0711" to true, shown())
            if (before) profile.value = stored("0799")
            model.mobileChanged(typed)
            profile.value = stored("0799")
            assertEquals("before: $before", (if (typed == "0700") "0799" else typed) to false, shown())
            model.save()
            assertTrue(sink.written.isEmpty())
            // Typed in place of the one that is stored now, the old number is a change.
            if (typed != "0700") continue
            model.mobileChanged("")
            model.mobileChanged("0700")
            assertEquals("0700" to true, shown())
        }
    }

    /**
     * Known issue #1992: numbers saved without a signal are shown as saved only while they wait on the phone. Fails without the fix:
     * they stayed on the page until sign-out, over what was stored after them.
     */
    @Test fun aNumberThatNoLongerWaitsOnThePhoneFollowsWhatIsStored() = runTest(UnconfinedTestDispatcher()) {
        val profile = MutableStateFlow<AccountLoad<MyProfile>>(AccountLoad.Ready(me))
        val model = opened(profile = profile)
        fun shown(): Pair<String, String> {
            runCurrent()
            return (profile.value as AccountLoad.Ready).value.let { model.edit.value.savedMobile(it) to model.edit.value.vatSaved(it) }
        }
        fun waiting(path: String) = queue.entries.value.single { it.entityId == path }.id
        online.value = false
        model.mobileChanged("0711")
        model.vatChanged("GB1")
        model.save()
        assertEquals("both wait", "0711" to "GB1", shown())
        assertEquals(ProfileNote.SavedOffline to ProfileNote.SavedOffline, model.edit.value.let { it.mobileNote to it.billingNote })

        // The VAT number is sent, and changed on the website after that; the mobile number still waits.
        queue.remove(waiting("users/u1/private/taxIds"))
        profile.value = AccountLoad.Ready(me.copy(vatSaved = "GB2"))
        assertEquals("0711" to "GB2", shown())
        assertEquals(ProfileNote.SavedOffline to null, model.edit.value.let { it.mobileNote to it.billingNote })

        // Discarded in "Changes to sync": it is not on the account, and typed again it is a change.
        queue.removeAndRestore(waiting("users/u1"))
        assertEquals("" to "GB2", shown())
        assertNull(model.edit.value.mobileNote)
        model.mobileChanged("0711")
        assertTrue(model.hasDraft)
    }

    @Test fun aPhotoOnItsWayGoesOnWhenAnotherCompanyOpensMeanwhile() = runTest(UnconfinedTestDispatcher()) {
        val model = opened()
        val picked = File.createTempFile("picked", ".jpg").apply { deleteOnExit(); writeText("a picked photo") }
        model.photoChange.send(picked)
        assertTrue(model.photoChange.ui.value.uploading)
        model.left()
        photos.looked.complete(Unit)
        assertEquals(PhotoAlert.Message("Looked at."), model.photoChange.ui.value.alert)
    }

    /** Known issue #1341: Save, then Back and Continue, and only then the answers: the number, the billing details and the photo. */
    @Test fun whatWasNotSavedAfterThePageWasLeftIsSaidOverTheApp() = runTest(UnconfinedTestDispatcher()) {
        val model = opened()
        val page = LeftPage(this, model)
        model.mobileChanged("07700 900123")
        model.vatChanged("GB123")
        model.save()
        model.photoChange.send(File.createTempFile("picked", ".jpg").apply { deleteOnExit(); writeText("a picked photo") })
        model.discard()
        page.leave()
        sink.written.single().third(IllegalStateException("no"))
        sink.written.last().third(IllegalStateException("no"))
        runCurrent()
        assertEquals(
            listOf(R.string.profile_mobile_not_saved, R.string.profile_billing_not_saved),
            page.said.map { (it as? LateReason.Own)?.id ?: it },
        )
        photos.looked.complete(Unit)
        runCurrent()
        assertEquals(LateReason.Words("Looked at."), page.said.last())
        assertNull(model.photoChange.ui.value.alert)

        // The same words for both: said once, and nothing of it is left for later.
        engine.gone = null
        page.open()
        model.mobileChanged("07700 900123")
        model.vatChanged("GB123")
        model.save()
        model.discard()
        page.leave()
        // The billing details stop at the rulebook, before anything is written.
        sink.written.last().third(IllegalStateException("no"))
        runCurrent()
        assertEquals(listOf<LateReason>(LateReason.NoRules()), page.said)
        assertNull(model.failed.first())
    }
}
