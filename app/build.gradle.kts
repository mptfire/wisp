import java.util.Properties
import org.gradle.api.GradleException

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.objectbox)
}

// Fork BREEZ_API_KEY: env first, then local.properties. Only Release-variant
// tasks are gated on it (see taskGraph.whenReady below) so debug builds,
// testDebugUnitTest and lint run without a key.
val breezApiKey = System.getenv("BREEZ_API_KEY")?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: run {
        val localProps = rootProject.file("local.properties")
        if (localProps.exists()) {
            val props = Properties()
            localProps.inputStream().use { props.load(it) }
            props.getProperty("breez.api.key", "")?.trim() ?: ""
        } else ""
    }
// Escape for the generated BuildConfig string literal.
val breezApiKeyLiteral = breezApiKey
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")
val allowEmptyBreezKey =
    providers.gradleProperty("allowEmptyBreezApiKey").getOrElse("false") == "true"

// Release-only gate: building the Release variant without a key fails fast.
gradle.taskGraph.whenReady {
    val needsKey = allTasks.any {
        it.name.contains("Release", ignoreCase = true) &&
            !it.name.contains("UnitTest", ignoreCase = true)
    }
    if (needsKey && breezApiKey.isEmpty() && !allowEmptyBreezKey) {
        throw GradleException(
            "BREEZ_API_KEY is empty - the Release wallet would ship non-functional. " +
                "Set env BREEZ_API_KEY or breez.api.key in local.properties, or pass " +
                "-PallowEmptyBreezApiKey=true to build knowingly without a wallet."
        )
    }
}

android {
    val baseApplicationId = rootProject.extra["baseApplicationId"] as String
    val debugApplicationIdSuffix = rootProject.extra["debugApplicationIdSuffix"] as String

    namespace = "com.wisp.app"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = baseApplicationId
        minSdk = 26
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 100
        versionName = "1.3.9"
        resValue("string", "app_name", "Fire Wisp")

        ndk {
            abiFilters += "arm64-v8a"
        }

        externalNativeBuild {
            cmake {
                targets += "slimt_jni"
                arguments += listOf("-DANDROID_STL=c++_shared", "-DCMAKE_POLICY_VERSION_MINIMUM=3.5")
            }
        }

        buildConfigField("String", "BREEZ_API_KEY", "\"$breezApiKeyLiteral\"")
        buildConfigField("String", "BREEZ_SDK_VERSION", "\"${libs.versions.breez.sdk.spark.get()}\"")
    }

    var hasForkSigning = false

    signingConfigs {
        // Fork release signing. The keystore never lives in the repo or CI logs;
        // all four values come from the environment (or ~/.config/wisp-fork/
        // signing.env locally, GitHub secrets in CI). When they are absent,
        // assembleRelease still succeeds and produces an unsigned APK.
        create("forkRelease") {
            val ksPath = System.getenv("WISP_FORK_KEYSTORE")?.trim()
            val ksPass = System.getenv("WISP_FORK_KEYSTORE_PASSWORD")?.trim()
            val keyAliasName = System.getenv("WISP_FORK_KEY_ALIAS")?.trim()
            // PKCS12 encrypts keys with the store password; default to it.
            val keyPass = System.getenv("WISP_FORK_KEY_PASSWORD")
                ?.trim()?.takeIf { it.isNotEmpty() } ?: ksPass
            val provided = listOf(ksPath, ksPass, keyAliasName, keyPass)
                .count { !it.isNullOrBlank() }
            when (provided) {
                0 -> {
                    // No signing env at all: assembleRelease stays unsigned.
                }
                4 -> {
                    storeFile = file(ksPath!!)
                    storePassword = ksPass
                    this.keyAlias = keyAliasName
                    this.keyPassword = keyPass
                    enableV3Signing = true
                    hasForkSigning = true
                }
                else -> throw GradleException(
                    "Partial fork signing configuration: set ALL of WISP_FORK_KEYSTORE, " +
                        "WISP_FORK_KEYSTORE_PASSWORD, WISP_FORK_KEY_ALIAS (WISP_FORK_KEY_PASSWORD " +
                        "defaults to the keystore password for PKCS12)."
                )
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = debugApplicationIdSuffix
            resValue("string", "app_name", "Fire Wisp Debug")
        }

        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasForkSigning) {
                signingConfig = signingConfigs.getByName("forkRelease")
            }
        }

        create("staging") {
            // Release-performance build for on-device testing. debuggable=true (the
            // debug type) makes ART ignore the baseline profile and run JIT-only with
            // deoptimization support, which cripples the per-event hot path (JSON parse,
            // hex decode, SHA-256, JNI Schnorr verify per relay event). This variant is
            // non-debuggable + R8 like release, but debug-signed so anyone can install
            // it without the release keystore. Installs alongside debug/release.
            initWith(getByName("release"))
            applicationIdSuffix = ".staging"
            resValue("string", "app_name", "Fire Wisp Staging")
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        // Direct-APK distribution (staging/prod/GitHub/Zapstore): compressed
        // native libs cut the APK download roughly in half (~50–55 MB vs 103 MB).
        // Also required by kmp-tor so libtor.so is extracted to nativeLibraryDir
        // (W^X prevents executing from app data storage on API 29+).
        jniLibs.useLegacyPackaging = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.maxHeapSize = "2g"
            it.testLogging {
                events("started", "passed", "failed", "skipped")
                showExceptions = true
                showStackTraces = true
            }
            it.jvmArgs(
                "--add-opens=java.base/java.lang=ALL-UNNAMED",
                "--add-opens=java.base/java.util=ALL-UNNAMED",
                "--add-opens=java.base/java.io=ALL-UNNAMED",
                "--add-opens=java.base/java.net=ALL-UNNAMED",
                "--add-opens=java.base/java.security=ALL-UNNAMED",
                "--add-opens=java.base/java.text=ALL-UNNAMED",
                "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
                "--add-opens=java.desktop/java.awt.font=ALL-UNNAMED",
                "--add-opens=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED"
            )
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }
}

