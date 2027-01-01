@file:Suppress("DEPRECATION")

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Optional release signing comes exclusively from environment variables so the
// repository never contains a keystore path or password:
//   SIGNING_STORE_FILE, SIGNING_STORE_PASSWORD, SIGNING_KEY_ALIAS, SIGNING_KEY_PASSWORD
// When they are absent, release builds fall back to the standard Android debug
// signing config and still build out of the box.
val signingStoreFile = System.getenv("SIGNING_STORE_FILE")?.trim().orEmpty()
val signingStorePassword = System.getenv("SIGNING_STORE_PASSWORD").orEmpty()
val signingKeyAlias = System.getenv("SIGNING_KEY_ALIAS")?.trim().orEmpty()
val signingKeyPassword = System.getenv("SIGNING_KEY_PASSWORD").orEmpty()
val hasReleaseSigning = signingStoreFile.isNotEmpty() &&
    signingStorePassword.isNotEmpty() &&
    signingKeyAlias.isNotEmpty() &&
    signingKeyPassword.isNotEmpty()

android {
    namespace = "com.cooler.overclock"
    // Compose Multiplatform 1.13.0 / AndroidX core 1.20 require compileSdk 37.
    // targetSdk remains 36 per the product spec.
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "com.cooler.overclock"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(signingStoreFile)
                storePassword = signingStorePassword
                keyAlias = signingKeyAlias
                keyPassword = signingKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Env-provided release key when present, otherwise standard debug key.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
        debug {
            isMinifyEnabled = false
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

    testOptions {
        // The G2 shape tests exercise androidx.compose.ui.graphics.Path, whose
        // android.graphics.Path backing object is a JVM stub on the unit-test
        // classpath; default-return stubs let the path cache be tested without
        // Robolectric.
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    androidResources {
        // Keep 16 KiB page alignment for uncompressed native libraries on Android 15+.
        noCompress += "so"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        freeCompilerArgs.add("-opt-in=kotlin.RequiresOptIn")
        freeCompilerArgs.add("-opt-in=androidx.compose.foundation.ExperimentalFoundationApi")
    }
}

dependencies {
    val miuix = "0.9.5-rc06"
    implementation("top.yukonga.miuix.kmp:miuix-ui:$miuix")
    implementation("top.yukonga.miuix.kmp:miuix-icons-symbol:$miuix")
    // Eclipse-Thermal dock: layer backdrop capture + AGSL refraction (minSdk 33
    // inside the library; gated at runtime, see AndroidManifest overrideLibrary).
    implementation("top.yukonga.miuix.kmp:miuix-blur:$miuix")

    implementation("io.github.kyant0:backdrop:2.0.2")

    implementation("org.jetbrains.compose.runtime:runtime:1.13.0")
    implementation("org.jetbrains.compose.foundation:foundation:1.13.0")
    implementation("org.jetbrains.compose.ui:ui:1.13.0")
    implementation("org.jetbrains.compose.ui:ui-graphics:1.13.0")
    implementation("org.jetbrains.compose.animation:animation:1.13.0")

    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.activity:activity-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
