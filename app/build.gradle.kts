plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.nex.pass"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nex.pass"
        minSdk = 30          // Android 11
        targetSdk = 35       // jalan di Android 11 s.d. 16
        versionCode = 1
        versionName = "1.0.0"
    }

    signingConfigs {
        create("release") {
            // Bisa ditimpa lewat secret GitHub (lihat README). Default: nexpass.jks di repo.
            storeFile = file(System.getenv("KEYSTORE_FILE") ?: "../nexpass.jks")
            storePassword = System.getenv("KEYSTORE_PASSWORD") ?: "nexpass123"
            keyAlias = System.getenv("KEY_ALIAS") ?: "nexpass"
            keyPassword = System.getenv("KEY_PASSWORD") ?: "nexpass123"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    packaging {
        resources.excludes += setOf("/META-INF/*.version", "/kotlin/**", "/DebugProbesKt.bin", "kotlin-tooling-metadata.json")
    }
}
