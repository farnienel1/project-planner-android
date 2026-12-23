# What Android needs from web for launch (23 Dec 2026)

One list of every **open** Android → web proposal (P-number) that a checklist row or known issue still waits on, in the
order to paste. Built from `docs/ANDROID_KNOWN_ISSUES.md`, `docs/ANDROID_PARITY_CHECKLIST.md`, `docs/rows/*.md` on
`main` and on open PRs #331–#345, every `docs/reports/WEB_PROMPT_*.md`, and two coordinator notes (the 23 Dec P166 / deadlines prompt, added here as
`docs/reports/WEB_PROMPT_23DEC_P166_DEADLINES.md`, unchanged, and the P370 follow-up below).

**Checked against web `main` at rulebook 1.143.0** (`docs/RULEBOOK.md`, `lib/canonical/dist/canonical-manifest.json`;
read only). A proposal counts as shipped when web's rulebook cites its number (web cites the Android P-number it
implements). [Likely], not [Certain]: web may have done one under other export names without citing it, and a cited
number may be only partly done.

Android's mirror is 1.139.0 (1.140.0 is PR #336). Android does not build on 1.141.0 or later until the owner says so.

## For the owner

1. Paste the releases below into a **web** chat in `project-planner-web`, one release at a time, top first. Each row
   names the file that already holds its paste-ready text; where none does, the row's ask is the text to paste.
2. Answer the owner questions in the table before web starts that release.
3. When web reports a version, type `rulebook X.Y.Z merged` in the Android chat.

Ranking: (1) core flows for testers (Home, schedule, warnings, H&S signing, annual leave, timesheets, for staff and
operatives), (2) pay and access correctness, (3) other parity, (4) polish.

## Already shipped on web main — Android can build (after "Sync rulebook 1.143.0")

| P | Shipped in | Unblocks | Rows |
|---|---|---|---|
| P233 | 1.140.0 | A reviewer's new amount (`timesheetEntryAmountEdit`, `timesheetReviewAmountEdit`); PR #336 syncs it | A67 |
| P35 | 1.141.0 | Getting started card's team count (`onboardingTeamCount`) | A13 |
| P36 | 1.141.0 | Who may open Clients and Job types (`canOpenClients`, `canOpenJobTypes`) | A45, A11 |
| P111 (b) | 1.141.0 | Company logo path and write (`companyLogoStoragePath`, `companyLogoWriteFields`) | A71, A73, A76 |
| P301 | 1.141.0 | Home quick action order and hint keys | A11, A12 |
| P235 | 1.142.0 | Timesheet export by email and the timesheet PDF | A66 |
| P236 | 1.143.0 | The Weekly report's figures, sections and words (the report itself still waits on P542) | A35 |

Proposals cited by the rulebook **up to 1.139.0** are already in Android's mirror; where a row still names one (for
example P17, P19, P31, P68, P76, P155, P222–P231, P232, P234, P330, P370, P380, P400, P410), what is left is Android
work or a later P-number listed below, not a web ask.

## Open proposals, in paste order


### Release 1 — Warnings, schedule and deadlines (core flows)

