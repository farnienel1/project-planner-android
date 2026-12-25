# What Android needs from web (23 Dec 2026, updated 24 Dec)

One list of every **open** Android → web proposal (P-number) that a checklist row or known issue still waits on, in the
order to paste. Built from `docs/ANDROID_KNOWN_ISSUES.md`, `docs/ANDROID_PARITY_CHECKLIST.md`, `docs/rows/*.md` on
`main` and on open PRs #331–#345, every `docs/reports/WEB_PROMPT_*.md`, and two coordinator notes (the 23 Dec P166 / deadlines prompt, added here as
`docs/reports/WEB_PROMPT_23DEC_P166_DEADLINES.md`, unchanged, and the P370 follow-up below).

**Checked against rulebook 1.164.0** (24 Dec; the first list was made at 1.147.0) (`docs/RULEBOOK.md`, `lib/canonical/dist/canonical-manifest.json`;
read only). A proposal counts as shipped when web's rulebook cites its number (web cites the Android P-number it
implements). [Likely], not [Certain]: web may have done one under other export names without citing it, and a cited
number may be only partly done.

Android's mirror is the `Version:` line of `docs/RULEBOOK.md`; each later version is taken once web has merged it. The `#` numbers
below keep their gaps: a missing number has shipped.

## For the owner

1. Paste the releases below into a **web** chat in `project-planner-web`, one release at a time, top first. Each row
   names the file that already holds its paste-ready text; where none does, the row's ask is the text to paste.
2. Answer the owner questions in the table before web starts that release.
3. When web reports a version, type `rulebook X.Y.Z merged` in the Android chat.

Ranking: (1) core flows for testers (Home, schedule, warnings, H&S signing, annual leave, timesheets, for staff and
operatives), (2) pay and access correctness, (3) other parity, (4) polish.

## Already shipped on web main — Android can build once the version is synced

