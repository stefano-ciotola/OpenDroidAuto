# JazzPlay · OpenDroidAuto

JazzPlay 2.8.0 is a fork of OpenDroidAuto for legacy ARM32 head units. The Honda Jazz profile supports USB projection with a compatible Android Auto phone or CarPlay adapter.

## Install or update

For the Honda audio trial, download **JazzPlay-2.8.0-Audio-USB** from a successful **Android CI** push on **test/jazzplay-2.8.0-audio**. The app displays **2.8.0-audio1**. The separate **OpenDroidAuto-APK** artifact retains the standard production permissions and has no automatic USB logging.

The trial records technical timestamps, focus decisions, packet counts, levels and playback progress in **ODA-fork/logs/drive-*.txt** on the Honda USB drive. It saves no raw audio, video or global system log. It changes no stored audio preferences. After a matching media or navigation grant, it can confirm the same grant once if playback started without any PCM and the Honda route is active. Calls, microphone use, interruptions, stale grants and channels with data suppress the retry.

Extract **HondaAppCenter_A1.apk** and keep its filename. Park the vehicle, end projection and unplug the adapter before updating. This build updates the signed **it.smg.hu.fork** app in place and preserves its microphone gain, echo calibration, language, theme, key mappings and auto-start preference.

## Everyday use

- On Honda Connect, a clean installation enables automatic USB startup and call echo cancellation. Confirm the system USB prompt if shown. After a manual exit, use Start or reconnect the adapter to start again.
- Brief USB interruptions trigger bounded retries. Use the dashboard recovery button if the connection stays unavailable.
- Audio controls adjust voice volume, call echo cancellation and microphone gain. The volume keys can adjust voice volume during a prompt on supported Honda units.
- The six settings pages cover the car, video, audio, connection, steering wheel keys and Honda integration. Italian and the dark theme are the initial defaults. English, Portuguese and the system language are also available.
- For optional Wi-Fi projection, save the phone hotspot on the head unit first.

## Compatibility

- Android 4.x and `armeabi-v7a` remain the supported baseline.
- Honda integration is used only when Fujitsu/Honda system services are present. Generic head units fall back to standard Android audio and input behavior.
- Android Auto Wi-Fi Direct is not implemented. Use a saved phone hotspot.

## Build

Install JDK 17, Android SDK platform 34, and NDK `17.2.4988734`, then run:

```sh
./gradlew test
./gradlew assembleDebugAndroidTest
./gradlew assembleRelease
```

The APK is created at `app/build/outputs/apk/release/HondaAppCenter_A1.apk`.

For a production-signed APK, set these environment variables before the release build:

```text
ODA_RELEASE_STORE_FILE
ODA_RELEASE_STORE_PASSWORD
ODA_RELEASE_KEY_ALIAS
ODA_RELEASE_KEY_PASSWORD
```

Without them, the legacy debug-signing behavior is retained for local installation.
GitHub Actions decodes `ODA_RELEASE_KEYSTORE_BASE64` and supplies the other three signing values from repository secrets. Keep an offline backup of the release keystore and password; losing them prevents future in-place APK updates.

## Diagnostics

The release dashboard shows connection and permission errors. USB logging, stream statistics, guided tests, low-level hardware tuning and benchmark clips are restricted to debug builds. The release does not request log or external storage permissions.

## License

GPL-3.0. See [LICENSE](LICENSE).
