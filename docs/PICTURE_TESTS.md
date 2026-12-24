# Picture tests

They draw the app's own pages on a computer, with made-up samples, and compare each with a picture kept in
`app/src/test/pictures`. A changed word, colour, size or gap fails the test and shows where. They are Android's twin of
the iPhone's `FixedSampleScreenSnapshotTests` (owner, 24 Dec 2026: "What does web app ios say? Go with that").

No phone or emulator is needed: they are part of `testDebugUnitTest`, which GitHub's **Build** runs on every pull request.

## What is compared

Each page in three looks: `light`, `dark` and `accessibilityLarge` (light, with Android's largest text, twice the usual size).
The phone is the iPhone's 390 x 844, in English (UK) and UTC, with animations off. The top of the page as it opens is
compared, as on the iPhone; what is further down the page is not.

| The iPhone's test | Android's picture |
|---|---|
| Sign in, Reset password, Change password | `signIn`, `resetPassword`, `changePassword` |
| Help & support, one help topic (Projects), Privacy & terms | `helpAndSupport`, `helpTopicProjects`, `privacyAndTerms` (a made-up legal pack, so new legal words change no picture) |
| Appearance, My Schedule options | `appearanceSettings`, `myScheduleOptions` (Android's Schedule options page) |
| Job types, Add job type | `jobTypes`, `addJobType` |
| Clients, New client | `clients`, `newClient` |
| Add user, Variation tracker | `addUser`, `variationTracker` |
| Choose mode, General settings | none: no menu on the iPhone opens these two old pages any more, and Android never had them |
| New manager | none: left out of Android on purpose (known issue #781) |

## Check

```bash
./gradlew :app:testDebugUnitTest --tests '*FixedSampleScreenPictureTest'
```

When one fails, look in `app/build/reports/pictures`: `….new.png` (now), `….stored.png` (before) and
`….difference.png` (every changed pixel in red). On GitHub the same files are in the run's **build-reports** download.

## Store new pictures (only after a change you wanted)

```bash
./gradlew :app:testDebugUnitTest --tests '*FixedSampleScreenPictureTest' -PrecordPictures
```

1. This replaces the pictures and compares nothing. GitHub refuses it.
2. **Look at every picture that changed** (`git status` lists them). A page that looks wrong is a fault to fix, not a picture to keep.
3. Run the check above, then commit the pictures with the change that made them.

In the cloud container put `docs/coordinator/local-build/build.sh` in place of `./gradlew`.

## Add a page

Add it to `PictureScreen` (`app/src/test/java/us/projectplanner/android/pictures/ScreenPictures.kt`), add its test to
`FixedSampleScreenPictureTest`, and store its three pictures. Samples are made up: no real name, address or company, because
the repository is public. Nothing in a sample may read the clock, the network or the phone's time zone.

## Why the same page is always the same picture

Robolectric 4.17 draws with Android 16's own drawing code and fonts, both pinned in `gradle/libs.versions.toml` and used only
by tests. Another computer may still round a colour a step apart, so a pixel counts as changed only when a colour moved by more
than 3 of 255, and 8 such pixels are let off out of 1.3 million. Raising either Robolectric version, Compose or a font can change every
picture: store them again in that pull request, and look at them.
