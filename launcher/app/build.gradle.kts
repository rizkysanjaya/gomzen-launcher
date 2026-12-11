/*
 * Header Doc:
 * - Purpose: App module Gradle configuration defining Android SDK/toolchain targets, release R8/resource shrinking, lint gate, Robolectric/JUnit unit test harness, and runtime/test dependencies.
 * - Used by: Gradle build (launcher/settings.gradle.kts include(":app")), CI assembleDebug/assembleRelease/testDebugUnitTest/lintDebug tasks.
 * - Dependencies: Android Gradle Plugin (com.android.application), Kotlin Android plugin, proguard-rules.pro, AndroidX/Koin/Coroutines, JUnit4/Robolectric/org.json/coroutines-test/androidx.test.core.
 * - Public entries: android{}, kotlin{}, dependencies{}, configurations.all resolutionStrategy.
 * - Side effects: Enables R8 minification, resource shrinking, and debug-keystore sideload signing for beta release builds; pins androidx.core and androidx.core-ktx to 1.17.0 across all configurations; enables lint abortOnError and unit test Android resources.
 */
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "id.sanja.launcher"
    compileSdk = 36

    defaultConfig {
        applicationId = "id.sanja.launcher"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "beta v0.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }

    lint {
        abortOnError = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("io.insert-koin:koin-android:4.2.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
}

// androidx.core 1.18+ demands compileSdk 37 and AGP 9.1; pin the whole graph to
// the newest core that still builds against 36 so transitive upgrades can't
// smuggle a newer one in.
configurations.all {
    resolutionStrategy {
        force("androidx.core:core:1.17.0", "androidx.core:core-ktx:1.17.0")
    }
}

