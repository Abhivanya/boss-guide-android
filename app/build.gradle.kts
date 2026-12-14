import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

/** local.properties first, then environment (CI), then empty. */
fun config(name: String): String =
    (localProps.getProperty(name) ?: System.getenv(name) ?: "").trim()

// The same OAuth client as auto-vid-android, so nothing new is registered in Google Cloud.
val googleClientId = config("GOOGLE_CLIENT_ID")
val googleClientSecret = config("GOOGLE_CLIENT_SECRET")
val googleRedirectUri = config("GOOGLE_REDIRECT_URI").ifEmpty { "http://localhost:4000/api/oauth/google/callback" }
val updateRepo = config("UPDATE_REPO").ifEmpty { "Abhivanya/boss-guide-android" }

// One signing key for every build (debug, release, Android Studio, the published APK).
// Android only updates an installed app when the new APK has the same package name AND the
// same signing key AND a higher versionCode. With a different key it refuses, and the app has
// to be uninstalled (which wipes jobs and the sign-in). keystore/bossguide.keystore is
// gitignored: back it up.
val keystoreFile = rootProject.file(config("RELEASE_STORE_FILE").ifEmpty { "keystore/bossguide.keystore" })
val hasSharedKey = keystoreFile.exists()
if (!hasSharedKey) {
    logger.warn("BossGuide: ${keystoreFile.path} not found, signing with the default debug key. Run scripts/publish-apk.sh once to create it.")
}

// Always-increasing version: minutes since 2026-01-01 (fits Android's limit for ~4000 years).
// Android installs a newer versionCode as an update, never an older one.
// Override with -PversionCode=N if ever needed.
val autoVersionCode: Int = (project.findProperty("versionCode") as String?)?.toInt()
    ?: ((System.currentTimeMillis() / 60_000L) - 29_453_760L).toInt().coerceAtLeast(2)

android {
    namespace = "com.abhivanya.bossguide"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.abhivanya.bossguide"
        minSdk = 26
        targetSdk = 35
        versionCode = autoVersionCode
        versionName = "1.0.$autoVersionCode"

        buildConfigField("String", "GOOGLE_CLIENT_ID", "\"$googleClientId\"")
        buildConfigField("String", "GOOGLE_CLIENT_SECRET", "\"$googleClientSecret\"")
        buildConfigField("String", "GOOGLE_REDIRECT_URI", "\"$googleRedirectUri\"")
        buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")
    }

    signingConfigs {
        if (hasSharedKey) {
            create("shared") {
                storeFile = keystoreFile
                // Defaults are the Android debug keystore's standard passwords.
                storePassword = config("RELEASE_STORE_PASSWORD").ifEmpty { "android" }
                keyAlias = config("RELEASE_KEY_ALIAS").ifEmpty { "androiddebugkey" }
                keyPassword = config("RELEASE_KEY_PASSWORD").ifEmpty { "android" }
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("shared") ?: signingConfigs.getByName("debug")
        }
        debug {
            // No applicationIdSuffix: debug and release are the same app, so any new APK
            // updates the installed one instead of appearing as a second app.
            signingConfig = signingConfigs.findByName("shared") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.core)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.work.runtime)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
}
