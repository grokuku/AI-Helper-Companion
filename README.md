# AI-Helper-Companion

Mobile companion app for **AI-Helper** (Android, Kotlin + Jetpack Compose).

The goal is a phone client that talks to an AI-Helper backend over HTTP: chat,
drawing / image generation, gallery browsing and resource monitoring.

> **Status: P0 + P1 + P2 (chat) + P3 (phone drawing) done.** Settings (URL + API key
> + transport mode), connection check (`/api/health` then `/api/auth/me`), the
> gallery (`/api/media`), the chat tab (streaming NDJSON on
> `/api/keywords/llm-process/stream`, read-only browser history, Blobby memory
> counter) and the drawing tab (AIHImageCanvas QR → native Compose drawing
> canvas) are wired. Monitoring is a placeholder waiting for P4.

## What the app does today

- **Réglages** — AI-Helper URL, API key (masked), transport mode
  (`PROXY` / `DIRECT` / `AUTO`), direct ComfyUI URL (shown for `DIRECT` / `AUTO`),
  default chat preset, **Tester** button, connected account + role + app version.
- **Garde d'entrée** — missing URL/key, `401` on `/api/auth/me` or an unreachable
  backend ⇒ the Settings screen is forced and the bottom tabs are hidden.
- **Galerie** — paged grid of 256 px thumbnails (`LazyVerticalGrid`, `aspectRatio 1`),
  infinite scroll, pull-to-refresh, filters (folders, formats, tags, favourite,
  status actifs/corbeille) fed by `/api/media/folders|formats|tags`, sort menu,
  full-screen viewer (512 px thumbnail then `/download`, pinch-zoom + pan) with
  favourite / trash / restore / share (FileProvider) / info actions.
- **Dessin** — the ComfyUI node *AIHImageCanvas* (button « Dessiner sur le
  téléphone ») shows a QR code carrying the session token
  (`/api/comfy/draw/<token>` through AI-Helper, or `/aih/draw/<token>` on the
  pack). The tab scans that QR code (zxing-android-embedded, runtime CAMERA
  permission) or accepts a pasted link, validates it (http/https + drawing path
  + token), resolves the mode (direct on the LAN or relay), then opens a
  **native Compose drawing canvas** (no WebView): brush, eraser, colours,
  background + transparency, thickness, resolution/orientation, image import,
  pan/zoom and the **Envoyer** button (`POST` of the PNG → the node is updated;
  a session accepts several sends). The target size and the node's resolution
  settings are read from the session (`/aih/draw-session/<token>` in direct mode,
  `/api/comfy/draw-session/<token>` — Bearer — through the relay). States: no
  link, resolving, loading, network error, expired link (`410`), back to link
  entry; the last link is remembered for quick reopen.
- **Chat** — conversation with the companion, streamed NDJSON (`delta` chunks fill
  an assistant bubble live, `keepalive` ignored, `done` replaces the accumulated text,
  `error` becomes an error bubble). **Stop** cancels the HTTP call itself (a blocking
  NDJSON read is not interrupted by coroutine cancellation alone). Model selector fed
  by `GET /api/llm-models` (the model `id` is the `preset_id`, persisted in
  `AppPrefs`), new/delete local discussion, history panel listing the **browser**
  Blobby discussions read from `GET /api/settings → blobbyData.discussions`
  **read-only** (copyable into a local discussion — the app never POSTs
  `/api/settings`, which would overwrite the whole `users.settings` block), and the
  Blobby memory counter + list (`/api/blobby/memory/list`). The companion system
  prompt is sent as `messages[0]`; the backend default prompt is about *keywords* and
  would otherwise be prepended.
- **Monitoring** — placeholder tab (P4).

## Repository layout

