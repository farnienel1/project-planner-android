# Web prompt: three small answers for annual leave and company settings (P676 to P678)

Written 24 Dec 2026 from the Android chat, against rulebook 1.164.0 (Android's mirror). Android already works without
them; each removes a small gap or a small copy of the same thing in every app.

| Proposal | What it gives | Known issue |
|---|---|---|
| P676 | The allowance with this year's adjustments in it, so "of 25" and "Remaining after" also show for somebody whose leave was adjusted | #661 (b) |
| P677 | The half-hour times offered for the material cut-off and the timesheet reminders (replaces item 27 of P23) | #662 (a) |
| P678 | "Days per year" checked with the leave year, in one place | #662 (b) |

## For you

1. Open a **web** chat in `project-planner-web` and paste the box below. It has no questions for you.
2. When it is reviewed and merged, type `rulebook <VERSION> merged` in the Android chat.

```text
Task: one small rulebook release with three Android proposals. Additive only: no existing answer changes. Give each a
contract case in the cross-platform fixture and name the iOS lines that can call it afterwards.

P676. `annualLeaveBalance` (lib/canonical/annualLeaveBalance.ts) works out `pot = allowanceBeforeAdjustments +
adjustmentDays` but does not answer it. Add it to the result, for example `allowance: number` (0 when `hasAllowance` is
false). It is what `leaveRemainingAfterText` needs as `allowance`, and what the iPhone adds up itself today
(Models/AnnualLeavePolicy.swift, `entitlementDays`). Android shows no "of X" for a person with adjustments until then.

P677. Export the times the settings pages offer: every half hour from 00:00 to 23:30 as minutes of the day. Web has it as
`MATERIAL_CUTOFF_TIME_OPTIONS` (lib/settings/orgHubUtils.ts), the iPhone as `stride(from: 0, through: 23 * 60 + 30, by: 30)`
(OrganisationMaterialCutOffSettingsView), Android as the same steps. Move the constant into lib/canonical (for example
`SETTINGS_CLOCK_OPTIONS`), used by the cut-off and by the "Timesheet reminders" deadline and notice times.

P678. `validateAnnualLeaveDefaults` checks the 12-month leave year only. RULEBOOK §4.4 does not say who checks days per
year; only the comment on that function in `annualLeaveBalance.ts` says the app does. Let it also refuse days per year that is not a number above zero, with the iPhone's sentence "Enter a valid annual
leave allowance (a positive number of days)." (OrganisationAnnualLeaveDefaultsView), so `annualLeaveDefaultsWriteFields`
refuses it too. Today it writes 0 or a negative number if an app forgets the check.
```
