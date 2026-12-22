plugins {
    id("com.android.application")
    kotlin("plugin.compose")
}

android {
    namespace = "app.essen.android"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "app.essen"
        minSdk = 29
        targetSdk = 36
        versionCode = (findProperty("versionCode") as String?)?.toInt() ?: 1
        versionName = (findProperty("appVersion") as String?) ?: "1.0.0"
    }

    // Release signing comes from environment variables (CI secrets). Without them the release APK is debug-signed,
    // which installs fine but cannot be updated in place by a build signed with another key.
    val keystore = System.getenv("ESSEN_KEYSTORE")?.let(::file)?.takeIf { it.exists() }
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = keystore
            storePassword = System.getenv("ESSEN_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("ESSEN_KEY_ALIAS")
            keyPassword = System.getenv("ESSEN_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (keystore != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
}

dependencies {
    implementation(project(":shared"))
    implementation("androidx.activity:activity-compose:1.13.1")
}
