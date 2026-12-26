package us.projectplanner.android.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Taking a talk back as web lib/canonical toolboxTalkSigning.ts answers it (rulebook 1.198.0), for the tests of what is
 * written; the real rules run on the emulator (core/rulebook HealthSafetySignatureRulesTest).
 */
internal val cannedTakeBack: Map<String, (JsonArray) -> JsonElement> = mapOf(
    "TOOLBOX_TAKE_BACK_COPY" to { _ ->
        Json.parseToJsonElement(
            """{"remove":"Remove","cancelTalk":"Cancel","removeQuestion":"?","removeText":"r","cancelQuestion":"?","cancelText":"c","personQuestion":"?","personText":"p",
               "keep":"Keep","signed":"SIGNED","sent":"SENT","notSaved":"NOT SAVED"}""",
        )
    },
    "toolboxTalkTakeBackRefusal" to { a ->
        val input = a[0].jsonObject
        fun JsonElement?.key() = this?.jsonPrimitive?.contentOrNull.orEmpty().trim().lowercase()
        val issue = input.getValue("issue").jsonObject
        val signed = input.getValue("signatures").jsonArray.any { it.jsonObject["issueId"].key() == issue["id"].key() && it.jsonObject["status"].key() == "signed" }
        val scheduled = (issue["publishAtMs"]?.jsonPrimitive?.longOrNull ?: 0) > input.getValue("nowMs").jsonPrimitive.longOrNull!!
        when {
            signed -> JsonPrimitive("signed")
            input["userId"].key().isNotEmpty() && !scheduled -> JsonPrimitive("sent")
            else -> JsonNull
        }
    },
    "HEALTH_SAFETY_PAGE_FULL_MESSAGE" to { _ -> JsonPrimitive("PAGE FULL") },
)

/** Firestore's refusal of a document over its limit, as the server words it. */
internal const val OVER_THE_LIMIT = "Document cannot be written because its size (1,048,600 bytes) exceeds the maximum allowed size of 1,048,576 bytes."
