plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// App Launcher per l'orologio (Wear OS): una scheda con sei icone per aprire le
// app scelte. Indipendente da Casa e da MPD.
android {
    namespace = "me.synology.davidevinavil.launcher"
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
        applicationId = "me.synology.davidevinavil.launcher"
        minSdk = 30
        targetSdk = 34
        // da aumentare a ogni modifica di App Launcher: e' il numero che l'orologio confronta
        // per proporre l'aggiornamento (le build nate da modifiche alle altre app non contano)
        versionCode = 3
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
    // la scheda
    implementation("androidx.wear.tiles:tiles:1.4.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.wear.protolayout:protolayout:1.2.1")
    implementation("androidx.concurrent:concurrent-futures:1.2.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
}
