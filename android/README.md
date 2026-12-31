# TV2 for Android

The Kotlin client uses Jetpack Compose and Media3 ExoPlayer. It runs on Android 7.0 (API 24) and newer and has both mobile and TV launcher entries.

## Download the preview

[Download TV2 0.0.9DEV preview for Android and Android TV](https://github.com/mvonline/tv2/releases/download/android-v0.0.9DEV/TV2-0.0.9DEV.apk) (15 MB). Version code 10 lets you install this preview over the previous GitHub preview.

<img src="screenshots/TV2-TV.png" width="62%" alt="TV home with the Last viewed row and a right-hand category menu"> <img src="screenshots/TV2-menu-phone.png" width="26%" alt="Translucent category menu on mobile">

## Build and install

Use JDK 17 or 21 with Android SDK Platform 35 and Build Tools 35.0.0. Open this directory in Android Studio or set ANDROID_HOME and run the following from this directory.

```sh
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

For faster category switches on TV, the build converts bundled SVG logos to WebP thumbnails using Python 3 with PyGObject, GdkPixbuf, librsvg and Pillow. On Ubuntu install `python3-gi gir1.2-gdkpixbuf-2.0 librsvg2-common python3-pil`. Gradle checks `/usr/bin/python3` by default. Set `-PlogoPython=/path/to/python3` to use another interpreter. Run `./gradlew clean assembleDebug` after installing the dependencies. Unconverted logos remain available as SVGs.

Run `./next-preview` once for each new preview. It advances `tv2Revision` in `gradle.properties`, which sets both the DEV version and Android version code. Commit that file with the release. Use `./gradlew assemblePreview` to rebuild or retry the same revision. The preview variant disables debugging and uses the local debug key so it can update a debug install signed on the same machine. Its APK is in `app/build/outputs/apk/preview/`.

The debug APK is for local installation. Use a private release signing key for distribution.

## Player channel list and remotes

![Channel sidebar over full-screen video](screenshots/TV2-sidebar.png)

In 0.0.4DEV, choose the list icon during playback, press Guide or Menu, or press Right when controls are hidden. The translucent sidebar opens over the video and focuses the current station. Up and Down move through playable stations in the current category. OK tunes the highlighted station. Back, Left or a tap outside the panel dismisses it without stopping playback.

CH+/CH− and Page Up/Page Down change stations. Enter, Numpad Enter, gamepad A and Select work like OK outside text fields. Open Settings → Remote test to see which key codes reach TV2. Press Back to exit. If a TV remote works in the television’s built-in apps, also try the Android box home screen. Check HDMI-CEC on both devices if the box receives no navigation commands.

### Remote compatibility in 0.0.5DEV

Auto completes directional and OK presses for HDMI input. If your box reports the TV remote as another input type, try **Settings → Remote compatibility → On**. This applies the same handling to both remotes. Return to Auto for standard box remote behavior.

In **Settings → Remote test**, tap Right five times. Down and Up count the original events before compatibility processing. If Down increases but Up stalls, the releases are missing. If both stop, check whether keys are reaching the Android box. The counters reset when you reopen the test.

## Browsing and sync

From 0.0.3DEV, All channels, Favorites and each category show the most watched stations first. The primary player counts actual playback time on this device for each server. A visit counts after 15 seconds of playback. Pauses and buffering do not count. Viewing totals start from zero after upgrading and stay local. Ties keep their catalog order. Channel numbers never change with viewing time. Last viewed remains chronological.

Home features the last channel played or the first playable channel on a fresh install. A horizontal Last viewed list shows up to 24 recently selected channels, newest first. The same list is available in the category menu. The complete numbered grid stays below it. Choosing a category opens its grid directly. The white frame indicates keyboard or remote focus. On TV use the refresh icon for manual sync. On phones open the menu to sync.

Video stays full screen. Translucent icon controls appear over the video and hide after five seconds of inactivity. Tap or press OK to reveal them without resizing the picture. Back reveals hidden controls first, then returns to browsing. Radio controls stay visible. The previous channel’s logo opens that channel again.

![Translucent icon controls over full-screen video](screenshots/TV2-glass.png)

Next, Prev and remote CH+/CH− cycle through the category you opened, wrapping at either end. They skip unavailable channels, the second Multi View screen and channels of a different media type. Last viewed in the player returns to the previous eligible channel in that list. When playing from history, the original order stays fixed until you return to browsing.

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
