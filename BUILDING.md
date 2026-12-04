# Building Music Mode for Android

You need **JDK 17** and the **Android SDK** (platform `android-35`, build-tools 35).

1. Point Gradle at your SDK: create `local.properties` with `sdk.dir=/path/to/Android/Sdk` (or set `ANDROID_HOME`).
2. Build:
   ```bash
   ./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
   ./gradlew assembleRelease      # app/build/outputs/apk/release/app-release.apk
   ```
   On Windows use `gradlew.bat`.
3. Install on a phone with USB debugging on: `adb install -r app/build/outputs/apk/debug/app-debug.apk`

## Release signing

Release builds are signed with your own key, kept **outside** the project so it's never committed. Create `~/.musicmode/keystore.properties` (or point `MUSICMODE_KEYSTORE_PROPS` at another file):

```properties
storeFile=/absolute/path/to/musicmode.jks
storePassword=...
keyAlias=musicmode
keyPassword=...
```

Without that file, release builds fall back to the debug key.

## Layout

- `app/src/main/java/.../MainActivity.java`: the WebView screen, the JS bridge, the YouTube player
- `LocalPlayerService.java`: plays your own music in the background, with a media notification
- `NowPlayingService.java`: notification listener for now playing from other apps
- `FloatingButtonService.java`: the floating button over other apps
- `MusicLibrary.java`: reads your songs from MediaStore
- `app/src/main/assets/ui/`: the screen itself (HTML, CSS, JS)
