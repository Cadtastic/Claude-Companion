plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room3)
}

android {
    namespace = "dev.companion.data.android"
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

    // Migration tests read the exported schemas as assets (ADR-0009).
    sourceSets.getByName("test").assets.srcDir("$projectDir/schemas")

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

// Exported history schemas are committed, so every schema change is reviewed and migration-tested.
room3 {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    api(project(":data"))
    // api: DataStore types appear in this module's public constructors and Context extensions.
    api(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.room3.runtime)
    implementation(libs.androidx.sqlite.framework)
    ksp(libs.room3.compiler)

    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.room3.testing)
    testImplementation(libs.kotlinx.coroutines.test)
}
