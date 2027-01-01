# PocketFlow · decisions and evidence

## M0 · upstream review, 2026-12-30 UTC

[TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR/tree/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239) (HF) links [dkaraush/tinyasr](https://github.com/dkaraush/tinyasr/tree/c2e03f26442ab2e4b9e14c3919a85eede2f86d84) (runtime). [Telegram Android JNI](https://github.com/TelegramMessenger/Telegram-Android/blob/6121048fa20114a8a44534ffad0758a5587be63d/TMessagesProj/jni/tinyasr_jni.c) corroborates Android use. Its session signature differs from [C API v10](https://github.com/dkaraush/tinyasr/blob/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/include/tinyasr.h). Write our own bridge against the pinned header and matching library.

### Assets

Use HF revision above. For manual downloads replace `tree` with `resolve` and append `/<path>`. Browser or HF CLI must fetch actual bytes, not Git LFS pointers. First two rows are the phone install (~33.7 MiB compressed). Last row is for a training workstation only.

| HF path | Bytes | SHA-256 before extraction |
|---|---:|---|
| models/en-ru-uk.tzf.gz | 33400935 | `5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53` |
| models/silero_vad.onnx.gz | 1936861 | `4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13` |
| checkpoints/float32/en-ru-uk/model.safetensors | 264887600 | `e5c47d158af0c31fe0dde7471876b967f6b0cadb99964caa9e2e3108dc72f461` |

M0 streamed both runtime assets from HF main, matched LFS hashes and gunzipped to 38,257,705 and 2,204,103 bytes respectively. FP32 size/hash matched the LFS pointer and [manifest](https://huggingface.co/TelegramMessenger/TinyASR/blob/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/checkpoints/manifest.json). The later M14 check verified the full FP32 payload and loaded all tensors on CPU. GPU training remains pending.

[Model card](https://huggingface.co/TelegramMessenger/TinyASR/blob/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/README.md) and [runtime license](https://github.com/dkaraush/tinyasr/blob/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/LICENSE) cover code, packs and checkpoints under Apache-2.0. Modification and redistribution permitted. Include license, retain applicable attribution/NOTICE, mark changes, include Silero VAD MIT notice and audit bundled dependencies. Preserve YODAS v3 credit. Check separate terms before using any training corpus.

Choose the documented English example with original weights and an explicit export recipe. [Config](https://huggingface.co/TelegramMessenger/TinyASR/blob/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/checkpoints/float32/en-ru-uk/config.json) identifies TZF3 Zipformer, languages en/ru/uk. Select only `en` per session. Skip language ID and optional paragraph model. Published English WER is 7.8% on FLEURS and 13.5% on Common Voice 17. Neither establishes this speaker's accuracy. The OnePlus performance baseline is recorded in the release history. Speaker-specific accuracy remains pending.

## M2–M6 · local engine

- Kotlin, Compose, Gradle and arm64-v8a. The Android build uses SDK 36, NDK 28.2.13676358 and Rust 1.92.0 with the aarch64-linux-android target. Run `./gradlew assembleOfflineDebug testOfflineDebugUnitTest` on Linux or macOS with Cargo on PATH. Gradle builds the vendored static library with std + c-api and links it into JNI with NDK Clang. The file runner checks API v10 and uses CPU inference with beam 4. Benchmark 1 vs 2 threads and beam 1 vs 4 at M6.
- Offline flavor uses system file picker. Connected flavor adds explicit HTTPS pack download only. Stage in app-private storage, check space, length and digest, bound decompression using sizes above. Load uncompressed pair via tinyasr_load_file, check en, atomically switch only after validation. Keep known-good fallback. Custom packs require separate explicit import and trusted export digest.
- AudioRecord → mono PCM16 → normalized float32 at 16 kHz → serial worker. Resample if needed. Query tinyasr_chunk_ms. Copy UTF-8 JSON before next native call. File API for fixtures. Live session push updates provisional text, append commits internally, finish once on stop. Cancel discards everything. Free session before model. Bound queue, signal overflow and release mic on every exit.
- Compare streaming and full-context results separately. Prefer built-in finalization. Measure stop latency before adding any extra pass.

- M4 reads a user-selected audio file via Android MediaExtractor and MediaCodec, downmixes and resamples to 16 kHz float PCM, and caps clips at five minutes. The transcript lives in memory. Native inference uses the same file runner as the host smoke test in `native/tests/file_smoke.cpp`. Digest checks protect both installed files before inference. A successful import can repair an invalid installation at the same revision.

- M5 captures mono 16 kHz PCM16 with AudioRecord while the activity is active. A bounded queue separates capture from TinyASR streaming. Stop drains audio and finalizes committed text. Cancel, activity pause, route loss and microphone silencing discard partial text and release capture. Bluetooth uses Android 12+ communication routing and verifies the actual input device. Audio and text stay in memory.

- M6 uses a fixed 60 s synthetic PCM fixture, checked by SHA-256 after decoding. One warmup and five unpaced passes use the live API with separate sessions on one loaded model. Processing time includes finalization. Model/session load, PSS samples from before loading through replay, and Android thermal state are reported separately. The Android file cache may survive a process restart.
- The M6 panel compares one or two threads and beam one or four. Normal dictation retains its existing settings. With the panel open, 20 explicit phone-mic stops measure elapsed time from Stop to final text ready. The battery test replays the same WAV at real-time pace for ten unplugged minutes after warmup, with the screen awake. It reports Android battery level and the charge counter when available.

## M7–M12 · Android boundaries

- The M7 floating mic is a non-focusable application overlay. Its idle service only holds a visible control and uses the special-use foreground type. A tap starts dictation via a brief translucent activity. PocketFlow requests microphone permission when needed and promotes a separate microphone foreground service while the activity is visible. The activity returns to the prior app. The overlay shows compact controls without transcript text. Stop copies the result and restores the mic bubble. Cancel and silence leave the clipboard alone. Permission loss removes the overlay and cancels its session.
- Appearance, dock side and vertical position are preferences. The PocketFlow Mic keyboard remains available after overlay access is revoked and can switch back to the prior keyboard. With a different keyboard, the overlay uses its existing clipboard recorder. If the clipboard call throws, the preview offers manual copy.

- Request RECORD_AUDIO in visible UI. For continued capture declare FOREGROUND_SERVICE and FOREGROUND_SERVICE_MICROPHONE, microphone service type and ongoing stop notification. Start from visible activity after user action. Never assume overlay permission grants background microphone access. Test a user-opened recording activity if required, then revalidate the editor. [Service rules](https://developer.android.com/develop/background-work/services/fgs/service-types#microphone) · [Android 15 overlay restrictions](https://developer.android.com/about/versions/15/behavior-changes-15#fgs-saw)
- Non-focusable TYPE_APPLICATION_OVERLAY with special access. [InputMethodService](https://developer.android.com/develop/ui/views/touch-and-input/creating-input-method) owns InputConnection. With PocketFlow Mic visible, either mic button starts capture within the keyboard lifecycle so opening a recording activity cannot steal editor focus. Bind an eligible text editor before capture. The keyboard invalidates the binding on input restart, finish, hide, unbind and keyboard switch. It rechecks connection identity and editor metadata, consumes the binding, and calls commitText once. The same keyboard provides basic English typing, symbols, Shift, Space and Backspace. Brief status feedback distinguishes successful insertion from clipboard copy. There is no send action, duplicate retry or AccessibilityService.
- Native punctuation → optional deterministic cleanup → approved whole-term substitutions → preview or commitText. Preserve raw text in memory for undo. Store private records in authenticated encrypted files using Android Keystore keys. Exclude private files from backup. Never persist canceled audio or private editor content. Explicit copy warns that clipboard leaves app control.

## M13–M14 · adaptation

[Training guide](https://huggingface.co/TelegramMessenger/TinyASR/blob/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/train/README.md) · [recipes](https://huggingface.co/TelegramMessenger/TinyASR/tree/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/train/recipes)

1. User-controlled Linux NVIDIA CUDA host with compatible PyTorch, torchaudio, k2, icefall and train requirements. Keep recordings off cloud and Git. Prepare mono 16 kHz JSONL with id/audio/text, case and punctuation. Use prepare_cuts.py with English labels. Keep sessions and prompts disjoint across train/dev/test.
2. Verify FP32 hash. Retain full tokenizer folder and language order en,ru,uk. Use train/run.py with recipes/zipformer_tdt.json (zipformer_v9a, TDT/LSTM), original checkpoint, positive start step and dry-run first. Default finetune.sh targets Zapformer. Check tensor shapes and one GPU step before a longer run. Select by dev only.
3. Evaluate quantization-aware training, then train/support/export_tzf2.py with V5_LANGS=en,ru,uk and upstream mixed precision scheme. Gzip deterministically and hash. Check endpoint timing because optional EOU weights ship separately. Compare exported and stock packs on device with identical settings. Keep rollback. No accuracy gain assumed.

## M9–M17 · transcript processing and verification

- Cleanup preserves links, quoted speech, code, number tokens and meaningful repetitions. Hesitation removal defaults off. Drafts retain an exact raw value for Undo in PocketFlow. After insertion, the preview can copy the original without changing a field behind the user's back.
- Confirmed whole-term rules and opt-in history use an authenticated AES-GCM file under no-backup storage with an Android Keystore key. The existing model manager and keyboard UI remain in place. History is off by default. Clipboard sessions and private IME fields do not write transcript history.
- The baseline reads local consented audio and references, freezes their fingerprints, and reports aggregates without retaining the transcripts. Training export is a separate explicit action and checks split isolation before writing the listed pairs. Model fitting needs user-owned recordings and a CUDA workstation. Offline candidate evaluation verifies the compressed SHA-256, bounds decompression, and compares file and streaming WER on the same held-out clips. Temporary candidate files are removed when scoring exits normally or is cancelled. Dictation always uses the verified stock pack.
- See [private voice checks](docs/PRIVATE-VOICE.md) for score, export and adaptation steps. See [release checks](docs/RELEASE-CHECKS.md) for the clean build and device acceptance.
