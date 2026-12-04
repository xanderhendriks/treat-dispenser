import java.util.Properties

/*
 * Release signing pulls its credentials from android/keystore.properties, which
 * is gitignored. When that file is absent - CI, a fresh clone - there is no
 * release signing config at all and the release build is left unsigned. A
 * signing config without a keystore would fail the build instead.
 */
val keystoreProperties = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.nxsolutions.treatdispenser"
    compileSdk = 36

    /* Pinned so the build uses what the container already has rather than fetching another set */
    buildToolsVersion = "36.1.0"

    defaultConfig {
        applicationId = "com.nxsolutions.treatdispenser"

        /*
         * Android 12 replaced the location permissions that BLE scanning used
         * to need with BLUETOOTH_SCAN and BLUETOOTH_CONNECT. Both models are
         * handled, so the floor is the runtime permission model itself: the
         * launcher icon has a pre-adaptive fallback and every newer API the
         * client touches is version guarded.
         */
        minSdk = 23
        targetSdk = 36

        versionCode = 2
        versionName = "1.0.0"
    }

    signingConfigs {
        keystoreProperties.getProperty("storeFile")?.let { keystore ->
            create("release") {
                storeFile = file(keystore)
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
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
