plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.flashmobile.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.flashmobile.app"
        minSdk = 24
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
    kotlinOptions {
        jvmTarget = "17"
    }

    // Le moteur de pinceau (Java pur) est la source unique, partagée avec le banc de test d'engine/.
    sourceSets {
        getByName("main") {
            java.srcDir("../engine/src/main/java")
        }
    }
}
