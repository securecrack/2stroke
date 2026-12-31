plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.rx100.speed"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.rx100.speed"
        minSdk = 26
        targetSdk = 35
        versionCode = 39
        versionName = "3.0.9"
    }

    // Personal sideloading key, identical to V2.2 so updates install over the old app
    // and keep all saved rides. Do not use it for Play Store publishing.
    signingConfigs {
        create("personal") {
            storeFile = rootProject.file("rx100.keystore")
            storePassword = "rx100speed"
            keyAlias = "rx100"
            keyPassword = "rx100speed"
        }
    }

    buildTypes {
        debug { signingConfig = signingConfigs.getByName("personal") }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("personal")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { checkReleaseBuilds = false }
}

dependencies {
    implementation("androidx.core:core:1.13.1")
    implementation("com.google.android.gms:play-services-location:21.3.0")
    testImplementation("junit:junit:4.13.2")
}








