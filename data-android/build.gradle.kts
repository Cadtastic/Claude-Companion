plugins {
    alias(libs.plugins.android.library)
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
}

dependencies {
    api(project(":data"))
    // api: DataStore types appear in this module's public constructors and Context extensions.
    api(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
}