| P | Shipped in | Unblocks | Rows |
|---|---|---|---|
| P233 | 1.140.0 | A reviewer's new amount (`timesheetEntryAmountEdit`, `timesheetReviewAmountEdit`); PR #336 syncs it | A67 |
| P35 | 1.141.0 | Getting started card's team count (`onboardingTeamCount`) | A13 |
| P36 | 1.141.0 | Who may open Clients and Job types (`canOpenClients`, `canOpenJobTypes`) | A45, A11 |
| P111 (b) | 1.141.0 | Company logo path and write (`companyLogoStoragePath`, `companyLogoWriteFields`) | A71, A73, A76 |
| P301 | 1.141.0 | Home quick action order and hint keys | A11, A12 |
| P235 | 1.142.0 | Timesheet export by email and the timesheet PDF | A66 |
| P236 | 1.143.0 | The Weekly report's figures, sections and words (the report itself still waits on P542) | A35 |
| P20 | 1.144.0 | Leave lists: Upcoming, Requests, Team, report (`leaveRowsForPerson`, `teamLeaveSoon`, `leaveAlsoOff`, `annualLeaveTeamFilter`) | A61, A62, A63, A64 |
| P32 | 1.144.0 | A job's Active users and who may open it (`jobActiveUsers`, `canViewJobActiveUsers`) | A39, A41 |
| P74 | 1.144.0 | Edit booking's slots (`editSlotChoices`, `editSlotSave`) | A32 |
| P75 | 1.144.0 | A firm booking's people (`resolveSubcontractorBookingPeople`, `parseBookedPeopleFields`) | A33 |
| P218 | 1.144.0 | Writing a firm booking's people (`subcontractorBookingPeopleWriteFields`) | A33 |
| P214 | 1.146.0 | Book labour's list of people (`bookLabourCandidates`, `bookLabourUserForRow`) | A28 |
| P216 | 1.146.0 | Book labour's role chips (`personRoleChips`) | A28 |
| P215 | 1.146.0 | One person's start time after existing bookings (`bookLabourOperativeDraft`; web does not call it, an owner question on web) | A28 |
| P72 | 1.146.0 | The overtime reopen notice (`overtimeReopenedNotifications`) | A32, A34, A81 |
| P132 | 1.146.0 | Variations: save, items, log, status ((a), (b) and (e) only) | A52 |
| P133 | 1.146.0 | Variations: renumber and copies | A52 |
| P247 | 1.146.0 | Variations addendum (P132) | A52 |
| P248 | 1.146.0 | Variations addendum (P133) | A52 |
| P303 | 1.146.0 | Edit user's trade section (`editUserAccess` `sections.trade`, `editUserTradeError`) | A60 |
| P116 | 1.146.0 | The payment run setting saved as a pair (`paymentRunSettingsAfterModeChange`) | A76 |
| P79 | 1.147.0 | The signer's name in emails (`personSignatureName`; web says it already existed) | A49, A69 |
| P402 | 1.147.0 | One-off email recipients (`materialOneOffRecipient`, `materialOneOffNeedsName`) | A49 |
| P403 | 1.147.0 | One email key for repeated addresses (`materialRecipientEmailKey`, `materialRecipientAdded`) | A49 |
| P405 | 1.147.0 | Send retries (`MATERIAL_SEND_RETRY_POLICY`, `materialSendRetryStep`) | A49 |
| P150 | 1.147.0 | Offline retry timings (`OFFLINE_RETRY_DELAYS_SECONDS`, `offlineRetryDelaySeconds`) | A81 |
| P282 | 1.147.0 | Edit user: the Super Admin (`editUserAccess` `targetIsSuperAdmin`) | A56 |
| P285 | 1.147.0 | Add user: when a trade is needed (`inviteNeedsTrade`) | A57 |
| P165 | 1.132.0 | Account sync input (`accountTypeSyncState`); web found it already shipped | A55 |
| P283 | closed | Not a shared rule: the iPhone keeps typed trades on that phone and web has none. Nothing to build | A57 |
| P166, P21 | 1.148.0 | In Android's copy; the screen work is in each known issue | A34 |
| P64, P63, P73, P157 | 1.149.0 | In Android's copy; the screen work is in each known issue | A26, A29, A30, A32, A34 |
| P542 | 1.150.0 | In Android's copy; the screen work is in each known issue | A35 |
| P490, P491, P492, P493, P494, P495, P496 | 1.151.0 | In Android's copy; the screen work is in each known issue | A65 |
| P482, P500, P472, P360 | 1.152.0 | In Android's copy; the screen work is in each known issue | A54, A61, A63 |
| P430 | 1.153.0 | In Android's copy; the screen work is in each known issue | A27 |
| P22, P84, P93, P87, P276, P277, P91, P92, P94 | 1.154.0 | In Android's copy; the screen work is in each known issue | A36, A65, A66, A68, A69 |
| P13, P113, P241, P242, P238, P239, P240 | 1.155.0 | In Android's copy; the screen work is in each known issue | A4, A42, A43, A46, A73 |
| P106, P107, P27, P290, P340, P341, P342, P82 | 1.156.0 | In Android's copy; the screen work is in each known issue | A46, A48, A50, A51 |
| P26, P28, P10, P140, P510, P270, P12, P117, P390, P243 | 1.157.0 | In Android's copy; the screen work is in each known issue | A2, A19, A25, A44, A49, A52, A53, A54, A74, A77, A79 |
| P544 | 1.159.0 | In Android's copy; the screen work is in each known issue | A34 |
| P470 | 1.162.0 | In Android's copy; the screen work is in each known issue | — |
| P541 | 1.163.0 | In Android's copy; the screen work is in each known issue | A43 |

Proposals cited by the rulebook **up to 1.139.0** are already in Android's mirror; where a row still names one (for
example P17, P19, P31, P68, P76, P155, P222–P231, P232, P234, P330, P370, P380, P400, P410), what is left is Android
work or a later P-number listed below, not a web ask.

Left out on 24 Dec because nothing waits on web any more: P8 (the owner chose Firebase Crashlytics), P14 and P69 (built with
what the rulebook has), P66 (its newer number is P238), P161 (iPhone only) and P431 (the owner chose the `.ics` file).

## New since 23 Dec

None of these holds a core flow up. The web chat reads the files itself, so the owner has nothing to paste.

