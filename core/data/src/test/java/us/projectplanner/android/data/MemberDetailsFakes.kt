package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject

private enum class Kind { Text, Number, Flag, Time }

private val kinds = mapOf(
    "mobileNumber" to Kind.Text, "profilePhotoURL" to Kind.Text, "profilePhotoUpdatedAt" to Kind.Time, "tradeTypePreset" to Kind.Text, "tradeTypeCustom" to Kind.Text,
    "employmentStartDate" to Kind.Text, "annualLeaveEnabled" to Kind.Flag, "annualLeaveDaysPerYear" to Kind.Number, "annualLeaveYearStartMonth" to Kind.Number,
    "annualLeaveYearEndMonth" to Kind.Number, "annualLeaveCarriesOver" to Kind.Flag, "annualLeaveYearAllowance" to Kind.Number, "annualLeaveYearAllowanceKey" to Kind.Text,
    "timesheetsEnabled" to Kind.Flag,
)

/** The older names an account has for the mobile number and the photo. */
private val olderNames = setOf("mobile", "phone", "phoneNumber", "photoURL")

private fun words(value: JsonElement?): String = (value as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()

private fun company(value: JsonElement?) = words(value).substringAfterLast('/').lowercase()
private fun keptHere(organizationId: JsonElement?, home: JsonElement?) = company(organizationId).isNotEmpty() && company(home).isNotEmpty() && company(home) != company(organizationId)

private fun held(record: JsonElement?): Map<String, JsonElement> = (record as? JsonObject).orEmpty().mapNotNull { (key, value) ->
    val primitive = value as? JsonPrimitive
    when (kinds[key]) {
        Kind.Text -> words(value).ifEmpty { null }?.let { key to JsonPrimitive(it) }
        Kind.Number -> if (primitive?.isString == false && primitive.booleanOrNull == null && primitive.doubleOrNull != null) key to value else null
        Kind.Flag -> if (primitive?.isString == false && primitive.booleanOrNull != null) key to value else null
        Kind.Time -> if (value != JsonNull) key to value else null
        null -> null
    }
}.toMap()

/**
 * What the rules on every company's own details of a person answer (RULEBOOK §11, 1.195.0), for what the tests of the reading
 * side have. [MemberDetailsFakesTest] holds them against every sample of the contract; the real ones answer on the emulator
 * (`MemberDetailsRulesTest`).
 */
internal val cannedMemberDetails: Map<String, (JsonArray) -> JsonElement> = mapOf(
    "MEMBER_DETAILS_COLLECTION" to { _ -> JsonPrimitive("memberDetails") },
    "MEMBER_DETAILS_NOT_LOADED_MESSAGE" to { _ -> JsonPrimitive("Details not loaded.") },
    "detailsKeptHere" to { a -> a[0].jsonObject.let { JsonPrimitive(keptHere(it["organizationId"], it["homeOrganizationId"])) } },
    "memberDetailsPath" to { a ->
        val (org, id) = words(a[0]) to words(a[1])
        if (org.isEmpty() || id.isEmpty() || '/' in org || '/' in id) JsonNull else JsonPrimitive("organizations/$org/memberDetails/$id")
    },
    "parseMemberDetails" to { a -> JsonObject(held(a[0])) },
    "organizationDetailsPerson" to { a ->
        val ask = a[0].jsonObject
        val person = ask.getValue("person").jsonObject
        val home = if ("homeOrganizationId" in ask) ask["homeOrganizationId"] else person["organizationId"]
        if (!keptHere(ask["organizationId"], home)) person
        else JsonObject(person.filterKeys { it !in kinds && it !in olderNames } + if (words(ask["read"]) == "loaded") held(ask["record"]) else emptyMap())
    },
    "memberDetailText" to { a ->
        JsonPrimitive(when (words(a[1])) {
            "loading" -> "…"
            "loaded" -> (a[0] as? JsonPrimitive)?.content?.trim().orEmpty().takeUnless { a[0] == JsonNull || it.isEmpty() } ?: "Not set"
            else -> "Not loaded"
        })
    },
    "memberLeaveCarriesOver" to { a ->
        val ask = a[0].jsonObject
        val stored = (ask["stored"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
        JsonPrimitive(stored ?: (ask["keptHere"] == JsonPrimitive(true) && ask["companyDefault"] == JsonPrimitive(true)))
    },
)
