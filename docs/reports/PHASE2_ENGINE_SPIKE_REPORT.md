# Phase 2: rule-engine spike report

**Date:** 8 Dec 2026.

**Throwaway project:** `scratchpad/spike` (outside every repo). Nothing in any repo was created or changed.

**What was tested:** the real packed rulebook from web `main` `d58b80d`:
- rulebook **1.113.3**;
- `canonical-business.js`, 1,870,190 bytes, sha `bea400f3…`.

It ran in **`androidx.javascriptengine` 1.1.1 (JavaScriptSandbox)**. The test was built with AGP 9.5.3, Gradle 9.9.3, minSdk 26 and target 36.

**Device:** Android emulator "Pixel 8":
- Android 17 (API 37), Google Play image, arm64, on an Apple M4;
- WebView `com.google.android.webview 145.0.7632.218`.

## Result: **7 of 7 pass. Parity is 100%.**

| Check (iOS twin) | Result | Tag |
|---|---|---|
| `JavaScriptSandbox.isSupported()` | **true** | [Certain] |
| Optional features | All 7 available: evaluate without size limit, heap limit, termination, promises, array buffers, wasm, console | [Certain] |
| Pack integrity (`RulebookParityTests`) | Pass: script sha = `.sha256` = manifest; `rulebookStamp()` 1.113.3 and its sha = `RULEBOOK.md` and the manifest; contract and data-parity shas = manifest; all **2,510** manifest exports present; `rulebookVersionLabel` → "Rules 1.113.3" | [Certain] |
| Parity fixture (`CanonicalParityFixtureTests`) | **482 / 482 pass**, run in batches of 50 through the Kotlin gateway | [Certain] |
| Cross-platform contract (`CrossPlatformContractTests`, script parts) | **67 / 67 samples read as expected**, **9 / 9 builder samples** match their packed writer, every reader is packed | [Certain] |
| Time zones and ICU | **421 / 421 probes** identical to Node (V8, ICU 78.2, tzdata 2025c) running the same script, including the **13 hand-checked cases** | [Certain] |
| Isolate death and recovery | Pass **after a fix**; see below | [Certain] |

**What the 421 time-zone probes covered:**
- `organizationTimeZone` for GB, NZ, US, IE, IN, AU, blank, null and unknown;
- `dayKeyInOrganizationZone` and `offlineLastUpdatedLabel` at 20 tricky instants in 10 zones:
  - both UK clock changes in 2026;
  - London and Auckland local midnight;
  - both New Zealand clock changes;
  - Chatham (+12:45), Kiritimati (+14), Lord Howe (half-hour DST), India (+5:30);
  - the year end and a leap day;
- raw `Intl.DateTimeFormat` output in each zone;
- `localeCompare` with accent-insensitive sorting;
- `toLocaleString('en-GB')`.

Node gave identical answers with the Mac set to Honolulu or London time, so the phone's own zone does not leak in.

## Measurements (emulator on an M4, second run; first run in brackets)

| What | Time |
|---|---|
| Read the 1.9 MB script and check its sha | 88 ms (64) |
| Connect to the sandbox | 173 ms (294) |
| Load the script into a new isolate (cold) | 389 ms (354) |
| **Total from nothing to ready** | **about 0.6–0.7 s** (done once, at app start, in the background) |
| Load into a second isolate (sandbox already running) | 79 ms (161) |
| One rule call, one process crossing: median / 95th percentile / worst | **1.2 ms / 6.5 ms / 32 ms** |
| 200 calls in **one** batched evaluation | 42 ms (**0.21 ms per call**) |
| The 482 parity cases one call at a time | 1,294 ms |
| The same 482 cases in batches of 50 | **314 ms** (4× faster) |
| Memory: sandbox process (V8 + script, after all tests) | about **170 MB** |
| Memory: the app process (test, with fixtures loaded) | about 160 MB |

## What I learned that changes the design

1. **A memory blow-up kills the whole sandbox, not just the isolate.** [Certain]
   - When a script exceeds the heap limit (I forced it with a 512 MB limit), the next `createIsolate` fails with `SandboxDeadException`.
   - The master prompt's "recreate the isolate and retry once" is **not enough**.
   - The gateway must **reconnect the sandbox, make a new isolate, reload the script, then retry the call once**. Measured: **251 ms**.
   - While that happens, a call returns "no answer". Following the iOS rule, the screen shows "Couldn't load the rules — try again", never a guessed number.