```
.
├── .github/workflows/android.yml         # CI: "test" (debug) APK on every push to main
├── app/
│   ├── build.gradle.kts                  # namespace/applicationId: com.aih.companion
│   └── src/
│       ├── main/java/com/aih/companion/
│       │   ├── MainActivity.kt           # theme + AppNav
│       │   ├── core/prefs/               # KeyValueStore, AppPrefs (SharedPreferences « aih_prefs »)
│       │   ├── core/net/                 # Http (URL), Json (org.json), Ndjson, ApiResult/ApiRunner, AppNet (OkHttp)
│       │   ├── core/auth/                # AuthApi (/api/health, /api/auth/me) + DTO
│       │   ├── core/AppGraph.kt          # assemblage des dépendances
│       │   ├── data/gallery/             # GalleryApi/GalleryRepository, DTO, filtres, URLs
│       │   ├── data/chat/                # ChatApi/ChatRepository, DTO, CompanionPrompt, BlobbyHistory
│       │   ├── feature/settings/         # écran Réglages
│       │   ├── feature/gallery/          # grille, visionneuse, filtres, pull-to-refresh, partage
│       │   ├── feature/chat/             # ChatState (reduce pur), ChatViewModel, ChatScreen
│       │   ├── feature/monitor/          # onglet à venir (P4)
│       │   ├── feature/draw/             # DrawLink (validation), DrawState (reduce), DrawViewModel, DrawScreen (scan), DrawCanvas* (canvas natif Compose)
│       │   ├── nav/                      # NavState (reduce pur), AppViewModel, AppNav
│       │   └── ui/                       # thème Solarized, ImageLoader Coil, AuthAsyncImage
│       ├── main/res/                     # thème, couleurs, réseau (cleartext), file_paths (partage)
│       └── test/java/com/aih/companion/  # tests JVM (JUnit + MockWebServer)
├── gradle/wrapper/                       # Gradle wrapper 8.14.3
├── build.gradle.kts                      # versions des plugins (AGP 8.13.2, Kotlin 2.2.21)
├── settings.gradle.kts                   # rootProject.name = "AIHelperCompanion"
└── gradle.properties
```

## Architecture notes

- **Single module `:app`**, packages `core/`, `data/`, `feature/`, `nav/`, `ui/`.
- **Aucune dépendance Android dans les dépôts** (hors `KeyValueStore`) : `AppPrefs`,
  `GalleryApi`, `AuthApi` sont testables en JVM pur.
- **Clients OkHttp partagés** (`AppNet`) : un client « normal » (connect 15 s /
  read 30 s) et un client « stream » (readTimeout 0, pour le NDJSON du chat en P2).
  L'intercepteur `Bearer` lit la clé à chaque requête.
- **Coil sur le même client** (`AppImageLoader`) : sans l'en-tête Bearer les
  vignettes `/api/media/<id>/thumbnail` répondraient 401. Cache disque Coil borné
  à 256 Mo, pas de Room.
- **Navigation par état** (pas de navigation-compose) —
  `nav/NavState.kt` contient la réduction pure (`reduce`), testée en JVM.
- **URL d'images relatives** : le serveur renvoie `/api/media/<id>/download`, le
  préfixage par `base_url` est fait par `data/gallery/GalleryUrls.kt`.
- **Pagination** : `total` = items après filtres, `total_all` = univers courant
  hors filtres ; `has_more` est déduit (`page * limit < total`).

## Build

Requirements: JDK 21 and an Android SDK (platform 36, build-tools 36.0.0).

```bash
./gradlew testDebugUnitTest   # JVM unit tests
./gradlew assembleDebug       # → app/build/outputs/apk/debug/app-debug.apk
```

On a machine without an Android SDK you cannot build locally: the GitHub Actions
workflow does it for you (see below).

### Version set

The toolchain is the one available in the build image (JDK 21 and an Android SDK
containing **only** `platforms/android-36` + `build-tools/36.0.0`), which is also
what the build farm uses:

| Component         | Version |
| ----------------- | ------- |
| Gradle            | 8.14.3  |
| Android Gradle Plugin | 8.13.2 |
| Kotlin            | 2.2.21  |
| Compose compiler  | plugin `org.jetbrains.kotlin.plugin.compose` 2.2.21 |
| Compose BOM       | 2025.09.01 → Compose 1.9.2 / Material3 1.4.0 |
| OkHttp            | 4.12.0  |
| Coil              | 2.7.0   |
| MockWebServer (tests) | 4.12.0 |
| compileSdk / targetSdk / minSdk | 36 / 36 / 24 |
| JDK               | 21 (bytecode Java/Kotlin : 17) |

