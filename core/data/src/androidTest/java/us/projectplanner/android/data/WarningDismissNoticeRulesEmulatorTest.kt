package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.rulebook.text
import java.util.UUID

/**
 * Warnings' Dismiss with its notice, whole, against **web's real security rules** on the Firebase emulator (owner answer
 * Q7: web's `firestore.rules` read in place, never copied): the app's own [WarningDismissals], [BookingLeaveNotices] (the
 * writer of every company notice), [us.projectplanner.android.data.write.FirestoreWriter] and the real rulebook.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.WarningDismissNoticeRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class WarningDismissNoticeRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var admin: WriterRulesRig.Person
        private lateinit var manager: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("dismiss")
                r.organisation()
                admin = r.person("ada", "admin")
                manager = r.person("mia", "manager")
                r.person("ollie", "operative")
                rig = r
            }
        }
    }

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private val engine get() = TestEngine.engine

    private object NoQueue : OutboxFile {
        override fun read(): String? = null
        override fun write(text: String) = Unit
        override fun keepAside(text: String) = Unit
    }

    /** [who] dismisses [ask] as the app does, and its notice has been sent (or refused) by the time this returns. */
    private suspend fun dismiss(who: WriterRulesRig.Person, ask: NoticeDismiss.Ask, resolvedKeys: List<String> = emptyList()): ClashApprovalResult {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val rosters = NoticeRosterSource { rig().roster() }
        val writer = rig().writer(who.db)
        val notices = BookingLeaveNotices(engine, writer, FirestoreDocumentReader(who.db), rosters, DeferredLeaveNoticeQueue(NoQueue), scope) { who.uid }
        val result = WarningDismissals(engine, writer, MutableStateFlow(true), rosters, notices, scope).dismiss(rig().session(who), ask, resolvedKeys)
        scope.coroutineContext.job.children.toList().joinAll()
        return result
    }

    /** One day's unbooked card for [people], with the rulebook's own Dismiss. */
    private suspend fun ask(vararg people: String): NoticeDismiss.Ask {
        val rows = people.map { id ->
            rigObj(
                "id" to "unbooked-2026-12-15-$id", "operativeId" to id, "operativeName" to "Ollie Op", "personKey" to id, "dayKey" to "2026-12-15",
                "missingHours" to 8, "message" to "Ollie Op is missing 8h.", "severity" to "high",
            )
        }
        val cards = WarningCards.of(engine, rows.map { NoticeRow(it.text("id")!!, NoticeRow.UNBOOKED, "2026-12-15", "", "", rule = it) })
        return cards.byRow.values.first().dismiss as NoticeDismiss.Ask
    }

    private fun run() = UUID.randomUUID().toString().take(8)

    /** The organisation's notices about [ask], read as the admin, who may read them all. */
    private suspend fun told(ask: NoticeDismiss.Ask): List<JsonObject> =
        admin.db.collection("organizations/${rig().org}/notifications").whereEqualTo("relatedId", ask.keys.first()).get().await()
            .documents.map { FirestoreJson.document(it.data) }

    @Test fun theAdminIsToldWhoDismissedWhatAndNobodyElseIs() = runBlocking<Unit> {
        rig()
        val run = run()
        val ask = ask("ann-$run", "bob-$run")
        assertEquals(ClashApprovalResult.Saved, dismiss(manager, ask))
        val notice = told(ask).single()
        assertEquals(
            listOf(admin.uid, manager.uid, "warning_removed", "Warning dismissed by Mia Tester"),
            listOf("userId", "actorUserId", "type", "title").map { notice.text(it) },
        )
        assertEquals(
            "Mia Tester dismissed an unbooked labour warning. Dismissed warnings do not reappear.\n\n${ask.detail}",
            notice.text("message"),
        )
    }

    /** The only admin dismisses it: nobody else is to be told, and the dismissal stands. */
    @Test fun theOnlyAdminIsNotToldOfTheirOwn() = runBlocking<Unit> {
        rig()
        val ask = ask("cat-${run()}")
        assertEquals(ClashApprovalResult.Saved, dismiss(admin, ask))
        assertEquals("dismissed", rig().stored(admin.db, "organizations/${rig().org}/warningResolutions/${ask.keys.single()}")!!.text("status"))
        assertEquals(emptyList<JsonObject>(), told(ask))
    }

    /** A key stored already, approved here, is left exactly as it was; the other person's is dismissed. */
    @Test fun anApprovalIsLeftAlone() = runBlocking<Unit> {
        val run = run()
        val parent = "organizations/${rig().org}/warningResolutions"
        val ask = ask("ann-$run", "bob-$run")
        val approvedKey = ask.keys.last()
        rig().seed(parent, approvedKey, rigObj(
            "resolutionKey" to approvedKey, "status" to "approved", "resolvedByUserId" to admin.uid,
            "resolvedAt" to JsonObject(mapOf("__seconds" to JsonPrimitive(1_765_800_000))),
        ))
        val approval = rig().stored(admin.db, "$parent/$approvedKey")
        assertEquals(ClashApprovalResult.Saved, dismiss(manager, ask, resolvedKeys = listOf(approvedKey)))
        assertEquals(approval, rig().stored(admin.db, "$parent/$approvedKey"))
        assertEquals("dismissed", rig().stored(admin.db, "$parent/${ask.keys.first()}")!!.text("status"))
    }
}
