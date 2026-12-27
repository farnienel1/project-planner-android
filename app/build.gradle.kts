import com.google.firebase.crashlytics.buildtools.gradle.CrashlyticsExtension

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    // Reads app/google-services.json (Firebase project project-planner-f986c, owner step P6).
    alias(libs.plugins.google.services)
    // Crash reports (owner's request of 23 Dec 2026): collected from release builds only, with no personal data (no
    // user id; errors without their messages, CrashReportScrub).
    alias(libs.plugins.firebase.crashlytics)
}

// Upload key (wave 8 slice 1, owner step O2). Read from the owner's own ~/.gradle/gradle.properties or the
// environment, never from a file in this repo. All four set: release builds are signed with the upload key. None set:
// release builds come out unsigned (what CI builds; CI holds no signing secret). Some set: the build stops and names
// the missing ones. Values are never printed.
val uploadKeyNames = listOf("PP_UPLOAD_STORE_FILE", "PP_UPLOAD_STORE_PASSWORD", "PP_UPLOAD_KEY_ALIAS", "PP_UPLOAD_KEY_PASSWORD")
val repoPropertyFiles = listOf(rootProject.file("gradle.properties"), project.file("gradle.properties"))
repoPropertyFiles.filter { it.isFile }.forEach { file ->
    val names = file.readLines().map { it.trim().split(Regex("[=:\\s]"), limit = 2).first() }.filter { it in uploadKeyNames }
    if (names.isNotEmpty()) {
        throw GradleException(
            "${names.joinToString()} must not be in ${file.relativeTo(rootDir)} (a file in the repo). " +
                "Delete the line(s) and put them in ~/.gradle/gradle.properties instead (docs/release/RELEASE_GUIDE.md, section \"Signing\").",
        )
    }
}
val uploadKey: Map<String, String> = uploadKeyNames.mapNotNull { name ->
    val value = providers.gradleProperty(name).orNull ?: providers.environmentVariable(name).orNull
    value?.takeIf { it.isNotBlank() }?.let { name to it }
}.toMap()
val missingUploadKey = uploadKeyNames.filterNot { it in uploadKey }
if (uploadKey.isNotEmpty() && missingUploadKey.isNotEmpty()) {
    throw GradleException(
        "The upload key setup is incomplete. Missing: ${missingUploadKey.joinToString()}. " +
            "Add them to ~/.gradle/gradle.properties (owner step O2), or remove the others for an unsigned build.",
    )
}
val hasUploadKey = missingUploadKey.isEmpty()
// The whole-app walk (.github/workflows/whole-app-walk.yml): the signed-in app against the Firebase emulators. Only with
// this property, and only in the debug build: its own test runner (WalkRunner) and plain HTTP to 10.0.2.2. No other build
// changes, and no release build reads it.
val wholeAppWalk = providers.gradleProperty("wholeAppWalk").isPresent
// With `-PwalkShrunk` too, the walk's app is shrunk by R8 with the release build's own rules, as the one from Google Play:
// a class that was wrongly taken out or renamed shows only when a page needs it, and no other test signs in to such a build.
val shrunkWalk = wholeAppWalk && providers.gradleProperty("walkShrunk").isPresent
val uploadStoreFile: File? = uploadKey["PP_UPLOAD_STORE_FILE"]?.let { path ->
    val expanded = if (path.startsWith("~/")) System.getProperty("user.home") + path.substring(1) else path
    File(expanded).also {
        if (!it.isFile) throw GradleException("PP_UPLOAD_STORE_FILE does not point to an existing file (owner step O2).")
    }
}

