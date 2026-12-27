package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/*
 * Why a read, a save, an upload or a sign-in step failed, in the app's own sentence (RULEBOOK §36 "Why something failed, in
 * plain words", 1.200.0, P963; web lib/canonical/serverErrorReason.ts, called by lib/errors/plainError.ts). What the server or
 * the sign-in service says itself is written for developers and is never shown. The iPhone has no wrapper for it yet.
 *
 * A null return means the engine had no answer.
 */

/**
 * `serverErrorReason(code)`: the reason for a [code] of Firestore, Storage, Functions or Authentication, in any app's spelling
 * ("permission-denied", "ERROR_WRONG_PASSWORD"). [Answered.value] null: one a person can do nothing with, or no code at all;
 * the screen's own sentence then stands alone.
 */
suspend fun RulebookEngine.serverErrorReason(code: String?): Answered<String>? =
    when (val json = call("serverErrorReason", JsonArray(listOf(JsonPrimitive(code)))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> (json as? JsonPrimitive)?.takeIf { it.isString }?.let { Answered(it.content) }
    }

/**
 * `failureMessage(sentence, reason)`: the screen's own [sentence] with the [reason] after it, once ("Could not save this
 * client. Try again." and "The server refused it." is "Could not save this client. The server refused it."). [sentence] is the
 * screen's alone, never one that has a reason in it already.
 */
suspend fun RulebookEngine.failureMessage(sentence: String, reason: String?): String? =
    (call("failureMessage", JsonArray(listOf(JsonPrimitive(sentence), JsonPrimitive(reason)))).valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content
