// Firebase repositories: auth, documents, the organisation context. Every business answer still comes from
// core/rulebook; this module only reads, converts and writes (docs/ANDROID_ARCHITECTURE.md §5).
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "us.projectplanner.android.data"
    // Compose 1.13 needs the Android 17 QPR2 platform (37.2) to compile; phones are still minSdk 29.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        minSdk = 29
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    // The mirrored contract (Daily Overview golden days) is read in place, never copied: one mirror, one sync.
    sourceSets.getByName("androidTest").assets.directories.add("../rulebook/src/androidTest/assets")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core:rulebook"))
    api(platform(libs.firebase.bom))
    api(libs.firebase.auth)
    api(libs.firebase.firestore)
    // Read only: a stored file's download link (insurance & accreditations "View", iOS `orgComplianceDownloadURL`).
    implementation(libs.firebase.storage)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
