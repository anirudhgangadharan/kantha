# Publish Kantha on Google Play

## Build and sign

Google Play requires Android 16 (API 36) targeting for a new phone app. Check the target and version code in Play Console before uploading. The publication build is the consumer `offlineRelease` variant. The Offline debug APK is for sideload testing. [Target API requirements](https://developer.android.com/google/play/requirements/target-sdk)

To rebuild the unsigned bundle, follow the README setup and run `./gradlew bundleOfflineRelease`. The output is `app/build/outputs/bundle/offlineRelease/app-offline-release.aab`.

Use Android Studio’s **Build → Generate Signed Bundle or APK → Android App Bundle**. Select the app module and the `offlineRelease` variant. Create or select your own upload keystore and store a secure backup. You can also sign the prepared unsigned bundle on your machine with the JDK:

```sh
jarsigner -keystore /path/to/upload-key.jks -signedjar Kantha-play.aab Kantha-play-unsigned.aab YOUR_UPLOAD_KEY_ALIAS
jarsigner -verify Kantha-play.aab
```

Use Play App Signing. Google Play signs device installs with the app signing key. Existing debug-signed installs can update in place only if the signatures are compatible. Test on a clean device or profile first. Clearing app data or uninstalling can remove local dictionary entries and transcript history. [Android app signing](https://developer.android.com/studio/publish/app-signing)

## Submit from your account

1. Create the app in [Play Console](https://play.google.com/console/) from your verified developer account. Upload the signed AAB first to **Internal testing**. Test a fresh airplane-mode install, first dictation, the floating mic, microphone cleanup, cursor insertion and the dictionary.
2. Fill out the store listing using [listing copy](PLAY-LISTING.md). Add your support email and real release screenshots. Host [privacy.html](privacy.html) publicly, such as through GitHub Pages using the repository’s `/docs` folder. Add the public URL in Play Console. The app includes its offline privacy disclosures under **Settings → Privacy**. Verify the URL while signed out.
3. Complete App content, including Data safety, ads, app access, content rating, target audience and the foreground service declarations. Review the actual release artifact. The Offline app processes speech locally and includes no Internet permission, user accounts, analytics, or ads. Verify Data safety answers against Google’s definitions. Describe the **microphone** service as active only during user-started dictation and **special use** as the optional, visible floating mic that the user enables. Record a demo of both flows for the declaration. [Foreground service declaration](https://developer.android.com/develop/background-work/services/fgs/service-types) · [Data safety](https://support.google.com/googleplay/android-developer/answer/10787469)
4. Promote from internal testing after the smoke test passes. For personal developer accounts created after November 13, 2023, Google generally requires a closed test with at least 12 testers opted in continuously for 14 days before you can apply for production access. Follow the requirements shown on your account dashboard. [Production testing requirements](https://support.google.com/googleplay/android-developer/answer/14151465)