dependencies {
    testImplementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.mockito.core)
    testRuntimeOnly(libs.secp256k1.kmp.jni.jvm)
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)

    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)

    // JVM natives for the secp256k1 JNI so the crypto regression suites can
    // run as plain unit tests (CI has no emulator for these; the same suites
    // also remain in androidTest for on-device runs).
    testImplementation(libs.secp256k1.kmp.jvm)
    testImplementation(libs.secp256k1.kmp.jni.jvm)
    testImplementation(libs.secp256k1.kmp.jni.common)
    testImplementation(libs.secp256k1.kmp.jni.jvm.extract)
    testImplementation(libs.secp256k1.kmp.jni.jvm.linux)
    testImplementation(libs.secp256k1.kmp.jni.jvm.darwin)
    testImplementation(libs.secp256k1.kmp.jni.jvm.mingw)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.extended)
    implementation(libs.activity.compose)
    implementation(libs.navigation.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.secp256k1.kmp)
    implementation(libs.secp256k1.kmp.jni.android)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.coil.network.okhttp)
    implementation(libs.coil.video)
    implementation(libs.security.crypto)
    implementation(libs.bouncycastle)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.ui)
    implementation(libs.media3.session)
    implementation(libs.biometric)
    implementation(libs.splashscreen)
    implementation(libs.profileinstaller)
    implementation(libs.zxing.core)
    // Previously pulled in transitively by ML Kit / Play Services; LocaleRepository needs AppCompatDelegate.
    implementation(libs.androidx.appcompat)
    implementation(libs.objectbox.android)
    implementation(libs.objectbox.kotlin)
    implementation(libs.breez.sdk.spark) {
        // Wisp only uses Seed.Mnemonic; strip Breez's optional Passkey/Google auth transitives.
        exclude(group = "androidx.credentials", module = "credentials-play-services-auth")
        exclude(group = "com.google.android.gms", module = "play-services-auth")
        exclude(group = "com.google.android.libraries.identity.googleid", module = "googleid")
    }
    implementation(libs.kmp.tor.runtime)
    implementation(libs.kmp.tor.runtime.service.ui)
    implementation(libs.kmp.tor.resource.exec)
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    implementation(libs.androidx.credentials)
}
