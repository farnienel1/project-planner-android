package us.projectplanner.android.data

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import us.projectplanner.android.rulebook.SandboxRulebookEngine

/**
 * One rulebook engine for every test class in this process. A phone's app holds one engine (the app makes one in
 * Hilt); a second one in the same process never comes up, so each class starting its own made the later class's
 * every rule answer "no answer".
 */
object TestEngine {
    val engine: SandboxRulebookEngine by lazy {
        SandboxRulebookEngine(InstrumentationRegistry.getInstrumentation().targetContext).also { runBlocking { it.start() } }
    }
}
