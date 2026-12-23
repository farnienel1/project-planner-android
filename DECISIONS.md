# Decisions (Android)

Decisions the coordinator made without asking, with the reason. The owner can overturn any of them.
Newest first. Tags: [Certain] / [Likely] / [Guessing].

## 23 Dec 2026

1. (**Replaced the same day**, see "23 Dec 2026, later" 1.) **Merging stops until the owner approves.** His 23 Dec brief says "Do not force-push, merge to main or publish to
   Google Play without my approval." This replaces the 20 Dec go-ahead to merge green, reviewed PRs. PRs are still
   built, tested in CI and independently reviewed; they then wait in a list for his approval. No autoland job runs.
2. **iOS vs web differences go to the owner first** ("Where they disagree tell me first", 23 Dec). Builders do not
   choose; each one found is listed in the next report. Where the rulebook answers, the rulebook wins (it binds every
   platform) and any conflict with the web app is logged here.
3. **The architecture stays.** Native Kotlin and Compose with Hilt. Every business answer comes from `RulebookEngine`
   (AGENTS.md hard rule 3). No rewrite.
4. **One PR per feature, several features at once.** The brief says to finish each feature before starting another.
   Each builder finishes one feature end to end before its next. Up to three builders run at once, on areas that do
   not share files. That is the only way to fit the deadline.
   (Changed in the evening: see "Finish before starting" below.)
5. **Rulebook 1.139.0 is synced first** (PR #329). It brings order emails (P400, P401, P440), the warnings priorities
   (P380) and the timesheet rules (P232, P234). Every P0 item below depends on it. Feature branches are built on top of
   it and say so.
6. **A local Android SDK was installed** in the cloud container (`/opt/android-sdk`, API 37.2, build tools 37.0.0), so
   code is compiled and unit-tested before each push. The container's network proxy sometimes answers "not found" for
   library files that exist, and Gradle then remembers them as missing; a small retrying mirror on 127.0.0.1
   (container only, never committed) fixed that. Each build uses about 3–4 GB of the container's 15 GB, so at most
   three builders compile at once; the coordinator does not run its own full build while they do. There is **no emulator** here (no hardware virtualisation), so
   screen tests run only in CI's emulator job (`app-ui-tests`). Nothing has run on a real phone unless the owner
   says he tested it. Features are therefore marked "Built, not device-tested" until he does.
7. **`ANDROID_PARITY.md`** (new, repo root) is the feature-level list the owner asked for, checked against the Kotlin.
   `docs/ANDROID_PARITY_CHECKLIST.md` (one row per iPhone screen) stays as the detailed record.

8. **Warnings on Home show "–", not 0, while two warning kinds are missing** (PR #331). Android cannot list unbooked
   labour or annual-leave clashes until web publishes P166; on the iPhone those are usually most of the list. "0" or
   "All clear" would be a guess; "–" is what the iPhone shows for a figure it does not know. The owner may prefer the
   partial count with a note: asked 23 Dec.

## 23 Dec 2026, later

1. **Merging:** asked, the owner answered "Yes, merge each once green and reviewed". Force-pushing and publishing to Google
   Play still need his approval.
2. **No temporary rules** (owner): "every shared decision lives in the rulebook … If the rulebook has no function for a
   decision, stop and report it. Do not build a temporary version."
3. **New rulebook versions:** since the owner let the two chats work together directly, Android takes a version once web has
   merged it and it has been checked on web `main`, in its own sync PR, and tells him.
4. **Clients and Job types** (owner, all four recommendations taken): the list is in name order; a client's page lists
   projects and small works; `updatedAt` is saved on add and edit, and an emptied field stays `""`; Delete client is for
   admins only. Android builds the pages when the rulebook has them (P561-P568).
5. **Pay:** a declined price work or expense item whose amount the line manager then retypes pays the new amount (owner).
6. **Crash reports** use Firebase Crashlytics (owner). It replaces the 8 December decision not to use it. Release builds
   only, no personal data. The owner switches it on in the console after #379 has merged.
7. **Finished changes are tested together** in one combined PR and merged with a merge commit, because one full run is 17
   jobs and GitHub runs about 20 at once. Sharing one app build between the eight screen-test parts was measured (3 min
   45 s each) and not done: it adds a second wait in the queue.
8. **When a change was queued** (sync list) is written with `claimEvidencePhotoStampText`, which gives the iPhone's words
   there. It is named for claim photos: ask web for a neutral name if that text ever changes.
9. **A variation's job name** is the rulebook's `jobLine`. With no number and no site, web writes "Job" and the iPhone leaves
   it empty; Android keeps Add off until the owner chooses (P591).
10. **The PAYE note on Edit booking** shows only to people who may see that person's pay (`canViewPersonPay`), as the
    rulebook says.
11. **Warnings about erased people are dropped on every app** (owner, 23 Dec: "yes, ask web to drop the erased people
    warnings"). The rulebook already leaves them out except on double bookings; web was asked to add it there (P598).
    Android adds no filter of its own and gets it with the sync.
12. **Commits name no model** (AGENTS.md). Commits before 14:27 UTC on 23 Dec carry one; they are not rewritten, because
    that needs a force-push.
13. **Finish before starting.** Building across about 26 screens at once left nearly everything "in progress" and 7 of 82 finished. No new
    screen is started until every open change has merged or been left out by name; then only the seven core flows.
14. **"Add variation" stays hidden until P596.** The job name it stores is made by hand on web and iPhone, and the rulebook has no function for it.
    Editing a variation and changing its status don't need it.
15. **Clearing the phone's saved copy at sign-out is its own change** (`signout-clear-cache-147`), so crash reports and the currency choice can land first.

## Blocked on the owner

Each item says exactly what is needed. Work carries on with everything else meanwhile.

1. (**Given on 23 Dec**: merge each once green and reviewed.) **Approval to merge.** PR #329 (Sync rulebook 1.139.0) and every feature PR after it wait for "merge #N" from the
   owner. Feature branches are built on #329, so #329 first.
2. **Web rulebook releases for the P0 items Android cannot build without** (web prompts already written, in
   `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md`): P166 / P64 (warnings rows for unbooked labour and annual leave), P470
   (issuing toolbox talks), P360 / P361 (H&S Overdue and scheduled talks), P471–P473 (signed talk PDF, remind, uploads),
   P482 (leave "Upcoming" and "Your requests"), P72 (overtime-reopen notice), P233 (reviewer's edited amount), P21
   (an operative's own deadlines: the iPhone's assignee filter is in Swift, not the rulebook; known issue #17). The
   owner pastes the prompt into a web chat and types `rulebook <version> merged` here when each lands. (Since 23 Dec: most have
   shipped, and the two chats talk directly. What is still coming: `docs/coordinator/WEB_NEXT.md`.)
3. **iOS vs web disagreements** (his rule: tell him first). See "iOS vs web disagreements" in `ANDROID_PARITY.md`.
4. **A real-phone test** of each core flow once its PR merges: nothing is device-tested until he does.
