package us.projectplanner.android.ui.session

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.SessionGate
import us.projectplanner.android.data.offline.OfflineSyncControl
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.data.offline.OutboxReplayer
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
import us.projectplanner.android.rulebook.TextOrNone
import us.projectplanner.android.ui.auth.SignedOutNotice

/** The sign-out the app makes by itself for a locked company or a second trial ([signsOut], RULEBOOK §29). */
@OptIn(ExperimentalCoroutinesApi::class)
class SignOutBlockedTest {
    private object Silent : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = RuleAnswer.NoAnswer("silent")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { RuleAnswer.NoAnswer("silent") }
    }

    private object NoSink : WriteSink {
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = epochMs
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) = error("nothing is written")
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = error("nothing is written")
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = error("nothing is written")
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = error("nothing is written")
        override fun errorCode(error: Throwable): String? = null
    }

    private object NoFile : OutboxFile {
        override fun read(): String? = null
        override fun write(text: String) = Unit
        override fun keepAside(text: String) = Unit
    }

    private val done = mutableListOf<String>()

    private fun TestScope.control(): OfflineSyncControl {
        val store = OutboxStore(Silent, NoFile, Dispatchers.Unconfined)
        val replayer = OutboxReplayer(store, FirestoreWriter(Silent, NoSink, PendingWrites()), Silent, backgroundScope)
        return OfflineSyncControl(store, replayer, MutableStateFlow(true), backgroundScope, alsoClear = { done += "drafts deleted" })
    }

    /** The app's one sign-out, as `AppLockModule.provideOneSignOut` puts it together. */
    private fun TestScope.oneSignOut(): OneSignOut {
        val control = control()
        return OneSignOut(backgroundScope) { chosen ->
            control.clearOnSignOut(chosen)
            done += "signed out"
        }
    }

    @Test fun theSiteAuditDraftsStayAndTheSignInPageSaysWhy() = runTest {
        val notice = SignedOutNotice()
        val out = oneSignOut()
        assertTrue(signsOut(SessionGate.TrialBlocked("One free trial", "org1"), elsewhere = { false }, notice, out))
        assertEquals("One free trial", notice.message.value)
        assertTrue("the app lock knows that it is on its way", out.running.value)
        out.running.first { !it }
        assertEquals("no draft is deleted: nobody chose this", listOf("signed out"), done)
    }

    /** Known issue #1610: they were signed out, and at every sign-in again, though another company of theirs would open. */
    @Test fun somebodyWithAnotherCompanyStaysSignedIn() = runTest {
        val notice = SignedOutNotice()
        val out = oneSignOut()
        val asked = mutableListOf<String>()
        assertFalse(signsOut(SessionGate.TrialBlocked("One free trial", "org1"), elsewhere = { asked += it; true }, notice, out))
        assertEquals("another than the one that is closed", listOf("org1"), asked)
        assertFalse(signsOut(SessionGate.OrganizationNotFound("org1"), elsewhere = { false }, notice, out))
        testScheduler.runCurrent()
        assertFalse(out.running.value)
        assertEquals(emptyList<String>() to null, done to notice.message.value)
    }

    /** RULEBOOK §2 "Signed out by the app": under the reason, what stays on this phone; said once for each sign-out. */
    @Test fun theSignInPageAlsoSaysWhatIsKept() {
        val notice = SignedOutNotice()
        notice.say("One free trial")
        notice.sayKept(TextOrNone(null))
        assertEquals("One free trial", notice.message.value)
        notice.sayKept(null)
        assertEquals("no answer is never silence", "One free trial\n\nCouldn't load the rules — try again", notice.message.value)
        notice.sayKept(TextOrNone("3 KEPT"))
        notice.sayKept(TextOrNone("2 KEPT"))
        notice.sayKept(null)
        assertEquals("One free trial\n\n3 KEPT", notice.message.value)
        notice.clear()
        assertEquals(null, notice.message.value)
    }

    /** "Sign Out", and Delete my account after the server deleted the login. */
    @Test fun oneThatSomebodyAskedForDeletesTheirDrafts() = runTest {
        oneSignOut().finish()
        assertEquals(listOf("drafts deleted", "signed out"), done)
    }
}