| P | What it asks | File |
|---|---|---|
| P601 | A signature on a timesheet that changed meanwhile. **Shipped in 1.167.0** (owner, 24 Dec) | `docs/reports/WEB_PROMPT_P601.md` |
| P602 | A signature's time keeps its milliseconds on Android | `docs/reports/WEB_PROMPT_P602.md` |
| P610 | What a repeated "Issue" of a toolbox talk came to | `docs/reports/WEB_PROMPT_P610.md` |
| P620, P621 | The Weekly report says when bank holidays or former people could not be read | `docs/reports/WEB_PROMPT_P620_P621.md` |
| P622 | People in two companies: whose pay and "active" count here | `docs/reports/WEB_PROMPT_P622.md` |
| P630 to P636 | Deadlines: people and trades offered, history words, who may write, merging two people's changes | `docs/reports/WEB_PROMPT_P630_P636.md` |
| P650 to P654 | Exporting signed-off timesheets: changes meanwhile, retries, names the email refuses, words | `docs/reports/WEB_PROMPT_P650_P654.md` |
| P530 | Company logo: what is left in the apps | `docs/reports/WEB_PROMPT_P530.md` |
| P550 | "Booking cancelled": its input from a stored booking | `docs/reports/WEB_PROMPT_P550.md` |
| P569 | Annual leave: "Remaining after", "Days booked", team search, person page | `docs/reports/WEB_PROMPT_P569.md` |
| P581, P584 | Book labour: two small questions (known issues #503, #504) | none: write it from the known issue |
| P586 | The payment run lines "At a glance": **written on web** (1.169.0, `paymentRunGlanceLines`); Android builds it once synced | `docs/reports/WEB_PROMPT_P585_P586.md` |
| P773 | The payment run lines in the Weekly report: **written on web** (1.170.0, `paymentRunScheduleRows`), not merged yet; nothing to paste | `docs/reports/WEB_PROMPT_P773.md` |
| P590, P592 to P596 (a) | The variation form: standard trades, hours buttons, a catalogue material's unit, merging lines, blank quantity | `docs/reports/WEB_PROMPT_P590_P596.md` |

## Open proposals, in paste order

### Release 1 — Warnings, schedule and deadlines (core flows)

| # | P | What it unblocks | Rows (known issues) | Paste-ready text | Owner question |
|---|---|---|---|---|---|
| 17 | P310 | Warnings settings: the detection period and excludable-users list as the rulebook reads them. | — (#210) | none: write it from the known issue | — |

### Release 2 — Timesheets and pay (core flows, pay correctness)

| # | P | What it unblocks | Rows (known issues) | Paste-ready text | Owner question |
|---|---|---|---|---|---|
| 35 | P167 | Pay profiles read through the rulebook's reader on iOS too (iOS hand-off). | — (#111) | none: write it from the known issue | — |

### Release 3 — Annual leave and H&S signing (core flows)

| # | P | What it unblocks | Rows (known issues) | Paste-ready text | Owner question |
|---|---|---|---|---|---|
| 40 | P471 | The signed toolbox talk PDF. | — (#371) | `docs/reports/WEB_PROMPT_P470_P473.md` | — |
| 42 | P473 | H&S uploads and Quick actions. | — (#372, #374) | `docs/reports/WEB_PROMPT_P470_P473.md` | — |
| 45 | P465 | Warnings: the words and timings of its wait for the server, which the iPhone keeps in Swift, and what to say when nothing is active but not every list was read. | — (#365) | none: write it from the known issue (`docs/rows/warnings-unknown.md`, last column) | — |

### Release 4 — Access and people (pay / access correctness)

| # | P | What it unblocks | Rows (known issues) | Paste-ready text | Owner question |
|---|---|---|---|---|---|
| 53 | P480 | Deleting a person also finds their rows linked by id, not only by email. | A55, A56 (#380, #460) | `docs/reports/WEB_PROMPT_P540_P541.md` (open PR people-list-delete) | — |
| 54 | P481 | The "Operative deleted" notice to the admins. | A55, A56 (#381) | `docs/reports/WEB_PROMPT_P481.md` | — |
| 55 | P483 | Edit user's delete alert text. | A56 (#384) | none: write it from the known issue | — |
| 56 | P540 | Manage users' delete alert: the iPhone's booking-count sentence. | — (#460) | `docs/reports/WEB_PROMPT_P540_P541.md` (open PR people-list-delete) | — |
| 57 | P61 | A rulebook reader for the `userEmails` claim document. | A18 (#47) | `docs/reports/WEB_PROMPT_P60_P74.md`, `docs/reports/WEB_PROMPT_P76_P77.md` | — |
| 58 | P23 | Organisation settings: role counts, postcode tidying and policy checks. | A70, A72, A74, A75 (#22, #73) | `docs/reports/WEB_PROMPT_P100_P115.md` | — |
| 62 | P230 | Add user: the invite placeholder (remaining part). | — (#151) | `docs/reports/WEB_PROMPT_P226_P231.md`, `docs/reports/WEB_PROMPT_PRIORITY_17DEC.md` | — |
| 63 | P284 | Add user: whether the rulebook copies iOS or iOS copies the rulebook. | — (#151) | `docs/reports/WEB_PROMPT_P282_P285.md` | — |
| 64 | P350 | Search and filter on Managers / Operatives / Manage users. | A58 (#251) | `docs/reports/WEB_PROMPT_P350_P352.md` | — |
| 65 | P257 | Which device-owned fields a phone may write. | A15 (#166) | none: write it from the known issue | — |
| 66 | P156 | Write metadata keys check. | — (#91) | `docs/reports/WEB_PROMPT_P150_P166.md` | — |
| 67 | P158 | Auth claims marker version. | — (#93) | `docs/reports/WEB_PROMPT_P150_P166.md` | — |

### Release 5 — Other parity (jobs, site, materials)

| # | P | What it unblocks | Rows (known issues) | Paste-ready text | Owner question |
|---|---|---|---|---|---|
| 76 | P153 | Task search: no rulebook function does it, so Android has no search box until web adds one (proposal **P153**) … | A42 (#87) | `docs/reports/WEB_PROMPT_P150_P166.md` | — |
| 77 | P154 | Pruning remembered task filters. | A42 (#88) | `docs/reports/WEB_PROMPT_P150_P166.md` | — |
| 78 | P245 | Task writer-name export: P245 asks for a writer-name export) … | — (#154) | none: write it from the known issue | — |
| 79 | P246 | Task edits write only the fields changed. | — (#154) | none: write it from the known issue | — |
| 80 | P286 | Edit job takes the stored job row as it is. | A40 (#149) | none: write it from the known issue | — |
| 81 | P287 | Job created notices: Web proposals P286 (`jobSaveFields` to take the `parseJobDocument` row as it is) and P287 (`jobCreatedNotices` to name the creator itself) … | A40 (#149) | none: write it from the known issue | — |
| 89 | P110 | Insurance & accreditations share links. | A47 (#33, #75) | `docs/reports/WEB_PROMPT_P100_P115.md`, `docs/reports/WEB_PROMPT_P130_P142.md` | — |
| 96 | P295 | Catalogue saves offline list. | A50 (#201) | none: write it from the known issue | — |
| 97 | P296 | Catalogue Replace words: (c) [Certain] **iOS's Replace words** ("Erases every current catalogue item…", "all current catalogue items will be erased") are kept word for word, s … | A50 (#201) | none: write it from the known issue | — |
| 105 | P219 | Firm list filter and sort. | — (#147) | none: write it from the known issue | — |
| 106 | P220 | Subcontractor custom hours. | — (#147) | none: write it from the known issue | — |
| 107 | P351 | Qualifications editor: **Web proposal P351** (`docs/reports/WEB_PROMPT_P350_P352 … | A59 (#252) | `docs/reports/WEB_PROMPT_P350_P352.md` | — |
| 108 | P352 | Qualification library management. | A59 (#252) | `docs/reports/WEB_PROMPT_P350_P352.md` | — |

### Release 6 — Polish and infrastructure

| # | P | What it unblocks | Rows (known issues) | Paste-ready text | Owner question |
|---|---|---|---|---|---|
| 109 | P302 | Home tile titles from the organisation's labels. | A11, A12 (#205) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md` | — |
| 110 | P5 | Background push badge numbers. | A14 (#81) | `docs/reports/WEB_PROMPT_P143_P149.md` | — |
| 112 | P263 | Profile photo redraw numbers. | A18 (#172) | none: write it from the known issue | — |
| 113 | P160 | Profile hours as days: hours use the rulebook's `formatOverviewHours` (P160 asks for a days export) … | A18 (#97) | `docs/reports/WEB_PROMPT_P150_P166.md` | — |
| 116 | P78 | Firebase links without a token; download size cap. | A24 (#64) | `docs/reports/WEB_PROMPT_P130_P142.md`, `docs/reports/WEB_PROMPT_P78_P83.md` | — |
| 117 | P80 | File report label on every file. | A24 (#66) | `docs/reports/WEB_PROMPT_P130_P142.md`, `docs/reports/WEB_PROMPT_P78_P83.md` | — |
| 120 | P152 | Pending outbox overlay on lists. | A81 (#53) | `docs/reports/WEB_PROMPT_P150_P166.md` | — |
| 123 | P60 | Write conflict text: Android returns `Conflict` with no text yet, proposal P60) … | — (#53) | `docs/reports/WEB_PROMPT_P60_P74.md`, `docs/reports/WEB_PROMPT_P76_P77.md` | — |
| 124 | P62 | Server times (owner Q13): owner Q13, until web P62) … | — (#66, #67, #154) | `docs/reports/WEB_PROMPT_P100_P115.md`, `docs/reports/WEB_PROMPT_P130_P142.md` | — |
| 125 | P81 | Undismissed items: iOS shows them undismissed (P81) … | — (#67) | `docs/reports/WEB_PROMPT_P78_P83.md` | — |
| 126 | P97 | Pending sync sentence: " after a slow save (the existing Pending sync sentence of other pages): P97 … | — (#72) | `docs/reports/WEB_PROMPT_P130_P142.md` | — |
| 127 | P118 | Compliance zip offline: zip`, which the rulebook does not list yet, so it answers online only (proposal **P118**) … | — (#75) | `docs/reports/WEB_PROMPT_P130_P142.md` | — |
| 128 | P122 | Subcontractor document location words. | — (#76) | `docs/reports/WEB_PROMPT_P130_P142.md` | — |
| 129 | P126 | Pay claim location words: " (`pay_claims_location_not_removed`: the rulebook has no words for it, P126) … | — (#71, #75) | `docs/reports/WEB_PROMPT_P130_P142.md` | — |
| 130 | P130 | Shared PDF words: those words are Swift and web app code with no rulebook export, so Android shares the PDF with the rulebook's grey boxes and no sentence until web exp … | — (#77, #78) | `docs/reports/WEB_PROMPT_P130_P142.md`, `docs/reports/WEB_PROMPT_P143_P149.md` | — |
| 131 | P131 | HEIC location removal: a HEIC or HEIF photo goes up with its location (a known risk, P131 (c)) … | — (#78) | `docs/reports/WEB_PROMPT_P130_P142.md`, `docs/reports/WEB_PROMPT_P143_P149.md` | — |
| 132 | P142 | PDF dates in the organisation zone. | — (#78) | `docs/reports/WEB_PROMPT_P130_P142.md` | — |
| 134 | P173 | Legal pack acceptance: md`, after P173) … | — (#128) | `docs/reports/WEB_PROMPT_P172_P176.md` | — |
| 135 | P174 | Question for web: Question for web, **P174** (`docs/reports/WEB_PROMPT_P172_P176 … | — (#132) | `docs/reports/WEB_PROMPT_P172_P176.md` | — |
| 136 | P175 | Inbox: (1) Proposal **P175** for web (`docs/reports/WEB_PROMPT_P172_P176 … | — (#86) | `docs/reports/WEB_PROMPT_P172_P176.md` | — |
| 137 | P176 | Inbox sort: a web export (for example `sortInboxNotifications`) would still be the cleaner shape: possible proposal for the owner, **P176** (optional, `docs/repor … | — (#120) | `docs/reports/WEB_PROMPT_P172_P176.md` | — |
| 138 | P177 | iOS write paths: swift` `recordLegalPackAcceptance` :6792, `writeChangedRosterRow` :3644, `updateOrganizationData` :2277): proposal **P177** for an iOS session (`docs/ … | — (#128) | `docs/reports/WEB_PROMPT_P172_P176.md` | — |
| 139 | P181 | iOS session proposal: **Proposal for the owner (iOS session), P181** (`docs/reports/IOS_PROMPT_P177_P182 … | — (#126) | none: write it from the known issue | — |
| 140 | P182 | Week days when the script gives none. | — (#122) | none: write it from the known issue | — |
| 141 | P258 | Profile initials: profileInitials` takes the first and surname letters, else the email's first two, in Swift with no export (proposal **P258**: Home's avatar uses `sett … | — (#167) | none: write it from the known issue | — |
| 142 | P293 | Constants: Proposal **P293**: export these as rulebook constants … | — (#199) | none: write it from the known issue | — |
| 143 | P15 | Subcontractor documents: P15) … | — (#76) | none: write it from the known issue | — |
| 145 | P70 | Local reminder refresh after a save. | — (#73) | `docs/reports/WEB_PROMPT_P100_P115.md`, `docs/reports/WEB_PROMPT_P62_P71.md` | — |
| 146 | P168 | iOS session proposal: proposal P168 (for an iOS session) … | — (#116) | none: write it from the known issue | — |
| 16 | P217 | The booking toast after someone books you (which notice to show, once). | — (#145) | none: write it from the known issue | — |
| 47 | P77 | Delete my account: the outcome wording and gates. | A22, A4 (#62) | `docs/reports/WEB_PROMPT_P76_P77.md`, `docs/reports/WEB_PROMPT_P78_P83.md` | — |

## Not from a P-number

- **P370 follow-up** (review of #332): `secondBookingPrompt` should take every request in the save, answer "do not
  ask" for more than one, and say who is asked (self-booking only); today RULEBOOK §10 leaves both to the caller
  (`BookLabourModel.kt:619`, `BookingSaver.kt:222`). No P-number yet; no prompt file.
- **The step-5 audit** (every decision Android makes in its own code, owner brief 23 Dec) is not logged in the repo
  yet, so its items are not listed here.

