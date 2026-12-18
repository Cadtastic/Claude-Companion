plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "dev.companion.hardware"
    compileSdk = 37

    defaultConfig {
        minSdk = 33
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":domain"))
    implementation(libs.kotlinx.coroutines.android)
}
