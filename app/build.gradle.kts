plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.aih.companion"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.aih.companion"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0-test"
    }

    buildTypes {
        debug {
            // Version « test » : APK debug non minifié, signé par la clé de debug.
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        // versionName exposée dans l'écran Réglages (BuildConfig.VERSION_NAME).
        buildConfig = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.0"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.activity:activity-compose:1.8.0")
    implementation("androidx.compose.ui:ui:1.5.0")
    implementation("androidx.compose.ui:ui-graphics:1.5.0")
    implementation("androidx.compose.ui:ui-tooling-preview:1.5.0")
    implementation("androidx.compose.material3:material3:1.1.2")
    // Icônes des onglets (PhotoLibrary, Chat, Brush, Speed…).
    implementation("androidx.compose.material:material-icons-extended:1.5.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.6.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.6.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.6.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.4.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    // Scan du QR code de la node AIH Phone Canvas (onglet Dessin) : CaptureActivity
    // fournie par l'AAR (thème Holo, aucune dépendance AppCompat), ScanContract
    // au-dessus de l'API Activity Result. La WebView reste android.webkit (0 dép.).
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3")
    // Vrai org.json côté tests JVM (le stub d'android.jar lève « not mocked »).
    testImplementation("org.json:json:20231013")
}
