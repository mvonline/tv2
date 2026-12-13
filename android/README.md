# TV2 for Android

The Kotlin client uses Jetpack Compose and Media3 ExoPlayer. It runs on Android 7.0 (API 24) and newer and has both mobile and TV launcher entries.

## Build and install

Use JDK 17 or 21 with Android SDK Platform 35 and Build Tools 35.0.0. Open this directory in Android Studio or set ANDROID_HOME and run the following from this directory.

```sh
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The debug APK is for local installation. Use a private release signing key for distribution.

## Browsing and sync

The vertical category menu is on the right. On a phone, tap ☰ or swipe from the right. Select the magnifying glass to open search. On TV, press Right from the last card in a row to enter the menu and Left to return to the grid. Search filters the selected list locally by name or number. TV channel numbers are shared across categories. Back from playback focuses the last channel in the grid, or the first available result if the current filter excludes it.

Typing and browsing use the local catalog. Submitting a search checks all local channels if the current section has no matches. If a submitted search or channel number is missing locally, the app syncs the catalog once and retries locally. Search text stays on the device. Opening a channel with no stream URL also triggers one refresh.

Each server has its own cached catalog and category settings. On opening the app, cached channels appear first. The app refreshes after 30 minutes while visible or on the next visit. Sync forces an immediate refresh. A failed refresh keeps the previous catalog. The APK includes the default catalog, its logos and the web client's category rules for offline use before the first sync. Categories are computed locally. Sync reads data/channels.json and downloads missing artwork in the background. Optional categories and channel_config fields in that JSON update saved overrides. There are no separate category API calls. Live playback still requires network access.

Android adds the feeds in app/src/main/assets/native_channels.json from the IPTV-org playlist after the server channels, skipping matching stream URLs or slugs. Some feeds have limited schedules or regional availability.

## Change servers

Open Settings, enter a full base URL, then choose Test & save. The app checks the catalog before switching. Default fills in https://tv2.vafa.one. Choose Test & save to restore it.

- For Docker on another device on your network, use the computer's LAN address and exposed web port, such as http://192.168.1.20:8080.
- For the Android emulator on the Docker host use http://10.0.2.2:8080. Localhost on a phone refers to the phone.
- The server root must provide data/channels.json and logo/. A path prefix is supported. HTTP is unencrypted, so use it only on a trusted LAN.
- Production logos use the repository asset host. The Android player ignores the browser-only requires_proxy flag. For the Aparatchii catalog, the device requests a playback URL from the provider. Both players fetch video directly from the CDN. There is no TV2 stream proxy fallback.

## Playback

Search by name or number. TV remotes can type a number outside text fields, then press OK or wait. Channel Up and Down step through playable stations. The player action row scrolls horizontally. Multi View runs two video decoders with one audio source. Full screen exits with Back. PiP is available on supported devices. Radio can keep playing after Home. Choose Channels or Back to stop playback.

Some providers impose geographic restrictions or go offline. Web embeds and entries without a stream remain in the catalog to preserve numbering. They cannot play in ExoPlayer.
