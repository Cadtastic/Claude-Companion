plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "dev.companion.app"
    // Compose 1.13 needs API 37.1 or later to compile against (minor SDK release).
    compileSdk {
        version =
            release(37) {
                minorApiLevel = 1
            }
    }

    defaultConfig {
        // Forkers can change the installed package without touching source:
        // ./gradlew assembleDebug -Pcompanion.applicationId=org.example.companion
        applicationId = providers.gradleProperty("companion.applicationId").getOrElse("dev.companion.launcher")
        minSdk = 33
        // The R1 runs an Android 14 (API 34) GSI (ADR-0001); the launcher is side-loaded, not published.
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    lint {
        // Side-loaded onto an API 34 GSI, so Play's target SDK rules do not apply.
        disable += setOf("ExpiredTargetSdkVersion", "OldTargetApi")
    }

    packaging {
        resources.excludes +=
            setOf("META-INF/INDEX.LIST", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*")
    }
}

// Package the committed repo defaults (config/*.json) as assets, so config/
// stays the single source of truth (docs/configuration.md#layers).
androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addStaticSourceDirectory("../config")
    }
}

dependencies {
    implementation(project(":domain"))
    implementation(project(":data"))
    implementation(project(":data-android"))
    implementation(project(":hardware"))
    implementation(project(":feature-duet"))
    implementation(project(":feature-look"))
    implementation(project(":feature-dock"))
    implementation(project(":feature-capture"))
    implementation(project(":feature-devpager"))
    implementation(project(":feature-reminders"))
    implementation(project(":feature-guard"))
    implementation(project(":feature-camerareport"))
    implementation(project(":feature-roomcheck"))
    implementation(project(":feature-trackers"))
    implementation(project(":feature-panic"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    // Live viewfinder for the Look card, fed by the CameraX adapter in :hardware.
    implementation(libs.camerax.compose)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    // Hilt 2.61 bundles a kotlin-metadata-jvm that cannot read Kotlin 2.5 metadata; use the matching version.
    ksp(libs.kotlin.metadata.jvm)
    annotationProcessor(libs.kotlin.metadata.jvm)
}
