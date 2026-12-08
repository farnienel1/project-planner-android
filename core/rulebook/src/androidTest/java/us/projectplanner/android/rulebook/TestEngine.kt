package us.projectplanner.android.rulebook

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * One engine for every instrumented test in this process: Android allows one JavaScriptSandbox connection per
 * process at a time, and the app itself keeps one engine for its whole life.
 */
object TestEngine {
    val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    val engine: SandboxRulebookEngine by lazy {
        SandboxRulebookEngine(context).also { runBlocking { it.start() } }
    }

    fun asset(name: String): ByteArray = context.assets.open(name).use { it.readBytes() }

    fun json(name: String): JsonElement = Json.parseToJsonElement(String(asset(name), Charsets.UTF_8))
}
