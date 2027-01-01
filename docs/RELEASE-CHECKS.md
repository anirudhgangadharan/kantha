# Kantha release checks

Use the signed Offline APK as an update to keep the installed models. The Connected APK uses a separate package and downloads the pinned assets. The consumer Offline APK provisions the included models when dictation first starts. Manual import remains available in Settings. The Offline Developer APK uses manual import.

Before building the consumer Offline APK, put the unmodified pinned archives in
`model-bundle/models/`. Gradle verifies their SHA-256 digests. Model binaries
stay outside Git. See ARCHITECTURE.md for the pinned revision and hashes.

- **Build**. On Linux or macOS install JDK 21, Android SDK 36, Build Tools 35.0.0, NDK 28.2.13676358 and Rust via rustup. Build once with dependency access, then run `bash scripts/check_offline_release.sh` for the clean offline rebuild, unit tests, signature, alignment, ABI and permission checks. Match the APK digests in the delivery.
- **Privacy**. On a clean install in airplane mode with Wi-Fi off, tap Start dictation, grant the microphone permission and finish one sentence. Check that a later session skips setup. Enable Kantha Mic to verify cursor insertion. Test a password field and cancel a recording. Check that history starts off, stays empty with history off, and that saved transcripts can be deleted. Confirm that disabling the overlay removes its mic and the keyboard stays usable. Use only synthetic canaries. Copied content is managed by Android and other clipboard users.
- **Reliability**. Run 100 consecutive sessions across WhatsApp, Telegram, Gmail and Chrome. Stop 80 and cancel 20. Record the split and count crashes, stalls, duplicate inserts and mic indicators that stay on. Test locking, force-stopping and reopening PocketFlow, plus a real audio interruption, then verify a new recording works. Use drafts and leave Send untouched.
- **Rollback**. Keep the current APK and the official model archives. App updates with the same signature keep installed models. Candidate comparisons use temporary files and leave the stock pack selected. Android normally blocks APK version downgrades. Uninstalling to go back removes local app data. If settings or records matter, preserve what you can before uninstalling and reimport the original packs after reinstalling.
- **Licenses and limits**. The APK includes the Apache-2.0 TinyASR notice. Stock assets come from Telegram's Apache-2.0 package with Silero VAD attribution. See ARCHITECTURE.md. The APKs here are debug-signed test candidates. Your OnePlus checks and real speaker data are still needed for final milestone acceptance.
