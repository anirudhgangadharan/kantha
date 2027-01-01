# Kantha

Kantha is an offline English dictation app for Android. It transcribes live microphone input and saved audio on the device. The consumer Offline APK includes the speech model and voice activity detector.

| Requirement | Value |
| --- | --- |
| Android | 8.0 or later, ARM64 |
| Current source | 1.1.4, application ID `com.pocketflow.dictation` |
| Dictation language | English |
| Main stack | Kotlin, Jetpack Compose, Material 3, C++ JNI, Rust TinyASR |
| Engine settings | One thread, beam four |

## Use

1. Install the consumer Offline APK. Tap **Start dictation** and allow microphone access. The first session verifies and installs the bundled models locally. Later sessions reuse the verified files.
2. Use **Dictionary** to save corrections for recurring recognition errors. Corrections operate on recognized text.
3. Open **Settings** to enable the floating mic or Kantha Mic keyboard. With the keyboard active, stopping dictation can insert text into the same eligible editor. Other keyboards support clipboard copy and manual paste. Kantha never sends a message or submits a form.

The current APK supports English dictation. The [Kannada feasibility report](docs/KANNADA-FEASIBILITY.md) describes upstream support and the tests needed for Kannada–English dictation.

## Architecture and privacy

Android microphone capture or file decoding supplies mono 16 kHz PCM to the native inference layer. Silero VAD detects speech, and TinyASR emits partial and final text. The Android layer applies dictionary corrections and routes final text to the app, an eligible editor, or the clipboard.

The Offline variant omits Android's Internet permission. Microphone access is requested at use. Overlay access and keyboard activation are optional. Transcript history is off by default and can be deleted when enabled. Clipboard contents are managed by Android. See [architecture](ARCHITECTURE.md) and [release checks](docs/RELEASE-CHECKS.md).

## Build and test

Use Linux with JDK 21, Python 3.11 or later, Android SDK Platform 36, Build Tools 35.0.0, NDK 28.2.13676358 and Rust 1.92.0. Set `JAVA_HOME` and `ANDROID_HOME`, and put Java, Cargo and Android command-line tools on your PATH. Accept the Android SDK licenses before building.

```sh
sdkmanager "platforms;android-36" "build-tools;35.0.0" "ndk;28.2.13676358"
rustup toolchain install 1.92.0 --profile minimal --target aarch64-linux-android
bash scripts/fetch-offline-models.sh
./gradlew assembleOfflineDebug testOfflineDebugUnitTest
```

The fetch script downloads the two archives from a pinned upstream revision and checks their SHA-256 digests. Gradle independently verifies those digests during packaging. The test APK is at `app/build/outputs/apk/offline/debug/app-offline-debug.apk`. Updates require the signing identity of the installed APK. Use the same local key across your own builds.

Build with `./gradlew assembleOfflineDeveloper testOfflineDeveloperUnitTest` for developer controls and manual model import. Once Gradle dependencies are cached, run `bash scripts/check_offline_release.sh` for the clean Offline and Connected builds, host tests, signature, alignment, ABI, model payload and permission checks.

## Performance

On OnePlus CPH2467 (Android 15), the M6 English benchmark measured a median real-time factor of 0.500, peak PSS of 229.0 MiB and p95 stop-to-final latency of 725.6 ms over 20 stops. Android reported severe thermal status during replay and battery testing. These measurements apply to that benchmark build and device.

## Project information

See [third-party notices](THIRD_PARTY_NOTICES.md) for component terms, [contributing](CONTRIBUTING.md) for development guidance and [security](SECURITY.md) for private vulnerability reporting. Kantha's own source is licensed under Apache-2.0; see [LICENSE](LICENSE).

## Publishing

The root README is the GitHub repository landing page. For Android distribution, follow the [Google Play guide](docs/GOOGLE-PLAY.md), [store listing copy](docs/PLAY-LISTING.md) and [privacy policy](docs/privacy.html).

## Cite this work

If you use Kantha in academic work, cite it using [CITATION.cff](CITATION.cff). It carries the title, version, release date, licence and repository link in Citation File Format, which GitHub reads for the "Cite this repository" button.
