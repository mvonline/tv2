# TV2 for Android

The Kotlin client uses Jetpack Compose and Media3 ExoPlayer. It runs on Android 7.0 (API 24) and newer and has both mobile and TV launcher entries.

## Build and install

Use JDK 17 or 21 with Android SDK Platform 35 and Build Tools 35.0.0. Open this directory in Android Studio or set ANDROID_HOME and run the following from this directory.

```sh
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The debug APK is for local installation. Use a private release signing key for distribution.

## Change servers

Open Settings, enter a full base URL, then choose Test & save. The app checks the catalog before switching. Default fills in https://tv2.vafa.one. Choose Test & save to restore it.

- For Docker on another device on your network, use the computer's LAN address and exposed web port, such as http://192.168.1.20:8080.
- For the Android emulator on the Docker host use http://10.0.2.2:8080. Localhost on a phone refers to the phone.
- The server root must provide data/channels.json and logo/. A path prefix is supported. HTTP is unencrypted, so use it only on a trusted LAN.
- Production logos use the repository asset host. The Android player ignores the browser-only requires_proxy flag. For the Aparatchii catalog, the device requests a playback URL from the provider. Both players fetch video directly from the CDN. There is no TV2 stream proxy fallback.

## Playback

Search by name or number. TV remotes can type a number outside text fields, then press OK or wait. Channel Up and Down step through playable stations. The player action row scrolls horizontally. Multi View runs two video decoders with one audio source. Full screen exits with Back. PiP is available on supported devices. Radio can keep playing after Home. Choose Channels or Back to stop playback.

Some providers impose geographic restrictions or go offline. Web embeds and entries without a stream remain in the catalog to preserve numbering. They cannot play in ExoPlayer.
