# Android known issues

| # | Issue | Effect | Plan |
|---|---|---|---|
| 1 | Hilt 2.61 can't read Kotlin 2.5 class metadata by itself | The build fails in `hiltJavaCompileDebug` without the workaround | `kotlin-metadata-jvm` 2.5.0 is added to the processor path in `app/build.gradle.kts`. Remove it when a Hilt release supports Kotlin 2.5. |
| 2 | Compose 1.13 needs compileSdk 37.2 | None for users | compileSdk is 37.2; minSdk 29 and targetSdk 36 are unchanged. Android Lint warns that targetSdk isn't the newest (37); raising it is a separate, tested change. |
| 3 | CI runs the rulebook tests on API 36 only | Android 10 (API 29) isn't covered by CI | The API 29 emulator image's WebView is too old and can't be updated without the Play Store. Check Android 10 by hand on a real phone (or a Play image) before any tester build. |
| 4 | The data-parity fixture is mirrored and its sha checked, but not run | Android's merge code isn't proven yet | It needs Android's own data layer (Phase 5), as on iOS. |
| 5 | Engine speed and memory measured only on an emulator on an Apple M4 | A budget phone will be slower | Measure on a real phone before the first tester build. |
| 6 | Placeholder launcher icon | Looks unfinished | The owner supplies the real icon. |
| 7 | ~~A tab's view model belongs to the Activity, so it outlives sign-out~~ **Fixed** | — | Tab view models now belong to the signed-in person and organisation (`SessionViewModelScope`) and are cleared on sign-out, a gate closing, or another account or organisation; they survive rotation. `SessionViewModelScopeTest` checks it. |
| 8 | Daily Overview's heading (`dailyOverviewDay` `dayLabel`) is made with the platform's date formatting (`Intl`), so it differs by WebView version: "Tuesday 17 November 2026" on the Android 16 emulator, "Tuesday, 17 November 2026" on Node and Android 17. Every other field of the 19 golden days matches | The heading's comma can differ between phones and from web | Web fix: build the label without `Intl` (proposal P18). Then remove `@Ignore` from `DailyOverviewContractTest.everyGoldenDayHasTheContractsDayLabel` and the exclusion beside it. Found 8 Dec by CI. |
