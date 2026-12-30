# AI-Helper-Companion

Mobile companion app for **AI-Helper** (Android, Kotlin + Jetpack Compose).

The goal is a phone client that talks to an AI-Helper backend over HTTP: chat,
drawing / image generation, gallery browsing and resource monitoring.

> **Status: first draft.** The app currently ships a single screen only — backend URL +
> API key settings, then a live gallery that polls `/api/preview/recent`
> (`GET`, Bearer token) and displays the images returned by
> `/api/preview/image/<id>`. Chat, drawing and monitoring are still to come.

## Repository layout

```
.
├── .github/workflows/android.yml   # CI: builds a "test" (debug) APK on every push to main
├── app/                            # Android application module (Kotlin, Compose)
│   ├── build.gradle.kts            # namespace/applicationId: com.aih.companion
│   └── src/
│       ├── main/java/com/aih/companion/MainActivity.kt
│       ├── main/res/               # theme, colors, network_security_config (cleartext)
│       └── test/java/com/aih/companion/   # JVM unit tests
├── gradle/wrapper/                 # Gradle wrapper 8.10.2
├── build.gradle.kts                # plugin versions (AGP 8.1.0, Kotlin 1.9.0)
├── settings.gradle.kts             # rootProject.name = "AIHelperCompanion"
└── gradle.properties
```

## Build

Requirements: JDK 17 and an Android SDK (platform 34, build-tools).

```bash
./gradlew testDebugUnitTest   # JVM unit tests
./gradlew assembleDebug       # → app/build/outputs/apk/debug/app-debug.apk
```

On a machine without an Android SDK you cannot build locally: the GitHub Actions
workflow does it for you (see below).

### Version set

The versions are the ones already validated by the older test project
`/projects/AI-Helper/android` (still present, package `com.aih.preview`):

| Component         | Version |
| ----------------- | ------- |
| Gradle            | 8.10.2  |
| Android Gradle Plugin | 8.1.0 |
| Kotlin            | 1.9.0   |
| Compose compiler  | 1.5.0   |
| Compose UI / Material3 | 1.5.0 / 1.1.2 |
| compileSdk / targetSdk / minSdk | 34 / 34 / 24 |
| JDK               | 17      |

## CI — test build on every push to `main`

`.github/workflows/android.yml` runs on `push` to `main` (and manually via
*workflow_dispatch*):

1. check out the repo,
2. install JDK 17 (temurin) and Gradle (cached),
3. `./gradlew testDebugUnitTest assembleDebug`,
4. upload the APK as the artifact **`ai-helper-companion-test-<short-sha>`**
   (built from `app/build/outputs/apk/debug/app-debug.apk`, kept 14 days),
5. on failure, upload the unit-test report and write a job summary.

Download the artifact from the Actions run page to install the test build
(`adb install app-debug.apk`).

## Notes

- `network_security_config.xml` permits cleartext HTTP: the AI-Helper backend is
  often served over plain `http://` on a local network. Tighten this before any
  public release.
- The legacy test app lives at `/projects/AI-Helper/android` (`com.aih.preview`);
  it is **not** removed yet. This repository is its migration target.
- Migration/retirement of the old module is still pending; so are chat, drawing
  and monitoring screens.
