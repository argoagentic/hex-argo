# Hex ArgoA for Android

Android 12+ (`minSdk 31`), `arm64-v8a`. Kotlin, Jetpack Compose. Application id and namespace: `com.argoagentic.hex`. The launcher label is `Hex ArgoA`.

Hex ArgoA is a fork of the open-source [Hex](https://github.com/anomalyco/hex) project, adapted as a separate app with local Russian text correction and clipboard history.

## Features

- Hex keyboard (QWERTY and other layouts), on-device dictation through Whisper; optional Parakeet and GigaAM v4 models through `transcribe.cpp`.
- **✨ Fix spelling**: the Russian spelling, punctuation and case model (`ai-forever/sage-fredt5-distilled-95m`, ONNX int8) is downloaded once from the Hex ArgoA GitHub release and runs offline. Selected text can be fixed from the keyboard, the Text check editor, Android's text selection action, or the share sheet.
- **📋 Clipboard history**: up to 10 recent copied texts by default (Settings → Keyboard → Clipboard history depth), inserted at the cursor. Sensitive clips, password fields and Hex ArgoA's own copies are skipped.
- No accounts, ads, analytics or automatic feedback upload. Settings → Send feedback opens the project's GitHub Issues page in the browser.

## Build

Requirements: JDK 17 or newer (JDK 21 was used for release builds), Android SDK Platform 36, NDK `27.2.12479018`, CMake `3.22.1`, Git and Python for the helper scripts.

```sh
cd android
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleRelease
```

Release signing reads `~/.config/hex-android/keystore.properties` or the file named by `HEX_ANDROID_KEYSTORE_PROPERTIES`. It contains `storeFile` (relative to the properties file or absolute), `storePassword`, `keyAlias` and `keyPassword`. The signed APK is written to `app/build/outputs/apk/release/app-release.apk`.

Native dependencies fetched during the build:

- `whisper.cpp` from `github.com/ggml-org/whisper.cpp` at a pinned commit.
- `transcribe.cpp` (MIT, upstream `anomalyco/transcribe.cpp` commit `e5570b1e`) mirrored in this project's GitHub release `deps-transcribe-cpp-e5570b1`; CMake verifies its SHA-256.

## Network and privacy

- Speech models are downloaded from Hugging Face: Whisper small, Parakeet and GigaAM v4 GGUF files.
- The Russian text model is downloaded from `https://github.com/argoagentic/hex-argo/releases/latest/download/text-model-ru-int8.zip`.
- The app does not upload recordings, dictations, keystrokes, clipboard history or diagnostics. Model downloads and opening GitHub Issues in the browser are the only network uses.
- The bundled privacy policy is `play/policy/privacy-policy.txt`, shown in Settings → Privacy → Privacy policy.
- Clipboard history is stored only in the app's no-backup folder on the phone.

## Preview build

The `preview` build type (`com.argoagentic.hex.preview`) and `scripts/preview-release.sh` publish a separate preview APK through GitHub releases and the `android-preview` branch of `argoagentic/hex-argo`. Set the preview keystore at `~/.config/hex-android-preview` and pass its certificate SHA-256 in `HEX_PREVIEW_CERT_SHA256`. Preview builds are not part of the regular GitHub reference APK.

## Attribution

Original project: [anomalyco/hex](https://github.com/anomalyco/hex) (MIT). Licence texts and third-party notices are in the repository root `LICENSE` and `THIRD_PARTY_NOTICES.md`, and under `app/src/main/assets/licenses/`.
