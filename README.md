<div align="center">

<img src="android_app/App_Screenshots/Logo/multidl.png" width="160" height="160" alt="MultiDL logo">

### Free video, audio and photo downloader.

Paste a link, pick a format, download. No account needed, no ads and no tracking. Your files stay on your device.

[![Release](https://img.shields.io/github/v/release/mrrwhoo1/MultiDL?logo=github&label=Release)](https://github.com/mrrwhoo1/MultiDL/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/mrrwhoo1/MultiDL/total?logo=github&label=Downloads)](https://github.com/mrrwhoo1/MultiDL/releases)
[![Stars](https://img.shields.io/github/stars/mrrwhoo1/MultiDL?style=flat&logo=github)](https://github.com/mrrwhoo1/MultiDL/stargazers)
[![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&logoColor=white)](#install-on-android)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white)](#build-from-source-android)
[![yt-dlp](https://img.shields.io/badge/Powered%20by-yt--dlp-red)](https://github.com/yt-dlp/yt-dlp)
[![Supported sites](https://img.shields.io/badge/Supported-Sites-9cf)](https://github.com/yt-dlp/yt-dlp/blob/master/supportedsites.md)

[**Download the APK**](https://github.com/mrrwhoo1/MultiDL/releases/latest) &nbsp;|&nbsp; [Features](#features) &nbsp;|&nbsp; [Build from source](#build-from-source-android) &nbsp;|&nbsp; [Roadmap](#roadmap)

</div>

---

## Contents

- [About](#about)
- [Screenshots](#screenshots)
- [Features](#features)
- [Download](#download)
- [Install on Android](#install-on-android)
- [Supported sites](#supported-sites)
- [Quality modes](#quality-modes)
- [Permissions and privacy](#permissions-and-privacy)
- [Build from source (Android)](#build-from-source-android)
- [Run the PC prototype (Python and Flet)](#run-the-pc-prototype-python-and-flet)
- [Roadmap](#roadmap)
- [Releasing a new version](#releasing-a-new-version)
- [Known limitations](#known-limitations)
- [Contributing](#contributing)
- [Credits](#credits)
- [License](#license)
- [Disclaimer](#disclaimer)

## About

MultiDL is a simple, friendly front end for [yt-dlp](https://github.com/yt-dlp/yt-dlp), with its own small extractor for TikTok photo posts. You paste a link, choose **HD**, **Data Saver**, **Audio** or **Photos**, and MultiDL downloads it straight to your phone. The download engine (yt-dlp) and the media tools (FFmpeg) are bundled inside the app, so your downloads are not sent to a server of mine and there is nothing to sign up for.

Themes can be changed in Settings: **System**, **Light** or **Dark**, plus a separate colour theme. An optional YouTube sign-in screen is also there for the times YouTube asks for proof that you are not a bot.

The project started as a Python desktop app and is now growing into a family of apps that share the same idea:

| Version | Technology | Status |
|---|---|---|
| **Android app** | Kotlin, Jetpack Compose, embedded Python (yt-dlp) | Available, see [Download](#download) |
| **Linux**  | Python Flet | In development |
| **Windows exe** | Python Flet | In development |


## Screenshots

<div align="center">
<img src="android_app/App_Screenshots/version2release_shots/Screenshot_20261126_130225_com.mrrwhoo1.multidl.jpg" width="19%" alt="Home screen with the URL box, format selector, supported platforms and recent downloads" />
<img src="android_app/App_Screenshots/version2release_shots/Screenshot_20261126_130254_com.mrrwhoo1.multidl.jpg" width="19%" alt="Playlist pop-up listing every video with tick boxes, Select all, Select none and a Download all button" />
<img src="android_app/App_Screenshots/version2release_shots/Screenshot_20261126_130311_com.mrrwhoo1.multidl.jpg" width="19%" alt="Downloads screen with one running download and four waiting in the queue, with Pause and Cancel buttons" />
<img src="android_app/App_Screenshots/version2release_shots/Screenshot_20261126_130257_com.mrrwhoo1.multidl.jpg" width="19%" alt="All downloads screen listing the saved files" />
<img src="android_app/App_Screenshots/version2release_shots/Screenshot_20261126_130301_com.mrrwhoo1.multidl.jpg" width="19%" alt="Settings with the System, Light and Dark theme selector and colour themes" />
</div>

## Features

- Download video and audio from the sites supported by [yt-dlp](https://github.com/yt-dlp/yt-dlp) (see [Supported sites](#supported-sites)).
- **TikTok photo posts**: paste a slideshow link and save every image as its own file in `Downloads/MultiDL`, where it appears in Recents and the Photos filter. A single photo with music can also be saved as a video. Explicit `/photo/` links are detected automatically, and short links are resolved first.
- Four modes: **HD**, **Data Saver**, **Audio (MP3)** and **Photos** (TikTok only). See [Quality modes](#quality-modes).
- **Themes**: System, Light or Dark, plus separate colour themes in Settings.
- **Optional YouTube sign-in**: if YouTube blocks a download with a bot check, sign in once inside the app. Cookies are saved automatically on your device and cleared when you sign out.
- Runs entirely on your phone. No server of ours, no ads, no tracking.
- Live progress bar while a download is running.
- Unfinished downloads return after an app restart. Downloads wait when your connection drops and resume when it is back.
- Files are saved to `Downloads/MultiDL` and named after the video title.
- Tap a file to play it; rename or delete it from the menu on each item.
- Your downloads are still listed after you uninstall and reinstall the app (after you allow media access).

## Download

<!-- After you publish the first release, nothing here needs to change: the links below always point at the newest release. -->

| Platform | Status | Get it |
|---|---|---|
| Android 7.0+ | Available | [**Latest APK on GitHub Releases**](https://github.com/mrrwhoo1/MultiDL/releases/latest) |
| Linux | Planned | Coming soon |
| Windows | Later | Coming later |


## Install on Android

1. Tap [download the latest APK](https://github.com/mrrwhoo1/MultiDL/releases/latest/download/MultiDL-v1.2.apk) on your phone. The file download starts directly.
2. Open the downloaded file. If Android asks, allow your browser or file manager to **install unknown apps**.
3. Tap **Install**. Android may show a warning because the app does not come from the Play Store.
4. Open MultiDL and, when asked, allow access to photos, videos and audio. This is only used to list the files MultiDL has downloaded.

Requirements: Android 7.0 or newer on an `arm64-v8a` phone (64-bit ARM, which is almost every modern phone). This build does not include x86_64 or 32-bit libraries, so emulators, Intel Chromebooks and older 32-bit phones are not supported.


## Supported sites

MultiDL can download from any site that [yt-dlp supports](https://github.com/yt-dlp/yt-dlp/blob/master/supportedsites.md), which is well over a thousand. The app highlights these:

| YouTube | Instagram | TikTok | Facebook | X (Twitter) | Twitch |
|---|---|---|---|---|---|

Sites change their pages all the time, so a site that works today can break tomorrow until yt-dlp (and therefore MultiDL) is updated.

Photo posts are currently supported on **TikTok only**. Photo albums from Instagram, Facebook, X and other sites are not handled yet.

YouTube sign-in can get around the "confirm you're not a bot" check, but it does not make private, friends-only or group-only videos downloadable.

## Quality modes

| Mode | What you get | Output |
|---|---|---|
| **HD** | The best video and the best audio available, merged into one file | `.mkv` (or the site's original format if the site already serves one combined file) |
| **Data Saver** | The smallest video, with low-bitrate audio in the video's original language, for slow or limited data | `.mkv` (or the original format), with `(Data Saver)` added to the file name |
| **Audio** | Sound only, converted to MP3 at 192 kbps | `.mp3` |
| **Photos** | TikTok photo posts and slideshows only; every image is saved separately. For a single photo with music, MultiDL asks whether to save the image alone or the image plus audio as an `.mp4` video | Original image format, usually `.jpg`, `.png` or `.webp` |

TikTok `/photo/` links are handled automatically, even if HD, Data Saver or Audio is selected. Short links are resolved first so the app can tell a photo post from a video. A single-photo post with background audio shows a choice: **Photo only** or **Photo + audio** (saved as an `.mp4` video). Posts with more than one photo always save the images only.

`.mkv` can hold almost any video and audio combination without re-encoding, so merging is fast. A few older players cannot open `.mkv`; VLC and most modern players can. A supported media player is recommended.

## Permissions and privacy

| Permission | Why it is needed |
|---|---|
| `INTERNET` | To download the media you ask for, load the optional YouTube sign-in page, and check GitHub for a new app version. |
| `READ_MEDIA_VIDEO`, `READ_MEDIA_AUDIO`, `READ_MEDIA_IMAGES` (Android 13 and newer) | To list the videos, audio and images MultiDL saved earlier. Android hides files from an app after it is reinstalled unless it has this permission. |
| `READ_EXTERNAL_STORAGE` (Android 12 and older) | The same reason as above, on older versions of Android. |

MultiDL has no accounts, no ads and no tracking libraries. Its network traffic is to the sites you download from, YouTube's own sign-in pages if you use that option, and a small request for [`version.json`](version.json) on GitHub to see whether a new version exists.

### YouTube sign-in privacy

Settings → **YouTube sign-in** opens YouTube inside the app. Anything you type there goes to YouTube, not to the developer. If you sign in, MultiDL saves the resulting session cookie in app-private storage on your phone and uses it only so YouTube allows the download. MultiDL does not upload, log or share your account details, and you can clear the saved cookies at any time with **Sign out**.

Sign-in is optional. Anonymous downloads still work until YouTube blocks them with a bot check. If that happens, the app shows a popup with a direct **Sign in** button.

## Build from source (Android)

The Android project lives in [`android_app/`](android_app/).

**You need**

- JDK 17 or newer
- The Android SDK with platform 35 (install it with Android Studio, or the command-line tools)
- Python 3.13 on your `PATH`. The build uses it to install yt-dlp into the app (via [Chaquopy](https://chaquo.com/chaquopy/)). If the build cannot find it, point Chaquopy at your interpreter with `buildPython` in the `chaquopy { }` block of `android_app/app/build.gradle.kts`.
- An internet connection for the first build (Gradle, Compose, Chaquopy's Python runtime, yt-dlp and FFmpeg are all downloaded)

**Build a debug APK**

```bash
git clone https://github.com/mrrwhoo1/MultiDL.git
cd MultiDL/android_app

# Tell Gradle where your Android SDK is (skip if ANDROID_HOME is already set)
echo "sdk.dir=$HOME/Android/Sdk" > local.properties

./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

**Install it on a connected phone** (USB debugging on):

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

You can also open the `android_app/` folder in Android Studio and press **Run**.

**Build a signed release APK**

A release build must be signed before Android will install it.

```bash
./gradlew assembleRelease
# creates app/build/outputs/apk/release/app-release-unsigned.apk

# One-time: create your signing key and KEEP IT SAFE (never commit it)
keytool -genkeypair -v -keystore multidl-release.jks -alias multidl \
        -keyalg RSA -keysize 2048 -validity 10000

# Sign the APK (apksigner lives in your SDK's build-tools folder)
$ANDROID_HOME/build-tools/<version>/apksigner sign \
        --ks multidl-release.jks --out MultiDL-1.0.apk \
        app/build/outputs/apk/release/app-release-unsigned.apk
```

> [!IMPORTANT]
> Always sign updates with the **same key**. If you lose it or use a different one, phones will refuse to install new versions over the old app.

**Good to know**

- Only `arm64-v8a` is built (the FFmpeg library has no 32-bit build), which keeps the APK around 42 MB. The minimum is Android 7.0 (API 24). Emulators, x86_64 devices and 32-bit phones are not supported.
- yt-dlp is installed with `pip` at build time without a pinned version, so each build bundles the newest yt-dlp. Pin it in `app/build.gradle.kts` (for example `install("yt-dlp==<version>")`) if you need reproducible builds.
- The Android source is under `android_app/app/src/main/java/com/mrrwhoo1/multidl/`: `MainActivity.kt` (entry point), `screens/MultiDLScreen.kt` and `screens/` (Compose UI), `downloads/DownloadCenter.kt`, `downloads/DownloadManager.kt`, `downloads/DownloadService.kt`, `downloads/FfmpegBridge.kt` and `downloads/BatteryOptimization.kt` (download and system integration), `update/UpdateChecker.kt` (signed update checks), `theme/` (theming), and the Python handler at `android_app/app/src/main/python/android_download_handler.py`.

## Run the PC prototype (Python and Flet)

The first version of MultiDL is a desktop app written in Python with [Flet](https://flet.dev). It still works and lives in [`Desktop_App/`](Desktop_App/), but it will be replaced by the Flutter desktop app (see the [Roadmap](#roadmap)). It currently targets Linux (opening a finished download uses `xdg-open`).

**You need** Python 3.10 or newer and **FFmpeg** installed (yt-dlp uses it to merge video and audio and to make MP3 files).

```bash
# Debian / Ubuntu
sudo apt install ffmpeg python3-venv

git clone https://github.com/mrrwhoo1/MultiDL.git
cd MultiDL

python3 -m venv .venv
source .venv/bin/activate
pip install -r Desktop_App/requirements.txt

cd Desktop_App
python main.py
```

Downloads are saved to `~/Downloads/multidl` as `.mp4` (video) or `.mp3` (audio).

## Roadmap

- [x] **Android app**: HD, Data Saver, Audio and Photos modes, progress, history and in-app update notice.
- [x] **Themes**: System, Light and Dark, plus colour themes.
- [x] **TikTok photo posts**: slideshows saved as separate images.
- [x] **YouTube sign-in**: optional in-app sign-in with automatic cookie saving.
- [ ] **Linux desktop app**: a new desktop version of MultiDL.
- [ ] **Windows build**: compiled from the same Flutter desktop app.
- [x] **Better downloads**: more sites tested and tuned, plus smoother behaviour on slow connections.
- [x] **Pause/Resume**: stop and resume downloads at will.
- [x] **Multiple downloads**: download several videos or audio files at the same time.
- [x] **Playlist downloads**: paste a YouTube playlist link and choose which videos to save.
- [x] **App continuity**: background downloads, with unfinished downloads restored after a restart.

Ideas and requests are welcome: please [open an issue](https://github.com/mrrwhoo1/MultiDL/issues).

## Releasing a new version

This section is for maintainers. The app finds out about new versions by reading [`version.json`](version.json) from the `main` branch.

1. Increase `versionCode` (a whole number that always goes up) and `versionName` in `android_app/app/build.gradle.kts`, and keep them in sync with `version.json`.
2. Build and sign the release APK (see [Build from source](#build-from-source-android)).
3. Create a GitHub Release (for example the tag `v1.2`) and attach the signed APK.
4. Edit `version.json` with the same `versionCode` and `versionName`, new `releaseNotes`, and a `downloadUrl` that starts with `https://github.com/` (the app ignores any other address).
5. Regenerate `version.json.sig` and `version.json.sig.b64` with the release private key after every `version.json` change. Android update checks silently ignore an update when the signature does not match the published file.
6. Push the updated version metadata to `main` **after** the release exists, because that push is what triggers the update notice.

```json
{
  "versionCode": 3,
  "versionName": "1.2",
  "downloadUrl": "https://github.com/mrrwhoo1/MultiDL/releases/latest",
  "releaseNotes": "What changed in this version."
}
```

## Known limitations

- Private, friends-only and group-only videos cannot be downloaded. YouTube sign-in can get past the bot check and may help with age-restricted videos you are allowed to watch, but it does not unlock private content.
- Photo albums from Instagram, Facebook, X and other sites are not supported. **Photos** mode is TikTok-only for now.
- Sites change often. If one stops working, it usually needs a newer yt-dlp, which ships in the next app update.
- Facebook and some other sites are less reliable than YouTube.
- On Android 7 to 9, finished files are saved to the public `Downloads/MultiDL` folder using the legacy storage path. If the public save fails for some reason, the app falls back to app-private storage.
- Some older players cannot play `.mkv` files.
- There are no x86_64 or 32-bit builds.

## Contributing

Bug reports, ideas and pull requests are very welcome.

**When you report a bug, please include**

- your phone model and Android version, and the MultiDL version (Settings, then About)
- which site and quality mode you used, and the shape of the link (for example `facebook.com/reel/...`); please do not post private links
- the full red error text shown in the app

**To contribute code:** fork the repo, create a branch, make your change, and open a pull request. For the Android app, open `android_app/` in Android Studio.

If MultiDL is useful to you, a star on GitHub is the nicest way to say thanks.

## Credits

- [yt-dlp](https://github.com/yt-dlp/yt-dlp): the download engine that does the real work
- [FFmpeg](https://ffmpeg.org/) and the community-maintained [ffmpeg-kit](https://github.com/ffmpegkit-maintained): merging video and audio and converting to MP3 on Android
- [Chaquopy](https://chaquo.com/chaquopy/): runs Python (and so yt-dlp) inside the Android app
- [QuickJS](https://bellard.org/quickjs/): bundled runtime used by yt-dlp on YouTube's current challenges
- [Jetpack Compose](https://developer.android.com/jetpack/compose): the Android user interface
- [Flet](https://flet.dev): the interface of the PC prototype

## License

MultiDL is licensed under the **GNU General Public License v3.0 (GPL-3.0)**.

Copyright © 2026 Maron H. Chilomo.

You may use, study, modify, and redistribute this project under the terms of the GPL-3.0. If you distribute modified versions of GPL-covered code, you must comply with the licence's applicable conditions, including providing the corresponding source code as required.

See the [`LICENSE`](LICENSE) file for the full licence text and [`NOTICE`](NOTICE) for the project copyright and third-party licensing notice.

### Third-party components

MultiDL includes open-source software developed by other projects, including yt-dlp, FFmpeg/FFmpegKit, Chaquopy, and AndroidX/Jetpack Compose. These components retain their respective copyrights and are subject to their own licence terms. The GPL-3.0 licence for MultiDL does not replace or override those terms.

Please review the applicable third-party licences before redistributing the application or its bundled components.

## Disclaimer

MultiDL is a tool for saving media you have the right to download, such as your own uploads, public-domain material, Creative Commons content, or content you have permission to keep. You are responsible for following the laws of your country and the terms of service of each site. The developer is not affiliated with YouTube, Instagram, TikTok, Facebook, X, Twitch or any other platform mentioned here, and their names and logos belong to their owners.

<div align="center">

Made by [mrrwhoo](https://github.com/mrrwhoo1)

</div>
