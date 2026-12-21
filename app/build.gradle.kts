import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "io.lakio.dorsal"
    // The current Compose libraries require compile SDK 37.1 or later (ADR-005).
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.lakio.dorsal"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests {
            // Robolectric reads the merged resources and manifest of the app.
            isIncludeAndroidResources = true
            all {
                it.useJUnitPlatform()
                // The R-2.7 diagnosis: Gradle 9 prints a failed test as a compact "class at line"
                // summary by default — the form the CI red runs showed, with no message and no
                // trace. The full format prints the stack trace and the causes, so the next red run
                // shows where the exception is raised.
                it.testLogging {
                    exceptionFormat = TestExceptionFormat.FULL
                    showCauses = true
                    showExceptions = true
                }
            }
        }
    }

    lint {
        warningsAsErrors = true
        // These report a newer release of a dependency or of the SDK: they turn red with the
        // calendar, not with the code. Versions are raised on purpose (ADR-005).
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi")
    }
}

kotlin {
    compilerOptions {
        // A deprecation or an unchecked cast stops the build, as a lint warning does.
        allWarningsAsErrors = true
    }
}

dependencies {
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    // The icon set the screens draw from (material3 no longer brings it transitively).
    implementation(libs.compose.material.icons.core)
    // The Orca remote protocol stack (ADR-004): the WebSocket transport, the JSON envelopes,
    // the cryptography the E2EE v2 handshake needs (R-1.7).
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.bouncycastle)
    // The domain's reactive state and the demo's simulated streaming (ADR-004): `Flow`, `StateFlow`
    // and `delay`. Compose brings it transitively; declared so the import is not invisible.
    implementation(libs.kotlinx.coroutines.core)
    // The screens' navigation and their view models (ADR-004, R-1.4).
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    // The conversations' Markdown (ADR-008): -m3 styles it with Material 3, -code highlights the
    // fenced blocks and carries the copy button (docs/SPEC.md, screen 6).
    implementation(libs.multiplatform.markdown.renderer)
    implementation(libs.multiplatform.markdown.renderer.m3)
    implementation(libs.multiplatform.markdown.renderer.code)
    // The QR pairing (D.3, R-1.5 E.10): CameraX for the preview, ZXing core for the decoding.
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.zxing.core)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    // Robolectric runs on JUnit 4: its tests reach the JUnit platform through the vintage engine.
    testImplementation(libs.junit4)
    testRuntimeOnly(libs.junit.vintage.engine)
    testImplementation(libs.robolectric)
    // The integration level (ADR-007): an in-process fake Orca server replays the recorded
    // exchanges to the protocol stack in CI, with no device and no live Orca.
    testImplementation(libs.mockwebserver)
    // The demo's streaming is tested on virtual time: `runTest` skips its `delay`, so a test
    // asserts the token-by-token emission without waiting for it (R-1.3, decision D.2).
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