2. **Batching matters, but single calls are already fast.** [Certain] One crossing costs about 1 ms typically and up to about 30 ms. A screen that needs dozens of rule answers should ask for them in one batch: about 0.2 ms each.
3. **The large script loads without workarounds** on this WebView, because it has "evaluate without transaction limit". [Certain] Older WebViews may lack it (see below).
4. **`performance.memory` is not available** in the sandbox, so JS heap use can't be read from inside. [Certain] Memory has to be watched from outside, through the process.

## Recommendation

- **Engine:** JavaScriptSandbox (`androidx.javascriptengine`), confirmed. [Certain for this emulator]
- **Gateway design:**
  - one sandbox and one long-lived isolate, started in the background at app launch;
  - the sha checked before loading; if it doesn't match, the engine refuses to start;
  - calls batched per screen;
  - on any engine death: reconnect, reload, retry once, otherwise "no answer".
- **Fallback for unsupported phones:** support depends on the **WebView version**, which Google Play updates on its own, not on the Android version.
  - My recommendation: a clear screen, "This phone needs an update to Android System WebView", with a button to its Play Store page. Not a second bundled engine.
  - A bundled V8 would add size and a second engine to keep correct. [Likely]
  - **Not yet proven on an old phone**; see "not checked" below.
- **minSdk 26 (Android 8)** still looks right: the library supports it. [Likely]

## What I did NOT check

- **Old Android or old WebView.** Everything ran on one new emulator (Android 17, WebView 145). I have **not** tested an Android 8 image or an old WebView, so I don't yet know what `isSupported()` and the size-limit feature say there.
  - This needs a one-off download of an Android 8 emulator image (about 1 GB) from Google, plus a WebView update inside it.
- **A real phone.** None was tested.
- **The data-parity fixture.** Only its sha was checked. Running it needs Android's own data-merge code, which arrives in Phase 5 (iOS runs it through its stores too).
- **Speed on a slow phone.** The numbers are from an M4 Mac; a budget phone will be several times slower.
- **Heap limit.** I used 512 MB. The right limit for real use isn't measured yet.
- **The gateway code.** The spike's `SpikeEngine` is a prototype. It uses `org.json`; the real app will use kotlinx.serialization types, as planned.

## Side effects on your Mac

- Gradle 9.9.3 was downloaded (checksum verified) into the scratch folder.
- Gradle's library cache was created in `~/.gradle`.
- Gradle installed **Android SDK Platform 36** and **Build-Tools 36.0.0** into `~/Library/Android/sdk`. Their licences were already accepted.
- A test app "PP engine spike" (`us.projectplanner.spike`) is installed on the Pixel 8 emulator.
- The emulator is still running.

---

## Addendum: Android 8 test (8 Dec 2026)

**Device:** emulator "PP Android 8 (API 26, test)":
- Android **8.0.0**, Google APIs arm64 image (Google's own download, sha1 verified);
- **no Play Store**, because Google publishes no arm64 Play image for Android 8;
- WebView **58.0.3029.125**, the one it shipped with in 2017.

**Result:** `JavaScriptSandbox.isSupported()` = **false**. The app refused to start the rule engine with a clear error: no crash, no wrong numbers. [Certain]

**What a real Android 8 or 9 phone has:**
- Chrome 138 was the last version shipped to Android 8 and 9.
- Chrome 139 (August 2025) needs Android 10 or newer.
- So, kept up to date through Play, an Android 8 or 9 phone is **frozen at WebView 138** with no further security fixes. That assumes WebView follows Chrome's cut-off. The Chromium notice deprecates Android 8 and 9 for the whole codebase, but I found no WebView-specific page. [Likely]
- Whether WebView 138 passes `isSupported()` and has the large-script feature is **not verified**: I could not install WebView 138 on this emulator without the Play Store.
- Phones that never updated WebView fail, exactly as shown here.

**Recommendation change: minSdk 29 (Android 10) instead of 26.**
- Android 10 and newer still receive current WebView updates, so the rule engine stays supported and patched.
- Android 8 and 9 were about 10% of Android phones in April 2025, and fewer now. [Likely]
- If you keep Android 8, the app must show "This phone can't run Project Planner — please update Android System WebView", and some phones will never be able to.

**Sources:**
- Chromium developer notice: https://groups.google.com/a/chromium.org/g/chromium-dev/c/vEZz0721rUY
- 9to5Google, 26 Jun 2025: https://9to5google.com/2025/06/26/google-chrome-android-versions-no-longer-supported-2025/
- javascriptengine release notes (1.1.1 fixed a wrong `isSupported()` answer): https://developer.android.com/jetpack/androidx/releases/javascriptengine
