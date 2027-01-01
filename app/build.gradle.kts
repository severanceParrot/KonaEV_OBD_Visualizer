import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Your own signing key, kept OUT of git. See README "Signing". Without it, builds use the debug key.
val keyProps = Properties().apply { rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }
val hasKey = keyProps.getProperty("storeFile") != null

android {
    namespace = "com.akki.konatrip"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.akki.konatrip"
        minSdk = 31
        targetSdk = 36
        versionCode = 94
        versionName = "0.58"
        manifestPlaceholders["label"] = (project.findProperty("appLabel") as String?) ?: "Kona Trips"
        ndk { abiFilters += "arm64-v8a" } // all recent Android phones; keeps the APK small
    }
    signingConfigs {
        if (hasKey) create("release") {
            storeFile = rootProject.file(keyProps.getProperty("storeFile")); storePassword = keyProps.getProperty("storePassword")
            keyAlias = keyProps.getProperty("keyAlias"); keyPassword = keyProps.getProperty("keyPassword")
        }
    }
    // "side" = sideloaded phone app (com.akki.konatrip). "play" = the build you upload to Google Play for Android Auto.
    // Set your own Play package with -PplayAppId=com.you.konatrips or playAppId=... in gradle.properties (must be unique on Play).
    flavorDimensions += "dist"
    productFlavors {
        create("side") { dimension = "dist" }
        create("play") { dimension = "dist"; applicationId = (project.findProperty("playAppId") as String?) ?: "dev.akki.konacluster" }
        // The same Play app with the drawn, moving car screen (src/internal). Play's INTERNAL TESTING track only: Google doesn't
        // review that one, and rejects a drawn screen on open testing and production. Upload "play" there instead.
        create("internal") { dimension = "dist"; applicationId = (project.findProperty("playAppId") as String?) ?: "dev.akki.konacluster"; versionNameSuffix = "-internal" }
    }
    buildTypes {
        release { signingConfig = if (hasKey) signingConfigs.getByName("release") else signingConfigs.getByName("debug") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

// Screenshot tests (Robolectric + Roborazzi) write PNGs of the screens to app/build/outputs/roborazzi
tasks.withType<Test>().configureEach { systemProperty("roborazzi.test.record", "true"); maxHeapSize = "4g"
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    implementation("androidx.car.app:app:1.7.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.32.2")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.32.2")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
