import java.io.File
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    // Compilateur Compose fourni par Kotlin 2.x (voir le build racine).
    id("org.jetbrains.kotlin.plugin.compose")
}

// ── Signature STABLE (CI) ────────────────────────────────────────────────────
// Sans configuration, `assembleDebug` signe l'APK avec le debug.keystore que
// Gradle génère dans ~/.android. Sur un runner GitHub Actions NEUF, cette clé
// est régénérée à chaque run : la signature change donc à chaque build et
// Android refuse d'installer la mise à jour par-dessus l'application déjà
// installée (il faut désinstaller/réinstaller).
//
// Solution : si un keystore STABLE est fourni par l'environnement, il est
// utilisé pour signer le build debug. Sinon on retombe exactement sur la
// signature debug par défaut de Gradle : un build local sans ces variables
// n'est pas impacté.
//
// Variables d'environnement reconnues (les noms AIH_* sont prioritaires, les
// noms ANDROID_* — ceux posés par le workflow CI — servent de repli) :
//   AIH_KEYSTORE_FILE / ANDROID_KEYSTORE_FILE         chemin du keystore (fichier lisible)
//   AIH_KEYSTORE_PASSWORD / ANDROID_KEYSTORE_PASSWORD mot de passe du keystore
//   AIH_KEY_ALIAS / ANDROID_KEY_ALIAS                 alias de la clé (défaut : « aih »)
//   AIH_KEY_PASSWORD / ANDROID_KEY_PASSWORD           mot de passe de la clé
//                                                    (défaut : celui du keystore)
// Le keystore lui-même n'est JAMAIS dans le dépôt (dépôt public) : la CI le
// décode depuis le secret GitHub `ANDROID_KEYSTORE_B64` vers $RUNNER_TEMP.
// Le script scripts/make-keystore.sh en génère un localement.
fun aihEnv(vararg names: String): String? =
    names.firstNotNullOfOrNull { name -> System.getenv(name)?.takeIf { it.isNotBlank() } }

val stableKeystorePath = aihEnv("AIH_KEYSTORE_FILE", "ANDROID_KEYSTORE_FILE")
val stableKeystorePassword = aihEnv("AIH_KEYSTORE_PASSWORD", "ANDROID_KEYSTORE_PASSWORD")
val stableKeyAlias = aihEnv("AIH_KEY_ALIAS", "ANDROID_KEY_ALIAS") ?: "aih"
val stableKeyPassword = aihEnv("AIH_KEY_PASSWORD", "ANDROID_KEY_PASSWORD")
// La signature stable n'est activée que si le keystore est réellement présent
// sur le disque : sinon la tâche de signature échouerait.
val stableSigningFile: File? = stableKeystorePath?.let { File(it) }?.takeIf { it.isFile }

android {
    namespace = "com.aih.companion"
    // SDK 36 : seule plateforme installée dans /opt/android-sdk (buildfarm + CI).
    compileSdk = 36
    // Build-tools épinglés explicitement : la valeur par défaut d'AGP 8.13
    // (35.0.0) n'est PAS dans /opt/android-sdk (lecture seule, qui ne porte que
    // build-tools/36.0.0) → AGP tenterait de la télécharger et échouerait.
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.aih.companion"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-test"
    }

    signingConfigs {
        // Config de signature créée UNIQUEMENT quand un keystore stable est
        // disponible dans l'environnement (voir le commentaire en tête de fichier).
        val keystoreFile = stableSigningFile
        val keystorePass = stableKeystorePassword
        if (keystoreFile != null && keystorePass != null) {
            create("stable") {
                storeFile = keystoreFile
                storePassword = keystorePass
                keyAlias = stableKeyAlias
                keyPassword = stableKeyPassword ?: keystorePass
            }
        }
    }

    val stableSigningConfig = signingConfigs.findByName("stable")

    buildTypes {
        debug {
            // Version « test » : APK debug non minifié.
            isMinifyEnabled = false
            // Signature STABLE si la CI (ou l'environnement local) fournit un
            // keystore, sinon signature debug par défaut de Gradle.
            if (stableSigningConfig != null) {
                signingConfig = stableSigningConfig
            }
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
    buildFeatures {
        compose = true
        // versionName exposée dans l'écran Réglages (BuildConfig.VERSION_NAME).
        buildConfig = true
    }
}

kotlin {
    // Remplace `android.kotlinOptions` (déprécié en Kotlin 2.x) ; doit rester
    // aligné sur `compileOptions.targetCompatibility`.
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // Compose (ui, ui-graphics, ui-tooling-preview, material3, icônes) : versions
    // pilotées par la BOM 2025.09.01 → Compose 1.9.2 / material3 1.4.0 /
    // material-icons-extended 1.7.8 (dernière version publiée des icônes).
    val composeBom = platform("androidx.compose:compose-bom:2025.09.01")
    implementation(composeBom)
    testImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    // Icônes des onglets (PhotoLibrary, Chat, Brush, Speed…).
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    // LocalLifecycleOwner vit désormais ici (et non plus dans compose.ui.platform).
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // Scan du QR code de la node AIHImageCanvas (onglet Dessin) : CaptureActivity
    // fournie par l'AAR (thème Holo, aucune dépendance AppCompat), ScanContract
    // au-dessus de l'API Activity Result. Le canvas de dessin est en Compose (0 dép. web).
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    // Vrai org.json côté tests JVM (le stub d'android.jar lève « not mocked »).
    testImplementation("org.json:json:20231013")
}
