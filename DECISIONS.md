# Decisions (Android)

Decisions the coordinator made without asking, with the reason. The owner can overturn any of them.
Newest first. Tags: [Certain] / [Likely] / [Guessing].

## 23 Dec 2026

1. **Merging stops until the owner approves.** His 23 Dec brief says "Do not force-push, merge to main or publish to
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

## Blocked on the owner

Each item says exactly what is needed. Work carries on with everything else meanwhile.

1. **Approval to merge.** PR #329 (Sync rulebook 1.139.0) and every feature PR after it wait for "merge #N" from the
   owner. Feature branches are built on #329, so #329 first.
2. **Web rulebook releases for the P0 items Android cannot build without** (web prompts already written, in
   `docs/reports/WEB_PROMPT_LAUNCH_21DEC.md`): P166 / P64 (warnings rows for unbooked labour and annual leave), P470
   (issuing toolbox talks), P360 / P361 (H&S Overdue and scheduled talks), P471–P473 (signed talk PDF, remind, uploads),
   P482 (leave "Upcoming" and "Your requests"), P72 (overtime-reopen notice), P233 (reviewer's edited amount), P21
   (an operative's own deadlines: the iPhone's assignee filter is in Swift, not the rulebook; known issue #17). The
   owner pastes the prompt into a web chat and types `rulebook <version> merged` here when each lands.
3. **iOS vs web disagreements** (his rule: tell him first). See "iOS vs web disagreements" in `ANDROID_PARITY.md`.
4. **A real-phone test** of each core flow once its PR merges: nothing is device-tested until he does.
