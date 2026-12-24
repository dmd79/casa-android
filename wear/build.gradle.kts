plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// App Casa per l'orologio (Wear OS, Pixel Watch): stesso applicationId e
// stessa firma dell'app del telefono, cosi' l'accesso passa dal telefono
// (Data Layer) e l'orologio parla direttamente col relay.
android {
    namespace = "me.synology.davidevinavil.casa.wear"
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
        applicationId = "me.synology.davidevinavil.casa"
        minSdk = 30
        targetSdk = 34
        val run = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
        versionCode = run ?: 2
        versionName = if (run != null) "2.$run" else "2.0"
        buildConfigField("String", "BASE_URL", "\"https://davidevinavil.synology.me:8443\"")
    }

    buildTypes {
        debug { signingConfig = signingConfigs.getByName("casa") }
        // versione "release" ottimizzata: Compose nella debug sull'orologio scatta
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
    implementation("androidx.wear.tiles:tiles:1.4.1")
    implementation("androidx.wear.protolayout:protolayout:1.2.1")
    // complicazioni del quadrante (Comps.kt)
    implementation("androidx.wear.watchface:watchface-complications-data-source-ktx:1.2.1")
    implementation("androidx.concurrent:concurrent-futures:1.2.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("com.google.android.gms:play-services-wearable:18.2.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")
    // profilo di avvio/scorrimento di Compose installato subito (meno scatti le prime volte)
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
}
