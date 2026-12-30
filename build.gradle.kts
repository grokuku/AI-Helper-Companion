// Chaîne d'outils alignée sur le toolchain de l'image de build (JDK 21 et
// ANDROID_HOME=/opt/android-sdk, qui ne contient QUE platforms/android-36 et
// build-tools/36.0.0) : Gradle 8.14.3 + AGP 8.13.2 + Kotlin 2.2.21 + plugin
// de compilation Compose (obligatoire depuis Kotlin 2.0).
plugins {
    id("com.android.application") version "8.13.2" apply false
    id("org.jetbrains.kotlin.android") version "2.2.21" apply false
    // Depuis Kotlin 2.0, le compilateur Compose est un plugin Gradle à part
    // entière : il remplace `composeOptions.kotlinCompilerExtensionVersion`.
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21" apply false
}