android {
    namespace = "us.projectplanner.android"
    // Compose 1.13 needs the Android 17 QPR2 platform (37.2) to compile. This is not the phones it runs on:
    // that is minSdk (29). targetSdk (37) is the Android whose rules the app follows (known issue #2).
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        // Owner decision 8 Dec 2026 (docs/ANDROID_DECISIONS.md).
        applicationId = "us.projectplanner.android"
        // Android 10: Android 8 and 9 no longer get WebView updates, so the rule engine can't run there.
        minSdk = 29
        // Android 17. Each Android 17 change for apps that target it was checked: docs/ANDROID_KNOWN_ISSUES.md #2.
        targetSdk = 37
        // versionCode is the build number web's minimumAndroidBuild compares with (rulebook §18). Set by hand (Q115):
        // raise it by one, in its own PR, before every build uploaded to Play (docs/release/RELEASE_GUIDE.md, "Version numbers").
        versionCode = 1
        // Stays "0.x" while Android is behind the iPhone; takes the iPhone's marketing version at public launch (Q115).
        versionName = "0.1.0"
        testInstrumentationRunner = if (wholeAppWalk) "us.projectplanner.android.walk.WalkRunner" else "androidx.test.runner.AndroidJUnitRunner"
        // Crashlytics collects nothing unless a build type below turns it on (AndroidManifest.xml reads this).
        manifestPlaceholders["crashlyticsCollection"] = "false"
    }

    signingConfigs {
        if (hasUploadKey) {
            create("upload") {
                storeFile = uploadStoreFile
                storePassword = uploadKey.getValue("PP_UPLOAD_STORE_PASSWORD")
                keyAlias = uploadKey.getValue("PP_UPLOAD_KEY_ALIAS")
                keyPassword = uploadKey.getValue("PP_UPLOAD_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasUploadKey) signingConfig = signingConfigs.getByName("upload")
            // Crash reports: on in release builds only.
            manifestPlaceholders["crashlyticsCollection"] = "true"
            // The shrinking map goes to Crashlytics only from a signed (uploadable) build, so CI and unsigned local
            // builds send nothing anywhere.
            configure<CrashlyticsExtension> { mappingFileUploadEnabled = hasUploadKey }
        }
        if (shrunkWalk) debug {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            // The last file keeps what the walk itself calls (scripts/whole-app-walk-keeps.sh), which the app alone may not.
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro", "src/walk/kept-for-the-walk.pro")
            testProguardFiles("src/walk/walk-tests.pro")
            // A shrunk build sends its map to Crashlytics unless told not to: the walk sends nothing anywhere.
            configure<CrashlyticsExtension> { mappingFileUploadEnabled = false }
        }
        // The shrunk release build signed with the debug key, only for the owner's emulator check (Q116). Never
        // uploaded: Play refuses a debug-signed build. Same application id as debug, so it replaces a debug install.
        create("releaseCheck") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            // core:rulebook and core:data have no releaseCheck variant; use their release one.
            matchingFallbacks += "release"
            // An emulator check build, never a user's: no crash reports and no map upload.
            manifestPlaceholders["crashlyticsCollection"] = "false"
            configure<CrashlyticsExtension> { mappingFileUploadEnabled = false }
        }
    }

    // initWith copies only the build type's settings: releaseCheck also takes release's Play Integrity App Check.
    // Only release's Kotlin is shared: src/release has no res or manifest, and releaseCheck gets none from it.
    sourceSets.getByName("releaseCheck").kotlin.directories.add("src/release/java")

    if (wholeAppWalk) sourceSets.getByName("debug") {
        manifest.srcFile("src/walk/AndroidManifest.xml")
        res.directories.add("src/walk/res")
        kotlin.directories.add("src/walk/java")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // The picture tests draw the app's own pages, so they need its words, colours and fonts.
    testOptions.unitTests.isIncludeAndroidResources = true
}

// Picture tests (docs/PICTURE_TESTS.md): part of testDebugUnitTest. They compare with app/src/test/pictures;
// -PrecordPictures stores new ones instead, and is only ever typed by a person.
val robolectricAndroid: Configuration by configurations.creating {
    isTransitive = false
    isCanBeConsumed = false
}

/** Robolectric reads Android 16 from the file Gradle fetched (its version is in libs.versions.toml), and fetches nothing itself. */
class PinnedAndroid(@get:Classpath val file: FileCollection) : CommandLineArgumentProvider {
    override fun asArguments() = listOf("-Drobolectric.offline=true", "-Drobolectric.dependency.dir=${file.singleFile.parent}")
}
val recordPictures = providers.gradleProperty("recordPictures").isPresent
if (recordPictures && System.getenv("CI") == "true") throw GradleException("Pictures are stored on your own computer, never by CI (docs/PICTURE_TESTS.md).")
tasks.withType<Test>().configureEach {
    if (recordPictures) {
        systemProperty("pictures.record", "true")
        // Always draw them again, never replay an earlier recording.
        outputs.upToDateWhen { false }
        outputs.doNotCacheIf("recording pictures") { true }
    } else {
        inputs.dir("src/test/pictures").withPropertyName("pictures").withPathSensitivity(PathSensitivity.RELATIVE)
    }
    // Only this run's differences, never an earlier one's.
    val differences = layout.buildDirectory.dir("reports/pictures").get().asFile
    doFirst { differences.deleteRecursively() }
    jvmArgumentProviders.add(PinnedAndroid(robolectricAndroid))
    // Nothing in a picture may come from a server: a proxy that isn't there.
    listOf("http", "https").forEach { systemProperty("$it.proxyHost", "127.0.0.1"); systemProperty("$it.proxyPort", "9") }
    maxHeapSize = "2g"
    // What Robolectric reaches inside Java.
    jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED")
    listOf(
        "jdk.internal.access", "java.io", "java.lang", "java.lang.reflect", "java.net", "java.nio", "java.text", "java.util", "java.util.concurrent",
    ).forEach { jvmArgs("--add-opens=java.base/$it=ALL-UNNAMED") }
}

// A local release build with no upload key comes out unsigned: say so loudly, so it is never taken for an upload.
// CI builds unsigned on purpose and gets no warning. A warning only: the build still succeeds.
if (uploadKey.isEmpty() && System.getenv("CI") != "true") {
    tasks.matching { it.name == "assembleRelease" || it.name == "bundleRelease" }.configureEach {
        doLast {
            logger.warn(
                "WARNING: UNSIGNED — not uploadable to Play. No PP_UPLOAD_* values are set " +
                    "(docs/release/RELEASE_GUIDE.md, section \"Signing\").",
            )
        }
    }
}

dependencies {
    implementation(project(":core:rulebook"))
    implementation(project(":core:data"))

    // App Check (owner decision: monitoring only, not enforced). Debug builds use the debug provider, whose token
    // the owner registers in the Firebase console; release builds use Play Integrity.
    implementation(platform(libs.firebase.bom))
    debugImplementation(libs.firebase.appcheck.debug)
    releaseImplementation(libs.firebase.appcheck.playintegrity)
    "releaseCheckImplementation"(libs.firebase.appcheck.playintegrity)
    // Push (wave 1 slice 6): shows pushes on the default channel and hands a tapped push's data to the app.
    implementation(libs.firebase.messaging)
    // Crash reports (owner's request of 23 Dec 2026). Release builds only (manifestPlaceholders above); no user id,
    // email or name is ever set, and errors go without their messages (CrashReportScrub).
    implementation(libs.firebase.crashlytics)

    implementation(libs.androidx.core.ktx)
    // App lock (parity A6, iOS `AppLockService`): BiometricPrompt with the screen lock as fallback.
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.hilt.android)
    implementation(libs.hilt.navigation.compose)
    ksp(libs.hilt.compiler)
    // Remove once Hilt reads Kotlin 2.5 metadata itself (docs/ANDROID_KNOWN_ISSUES.md).
    ksp(libs.kotlin.metadata.jvm)
    annotationProcessor(libs.kotlin.metadata.jvm)

    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    robolectricAndroid(libs.robolectric.android16)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.espresso.core)
    // The whole-app walk points the app's own Storage at the Firebase emulator (WalkRunner).
    androidTestImplementation(libs.firebase.storage)
}

// For scripts/whole-app-walk-keeps.sh: every library in the walk's app, one jar on a line.
if (wholeAppWalk) tasks.register("walkAppClasspath") {
    val jars = configurations.named("debugRuntimeClasspath").map {
        it.incoming.artifactView { attributes { attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "android-classes-jar") } }.files
    }
    val list = layout.buildDirectory.file("walk-keeps/app-classpath.txt")
    inputs.files(jars)
    outputs.file(list)
    doLast { list.get().asFile.writeText(jars.get().joinToString("\n", postfix = "\n")) }
}
