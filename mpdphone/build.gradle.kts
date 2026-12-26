plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// App MPD per il telefono: stessa identita' dell'app dell'orologio (modulo mpd),
// cosi' le due si riconoscono. Comanda il player MPD direttamente in rete.
android {
    namespace = "me.synology.davidevinavil.mpd"
    compileSdk = 35

    signingConfigs {
        create("casa") {
            storeFile = file("../app/casa.keystore")
            storePassword = "casa-relay"
            keyAlias = "casa"
            keyPassword = "casa-relay"
        }
    }

    defaultConfig {
        applicationId = "me.synology.davidevinavil.mpd"
        minSdk = 26
        targetSdk = 35
        // da aumentare a ogni modifica dell'app MPD del telefono: e' il numero che l'app
        // confronta per proporre l'aggiornamento
        versionCode = 12
        versionName = "1.$versionCode"
    }

    buildTypes {
        debug { signingConfig = signingConfigs.getByName("casa") }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("casa")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // avviso all'orologio quando la musica suona (Notify.kt)
    implementation("com.google.android.gms:play-services-wearable:18.2.0")
}
