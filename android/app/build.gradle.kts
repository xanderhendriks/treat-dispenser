plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.attodevices.treatdispenser"
    compileSdk = 36

    /* Pinned so the build uses what the container already has rather than fetching another set */
    buildToolsVersion = "36.1.0"

    defaultConfig {
        applicationId = "com.attodevices.treatdispenser"

        /*
         * Android 12 replaced the location permissions that BLE scanning used
         * to need with BLUETOOTH_SCAN and BLUETOOTH_CONNECT. Both models are
         * handled, so the floor is only what BLE itself and adaptive icons ask
         * for.
         */
        minSdk = 26
        targetSdk = 36

        versionCode = 1
        versionName = "0.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
}