| # | P | What it unblocks | Rows (known issues) | Paste-ready text | Owner question |
|---|---|---|---|---|---|
| 1 | P166 | Warnings lists the unbooked-labour and annual-leave rows (most of the iPhone's list); Home's Warnings chip stops showing "–"; Book labour can book fully unbooked people. | A34 (#108, #109, #144, #394) | `docs/reports/WEB_PROMPT_23DEC_P166_DEADLINES.md` | Where web and iOS build the people input differently (placeholder rows, name fallback), web must ask you. Check first: 1.143.0 added `unbookedLabourInputFromRecords` for the Weekly report, which may already cover part (b). |
| 2 | P21 | Operatives see their own deadlines (today: "Your deadlines aren't on Android yet"); a deadline with no start date gets its pace line. | — (#17) | `docs/reports/WEB_PROMPT_23DEC_P166_DEADLINES.md` | If web and iOS differ on who sees a deadline, web asks you. |
| 3 | P26 | Which jobs a person's lists load also counts the jobs of their tasks and deadlines (item 37 is the deadline part above). | A74 (#11, #20, #73, #210) | `docs/reports/WEB_PROMPT_P100_P115.md`, `docs/reports/WEB_PROMPT_23DEC_P166_DEADLINES.md` | — |
| 4 | P64 | The unbooked, leave and materials cards on Warnings (follows P166). | A34 (#67, #108, #109) | `docs/reports/WEB_PROMPT_P150_P166.md`, `docs/reports/WEB_PROMPT_P62_P71.md` | — |
| 5 | P63 | Dismiss on Warnings, with the admins' notice. | A34 (#67, #109, #154) | `docs/reports/WEB_PROMPT_P100_P115.md`, `docs/reports/WEB_PROMPT_P130_P142.md` | — |
| 6 | P72 | The notice sent when a booking edit or delete reopens an overtime line, and the booking-change notices; Android sends none today. | A32, A34, A81 (#55, #67) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md`, `docs/reports/WEB_PROMPT_P60_P74.md` | — |
| 7 | P74 | Edit booking offers the iPhone's slot chips and writes a named slot the same way. | A32 (#58) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md`, `docs/reports/WEB_PROMPT_P60_P74.md` | — |
| 8 | P73 | Daily Overview's edit sheets: the remaining booking-hours pieces. | A26, A32 | `docs/reports/WEB_PROMPT_P60_P74.md` | — |
| 9 | P14 | Who may book whom from Daily Overview and Book labour. | A26, A28 | none: write it from the known issue | — |
| 10 | P214 | Book labour lists fully unbooked people as bookable (today: by name only). | A28 (#144) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md` | — |
| 11 | P216 | Book labour's role chips (`personRoleChips`). | A28 (#144) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md` | — |
| 12 | P215 | One operative booked onto a job gets the same slot choices as on the iPhone. | — (#144) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md` | — |
| 13 | P157 | Job scheduling grid shows a subcontractor's cell as the iPhone does. | A29, A30 (#92) | `docs/reports/WEB_PROMPT_P150_P166.md` | — |
| 14 | P430 | My Schedule's "Add this week to Calendar" (the events' times and text). | A27 (#270, #331) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md`, `docs/reports/WEB_PROMPT_P430_P431.md` | — |
| 15 | P431 | My Schedule calendar export, part 2. | A27 (#270, #331) | `docs/reports/WEB_PROMPT_P430_P431.md` | — |
| 16 | P217 | The booking toast after someone books you (which notice to show, once). | — (#145) | none: write it from the known issue | — |
| 17 | P310 | Warnings settings: the detection period and excludable-users list as the rulebook reads them. | — (#210) | none: write it from the known issue | — |
| 17b | P544 | Warnings' clash cards: one rulebook builder for a clash's entries (`clashCardEntry`), so the clash card's words and its Dismiss come from `warningCard` / `warningDismissRequest`. | A34 (#466) | `docs/reports/WEB_PROMPT_P544.md` (branch warnings-dismiss-149) | The hours text differs between web and iOS ("7.25h"): which one? |

### Release 2 — Timesheets and pay (core flows, pay correctness)

| # | P | What it unblocks | Rows (known issues) | Paste-ready text | Owner question |
|---|---|---|---|---|---|
| 17a | P542 | The Weekly report's timesheet inputs (which signed weeks feed it, each pay run's sheet): without them Android cannot show the report's pay. | A35 (#463) | `docs/reports/WEB_PROMPT_P542.md` (open PR weekly-report-143) | — |
| 18 | P490 | A person can sign their own timesheet on Android (what the signature puts on the sheet). | A65 (#402) | `docs/reports/WEB_PROMPT_P490_P493.md` (open PR timesheets-own-save) | — |
| 19 | P491 | The signed-copy step of every timesheet save. | A65 (#402) | `docs/reports/WEB_PROMPT_P490_P493.md` (open PR timesheets-own-save) | — |
| 20 | P492 | The price work and expense entry forms (blank titles, ids, date checks). | A65 (#402) | `docs/reports/WEB_PROMPT_P490_P493.md` (open PR timesheets-own-save) | — |
| 21 | P493 | Clearing signatures: one rule for `approvedAt`. | A65 (#402) | `docs/reports/WEB_PROMPT_P490_P493.md` (open PR timesheets-own-save) | **Owner question:** when a signature is cleared, does `approvedAt` go too (iPhone) or stay (web)? |
| 22 | P494 | The own timesheet shows which lines the line manager adjusted or declined. | A65 (#403) | none: write it from the known issue | — |
| 23 | P495 | Which pay profile counts for a person with former ids (private pay "rate not set" today). | A65 (#404) | none: write it from the known issue | — |
| 24 | P496 | A rulebook name for the pay-rate history collection (`operativeDayRateHistory`). | A65 (#405) | none: write it from the known issue | — |
| 25 | P22 | Timesheets landing / user and operative timesheet lists: the remaining pieces. | A65, A66 | `docs/reports/WEB_PROMPT_P84_P94.md` | — |
| 26 | P84 | Payrun snapshot counts booking changes on signed sheets. | A36 (#70) | `docs/reports/WEB_PROMPT_P84_P94.md` | — |
| 27 | P93 | Payrun snapshot's pay-gate sentence. | A36 (#70) | `docs/reports/WEB_PROMPT_P84_P94.md` | — |
| 28 | P87 | Overtime: a PAYE admin's or manager's own approve / decline / adjust. | A68 (#72) | `docs/reports/WEB_PROMPT_P84_P94.md` | — |
| 29 | P276 | Saved overtime reports sorted newest first. | A68 (#186) | none: write it from the known issue | — |
| 30 | P277 | Overtime and PAYE range pages' words ("View Overtime", "Start", "End"…). | A68, A69 (#186) | none: write it from the known issue | — |
| 31 | P91 | PAYE claims: which claim actions work offline. | A69 (#71, #72) | `docs/reports/WEB_PROMPT_P84_P94.md` | — |
| 32 | P92 | PAYE claim evidence heading and photo rules. | A69 (#71, #76, #78) | `docs/reports/WEB_PROMPT_P130_P142.md`, `docs/reports/WEB_PROMPT_P143_P149.md` | — |
| 33 | P94 | PAYE claim report's captions, counts, logo and page numbers. | A69 (#71) | `docs/reports/WEB_PROMPT_P84_P94.md` | — |
| 34 | P79 | PAYE claim and material emails: the signer's name when a person has none (no "Project Planner"). | A49, A69 (#65, #71, #72, #78) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md`, `docs/reports/WEB_PROMPT_P100_P115.md` | — |
| 35 | P167 | Pay profiles read through the rulebook's reader on iOS too (iOS hand-off). | — (#111) | none: write it from the known issue | — |

### Release 3 — Annual leave and H&S signing (core flows)

| # | P | What it unblocks | Rows (known issues) | Paste-ready text | Owner question |
|---|---|---|---|---|---|
| 36 | P20 | My leave and Team leave show the iPhone's "Upcoming" / "Your requests" split, spans and hero figures (today: every record with its status). | A61, A62, A63, A64 (#14, #28, #46) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md`, `docs/reports/WEB_PROMPT_P62_P71.md` | — |
| 37 | P482 | My leave's two lists exactly as the iPhone (the precise version of P20 for My leave). | A61 (#14, #382, #383) | none: write it from the known issue | — |
| 38 | P500 | A manager's name on leave booked for someone (no "Your manager" guess). | A63 (#310) | `docs/reports/WEB_PROMPT_P500.md` (open PR leave-remove-other) | — |
| 39 | P470 | Issue a toolbox talk, the talk library and "Send to further operatives". | — (#371, #372, #374) | `docs/reports/WEB_PROMPT_P470_P473.md` | — |
| 40 | P471 | The signed toolbox talk PDF. | — (#371) | `docs/reports/WEB_PROMPT_P470_P473.md` | — |
| 41 | P472 | Remind people who have not signed. | — (#371) | `docs/reports/WEB_PROMPT_P470_P473.md` | — |
| 42 | P473 | H&S uploads and Quick actions. | — (#372, #374) | `docs/reports/WEB_PROMPT_P470_P473.md` | — |
| 43 | P360 | Which issues a person is asked to sign (today Android lists every issue they sign). | A54 (#260, #370, #372, #373) | none: write it from the known issue | — |
| 44 | P361 | "Signed by … at" with the time, not only the day. | — (#260, #371) | none: write it from the known issue | — |
| 45 | P465 | H&S words and timings the iPhone keeps in Swift. | — (#365) | none: write it from the known issue | — |

### Release 4 — Access and people (pay / access correctness)

| # | P | What it unblocks | Rows (known issues) | Paste-ready text | Owner question |
|---|---|---|---|---|---|
| 46 | P13 | The second-trial block at sign-in. | A4 | none: write it from the known issue | — |
| 47 | P77 | Delete my account: the outcome wording and gates. | A22, A4 (#62) | `docs/reports/WEB_PROMPT_P76_P77.md`, `docs/reports/WEB_PROMPT_P78_P83.md` | — |
| 48 | P32 | A job's Active users page and who may open it. | A39, A41 (#32) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md` | — |
| 49 | P282 | Edit user: whether the person is shown as the Super Admin. | A56 (#150) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md`, `docs/reports/WEB_PROMPT_P282_P285.md` | — |
| 50 | P283 | Add user: whether the name suggestions are a shared rule. | A57 (#151) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md`, `docs/reports/WEB_PROMPT_P282_P285.md` | — |
| 51 | P285 | Add user: when a trade is required (`inviteNeedsTrade`). | A57 (#151) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md`, `docs/reports/WEB_PROMPT_P282_P285.md` | — |
| 52 | P303 | Edit user: a trade section in `editUserAccess`. | A60 (#150) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md` | — |
| 53 | P480 | Deleting a person also finds their rows linked by id, not only by email. | A55, A56 (#380, #460) | `docs/reports/WEB_PROMPT_P540_P541.md` (open PR people-list-delete) | — |
| 54 | P481 | The "Operative deleted" notice to line managers. | A55, A56 (#381) | none: write it from the known issue | — |
| 55 | P483 | Edit user's delete alert text. | A56 (#384) | none: write it from the known issue | — |
| 56 | P540 | Manage users' delete alert: the iPhone's booking-count sentence. | — (#460) | `docs/reports/WEB_PROMPT_P540_P541.md` (open PR people-list-delete) | — |
| 57 | P61 | A rulebook reader for the `userEmails` claim document. | A18 (#47) | `docs/reports/WEB_PROMPT_P60_P74.md`, `docs/reports/WEB_PROMPT_P76_P77.md` | — |
| 58 | P23 | Organisation settings: role counts, postcode tidying and policy checks. | A70, A72, A74, A75 (#22, #73) | `docs/reports/WEB_PROMPT_P100_P115.md` | — |
| 59 | P116 | Invoicing settings: pairs that must be set together. | A76 (#73) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md`, `docs/reports/WEB_PROMPT_P130_P142.md` | — |
| 60 | P161 | Working hours: the permission level check (iOS hand-off). | A72 (#99) | `docs/reports/WEB_PROMPT_P150_P166.md` | — |
| 61 | P113 | Annual leave defaults and Schedule options saves. | A46, A73 (#73, #76) | `docs/reports/WEB_PROMPT_P100_P115.md` | — |
| 62 | P230 | Add user: the invite placeholder (remaining part). | — (#151) | `docs/reports/WEB_PROMPT_P226_P231.md`, `docs/reports/WEB_PROMPT_PRIORITY_17DEC.md` | — |
| 63 | P284 | Add user: whether the rulebook copies iOS or iOS copies the rulebook. | — (#151) | `docs/reports/WEB_PROMPT_P282_P285.md` | — |
| 64 | P350 | Search and filter on Managers / Operatives / Manage users. | A58 (#251) | `docs/reports/WEB_PROMPT_P350_P352.md` | — |
| 65 | P257 | Which device-owned fields a phone may write. | A15 (#166) | none: write it from the known issue | — |
| 66 | P156 | Write metadata keys check. | — (#91) | `docs/reports/WEB_PROMPT_P150_P166.md` | — |
| 67 | P158 | Auth claims marker version. | — (#93) | `docs/reports/WEB_PROMPT_P150_P166.md` | — |

### Release 5 — Other parity (jobs, site, materials)

| # | P | What it unblocks | Rows (known issues) | Paste-ready text | Owner question |
|---|---|---|---|---|---|
| 68 | P28 | Site map placement, audit chips and stats, variations by legacy id, H&S hub stats. | A44, A52, A53, A54 (#25, #77, #78, #79) | `docs/reports/WEB_PROMPT_P130_P142.md` | — |
| 69 | P10 | Job site audit create and drafts. | A53 | `docs/reports/WEB_PROMPT_P130_P142.md` | — |
| 70 | P241 | Deadline writes (reschedule, progress, complete, edit). | A43 (#155) | none: write it from the known issue | — |
| 71 | P242 | Attach a file or site audit to a deadline. | A43 (#155) | none: write it from the known issue | — |
| 72 | P541 | Deadlines Timeline layout. | A43 (#461) | `docs/reports/WEB_PROMPT_P540_P541.md` (open PR people-list-delete) | — |
| 73 | P238 | Task attachments and proof photos on New / Edit / Complete. | A42 (#154) | none: write it from the known issue | — |
| 74 | P239 | Task notices: P239, was P63) … | A42 (#154) | none: write it from the known issue | — |
| 75 | P240 | Tasks offline: P240) … | A42 (#154) | none: write it from the known issue | — |
| 76 | P153 | Task search: no rulebook function does it, so Android has no search box until web adds one (proposal **P153**) … | A42 (#87) | `docs/reports/WEB_PROMPT_P150_P166.md` | — |
| 77 | P154 | Pruning remembered task filters. | A42 (#88) | `docs/reports/WEB_PROMPT_P150_P166.md` | — |
| 78 | P245 | Task writer-name export: P245 asks for a writer-name export) … | — (#154) | none: write it from the known issue | — |
| 79 | P246 | Task edits write only the fields changed. | — (#154) | none: write it from the known issue | — |
| 80 | P286 | Edit job takes the stored job row as it is. | A40 (#149) | none: write it from the known issue | — |
| 81 | P287 | Job created notices: Web proposals P286 (`jobSaveFields` to take the `parseJobDocument` row as it is) and P287 (`jobCreatedNotices` to name the creator itself) … | A40 (#149) | none: write it from the known issue | — |
| 82 | P132 | Variations: the stored map, status change and save. | A52 (#159) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md`, `docs/reports/WEB_PROMPT_P130_P142.md` | — |
| 83 | P133 | Variations: renumber and reorder. | A52 (#159) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md`, `docs/reports/WEB_PROMPT_P130_P142.md` | — |
| 84 | P247 | Variations addendum (P132). | A52 (#159) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md`, `docs/reports/WEB_PROMPT_PRIORITY_17DEC.md` | — |
| 85 | P248 | Variations addendum (P133). | A52 (#159) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md`, `docs/reports/WEB_PROMPT_PRIORITY_17DEC.md` | — |
| 86 | P140 | Variations Excel export words. | A52 (#79) | `docs/reports/WEB_PROMPT_P130_P142.md` | — |
| 87 | P106 | Subcontractor firm editor. | A46 (#76) | `docs/reports/WEB_PROMPT_P100_P115.md` | — |
| 88 | P107 | Subcontractor operative editor. | A46 (#76) | `docs/reports/WEB_PROMPT_P100_P115.md` | — |
| 89 | P110 | Insurance & accreditations share links. | A47 (#33, #75) | `docs/reports/WEB_PROMPT_P100_P115.md`, `docs/reports/WEB_PROMPT_P130_P142.md` | — |
| 90 | P27 | Wholesalers search, city, address, order stats. | A51 (#24) | `docs/reports/WEB_PROMPT_P100_P115.md`, `docs/reports/WEB_PROMPT_P62_P71.md` | — |
| 91 | P290 | Wholesaler contacts stored without an id. | A51 (#165) | none: write it from the known issue | — |
| 92 | P340 | Materials list parts: P340 … | A48 (#240) | `docs/reports/WEB_PROMPT_P340_P342.md` | — |
| 93 | P341 | Materials list parts: P341 … | A48 (#240) | `docs/reports/WEB_PROMPT_P340_P342.md` | — |
| 94 | P342 | Materials list parts: P342, P68 … | A48 (#240) | `docs/reports/WEB_PROMPT_P340_P342.md` | — |
| 95 | P82 | Material catalogue category chips. | A48, A50 (#240) | `docs/reports/WEB_PROMPT_P78_P83.md` | — |
| 96 | P295 | Catalogue saves offline list. | A50 (#201) | none: write it from the known issue | — |
| 97 | P296 | Catalogue Replace words: (c) [Certain] **iOS's Replace words** ("Erases every current catalogue item…", "all current catalogue items will be erased") are kept word for word, s … | A50 (#201) | none: write it from the known issue | — |
| 98 | P402 | One-off email rows counted as the iPhone does. | A49 (#300) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md` | — |
| 99 | P403 | Repeated one-off addresses. | — (#300) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md` | — |
| 100 | P405 | Send retry: does not retry by itself (P405) … | A49 (#300) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md` | — |
| 101 | P510 | Resend review statuses: beginSend`, `MaterialsResendIncludeExcludeSheet`) differ from iOS: (1) [Certain] each line's status ("Draft", "Sent for quote", "Ordered") is the app' … | A49 (#420) | `docs/reports/WEB_PROMPT_P510.md` (open PR materials-order-emails) | — |
| 102 | P69 | Material delivery editor: not built: the required delivery editor (the message uses the rulebook's `defaultMaterialDeliveryRequiredAt`, the next working day at its default time … | — (#65) | `docs/reports/WEB_PROMPT_P62_P71.md` | — |
| 103 | P75 | Change a subcontractor booking's people. | A33 (#59, #146) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md`, `docs/reports/WEB_PROMPT_P60_P74.md` | — |
| 104 | P218 | Subcontractor booking names write. | A33 (#146) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md` | — |
| 105 | P219 | Firm list filter and sort. | — (#147) | none: write it from the known issue | — |
| 106 | P220 | Subcontractor custom hours. | — (#147) | none: write it from the known issue | — |
| 107 | P351 | Qualifications editor: **Web proposal P351** (`docs/reports/WEB_PROMPT_P350_P352 … | A59 (#252) | `docs/reports/WEB_PROMPT_P350_P352.md` | — |
| 108 | P352 | Qualification library management. | A59 (#252) | `docs/reports/WEB_PROMPT_P350_P352.md` | — |

### Release 6 — Polish and infrastructure

| # | P | What it unblocks | Rows (known issues) | Paste-ready text | Owner question |
|---|---|---|---|---|---|
| 109 | P302 | Home tile titles from the organisation's labels. | A11, A12 (#205) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md` | — |
| 110 | P5 | Background push badge numbers. | A14 (#81) | `docs/reports/WEB_PROMPT_P143_P149.md` | — |
| 111 | P270 | Push test notice words: P270 for web: export the `push_test` row's words (for example `PUSH_TEST_NOTICE_TITLE` / `PUSH_TEST_NOTICE_MESSAGE`, or a `pushTestNotice(actor)` row  … | A19 (#180) | none: write it from the known issue | — |
| 112 | P263 | Profile photo redraw numbers. | A18 (#172) | none: write it from the known issue | — |
| 113 | P160 | Profile hours as days: hours use the rulebook's `formatOverviewHours` (P160 asks for a days export) … | A18 (#97) | `docs/reports/WEB_PROMPT_P150_P166.md` | — |
| 114 | P12 | Login visual parity: waits on P12) visual check (wave 2): every size, spacing, colour and wording against iOS … | A2 | `docs/reports/WEB_PROMPT_P36_P59.md` | — |
| 115 | P8 | Client error reporting: client error reporting waits on P8 … | A78 | `docs/reports/WEB_PROMPT_P143_P149.md` | — |
| 116 | P78 | Firebase links without a token; download size cap. | A24 (#64) | `docs/reports/WEB_PROMPT_P130_P142.md`, `docs/reports/WEB_PROMPT_P78_P83.md` | — |
| 117 | P80 | File report label on every file. | A24 (#66) | `docs/reports/WEB_PROMPT_P130_P142.md`, `docs/reports/WEB_PROMPT_P78_P83.md` | — |
| 118 | P117 | Data health panel words: **Proposal P117 (web `lib/canonical`):** `dataParitySummary` / `dataParityLogEntry` word a check that compared nothing (`checked` empty) as "all lists … | A25 (#74) | `docs/reports/WEB_PROMPT_P130_P142.md` | — |
| 119 | P150 | Pack the offline lists: P150 still asks web to pack them so all three apps read one list … | A81 (#53) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md`, `docs/reports/WEB_PROMPT_P150_P166.md` | — |
| 120 | P152 | Pending outbox overlay on lists. | A81 (#53) | `docs/reports/WEB_PROMPT_P150_P166.md` | — |
| 121 | P390 | Read timing parameters: the 15 and 2 minutes copied from iOS and web as engineering parameters until P390) … | A79 | none: write it from the known issue | — |
| 122 | P243 | Local reminder plans: Web proposal P243 (shared reminder plans and the timesheet reminder audience) … | A77 (#156) | none: write it from the known issue | — |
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
| 133 | P165 | Account sync input: 0 (row 5, P165)** (branch `rb132-account-sync-input`): Android now passes each person's `sameEmailUserIds` from `rosterPeople`, as iOS passes `AppUser … | — (#107) | `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md`, `docs/reports/WEB_PROMPT_P150_P166.md` | — |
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
| 144 | P66 | Task attachments (older number). | — (#154) | `docs/reports/WEB_PROMPT_P62_P71.md`, `docs/reports/WEB_PROMPT_P84_P94.md` | — |
| 145 | P70 | Local reminder refresh after a save. | — (#73) | `docs/reports/WEB_PROMPT_P100_P115.md`, `docs/reports/WEB_PROMPT_P62_P71.md` | — |
| 146 | P168 | iOS session proposal: proposal P168 (for an iOS session) … | — (#116) | none: write it from the known issue | — |

## Not from a P-number

- **P370 follow-up** (review of #332): `secondBookingPrompt` should take every request in the save, answer "do not
  ask" for more than one, and say who is asked (self-booking only); today RULEBOOK §10 leaves both to the caller
  (`BookLabourModel.kt:619`, `BookingSaver.kt:222`). No P-number yet; no prompt file.
- **The step-5 audit** (every decision Android makes in its own code, owner brief 23 Dec) is not logged in the repo
  yet, so its items are not listed here.

