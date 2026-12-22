plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "dev.companion.hardware"
    // Compose 1.13 needs API 37.1 or later to compile against (minor SDK release).
    compileSdk {
        version =
            release(37) {
                minorApiLevel = 1
            }
    }

    defaultConfig {
        minSdk = 33
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.all { it.useJUnitPlatform() }
    }
}

dependencies {
    api(project(":domain"))
    implementation(libs.kotlinx.coroutines.android)
    // Custom Tabs for the Duet panel (ADR-0029).
    implementation(libs.androidx.browser)
    implementation(libs.vosk.android)
    implementation(libs.onnxruntime.android)

    // CameraX (ADR-0010). api: SurfaceRequest appears in CameraXCameraPort's public viewfinder flow.
    api(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.androidx.lifecycle.runtime)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}