## CI — test build on every push to `main`

`.github/workflows/android.yml` runs on `push` to `main` (and manually via
*workflow_dispatch*):

1. check out the repo,
2. install JDK 21 (temurin) and Gradle (cached), and make sure `platforms;android-36`
   + `build-tools;36.0.0` are present in the runner SDK,
3. `./gradlew testDebugUnitTest assembleDebug`,
4. upload the APK as the artifact **`ai-helper-companion-test-<short-sha>`**
   (built from `app/build/outputs/apk/debug/app-debug.apk`, kept 14 days),
5. on failure, upload the unit-test report and write a job summary.

Download the artifact from the Actions run page to install the test build
(`adb install app-debug.apk`).

### Stable signing (so the APK updates in place)

Without configuration, `assembleDebug` signs the APK with the `debug.keystore`
Gradle generates in `~/.android` — on a fresh GitHub runner that key is
**regenerated on every run**, so the signature changes at each build and Android
refuses to install the update over the previous app (uninstall/reinstall needed).

**Current setup — option B: the key lives in the repository.** The workflow step
*Prepare stable signing key* decodes `.github/signing/aih.keystore.b64` into
`$RUNNER_TEMP/aih.keystore` (never inside the repo), reads the alias/password
from `.github/signing/aih-signing.properties`, checks the certificate with
`keytool` and exports `ANDROID_KEYSTORE_FILE` / `ANDROID_KEYSTORE_PASSWORD` /
`ANDROID_KEY_ALIAS` / `ANDROID_KEY_PASSWORD`. `app/build.gradle.kts` then signs
the **debug** build with that stable config. Nothing to do on the GitHub side:
every CI run is signed with the same key.

- alias `aih`, PKCS12, RSA 2048, 10000 days, `CN=AI Helper Companion, O=AIH`;
  the password is in `.github/signing/aih-signing.properties`.
- **The key is public** (public repository): it is not a secret and protects
  nothing. It only exists so that test builds update in place. Do **not** reuse
  it for a store release — create a separate upload key for that.
- The phone currently carries a build signed with a random debug key: **one
  last uninstall/reinstall** is needed, after which every later build installs
  in place.

**Later — switch to option A (GitHub secret) if you want the key out of the
repo.** The secret always wins over the repo file, so switching is incremental:

1. `scripts/make-keystore.sh` — generates a new keystore outside the repo
   (`~/aih-signing/release.keystore`, PKCS12, alias `aih`, 10000 days) and
   prints the base64 + password (keep them safe: without them no signed update
   is possible).
2. Create the repository secrets: `ANDROID_KEYSTORE_B64`,
   `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` (`aih`), optionally
   `ANDROID_KEY_PASSWORD`.
3. Delete `.github/signing/aih.keystore.b64` and
   `.github/signing/aih-signing.properties` (the workflow keeps working: it
   fails loudly only if *neither* source is present).
4. The workflow then decodes the secret instead of the repo file — same
   exported variables, same signing config.

Local builds are unaffected either way: with `AIH_KEYSTORE_FILE` (or
`ANDROID_KEYSTORE_FILE`) unset, Gradle falls back to the default debug signing.

## Notes

- `network_security_config.xml` permits cleartext HTTP: the AI-Helper backend is
  often served over plain `http://` on a local network. Tighten this before any
  public release.
- The legacy test app lives at `/projects/AI-Helper/android` (`com.aih.preview`);
  it is **not** removed yet. This repository is its migration target.
- Still to come: monitoring (P4), Blobby/MCP tools (P5),
  Direct/Auto transport (P6), album creation from a selection (P1b — the API call
  `POST /api/albums` exists in `GalleryApi`, no UI yet).
- Chat limitations: local discussions live in memory (no Room / no persistence across
  process death), no `tools`/tool-calling relay, memories are listed but not injected
  into the prompt.
