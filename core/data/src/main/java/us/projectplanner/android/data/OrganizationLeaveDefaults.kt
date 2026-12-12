package us.projectplanner.android.data

import kotlinx.serialization.json.JsonObject

/**
 * The organisation's stored leave defaults map, `organizations/{orgId}.annualLeaveDefaults` (RULEBOOK §4.4: a
 * top-level field of the organisation document, in the rulebook's organisation field list), as stored, for
 * `parseAnnualLeaveDefaults` and `parseUserDocument(…, { annualLeaveDefaults })` to read. Null when the document or the
 * map is missing: the reader then gives the rulebook's defaults.
 *
 * Read where iOS and web read it, with no fallback: iOS `FirebaseBackend.organizationSettingsFromOrgDocument`
 * (`data["annualLeaveDefaults"]`), web `lib/settings/organizationSettings.ts` (`data.annualLeaveDefaults`) and
 * `useMyProfileSummary`. A map nested under `settings` is not read by either app (known issue #103).
 */
internal fun organizationAnnualLeaveDefaultsMap(organizationDocument: JsonObject?): JsonObject? =
    organizationDocument?.get("annualLeaveDefaults") as? JsonObject
