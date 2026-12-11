plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    // Reads app/google-services.json (Firebase project project-planner-f986c, owner step P6).
    alias(libs.plugins.google.services)
}

android {
    namespace = "us.projectplanner.android"
    // Compose 1.13 needs the Android 17 QPR2 platform (37.2) to compile. This is not the phones it runs on:
    // that is minSdk (29) and targetSdk (36).
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        // Owner decision 8 Dec 2026 (docs/ANDROID_DECISIONS.md).
        applicationId = "us.projectplanner.android"
        // Android 10: Android 8 and 9 no longer get WebView updates, so the rule engine can't run there.
        minSdk = 29
        targetSdk = 36
        // versionCode is the build number web's minimumAndroidBuild compares with (rulebook §18).
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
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
    // Push (wave 1 slice 6): shows pushes on the default channel and hands a tapped push's data to the app.
    implementation(libs.firebase.messaging)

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
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.espresso.core)
}
