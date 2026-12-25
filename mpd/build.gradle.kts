plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// App MPD per l'orologio (Wear OS): comanda un player MPD direttamente, senza
// telefono, relay o Home Assistant. Applicazione a se': si installa accanto a Casa.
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
        minSdk = 30
        targetSdk = 34
        // da aumentare a ogni modifica dell'app MPD: e' il numero che l'orologio confronta
        // per proporre l'aggiornamento (le build nate da modifiche a Casa non contano)
        versionCode = 14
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
    implementation("androidx.wear.compose:compose-material:1.4.0")
    implementation("androidx.wear.compose:compose-foundation:1.4.0")
    implementation("androidx.wear.compose:compose-navigation:1.4.0")
    // tastiera dell'orologio per i nomi (RemoteInput)
    implementation("androidx.wear:wear-input:1.1.0")
    // icona sul quadrante mentre suona
    implementation("androidx.wear:wear-ongoing:1.0.0")
    implementation("androidx.wear.watchface:watchface-complications-data-source-ktx:1.2.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // avviso dall'app MPD del telefono (PhoneNote.kt)
    implementation("com.google.android.gms:play-services-wearable:18.2.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
}
