# Third-party notices

| Component | Terms and attribution |
| --- | --- |
| TinyASR runtime | Apache License 2.0. The vendored source includes the [license](native/tinyasr/LICENSE) and [revision and changes](native/tinyasr/UPSTREAM.md). |
| Telegram TinyASR model distribution | Apache License 2.0. See the [model license](app/src/main/assets/licenses/TinyASR-models.txt) and [pinned model card](https://huggingface.co/TelegramMessenger/TinyASR/tree/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239). Preserve the YODAS v3 credit and [model attributions](app/src/main/assets/licenses/Model-attributions.txt). |
| Silero Voice Activity Detector | MIT. See the [Silero notice](app/src/main/assets/licenses/Silero-VAD.txt). |
| Kotlin, Gradle and AndroidX | Distributed under their upstream terms. Dependency versions are declared in the [app build](app/build.gradle.kts) and [Gradle wrapper settings](gradle/wrapper/gradle-wrapper.properties). |

The model binaries are fetched separately when building. Consumer Offline APKs include the model licenses and attributions.
