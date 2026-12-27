# JazzPlay · OpenDroidAuto

JazzPlay 2.8.0 is a fork of OpenDroidAuto for legacy ARM32 head units. The Honda Jazz profile supports USB projection with a compatible Android Auto phone or CarPlay adapter.

## Install or update

For the Honda audio trial, download **JazzPlay-2.8.0-Audio-USB** from a successful **Android CI** push on **test/jazzplay-2.8.0-audio**. The app displays **2.8.0-audio3**. The separate **OpenDroidAuto-APK** artifact retains the standard production permissions and has no automatic USB logging.

The trial saves timestamps, focus decisions, packet counts, levels and playback progress under **ODA-fork/logs/drive-*.txt**. Leave the USB stick connected with its **ODA-fork** directory present. The writer looks for that directory on mounted Honda USB volumes even after a drive number changes. It waits if several drives match. While USB is unavailable, up to two temporary parts of about 2 MiB each are kept in the app’s private cache. They are copied to USB on return and removed from the cache after transfer. Android can evict the cache. No raw audio, video or global system log is stored.

The dashboard shows the last write result next to the version. **USB log OK** confirms a USB write, **Log in cache** indicates local storage and **USB + cache** means the live log reached USB while an older transfer is pending. **Log error** indicates a writer failure. Leave the stick connected to retry. Both Honda mount names (`usbdrive` and `usbdrive2`) are supported. Each new part includes the writer version. Older parts retain their original contents.

A media or navigation grant can be confirmed once at 2.4 seconds if the Honda route is active and the matching channel started with no packets or sustained near-digital silence. The silence check requires at least a second of samples spanning at least one second, a recent packet and an absolute peak no higher than three PCM16 counts. Microphone use, Honda interruptions, transient grants, stale requests and normal playback suppress the retry. This is an experimental adapter recovery, with no change to voice activation, stored preferences or microphone gain.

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
