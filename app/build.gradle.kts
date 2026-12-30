import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Google's public TEST IDs: safe to commit, used by every debug build.
val testAppId = "ca-app-pub-3940256099942544~3347511713"
val testBannerId = "ca-app-pub-3940256099942544/6300978111"
val testInterstitialId = "ca-app-pub-3940256099942544/1033173712"
val testRewardedId = "ca-app-pub-3940256099942544/5224354917"
val testNativeId = "ca-app-pub-3940256099942544/1044960115"
val testRewardedInterstitialId = "ca-app-pub-3940256099942544/5354046379"

// Real IDs and the signing key come only from the environment (GitHub secrets). Never write them here.
fun env(name: String): String? = System.getenv(name)?.trim()?.takeIf { it.isNotEmpty() }

val releaseEnv = listOf(
    "ADMOB_APP_ID", "ADMOB_BANNER_ID", "ADMOB_INTERSTITIAL_ID", "ADMOB_REWARDED_ID",
    "KEYSTORE_FILE", "KEYSTORE_PASSWORD", "KEY_ALIAS", "KEY_PASSWORD"
)

// A release build with test ads or a debug key would be useless, so stop instead of building it.
gradle.taskGraph.whenReady {
    if (allTasks.any { it.path == ":app:assembleRelease" || it.path == ":app:bundleRelease" }) {
        val missing = releaseEnv.filter { env(it) == null }
        if (missing.isNotEmpty()) throw GradleException("Release build needs these values: ${missing.joinToString()}")
    }
}

android {
    namespace = "com.sorastone.game"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.sorastone.game"
        minSdk = 26
        targetSdk = 36
        versionCode = (env("VERSION_CODE") ?: "1").toInt()
        versionName = env("VERSION_NAME") ?: "1.0.0"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    buildFeatures { buildConfig = true }

    // Rust libraries are produced by scripts/build_rust.sh (cargo-ndk) into src/main/jniLibs
    sourceSets["main"].jniLibs.srcDirs("src/main/jniLibs")

    signingConfigs {
        create("ci") {
            val ks = env("KEYSTORE_FILE")
            if (ks != null && file(ks).exists()) {
                storeFile = file(ks)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // separate app id, so testing never touches the data of the release app
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            manifestPlaceholders["admobAppId"] = testAppId
            buildConfigField("String", "ADMOB_BANNER_ID", "\"$testBannerId\"")
            buildConfigField("String", "ADMOB_INTERSTITIAL_ID", "\"$testInterstitialId\"")
            buildConfigField("String", "ADMOB_REWARDED_ID", "\"$testRewardedId\"")
            buildConfigField("String", "ADMOB_NATIVE_ID", "\"$testNativeId\"")
            buildConfigField("String", "ADMOB_REWARDED_INTERSTITIAL_ID", "\"$testRewardedInterstitialId\"")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("ci")
            // The test values are only placeholders for configuration; the check above blocks a release without real ones.
            manifestPlaceholders["admobAppId"] = env("ADMOB_APP_ID") ?: testAppId
            buildConfigField("String", "ADMOB_BANNER_ID", "\"${env("ADMOB_BANNER_ID") ?: testBannerId}\"")
            buildConfigField("String", "ADMOB_INTERSTITIAL_ID", "\"${env("ADMOB_INTERSTITIAL_ID") ?: testInterstitialId}\"")
            buildConfigField("String", "ADMOB_REWARDED_ID", "\"${env("ADMOB_REWARDED_ID") ?: testRewardedId}\"")
            // optional units: an empty id switches that ad off
            buildConfigField("String", "ADMOB_NATIVE_ID", "\"${env("ADMOB_NATIVE_ID") ?: ""}\"")
            buildConfigField("String", "ADMOB_REWARDED_INTERSTITIAL_ID", "\"${env("ADMOB_REWARDED_INTERSTITIAL_ID") ?: ""}\"")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { jniLibs { useLegacyPackaging = false } }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation("com.google.android.gms:play-services-ads:25.5.0")
    implementation("com.google.android.ump:user-messaging-platform:4.0.0")
}
