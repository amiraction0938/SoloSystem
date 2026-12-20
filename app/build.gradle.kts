plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val appVersion = (project.findProperty("appVersion") as String?) ?: "1.0.0"

// IMPORTANT: versionCode MUST only ever increase, otherwise Android refuses to install the APK
// over an existing install ("App not installed" / INSTALL_FAILED_VERSION_DOWNGRADE).
// CI builds use the Unix timestamp (seconds). Local builds use the exact same scheme so that a
// local APK can always be installed over a CI APK and vice-versa (never pass a small number like 1).
val appCode: Int = (project.findProperty("appCode") as String?)?.toIntOrNull()
    ?: (System.currentTimeMillis() / 1000L).toInt()
val repoSlug = (project.findProperty("repoSlug") as String?) ?: "USERNAME/REPO"

// Treat unset AND blank env vars as "missing" (GitHub Actions exports an empty string for a missing secret).
fun envOr(name: String, default: String): String =
    System.getenv(name)?.takeIf { it.isNotBlank() } ?: default

android {
    namespace = "com.solosystem.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.solosystem.hunter"
        minSdk = 24
        targetSdk = 34
        versionCode = appCode
        versionName = appVersion
        buildConfigField("String", "REPO", "\"$repoSlug\"")
    }

    buildFeatures { buildConfig = true }

    signingConfigs {
        create("release") {
            // ONE signing identity for every build type and for every machine (local + CI).
            // Two different keys = "App not installed" when updating. See README.md.
            val ks = file("release.jks")
            if (!ks.exists()) {
                logger.warn(
                    "WARNING: app/release.jks is missing, APK signing will fail. Create it with:\n" +
                        "  base64 --decode app/release.jks.b64 > app/release.jks"
                )
            }
            storeFile = ks
            storeType = "pkcs12"
            storePassword = envOr("ANDROID_KEYSTORE_PASSWORD", "solosystem123")
            keyAlias = envOr("ANDROID_KEY_ALIAS", "solo")
            keyPassword = envOr("ANDROID_KEY_PASSWORD", "solosystem123")
        }
    }

    buildTypes {
        debug {
            // Same key as release on purpose, so debug/release APKs can replace each other.
            signingConfig = signingConfigs.getByName("release")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")

    testImplementation("junit:junit:4.13.2")
}
