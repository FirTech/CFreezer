plugins {
    id("com.android.application") version "9.2.0"
}

android {
    namespace = "dev.tombstone.locationprobe"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.tombstone.locationprobe"
        minSdk = 28
        targetSdk = 28
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
