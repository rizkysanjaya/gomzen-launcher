/*
 * Header Doc:
 * - Purpose: App module Gradle configuration for Gomzen Launcher (`com.gomzen.launcher`) defining Android SDK/toolchain targets, beta v0.5 versioning, full/lite product flavors (edition dimension with BuildConfig.ENABLE_RESTRICTED_SERVICES), persistent release keystore signing (env vars or local keystore.properties), R8/resource shrinking, lint gate, Robolectric/JUnit unit test harness, and runtime/test dependencies.
 * - Used by: Gradle build (launcher/settings.gradle.kts include(":app")), dev.sh (assembleFullDebug), CI (testFullDebugUnitTest, testLiteDebugUnitTest, lintFullDebug, lintLiteDebug, assembleFullRelease, assembleLiteRelease).
 * - Dependencies: Android Gradle Plugin (com.android.application), Kotlin Android plugin, proguard-rules.pro, optional launcher/keystore.properties or KEYSTORE_* env vars, AndroidX/Koin/Coroutines, JUnit4/Robolectric/org.json/coroutines-test/androidx.test.core.
 * - Public entries: android{} (defaultConfig, buildFeatures, flavorDimensions, productFlavors[full, lite], signingConfigs, buildTypes, testOptions, lint), kotlin{}, dependencies{}, configurations.all resolutionStrategy.
 * - Side effects: Generates BuildConfig fields per flavor, enables R8 minification/resource shrinking and persistent release signing (with debug fallback when unconfigured), pins androidx.core/core-ktx to 1.17.0, enables lint abortOnError and unit test Android resources.
 */
import java.io.File
import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystoreProps = Properties().apply {
    val propsFile = rootProject.file("keystore.properties")
    if (propsFile.isFile) {
        FileInputStream(propsFile).use { load(it) }
    }
}
val releaseKeystorePath = System.getenv("KEYSTORE_FILE")
    ?: keystoreProps.getProperty("storeFile")
val releaseKeystoreFile = releaseKeystorePath?.takeIf { it.isNotBlank() }?.let { path ->
    val raw = File(path)
    if (raw.isAbsolute) raw else rootProject.file(path)
}?.takeIf { it.isFile }
val releaseStorePassword = System.getenv("KEYSTORE_PASSWORD")
    ?: keystoreProps.getProperty("storePassword")
val releaseKeyAlias = System.getenv("KEY_ALIAS")
    ?: keystoreProps.getProperty("keyAlias")
val releaseKeyPassword = System.getenv("KEY_PASSWORD")
    ?: keystoreProps.getProperty("keyPassword")
val hasReleaseSigning = releaseKeystoreFile != null &&
    !releaseStorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()

android {
    namespace = "com.gomzen.launcher"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.gomzen.launcher"
        minSdk = 26
        targetSdk = 36
        versionCode = 5
        versionName = "beta v0.5"
    }

    buildFeatures {
        buildConfig = true
    }

    flavorDimensions += "edition"
    productFlavors {
        create("full") {
            dimension = "edition"
            buildConfigField("boolean", "ENABLE_RESTRICTED_SERVICES", "true")
        }
        create("lite") {
            dimension = "edition"
            versionNameSuffix = "-lite"
            buildConfigField("boolean", "ENABLE_RESTRICTED_SERVICES", "false")
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                logger.warn("Release keystore not configured; falling back to debug signing.")
                signingConfigs.getByName("debug")
            }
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

